package cn.stickykee.nativeapp.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Motion
import cn.stickykee.nativeapp.ui.theme.motionMs

enum class ChipTone { Neutral, Accent, Ok, Warn, Err }

/**
 * 胶囊标签：未选容器底 + 发丝描边，选中 tone 浅底 + tone 描边 + tone 文字。
 * 反馈走 MD3 状态层（按压 10% / 悬停 8%），无 ripple；胶囊保持半圆（连续曲率只作用于非胶囊圆角）。
 */
@Composable
fun Chip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: ChipTone = ChipTone.Neutral
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = RoundedCornerShape(t.radiusPill)

    // 根据 tone 映射边框与文字颜色
    val toneColor: Color = when (tone) {
        ChipTone.Neutral -> if (selected) p.accent else p.hairline
        ChipTone.Accent -> p.accent
        ChipTone.Ok -> p.ok
        ChipTone.Warn -> p.warn
        ChipTone.Err -> p.err
    }

    val textColor: Color = when (tone) {
        ChipTone.Neutral -> if (selected) p.textHi else p.textMid
        ChipTone.Accent -> p.accentInk
        ChipTone.Ok -> p.ok
        ChipTone.Warn -> p.warn
        ChipTone.Err -> p.err
    }

    val fillColor: Color = if (selected) p.accentPale else p.bgGlass1

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val hovered by interactionSource.collectIsHoveredAsState()
    val intensity by animateFloatAsState(
        targetValue = HyperStyle.intensity(pressed, hovered, false),
        animationSpec = tween(motionMs(if (pressed) Motion.pressIn else Motion.pressOut), easing = Motion.emphasized),
        label = "chipStateLayer",
    )

    Row(
        modifier = modifier
            .heightIn(min = t.buttonHeightSm)
            .background(color = fillColor, shape = shape)
            .border(BorderStroke(t.strokeWidth, toneColor), shape)
            .then(HyperStyle.layer(p, intensity, shape))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = t.space2, vertical = t.space0)
    ) {
        Text(
            text = text,
            style = t.fontSM.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
            color = textColor
        )
    }
}
