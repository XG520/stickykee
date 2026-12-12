package cn.stickykee.nativeapp.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 玻璃浮层组件族（全应用共用一套，地图 / 足迹回放 / 底部播放条都走这里）。
 *
 * 设计口径：底图之上的浮层不做半透明 —— 高德底图信息密度太高（乡镇名、道路名、
 * 绿地色块全都会穿过浮层文字），半透明面板读起来就是一团糊。统一改成不透明卡片色 +
 * 22dp 圆角 + 柔阴影 + 1dp 描边，把浮层从地图上抬起来，文字对比度始终达标。
 * 所有颜色/圆角/字号都取自主题 token，主题切换即时生效。
 */

/** 玻璃面板：主浮层容器，纵向间距 10dp */
@Composable
fun SkGlassCard(
    modifier: Modifier = Modifier,
    shapeRadius: Int = 22,
    contentPadding: Int = 14,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(shapeRadius.dp)
    Column(
        modifier = modifier
            .shadow(12.dp, shape, clip = false)
            .clip(shape)
            .background(p.cardBg.copy(alpha = 1f))
            .border(1.dp, p.divider.copy(alpha = 0.45f), shape)
            .padding(horizontal = contentPadding.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/** 薄玻璃胶囊：比面板更矮更窄，只承载一行摘要 */
@Composable
fun SkGlassPill(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .shadow(8.dp, shape, clip = false)
            .clip(shape)
            .background(p.cardBg.copy(alpha = 1f))
            .border(1.dp, p.divider.copy(alpha = 0.45f), shape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** 面板标题：强调色短竖条 + 粗体标题，替代灰色 micro label */
@Composable
fun SkPanelTitle(text: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .width(3.dp)
                .height(14.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(p.accent),
        )
        Text(
            text = text,
            style = DesignTokens.fontMD.copy(fontWeight = FontWeight.Bold),
            color = p.textHi,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/**
 * 玻璃面板内的胶囊：实心底 + 细描边，未选中状态也能看清（通用 SkChip 在玻璃上会糊成一片）。
 * 用于图层 / 时间范围 / 开关这类短标签。
 */
@Composable
fun SkGlassChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(CircleShape)
            .background(if (selected) p.accent else Sk.surfaceHigh())
            .then(
                if (selected) Modifier
                else Modifier.border(1.dp, p.divider.copy(alpha = 0.55f), CircleShape),
            )
            .skPressable(scaleTo = 0.94f, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = SkType.sub.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
            color = if (selected) p.onAccent else p.textHi,
            maxLines = 1,
        )
    }
}

/**
 * 玻璃面板内的"下拉选择行"：长相与表单字段一致（微标签 + 值 + 箭头），
 * 点击后由调用方弹出 Sheet 列表 —— 选项很多、名字很长时不要让面板自己变成一长串。
 */
@Composable
fun SkGlassSelectRow(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "未选择",
    enabled: Boolean = true,
) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(Sk.fieldSurface())
            .border(1.dp, p.divider.copy(alpha = 0.45f), shape)
            .then(if (enabled) Modifier.skPressable(scaleTo = 0.98f, onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = label, style = SkType.label, color = p.textLow)
            Text(
                text = value.ifBlank { placeholder },
                style = SkType.sub.copy(fontWeight = FontWeight.Medium),
                color = if (value.isBlank()) p.textLow else p.textHi,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
        Icon(
            imageVector = Icons.Outlined.ExpandMore,
            contentDescription = null,
            tint = p.textLow,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 玻璃面板内的单选项行：左侧指示点 + 名称 + 可选副标题，长名字省略而不是被切掉 */
@Composable
fun SkGlassOption(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(shape)
            .background(if (selected) p.accent.copy(alpha = 0.16f) else Sk.surfaceHigh())
            .then(
                if (selected) Modifier.border(1.dp, p.accent.copy(alpha = 0.55f), shape)
                else Modifier.border(1.dp, p.divider.copy(alpha = 0.45f), shape),
            )
            .skPressable(scaleTo = 0.98f, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(16.dp)
                .clip(CircleShape)
                .border(1.5.dp, if (selected) p.accent else p.divider, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(p.accent),
                )
            }
        }
        Column(Modifier.padding(start = 10.dp)) {
            Text(
                text = title,
                style = SkType.sub.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                color = p.textHi,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = SkType.sub,
                    color = p.textLow,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
