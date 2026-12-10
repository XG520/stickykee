package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 表单输入域：玻璃底 + 聚焦描边，用于登录 / 服务器配置等表单页。
 * 与 SearchField 同一材质，额外支持掩码与键盘类型（密码、URL）。
 */
@Composable
fun GlassField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    var isFocused by remember { mutableStateOf(false) }

    val shape = HyperStyle.shape(t.radiusChip)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(t.minTouch)
            .shadow(t.cardElevation, shape)
            .background(p.bgGlass1, shape)
            // MD3 聚焦状态层（12%）：聚焦时整域轻微抬亮，与 SearchField 一致
            .then(HyperStyle.layer(p, HyperStyle.intensity(false, false, isFocused), shape))
            .border(BorderStroke(t.strokeWidth, if (isFocused) p.hairlineHi else p.hairline), shape)
            .padding(horizontal = t.space2),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = t.fontMD.copy(color = p.textHi),
            singleLine = true,
            cursorBrush = SolidColor(p.accentInk),
            visualTransformation = visualTransformation,
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboardType,
                imeAction = imeAction,
            ),
            modifier = Modifier
                .fillMaxSize()
                .onFocusChanged { state ->
                    if (isFocused != state.isFocused) {
                        isFocused = state.isFocused
                    }
                },
            decorationBox = { innerTextField ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = t.fontMD.copy(color = p.textLow),
                        )
                    }
                    innerTextField()
                }
            },
        )
    }
}
