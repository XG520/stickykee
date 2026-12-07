package cn.stickykee.nativeapp.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// 深色主题：对齐现有 Web 端默认主题（--c-primary: 245 166 35 ≈ #F5A623）
private val DarkColors = darkColorScheme(
    primary = Color(0xFFF5A623),
    onPrimary = Color(0xFF0E0F12),
    background = Color(0xFF0E0F12),
    surface = Color(0xFF1E1F22),
    onBackground = Color(0xFFF2F0EB),
    onSurface = Color(0xFFE8E5DD),
    error = Color(0xFFE85D4C),
)

// 浅色主题（预留，S1 默认深色）
private val LightColors = lightColorScheme(
    primary = Color(0xFFF5A623),
    onPrimary = Color(0xFF0E0F12),
)

/**
 * 应用主题入口。S1 默认深色，未来接 Web 端 9 套预设主题时在此扩展。
 */
@Composable
fun StickyKeeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkColors else LightColors
    MaterialTheme(
        colorScheme = colors,
        content = content,
    )
}
