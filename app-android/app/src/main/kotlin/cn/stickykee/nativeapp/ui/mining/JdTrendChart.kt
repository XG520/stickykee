package cn.stickykee.nativeapp.ui.mining

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 京东金融积存金走势图（复刻京东 App 的积存金价格走势）。
 *
 * 与 [InteractiveLineChart] 的差别都是为了贴合京东那张图：
 *  - x 轴是固定时间窗（[xStart]..[xEnd]），当天没走完时右侧自然留白，而不是把首末点拉满整屏；
 *  - 左侧四档价格刻度贯穿网格；
 *  - 区间最高点标红气泡、最低点标绿气泡，贴在点上而不是图例里；
 *  - 折线下方做同色渐变面积，只铺到最后一个采样点。
 *
 * 点位来自 /jd/history（服务端 LTTB 降采样），折线不做任何平滑，保证价格序列的原貌。
 */
@Composable
fun JdTrendChart(
    points: List<ChartPoint>,
    xStart: Long,
    xEnd: Long,
    highPoint: ChartPoint?,
    lowPoint: ChartPoint?,
    selectedIndex: Int?,
    onSelect: (Int) -> Unit,
    lineColor: Color,
    gridColor: Color,
    highBubble: Color,
    lowBubble: Color,
    tickColor: Color,
    modifier: Modifier = Modifier,
    height: Dp = 230.dp,
) {
    val measurer = rememberTextMeasurer()
    val tickStyle = TextStyle(color = tickColor, fontSize = 10.sp)
    val bubbleStyle = TextStyle(color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)

    // 纵轴范围：数据区间上下各留 10% 裕度，极值气泡才不会被画到裁剪区外。
    val rawMin = points.minOfOrNull { it.v } ?: 0.0
    val rawMax = points.maxOfOrNull { it.v } ?: 1.0
    val pad = ((rawMax - rawMin) * 0.10).coerceAtLeast(max(rawMax, 1.0) * 0.0008)
    val lo = rawMin - pad
    val hi = rawMax + pad
    val ticks = remember(lo, hi) {
        (0..3).map { i -> hi - (hi - lo) * i / 3.0 }
    }
    val tickLayouts = remember(ticks) {
        ticks.map { measurer.measure(formatJdPrice(it), style = tickStyle, maxLines = 1, softWrap = false) }
    }
    val highLayout = remember(highPoint) {
        highPoint?.let { measurer.measure(formatJdPrice(it.v), style = bubbleStyle, maxLines = 1, softWrap = false) }
    }
    val lowLayout = remember(lowPoint) {
        lowPoint?.let { measurer.measure(formatJdPrice(it.v), style = bubbleStyle, maxLines = 1, softWrap = false) }
    }
    // 时间标签粒度按「窗口实际跨度」自适应，而不是按所选周期：
    // 上游某个周期若只返回了当天点位，窗口就只有一天，此时必须显示 HH:mm，
    // 否则五档标签会全是同一个日期（12-24 12-24 12-24 …）。
    val effPattern = remember(xStart, xEnd) {
        val days = (xEnd - xStart).toDouble() / 86_400_000.0
        when {
            days <= 2.5 -> "HH:mm"
            days <= 120.0 -> "MM-dd"
            else -> "yy-MM"
        }
    }
    val fmt = remember(effPattern) { SimpleDateFormat(effPattern, Locale.getDefault()) }
    // 末档取窗口最后一毫秒：实时周期窗口是「今天 00:00..明天 00:00」，
    // 直接画 xEnd 会出现首尾都是 00:00，京东图上末档是 23:59。
    val xTicks = remember(xStart, xEnd) {
        val n = 4
        (0..n).map { i ->
            if (i == n) (xEnd - 1L).coerceAtLeast(xStart) else xStart + (xEnd - xStart) * i / n
        }
    }
    val xLayouts = remember(xTicks, effPattern) {
        xTicks.map { measurer.measure(fmt.format(Date(it)), style = tickStyle, maxLines = 1, softWrap = false) }
    }
    val selLayout = remember(selectedIndex, points, effPattern) {
        val p = selectedIndex?.let { points.getOrNull(it) } ?: return@remember null
        measurer.measure(
            "${fmt.format(Date(p.t))}  ${formatJdPrice(p.v)}",
            style = bubbleStyle,
            maxLines = 1,
            softWrap = false,
        )
    }

    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .pointerInput(points, xStart, xEnd) {
                fun pick(posX: Float, width: Int): Int? {
                    if (points.isEmpty() || width <= 0) return null
                    val spanX = ((xEnd - xStart).coerceAtLeast(1L)).toDouble()
                    val tAt = xStart + (posX / width) * spanX
                    var best = 0
                    var bestGap = Double.MAX_VALUE
                    points.forEachIndexed { i, p ->
                        val gap = abs(p.t - tAt)
                        if (gap < bestGap) {
                            bestGap = gap
                            best = i
                        }
                    }
                    return best
                }
                detectTapGestures { pos -> pick(pos.x, size.width)?.let(onSelect) }
            }
            .pointerInput(points, xStart, xEnd) {
                fun pick(posX: Float, width: Int): Int? {
                    if (points.isEmpty() || width <= 0) return null
                    val spanX = ((xEnd - xStart).coerceAtLeast(1L)).toDouble()
                    val tAt = xStart + (posX / width) * spanX
                    var best = 0
                    var bestGap = Double.MAX_VALUE
                    points.forEachIndexed { i, p ->
                        val gap = abs(p.t - tAt)
                        if (gap < bestGap) {
                            bestGap = gap
                            best = i
                        }
                    }
                    return best
                }
                // 只吃水平拖动：纵向滑动留给外层页面滚动，否则整页会被图表卡住。
                detectHorizontalDragGestures(
                    onDragStart = { off -> pick(off.x, size.width)?.let(onSelect) },
                ) { change, _ -> pick(change.position.x, size.width)?.let(onSelect) }
            },
    ) {
        if (points.size < 2) return@Canvas

        val axisBottom = size.height - 18.dp.toPx()
        val topPad = 12.dp.toPx()
        val plotH = axisBottom - topPad
        val spanX = ((xEnd - xStart).coerceAtLeast(1L)).toDouble()
        val spanY = (hi - lo).coerceAtLeast(1e-9)

        fun xOf(t: Long): Float = (((t - xStart) / spanX) * size.width).toFloat()
        fun yOf(v: Double): Float = topPad + ((hi - v) / spanY).toFloat() * plotH

        // 1) 横向网格 + 左侧价格刻度
        for (i in 0..3) {
            val gy = topPad + plotH * i / 3f
            drawLine(gridColor.copy(alpha = 0.13f), Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
            val layout = tickLayouts[i]
            drawText(layout, topLeft = Offset(2.dp.toPx(), gy - layout.size.height / 2f))
        }

        // 2) 面积渐变（只铺到最后一个采样点，右侧留白对应「还没走完的时间」）
        val line = Path()
        val area = Path()
        points.forEachIndexed { i, p ->
            val x = xOf(p.t)
            val y = yOf(p.v)
            if (i == 0) {
                line.moveTo(x, y)
                area.moveTo(x, axisBottom)
                area.lineTo(x, y)
            } else {
                line.lineTo(x, y)
                area.lineTo(x, y)
            }
        }
        val lastX = xOf(points.last().t)
        area.lineTo(lastX, axisBottom)
        area.close()
        drawPath(
            area,
            brush = Brush.verticalGradient(
                colors = listOf(lineColor.copy(alpha = 0.30f), lineColor.copy(alpha = 0.02f)),
                startY = topPad,
                endY = axisBottom,
            ),
        )
        drawPath(line, lineColor, style = Stroke(width = 2.dp.toPx()))

        // 3) 最高/最低气泡
        // 左侧刻度列宽：气泡水平 clamp 时让开这一列，否则靠左的极值气泡会盖住价格刻度（771.68 那种）。
        val tickColW = tickLayouts.maxOf { it.size.width } + 6.dp.toPx()
        fun bubble(layout: TextLayoutResult, cx: Float, cy: Float, above: Boolean, bg: Color) {
            val padH = 7.dp.toPx()
            val padV = 3.dp.toPx()
            val arrow = 4.dp.toPx()
            val w = layout.size.width + padH * 2
            val h = layout.size.height + padV * 2
            val rightMax = (size.width - w).coerceAtLeast(tickColW)
            val left = (cx - w / 2f).coerceIn(tickColW.coerceAtMost(rightMax), rightMax)
            val top = if (above) (cy - arrow - h).coerceAtLeast(0f) else (cy + arrow).coerceAtMost(axisBottom - h)
            drawRoundRect(bg, Offset(left, top), Size(w, h), CornerRadius(h / 2f))
            val tri = Path().apply {
                val tipX = (cx).coerceIn(left + h / 2f, left + w - h / 2f)
                if (above) {
                    moveTo(tipX - arrow, top + h)
                    lineTo(tipX + arrow, top + h)
                    lineTo(tipX, top + h + arrow)
                } else {
                    moveTo(tipX - arrow, top)
                    lineTo(tipX + arrow, top)
                    lineTo(tipX, top - arrow)
                }
                close()
            }
            drawPath(tri, bg)
            drawText(layout, topLeft = Offset(left + padH, top + padV))
        }
        highPoint?.let { bubble(highLayout ?: return@let, xOf(it.t), yOf(it.v), above = true, bg = highBubble) }
        lowPoint?.let { bubble(lowLayout ?: return@let, xOf(it.t), yOf(it.v) , above = false, bg = lowBubble) }

        // 4) 末点圆点 + 当前价水平虚线
        val lastY = yOf(points.last().v)
        drawLine(
            lineColor.copy(alpha = 0.35f),
            Offset(lastX, lastY),
            Offset(size.width, lastY),
            strokeWidth = 1f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f)),
        )
        drawCircle(lineColor.copy(alpha = 0.22f), radius = 7.dp.toPx(), center = Offset(lastX, lastY))
        drawCircle(lineColor, radius = 3.4.dp.toPx(), center = Offset(lastX, lastY))
        drawCircle(Color.White.copy(alpha = 0.92f), radius = 1.5.dp.toPx(), center = Offset(lastX, lastY))

        // 5) 选中竖线 + 数值气泡
        val sel = selectedIndex?.takeIf { it in points.indices }
        if (sel != null && selLayout != null) {
            val sp = points[sel]
            val sx = xOf(sp.t)
            val sy = yOf(sp.v)
            drawLine(
                gridColor.copy(alpha = 0.45f),
                Offset(sx, topPad),
                Offset(sx, axisBottom),
                strokeWidth = 1f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
            )
            drawCircle(lineColor, radius = 3.6.dp.toPx(), center = Offset(sx, sy))
            val padH = 8.dp.toPx()
            val padV = 4.dp.toPx()
            val w = selLayout.size.width + padH * 2
            val h = selLayout.size.height + padV * 2
            val rightMax = (size.width - w).coerceAtLeast(tickColW)
            val left = (sx - w / 2f).coerceIn(tickColW.coerceAtMost(rightMax), rightMax)
            // 气泡贴住选中点：默认点在下方，点偏高时翻到上方，
            // 这样既不会和顶部极值气泡叠在同一行，也不会盖住价格刻度。
            val gap = 10.dp.toPx()
            val wantTop = sy + gap
            val top = if (wantTop + h <= axisBottom - 2.dp.toPx()) wantTop else (sy - gap - h).coerceAtLeast(topPad)
            drawRoundRect(
                color = Color(0xFF1B2437).copy(alpha = 0.94f),
                topLeft = Offset(left, top),
                size = Size(w, h),
                cornerRadius = CornerRadius(5.dp.toPx()),
            )
            drawText(selLayout, topLeft = Offset(left + padH, top + padV))
        }

        // 6) 时间轴
        xLayouts.forEachIndexed { i, layout ->
            val cx = xOf(xTicks[i])
            val left = (cx - layout.size.width / 2f).coerceIn(0f, (size.width - layout.size.width).coerceAtLeast(0f))
            drawText(layout, topLeft = Offset(left, axisBottom + 4.dp.toPx()))
        }
    }
}

/** 积存金报价保留两位小数（元/克）。 */
internal fun formatJdPrice(v: Double): String = String.format(Locale.ROOT, "%.2f", v)
