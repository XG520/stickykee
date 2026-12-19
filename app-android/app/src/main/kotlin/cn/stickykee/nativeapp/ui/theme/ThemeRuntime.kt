package cn.stickykee.nativeapp.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.model.ThemeConfig
import cn.stickykee.nativeapp.common.theme.ColorHex
import cn.stickykee.nativeapp.common.theme.IconPackSpec
import cn.stickykee.nativeapp.common.theme.MetricKeys
import cn.stickykee.nativeapp.common.theme.MetricStyleSpec
import cn.stickykee.nativeapp.common.theme.PALETTE_KEYS
import cn.stickykee.nativeapp.common.theme.WallpaperSpec
import cn.stickykee.nativeapp.common.theme.WidgetStyleSpec

/**
 * 主题运行时：把主题配置（主题包解析结果）换算成 Compose 可用的视图。
 *
 * DesignTokens / Motion / IconSpec 都从这里取值，因此主题切换后组件读到的就是新值 ——
 * 实时生效，不需要重启应用。视图用 snapshot state 持有：读取即订阅，值变化触发重组。
 *
 * 主题可替换的维度：配色 / 图标样式 / 字体 / 动效 / 背景特效 / 全维度资源 /
 * 度量与形状规范（[MetricView]）。后者让圆角、间距、行高、控件尺寸、阴影层级、状态层、
 * 图标线宽等也由主题包的统一变量表驱动 —— 系统默认主题即飞牛 fnOS 规范。
 */
object ThemeRuntime {

    var view: ThemeView by mutableStateOf(ThemeView.DEFAULT)
        private set

    private var wallpaperBitmapState: ImageBitmap? by mutableStateOf(null)

    /**
     * 在线壁纸解码后的位图（要求④「资源预加载」）：由 ThemeResourceCache 在应用主题前
     * 异步解码并写入；读取即订阅，解码完成当帧背景即时刷新，切换过程不卡顿。
     * 纯 preset / none 主题为 null，不触发任何 IO。
     */
    val wallpaperBitmap: ImageBitmap? get() = wallpaperBitmapState

    /** 应用主题：同值不重复赋值，避免无谓重组 */
    fun apply(config: ThemeConfig) {
        // 天气主题启用时，主题包写死的浅色小组件底色/文字色不再适用（会与天气深色玻璃界面打架），
        // 这里置空让所有卡片回退到天气融合调色板，由各卡片统一走 LocalPalette。
        val weatherEnabled = cn.stickykee.nativeapp.ui.weather.WeatherThemeRuntime.enabled
        val next = resolveTheme(config, weatherEnabled)
        if (next != view) view = next
    }

    /** 资源缓存层写入解码结果（null = 清除上一主题的位图，避免串图） */
    fun setWallpaperBitmap(bitmap: ImageBitmap?) {
        if (wallpaperBitmapState !== bitmap) wallpaperBitmapState = bitmap
    }

    fun reset() {
        view = ThemeView.DEFAULT
        wallpaperBitmapState = null
    }

    /**
     * 生效调色板：先按明暗 + 强调色推导基础盘，再逐字段覆盖主题包的合法 hex。
     * 显式覆盖优先于强调色推导（自定义主题里用户指定的颜色必须胜出）。
     */
    fun palette(config: ThemeConfig, base: Palette, dark: Boolean): Palette {
        var p = paletteFor(base, config.accent, dark)
        for ((key, value) in config.colors) {
            val argb = ColorHex.parse(value)
            if (key in PALETTE_KEYS && argb != null) p = overridePaletteField(p, key, Color(argb))
        }
        return p
    }

    private fun overridePaletteField(p: Palette, key: String, color: Color): Palette = when (key) {
        "bgBase" -> p.copy(bgBase = color)
        "bgGlass1" -> p.copy(bgGlass1 = color)
        "bgGlass2" -> p.copy(bgGlass2 = color)
        "hairline" -> p.copy(hairline = color)
        "hairlineHi" -> p.copy(hairlineHi = color)
        "accent" -> p.copy(accent = color)
        "accentSoft" -> p.copy(accentSoft = color)
        "accentInk" -> p.copy(accentInk = color)
        "accentPale" -> p.copy(accentPale = color)
        "onAccent" -> p.copy(onAccent = color)
        "textHi" -> p.copy(textHi = color)
        "textMid" -> p.copy(textMid = color)
        "textLow" -> p.copy(textLow = color)
        "ok" -> p.copy(ok = color)
        "warn" -> p.copy(warn = color)
        "err" -> p.copy(err = color)
        "info" -> p.copy(info = color)
        "scrim" -> p.copy(scrim = color)
        "washTop" -> p.copy(washTop = color)
        "washBottom" -> p.copy(washBottom = color)
        "cardBg" -> p.copy(cardBg = color)
        "divider" -> p.copy(divider = color)
        "pressOverlay" -> p.copy(pressOverlay = color)
        "rowIcon" -> p.copy(rowIcon = color)
        "flatBackground" -> p.copy(flatBackground = color)
        "segmentTrack" -> p.copy(segmentTrack = color)
        "toggleKnob" -> p.copy(toggleKnob = color)
        else -> p
    }
}

/** 主题解析后的不可变视图：组件通过 DesignTokens / Motion / IconSpec / ThemeResources 间接读取 */
data class ThemeView(
    val type: TypeView,
    val motion: MotionView,
    val icon: IconView,
    val bgfx: BgfxView,
    /** 全维度资源：全局背景图 / 桌面小组件 / 应用图标包 */
    val resources: ResourceView = ResourceView.DEFAULT,
    /** 统一度量/形状变量表：圆角、间距、尺寸、阴影、状态层、图标线宽 */
    val metrics: MetricView = MetricView.DEFAULT,
) {
    companion object {
        val DEFAULT = ThemeView(
            TypeView.DEFAULT, MotionView.DEFAULT, IconView.DEFAULT, BgfxView.DEFAULT,
            ResourceView.DEFAULT, MetricView.DEFAULT,
        )
    }
}

/**
 * 度量视图（要求 4/8）：持有全量变量表 + 组件级覆盖表，渲染层只读它。
 * 所有数值以 [MetricKeys] 的 key 索引，新增变量无需改动本类。
 *
 * 优先级：组件覆盖 > 主题变量表 > 默认规范（飞牛）。
 * 读取发生在 @Composable 组合期间，因此主题切换时尺寸/圆角/阴影与配色同步实时生效。
 */
data class MetricView(
    val vars: Map<String, Float> = MetricKeys.DEFAULTS,
    val overrides: Map<String, Map<String, Float>> = emptyMap(),
) {
    /** 原始数值（组件覆盖优先） */
    fun raw(key: String, component: String? = null): Float =
        (if (component != null) overrides[component]?.get(key) else null)
            ?: vars[key]
            ?: MetricKeys.DEFAULTS[key]
            ?: 0f

    /** dp 值（距离/尺寸类变量） */
    fun dp(key: String, component: String? = null): Dp = raw(key, component).dp

    /** 无单位值（状态层 alpha / 曲率 / 分段填充 alpha） */
    fun unit(key: String, component: String? = null): Float = raw(key, component)

    companion object { val DEFAULT = MetricView() }
}

/**
 * 资源视图（要求②）：把 ThemeConfig 的资源字段解析成渲染层可直接用的值。
 * 颜色为 nullable —— 空表示「回退 LocalPalette」，保证主题不配资源时视觉不劣化。
 * 与字体/动效一样是 snapshot state 的一部分，读取即订阅 → 主题切换即时生效。
 */
data class ResourceView(
    val wallpaper: WallpaperView = WallpaperView.DEFAULT,
    val widget: WidgetView = WidgetView.DEFAULT,
    val iconPack: IconPackView = IconPackView.DEFAULT,
) {
    companion object {
        val DEFAULT = ResourceView()
    }
}

/** 全局背景：mode=none 时沿用配色渐变；preset 走程序化壁纸；image 用缓存解码后的位图 */
data class WallpaperView(
    val mode: String = WallpaperSpec.MODE_NONE,
    val preset: String = "",
    val ref: String = "",
    val color: Color? = null,
    /** 0..1 的内容遮罩（保证文字可读） */
    val overlay: Float = 0f,
    val blur: Int = 0,
) {
    val active: Boolean get() = mode != WallpaperSpec.MODE_NONE
    val isImage: Boolean get() = mode == WallpaperSpec.MODE_IMAGE && ref.isNotBlank()

    companion object { val DEFAULT = WallpaperView() }
}

/** 桌面小组件：颜色空值回退 palette，圆角倍率/密度/排布为结构微调 */
data class WidgetView(
    val bg: Color? = null,
    val text: Color? = null,
    val accent: Color? = null,
    val radiusScale: Double = 1.0,
    val density: String = WidgetStyleSpec.DENSITY_STANDARD,
    val layout: String = WidgetStyleSpec.LAYOUT_AUTO,
) {
    companion object { val DEFAULT = WidgetView() }
}

/** 应用图标包：统一染色 / 字形风格 / 资源覆盖映射 / 单图标字形替换 */
data class IconPackView(
    val id: String = "",
    val glyphStyle: String = IconPackSpec.GLYPH_OUTLINED,
    val tint: Color? = null,
    val overrides: Map<String, String> = emptyMap(),
    /** key = appId / domain，value = 内置字形名（ThemeGlyphs） */
    val glyphs: Map<String, String> = emptyMap(),
) {
    /** 单图标字形名（空 = 跟随默认字形） */
    fun glyphOf(key: String): String? = glyphs[key]

    companion object { val DEFAULT = IconPackView() }
}

/** 字重档 → FontWeight 偏移量（在基准字重上平移，非替换，保证层级关系不丢） */
private fun weightDelta(key: String): Int = when (key) {
    "light" -> -200
    "medium" -> 100
    "semibold" -> 200
    else -> 0
}

private fun shiftWeight(w: FontWeight, delta: Int): FontWeight =
    if (delta == 0) w else FontWeight((w.weight + delta).coerceIn(200, 900))

private fun hexColor(raw: String): Color? = ColorHex.parse(raw)?.let { Color(it) }

/** 字体风格视图：字号按 scale 等比缩放（字重口径不变），字族按 key 映射到可用字族 */
data class TypeView(
    val fontXL: TextStyle,
    val fontLG: TextStyle,
    val fontMD: TextStyle,
    val fontSM: TextStyle,
    val fontXS: TextStyle,
    val family: FontFamily,
    /** 数字/金额字族：主题未指定字族时保持等宽（数字对齐），指定后跟随主题 */
    val moneyFamily: FontFamily = FontFamily.Monospace,
) {
    fun scaled(scale: Double): TypeView {
        if (scale == 1.0) return this
        val f = scale.toFloat()
        return copy(
            fontXL = fontXL.copy(fontSize = fontXL.fontSize * f),
            fontLG = fontLG.copy(fontSize = fontLG.fontSize * f),
            fontMD = fontMD.copy(fontSize = fontMD.fontSize * f),
            fontSM = fontSM.copy(fontSize = fontSM.fontSize * f),
            fontXS = fontXS.copy(fontSize = fontXS.fontSize * f),
        )
    }

    fun withFamily(family: FontFamily): TypeView = copy(
        family = family,
        fontXL = fontXL.copy(fontFamily = family),
        fontLG = fontLG.copy(fontFamily = family),
        fontMD = fontMD.copy(fontFamily = family),
        fontSM = fontSM.copy(fontFamily = family),
        fontXS = fontXS.copy(fontFamily = family),
    )

    /** 全局字重档（light / regular / medium / semibold）：在基准字重上平移，保留标题/正文层级差 */
    fun withWeight(key: String): TypeView {
        val d = weightDelta(key)
        if (d == 0) return this
        fun w(t: TextStyle) = t.copy(fontWeight = shiftWeight(t.fontWeight ?: FontWeight.Normal, d))
        return copy(fontXL = w(fontXL), fontLG = w(fontLG), fontMD = w(fontMD), fontSM = w(fontSM), fontXS = w(fontXS))
    }

    companion object {
        val DEFAULT = TypeView(
            fontXL = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Medium),
            fontLG = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Medium),
            fontMD = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Normal),
            fontSM = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium),
            fontXS = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal),
            family = FontFamily.Default,
        )

        fun familyOf(key: String): FontFamily = when (key) {
            "sans" -> FontFamily.SansSerif
            "serif" -> FontFamily.Serif
            "mono" -> FontFamily.Monospace
            // 「手写」原来映射 FontFamily.Cursive —— Android 的 cursive 只有拉丁字形，
            // 中文全部掉字（只剩英文可读）。改成内置的 LXGW 文楷（楷体手写感 + 全中文覆盖）。
            "rounded" -> HandwritingFamily
            else -> FontFamily.Default
        }

        /** 内置手写体（LXGW 文楷，OFL）：拉丁与中文都有字形，切到「手写」不再缺字 */
        val HandwritingFamily: FontFamily by lazy {
            FontFamily(Font(cn.stickykee.nativeapp.R.font.lxgw_wenkai))
        }
    }
}

/** 动效视图：时长 = 基准时长 × 缩放（缩放为 0 即关闭动效，与系统 reduced-motion 同一口径） */
data class MotionView(
    val pressIn: Int,
    val pressOut: Int,
    val toggleTrack: Int,
    val toggleKnob: Int,
    val segment: Int,
    val pageEnter: Int,
    val pageExit: Int,
    val standard: Easing,
    val decelerate: Easing,
    val accelerate: Easing,
    val easing: Easing,
    /** MD3 emphasized-decelerating（HyperCeiler 强调曲线）：状态层、转场、分段滑块 */
    val emphasized: Easing = EMPHASIZED,
    val scale: Double = 1.0,
) {
    /** 组件自定义基准时长（如桌面 pop 220ms）也走同一条主题缩放规则 */
    fun ms(baseMs: Int): Int {
        if (baseMs <= 0 || scale <= 0.0) return 0
        if (!scale.isFinite()) return baseMs
        val duration = baseMs * scale
        if (!duration.isFinite()) return baseMs
        return duration.toInt().coerceAtLeast(0)
    }

    fun scaled(scale: Double): MotionView {
        val safeScale = when {
            !scale.isFinite() -> 1.0
            scale < 0.0 -> 0.0
            scale > 1.5 -> 1.5
            else -> scale
        }
        if (safeScale == 1.0) return this.copy(scale = 1.0)
        val f = safeScale.toFloat()
        return copy(
            pressIn = (BASE[0] * f).toInt(),
            pressOut = (BASE[1] * f).toInt(),
            toggleTrack = (BASE[2] * f).toInt(),
            toggleKnob = (BASE[3] * f).toInt(),
            segment = (BASE[4] * f).toInt(),
            pageEnter = (BASE[5] * f).toInt(),
            pageExit = (BASE[6] * f).toInt(),
            scale = safeScale,
        )
    }

    companion object {
        val BASE = intArrayOf(120, 160, 200, 240, 240, 280, 240)

        val STANDARD = CubicBezierEasing(0.2f, 0f, 0.0f, 1f)
        val DECELERATE = CubicBezierEasing(0f, 0f, 0.2f, 1f)
        val ACCELERATE = CubicBezierEasing(0.4f, 0f, 1f, 1f)
        /** MD3 emphasized-decelerating：起步快、收尾稳，HyperOS 转场与状态层的观感来自它 */
        val EMPHASIZED = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

        val DEFAULT = MotionView(120, 160, 200, 240, 240, 280, 240, STANDARD, DECELERATE, ACCELERATE, STANDARD)

        fun easingOf(key: String): Easing = when (key) {
            "decelerate" -> DECELERATE
            "accelerate" -> ACCELERATE
            "linear" -> LinearEasing
            "emphasized" -> EMPHASIZED
            else -> STANDARD
        }
    }
}

/** 图标样式视图：形状 + 圆角 + 标签显隐（网格几何不受影响，仅视觉形状变化） */
data class IconView(
    val shapeKey: String,
    val radius: Dp,
    val scale: Double,
    val showLabel: Boolean,
    val shape: Shape,
) {
    companion object {
        val DEFAULT = IconView("squircle", 14.dp, 1.0, true, RoundedCornerShape(14.dp))

        fun shapeOf(key: String, radius: Dp): Shape = when (key) {
            "circle" -> CircleShape
            "square" -> RoundedCornerShape(0.dp)
            else -> RoundedCornerShape(radius)
        }
    }
}

/** 背景特效视图：effect + 强度（alpha 0..1），none 时等效无特效 */
data class BgfxView(
    val effect: String,
    val strength: Int,
    val alpha: Float,
) {
    val active: Boolean get() = effect != "none" && alpha > 0f

    companion object {
        val DEFAULT = BgfxView("none", 0, 0f)
    }
}

private fun normalizedMotionScale(value: Double): Double = when {
    !value.isFinite() -> 1.0
    value < 0.0 -> 0.0
    value > 1.5 -> 1.5
    else -> value
}

/** ThemeConfig → ThemeView（纯映射，可单测）；weatherEnabled = 天气主题融合模式（丢弃主题包写死的小组件配色） */
fun resolveTheme(config: ThemeConfig, weatherEnabled: Boolean = false): ThemeView {
    val type = TypeView.DEFAULT
        .withFamily(TypeView.familyOf(config.fontFamily))
        .withWeight(config.fontWeight)
        .scaled(config.fontScale)
        .let { if (config.fontFamily == "system") it else it.copy(moneyFamily = it.family) }

    val motionScale = normalizedMotionScale(config.motionScale)
    val motion = MotionView.DEFAULT
        .scaled(motionScale)
        .copy(easing = MotionView.easingOf(config.motionEasing))

    val radius = config.iconRadius.dp
    val icon = IconView(
        shapeKey = config.iconShape,
        radius = radius,
        scale = config.iconScale,
        showLabel = config.iconLabel != "none",
        shape = IconView.shapeOf(config.iconShape, radius),
    )

    val bgfx = BgfxView(config.bgfxEffect, config.bgfxStrength, config.bgfxStrength / 100f)

    val resources = ResourceView(
        wallpaper = WallpaperView(
            mode = config.wallpaperMode,
            preset = config.wallpaperPreset,
            ref = config.wallpaperRef,
            color = hexColor(config.wallpaperColor),
            overlay = config.wallpaperOverlay / 100f,
            blur = config.wallpaperBlur,
        ),
        widget = WidgetView(
            bg = if (weatherEnabled) null else hexColor(config.widgetBg),
            text = if (weatherEnabled) null else hexColor(config.widgetText),
            accent = if (weatherEnabled) null else hexColor(config.widgetAccent),
            radiusScale = config.widgetRadiusScale,
            density = config.widgetDensity,
            layout = config.widgetLayout,
        ),
        iconPack = IconPackView(
            id = config.iconPackId,
            glyphStyle = config.iconGlyphStyle,
            tint = hexColor(config.iconTint),
            overrides = config.iconOverrides,
            glyphs = config.iconGlyphOverrides,
        ),
    )
    val metrics = MetricView(
        // 与 ThemeStore.configFromSpec 写入的口径一致：未知 key 丢弃、越界值夹到区间
        vars = MetricStyleSpec(config.metrics).normalized().all(),
        overrides = config.componentOverrides.mapValues { (_, vars) ->
            MetricStyleSpec(vars).normalized().vars
        }.filter { it.value.isNotEmpty() },
    )
    return ThemeView(type, motion, icon, bgfx, resources, metrics)
}
