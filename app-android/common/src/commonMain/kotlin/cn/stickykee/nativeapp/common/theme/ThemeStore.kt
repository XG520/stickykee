package cn.stickykee.nativeapp.common.theme

import cn.stickykee.nativeapp.common.model.ThemeConfig
import cn.stickykee.nativeapp.common.model.stickyJson
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/**
 * 主题商店仓储：内置目录 + 用户自定义主题 + 导入的主题包 + 版本记录。
 *
 * 存储口径（与 Web 端一致，全部走用户级偏好）：
 *   saved_themes   —— 自定义 / 导入主题数组（Web 历史记录同样落在这个键，解析兼容）
 *   theme_versions —— 主题 id → 已应用版本（用于「有新版本」与重新应用）
 *   theme          —— 生效的 ThemeConfig（应用主题时由调用方写入，保证整 app 同步刷新）
 *
 * 这里没有任何网络调用：网络只在用户手动触发同步时由 SyncService 处理（项目规范 §2）。
 */
class ThemeStore(
    private val kv: KeyValueStore,
    private val catalog: List<ThemeSpec> = ThemeCatalog.BUILT_IN,
) {

    @Serializable
    data class State(
        val appliedId: String = "",
        /** 主题 id → 已应用版本 */
        val installed: Map<String, Int> = emptyMap(),
    )

    var state: State = State()
        private set

    /** 自定义 / 导入的主题（用户拥有，优先于内置目录参与检索） */
    var custom: List<ThemeSpec> = emptyList()
        private set

    suspend fun load(): State {
        custom = readSavedThemes()
        state = State(
            appliedId = currentConfig()?.themeId.orEmpty(),
            installed = readVersions(),
        )
        return state
    }

    /** 全部可选主题：自定义在前（用户自己的排在目录前面，检索更符合预期） */
    fun all(): List<ThemeSpec> = custom + catalog

    fun categories(): List<String> = ThemeCatalog.categories(all())

    fun hot(limit: Int = 8): List<ThemeSpec> = ThemeCatalog.hot(all(), limit)

    fun search(query: String, category: String? = null): List<ThemeSpec> =
        ThemeCatalog.search(all(), query, category)

    fun updateAvailable(spec: ThemeSpec): Boolean = ThemeCatalog.updateAvailable(state.installed, spec)

    /** 应用主题：记录版本 + 把主题维度映射成生效配置（调用方 save 后立即重组，无需重启） */
    suspend fun apply(spec: ThemeSpec, current: ThemeConfig): ThemeConfig {
        val normalized = spec.normalized()
        state = state.copy(
            appliedId = normalized.id,
            installed = state.installed + (normalized.id to normalized.version),
        )
        persistVersions()
        return writeConfig(configFromSpec(normalized, current))
    }

    /** 从主题包文本导入（解析 → 入库），失败抛 [ThemeParseError] */
    suspend fun import(text: String): ThemeSpec {
        val spec = ThemePackageParser.parse(text)
        custom = (listOf(spec) + custom).distinctBy { it.id }
        persistThemes()
        return spec
    }

    /** 保存/更新用户自定义主题配色方案 */
    suspend fun saveCustom(spec: ThemeSpec): ThemeSpec {
        val normalized = spec.normalized()
        custom = (listOf(normalized) + custom.filterNot { it.id == normalized.id }).distinctBy { it.id }
        persistThemes()
        return normalized
    }

    suspend fun remove(id: String) {
        custom = custom.filterNot { it.id == id }
        persistThemes()
        if (state.appliedId == id) {
            // 移除当前主题后完整复位到系统默认规范（只保留用户自选的明暗/强调色/网格排版）
            val base = currentConfig() ?: ThemeConfig()
            writeConfig(
                ThemeConfig(
                    mode = base.mode, accent = base.accent, gridPreset = base.gridPreset,
                )
            )
            state = state.copy(appliedId = "")
        }
    }

    // ---------- 内部 ----------

    private suspend fun currentConfig(): ThemeConfig? {
        val raw = kv.getString(THEME_KEY) ?: return null
        return runCatching { stickyJson.decodeFromString(ThemeConfig.serializer(), raw) }.getOrNull()
    }

    private suspend fun readSavedThemes(): List<ThemeSpec> {
        val raw = kv.getString(SAVED_THEMES_KEY) ?: return emptyList()
        return runCatching { stickyJson.decodeFromString(ListSerializer(ThemeSpec.serializer()), raw) }
            .getOrNull()?.map { it.normalized() }.orEmpty()
    }

    private suspend fun readVersions(): Map<String, Int> {
        val raw = kv.getString(THEME_VERSIONS_KEY) ?: return emptyMap()
        return runCatching {
            stickyJson.decodeFromString(
                MapSerializer(String.serializer(), Int.serializer()),
                raw,
            )
        }.getOrNull().orEmpty()
    }

    private suspend fun persistThemes() {
        kv.putString(
            SAVED_THEMES_KEY,
            stickyJson.encodeToString(ListSerializer(ThemeSpec.serializer()), custom),
        )
        persistVersions()
    }

    private suspend fun persistVersions() {
        kv.putString(
            THEME_VERSIONS_KEY,
            stickyJson.encodeToString(
                MapSerializer(String.serializer(), Int.serializer()),
                state.installed,
            ),
        )
    }

    private suspend fun writeConfig(config: ThemeConfig): ThemeConfig {
        kv.putString(THEME_KEY, stickyJson.encodeToString(ThemeConfig.serializer(), config))
        return config
    }

    companion object {
        const val THEME_KEY = "theme"
        const val SAVED_THEMES_KEY = "saved_themes"
        const val THEME_VERSIONS_KEY = "theme_versions"

        private val MODES = listOf("light", "dark", "system")

        /** 主题包 → 生效配置：全维度映射。未知维度值保留当前配置（缺失时取默认），保证主题切换不丢设置 */
        fun configFromSpec(spec: ThemeSpec, current: ThemeConfig): ThemeConfig {
            val s = spec.normalized()
            return current.copy(
                mode = if (s.mode in MODES) s.mode else current.mode,
                accent = s.accent.ifBlank { current.accent },
                themeId = s.id,
                specVersion = s.specVersion,
                iconShape = s.icon.shape,
                iconRadius = s.icon.radius,
                iconScale = s.icon.scale,
                iconLabel = s.icon.label,
                fontFamily = s.font.family,
                fontScale = s.font.scale,
                fontWeight = s.font.weight,
                motionScale = s.motion.scale,
                motionEasing = s.motion.easing,
                bgfxEffect = s.bgfx.effect,
                bgfxStrength = s.bgfx.strength,
                colors = s.colors,
                // 全局背景图
                wallpaperMode = s.wallpaper.mode,
                wallpaperRef = s.wallpaper.ref,
                wallpaperPreset = s.wallpaper.preset,
                wallpaperColor = s.wallpaper.color,
                wallpaperOverlay = s.wallpaper.overlay,
                wallpaperBlur = s.wallpaper.blur,
                // 桌面小组件
                widgetBg = s.widget.bg,
                widgetText = s.widget.text,
                widgetAccent = s.widget.accent,
                widgetRadiusScale = s.widget.radiusScale,
                widgetDensity = s.widget.density,
                widgetLayout = s.widget.layout,
                // 应用图标包
                iconPackId = s.iconPack.id,
                iconGlyphStyle = s.iconPack.glyphStyle,
                iconTint = s.iconPack.tint,
                iconOverrides = s.iconPack.overrides.filter { (k, _) -> k.isNotBlank() },
                iconGlyphOverrides = s.iconPack.glyphs.filter { (k, v) -> k.isNotBlank() && v.isNotBlank() },
                // 度量/形状规范：写全量归一化变量表，保证切主题时尺寸/圆角/阴影完整复位
                metrics = s.metrics.all(),
                componentOverrides = s.components,
            )
        }
    }
}
