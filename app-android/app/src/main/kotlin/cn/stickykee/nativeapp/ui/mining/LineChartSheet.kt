package cn.stickykee.nativeapp.ui.mining

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.components.SegmentedControl
import cn.stickykee.nativeapp.ui.launcher.displayName
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import java.util.Locale
import kotlin.math.abs

/**
 * 折线图卡片详情：24h / 7天 / 30天历史、点击采样点查看数值、区间统计与趋势解读。
 * 仅未绑定实体时展示模拟序列；已绑定实体即使历史稀疏，也保留当前/已有真实数值并明确标注。
 */
@Composable
fun LineChartDetailSheet(
    entity: DisplayEntity?,
    entityApi: EntityApi,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val ranges = listOf("24小时", "7天", "30天")
    val rangeSec = listOf(24L * 3600, 7L * 86400, 30L * 86400)
    var rangeIdx by remember { mutableStateOf(0) }
    var points by remember { mutableStateOf<List<ChartPoint>>(emptyList()) }
    var simulated by remember { mutableStateOf(entity == null) }
    var loading by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<Int?>(null) }
    var chartMode by remember { mutableStateOf(SensorChartMode.AUTO) }

    val entityState = entity?.state
    val entityLastUpdated = entity?.lastUpdated
    LaunchedEffect(entity?.entityId, rangeIdx, entityApi, entityState, entityLastUpdated) {
        loading = true
        selected = null
        note = null
        val eid = entity?.entityId
        if (entity == null || eid.isNullOrBlank()) {
            simulated = true
            points = DataMiningEngine.simulatedSensorSeries("demo_temp", rangeSec[rangeIdx], unit = "°C")
            loading = false
            return@LaunchedEffect
        }
        val real = runCatching {
            DataMiningEngine.loadHistory(entityApi, eid, rangeSec[rangeIdx])
        }.getOrNull().orEmpty()
        points = DataMiningEngine.mergeCurrentState(real, entity.state, entity.lastUpdated)
        simulated = false
        note = if (points.size < 2) "历史样本较少，展示当前/已有数值" else null
        loading = false
    }

    val unit = entity?.unit.orEmpty().ifBlank { if (entity == null) "°C" else "" }
    val label = entity?.let(::displayName)?.ifBlank { entity.entityId } ?: "数据趋势"
    val insight = remember(points, unit) { DataMiningEngine.analyzeSensor(points, unit) }
    val selPoint = selected?.takeIf { it in points.indices }?.let { points[it] }
    val decimals = if (unit == "°C" || unit == "%" || unit.isEmpty()) 1 else 2
    val lineColor = if (insight != null && insight.change < 0) p.err else p.accent
    val advice = remember(points) { DataMiningEngine.recommendSensorChart(points) }
    val activeKind = when (chartMode) {
        SensorChartMode.AUTO -> advice.kind
        SensorChartMode.LINE -> SensorChartKind.LINE
        SensorChartMode.AREA -> SensorChartKind.AREA
        SensorChartMode.BAR -> SensorChartKind.BAR
        SensorChartMode.HISTOGRAM -> SensorChartKind.HISTOGRAM
    }
    val barPoints = remember(points) { DataMiningEngine.bucketAverage(points, 12) }
    val histBins = remember(points) { DataMiningEngine.histogramBins(points, 10) }
    val distSummary = remember(points, histBins, unit) {
        DataMiningEngine.describeDistribution(points, histBins, unit)
    }

    GlassSheet(title = label, onDismissRequest = onDismiss, scrollableContent = true) {
        // 数据源状态
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                if (simulated) "模拟数据" else "HA 历史",
                style = t.fontXS.copy(fontWeight = FontWeight.SemiBold, color = if (simulated) p.warn else p.accentInk),
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background((if (simulated) p.warn else p.accent).copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
            Text(
                when {
                    entity == null -> "未绑定实体 · 在桌面长按卡片可配置数据源"
                    simulated -> note ?: "历史数据不足，已切换模拟演示"
                    note != null -> note.orEmpty()
                    else -> "${entity.entityId} · ${points.size} 个采样点"
                },
                style = t.fontXS.copy(color = p.textMid),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        // 当前值 / 区间变化
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    points.lastOrNull()?.let { "${DataMiningEngine.formatNum(it.v, decimals)}$unit" } ?: "—",
                    style = t.fontXL.copy(fontWeight = FontWeight.SemiBold, color = p.textHi),
                    maxLines = 1,
                )
                Text(
                    "当前值 · 点击曲线可查看历史点",
                    style = t.fontXS.copy(color = p.textMid), maxLines = 1,
                )
            }
            if (insight != null) {
                val up = insight.change >= 0
                Text(
                    DataMiningEngine.signedPct(insight.changePct),
                    style = t.fontSM.copy(fontWeight = FontWeight.SemiBold, color = if (up) p.err else p.ok),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background((if (up) p.err else p.ok).copy(alpha = 0.13f))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }

        SegmentedControl(
            options = ranges,
            selectedIndex = rangeIdx,
            onSelect = { rangeIdx = it },
            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        )

        // 图表
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(t.radiusCard))
                .background(p.bgGlass1)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SENSOR_CHART_MODES.forEach { mode ->
                    CompactChartChip(
                        text = mode.label,
                        selected = chartMode == mode,
                        onClick = {
                            chartMode = mode
                            selected = null
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Text(
                if (chartMode == SensorChartMode.AUTO) {
                    "智能推荐：${activeKind.label()} · ${advice.reason}"
                } else {
                    "手动选择：${activeKind.label()} · 智能建议 ${advice.kind.label()}"
                },
                style = t.fontXS.copy(color = if (chartMode == SensorChartMode.AUTO) p.accentInk else p.textMid),
                maxLines = 2,
                modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val readout = when (activeKind) {
                    SensorChartKind.HISTOGRAM -> selected?.takeIf { it in histBins.indices }?.let { idx ->
                        val b = histBins[idx]
                        "${DataMiningEngine.formatNum(b.start, decimals)}–${DataMiningEngine.formatNum(b.end, decimals)}$unit · ${b.count} 点"
                    } ?: "点击柱体查看数值分布"
                    SensorChartKind.BAR -> selected?.takeIf { it in barPoints.indices }?.let { idx ->
                        val pattern = if (rangeIdx == 0) "HH:mm" else "MM-dd"
                        "${DataMiningEngine.formatTime(barPoints[idx].t, pattern)} · 均值 ${DataMiningEngine.formatNum(barPoints[idx].v, decimals)}"
                    } ?: "点击柱体看时段均值"
                    else -> selPoint?.let { "${DataMiningEngine.formatTime(it.t)} · ${DataMiningEngine.formatNum(it.v, decimals)}$unit" }
                        ?: "点击曲线查看历史点"
                }
                val hit = when (activeKind) {
                    SensorChartKind.HISTOGRAM -> selected?.let { it in histBins.indices } == true
                    SensorChartKind.BAR -> selected?.let { it in barPoints.indices } == true
                    else -> selPoint != null
                }
                Text(
                    readout,
                    style = t.fontXS.copy(color = if (hit) p.textHi else p.textMid, fontWeight = if (hit) FontWeight.Medium else FontWeight.Normal),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                points.takeIf { it.size >= 2 }?.let { pts ->
                    val mn = pts.minOf { it.v }
                    val mx = pts.maxOf { it.v }
                    Text(
                        if (activeKind == SensorChartKind.HISTOGRAM) "${pts.size} 点"
                        else "高 ${DataMiningEngine.formatNum(mx, decimals)}  低 ${DataMiningEngine.formatNum(mn, decimals)}",
                        style = t.fontXS.copy(color = p.textMid),
                        maxLines = 1,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
            if (loading) {
                Box(Modifier.fillMaxWidth().height(190.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = p.accent, strokeWidth = 2.5.dp, modifier = Modifier.height(26.dp))
                }
            } else {
                when (activeKind) {
                    SensorChartKind.LINE -> InteractiveLineChart(
                        points = points,
                        lineColor = lineColor,
                        gridColor = p.textMid,
                        selectedIndex = selected,
                        onSelect = { selected = if (selected == it) null else it },
                        height = 190.dp,
                        filled = false,
                    )
                    SensorChartKind.AREA -> InteractiveLineChart(
                        points = points,
                        lineColor = lineColor,
                        gridColor = p.textMid,
                        selectedIndex = selected,
                        onSelect = { selected = if (selected == it) null else it },
                        height = 190.dp,
                        filled = true,
                        fillAlpha = 0.34f,
                        strokeDp = 2.8.dp,
                    )
                    SensorChartKind.BAR -> InteractiveBarChart(
                        points = barPoints,
                        barColor = lineColor,
                        gridColor = p.textMid,
                        selectedIndex = selected,
                        onSelect = { selected = if (selected == it) null else it },
                        height = 190.dp,
                    )
                    SensorChartKind.HISTOGRAM -> HistogramChart(
                        bins = histBins,
                        barColor = lineColor,
                        gridColor = p.textMid,
                        selectedIndex = selected,
                        onSelect = { selected = if (selected == it) null else it },
                        height = 190.dp,
                    )
                }
            }
            if (points.size >= 2) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    when (activeKind) {
                        SensorChartKind.HISTOGRAM -> {
                            Text(
                                "低 ${DataMiningEngine.withUnit(DataMiningEngine.formatNum(points.minOf { it.v }, decimals), unit)}",
                                style = t.fontXS.copy(color = p.textMid),
                            )
                            Text(
                                "高 ${DataMiningEngine.withUnit(DataMiningEngine.formatNum(points.maxOf { it.v }, decimals), unit)}",
                                style = t.fontXS.copy(color = p.textMid),
                            )
                        }
                        SensorChartKind.BAR -> {
                            Text(DataMiningEngine.formatTime(barPoints.first().t), style = t.fontXS.copy(color = p.textMid))
                            Text(DataMiningEngine.formatTime(barPoints.last().t), style = t.fontXS.copy(color = p.textMid))
                        }
                        else -> {
                            Text(DataMiningEngine.formatTime(points.first().t), style = t.fontXS.copy(color = p.textMid))
                            Text(DataMiningEngine.formatTime(points.last().t), style = t.fontXS.copy(color = p.textMid))
                        }
                    }
                }
            }
            if (activeKind == SensorChartKind.HISTOGRAM && distSummary != null) {
                Text(
                    distSummary,
                    style = t.fontXS.copy(color = p.textMid),
                    maxLines = 2,
                    modifier = Modifier.padding(top = 5.dp),
                )
            }
        }

        if (insight != null) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SheetStat("区间最高", "${DataMiningEngine.formatNum(insight.max, decimals)}$unit", Modifier.weight(1f))
                SheetStat("区间最低", "${DataMiningEngine.formatNum(insight.min, decimals)}$unit", Modifier.weight(1f))
                SheetStat("均值", "${DataMiningEngine.formatNum(insight.avg, decimals)}$unit", Modifier.weight(1f))
                SheetStat("波动率", String.format(Locale.ROOT, "%.1f%%", insight.volatilityPct), Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(t.radiusCard))
                    .background(p.accent.copy(alpha = 0.08f))
                    .padding(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("趋势洞察", style = t.fontXS.copy(color = p.textMid))
                    Spacer(Modifier.height(0.dp))
                    Text(
                        insight.trend,
                        style = t.fontSM.copy(color = p.accentInk, fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                Text(
                    insight.summary,
                    style = t.fontSM.copy(color = p.textHi),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
internal fun SheetStat(label: String, value: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(t.radiusCard))
            .background(p.bgGlass1)
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        Text(label, style = t.fontXS.copy(color = p.textMid), maxLines = 1)
        Text(
            value,
            style = t.fontSM.copy(fontWeight = FontWeight.SemiBold, color = p.textHi),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}