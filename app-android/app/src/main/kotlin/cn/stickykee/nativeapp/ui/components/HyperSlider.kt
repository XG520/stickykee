package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * HyperOS 滑块：底槽平面灰（4dp）、已填充段为强调色、圆形强调色滑块。
 * 无 ripple、无阴影。label / valueText 非空时按 HyperOS 设置行口径渲染「名称 + 当前值」标题行。
 */
@Composable
fun HyperSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    label: String = "",
    valueText: String = "",
) {
    val p = LocalPalette.current
    val t = DesignTokens

    if (label.isNotBlank()) {
        Row(
            modifier = modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = label, style = t.fontSM, color = p.textHi, modifier = Modifier.weight(1f))
            if (valueText.isNotBlank()) {
                Text(text = valueText, style = t.fontXS, color = p.textMid)
            }
        }
    }

    Slider(
        value = value,
        onValueChange = onValueChange,
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        modifier = if (label.isNotBlank()) Modifier.padding(top = t.space0) else modifier,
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
