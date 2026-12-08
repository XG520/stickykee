package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 网格入口卡：玻璃卡片 + 强调色图标底块 + 标题（可选副标题）。
 */
@Composable
fun GridTile(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    sub: String? = null,
) {
    val p = LocalPalette.current
    val t = DesignTokens

    GlassCard(modifier = modifier, onClick = onClick) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(t.glyphSize)
                    .background(p.accentSoft, RoundedCornerShape(t.radiusPill)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = p.accent,
                    modifier = Modifier.size(t.iconSize),
                )
            }
            Spacer(modifier = Modifier.height(t.space1))
            Text(
                text = title,
                style = t.fontMD.copy(color = p.textHi),
                maxLines = 2,
                textAlign = TextAlign.Center,
            )
            if (sub != null) {
                Spacer(modifier = Modifier.height(t.space0))
                Text(
                    text = sub,
                    style = t.fontXS.copy(color = p.textLow),
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
