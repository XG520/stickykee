package cn.stickykee.nativeapp.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

// 语义色上的文字（状态色块/描边内部使用），不进入调色板
private val statusOn = Color(0xFFFFFFFF)

// 把 DesignTokens 调色板映射到 Material3 colorScheme（组件仍统一从 LocalPalette 取色，
// 这里只是为了让 MaterialTheme 内部的组件（ripple、ripple 颜色、文本默认色）与 token 一致）
private fun schemeOf(p: Palette): ColorScheme = ColorScheme(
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

@Composable
fun StickyKeeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    // 不用 DynamicColors：跨端（Web 端主题）颜色必须稳定
    val palette = if (darkTheme) DesignTokens.dark else DesignTokens.light

    MaterialTheme(colorScheme = schemeOf(palette)) {
        CompositionLocalProvider(LocalPalette provides palette) {
            content()
        }
    }
}
