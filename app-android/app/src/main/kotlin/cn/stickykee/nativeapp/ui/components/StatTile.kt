package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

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
    val shape = RoundedCornerShape(DesignTokens.radiusCard)
    val ripple = remember {
        androidx.compose.material.ripple.Ripple(
            radius = 24.dp,
            color = p.accentSoft,
            bounded = true
        )
    }

    Box(
        modifier = modifier
            .shadow(DesignTokens.cardElevation, shape)
            .background(p.bgGlass1, shape)
            .border(BorderStroke(DesignTokens.hairlineHighlight, p.hairline), shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick, indication = ripple) else Modifier)
            .padding(DesignTokens.space3)
    ) {
        // 顶部内高光线
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(DesignTokens.hairlineHighlight)
                .background(p.hairlineHi)
        )
        Spacer(modifier = Modifier.height(DesignTokens.space2))
        Column {
            Text(
                text = label,
                style = DesignTokens.fontSM,
                color = p.textMid
            )
            Spacer(modifier = Modifier.height(DesignTokens.space1))
            Text(
                text = value,
                style = DesignTokens.fontXL.copy(fontFamily = FontFamily.Monospace),
                color = valueColor
            )
            if (sub != null) {
                Spacer(modifier = Modifier.height(DesignTokens.space1))
                Text(
                    text = sub,
                    style = DesignTokens.fontXS,
                    color = p.textLow
                )
            }
        }
    }
}