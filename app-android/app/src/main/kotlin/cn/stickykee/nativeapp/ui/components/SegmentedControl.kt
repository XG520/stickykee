package cn.stickykee.nativeapp.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Motion
import cn.stickykee.nativeapp.ui.theme.SegmentSpec
import cn.stickykee.nativeapp.ui.theme.motionMs

/**
 * HyperOS 分段控件：底槽 40dp / 圆角 12dp / 内缩 4dp / 段间 gap 4dp，
 * 选中段为强调色 14% 底 + 强调色文字，240ms Standard 曲线。
 */
@Composable
fun SegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (options.isEmpty()) return

    val p = LocalPalette.current
    val spec = SegmentSpec
    val shape = RoundedCornerShape(spec.radius)

    // 滑块位置动画：每个选项占 (1 - 2*inset/width - gap*(n-1))/n 宽
    val fraction by animateFloatAsState(
        targetValue = if (options.size <= 1) 0f else selectedIndex.toFloat() / (options.size - 1),
        animationSpec = tween(motionMs(spec.ms), easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)),
        label = "segmentedSlider",
    )

    Box(
        modifier = modifier
            .height(spec.height)
            .background(p.segmentTrack, shape)
    ) {
        // 选中段：强调色 14% 底
        Box(
            modifier = Modifier
                .matchParentSize()
                .padding(spec.inset)
                .drawBehind {
                    if (options.size > 1) {
                        val gapPx = spec.gap.toPx()
                        val usable = size.width - gapPx * (options.size - 1)
                        val segW = usable / options.size
                        if (segW > 0f) {
                            val left = fraction * (usable - segW)
                            drawRoundRect(
                                color = p.accent.copy(alpha = spec.fillAlpha),
                                topLeft = Offset(left, 0f),
                                size = Size(segW, size.height),
                                cornerRadius = CornerRadius(
                                    (spec.radius - spec.inset).coerceAtLeast(0.dp).toPx(),
                                ),
                            )
                        }
                    }
                }
        )

        Row(modifier = Modifier.fillMaxWidth().padding(spec.inset)) {
            options.forEachIndexed { index, label ->
                val isSelected = index == selectedIndex
                if (index > 0) Spacer(modifier = Modifier.width(spec.gap))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(spec.height - spec.inset * 2)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onSelect(index) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = DesignTokens.fontSM,
                        color = if (isSelected) p.accentInk else p.textMid,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
