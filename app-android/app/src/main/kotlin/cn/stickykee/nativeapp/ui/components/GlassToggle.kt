package cn.stickykee.nativeapp.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 玻璃材质开关：轨道 + 滑块（滑块在轨道内绘制，避免叠加层对齐错位）。
 * 状态不只靠颜色：语义 role=Toggle + 状态文字描述。
 */
@Composable
fun GlassToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val interactionSource = remember { MutableInteractionSource() }
    val fraction by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = tween(220),
        label = "glassToggleKnob",
    )
    val stateText = if (checked) "已开启" else "已关闭"

    Box(
        modifier = modifier
            .width(t.toggleW)
            .height(t.minTouch)
            .alpha(if (enabled) 1f else 0.4f)
            .semantics {
                role = Role.Switch
                contentDescription = stateText
            }
            .clickable(
                interactionSource = interactionSource,
                enabled = enabled,
                onClick = { onCheckedChange(!checked) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = t.toggleW, height = t.toggleH)
                .background(
                    color = if (checked) p.accentSoft else p.bgGlass2,
                    shape = RoundedCornerShape(t.radiusPill),
                )
                .border(
                    BorderStroke(t.strokeWidth, if (checked) p.accent else p.hairline),
                    RoundedCornerShape(t.radiusPill),
                )
                .drawBehind {
                    val knobPx = t.toggleKnob.toPx()
                    val pad = (size.height - knobPx) / 2f
                    val left = pad + fraction * (size.width - knobPx)
                    drawCircle(
                        color = if (checked) p.accent else p.textLow,
                        radius = knobPx / 2f,
                        center = Offset(left + knobPx / 2f, size.height / 2f),
                    )
                },
        )
    }
}
