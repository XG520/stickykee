package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.IconSpec
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * HyperOS 可跳转行：标题 + 当前值 + 20dp chevron。
 * 几何与分割线口径同 [ListItemRow]。
 */
@Composable
fun HyperActionRow(
    title: String,
    value: String? = null,
    onClick: () -> Unit,
    drawDivider: Boolean = true,
    enabled: Boolean = true,
) {
    val p = LocalPalette.current
    ListItemRow(
        title = title,
        drawDivider = drawDivider,
        onClick = if (enabled) onClick else null,
        trailingContent = {
            Box(contentAlignment = Alignment.Center) {
                if (value != null) {
                    Text(
                        text = value,
                        style = DesignTokens.fontXS,
                        color = p.textMid,
                        maxLines = 1,
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = "进入",
                    tint = if (enabled) p.rowIcon else p.textLow,
                    modifier = Modifier.size(IconSpec.chevron),
                )
            }
        },
    )
}
