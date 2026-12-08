package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 基础卡片：纯白填充 + 1dp 发丝描边 + 16dp 圆角，无阴影。
 * 与参考 App 的列表卡一致（靠底色反差而不是投影分层），可点击时用水波纹反馈。
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(DesignTokens.radiusCard),
    contentPadding: Dp = DesignTokens.space3,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val p = LocalPalette.current

    val cardModifier = Modifier
        .background(p.bgGlass1, shape)
        .border(BorderStroke(DesignTokens.strokeWidth, p.hairline), shape)

    val clickableModifier = if (onClick != null) {
        cardModifier.clickable(
            onClick = onClick,
            indication = ripple(color = p.textHi.copy(alpha = 0.06f)),
            interactionSource = null,
        )
    } else {
        cardModifier
    }

    Box(modifier = modifier.then(clickableModifier)) {
        Column(modifier = Modifier.padding(contentPadding)) {
            content()
        }
    }
}
