package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

// 主按钮：accent 填充，圆角 chip，加载时显示进度指示器并禁用点击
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
    val shape = RoundedCornerShape(DesignTokens.radiusChip)
    val isDisabled = !enabled || loading

    Box(
        modifier = modifier
            .then(if (fullWidth) Modifier.fillMaxWidth() else Modifier)
            .height(DesignTokens.buttonHeight)
            .background(p.accent, shape)
            .alpha(if (isDisabled) 0.5f else 1f)
            .clickable(
                enabled = !isDisabled,
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        if (loading) {
            CircularProgressIndicator(
                color = p.onAccent,
                strokeWidth = DesignTokens.strokeWidth,
                modifier = Modifier.size(DesignTokens.spinnerSize)
            )
        } else {
            Text(
                text = text,
                color = p.onAccent,
                style = DesignTokens.fontLG.copy(fontWeight = FontWeight.SemiBold)
            )
        }
    }
}

// 次级按钮：玻璃质感背景 + hairline 边框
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
    val shape = RoundedCornerShape(DesignTokens.radiusChip)
    val isDisabled = !enabled || loading

    Box(
        modifier = modifier
            .then(if (fullWidth) Modifier.fillMaxWidth() else Modifier)
            .height(DesignTokens.buttonHeight)
            .background(p.bgGlass1, shape)
            .border(BorderStroke(DesignTokens.hairlineHighlight, p.hairline), shape)
            .alpha(if (isDisabled) 0.5f else 1f)
            .clickable(
                enabled = !isDisabled,
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        if (loading) {
            CircularProgressIndicator(
                color = p.textHi,
                strokeWidth = DesignTokens.strokeWidth,
                modifier = Modifier.size(DesignTokens.spinnerSize)
            )
        } else {
            Text(
                text = text,
                color = p.textHi,
                style = DesignTokens.fontLG.copy(fontWeight = FontWeight.Medium)
            )
        }
    }
}

// 图标按钮槽位：44dp 正方形，hairline 边框，无填充
@Composable
fun IconButtonSlot(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalPalette.current.textMid
) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(DesignTokens.radiusChip)

    Box(
        modifier = modifier
            .size(44.dp)
            .border(BorderStroke(DesignTokens.hairlineHighlight, p.hairline), shape)
            .clickable(
                enabled = true,
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Image(
            imageVector = icon,
            contentDescription = contentDescription,
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(tint),
            modifier = Modifier.size(DesignTokens.iconSize)
        )
    }
}