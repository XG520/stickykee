package cn.stickykee.nativeapp.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Cottage
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

// 图标统一使用 Material Icons 的 Outlined（线性）风格，与参考 App 的细线图标一致
private fun Tab.icon(): ImageVector = when (this) {
    Tab.Home -> Icons.Outlined.Home
    Tab.Space -> Icons.Outlined.Map
    Tab.Devices -> Icons.Outlined.Devices
    Tab.Messages -> Icons.AutoMirrored.Outlined.Chat
    Tab.Life -> Icons.Outlined.Cottage
    Tab.Settings -> Icons.Outlined.Settings
}

/**
 * 底部导航：纯白背景 + 顶部 1dp 发丝分隔线。
 * 选中项 = 线性图标 + 浅黄胶囊底 + 深色文字（不只靠颜色表达状态）。
 * 内部处理导航栏安全区，App 开启 edge-to-edge 后不会被手势条遮挡。
 */
@Composable
fun GlassBottomBar(
    current: Tab,
    onSelect: (Tab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val t = DesignTokens

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(p.bgGlass1)
            .drawBehind {
                val linePx = t.strokeWidth.toPx()
                drawLine(p.hairline, Offset(0f, linePx / 2f), Offset(size.width, linePx / 2f), linePx)
            }
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(t.barHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            Tab.entries.forEach { tab ->
                val selected = tab == current
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            onClick = { onSelect(tab) },
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier
                            .background(
                                color = if (selected) p.accentPale else androidx.compose.ui.graphics.Color.Transparent,
                                shape = RoundedCornerShape(t.radiusChip),
                            )
                            .padding(horizontal = t.space1, vertical = t.space0),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            imageVector = tab.icon(),
                            contentDescription = tab.label,
                            tint = if (selected) p.textHi else p.textLow,
                            modifier = Modifier.size(t.iconSize),
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = tab.label,
                            style = t.fontXS.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (selected) p.textHi else p.textLow,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
