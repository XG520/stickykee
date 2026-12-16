package cn.stickykee.nativeapp.common.theme

import kotlinx.serialization.Serializable

/**
 * 主题包（ThemeSpec）：一次主题切换的完整描述 —— 配色 + 图标样式 + 字体 + 动效 + 背景特效
 * + 全局背景图 + 桌面小组件 + 图标包 + 商店元数据。
 *
 * 兼容口径（版本管理要求，见《主题系统开发规范》§5）：
 *  - 与 Web 端 `user_prefs.saved_themes` 历史记录兼容（id/name/colors/bgFx/bgFxStrength）；
 *  - 所有新增字段均带默认值；旧记录缺失新维度时取默认值，仍可读、可继续应用；
 *  - [specVersion] 标识主题包遵循的规范版本，客户端按 [minSpecVersion] 判定兼容性。
 */
@Serializable
data class ThemeSpec(
    val id: String = "",
    val name: String = "",
    val author: String = "",
    /** 主题包版本：单调递增，用于「版本更新与重新应用」判断 */
    val version: Int = 1,
    /** 遵循的主题规范版本（见 ThemeManifest.SPEC_VERSION） */
    val specVersion: Int = ThemeManifest.SPEC_VERSION,
    /** 运行该主题所需的最低客户端规范版本 */
    val minSpecVersion: Int = 1,
    val category: String = ThemeCatalog.CATEGORY_DEFAULT,
    /** 热门推荐标记：主题商店首页优先展示 */
    val hot: Boolean = false,
    /** light | dark | system（与 ThemeConfig.mode 同一套取值） */
    val mode: String = "system",
    /** 强调色 key，见 ui.theme.ThemeAccents */
    val accent: String = "amber",
    /** 配色覆盖：key = Palette 字段名（见 PALETTE_KEYS），value = #RRGGBB / #AARRGGBB */
    val colors: Map<String, String> = emptyMap(),
    val icon: IconStyleSpec = IconStyleSpec(),
    val font: FontStyleSpec = FontStyleSpec(),
    val motion: MotionStyleSpec = MotionStyleSpec(),
    val bgfx: BgfxSpec = BgfxSpec(),
    // ---- 全维度资源（要求②：全局背景图 / 应用图标 / 桌面小组件）----
    val wallpaper: WallpaperSpec = WallpaperSpec(),
    val widget: WidgetStyleSpec = WidgetStyleSpec(),
    val iconPack: IconPackSpec = IconPackSpec(),
    /**
     * 度量/形状规范变量表（统一变量定义）：圆角、间距、行高、控件尺寸、阴影层级、状态层、
     * 图标线宽等全部样式参数。未声明的变量取 [MetricKeys.DEFAULTS]。
     */
    val metrics: MetricStyleSpec = MetricStyleSpec(),
    /** 组件级覆盖规则：组件名 → (变量 key → 值)。优先级高于 [metrics]，供精细微调 */
    val components: Map<String, Map<String, Float>> = emptyMap(),
    // ---- 商店元数据（要求③：在线目录 / 推荐排序 / 下载校验）----
    val summary: String = "",
    val tags: List<String> = emptyList(),
    val downloads: Long = 0L,
    val rating: Double = 0.0,
    /** ISO 日期 yyyy-MM-dd，用于「最新上架」排序 */
    val updatedAt: String = "",
    /** 封面资源：包内相对路径（preview/cover.webp）或在线 URL */
    val cover: String = "",
    val previews: List<String> = emptyList(),
    /** 主题包体积（字节），商店展示与下载空间预检 */
    val sizeBytes: Long = 0L,
    /** sha256 完整性校验（下载后比对），空串表示不校验 */
    val checksum: String = "",
    /** 在线下载地址（相对服务端 /api/v1/themes/... 或绝对 URL）；空 = 仅内置/本地 */
    val downloadUrl: String = "",
) {

    /** 兼容性：客户端规范版本须 >= 主题包要求的最低版本 */
    fun isCompatible(clientSpecVersion: Int = ThemeManifest.SPEC_VERSION): Boolean =
        clientSpecVersion >= minSpecVersion

    /** 归一化：未知 key 回退默认，数值夹到规范区间（主题包/自定义主题入库前都要走这一步） */
    fun normalized(): ThemeSpec = copy(
        id = id.trim(),
        version = version.coerceAtLeast(1),
        minSpecVersion = minSpecVersion.coerceAtLeast(1),
        colors = colors.filter { it.key in PALETTE_KEYS && ColorHex.parse(it.value) != null },
        icon = icon.normalized(),
        font = font.normalized(),
        motion = motion.normalized(),
        bgfx = bgfx.normalized(),
        wallpaper = wallpaper.normalized(),
        widget = widget.normalized(),
        iconPack = iconPack.normalized(),
        metrics = metrics.normalized(),
        components = components.mapValues { (_, vars) ->
            vars.filter { (k, v) -> k in MetricKeys.RANGES && v.isFinite() }
                .mapValues { (k, v) -> v.coerceIn(MetricKeys.RANGES.getValue(k).start, MetricKeys.RANGES.getValue(k).endInclusive) }
        }.filter { it.value.isNotEmpty() },
        downloads = downloads.coerceAtLeast(0L),
        rating = rating.coerceIn(0.0, 5.0),
        sizeBytes = sizeBytes.coerceAtLeast(0L),
        tags = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(8),
        previews = previews.filter { it.isNotBlank() }.take(6),
    )

    /** 解析后的覆盖色（ARGB Long），只保留合法 hex；非法条目丢弃，不影响其余颜色 */
    fun paletteOverrides(): Map<String, Long> =
        colors.mapNotNull { (key, value) -> ColorHex.parse(value)?.let { key to it } }.toMap()
}

/**
 * 全局背景图/背景色（要求②）：
 *  - [mode] = none 时保持主题配色渐变背景（默认，完全向后兼容）；
 *  - [mode] = preset 时用内置程序化壁纸（不占包体，见 [PRESETS]）；
 *  - [mode] = image 时用 [ref]：包内 `wallpaper/home.webp`，下载后为本地缓存绝对路径；
 *  - [overlay] 为内容可读性遮罩（0..80），[blur] 为虚化强度（0..40）。
 */
@Serializable
data class WallpaperSpec(
    val mode: String = MODE_NONE,
    /** 包内相对路径 / 在线 URL / 本地缓存绝对路径 */
    val ref: String = "",
    /** preset 模式的图案 key */
    val preset: String = "",
    /** 纯色/渐变兜底色（合法 hex），空 = 用调色板 washTop */
    val color: String = "",
    /** 内容遮罩透明度 0..80（%） */
    val overlay: Int = 0,
    /** 虚化 0..40（px 口径，由渲染层换算） */
    val blur: Int = 0,
) {
    fun normalized(): WallpaperSpec = WallpaperSpec(
        mode = if (mode in MODES) mode else MODE_NONE,
        ref = ref.trim(),
        preset = if (preset in ALL_PRESETS) preset else "",
        color = if (ColorHex.parse(color) != null) color.trim() else "",
        overlay = overlay.coerceIn(0, 80),
        blur = blur.coerceIn(0, 40),
    )

    companion object {
        const val MODE_NONE = "none"
        const val MODE_PRESET = "preset"
        const val MODE_IMAGE = "image"
        val MODES = listOf(MODE_NONE, MODE_PRESET, MODE_IMAGE)
        /** 内置程序化壁纸：不占包体、无网络也能即时切换（预加载即常量，见《规范》§3.3） */
        /** 静态图案：极光 / 暮色 / 网格 / 纸感 / 海浪 */
        val PRESETS = listOf("aurora", "dusk", "grid", "paper", "waves")
        /**
         * 动态图案：渲染层以帧时钟驱动（纯绘制、无资源、无网络）。
         * 主题的 motion.scale = 0 时自动降级为首帧静态画面，不做动画。
         */
        val ANIMATED_PRESETS = listOf(
            "starlight", "sakura", "neon", "ink", "sunrise", "bamboo", "bokeh", "aurora-flow", "sky",
        )
        val ALL_PRESETS = PRESETS + ANIMATED_PRESETS
    }
}

/**
 * 桌面小组件主题（要求②）：视觉（背景/文字/强调/圆角）+ 布局（密度/排布）。
 * 颜色字段为空时回退 `LocalPalette`，保证不配也能用；所有字段走 [normalized] 夹取。
 */
@Serializable
data class WidgetStyleSpec(
    /** 组件背景：合法 hex 或空（回退 palette） */
    val bg: String = "",
    /** 主文字色 */
    val text: String = "",
    /** 强调色（时间/数值高亮） */
    val accent: String = "",
    /** 圆角倍率 0.5..2.0（乘 DesignTokens.radiusCard） */
    val radiusScale: Double = 1.0,
    /** 布局密度：compact | standard | relaxed */
    val density: String = DENSITY_STANDARD,
    /** 排布：stack（上下）| row（左右）| auto */
    val layout: String = LAYOUT_AUTO,
) {
    fun normalized(): WidgetStyleSpec = WidgetStyleSpec(
        bg = if (ColorHex.parse(bg) != null) bg.trim() else "",
        text = if (ColorHex.parse(text) != null) text.trim() else "",
        accent = if (ColorHex.parse(accent) != null) accent.trim() else "",
        radiusScale = radiusScale.coerceIn(0.5, 2.0),
        density = if (density in DENSITIES) density else DENSITY_STANDARD,
        layout = if (layout in LAYOUTS) layout else LAYOUT_AUTO,
    )

    companion object {
        const val DENSITY_COMPACT = "compact"
        const val DENSITY_STANDARD = "standard"
        const val DENSITY_RELAXED = "relaxed"
        val DENSITIES = listOf(DENSITY_COMPACT, DENSITY_STANDARD, DENSITY_RELAXED)
        const val LAYOUT_STACK = "stack"
        const val LAYOUT_ROW = "row"
        const val LAYOUT_AUTO = "auto"
        val LAYOUTS = listOf(LAYOUT_STACK, LAYOUT_ROW, LAYOUT_AUTO)
    }
}

/**
 * 应用图标包（要求②）：桌面/功能入口图标的视觉资源契约。
 * [glyphStyle] 切换字形风格（filled/outlined/rounded，由渲染层映射到 ImageVector 集），
 * [tint] 为统一染色（合法 hex，空 = 沿用语义域色），[overrides] 为 appId → 资源名映射
 * （资源须位于包内 `icons/` 且遵守 [ThemeManifest.RESOURCE_NAME_PATTERN]）。
 */
@Serializable
data class IconPackSpec(
    val id: String = "",
    val glyphStyle: String = GLYPH_OUTLINED,
    val tint: String = "",
    /** key = appId / entity domain，value = 包内 icons/ 下的资源名（或内置字形名） */
    val overrides: Map<String, String> = emptyMap(),
    /** 单图标字形替换：key = appId / domain，value = 内置字形名（见 app 侧 ThemeGlyphs） */
    val glyphs: Map<String, String> = emptyMap(),
) {
    fun normalized(): IconPackSpec = IconPackSpec(
        id = id.trim(),
        glyphStyle = if (glyphStyle in GLYPH_STYLES) glyphStyle else GLYPH_OUTLINED,
        tint = if (ColorHex.parse(tint) != null) tint.trim() else "",
        overrides = overrides.filter { (k, v) ->
            k.isNotBlank() && ThemeManifest.isValidResourceName(v)
        },
        glyphs = glyphs.filter { (k, v) -> k.isNotBlank() && v.isNotBlank() },
    )

    companion object {
        const val GLYPH_FILLED = "filled"
        const val GLYPH_OUTLINED = "outlined"
        const val GLYPH_ROUNDED = "rounded"
        val GLYPH_STYLES = listOf(GLYPH_FILLED, GLYPH_OUTLINED, GLYPH_ROUNDED)
    }
}

/** Palette 字段名清单（与 app 模块 ui.theme.Palette 字段一一对应），主题覆盖只接受这些 key */
val PALETTE_KEYS = listOf(
    "bgBase", "bgGlass1", "bgGlass2", "hairline", "hairlineHi",
    "accent", "accentSoft", "accentInk", "accentPale", "onAccent",
    "textHi", "textMid", "textLow", "ok", "warn", "err", "info", "scrim",
    "washTop", "washBottom", "cardBg", "divider", "pressOverlay", "rowIcon",
    "flatBackground", "segmentTrack", "toggleKnob",
)

/** 图标样式维度：形状 / 圆角 / 尺寸缩放 / 名称标签位置（HyperOS 默认名称在图标下方） */
@Serializable
data class IconStyleSpec(
    val shape: String = SHAPE_SQUIRCLE,
    /** 圆角半径（dp），基准值同 LauncherMetrics.radius = 14 */
    val radius: Int = 14,
    /** 相对基准图标尺寸的缩放 */
    val scale: Double = 1.0,
    val label: String = LABEL_BELOW,
) {
    fun normalized(): IconStyleSpec = IconStyleSpec(
        shape = if (shape in SHAPES) shape else SHAPE_SQUIRCLE,
        radius = radius.coerceIn(0, 26),
        scale = scale.coerceIn(0.6, 1.4),
        label = if (label in LABELS) label else LABEL_BELOW,
    )

    companion object {
        const val SHAPE_SQUIRCLE = "squircle"
        const val SHAPE_CIRCLE = "circle"
        const val SHAPE_SQUARE = "square"
        const val SHAPE_ROUNDED = "rounded"
        const val LABEL_BELOW = "below"
        const val LABEL_NONE = "none"

        val SHAPES = listOf(SHAPE_SQUIRCLE, SHAPE_CIRCLE, SHAPE_SQUARE, SHAPE_ROUNDED)
        val LABELS = listOf(LABEL_BELOW, LABEL_NONE)
    }
}

/** 字体风格维度：字族 + 字号缩放（HyperOS 只用 400/500/700 三档字重，字重随字族映射） */
@Serializable
data class FontStyleSpec(
    val family: String = FAMILY_SYSTEM,
    val scale: Double = 1.0,
    /** light | regular | medium | semibold：全局字重档，映射到 Compose FontWeight */
    val weight: String = WEIGHT_REGULAR,
) {
    fun normalized(): FontStyleSpec = FontStyleSpec(
        family = if (family in FAMILIES) family else FAMILY_SYSTEM,
        scale = scale.coerceIn(0.8, 1.6),
        weight = if (weight in WEIGHTS) weight else WEIGHT_REGULAR,
    )

    companion object {
        const val FAMILY_SYSTEM = "system"
        const val FAMILY_SANS = "sans"
        const val FAMILY_SERIF = "serif"
        const val FAMILY_MONO = "mono"
        const val FAMILY_ROUNDED = "rounded"

        const val WEIGHT_LIGHT = "light"
        const val WEIGHT_REGULAR = "regular"
        const val WEIGHT_MEDIUM = "medium"
        const val WEIGHT_SEMIBOLD = "semibold"

        val FAMILIES = listOf(FAMILY_SYSTEM, FAMILY_SANS, FAMILY_SERIF, FAMILY_MONO, FAMILY_ROUNDED)
        val WEIGHTS = listOf(WEIGHT_LIGHT, WEIGHT_REGULAR, WEIGHT_MEDIUM, WEIGHT_SEMIBOLD)
    }
}

/** 动效维度：时长缩放（0 = 关闭动效）+ 缓动曲线 */
@Serializable
data class MotionStyleSpec(
    val scale: Double = 1.0,
    val easing: String = EASING_STANDARD,
) {
    val enabled: Boolean get() = scale > 0.0

    /** 实际时长：按缩放后的毫秒（关闭动效返回 0，与系统 reduced-motion 口径一致） */
    fun duration(baseMs: Int): Int = (baseMs * scale).toInt()

    fun normalized(): MotionStyleSpec = MotionStyleSpec(
        scale = scale.coerceIn(0.0, 1.5),
        easing = if (easing in EASINGS) easing else EASING_STANDARD,
    )

    companion object {
        const val EASING_STANDARD = "standard"
        const val EASING_DECELERATE = "decelerate"
        const val EASING_ACCELERATE = "accelerate"
        const val EASING_LINEAR = "linear"
        /** MD3 emphasized（HyperCeiler 强调曲线）：状态层 / 转场用 */
        const val EASING_EMPHASIZED = "emphasized"

        val EASINGS = listOf(EASING_STANDARD, EASING_DECELERATE, EASING_ACCELERATE, EASING_LINEAR, EASING_EMPHASIZED)
    }
}

/** 背景特效维度（与 Web 端 bgfx 键对齐）：none | blur | tint | gradient */
@Serializable
data class BgfxSpec(
    val effect: String = "none",
    val strength: Int = 0,
) {
    fun normalized(): BgfxSpec = BgfxSpec(
        effect = if (effect in EFFECTS) effect else "none",
        strength = strength.coerceIn(0, 100),
    )

    companion object {
        val EFFECTS = listOf("none", "blur", "tint", "gradient")
    }
}
