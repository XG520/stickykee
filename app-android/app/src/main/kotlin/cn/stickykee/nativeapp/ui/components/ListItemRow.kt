package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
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
            .background(p.bgBase)
            .drawBehind {
                drawLine(
                    color = p.hairline,
                    start = androidx.compose.ui.geometry.Offset(0f, size.height),
                    end = androidx.compose.ui.geometry.Offset(size.width, size.height),
                    strokeWidth = t.hairlineHighlight.toPx()
                )
            }
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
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
        Box(modifier = Modifier.size(t.trailingSlotSize)) {
            trailingContent()
        }
        Spacer(modifier = Modifier.size(t.space3))
    }
}