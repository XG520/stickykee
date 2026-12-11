package cn.stickykee.nativeapp.ui.theme

import android.content.Context
import cn.stickykee.nativeapp.common.api.ThemeApi
import cn.stickykee.nativeapp.common.api.ThemeCatalogDto
import cn.stickykee.nativeapp.common.model.stickyJson
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import cn.stickykee.nativeapp.common.theme.OnlineThemeCatalog
import cn.stickykee.nativeapp.common.theme.ThemeCatalog
import cn.stickykee.nativeapp.common.theme.ThemeChecksum
import cn.stickykee.nativeapp.common.theme.ThemeManifest
import cn.stickykee.nativeapp.common.theme.ThemePackageParser
import cn.stickykee.nativeapp.common.theme.ThemeSpec
import cn.stickykee.nativeapp.common.theme.ThemeStore
import cn.stickykee.nativeapp.common.theme.WallpaperSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

/**
 * 在线主题仓库（要求③④）：在线目录 / 下载安装 / 本地缓存 / 版本管理 / 资源预加载的统一入口。
 *
 * 离线优先（小米主题商店同款体验）：
 *  - 启动时 [bootstrap] 先读本地缓存目录 + 内置目录，界面立刻有内容，不转圈；
 *  - [refresh] 才访问网络，成功则更新缓存，失败保留缓存并标记 offline，**不弹错误阻断使用**；
 *  - 应用主题前 [prepare] 预解码壁纸，切换当帧只做绘制，无 IO 卡顿。
 *
 * 依赖单向：UI → ThemeState → 本类 → ThemeApi / ThemeStore / common 纯函数。
 * 状态用 StateFlow 暴露，Compose 里 collectAsState 订阅；同一实例由 ThemeState 持有并跨页面复用。
 */
class OnlineThemeRepository(
    private val kv: KeyValueStore,
    private val store: ThemeStore,
    context: Context,
) {

    /** 在线 API 由 ShellScreen 在拿到登录态后注入；未登录/离线为 null，全部能力降级为本地 */
    var api: ThemeApi? = null

    val cache = ThemeResourceCache(context)

    data class State(
        val loading: Boolean = false,
        /** 是否正在使用缓存（在线不可用），UI 显示「离线·缓存目录」 */
        val offline: Boolean = false,
        val error: String? = null,
        /** 在线目录版本与生成时间（商店头部展示） */
        val catalogVersion: Int = 0,
        val updatedAt: String = "",
        val onlineCount: Int = 0,
        /** 已下载到本地缓存的主题 id */
        val cachedIds: Set<String> = emptySet(),
        /** 正在下载的主题 id（UI 显示进度/禁用重复点击） */
        val downloading: Set<String> = emptySet(),
        /** 每次安装/删除/应用后自增，触发 UI 重新读取 store.state */
        val revision: Long = 0L,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** 最近一次成功加载的在线目录（原始，未合并）；供 rank/filter 使用 */
    private var online: List<ThemeSpec> = emptyList()

    /** 合并后的完整可选主题：自定义 > 在线 > 内置（见 OnlineThemeCatalog.merge） */
    fun all(): List<ThemeSpec> = OnlineThemeCatalog.merge(ThemeCatalog.BUILT_IN, online, store.custom)

    /** 按排序维度 + 搜索 + 分类输出（纯逻辑在 common 层，可单测） */
    fun browse(sort: String, query: String, category: String?): List<ThemeSpec> =
        OnlineThemeCatalog.filter(OnlineThemeCatalog.rank(all(), sort), query, category)

    fun installed(): List<ThemeSpec> = store.custom

    fun pendingUpdates(): List<ThemeSpec> = OnlineThemeCatalog.updates(all(), store.state.installed)

    fun hasCached(id: String): Boolean = id in _state.value.cachedIds

    // ---------- 生命周期 ----------

    /** 冷启动：读缓存目录（不联网）→ 更新状态 → 预加载当前主题壁纸 */
    suspend fun bootstrap() {
        val cached = readCachedCatalog()
        online = cached?.themes ?: emptyList()
        _state.value = _state.value.copy(
            offline = online.isEmpty(),
            catalogVersion = cached?.catalogVersion ?: 0,
            updatedAt = cached?.updatedAt ?: "",
            onlineCount = online.size,
            cachedIds = readCachedIds(),
        )
        // 当前生效主题若用了在线壁纸，尝试用磁盘缓存恢复（离线也能显示）
        val themeId = store.state.appliedId
        if (themeId.isNotBlank()) {
            val spec = all().firstOrNull { it.id == themeId }
            if (spec != null && spec.wallpaper.mode == WallpaperSpec.MODE_IMAGE && spec.wallpaper.ref.isNotBlank()) {
                cache.preloadWallpaper(
                    WallpaperView(
                        mode = WallpaperSpec.MODE_IMAGE,
                        ref = spec.wallpaper.ref,
                        overlay = spec.wallpaper.overlay / 100f,
                    )
                )
            }
        }
    }

    /** 手动/进入商店时刷新在线目录；失败静默降级为缓存 */
    suspend fun refresh(): Boolean {
        val client = api ?: run {
            _state.value = _state.value.copy(offline = true, loading = false)
            return false
        }
        _state.value = _state.value.copy(loading = true, error = null)
        return try {
            val dto = client.catalog()
            online = dto.themes.map { it.normalized() }
            writeCachedCatalog(dto)
            _state.value = _state.value.copy(
                loading = false, offline = false, error = null,
                catalogVersion = dto.catalogVersion, updatedAt = dto.updatedAt,
                onlineCount = online.size,
            )
            // 后台预热前几个主题的壁纸资源，点「应用」时无需再下载
            cache.warmUp(
                OnlineThemeCatalog.rank(online).filter { it.wallpaper.mode == WallpaperSpec.MODE_IMAGE },
            ) { path -> client.asset(path) }
            true
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                loading = false, offline = true,
                error = e.message?.take(80),
            )
            false
        }
    }

    /**
     * 下载 + 校验 + 安装（要求③「下载/安装」）：
     * 1) 拉主题包文本；2) checksum 校验（防传输损坏）；3) 解析入库存到 saved_themes；
     * 4) 记版本；5) 预下载壁纸资源；6) 刷新状态。任何失败都不污染已安装列表。
     */
    suspend fun install(spec: ThemeSpec): Result<ThemeSpec> {
        val id = spec.id
        if (id.isBlank()) return Result.failure(IllegalArgumentException("主题 id 为空"))
        val client = api
        _state.value = _state.value.copy(downloading = _state.value.downloading + id)
        return try {
            val text = if (client != null && spec.downloadUrl.isNotBlank()) {
                client.themePackage(id)
            } else {
                // 内置/本地主题无需下载，直接导出为规范包文本
                ThemePackageParser.encode(spec)
            }
            if (!ThemeChecksum.matches(text, spec.checksum)) {
                throw IllegalStateException("主题包校验失败，请重新下载")
            }
            val parsed = ThemePackageParser.parse(text)
            if (!parsed.isCompatible(ThemeManifest.SPEC_VERSION)) {
                throw IllegalStateException("主题包需要更高版本客户端")
            }
            val saved = store.saveCustom(parsed.normalized())
            writeCachedPackage(id, text)
            addCachedId(id)
            // 预下载壁纸，保证「应用」零等待
            if (saved.wallpaper.mode == WallpaperSpec.MODE_IMAGE && saved.wallpaper.ref.isNotBlank() && client != null) {
                runCatching { cache.writeBytes(saved.wallpaper.ref, client.asset(saved.wallpaper.ref)) }
            }
            _state.value = _state.value.copy(
                downloading = _state.value.downloading - id,
                cachedIds = _state.value.cachedIds + id,
                revision = _state.value.revision + 1,
            )
            Result.success(saved)
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                downloading = _state.value.downloading - id,
                error = e.message?.take(80),
            )
            Result.failure(e)
        }
    }

    /**
     * 应用前预加载（要求④）：把该主题的壁纸解码好放进 ThemeRuntime。
     * 返回后调用方再写 config，切换当帧背景已就绪 —— 无卡顿、无闪烁。
     */
    suspend fun prepare(spec: ThemeSpec) {
        val wp = WallpaperView(
            mode = spec.wallpaper.mode, preset = spec.wallpaper.preset,
            ref = spec.wallpaper.ref,
        )
        cache.preloadWallpaper(wp) { path ->
            api?.asset(path) ?: throw IllegalStateException("离线且无缓存资源")
        }
        _state.value = _state.value.copy(revision = _state.value.revision + 1)
    }

    /** 删除已安装主题（要求③「主题管理」）：同时清包缓存与资源缓存 */
    suspend fun uninstall(id: String) {
        store.remove(id)
        removeCachedId(id)
        removeCachedPackage(id)
        val spec = all().firstOrNull { it.id == id }
        if (spec?.wallpaper?.ref?.isNotBlank() == true) cache.remove(spec.wallpaper.ref)
        _state.value = _state.value.copy(revision = _state.value.revision + 1)
    }

    /** 应用后刷新版本号展示（store.apply 已写版本，这里只触发 UI） */
    fun notifyApplied() {
        _state.value = _state.value.copy(revision = _state.value.revision + 1)
    }

    // ---------- 本地缓存（KeyValueStore，纯字符串，跨平台） ----------

    private suspend fun readCachedCatalog(): ThemeCatalogDto? {
        val raw = kv.getString(KEY_CATALOG) ?: return null
        return runCatching { stickyJson.decodeFromString(ThemeCatalogDto.serializer(), raw) }.getOrNull()
    }

    private suspend fun writeCachedCatalog(dto: ThemeCatalogDto) {
        kv.putString(KEY_CATALOG, stickyJson.encodeToString(ThemeCatalogDto.serializer(), dto))
    }

    private suspend fun writeCachedPackage(id: String, text: String) {
        kv.putString(KEY_PACKAGE_PREFIX + id, text)
    }

    private suspend fun removeCachedPackage(id: String) {
        kv.putString(KEY_PACKAGE_PREFIX + id, "")
    }

    private suspend fun readCachedIds(): Set<String> {
        val raw = kv.getString(KEY_CACHED_IDS) ?: return emptySet()
        return runCatching {
            stickyJson.decodeFromString(ListSerializer(String.serializer()), raw)
        }.getOrNull()?.toSet().orEmpty()
    }

    private suspend fun addCachedId(id: String) {
        val next = readCachedIds() + id
        kv.putString(KEY_CACHED_IDS, stickyJson.encodeToString(ListSerializer(String.serializer()), next.toList()))
    }

    private suspend fun removeCachedId(id: String) {
        val next = readCachedIds() - id
        kv.putString(KEY_CACHED_IDS, stickyJson.encodeToString(ListSerializer(String.serializer()), next.toList()))
    }

    companion object {
        const val KEY_CATALOG = "theme_online_catalog"
        const val KEY_CACHED_IDS = "theme_cached_ids"
        const val KEY_PACKAGE_PREFIX = "theme_pkg_"
    }
}
