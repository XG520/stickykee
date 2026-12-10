package cn.stickykee.nativeapp.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Motion
import cn.stickykee.nativeapp.ui.theme.ToggleSpec
import cn.stickykee.nativeapp.ui.theme.motionMs

/**
 * HyperOS 开关：44dp 触控区，轨道 44×24dp，滑块 18dp（内缩 3dp）。
 * 轨道 200ms、滑块 240ms，Standard 曲线；无 ripple。
 * 状态不只靠颜色：语义 role=Switch + 状态文字描述。
 */
@Composable
fun GlassToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val spec = ToggleSpec
    val interactionSource = remember { MutableInteractionSource() }
    val standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    val knobFraction by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = tween(motionMs(spec.knobMs), easing = standard),
        label = "toggleKnob",
    )
    val trackFraction by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = tween(motionMs(spec.trackMs), easing = standard),
        label = "toggleTrack",
    )
    val stateText = if (checked) "已开启" else "已关闭"

    Box(
        modifier = modifier
            .width(spec.touch)
            .height(spec.touch)
            .alpha(if (enabled) 1f else 0.4f)
            .semantics {
                role = Role.Switch
                contentDescription = stateText
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = { onCheckedChange(!checked) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = spec.trackW, height = spec.trackH)
                .drawBehind {
                    val knobPx = spec.knob.toPx()
                    val inset = spec.knobInset.toPx()
                    // 轨道：关闭态灰、开启态强调色，按 trackFraction 过渡
                    val off = p.divider
                    val on = p.accent
                    drawRoundRect(
                        color = blend(off, on, trackFraction),
                        cornerRadius = CornerRadius(size.height / 2f),
                    )
                    val left = inset + knobFraction * (size.width - knobPx - inset * 2f)
                    drawCircle(
                        color = p.toggleKnob,
                        radius = knobPx / 2f,
                        center = Offset(left + knobPx / 2f, size.height / 2f),
                    )
                },
        )
    }
}

private fun blend(a: Color, b: Color, t: Float): Color {
    if (t <= 0f) return a
    if (t >= 1f) return b
    return Color(
        a.red + (b.red - a.red) * t,
        a.green + (b.green - a.green) * t,
        a.blue + (b.blue - a.blue) * t,
        a.alpha + (b.alpha - a.alpha) * t,
    )
}
