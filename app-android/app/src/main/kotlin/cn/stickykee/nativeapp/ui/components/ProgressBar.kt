package cn.stickykee.nativeapp.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 纯 Box 实现的进度条（胶囊形：圆角 50%）。
 */
@Composable
fun ProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    max: Float = 1f,
    color: Color = LocalPalette.current.accent,
    thickness: Dp = DesignTokens.progressThickness,
    showTrack: Boolean = true
) {
    val p = LocalPalette.current
    val safeMax = if (max <= 0f) 1f else max
    val rawFraction = progress / safeMax
    val clamped = rawFraction.coerceIn(0f, 1f)
    val animated by animateFloatAsState(targetValue = clamped, label = "progress")

    val shape = RoundedCornerShape(50)

    Box(
        modifier = modifier
            .height(thickness)
            .then(if (showTrack) Modifier.background(p.bgGlass2, shape) else Modifier)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(animated)
                .height(thickness)
                .background(color, shape)
        )
    }
}
