package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.theme.WidgetStyleSpec
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.ThemeRuntime
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 预设小组件：内置于桌面系统、可像图标一样自由添加/删除/排布的小组件（非卡片编辑器产物）。 */
data class PresetEntry(
    val presetId: String,
    val label: String,
    val w: Int,
    val h: Int,
)

/** 当前注册的预设小组件（后续可扩展天气/电量等）。 */
val PRESET_ENTRIES = listOf(
    PresetEntry("clock", "时钟", 4, 1),
)

val PRESET_GLYPHS: Map<String, ImageVector> = mapOf(
    "clock" to Icons.Outlined.Schedule,
)

fun presetItem(presetId: String): LauncherItem? =
    PRESET_ENTRIES.firstOrNull { it.presetId == presetId }
        ?.let { LauncherItem(kind = "preset", presetId = it.presetId, w = it.w, h = it.h) }

/**
 * 预设小组件渲染入口：按 presetId 分发。时钟卡样式对齐原顶部信息卡（渐变底 + 大时间 + 日期），
 * 但作为网格内元素渲染，尺寸随占格（默认 4×1）。
 */
@Composable
fun PresetWidgetView(
    presetId: String,
    now: Long,
    modifier: Modifier = Modifier,
) {
    when (presetId) {
        "clock" -> PresetClockView(now, modifier)
        else -> {}
    }
}

@Composable
private fun PresetClockView(now: Long, modifier: Modifier) {
    val p = LocalPalette.current
    val t = DesignTokens
    // 主题小组件规格（快照订阅）：换主题后组件背景/文字/圆角/密度即时刷新
    val wv = ThemeRuntime.view.resources.widget
    val radius = t.radiusCard * wv.radiusScale.toFloat()
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(radius)
    val bg = wv.bg ?: p.accentPale
    val bgEnd = wv.bg ?: p.bgGlass2
    val text = wv.text ?: p.textHi
    val sub = wv.text?.copy(alpha = 0.72f) ?: p.textMid
    val accent = wv.accent ?: p.accentInk
    val padH = when (wv.density) {
        WidgetStyleSpec.DENSITY_COMPACT -> 12.dp
        WidgetStyleSpec.DENSITY_RELAXED -> 24.dp
        else -> 18.dp
    }
    val padV = when (wv.density) {
        WidgetStyleSpec.DENSITY_COMPACT -> 6.dp
        WidgetStyleSpec.DENSITY_RELAXED -> 16.dp
        else -> 10.dp
    }
    val isStack = wv.layout == WidgetStyleSpec.LAYOUT_STACK
    val time = remember(now) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now)) }
    val date = remember(now) { SimpleDateFormat("M月d日 E", Locale.CHINA).format(Date(now)) }

    Column(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(bg, bgEnd)), shape)
            .padding(horizontal = padH, vertical = padV),
        verticalArrangement = Arrangement.Center,
    ) {
        if (isStack) {
            Text(
                text = time,
                style = androidx.compose.ui.text.TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Light, fontFamily = DesignTokens.fontFamily),
                color = accent, maxLines = 1,
            )
            Text(
                text = date,
                style = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal, fontFamily = DesignTokens.fontFamily),
                color = sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        } else {
            Row(verticalAlignment = androidx.compose.ui.Alignment.Bottom) {
                Text(
                    text = time,
                    // 字号属卡片画布口径（不参与主题替换），字族跟随主题
                    style = androidx.compose.ui.text.TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Light, fontFamily = DesignTokens.fontFamily),
                    color = text, maxLines = 1,
                )
                Text(
                    text = date,
                    style = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal, fontFamily = DesignTokens.fontFamily),
                    color = sub,
                    modifier = Modifier.weight(1f).padding(start = 10.dp, bottom = 4.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End,
                )
            }
        }
    }
}
