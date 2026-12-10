package cn.stickykee.nativeapp.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Motion
import cn.stickykee.nativeapp.ui.theme.PagePadding
import cn.stickykee.nativeapp.ui.theme.RowSpec
import cn.stickykee.nativeapp.ui.theme.motionMs

/**
 * HyperOS 设置行：单行 54dp / 双行 68dp，分割线只在行之间（左 inset 16dp、右 0），
 * 反馈走 MD3 状态层（按压 10% / 悬停 8%，120ms 进 / 160ms 出，emphasized 曲线），无 ripple、无 scale。
 */
@Composable
fun ListItemRow(
    title: String,
    modifier: Modifier = Modifier,
    sub: String? = null,
    leadingContent: @Composable () -> Unit = {},
    trailingContent: @Composable () -> Unit = {},
    onClick: (() -> Unit)? = null,
    drawDivider: Boolean = true,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val hovered by interactionSource.collectIsHoveredAsState()
    val intensity by animateFloatAsState(
        targetValue = HyperStyle.intensity(pressed && onClick != null, hovered && onClick != null, false),
        animationSpec = tween(
            motionMs(if (pressed) Motion.pressIn else Motion.pressOut),
            easing = Motion.emphasized,
        ),
        label = "rowStateLayer",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(if (sub != null) RowSpec.double else RowSpec.single)
            .drawBehind {
                if (drawDivider) {
                    val linePx = t.hairlineHighlight.toPx()
                    val inset = RowSpec.dividerInsetStart.toPx()
                    val y = size.height - linePx / 2f
                    drawLine(
                        color = p.divider,
                        start = Offset(inset, y),
                        end = Offset(size.width - RowSpec.dividerInsetEnd.toPx(), y),
                        strokeWidth = linePx,
                    )
                }
            }
            .then(HyperStyle.layer(p, intensity, RectangleShape, enabled = onClick != null))
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                }
            )
            .padding(horizontal = PagePadding.horizontal),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(t.leadingSlotSize)) { leadingContent() }
        Spacer(modifier = Modifier.size(t.space2))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = t.fontMD,
                color = p.textHi,
                maxLines = 1,
            )
            if (sub != null) {
                Spacer(modifier = Modifier.height(RowSpec.subLineGap))
                Text(
                    text = sub,
                    style = t.fontXS,
                    color = p.textMid,
                    maxLines = 2,
                )
            }
        }
        Spacer(modifier = Modifier.size(t.space2))
        Box(modifier = Modifier.height(t.trailingSlotSize), contentAlignment = Alignment.Center) {
            trailingContent()
        }
    }
}
