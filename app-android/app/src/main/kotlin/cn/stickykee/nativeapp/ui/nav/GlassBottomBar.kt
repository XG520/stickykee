package cn.stickykee.nativeapp.ui.nav

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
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
 * 自绘玻璃态底部导航：半透明玻璃层 + 1dp 描边 + 顶部内高光线 + 软阴影。
 * 选中项用「强调底 + 强调色图标文字」双重表达（不只靠颜色）。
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
    val shape = RoundedCornerShape(topStart = t.radiusCard, topEnd = t.radiusCard)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .shadow(t.cardElevation, shape)
            .background(p.bgGlass1, shape)
            .border(BorderStroke(t.strokeWidth, p.hairline), shape)
            .navigationBarsPadding()
    ) {
        // 顶部内高光线：水平内缩，跟随圆角
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = t.space3)
                .height(t.hairlineHighlight)
                .background(p.hairlineHi)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(t.barHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            Tab.entries.forEach { tab ->
                val selected = tab == current
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            onClick = { onSelect(tab) },
                            interactionSource = remember { MutableInteractionSource() },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    val label = if (maxWidth < 72.dp && tab == Tab.Devices) "设备" else tab.label
                    Column(
                        modifier = Modifier
                            .background(
                                color = if (selected) p.accentSoft else androidx.compose.ui.graphics.Color.Transparent,
                                shape = RoundedCornerShape(t.radiusChip),
                            )
                            .padding(horizontal = t.space1, vertical = t.space0),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            imageVector = tab.icon(),
                            contentDescription = tab.label,
                            tint = if (selected) p.accentInk else p.textLow,
                            modifier = Modifier.size(t.iconSize),
                        )
                        Spacer(Modifier.height(t.space0))
                        Text(
                            text = label,
                            style = t.fontXS,
                            color = if (selected) p.accentInk else p.textLow,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
