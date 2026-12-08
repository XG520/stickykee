package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 消息气泡：描边表达材质边界；左右对齐 + 时间作为非颜色状态线索。
 */
@Composable
fun MessageBubble(
    text: String,
    mine: Boolean,
    time: String,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = RoundedCornerShape(t.radiusCard)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = t.space3, vertical = t.space1),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.fillMaxWidth(t.bubbleMaxWidth)) {
            Box(
                modifier = Modifier
                    .background(if (mine) p.accentSoft else p.bgGlass2, shape)
                    .border(BorderStroke(t.strokeWidth, if (mine) p.accent else p.hairline), shape)
                    .padding(t.space2),
            ) {
                Text(
                    text = text,
                    style = t.fontMD.copy(color = p.textHi),
                    softWrap = true,
                )
            }
            Spacer(modifier = Modifier.height(t.space0))
            Text(
                text = time,
                style = t.fontXS.copy(color = p.textLow),
                textAlign = if (mine) TextAlign.End else TextAlign.Start,
            )
        }
    }
}
