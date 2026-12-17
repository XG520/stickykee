package cn.stickykee.nativeapp.ui.mining

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 紧凑图表类型切换胶囊：5 个可在一行内等宽放下，避免横向滚动截断。 */
@Composable
fun CompactChartChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    Box(
        modifier = modifier
            .height(32.dp)
            .clip(CircleShape)
            .background(if (selected) p.accent else Sk.mix(p.cardBg, p.textHi, 0.10f))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = SkType.label.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
            color = if (selected) p.onAccent else p.textMid,
            maxLines = 1,
        )
    }
}

/** 桌面卡片用迷你折线：无交互，保证任意点数都能清晰显示趋势。 */
@Composable
fun SparklineChart(
    points: List<ChartPoint>,
    lineColor: Color,
    modifier: Modifier = Modifier,
    fillColor: Color = lineColor.copy(alpha = 0.14f),
    strokeDp: Dp = 2.dp,
) {
    Canvas(modifier) {
        if (points.size < 2) return@Canvas
        val mn = points.minOf { it.v }
        val mx = points.maxOf { it.v }
        val span = (mx - mn).coerceAtLeast(1e-9)
        val pad = 2.dp.toPx()
        val w = size.width - pad * 2
        val h = size.height - pad * 2
        fun px(i: Int) = pad + i / (points.size - 1f) * w
        fun py(v: Double) = size.height - pad - ((v - mn) / span).toFloat() * h

        val line = Path()
        val area = Path()
        points.forEachIndexed { i, p ->
            val x = px(i)
            val y = py(p.v)
            if (i == 0) {
                line.moveTo(x, y)
                area.moveTo(x, size.height)
                area.lineTo(x, y)
            } else {
                line.lineTo(x, y)
                area.lineTo(x, y)
            }
        }
        area.lineTo(px(points.lastIndex), size.height)
        area.close()
        drawPath(area, brush = Brush.verticalGradient(listOf(fillColor, Color.Transparent)))
        drawPath(line, lineColor, style = Stroke(width = strokeDp.toPx()))
        val last = points.last()
        drawCircle(lineColor, radius = 2.8.dp.toPx(), center = Offset(px(points.lastIndex), py(last.v)))
    }
}

/** 详情页交互折线/面积：点击切换采样点；filled=true 时为面积图，可叠加 MA 等辅助线。 */
@Composable
fun InteractiveLineChart(
    points: List<ChartPoint>,
    lineColor: Color,
    gridColor: Color,
    selectedIndex: Int?,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 190.dp,
    filled: Boolean = true,
    fillAlpha: Float = 0.22f,
    strokeDp: Dp = 2.4.dp,
    extraLines: List<Pair<List<Double?>, Color>> = emptyList(),
) {
    val (mn, mx) = chartRange(points, extraLines)
    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .pointerInput(points) {
                detectTapGestures { pos ->
                    if (points.size >= 2) {
                        val idx = ((pos.x / size.width) * (points.size - 1)).toInt()
                            .coerceIn(0, points.lastIndex)
                        onSelect(idx)
                    }
                }
            },
    ) {
        if (points.size < 2) return@Canvas
        val span = (mx - mn).coerceAtLeast(1e-9)
        val padX = 4.dp.toPx()
        val padY = 8.dp.toPx()
        val w = size.width - padX * 2
        val h = size.height - padY * 2
        fun px(i: Int) = padX + i / (points.size - 1f) * w
        fun py(v: Double) = size.height - padY - ((v - mn) / span).toFloat() * h

        // 横向网格 + 极淡纵向网格
        for (g in 0..3) {
            val y = padY + h * g / 3f
            drawLine(gridColor.copy(alpha = 0.16f), Offset(padX, y), Offset(size.width - padX, y), strokeWidth = 1f)
        }
        for (g in 0..3) {
            val x = padX + w * g / 3f
            drawLine(gridColor.copy(alpha = 0.07f), Offset(x, padY), Offset(x, size.height - padY), strokeWidth = 1f)
        }

        val line = Path()
        val area = Path()
        points.forEachIndexed { i, p ->
            val x = px(i)
            val y = py(p.v)
            if (i == 0) {
                line.moveTo(x, y)
                area.moveTo(x, size.height - padY)
                area.lineTo(x, y)
            } else {
                line.lineTo(x, y)
                area.lineTo(x, y)
            }
        }
        if (filled) {
            area.lineTo(px(points.lastIndex), size.height - padY)
            area.close()
            drawPath(area, brush = Brush.verticalGradient(listOf(lineColor.copy(alpha = fillAlpha), Color.Transparent)))
        }
        drawPath(line, lineColor, style = Stroke(width = strokeDp.toPx()))

        // 辅助线（MA5/MA10 等），与主曲线共用坐标范围
        extraLines.forEach { (values, color) ->
            val path = Path()
            var started = false
            values.forEachIndexed { i, v ->
                if (v != null && i < points.size) {
                    val x = px(i)
                    val y = py(v)
                    if (!started) {
                        path.moveTo(x, y)
                        started = true
                    } else path.lineTo(x, y)
                }
            }
            if (started) drawPath(path, color, style = Stroke(width = 1.4.dp.toPx()))
        }

        val sel = selectedIndex?.coerceIn(points.indices)
        if (sel != null) {
            val sp = points[sel]
            val sx = px(sel)
            val sy = py(sp.v)
            drawLine(
                lineColor.copy(alpha = 0.45f),
                Offset(sx, padY),
                Offset(sx, size.height - padY),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
            )
            drawCircle(lineColor.copy(alpha = 0.22f), radius = 8.dp.toPx(), center = Offset(sx, sy))
            drawCircle(lineColor, radius = 4.dp.toPx(), center = Offset(sx, sy))
            drawCircle(Color.White.copy(alpha = 0.9f), radius = 1.6.dp.toPx(), center = Offset(sx, sy))
        } else {
            val last = points.last()
            drawCircle(lineColor, radius = 3.5.dp.toPx(), center = Offset(px(points.lastIndex), py(last.v)))
        }
    }
}

/** 柱状图：用于时间分桶均值或成交量；支持逐柱配色与点选。 */
@Composable
fun InteractiveBarChart(
    points: List<ChartPoint>,
    barColor: Color,
    gridColor: Color,
    selectedIndex: Int?,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 190.dp,
    barColors: List<Color>? = null,
) {
    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .pointerInput(points) {
                detectTapGestures { pos ->
                    if (points.isNotEmpty()) {
                        val idx = ((pos.x / size.width) * points.size).toInt().coerceIn(0, points.lastIndex)
                        onSelect(idx)
                    }
                }
            },
    ) {
        if (points.isEmpty()) return@Canvas
        val n = points.size
        val padX = 4.dp.toPx()
        val padY = 8.dp.toPx()
        val w = size.width - padX * 2
        val h = size.height - padY * 2
        val rawMin = points.minOf { it.v }
        val rawMax = points.maxOf { it.v }
        val lo = min(0.0, rawMin)
        val hi = max(0.0, rawMax)
        val valSpan = (hi - lo).coerceAtLeast(1e-9)
        fun py(v: Double) = size.height - padY - ((v - lo) / valSpan).toFloat() * h

        for (g in 0..3) {
            val y = padY + h * g / 3f
            drawLine(gridColor.copy(alpha = 0.14f), Offset(padX, y), Offset(size.width - padX, y), strokeWidth = 1f)
        }
        val slot = w / n
        val barW = (slot * 0.62f).coerceIn(2.dp.toPx(), 18.dp.toPx())
        val zeroY = py(0.0)
        val sel = selectedIndex?.takeIf { it in points.indices }

        points.forEachIndexed { i, p ->
            val cx = padX + slot * (i + 0.5f)
            val vy = py(p.v)
            val top = min(vy, zeroY)
            val bh = max(1.5.dp.toPx(), abs(zeroY - vy))
            val c = barColors?.getOrNull(i) ?: barColor
            val active = sel == null || sel == i
            drawRoundRect(
                color = c.copy(alpha = if (active) 0.86f else 0.35f),
                topLeft = Offset(cx - barW / 2f, top),
                size = Size(barW, bh),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(min(barW / 2f, 4.dp.toPx())),
            )
        }
        if (sel != null) {
            val cx = padX + slot * (sel + 0.5f)
            drawLine(
                Color.White.copy(alpha = 0.38f),
                Offset(cx, padY),
                Offset(cx, size.height - padY),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
            )
        }
    }
}

/** 直方图：等宽分箱展示数值出现频次，可点选查看区间。 */
@Composable
fun HistogramChart(
    bins: List<HistBin>,
    barColor: Color,
    gridColor: Color,
    selectedIndex: Int?,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 190.dp,
) {
    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .pointerInput(bins) {
                detectTapGestures { pos ->
                    if (bins.isNotEmpty()) {
                        val idx = ((pos.x / size.width) * bins.size).toInt().coerceIn(0, bins.lastIndex)
                        onSelect(idx)
                    }
                }
            },
    ) {
        if (bins.isEmpty()) return@Canvas
        val n = bins.size
        val padX = 4.dp.toPx()
        val padY = 8.dp.toPx()
        val w = size.width - padX * 2
        val h = size.height - padY * 2
        val maxCount = bins.maxOf { it.count }.coerceAtLeast(1)
        for (g in 0..3) {
            val y = padY + h * g / 3f
            drawLine(gridColor.copy(alpha = 0.14f), Offset(padX, y), Offset(size.width - padX, y), strokeWidth = 1f)
        }
        val slot = w / n
        val gap = 1.5.dp.toPx()
        val barW = (slot - gap).coerceAtLeast(1.5f)
        val sel = selectedIndex?.takeIf { it in bins.indices }
        bins.forEachIndexed { i, b ->
            val x = padX + slot * i + gap / 2f
            val bh = (b.count.toFloat() / maxCount * h).coerceAtLeast(if (b.count > 0) 2.dp.toPx() else 0f)
            val active = sel == null || sel == i
            drawRoundRect(
                color = barColor.copy(alpha = if (active) 0.84f else 0.32f),
                topLeft = Offset(x, size.height - padY - bh),
                size = Size(barW, bh),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(min(barW / 2f, 3.dp.toPx())),
            )
        }
        if (sel != null) {
            val cx = padX + slot * (sel + 0.5f)
            drawLine(
                Color.White.copy(alpha = 0.38f),
                Offset(cx, padY),
                Offset(cx, size.height - padY),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
            )
        }
    }
}

/** 原生 Canvas K 线：蜡烛 + MA5/MA10 + 成交量副图，点击切换选中蜡烛。 */
@Composable
fun CandlestickChart(
    candles: List<Candle>,
    upColor: Color,
    downColor: Color,
    gridColor: Color,
    ma5Color: Color,
    ma10Color: Color,
    selectedIndex: Int?,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 250.dp,
) {
    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .pointerInput(candles) {
                detectTapGestures { pos ->
                    if (candles.isNotEmpty()) {
                        val idx = ((pos.x / size.width) * candles.size).toInt().coerceIn(0, candles.lastIndex)
                        onSelect(idx)
                    }
                }
            },
    ) {
        if (candles.isEmpty()) return@Canvas
        val n = candles.size
        val plotH = size.height * 0.72f
        val volTop = size.height * 0.82f
        val volH = size.height - volTop
        val padY = 6.dp.toPx()

        val hi = candles.maxOf { it.high }
        val lo = candles.minOf { it.low }
        val span = (hi - lo).coerceAtLeast(1e-9)
        val volMax = candles.maxOf { it.volume }.coerceAtLeast(1e-9)
        val slot = size.width / n
        val bodyW = (slot * 0.58f).coerceIn(2.dp.toPx(), 12.dp.toPx())

        fun y(v: Double) = padY + ((hi - v) / span).toFloat() * (plotH - padY * 1.4f)
        fun cx(i: Int) = slot * (i + 0.5f)

        // 价格网格
        for (g in 0..3) {
            val gy = padY + (plotH - padY * 1.4f) * g / 3f
            drawLine(gridColor.copy(alpha = 0.13f), Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
        }
        // 成交量分隔线
        drawLine(gridColor.copy(alpha = 0.16f), Offset(0f, volTop - 4.dp.toPx()), Offset(size.width, volTop - 4.dp.toPx()), strokeWidth = 1f)

        candles.forEachIndexed { i, c ->
            val up = c.close >= c.open
            val color = if (up) upColor else downColor
            val x = cx(i)
            // 影线
            drawLine(color, Offset(x, y(c.high)), Offset(x, y(c.low)), strokeWidth = 1.2.dp.toPx())
            // 实体（十字星保底 1.5dp）
            val yo = y(c.open)
            val yc = y(c.close)
            val top = min(yo, yc)
            val bh = max(1.5.dp.toPx(), abs(yc - yo))
            drawRect(
                color = if (up) color.copy(alpha = 0.92f) else color.copy(alpha = 0.86f),
                topLeft = Offset(x - bodyW / 2f, top),
                size = Size(bodyW, bh),
            )
            // 量柱
            val vh = (c.volume / volMax).toFloat() * volH
            drawRect(
                color = color.copy(alpha = 0.42f),
                topLeft = Offset(x - bodyW / 2f, volTop + (volH - vh)),
                size = Size(bodyW, max(1f, vh)),
            )
        }

        // MA 均线
        val ma5 = DataMiningEngine.movingAverage(candles, 5)
        val ma10 = DataMiningEngine.movingAverage(candles, 10)
        fun drawMa(values: List<Double?>, color: Color) {
            val path = Path()
            var started = false
            values.forEachIndexed { i, v ->
                if (v != null) {
                    val x = cx(i)
                    val py = y(v)
                    if (!started) {
                        path.moveTo(x, py)
                        started = true
                    } else path.lineTo(x, py)
                }
            }
            if (started) drawPath(path, color, style = Stroke(width = 1.5.dp.toPx()))
        }
        drawMa(ma5, ma5Color)
        drawMa(ma10, ma10Color)

        // 选中竖线 + 高亮
        val sel = selectedIndex?.coerceIn(candles.indices)
        if (sel != null) {
            val sx = cx(sel)
            drawLine(
                Color.White.copy(alpha = 0.38f),
                Offset(sx, 0f),
                Offset(sx, size.height),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
            )
            val c = candles[sel]
            val color = if (c.close >= c.open) upColor else downColor
            drawCircle(color.copy(alpha = 0.35f), radius = 4.dp.toPx(), center = Offset(sx, y(c.close)))
            drawCircle(Color.White.copy(alpha = 0.9f), radius = 1.8.dp.toPx(), center = Offset(sx, y(c.close)))
        }
    }
}

private fun chartRange(
    points: List<ChartPoint>,
    extraLines: List<Pair<List<Double?>, Color>> = emptyList(),
): Pair<Double, Double> {
    var mn = points.minOfOrNull { it.v } ?: 0.0
    var mx = points.maxOfOrNull { it.v } ?: 1.0
    for ((values, _) in extraLines) {
        for (v in values) {
            if (v != null) {
                mn = min(mn, v)
                mx = max(mx, v)
            }
        }
    }
    val pad = ((mx - mn) * 0.06).coerceAtLeast(abs(mn) * 0.005 + 0.1)
    return (mn - pad) to (mx + pad)
}