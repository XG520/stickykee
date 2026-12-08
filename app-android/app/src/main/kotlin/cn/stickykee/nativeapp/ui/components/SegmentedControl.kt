package cn.stickykee.nativeapp.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

@Composable
fun SegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (options.isEmpty()) return

    val p = LocalPalette.current
    val t = DesignTokens
    val shape = RoundedCornerShape(t.radiusChip)

    // 滑块位置动画：index / size（每个选项占 1/size 宽，滑块宽固定 1/size）
    val fraction by animateFloatAsState(
        targetValue = if (options.size <= 1) 0f else selectedIndex.toFloat() / (options.size - 1),
        label = "segmentedSlider"
    )

    // 绘制顺序：bg -> 高光线 / 滑块 -> 文字
    Box(
        modifier = modifier
            .height(t.minTouch)
            .shadow(t.cardElevation, shape)
            .background(p.bgGlass1, shape)
            .border(BorderStroke(t.hairlineHighlight, p.hairline), shape)
    ) {
        // 顶部 1.dp 高光线（drawBehind 画在顶边，不占布局空间）
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawBehind {
                    val linePx = t.hairlineHighlight.toPx()
                    drawLine(
                        color = p.hairlineHi,
                        start = Offset(0f, linePx / 2f),
                        end = Offset(size.width, linePx / 2f),
                        strokeWidth = linePx
                    )
                }
        )

        // 滑块覆盖层（文字之下）
        Box(
            modifier = Modifier
                .matchParentSize()
                .padding(vertical = t.space1)
                .drawBehind {
                    // 滑块宽度固定为一个选项宽，left 在 0..(width - segW) 间按 fraction 插值
                    val segW = size.width / options.size
                    if (options.size > 1 && segW > 0f) {
                        val left = fraction * (size.width - segW)
                        drawRoundRect(
                            color = p.accentSoft,
                            topLeft = Offset(left, 0f),
                            size = Size(segW, size.height),
                            cornerRadius = CornerRadius(t.radiusChip.toPx(), t.radiusChip.toPx())
                        )
                    }
                }
        )

        // 选项单元格
        Row(modifier = Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, label ->
                val isSelected = index == selectedIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(t.minTouch)
                        .clickable(
                            onClick = { onSelect(index) },
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() }
                        )
                        .padding(horizontal = t.space2),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = t.fontSM.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                        ),
                        color = if (isSelected) p.accent else p.textMid
                    )
                }
            }
        }
    }
}
