package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

@Composable
fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onFocusChange: (Boolean) -> Unit = {}
) {
    val p = LocalPalette.current
    var isFocused by remember { mutableStateOf(false) }

    val shape = RoundedCornerShape(DesignTokens.radiusChip)
    val borderColor = if (isFocused) p.hairlineHi else p.hairline

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .shadow(DesignTokens.cardElevation, shape)
            .background(p.bgGlass1, shape)
            .border(BorderStroke(DesignTokens.strokeWidth, borderColor), shape)
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = DesignTokens.fontMD.copy(color = p.textHi),
            placeholder = {
                Text(
                    text = placeholder,
                    style = DesignTokens.fontMD.copy(color = p.textLow)
                )
            },
            singleLine = true,
            modifier = Modifier
                .matchParentSize()
                .padding(horizontal = DesignTokens.space2),
            decorationBox = { innerTextField ->
                innerTextField()
            },
            onFocusChanged = { focused ->
                isFocused = focused
                onFocusChange(focused)
            }
        )
    }
}