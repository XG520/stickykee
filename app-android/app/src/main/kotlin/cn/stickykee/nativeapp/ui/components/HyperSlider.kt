package cn.stickykee.nativeapp.ui.components

import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * HyperOS 滑块：底槽平面灰（4dp）、已填充段为强调色、圆形强调色滑块。
 * 无 ripple、无阴影。
 */
@Composable
fun HyperSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
) {
    val p = LocalPalette.current

    Slider(
        value = value,
        onValueChange = onValueChange,
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        colors = SliderDefaults.colors(
            thumbColor = p.accent,
            activeTrackColor = p.accent,
            inactiveTrackColor = p.segmentTrack,
            disabledThumbColor = p.textLow,
            disabledActiveTrackColor = p.textLow,
            disabledInactiveTrackColor = p.segmentTrack,
        ),
    )
}
