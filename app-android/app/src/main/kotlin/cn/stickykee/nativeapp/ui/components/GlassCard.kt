package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.Shape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(DesignTokens.radiusCard),
    contentPadding: Dp = DesignTokens.space3,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val p = LocalPalette.current

    // 玻璃材质：半透明填充 + 1dp 描边 + 顶部高光线 + 阴影
    val glassModifier = Modifier
        .shadow(DesignTokens.cardElevation, shape)
        .background(p.bgGlass1, shape)
        .border(BorderStroke(DesignTokens.hairlineHighlight, p.hairline), shape)

    val clickableModifier = if (onClick != null) {
        glassModifier.clickable(onClick = onClick)
    } else {
        glassModifier
    }

    Box(modifier = modifier.then(clickableModifier)) {
        // 顶部内高光线，模拟玻璃反光（水平内缩，不跨越圆角）
        Box(
            modifier = Modifier
                .padding(horizontal = contentPadding)
                .fillMaxWidth()
                .height(DesignTokens.hairlineHighlight)
                .background(p.hairlineHi)
        )

        // 内容区域
        Column(
            modifier = Modifier
                .padding(
                    top = contentPadding + DesignTokens.hairlineHighlight,
                    start = contentPadding,
                    end = contentPadding,
                    bottom = contentPadding
                )
        ) {
            content()
        }
    }
}