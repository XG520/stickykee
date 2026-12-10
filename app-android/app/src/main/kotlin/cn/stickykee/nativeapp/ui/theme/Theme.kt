package cn.stickykee.nativeapp.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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

@Composable
fun StickyKeeTheme(
    // 全局主题偏好（mode + accent），调用方从本地存储读取后注入
    config: ThemeConfig = ThemeConfig(),
    content: @Composable () -> Unit
) {
    // 不用 DynamicColors：跨端（Web 端主题）颜色必须稳定
    val dark = config.mode == "dark" ||
        (config.mode == "system" && androidx.compose.foundation.isSystemInDarkTheme())
    // 主题四个维度写入运行时视图（DesignTokens / Motion 从这里取值），切换后读取即生效
    remember(config) { ThemeRuntime.apply(config) }
    val base = if (dark) DesignTokens.dark else DesignTokens.light
    val palette = ThemeRuntime.palette(config, base, dark)

    // reduced-motion：系统「动画时长缩放」为 0 时所有动效时长置 0
    val context = androidx.compose.ui.platform.LocalContext.current
    val motionScale = remember {
        runCatching {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global.TRANSITION_ANIMATION_SCALE,
            )
        }.getOrDefault(1f)
    }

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
    return if (scale <= 0f) 0 else (ms * scale).toInt()
}
