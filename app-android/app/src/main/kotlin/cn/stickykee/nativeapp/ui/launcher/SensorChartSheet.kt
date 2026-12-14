package cn.stickykee.nativeapp.ui.launcher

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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.components.SegmentedControl
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

private data class ChartPoint(val t: Long, val v: Double)

private fun parseHistory(root: JsonElement): List<ChartPoint> {
    val arr = root as? JsonArray ?: return emptyList()
    val records = mutableListOf<JsonObject>()
    for (group in arr) {
        val ga = group as? JsonArray
        if (ga != null) ga.forEach { (it as? JsonObject)?.let(records::add) }
        else (group as? JsonObject)?.let(records::add)
    }
    return records.mapNotNull { o ->
        val v = o["state"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
        val raw = o["last_changed"]?.jsonPrimitive?.content
            ?: o["last_updated"]?.jsonPrimitive?.content ?: return@mapNotNull null
        val t = parseTimeMs(raw) ?: return@mapNotNull null
        ChartPoint(t, v)
    }.sortedBy { it.t }
}

private fun parseTimeMs(raw: String): Long? {
    val patterns = listOf("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd HH:mm:ss")
    for (pat in patterns) {
        runCatching { SimpleDateFormat(pat, Locale.ROOT).parse(raw)?.time }.getOrNull()?.let { return it }
    }
    return raw.toDoubleOrNull()?.let { (it * if (it < 1e12) 1000 else 1).toLong() }
}

/**
 * 数值传感器历史折线图：原生 Canvas 绘制，不引 WebView。
 * 时段 24h / 7d / 30d，展示当前值、最小/最大与曲线；无历史或离线时给空态文案。
 */
@Composable
fun SensorChartSheet(
    entity: DisplayEntity,
    entityApi: EntityApi,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val ranges = listOf("24小时", "7天", "30天")
    val rangeSec = listOf(24L * 3600, 7L * 86400, 30L * 86400)
    var rangeIdx by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var points by remember { mutableStateOf<List<ChartPoint>>(emptyList()) }

    LaunchedEffect(entity.entityId, rangeIdx) {
        loading = true
        error = null
        val end = System.currentTimeMillis() / 1000
        val start = end - rangeSec[rangeIdx]
        val result = runCatching { entityApi.history(entity.entityId, start.toString(), end.toString()) }
            .getOrElse { error = it.message ?: "加载历史失败"; null }
        points = result?.let(::parseHistory).orEmpty()
        loading = false
    }

    val unit = entity.unit.orEmpty()
    val current = entity.state.toDoubleOrNull()
    val label = displayName(entity)

    GlassSheet(title = label, onDismissRequest = onDismiss, scrollableContent = true) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = t.space2),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    current?.let { "${formatNum(it)}$unit" } ?: entity.state.ifBlank { "—" },
                    style = t.fontXL.copy(fontWeight = FontWeight.SemiBold, color = p.textHi),
                    maxLines = 1,
                )
                Text(
                    if (points.isEmpty()) "暂无历史数据" else "共 ${points.size} 个采样点",
                    style = t.fontXS.copy(color = p.textMid), maxLines = 1,
                )
            }
            if (points.size >= 2) {
                val mn = points.minOf { it.v }
                val mx = points.maxOf { it.v }
                Column(horizontalAlignment = Alignment.End) {
                    Text("最高 ${formatNum(mx)}$unit", style = t.fontXS.copy(color = p.textMid))
                    Text("最低 ${formatNum(mn)}$unit", style = t.fontXS.copy(color = p.textMid))
                }
            }
        }

        SegmentedControl(
            options = ranges, selectedIndex = rangeIdx, onSelect = { rangeIdx = it },
            modifier = Modifier.fillMaxWidth().padding(bottom = t.space2),
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(180.dp)
                .clip(RoundedCornerShape(t.radiusCard))
                .background(p.bgGlass1)
                .padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            when {
                loading -> CircularProgressIndicator(color = p.accent, modifier = Modifier.height(26.dp))
                error != null -> Text(error!!, style = t.fontSM.copy(color = p.err), textAlign = TextAlign.Center)
                points.size < 2 -> Text(
                    "这段时间没有记录",
                    style = t.fontSM.copy(color = p.textMid), textAlign = TextAlign.Center,
                )
                else -> ChartCanvas(points, p.accent, p.textMid)
            }
        }

        if (points.size >= 2) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = t.space2),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(formatTime(points.first().t), style = t.fontXS.copy(color = p.textMid))
                Text(formatTime(points.last().t), style = t.fontXS.copy(color = p.textMid))
            }
        }
        Spacer(Modifier.height(t.space4))
    }
}

@Composable
private fun ChartCanvas(points: List<ChartPoint>, lineColor: Color, gridColor: Color) {
    Canvas(Modifier.fillMaxWidth().height(156.dp)) {
        val pad = 10f
        val tMin = points.first().t.toDouble()
        val tMax = points.last().t.toDouble().coerceAtLeast(tMin + 1)
        val vMin = points.minOf { it.v }
        val vMax = points.maxOf { it.v }
        val span = (vMax - vMin).coerceAtLeast(1e-9)
        val w = size.width - pad * 2
        val h = size.height - pad * 2

        fun x(t: Long) = pad + ((t.toDouble() - tMin) / (tMax - tMin)).toFloat() * w
        fun y(v: Double) = size.height - pad - ((v - vMin) / span).toFloat() * h

        // 横向基准线
        drawLine(gridColor.copy(alpha = 0.25f), Offset(pad, size.height - pad),
            Offset(size.width - pad, size.height - pad), strokeWidth = 1f)

        val line = Path()
        val area = Path()
        points.forEachIndexed { i, pt ->
            val px = x(pt.t)
            val py = y(pt.v)
            if (i == 0) {
                line.moveTo(px, py)
                area.moveTo(px, size.height - pad)
                area.lineTo(px, py)
            } else {
                line.lineTo(px, py)
                area.lineTo(px, py)
            }
        }
        area.lineTo(x(points.last().t), size.height - pad)
        area.close()
        drawPath(area, lineColor.copy(alpha = 0.12f))
        drawPath(line, lineColor, style = Stroke(width = 2.5f))

        val last = points.last()
        drawCircle(lineColor, radius = 4.5f, center = Offset(x(last.t), y(last.v)))
    }
}

private fun formatNum(v: Double): String =
    if (v == v.toLong().toDouble()) v.toLong().toString() else String.format(Locale.ROOT, "%.1f", v)

private fun formatTime(ms: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(Date(ms))
