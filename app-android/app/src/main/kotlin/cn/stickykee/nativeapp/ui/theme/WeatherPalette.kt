package cn.stickykee.nativeapp.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import cn.stickykee.nativeapp.common.model.ThemeConfig
import cn.stickykee.nativeapp.common.theme.ColorHex
import cn.stickykee.nativeapp.common.weather.WeatherTheme

/**
 * 天气主题融合调色板：启用「设为全局动态背景」后，界面不再硬套深色基础盘
 * （也不会被浅色主题包显式写死的白卡/深字覆盖），而是按当前天气场景 + 当前主题强调色
 * 重新推导一整套深色玻璃质感配色：
 *
 *  - 表面色：取天空渐变中间色与深夜底色混合，带透明度，让天气场景从卡片/页面后方透出；
 *  - 文字色：近白/半透明白，保证在晴、雨、雪、沙尘等任意天空色上都可读；
 *  - 强调色：沿用当前主题/用户的强调色（避免天气主题把主题身份抹掉），并提亮保证深底对比度；
 *  - 明暗与昼夜：夜晚/压暗系数越高，表面色越深、越不透明。
 *
 * 纯函数，结果随天气类型、时段、天气刷新与主题配置变化；配合 animatedPalette 平滑过渡。
 */
fun weatherPalette(config: ThemeConfig, theme: WeatherTheme): Palette {
    val skyTop = Color(theme.skyTop)
    val skyBottom = Color(theme.skyBottom)
    val dim = theme.darkness.coerceIn(0f, 0.85f)
    val skyMid = lerp(skyTop, skyBottom, 0.45f)

    // 表面基调：深夜蓝 + 天空色调（白天融合更多天气色，夜晚收敛回深色）
    val dayDeep = lerp(Color(0xFF0C1322), skyMid, 0.30f * (1f - dim * 0.55f))
    val surface = lerp(dayDeep, Color(0xFF05070D), dim * 0.60f)

    // 表面不透明度：白天略低让天气透出，夜晚更高保证文字对比度
    val glassAlpha = (0.72f + 0.08f * dim).coerceIn(0f, 1f)
    val glassSoftAlpha = (0.60f + 0.10f * dim).coerceIn(0f, 1f)
    val glassFaintAlpha = (0.46f + 0.12f * dim).coerceIn(0f, 1f)
    val pageAlpha = (0.82f + 0.08f * dim).coerceIn(0f, 1f)

    // 卡片/面板玻璃
    val card = surface.copy(alpha = glassAlpha)
    val glass1 = surface.copy(alpha = glassSoftAlpha)
    val glass2 = surface.copy(alpha = glassSoftAlpha)
    val page = surface.copy(alpha = pageAlpha)
    val track = Color.White.copy(alpha = 0.12f)

    // 主题强调色：优先主题包显式 accent，否则取用户强调色；深底上自动提亮
    val explicitAccent = config.colors["accent"]?.let { ColorHex.parse(it) }?.let { Color(it) }
    val rawAccent = explicitAccent ?: accentOf(config.accent).dark
    val accent = if (rawAccent.luminance() < 0.24f) lerp(rawAccent, Color.White, 0.30f) else rawAccent
    val accentInk = if (rawAccent.luminance() < 0.42f) lerp(rawAccent, Color.White, 0.38f) else rawAccent
    val onAccent = if (accent.luminance() > 0.45f) Color(0xFF14161A) else Color.White

    val textHi = Color(0xFFF7F9FC)
    val textMid = Color.White.copy(alpha = 0.74f)
    val textLow = Color.White.copy(alpha = 0.50f)

    val base = DesignTokens.dark
    return Palette(
        bgBase = page,
        bgGlass1 = glass1,
        bgGlass2 = glass2,
        hairline = Color.White.copy(alpha = 0.14f),
        hairlineHi = Color.White.copy(alpha = 0.22f),
        accent = accent,
        accentSoft = accent.copy(alpha = 0.20f),
        accentInk = accentInk,
        accentPale = accent.copy(alpha = 0.18f).compositeOver(glass2),
        onAccent = onAccent,
        textHi = textHi,
        textMid = textMid,
        textLow = textLow,
        ok = lerp(base.ok, Color.White, 0.12f),
        warn = lerp(base.warn, Color.White, 0.10f),
        err = lerp(base.err, Color.White, 0.14f),
        info = lerp(base.info, Color.White, 0.12f),
        scrim = Color.Black.copy(alpha = 0.55f),
        washTop = surface,
        washBottom = surface,
        cardBg = card,
        divider = Color.White.copy(alpha = 0.10f),
        pressOverlay = Color.White.copy(alpha = 0.09f),
        rowIcon = textMid,
        flatBackground = page,
        segmentTrack = track,
        toggleKnob = Color.White,
    )
}