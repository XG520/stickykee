package cn.stickykee.nativeapp.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Motion
import cn.stickykee.nativeapp.ui.theme.PagePadding
import cn.stickykee.nativeapp.ui.theme.motionMs

/**
 * HyperOS / HyperCeiler 卡片：平滑圆角（连续曲率 20dp）+ 1dp 层级阴影，无顶部高光线、无渐变。
 * 交互反馈走 MD3 状态层（按压 10% / 悬停 8%），无 ripple、无 scale。
 * 入参签名保持不变（shape / contentPadding / opaqueSurface 仍兼容既有调用）。
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = HyperStyle.shape(DesignTokens.radiusCard),
    contentPadding: Dp = PagePadding.horizontal,
    opaqueSurface: Boolean = false,
    elevation: Dp = DesignTokens.cardElevation,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val p = LocalPalette.current
    // HyperOS 没有半透明材质：两种入参统一为卡片填充，保留签名兼容既有调用
    val surface = if (opaqueSurface) p.cardBg else p.cardBg

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val hovered by interactionSource.collectIsHoveredAsState()
    val intensity by animateFloatAsState(
        targetValue = HyperStyle.intensity(pressed && onClick != null, hovered && onClick != null, false),
        animationSpec = tween(motionMs(if (pressed) Motion.pressIn else Motion.pressOut), easing = Motion.emphasized),
        label = "cardStateLayer",
    )

    Column(
        modifier = modifier
            .background(surface, shape)
            .then(
                if (elevation > 0.dp) {
                    // 当前 Compose 版本的 Modifier.shadow 不接受颜色参数：层级走 token，
                    // 阴影色按 HyperStyle.shadow 口径由框架默认投影色承担（HyperOS 阴影本身极轻）
                    Modifier.shadow(elevation, shape)
                } else Modifier
            )
            .then(HyperStyle.layer(p, intensity, shape, enabled = onClick != null))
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
