package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

enum class ChipTone { Neutral, Accent, Ok, Warn, Err }

@Composable
fun Chip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: ChipTone = ChipTone.Neutral
) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(DesignTokens.radiusPill)

    // 根据 tone 映射边框与文字颜色
    val borderColor: Color = when (tone) {
        ChipTone.Neutral -> if (selected) p.accent else p.hairline
        ChipTone.Accent -> p.accent
        ChipTone.Ok -> p.ok
        ChipTone.Warn -> p.warn
        ChipTone.Err -> p.err
    }

    val textColor: Color = when (tone) {
        ChipTone.Neutral -> if (selected) p.onAccent else p.textMid
        ChipTone.Accent -> p.onAccent
        ChipTone.Ok -> p.ok
        ChipTone.Warn -> p.warn
        ChipTone.Err -> p.err
    }

    val fillColor: Color = if (selected) p.accentSoft else p.bgGlass1

    Row(
        modifier = modifier
            .heightIn(min = DesignTokens.minTouch)
            .background(color = fillColor, shape = shape)
            .border(BorderStroke(DesignTokens.strokeWidth, borderColor), shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                onClick = onClick
            )
            .padding(horizontal = DesignTokens.space2, vertical = DesignTokens.space1)
    ) {
        Text(
            text = text,
            style = DesignTokens.fontSM,
            color = textColor
        )
    }
}