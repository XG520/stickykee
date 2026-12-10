package cn.stickykee.nativeapp.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Motion
import cn.stickykee.nativeapp.ui.theme.PagePadding
import cn.stickykee.nativeapp.ui.theme.motionMs

/**
 * HyperOS 卡片：平面填充，无描边、无阴影、无顶部高光线。
 * 可点击时只有按压覆盖层（120ms 进 / 160ms 出），无 ripple、无 scale。
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(DesignTokens.radiusCard),
    contentPadding: Dp = PagePadding.horizontal,
    opaqueSurface: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val p = LocalPalette.current
    // HyperOS 没有半透明材质：两种入参统一为卡片填充，保留签名兼容既有调用
    val surface = if (opaqueSurface) p.cardBg else p.cardBg

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val overlayAlpha by animateFloatAsState(
        targetValue = if (pressed && onClick != null) 1f else 0f,
        animationSpec = tween(if (pressed) motionMs(Motion.pressIn) else motionMs(Motion.pressOut)),
        label = "cardPress",
    )

    Column(
        modifier = modifier
            .background(surface, shape)
            .background(
                if (overlayAlpha > 0f) p.pressOverlay.copy(alpha = p.pressOverlay.alpha * overlayAlpha)
                else Color.Transparent,
                shape,
            )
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
            .padding(contentPadding),
    ) {
        content()
    }
}
