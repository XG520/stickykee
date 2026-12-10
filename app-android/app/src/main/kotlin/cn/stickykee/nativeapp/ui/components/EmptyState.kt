package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette

@Composable
fun EmptyState(
    title: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    showGlyph: Boolean = true
) {
    val p = LocalPalette.current
    val tokens = DesignTokens

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = tokens.space4),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 占位图形：圆角方块，玻璃质感（showGlyph=false 时不渲染）
        if (showGlyph) {
            val glyphShape = HyperStyle.shape(tokens.radiusCard)
            Box(
                modifier = Modifier
                    .size(tokens.glyphSize)
                    .background(p.bgGlass2, glyphShape)
                    // 发丝描边跟随平滑圆角（原来的矩形描边与圆角不匹配）
                    .border(BorderStroke(tokens.strokeWidth, p.hairline), glyphShape)
            )

            Spacer(modifier = Modifier.height(tokens.space3))
        }

        Text(
            text = title,
            style = tokens.fontLG,
            color = p.textHi
        )

        if (hint != null) {
            Spacer(modifier = Modifier.height(tokens.space1))
            Text(
                text = hint,
                style = tokens.fontSM,
                color = p.textMid
            )
        }

        if (onAction != null && actionLabel != null) {
            Spacer(modifier = Modifier.height(tokens.space3))
            PrimaryButton(
                text = actionLabel,
                onClick = onAction
            )
        }
    }
}