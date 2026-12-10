package cn.stickykee.nativeapp.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.IconSpec
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Motion
import cn.stickykee.nativeapp.ui.theme.PagePadding
import cn.stickykee.nativeapp.ui.theme.RowSpec
import cn.stickykee.nativeapp.ui.theme.motionMs

/**
 * 小米（HyperOS）设置主页的行：左侧彩色圆角方块图标 + 标题 + 副标题 + 右侧状态文字 + chevron。
 * 沿用全局 HyperOS 口径：行高 54/68dp、分割线左 inset 16dp、MD3 状态层（无 ripple、无 scale）。
 * [glyphColor]/[glyph] 为该项的固定语义色与 filled 图标，深浅主题下都配白色图标。
 */
@Composable
fun SettingEntryRow(
    title: String,
    glyphColor: Color,
    glyph: ImageVector,
    modifier: Modifier = Modifier,
    sub: String? = null,
    value: String? = null,
    valueColor: Color? = null,
    onClick: () -> Unit,
    drawDivider: Boolean = true,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val hovered by interactionSource.collectIsHoveredAsState()
    val intensity by animateFloatAsState(
        targetValue = HyperStyle.intensity(pressed, hovered, false),
        animationSpec = tween(
            motionMs(if (pressed) Motion.pressIn else Motion.pressOut),
            easing = Motion.emphasized,
        ),
        label = "settingEntryStateLayer",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(if (sub != null) RowSpec.double else RowSpec.single)
            .drawBehind {
                if (drawDivider) {
                    val linePx = t.hairlineHighlight.toPx()
                    val y = size.height - linePx / 2f
                    drawLine(
                        color = p.divider,
                        start = Offset(PagePadding.horizontal.toPx(), y),
                        end = Offset(size.width, y),
                        strokeWidth = linePx,
                    )
                }
            }
            .then(HyperStyle.layer(p, intensity, RectangleShape))
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(horizontal = PagePadding.horizontal),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 小米式彩色圆角方块图标（28dp 方块，白色 filled 图标 18dp；圆角 10dp ≈ 方块的 1/3，观感圆润）
        Box(
            modifier = Modifier
                .size(28.dp)
                .background(glyphColor, HyperStyle.shape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = glyph,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(t.space3))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = t.fontMD, color = p.textHi, maxLines = 1)
            if (sub != null) {
                Spacer(Modifier.height(RowSpec.subLineGap))
                Text(text = sub, style = t.fontXS, color = p.textMid, maxLines = 1)
            }
        }
        Spacer(Modifier.width(t.space2))
        if (value != null) {
            Text(
                text = value,
                style = t.fontXS,
                color = valueColor ?: p.textMid,
                maxLines = 1,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        Spacer(Modifier.width(t.space1))
        // chevron 指向右：用旋转的箭头，与系统设置一致
        Icon(
            imageVector = ArrowChevronRight,
            contentDescription = "进入",
            tint = p.rowIcon,
            modifier = Modifier.size(IconSpec.chevron),
        )
    }
}

/** 小米设置箭头：细 chevron */
private val ArrowChevronRight: ImageVector = Icons.Filled.ChevronRight
