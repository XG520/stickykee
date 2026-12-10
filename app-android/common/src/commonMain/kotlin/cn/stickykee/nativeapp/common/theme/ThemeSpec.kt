package cn.stickykee.nativeapp.common.theme

import kotlinx.serialization.Serializable

/**
 * 主题包（ThemeSpec）：一次主题切换的完整描述 —— 配色 + 图标样式 + 字体 + 动效 + 背景特效。
 * 与 Web 端 `user_prefs.saved_themes` 记录兼容（id/name/colors/bgFx/bgFxStrength），
 * 新增维度在旧记录缺失时取默认值，保证历史主题仍可读、可继续应用。
 */
@Serializable
data class ThemeSpec(
    val id: String = "",
    val name: String = "",
    val author: String = "",
    /** 主题包版本：单调递增，用于「版本更新与重新应用」判断 */
    val version: Int = 1,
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
) {

    /** 归一化：未知 key 回退默认，数值夹到规范区间（主题包/自定义主题入库前都要走这一步） */
    fun normalized(): ThemeSpec = copy(
        version = version.coerceAtLeast(1),
        colors = colors.filter { it.key in PALETTE_KEYS && ColorHex.parse(it.value) != null },
        icon = icon.normalized(),
        font = font.normalized(),
        motion = motion.normalized(),
        bgfx = bgfx.normalized(),
    )

    /** 解析后的覆盖色（ARGB Long），只保留合法 hex；非法条目丢弃，不影响其余颜色 */
    fun paletteOverrides(): Map<String, Long> =
        colors.mapNotNull { (key, value) -> ColorHex.parse(value)?.let { key to it } }.toMap()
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
) {
    fun normalized(): FontStyleSpec = FontStyleSpec(
        family = if (family in FAMILIES) family else FAMILY_SYSTEM,
        scale = scale.coerceIn(0.8, 1.6),
    )

    companion object {
        const val FAMILY_SYSTEM = "system"
        const val FAMILY_SANS = "sans"
        const val FAMILY_SERIF = "serif"
        const val FAMILY_MONO = "mono"
        const val FAMILY_ROUNDED = "rounded"

        val FAMILIES = listOf(FAMILY_SYSTEM, FAMILY_SANS, FAMILY_SERIF, FAMILY_MONO, FAMILY_ROUNDED)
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
