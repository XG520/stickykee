package cn.stickykee.nativeapp.ui.theme

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import cn.stickykee.nativeapp.common.api.ThemeApi
import cn.stickykee.nativeapp.common.model.ThemeConfig
import cn.stickykee.nativeapp.common.model.stickyJson
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import cn.stickykee.nativeapp.common.theme.ThemeSpec
import cn.stickykee.nativeapp.common.theme.ThemeStore

const val THEME_KEY = "theme"

/**
 * 主题状态的唯一持有者：读取本地（`theme` 键）→ 提供 compositionLocal，
 * UI 层只经由本类修改主题，不直接访问存储。
 *
 * 装配链（要求④「动态加载与实时生效」）：
 *   load() → 还原配置 → 刷新 ThemeRuntime → repository.bootstrap()（缓存目录 + 壁纸预加载）
 *   applyTheme(spec) → repository.prepare()（壁纸解码就绪）→ store.apply（写版本/配置）
 *                    → save()（config 是 mutableStateOf，整 app 立即重组，无需重启）
 *
 * [repository] 由 [rememberThemeState] 用 Context 构造；[ThemeApi] 由 ShellScreen 在
 * 拿到登录态后经 [attachApi] 注入（未登录时在线能力自动降级为内置 + 缓存）。
 */
class ThemeState(private val kv: KeyValueStore, val store: ThemeStore = ThemeStore(kv)) {

    var config: ThemeConfig by mutableStateOf(ThemeConfig())
        private set

    /** 在线仓库：Context 就绪后由 rememberThemeState 注入 */
    var repository: OnlineThemeRepository? = null
        private set

    fun attachRepository(context: Context) {
        if (repository == null) repository = OnlineThemeRepository(kv, store, context)
    }

    fun attachApi(api: ThemeApi?) {
        repository?.api = api
    }

    suspend fun load() {
        val raw = kv.getString(THEME_KEY)
        if (raw != null) {
            runCatching { stickyJson.decodeFromString(ThemeConfig.serializer(), raw) }
                .onSuccess { config = it }
        }
        store.load()
        ThemeRuntime.apply(config)
        // 离线缓存目录 + 当前主题壁纸恢复；不联网、不阻塞首屏
        runCatching { repository?.bootstrap() }
    }

    /**
     * 应用主题包（商店一键应用 / 版本更新）：
     * 先预加载资源（壁纸解码），再一次性写配置并刷新运行时 —— 切换当帧资源已就绪，无卡顿。
     */
    suspend fun applyTheme(spec: ThemeSpec): ThemeConfig {
        runCatching { repository?.prepare(spec) }
        val next = store.apply(spec, config)
        save(next)
        repository?.notifyApplied()
        return next
    }

    /** 应用远端下发的主题（手动同步时调用），与本地主题走同一条生效路径 */
    suspend fun applyRemote(json: String) {
        runCatching { stickyJson.decodeFromString(ThemeConfig.serializer(), json) }
            .onSuccess { save(it) }
    }

    suspend fun save(next: ThemeConfig) {
        config = next
        ThemeRuntime.apply(next)
        kv.putString(THEME_KEY, stickyJson.encodeToString(ThemeConfig.serializer(), next))
    }
}

@Composable
fun rememberThemeState(kv: KeyValueStore): ThemeState {
    val context = LocalContext.current
    val state = remember(kv) { ThemeState(kv).also { it.attachRepository(context) } }
    LaunchedEffect(kv) { state.load() }
    return state
}
