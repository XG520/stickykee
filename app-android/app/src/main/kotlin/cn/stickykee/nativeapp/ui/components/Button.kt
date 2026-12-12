package cn.stickykee.nativeapp.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import cn.stickykee.nativeapp.common.theme.MetricKeys
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.ThemeRuntime
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Motion
import cn.stickykee.nativeapp.ui.theme.motionMs

// 统一的按钮语言（系统默认主题 = 飞牛 fnOS 质感口径）：
//   · 形状：buttonRadius 变量驱动的圆角矩形（飞牛默认 16dp），非胶囊；曲率走 CORNER_SMOOTHNESS
//   · 主按钮：品牌强调色填充 + onAccent 文字，无渐变；阴影走 ELEV_* 层级
//   · 次按钮：容器填充 + 发丝描边 + 深色文字
//   · 四态：默认（无状态层）/ 悬浮（STATE_HOVER）/ 点击（STATE_PRESSED + 0.97 缩放 + alpha）/ 禁用（alpha 0.45）
//   · 反馈：状态层（无 ripple），时长/曲线走 Motion.*（主题动效维度）
// 形状/高度/圆角/状态层强度全部读统一变量表，并支持 components["Button"] 组件级覆盖。

/** 主按钮：暖黄胶囊 + 深色文字（页面唯一的主操作）。 */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    fullWidth: Boolean = true
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = HyperStyle.shape(ThemeRuntime.view.metrics.dp(MetricKeys.BUTTON_RADIUS, "Button"))
    val isDisabled = !enabled || loading
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        if (pressed && !isDisabled) 0.97f else 1f,
        animationSpec = tween(motionMs(Motion.pressIn), easing = Motion.emphasized),
        label = "primaryBtnScale",
    )
    val intensity by animateFloatAsState(
        targetValue = HyperStyle.intensity(pressed && !isDisabled, hovered && !isDisabled, false),
        animationSpec = tween(motionMs(if (pressed) Motion.pressIn else Motion.pressOut), easing = Motion.emphasized),
        label = "primaryStateLayer",
    )

    Box(
        modifier = modifier
            // 紧凑按钮（fullWidth=false）若按文字 wrap-content，宽度会小于 buttonHeight，
            // radiusPill(999dp) 按 min(宽,高)/2 clamp 后就成了竖椭圆，两字文案还会被挤成换行。
            // 给一个最小宽度，保证文字单行、形状为协调的横向胶囊。
            .then(
                if (fullWidth) Modifier.fillMaxWidth()
                else Modifier.widthIn(min = ThemeRuntime.view.metrics.dp(MetricKeys.BUTTON_HEIGHT, "Button") * 2)
            )
            .height(ThemeRuntime.view.metrics.dp(MetricKeys.BUTTON_HEIGHT, "Button"))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .background(p.accent, shape)
            .then(HyperStyle.layer(p, intensity, shape))
            .alpha(if (isDisabled) 0.45f else if (pressed) 0.88f else 1f)
            .clickable(
                enabled = !isDisabled,
                indication = null,
                interactionSource = interaction,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        if (loading) {
            CircularProgressIndicator(
                color = p.onAccent,
                strokeWidth = DesignTokens.strokeWidth,
                modifier = Modifier.size(t.spinnerSize)
            )
        } else {
            Text(
                text = text,
                color = p.onAccent,
                style = t.fontLG.copy(fontWeight = FontWeight.SemiBold)
            )
        }
    }
}

/** 次按钮：容器胶囊 + 发丝描边 + 深色文字，按下走状态层而不是换底色。 */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    fullWidth: Boolean = true
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = HyperStyle.shape(ThemeRuntime.view.metrics.dp(MetricKeys.BUTTON_RADIUS, "Button"))
    val isDisabled = !enabled || loading
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        if (pressed && !isDisabled) 0.97f else 1f,
        animationSpec = tween(motionMs(Motion.pressIn), easing = Motion.emphasized),
        label = "secondaryBtnScale",
    )
    val intensity by animateFloatAsState(
        targetValue = HyperStyle.intensity(pressed && !isDisabled, hovered && !isDisabled, false),
        animationSpec = tween(motionMs(if (pressed) Motion.pressIn else Motion.pressOut), easing = Motion.emphasized),
        label = "secondaryStateLayer",
    )

    Box(
        modifier = modifier
            // 紧凑按钮（fullWidth=false）若按文字 wrap-content，宽度会小于 buttonHeight，
            // radiusPill(999dp) 按 min(宽,高)/2 clamp 后就成了竖椭圆，两字文案还会被挤成换行。
            // 给一个最小宽度，保证文字单行、形状为协调的横向胶囊。
            .then(
                if (fullWidth) Modifier.fillMaxWidth()
                else Modifier.widthIn(min = ThemeRuntime.view.metrics.dp(MetricKeys.BUTTON_HEIGHT, "Button") * 2)
            )
            .height(ThemeRuntime.view.metrics.dp(MetricKeys.BUTTON_HEIGHT, "Button"))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .background(p.bgGlass1, shape)
            .border(BorderStroke(t.strokeWidth, p.hairline), shape)
            .then(HyperStyle.layer(p, intensity, shape))
            .alpha(if (isDisabled) 0.45f else 1f)
            .clickable(
                enabled = !isDisabled,
                indication = null,
                interactionSource = interaction,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        if (loading) {
            CircularProgressIndicator(
                color = p.textHi,
                strokeWidth = DesignTokens.strokeWidth,
                modifier = Modifier.size(t.spinnerSize)
            )
        } else {
            Text(
                text = text,
                color = p.textHi,
                style = t.fontLG.copy(fontWeight = FontWeight.Medium)
            )
        }
    }
}

/**
 * 小胶囊按钮：图标 + 文字。selected=true 时用暖黄填充，否则容器底 + 发丝描边。
 */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    contentDescription: String? = null,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = HyperStyle.shape(ThemeRuntime.view.metrics.dp(MetricKeys.BUTTON_RADIUS, "Button"))
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val intensity by animateFloatAsState(
        targetValue = HyperStyle.intensity(pressed && enabled, hovered && enabled, false),
        animationSpec = tween(motionMs(if (pressed) Motion.pressIn else Motion.pressOut), easing = Motion.emphasized),
        label = "pillStateLayer",
    )

    Row(
        modifier = modifier
            .height(t.buttonHeightSm)
            .background(if (selected) p.accent else p.bgGlass1, shape)
            .border(BorderStroke(t.strokeWidth, if (selected) p.accent else p.hairline), shape)
            .then(HyperStyle.layer(p, intensity, shape))
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(
                enabled = enabled,
                indication = null,
                interactionSource = interaction,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = t.space2),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.space0),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription ?: text,
                tint = if (selected) p.onAccent else p.textHi,
                modifier = Modifier.size(t.iconSizeSm)
            )
        }
        Text(
            text = text,
            style = t.fontSM.copy(fontWeight = FontWeight.Medium),
            color = if (selected) p.onAccent else p.textHi,
        )
    }
}

/** 图标按钮槽位：40dp 平滑圆角容器 + 发丝描边 + 深色线性图标，反馈走状态层。 */
@Composable
fun IconButtonSlot(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalPalette.current.textHi,
    filled: Boolean = false,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = HyperStyle.shape(t.radiusChip)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val intensity by animateFloatAsState(
        targetValue = HyperStyle.intensity(pressed, hovered, false),
        animationSpec = tween(motionMs(if (pressed) Motion.pressIn else Motion.pressOut), easing = Motion.emphasized),
        label = "iconSlotStateLayer",
    )

    Box(
        modifier = modifier
            .size(t.iconButtonSize)
            .background(if (filled) p.accent else p.bgGlass1, shape)
            .border(BorderStroke(t.strokeWidth, if (filled) p.accent else p.hairline), shape)
            .then(HyperStyle.layer(p, intensity, shape))
            .clickable(
                enabled = true,
                indication = null,
                interactionSource = interaction,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Image(
            imageVector = icon,
            contentDescription = contentDescription,
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(if (filled) p.onAccent else tint),
            modifier = Modifier.size(t.iconSize)
        )
    }
}
