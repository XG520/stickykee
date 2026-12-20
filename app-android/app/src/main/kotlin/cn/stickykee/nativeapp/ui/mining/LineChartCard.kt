package cn.stickykee.nativeapp.ui.mining

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.ui.launcher.displayName
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.ThemeRuntime
import java.util.Locale
import kotlin.math.abs

private const val CARD_RANGE_SEC = 24L * 3600

/**
 * 桌面预设「折线图」卡片：
 * - 绑定数值传感器后读取近 24h HA 历史，并把当前 HA 状态并入曲线；
 * - 未绑定时才使用内置模拟序列；已绑定实体即使历史稀疏，也不回退模拟数据；
 * - 点击卡片由桌面层打开 [LineChartDetailSheet] 查看完整区间历史与洞察。
 */
@Composable
fun PresetLineChartCard(entity: DisplayEntity?, modifier: Modifier) {
    val p = LocalPalette.current
    val t = DesignTokens
    val wv = ThemeRuntime.view.resources.widget
    val radius = t.radiusCard * wv.radiusScale.toFloat()
    val shape = RoundedCornerShape(radius)
    val bg = wv.bg ?: p.accentPale
    val bgEnd = wv.bg ?: p.bgGlass2
    val text = wv.text ?: p.textHi
    val sub = (wv.text ?: p.textMid).copy(alpha = 0.72f)
    val accent = wv.accent ?: p.accentInk

    val eid = entity?.entityId.orEmpty()
    val entityState = entity?.state
    val entityLastUpdated = entity?.lastUpdated
    var points by remember(eid) { mutableStateOf(DataMiningRuntime.cached(eid, CARD_RANGE_SEC)) }
    var loading by remember(eid) { mutableStateOf(false) }

    LaunchedEffect(eid) {
        if (eid.isBlank()) {
            points = null
            return@LaunchedEffect
        }
        if (points == null) loading = true
        points = DataMiningRuntime.loadCached(eid, CARD_RANGE_SEC)
        loading = false
    }

    val mergedPoints = remember(eid, points, entityState, entityLastUpdated) {
        if (eid.isBlank()) emptyList()
        else DataMiningEngine.mergeCurrentState(points.orEmpty(), entityState.orEmpty(), entityLastUpdated)
    }
    val real = mergedPoints.isNotEmpty()
    val shown = remember(entity, mergedPoints, eid) {
        if (entity == null) {
            DataMiningEngine.simulatedSensorSeries(eid.ifBlank { "demo_temp" }, CARD_RANGE_SEC)
        } else {
            mergedPoints
        }
    }
    val unit = entity?.unit.orEmpty().ifBlank { if (entity == null) "°C" else "" }
    val title = entity?.let(::displayName)?.ifBlank { entity.entityId.substringAfter('.') } ?: "数据趋势"
    val last = shown.lastOrNull()?.v
    val first = shown.firstOrNull()?.v
    val pct = if (last != null && first != null && abs(first) > 1e-9) (last - first) / first * 100.0 else 0.0
    val up = pct >= 0
    val trendColor = if (up) p.err else p.ok
    val decimals = if (unit == "°C" || unit == "%" || unit.isEmpty()) 1 else 2
    val badge = when {
        entity == null -> "模拟"
        loading && points == null -> "加载中"
        real -> "24H"
        else -> "无历史"
    }
    val badgeBg = if (real) accent.copy(alpha = 0.16f) else p.warn.copy(alpha = 0.16f)
    val badgeFg = if (real) accent else p.warn

    Column(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(bg, bgEnd)), shape)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                title,
                style = t.fontSM.copy(fontWeight = FontWeight.SemiBold, color = text),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                badge,
                style = t.fontXS.copy(fontWeight = FontWeight.SemiBold, color = badgeFg, letterSpacing = 0.3.sp),
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(badgeBg)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                last?.let { DataMiningEngine.formatNum(it, decimals) } ?: "—",
                style = t.fontXL.copy(fontWeight = FontWeight.SemiBold, color = text),
                maxLines = 1,
            )
            if (unit.isNotBlank()) {
                Text(
                    unit,
                    style = t.fontXS.copy(color = sub),
                    maxLines = 1,
                    modifier = Modifier.padding(start = 3.dp, bottom = 3.dp),
                )
            }
            Text(
                DataMiningEngine.signedPct(pct),
                style = t.fontXS.copy(fontWeight = FontWeight.SemiBold, color = trendColor),
                maxLines = 1,
                modifier = Modifier.weight(1f).padding(start = 6.dp, bottom = 2.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 3.dp)
                .height(52.dp),
        ) {
            SparklineChart(
                points = shown,
                lineColor = accent,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                strokeDp = 2.2.dp,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val mn = shown.minOfOrNull { it.v }
            val mx = shown.maxOfOrNull { it.v }
            Text(
                mn?.let { "低 ${DataMiningEngine.formatNum(it, decimals)}" } ?: "低 —",
                style = t.fontXS.copy(color = sub),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                mx?.let { "高 ${DataMiningEngine.formatNum(it, decimals)}" } ?: "高 —",
                style = t.fontXS.copy(color = sub),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
    }
}