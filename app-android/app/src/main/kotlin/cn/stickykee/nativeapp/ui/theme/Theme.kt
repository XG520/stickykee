package cn.stickykee.nativeapp.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import cn.stickykee.nativeapp.common.model.ThemeConfig

// 语义色上的文字（状态色块/描边内部使用），不进入调色板
private val statusOn = Color(0xFFFFFFFF)

// 把 DesignTokens 调色板映射到 Material3 colorScheme：只覆盖用到的槽位，
// 其余槽位由 darkColorScheme/lightColorScheme 的默认值补齐（直接用 ColorScheme 构造器
// 在 Material3 1.10 要求 41 个参数，且缺省值缺失，会编译失败）
private fun schemeOf(p: Palette, dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = p.accent,
        onPrimary = p.onAccent,
        primaryContainer = p.accentSoft,
        onPrimaryContainer = p.textHi,
        secondary = p.accentSoft,
        onSecondary = p.textHi,
        secondaryContainer = p.bgGlass2,
        onSecondaryContainer = p.textMid,
        tertiary = p.info,
        onTertiary = statusOn,
        background = p.flatBackground,
        onBackground = p.textHi,
        surface = p.cardBg,
        onSurface = p.textHi,
        surfaceVariant = p.segmentTrack,
        onSurfaceVariant = p.textMid,
        error = p.err,
        onError = statusOn,
        outline = p.hairline,
        outlineVariant = p.hairlineHi,
    )
}

/**
 * 主题切换时对调色板逐色做插值过渡：卡片 / 组件读到的颜色在短时长内从旧值平滑过渡到新值，
 * 而不是整盘瞬间跳变。结构量（圆角 / 间距 / 字体 / 壁纸）仍即时切换，不做尺寸补间。
 * reduced-motion（系统动画缩放为 0）时时长为 0，等同即时切换。
 */
@Composable
private fun animatedPalette(target: Palette, durationMs: Int): Palette {
    val spec: AnimationSpec<Color> = tween(
        durationMillis = durationMs,
        easing = MotionView.EMPHASIZED,
    )
    val bgBase by animateColorAsState(target.bgBase, spec, label = "pal_bgBase")
    val bgGlass1 by animateColorAsState(target.bgGlass1, spec, label = "pal_bgGlass1")
    val bgGlass2 by animateColorAsState(target.bgGlass2, spec, label = "pal_bgGlass2")
    val hairline by animateColorAsState(target.hairline, spec, label = "pal_hairline")
    val hairlineHi by animateColorAsState(target.hairlineHi, spec, label = "pal_hairlineHi")
    val accent by animateColorAsState(target.accent, spec, label = "pal_accent")
    val accentSoft by animateColorAsState(target.accentSoft, spec, label = "pal_accentSoft")
    val accentInk by animateColorAsState(target.accentInk, spec, label = "pal_accentInk")
    val accentPale by animateColorAsState(target.accentPale, spec, label = "pal_accentPale")
    val onAccent by animateColorAsState(target.onAccent, spec, label = "pal_onAccent")
    val textHi by animateColorAsState(target.textHi, spec, label = "pal_textHi")
    val textMid by animateColorAsState(target.textMid, spec, label = "pal_textMid")
    val textLow by animateColorAsState(target.textLow, spec, label = "pal_textLow")
    val ok by animateColorAsState(target.ok, spec, label = "pal_ok")
    val warn by animateColorAsState(target.warn, spec, label = "pal_warn")
    val err by animateColorAsState(target.err, spec, label = "pal_err")
    val info by animateColorAsState(target.info, spec, label = "pal_info")
    val scrim by animateColorAsState(target.scrim, spec, label = "pal_scrim")
    val washTop by animateColorAsState(target.washTop, spec, label = "pal_washTop")
    val washBottom by animateColorAsState(target.washBottom, spec, label = "pal_washBottom")
    val cardBg by animateColorAsState(target.cardBg, spec, label = "pal_cardBg")
    val divider by animateColorAsState(target.divider, spec, label = "pal_divider")
    val pressOverlay by animateColorAsState(target.pressOverlay, spec, label = "pal_pressOverlay")
    val rowIcon by animateColorAsState(target.rowIcon, spec, label = "pal_rowIcon")
    val flatBackground by animateColorAsState(target.flatBackground, spec, label = "pal_flatBackground")
    val segmentTrack by animateColorAsState(target.segmentTrack, spec, label = "pal_segmentTrack")
    val toggleKnob by animateColorAsState(target.toggleKnob, spec, label = "pal_toggleKnob")
    return Palette(
        bgBase = bgBase, bgGlass1 = bgGlass1, bgGlass2 = bgGlass2,
        hairline = hairline, hairlineHi = hairlineHi,
        accent = accent, accentSoft = accentSoft, accentInk = accentInk,
        accentPale = accentPale, onAccent = onAccent,
        textHi = textHi, textMid = textMid, textLow = textLow,
        ok = ok, warn = warn, err = err, info = info, scrim = scrim,
        washTop = washTop, washBottom = washBottom, cardBg = cardBg,
        divider = divider, pressOverlay = pressOverlay, rowIcon = rowIcon,
        flatBackground = flatBackground, segmentTrack = segmentTrack, toggleKnob = toggleKnob,
    )
}

@Composable
fun StickyKeeTheme(
    // 全局主题偏好（mode + accent），调用方从本地存储读取后注入
    config: ThemeConfig = ThemeConfig(),
    content: @Composable () -> Unit
) {
    // 不用 DynamicColors：跨端（Web 端主题）颜色必须稳定
    // 天气动态主题的底色偏深（夜晚/雨雪），启用全局背景时强制深色配色保证文字可读；
    // 关闭后立即恢复用户原本的明暗模式，不影响任何既有主题逻辑。
    val weatherBackground = cn.stickykee.nativeapp.ui.weather.WeatherThemeRuntime.enabled
    // 读取 theme 即订阅天气类型 / 时段 / 分钟刻度：场景切换时调色板会跟着天气重新推导
    val weatherTheme = if (weatherBackground) cn.stickykee.nativeapp.ui.weather.WeatherThemeRuntime.theme else null
    val dark = weatherBackground || config.mode == "dark" ||
        (config.mode == "system" && androidx.compose.foundation.isSystemInDarkTheme())
    // 主题四个维度写入运行时视图（DesignTokens / Motion 从这里取值），切换后读取即生效
    remember(config, weatherBackground) { ThemeRuntime.apply(config) }
    val base = if (dark) DesignTokens.dark else DesignTokens.light
    // 天气主题启用时走「天气 × 当前主题」融合调色板：不会再把浅色主题包写死的白卡/深字叠在天气背景上
    val targetPalette = if (weatherTheme != null) weatherPalette(config, weatherTheme)
        else ThemeRuntime.palette(config, base, dark)

    // reduced-motion：系统「动画时长缩放」为 0 时所有动效时长置 0。
    // 注意 Global.getFloat 对缺失键会返回 0；先读字符串并解析，缺失/非法值才回退到标准速度，
    // 避免 ROM 上设置项缺失时把全部 Compose 动画误判为关闭而瞬间完成。
    val context = androidx.compose.ui.platform.LocalContext.current
    val motionScale = remember {
        val raw = runCatching {
            android.provider.Settings.Global.getString(
                context.contentResolver,
                android.provider.Settings.Global.TRANSITION_ANIMATION_SCALE,
            )
        }.getOrNull()
        val parsed = raw?.toFloatOrNull() ?: return@remember 1f
        if (!parsed.isFinite()) 1f else parsed.coerceIn(0f, 2f)
    }
    val transitionMs = when {
        motionScale <= 0f -> 0
        !motionScale.isFinite() -> 220
        else -> (220 * motionScale).toInt().coerceAtLeast(0)
    }
    val palette = animatedPalette(targetPalette, transitionMs)

    // 平滑圆角（Shape）只能按 px 建路径，这里把根层 density 交给 HyperStyle —— 与 ThemeRuntime.apply 同一口径
    HyperStyle.setDensity(androidx.compose.ui.platform.LocalDensity.current)

    MaterialTheme(colorScheme = schemeOf(palette, dark)) {
        CompositionLocalProvider(
            LocalPalette provides palette,
            LocalMotionScale provides motionScale,
        ) {
            content()
        }
    }
}

/** 动效时长（ms）：受系统动画缩放影响，reduced-motion 时为 0 */
@Composable
fun motionMs(ms: Int): Int {
    val scale = LocalMotionScale.current
    if (ms <= 0) return 0
    if (!scale.isFinite()) return ms
    return if (scale <= 0f) 0 else (ms * scale).toInt().coerceAtLeast(0)
}
