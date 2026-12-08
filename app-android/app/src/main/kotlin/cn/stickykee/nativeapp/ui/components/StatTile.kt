package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/** 数据块：白卡 + 发丝描边 + 无阴影，数值用等宽字体。 */
@Composable
fun StatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = LocalPalette.current.textHi,
    sub: String? = null,
    onClick: (() -> Unit)? = null
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = RoundedCornerShape(t.radiusCard)
    val interaction = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .background(p.bgGlass1, shape)
            .border(BorderStroke(t.strokeWidth, p.hairline), shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick, interactionSource = interaction, indication = null)
                } else {
                    Modifier
                }
            )
            .padding(t.space3)
    ) {
        Text(
            text = label,
            style = t.fontSM,
            color = p.textMid
        )
        Spacer(modifier = Modifier.height(t.space0))
        Text(
            text = value,
            style = t.fontXL.copy(fontFamily = FontFamily.Monospace),
            color = valueColor
        )
        if (sub != null) {
            Spacer(modifier = Modifier.height(t.space0))
            Text(
                text = sub,
                style = t.fontXS,
                color = p.textLow
            )
        }
    }
}
