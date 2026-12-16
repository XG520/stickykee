package cn.stickykee.weathertheme.theme

/** 天空与前景的完整配色（ARGB 整数，纯 Kotlin，便于单测）。 */
data class ThemePalette(
    val skyTop: Int,
    val skyMid: Int,
    val skyBottom: Int,
    val accent: Int,
    val textHi: Int,
    val textLow: Int,
    val cloud: Int,
    val precip: Int,
    val orb: Int,
    val orbGlow: Int,
    val star: Int,
    val panel: Int,
)

enum class Precipitation { NONE, RAIN, SNOW }

enum class OrbKind { SUN, MOON }

/**
 * 一个可渲染的完整主题：天气大类 × 时间段 + 该组合下的场景参数。
 */
data class ThemeSpec(
    val condition: WeatherCondition,
    val period: TimePeriod,
    val palette: ThemePalette,
    /** 云层密度 0..1 */
    val cloudAmount: Float,
    val precipitation: Precipitation,
    /** 降水强度 0..1 */
    val precipAmount: Float,
    /** 雾带强度 0..1 */
    val fogAmount: Float,
    /** 可见星点比例 0..1 */
    val starAmount: Float,
    /** 是否随机触发闪电 */
    val lightning: Boolean,
    val orbKind: OrbKind,
    /** 日月在弧线上的进度 0..1（日出→日落 / 月出→月落） */
    val orbProgress: Float,
    /** 日月不透明度（阴雨天被云遮挡） */
    val orbAlpha: Float,
    val lowEnd: Boolean = false,
) {
    val title: String get() = "${condition.label} · ${period.label}"
}

/** 平滑插值两个 ARGB 颜色。 */
fun lerpArgb(a: Int, b: Int, t: Float): Int {
    val k = t.coerceIn(0f, 1f)
    val aA = (a ushr 24) and 0xFF
    val aR = (a ushr 16) and 0xFF
    val aG = (a ushr 8) and 0xFF
    val aB = a and 0xFF
    val bA = (b ushr 24) and 0xFF
    val bR = (b ushr 16) and 0xFF
    val bG = (b ushr 8) and 0xFF
    val bB = b and 0xFF
    val alpha = (aA + (bA - aA) * k).toInt()
    val r = (aR + (bR - aR) * k).toInt()
    val g = (aG + (bG - aG) * k).toInt()
    val bl = (aB + (bB - aB) * k).toInt()
    return (alpha shl 24) or (r shl 16) or (g shl 8) or bl
}

private fun lerpF(a: Float, b: Float, t: Float): Float = a + (b - a) * t

fun lerpPalette(a: ThemePalette, b: ThemePalette, t: Float): ThemePalette = ThemePalette(
    skyTop = lerpArgb(a.skyTop, b.skyTop, t),
    skyMid = lerpArgb(a.skyMid, b.skyMid, t),
    skyBottom = lerpArgb(a.skyBottom, b.skyBottom, t),
    accent = lerpArgb(a.accent, b.accent, t),
    textHi = lerpArgb(a.textHi, b.textHi, t),
    textLow = lerpArgb(a.textLow, b.textLow, t),
    cloud = lerpArgb(a.cloud, b.cloud, t),
    precip = lerpArgb(a.precip, b.precip, t),
    orb = lerpArgb(a.orb, b.orb, t),
    orbGlow = lerpArgb(a.orbGlow, b.orbGlow, t),
    star = lerpArgb(a.star, b.star, t),
    panel = lerpArgb(a.panel, b.panel, t),
)

/** 主题切换过渡：插值整套场景参数，保证颜色与粒子密度同时平滑变化。 */
fun lerpSpec(a: ThemeSpec, b: ThemeSpec, t: Float): ThemeSpec {
    if (t >= 1f) return b
    if (t <= 0f) return a
    return b.copy(
        palette = lerpPalette(a.palette, b.palette, t),
        cloudAmount = lerpF(a.cloudAmount, b.cloudAmount, t),
        precipAmount = lerpF(a.precipAmount, b.precipAmount, t),
        fogAmount = lerpF(a.fogAmount, b.fogAmount, t),
        starAmount = lerpF(a.starAmount, b.starAmount, t),
        orbProgress = lerpF(a.orbProgress, b.orbProgress, t),
        orbAlpha = lerpF(a.orbAlpha, b.orbAlpha, t),
    )
}
