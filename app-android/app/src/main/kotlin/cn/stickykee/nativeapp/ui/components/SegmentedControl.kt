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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 分段选择器：白底 + 发丝描边外框，选中段为暖黄滑块 + 深色文字。
 * 与参考 App 的「周/月/年」切换一致：整体是一个胶囊按钮组，而不是 Material Tab。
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
    val t = DesignTokens
    val shape = RoundedCornerShape(t.radiusChip)
    val inset = 3.dp

    // 滑块位置动画：index / size（每个选项占 1/size 宽，滑块宽固定 1/size）
    val fraction by animateFloatAsState(
        targetValue = if (options.size <= 1) 0f else selectedIndex.toFloat() / (options.size - 1),
        label = "segmentedSlider"
    )

    Box(
        modifier = modifier
            .height(t.minTouch)
            .background(p.bgGlass1, shape)
            .border(BorderStroke(t.strokeWidth, p.hairline), shape)
    ) {
        // 选中段滑块（暖黄填充，内缩 3dp 更像独立药丸）
        Box(
            modifier = Modifier
                .matchParentSize()
                .padding(inset)
                .drawBehind {
                    val segW = size.width / options.size
                    if (options.size > 1 && segW > 0f) {
                        val left = fraction * (size.width - segW)
                        drawRoundRect(
                            color = p.accent,
                            topLeft = Offset(left, 0f),
                            size = Size(segW, size.height),
                            cornerRadius = CornerRadius(
                                (t.radiusChip - inset).coerceAtLeast(0.dp).toPx(),
                                (t.radiusChip - inset).coerceAtLeast(0.dp).toPx()
                            )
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
                        .padding(horizontal = t.space1),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = t.fontSM.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                        ),
                        color = if (isSelected) p.onAccent else p.textMid
                    )
                }
            }
        }
    }
}
