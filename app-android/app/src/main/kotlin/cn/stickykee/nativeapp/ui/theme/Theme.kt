package cn.stickykee.nativeapp.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
        background = p.bgBase,
        onBackground = p.textHi,
        surface = p.bgGlass1,
        onSurface = p.textMid,
        surfaceVariant = p.bgGlass2,
        onSurfaceVariant = p.textLow,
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
    val palette = paletteFor(if (dark) DesignTokens.dark else DesignTokens.light, config.accent, dark)

    MaterialTheme(colorScheme = schemeOf(palette, dark)) {
        CompositionLocalProvider(LocalPalette provides palette) {
            content()
        }
    }
}
