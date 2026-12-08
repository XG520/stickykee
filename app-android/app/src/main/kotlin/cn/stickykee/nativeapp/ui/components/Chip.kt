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
import androidx.compose.ui.text.font.FontWeight
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

enum class ChipTone { Neutral, Accent, Ok, Warn, Err }

/**
 * 胶囊标签：未选白底发丝描边，选中暖黄浅底 + 暖黄描边 + 深色文字。
 * 与按钮同一套圆角/描边语言，保证「标签也是按钮」的一致性。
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

    Row(
        modifier = modifier
            .heightIn(min = t.buttonHeightSm)
            .background(color = fillColor, shape = shape)
            .border(BorderStroke(t.strokeWidth, toneColor), shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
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
