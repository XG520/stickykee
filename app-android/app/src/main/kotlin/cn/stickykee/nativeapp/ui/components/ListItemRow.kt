package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

@Composable
fun ListItemRow(
    title: String,
    modifier: Modifier = Modifier,
    sub: String? = null,
    leadingContent: @Composable () -> Unit = {},
    trailingContent: @Composable () -> Unit = {},
    onClick: (() -> Unit)? = null
) {
    val p = LocalPalette.current
    val t = DesignTokens

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(t.rowHeight)
            .drawBehind {
                val linePx = t.hairlineHighlight.toPx()
                drawLine(
                    color = p.hairline,
                    start = Offset(0f, size.height - linePx / 2f),
                    end = Offset(size.width, size.height - linePx / 2f),
                    strokeWidth = linePx
                )
            }
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        onClick = onClick
                    )
                } else {
                    Modifier
                }
            ),
    ) {
        Spacer(modifier = Modifier.size(t.space3))
        Box(modifier = Modifier.size(t.leadingSlotSize)) {
            leadingContent()
        }
        Spacer(modifier = Modifier.size(t.space2))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = t.fontMD.copy(fontWeight = FontWeight.Medium),
                color = p.textHi
            )
            if (sub != null) {
                Text(
                    text = sub,
                    style = t.fontXS,
                    color = p.textLow
                )
            }
        }
        Spacer(modifier = Modifier.size(t.space2))
        // 尾部槽只限定高度，宽度由内容决定（按钮/Chip 会超出固定 24dp）
        Box(modifier = Modifier.height(t.trailingSlotSize), contentAlignment = Alignment.Center) {
            trailingContent()
        }
        Spacer(modifier = Modifier.size(t.space3))
    }
}