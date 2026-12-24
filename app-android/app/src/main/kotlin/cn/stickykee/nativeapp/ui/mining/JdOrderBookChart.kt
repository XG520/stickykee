package cn.stickykee.nativeapp.ui.mining

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.api.JdOrderLevelDto
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/**
 * 京东金融「挂单报告」柱状图（复刻京东 App 那张图）。
 *
 * 结构（与抓包截图逐柱对齐后确定，勿随意改）：
 *  - 一个价格档一根细柱，价格从高到低从左往右排；
 *  - 零轴上下分列：买单挂单量向上（红），卖单挂单量向下（绿）；
 *  - 左侧是挂单量刻度（克），零轴刻度必须有；底部是价格档刻度（两位小数）；
 *  - 只画现价上下各 [windowSpan] 元内的档位，超出这个范围京东那张图也不画。
 *
 * 数据全部来自 /jd/orderbook 的原始档位，不做平滑、不补零：某一档没人挂单就是零高，
 * 不拿相邻档的值糊上去。
 */
@Composable
fun JdOrderBookChart(
    levels: List<JdOrderLevelDto>,
    basePrice: Double,
    selectedIndex: Int?,
    onSelect: (Int) -> Unit,
    gridColor: Color,
    tickColor: Color,
    buyColor: Color,
    sellColor: Color,
    modifier: Modifier = Modifier,
    height: Dp = 210.dp,
    windowSpan: Double = 20.0,
) {
    val measurer = rememberTextMeasurer()
    val tickStyle = TextStyle(color = tickColor, fontSize = 10.sp)

    // 只取现价附近的档位：720~850 元全画进来柱子会挤成一条线，京东也只画这个窗口
    val windowed = remember(levels, basePrice, windowSpan) {
        val near = levels.filter { abs(it.price - basePrice) <= windowSpan }
        (if (near.size >= 10) near else levels).sortedByDescending { it.price }
    }
    val maxUp = remember(windowed) { windowed.maxOfOrNull { max(it.buy, 0.0) } ?: 0.0 }
    val maxDown = remember(windowed) { windowed.maxOfOrNull { max(it.sell, 0.0) } ?: 0.0 }
    // 刻度步长自适应：最多上下各 3~4 格，量级 2.60 / 1.65 时就正好是 -2.00 ~ 3.00
    val step = remember(maxUp, maxDown) { niceOrderStep(max(maxUp, maxDown)) }
    val yMax = remember(maxUp, step) { max(ceil(maxUp / step) * step, step) }
    val yMin = remember(maxDown, step) { -max(ceil(maxDown / step) * step, step) }

    val ticks = remember(yMax, yMin, step) {
        buildList {
            var v = yMax
            while (v >= yMin - step / 2) {
                add(v)
                v -= step
            }
        }
    }
    val tickLayouts = remember(ticks) {
        ticks.map {
            measurer.measure(String.format(Locale.ROOT, "%.2f", it), style = tickStyle, maxLines = 1, softWrap = false)
        }
    }
    // 底部价格刻度：与京东一致取 6 档
    val xIdx = remember(windowed) {
        val n = windowed.size
        if (n == 0) emptyList() else (0..5).map { i -> (n - 1) * i / 5 }
    }
    val xLayouts = remember(windowed, xIdx) {
        xIdx.map { i ->
            measurer.measure(formatJdPrice(windowed[i].price), style = tickStyle, maxLines = 1, softWrap = false)
        }
    }

    val density = LocalDensity.current
    // 左侧刻度列宽（像素）：composition 里就能算出来，点击命中区与绘制共用同一套几何
    val labelW = tickLayouts.maxOfOrNull { it.size.width }?.toFloat() ?: 0f
    val plotLeftPx = with(density) { labelW + 6.dp.toPx() }

    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .pointerInput(windowed, plotLeftPx) {
                fun pick(posX: Float): Int? {
                    if (windowed.isEmpty()) return null
                    val plotW = size.width - plotLeftPx
                    if (plotW <= 0f) return null
                    val slot = plotW / windowed.size
                    val idx = ((posX - plotLeftPx) / slot).toInt()
                    return idx.coerceIn(0, windowed.size - 1)
                }
                detectTapGestures { pos -> pick(pos.x)?.let(onSelect) }
            }
            .pointerInput(windowed, plotLeftPx) {
                fun pick(posX: Float): Int? {
                    if (windowed.isEmpty()) return null
                    val plotW = size.width - plotLeftPx
                    if (plotW <= 0f) return null
                    val slot = plotW / windowed.size
                    val idx = ((posX - plotLeftPx) / slot).toInt()
                    return idx.coerceIn(0, windowed.size - 1)
                }
                // 只吃水平拖动，纵向留给页面滚动
                detectHorizontalDragGestures(
                    onDragStart = { off -> pick(off.x)?.let(onSelect) },
                ) { change, _ -> pick(change.position.x)?.let(onSelect) }
            },
    ) {
        if (windowed.isEmpty()) return@Canvas

        val axisBottom = size.height - 16.dp.toPx()
        val topPad = 8.dp.toPx()
        val plotH = axisBottom - topPad
        val spanY = (yMax - yMin).coerceAtLeast(1e-9)
        val plotLeft = plotLeftPx.coerceIn(0f, size.width / 2f)
        val plotW = (size.width - plotLeft).coerceAtLeast(1f)

        fun yOf(v: Double): Float = topPad + ((yMax - v) / spanY).toFloat() * plotH
        val zeroY = yOf(0.0)

        // 1) 网格 + 左侧刻度（零轴实线，其余虚线）
        ticks.forEachIndexed { i, v ->
            val gy = yOf(v)
            if (abs(v) < 1e-9) {
                drawLine(gridColor.copy(alpha = 0.28f), Offset(plotLeft, gy), Offset(size.width, gy), strokeWidth = 1f)
            } else {
                drawLine(
                    gridColor.copy(alpha = 0.16f),
                    Offset(plotLeft, gy),
                    Offset(size.width, gy),
                    strokeWidth = 1f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                )
            }
            val layout = tickLayouts[i]
            // 最上/最下一格的标签压在网格线上时会被裁掉一半，往图内收一下
            val labelTop = (gy - layout.size.height / 2f)
                .coerceIn(0f, (size.height - layout.size.height).coerceAtLeast(0f))
            drawText(layout, topLeft = Offset(0f, labelTop))
        }

        // 2) 柱体：一档一根，买向上、卖向下
        val slot = plotW / windowed.size
        val barW = (slot * 0.62f).coerceAtLeast(1f)
        windowed.forEachIndexed { i, lv ->
            val cx = plotLeft + slot * i + slot / 2f
            val left = cx - barW / 2f
            if (lv.buy > 0) {
                val h = (lv.buy / spanY * plotH).toFloat()
                drawRect(buyColor, Offset(left, zeroY - h), Size(barW, h))
            }
            if (lv.sell > 0) {
                val h = (lv.sell / spanY * plotH).toFloat()
                drawRect(sellColor, Offset(left, zeroY), Size(barW, h))
            }
        }

        // 3) 选中档位：竖虚线贯穿
        val sel = selectedIndex?.takeIf { it in windowed.indices }
        if (sel != null) {
            val cx = plotLeft + slot * sel + slot / 2f
            drawLine(
                tickColor.copy(alpha = 0.55f),
                Offset(cx, topPad),
                Offset(cx, axisBottom),
                strokeWidth = 1f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
            )
        }

        // 4) 底部价格刻度
        xLayouts.forEachIndexed { i, layout ->
            val idx = xIdx[i]
            val cx = plotLeft + slot * idx + slot / 2f
            val left = (cx - layout.size.width / 2f)
                .coerceIn(plotLeft, (size.width - layout.size.width).coerceAtLeast(plotLeft))
            drawText(layout, topLeft = Offset(left, axisBottom + 4.dp.toPx()))
        }
    }
}

/** 挂单量刻度步长：目标「上下各 3~4 格」。 */
internal fun niceOrderStep(peak: Double): Double {
    if (peak <= 0) return 1.0
    val raw = peak / 3.0
    val candidates = doubleArrayOf(0.1, 0.2, 0.5, 1.0, 2.0, 5.0, 10.0, 20.0, 50.0)
    return candidates.firstOrNull { it >= raw } ?: 100.0
}
