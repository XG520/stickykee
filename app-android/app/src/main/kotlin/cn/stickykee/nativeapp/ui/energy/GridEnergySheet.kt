package cn.stickykee.nativeapp.ui.energy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.components.SegmentedControl
import cn.stickykee.nativeapp.ui.mining.ChartPoint
import cn.stickykee.nativeapp.ui.mining.CompactChartChip
import cn.stickykee.nativeapp.ui.mining.DataMiningEngine
import cn.stickykee.nativeapp.ui.mining.InteractiveBarChart
import cn.stickykee.nativeapp.ui.mining.InteractiveLineChart
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import java.util.Locale

private val TREND_METRICS = listOf(
    GridMetric.ACCOUNT_BALANCE to "账户余额",
    GridMetric.YEAR_USAGE to "年用电量",
    GridMetric.YEAR_CHARGE to "年电费",
    GridMetric.MONTH_USAGE to "本月用电",
)

private val TREND_RANGES = listOf(
    "7天" to 7L * 86400,
    "30天" to 30L * 86400,
    "90天" to 90L * 86400,
)

private val GRID_SECTION_ORDER = listOf("年度累计", "本月", "昨日", "账户与结算")

/**
 * 国家电网能源卡片详情：
 * 概览指标 + 分时用电柱状图（本月/昨日切换）+ 历史趋势折线图 + 全部 20 项传感器读数。
 */
@Composable
fun GridEnergyDetailSheet(
    anchorEntityId: String,
    entities: Map<String, DisplayEntity>,
    entityApi: EntityApi,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val account = remember(anchorEntityId, entities) { resolveGridEnergy(anchorEntityId, entities) }

    if (account == null) {
        GlassSheet(title = "国家电网能源", onDismissRequest = onDismiss, scrollableContent = true) {
            Text(
                "未找到国家电网传感器。请确认 Home Assistant 已配置 sgcc_power 集成，或在桌面长按卡片重新绑定。",
                style = t.fontSM.copy(color = p.textMid),
                modifier = Modifier.padding(vertical = 20.dp),
            )
        }
        return
    }

    // ---- 分时用电 ----
    var dailyBreakdown by remember { mutableStateOf(false) }
    var selectedBar by remember { mutableStateOf<Int?>(null) }
    val breakdownMetrics = if (dailyBreakdown) DAILY_BREAKDOWN_METRICS else MONTH_BREAKDOWN_METRICS
    val barValues = breakdownMetrics.map { account[it].numeric.coerceAtLeast(0.0) }
    val barTotal = barValues.sum()
    val barPoints = remember(barValues) { barValues.mapIndexed { i, v -> ChartPoint(i.toLong(), v) } }
    val barColors = listOf(p.err, p.warn, p.accentInk, p.ok)
    val selectedIdx = selectedBar?.takeIf { it in barValues.indices }

    // ---- 历史趋势 ----
    var trendMetricIdx by remember { mutableStateOf(0) }
    var rangeIdx by remember { mutableStateOf(1) }
    var trendPoints by remember { mutableStateOf<List<ChartPoint>>(emptyList()) }
    var trendLoading by remember { mutableStateOf(false) }
    var hasTrendError by remember { mutableStateOf(false) }
    var selectedTrend by remember { mutableStateOf<Int?>(null) }
    val trendMetric = TREND_METRICS[trendMetricIdx].first
    val trendEntity = account[trendMetric].entity
    LaunchedEffect(trendEntity?.entityId, rangeIdx, entityApi) {
        selectedTrend = null
        hasTrendError = false
        val eid = trendEntity?.entityId
        if (eid.isNullOrBlank()) {
            trendPoints = emptyList()
            trendLoading = false
            return@LaunchedEffect
        }
        trendLoading = true
        trendPoints = runCatching {
            DataMiningEngine.loadHistory(entityApi, eid, TREND_RANGES[rangeIdx].second)
        }.onFailure { hasTrendError = true }.getOrNull().orEmpty()
        trendLoading = false
    }

    val stale = account.staleDays
    val monthUsage = account[GridMetric.MONTH_USAGE]
    val yearUsage = account[GridMetric.YEAR_USAGE]
    val balance = account[GridMetric.ACCOUNT_BALANCE]
    val yearCharge = account[GridMetric.YEAR_CHARGE]

    GlassSheet(title = account.title, onDismissRequest = onDismiss, scrollableContent = true) {
        // 数据源状态
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "国家电网 sgcc_power",
                style = t.fontXS.copy(fontWeight = FontWeight.SemiBold, color = p.accentInk),
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(p.accent.copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
            Text(
                "尾号 ${account.accountSuffix} · ${account.sensorCount} 项传感器",
                style = t.fontXS.copy(color = p.textMid),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                when {
                    stale != null && stale > 0 -> "滞后 ${stale} 天"
                    else -> "已更新 ${account.updatedTime}"
                },
                style = t.fontXS.copy(color = if (stale != null && stale > 0) p.warn else p.textMid),
                maxLines = 1,
            )
        }

        // ---- 概览 KPI ----
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiTile(
                label = "本月用电量",
                value = monthUsage.display,
                accent = p.textHi,
                modifier = Modifier.weight(1f),
            )
            KpiTile(
                label = "账户余额",
                value = balance.display,
                accent = if (balance.numeric < 0) p.err else p.accentInk,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            KpiTile(
                label = "本年累计电量",
                value = yearUsage.display,
                accent = p.textHi,
                modifier = Modifier.weight(1f),
            )
            KpiTile(
                label = "本年累计电费",
                value = yearCharge.display,
                accent = p.textHi,
                modifier = Modifier.weight(1f),
            )
        }

        // ---- 分时用电柱状图 ----
        SectionCard(title = "分时用电结构", modifier = Modifier.padding(top = 12.dp)) {
            SegmentedControl(
                options = listOf("本月", "昨日"),
                selectedIndex = if (dailyBreakdown) 1 else 0,
                onSelect = {
                    dailyBreakdown = it == 1
                    selectedBar = null
                },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    when {
                        selectedIdx != null -> {
                            val m = breakdownMetrics[selectedIdx]
                            val pct = if (barTotal > 0) barValues[selectedIdx] / barTotal * 100 else 0.0
                            "${GRID_BREAKDOWN_LABELS[selectedIdx]} · ${account[m].display} · 占比 ${fmtPct(pct)}"
                        }
                        else -> "合计 ${fmtKwh(barTotal)} · 点击柱体查看单项"
                    },
                    style = t.fontXS.copy(color = p.textMid),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Box(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                InteractiveBarChart(
                    points = barPoints,
                    barColor = p.accentInk,
                    gridColor = p.textMid,
                    selectedIndex = selectedIdx,
                    onSelect = { selectedBar = it },
                    modifier = Modifier.fillMaxWidth(),
                    height = 156.dp,
                    barColors = barColors,
                )
                if (barTotal <= 0.0) {
                    Text(
                        if (dailyBreakdown) "昨日暂无分时用电记录" else "本月暂无分时用电记录",
                        style = t.fontXS.copy(color = p.textMid),
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                GRID_BREAKDOWN_LABELS.forEachIndexed { i, label ->
                    val m = breakdownMetrics[i]
                    val pct = if (barTotal > 0) barValues[i] / barTotal * 100 else 0.0
                    Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(barColors[i]))
                            Text(label, style = t.fontXS.copy(color = p.textMid), maxLines = 1)
                        }
                        Text(
                            account[m].numberText(),
                            style = t.fontSM.copy(fontWeight = FontWeight.SemiBold, color = p.textHi),
                            maxLines = 1,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        Text(
                            fmtPct(pct),
                            style = t.fontXS.copy(color = p.textMid),
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // ---- 历史趋势折线 ----
        SectionCard(title = "历史趋势", modifier = Modifier.padding(top = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TREND_METRICS.forEachIndexed { i, (_, label) ->
                    CompactChartChip(
                        text = label,
                        selected = i == trendMetricIdx,
                        onClick = {
                            trendMetricIdx = i
                            selectedTrend = null
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TREND_RANGES.forEachIndexed { i, (label, _) ->
                    CompactChartChip(
                        text = label,
                        selected = i == rangeIdx,
                        onClick = {
                            rangeIdx = i
                            selectedTrend = null
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            val reading = account[trendMetric]
            val metric = trendMetric
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (trendPoints.size >= 2) {
                            "当前 ${formatTrendValue(trendPoints.last().v, metric)}"
                        } else {
                            "当前 ${reading.display}"
                        },
                        style = t.fontLG.copy(fontWeight = FontWeight.SemiBold, color = p.textHi),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "HA 历史 · ${trendPoints.size} 个采样点 · 近 ${TREND_RANGES[rangeIdx].first}",
                        style = t.fontXS.copy(color = p.textMid),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                val first = trendPoints.firstOrNull()?.v
                val last = trendPoints.lastOrNull()?.v
                if (trendPoints.size >= 2 && first != null && last != null) {
                    val diff = last - first
                    val pct = if (kotlin.math.abs(first) > 1e-9) diff / first * 100 else 0.0
                    val up = diff >= 0
                    val trendColor = when {
                        metric == GridMetric.ACCOUNT_BALANCE -> if (up) p.ok else p.err
                        else -> if (up) p.err else p.ok
                    }
                    Text(
                        "${if (up) "+" else ""}${formatTrendValue(diff, metric)} (${fmtPct(pct, signed = true)})",
                        style = t.fontXS.copy(fontWeight = FontWeight.SemiBold, color = trendColor),
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(trendColor.copy(alpha = 0.13f))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            when {
                trendLoading -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(168.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("正在读取 HA 历史…", style = t.fontXS.copy(color = p.textMid))
                    }
                }
                trendPoints.size >= 2 -> {
                    val selected = selectedTrend?.takeIf { it in trendPoints.indices }
                    val lineColor = p.accentInk
                    InteractiveLineChart(
                        points = trendPoints,
                        lineColor = lineColor,
                        gridColor = p.textMid,
                        selectedIndex = selected,
                        onSelect = { selectedTrend = it },
                        modifier = Modifier.padding(top = 6.dp),
                        height = 168.dp,
                        filled = true,
                    )
                    val readPoint = selected?.let { trendPoints[it] }
                    Text(
                        if (readPoint != null) {
                            "选中点 · ${formatTrendTime(readPoint.t)} · ${formatTrendValue(readPoint.v, metric)}"
                        } else {
                            "点击曲线查看历史点 · 区间 ${formatTrendValue(trendPoints.minOf { it.v }, metric)} ~ ${formatTrendValue(trendPoints.maxOf { it.v }, metric)}"
                        },
                        style = t.fontXS.copy(color = p.textMid),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                else -> {
                    TrendInsufficient(
                        reading = reading,
                        note = when {
                            hasTrendError -> "读取 HA 历史失败，稍后重试"
                            trendEntity == null -> "当前账户没有该传感器"
                            trendPoints.isEmpty() -> "暂无历史采样点，集成上报后会积累成曲线"
                            else -> "历史仅 1 个采样点，随集成上报累积后自动成曲线"
                        },
                    )
                }
            }
        }

        // ---- 全部传感器数据 ----
        SectionCard(title = "全部数据 · ${account.sensorCount} 项", modifier = Modifier.padding(top = 12.dp)) {
            GRID_SECTION_ORDER.forEach { section ->
                val metrics = GridMetric.values().filter { it.section == section }
                if (metrics.isNotEmpty()) {
                    Text(
                        section,
                        style = t.fontXS.copy(fontWeight = FontWeight.SemiBold, color = p.accentInk),
                        modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(t.radiusCard))
                            .background(p.bgGlass1),
                    ) {
                        metrics.forEachIndexed { i, metric ->
                            if (i > 0) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp)
                                        .height(1.dp)
                                        .background(p.divider),
                                )
                            }
                            val r = account[metric]
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    metric.label,
                                    style = t.fontSM.copy(color = p.textMid),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    r.display,
                                    style = t.fontSM.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (r.isKnown) p.textHi else p.textMid,
                                    ),
                                    maxLines = 1,
                                    textAlign = TextAlign.End,
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(t.space4))
    }
}

private fun fmtKwh(v: Double): String = String.format(Locale.US, "%.2f kWh", v)

private fun fmtPct(v: Double, signed: Boolean = false): String {
    val s = String.format(Locale.US, "%.1f%%", v)
    return if (signed && v > 0) "+$s" else s
}

private fun formatTrendValue(v: Double, metric: GridMetric): String = formatGridState(v.toString(), metric)

private fun formatTrendTime(ms: Long): String =
    java.text.SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(java.util.Date(ms))

@Composable
private fun KpiTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(t.radiusCard))
            .background(p.bgGlass1)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(label, style = t.fontXS.copy(color = p.textMid), maxLines = 1)
        Text(
            value,
            style = t.fontLG.copy(fontWeight = FontWeight.SemiBold, color = accent),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 3.dp),
        )
    }
}

@Composable
private fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val t = DesignTokens
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(t.radiusCard))
            .background(LocalPalette.current.bgGlass1)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            title,
            style = t.fontSM.copy(fontWeight = FontWeight.SemiBold, color = LocalPalette.current.textHi),
            maxLines = 1,
        )
        content()
    }
}

/** 历史采样不足时的说明卡片（不伪造曲线，只展示当前真实读数与原因）。 */
@Composable
private fun TrendInsufficient(reading: GridReading, note: String) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .clip(RoundedCornerShape(t.radiusCard))
            .background(p.bgGlass1)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().height(84.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxWidth().height(84.dp)) {
                val padX = 4.dp.toPx()
                val h = size.height
                for (g in 0..2) {
                    val y = h * g / 2f
                    drawLine(p.textMid.copy(alpha = 0.12f), Offset(padX, y), Offset(size.width - padX, y), strokeWidth = 1f)
                }
                if (reading.isKnown) {
                    val cy = h / 2f
                    val cx = size.width - 14.dp.toPx()
                    drawCircle(p.accentInk.copy(alpha = 0.18f), radius = 9.dp.toPx(), center = Offset(cx, cy))
                    drawCircle(p.accentInk, radius = 4.dp.toPx(), center = Offset(cx, cy))
                }
            }
            if (!reading.isKnown) {
                Text("—", style = t.fontXL.copy(color = p.textMid))
            }
        }
        Text(
            reading.display,
            style = t.fontMD.copy(fontWeight = FontWeight.SemiBold, color = p.textHi),
            maxLines = 1,
        )
        Text(
            note,
            style = t.fontXS.copy(color = p.textMid),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}