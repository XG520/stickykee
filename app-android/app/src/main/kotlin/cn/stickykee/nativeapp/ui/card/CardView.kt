package cn.stickykee.nativeapp.ui.card

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.model.CardNode
import cn.stickykee.nativeapp.common.model.NativeCard
import cn.stickykee.nativeapp.common.model.PieSegment
import cn.stickykee.nativeapp.common.model.RemoteKey

/**
 * 原生卡片渲染（严格按原型 runtime-card 结构与几何：head 图标+名称、nodes 列表、
 * 11 种元素、显示条件隐藏、选中高亮）。主页与编辑器共用，保证所见一致。
 */

/** 单格高度（原型 .sim-grid grid-auto-rows）。 */
val CARD_CELL_HEIGHT: Dp = 112.dp

@Composable
fun CardView(
    card: NativeCard,
    canvas: CardCanvas,
    values: Map<String, String>,
    modifier: Modifier = Modifier,
    selectedNodeIndex: Int = -1,
    onNodeClick: (Int) -> Unit = {},
    onNodeAction: (CardNode) -> Unit = {},
    onRemoteKey: (RemoteKey) -> Unit = {},
    highlightSelected: Boolean = false,
    emptyMessage: String = "从左侧选择一个组件开始",
    compactEmpty: Boolean = false,
) {
    val shape = RoundedCornerShape(13.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightInCell(card.h)
            .clip(shape)
            .background(canvas.card)
            .border(1.dp, canvas.cardLine, shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(canvas.iconBg),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = glyph(card.icon),
                    color = canvas.iconInk,
                    fontSize = 12.sp,
                )
            }
            Text(
                text = card.title.ifBlank { "未命名卡" },
                color = canvas.head,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }

        if (card.type == "remote") {
            RemoteControlView(
                keys = card.keys,
                canvas = canvas,
                modifier = Modifier.weight(1f),
                onKey = onRemoteKey,
            )
        } else {
        val visible = card.nodes.withIndex().filter { evalWhen(it.value.whenExpr, values) }
        if (card.nodes.isEmpty()) {
            val emptyModifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .heightIn(min = 40.dp)
            if (!compactEmpty) {
                Box(
                    modifier = emptyModifier.border(1.dp, canvas.line, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    EmptyCardText(emptyMessage, canvas.quiet)
                }
            } else {
                Box(modifier = emptyModifier, contentAlignment = Alignment.Center) {
                    EmptyCardText(emptyMessage, canvas.quiet)
                }
            }
        } else if (visible.isEmpty()) {
            Text(
                text = "全部元素因显示条件被隐藏",
                color = canvas.quiet,
                fontSize = 10.sp,
                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                visible.forEach { (index, node) ->
                    NodeView(
                        card = card,
                        node = node,
                        index = index,
                        values = values,
                        canvas = canvas,
                        selected = highlightSelected && index == selectedNodeIndex,
                        onNodeClick = onNodeClick,
                        onNodeAction = onNodeAction,
                    )
                }
            }
        }
        }
    }
}

@Composable
private fun EmptyCardText(text: String, color: Color) {
    Text(
        text = text,
        color = color,
        fontSize = 12.sp,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
    )
}

private fun Modifier.heightInCell(h: Int): Modifier =
    this.heightIn(min = CARD_CELL_HEIGHT * h.coerceIn(1, 4))

@Composable
private fun NodeView(
    card: NativeCard,
    node: CardNode,
    index: Int,
    values: Map<String, String>,
    canvas: CardCanvas,
    selected: Boolean,
    onNodeClick: (Int) -> Unit,
    onNodeAction: (CardNode) -> Unit,
) {
    val text = resolve(card, node.text, values)
    val color = nodeTextColor(canvas, node, card.color)
    val size = nodeFontSize(node.style)
    val weight = nodeFontWeight(node.style)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .then(if (selected) Modifier.background(Color(0x1AE0911A)) else Modifier)
            .clickable { onNodeClick(index) }
            .padding(1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        when (node.t) {
            "value" -> {
                Text(text, color = color, fontSize = size, fontWeight = weight)
                val key = Regex("\\{\\{([\\w-]+)\\}\\}").find(node.text)?.groupValues?.get(1)
                val binding = card.bindings.firstOrNull { it.alias == key } ?: card.bindings.firstOrNull()
                if (binding?.unit?.isNotEmpty() == true) {
                    Text(binding.unit, color = canvas.quiet, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                }
            }
            "label" -> Text(text.ifBlank { "文字" }, color = color, fontSize = size, fontWeight = weight)
            "bar" -> {
                val raw = resolve(card, node.value.ifBlank { "0" }, values).toDoubleOrNull()
                val pct = if (raw != null && node.max > node.min)
                    ((raw - node.min) / (node.max - node.min)).coerceIn(0.0, 1.0) else 0.0
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(5.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(canvas.track),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(pct.toFloat())
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(canvasTone(canvas, node.tone, card.color)),
                    )
                }
                Text("${(pct * 100).toInt()}%", color = canvas.quiet, fontSize = 10.sp, fontWeight = FontWeight.Medium)
            }
            "icon" -> {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(canvas.iconBg),
                    contentAlignment = Alignment.Center,
                ) { Text("◇", color = canvasTone(canvas, node.tone, card.color), fontSize = 12.sp) }
                Text(text.ifBlank { "图标" }, color = color, fontSize = size, fontWeight = weight)
            }
            "chip" -> Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .border(1.dp, canvas.line, RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(text.ifBlank { "状态" }, color = color, fontSize = 10.sp)
            }
            "toggle" -> {
                val on = isTruthy(values[firstVar(node.text)] ?: "on")
                Box(
                    modifier = Modifier
                        .size(width = 34.dp, height = 20.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (on) canvasTone(canvas, node.tone, card.color) else canvas.track),
                ) {
                    Box(
                        modifier = Modifier
                            .padding(2.dp)
                            .size(16.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White),
                    )
                }
                Text(text.ifBlank { "开关" }, color = color, fontSize = size, fontWeight = weight)
            }
            "button" -> {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(canvasTone(canvas, node.tone, card.color))
                        .clickable { onNodeAction(node) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        text.ifBlank { "执行" },
                        color = Color(0xFF251D0E),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (node.svc.isNotEmpty()) {
                    Text(node.svc, color = canvas.quiet, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                }
            }
            "list" -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val items = node.items.take(4)
                if (items.isEmpty()) Text("空列表", color = color, fontSize = 10.sp)
                items.forEach { Text("· ${resolve(card, it, values)}", color = color, fontSize = 10.sp) }
            }
            "sparkline" -> Sparkline(node, card, canvas, values)
            "gauge" -> Gauge(node, card, canvas, values)
            "pie" -> Pie(node, canvas)
            else -> Text("未知组件：${node.t}", color = canvas.err, fontSize = 12.sp)
        }
    }
}

private fun nodeTextColor(c: CardCanvas, node: CardNode, cardColor: String): Color {
    val tone = node.tone.ifBlank { "neutral" }
    if (tone != "neutral") return canvasTone(c, tone, cardColor)
    return when (node.style) {
        "hero", "lg" -> c.ink
        "sm" -> c.quiet
        else -> c.mid
    }
}

private fun nodeFontSize(style: String) = when (style) {
    "hero" -> 22.sp
    "lg" -> 16.sp
    "sm" -> 10.sp
    else -> 12.sp
}

private fun nodeFontWeight(style: String) = when (style) {
    "hero" -> FontWeight.Bold
    "lg" -> FontWeight.SemiBold
    else -> FontWeight.Normal
}

private val VAR = Regex("\\{\\{([\\w-]+)\\}\\}")

private fun firstVar(text: String): String = VAR.find(text)?.groupValues?.get(1) ?: ""

private fun isTruthy(value: String): Boolean =
    value.isNotEmpty() && value != "0" && value != "false" && value != "off" && value != "offline"

/** 示例序列（原型 sampleSeries）：无数据点时按绑定值生成。 */
private fun sampleSeries(base: Double): List<Double> {
    val wave = listOf(0.0, 1.2, -0.6, 1.8, 0.9, 2.6, 1.5, 3.4, 2.2, 3.8)
    return wave.map { base + it - 2 }
}

@Composable
private fun Sparkline(node: CardNode, card: NativeCard, canvas: CardCanvas, values: Map<String, String>) {
    val points = if (node.points.isNotEmpty()) node.points
    else sampleSeries(resolve(card, "{{${card.bindings.firstOrNull()?.alias ?: "t"}}}", values).toDoubleOrNull() ?: 20.0)
    val stroke = canvasTone(canvas, node.tone, card.color)
    Canvas(modifier = Modifier.width(110.dp).height(30.dp)) {
        if (points.size < 2) return@Canvas
        val min = points.minOrNull() ?: 0.0
        val max = points.maxOrNull() ?: 1.0
        val span = if (max == min) 1.0 else max - min
        val path = Path()
        points.forEachIndexed { i, v ->
            val x = i * size.width / (points.size - 1)
            val y = (size.height * (27.0 - (v - min) / span * 24.0) / 30.0).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, stroke, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
private fun Gauge(node: CardNode, card: NativeCard, canvas: CardCanvas, values: Map<String, String>) {
    val raw = resolve(card, node.value.ifBlank { "{{${card.bindings.firstOrNull()?.alias ?: "t"}}}" }, values).toDoubleOrNull()
    val pct = if (raw != null && node.max > node.min)
        ((raw - node.min) / (node.max - node.min)).coerceIn(0.0, 1.0) else 0.0
    val stroke = canvasTone(canvas, node.tone, card.color)
    Column(modifier = Modifier.width(70.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Canvas(modifier = Modifier.width(70.dp).height(46.dp)) {
            val center = Offset(size.width / 2, size.height - 10.dp.toPx())
            val r = 28.dp.toPx()
            drawArc(canvas.track, 180f, 180f, useCenter = false,
                style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round))
            if (pct > 0) {
                drawArc(stroke, 180f, 180f * pct.toFloat(), useCenter = false,
                    style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        Text(
            text = if (raw != null) "${(pct * 100).toInt()}%" else "—",
            color = canvas.ink,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

private val PIE_CYCLE = listOf("primary", "info", "ok", "warn", "err")

@Composable
private fun Pie(node: CardNode, canvas: CardCanvas) {
    val segments = if (node.segments.isEmpty()) listOf(
        PieSegment("主", 40.0, "primary"),
        PieSegment("次", 30.0, "info"),
        PieSegment("其他", 30.0, "ok"),
    ) else node.segments
    val total = segments.sumOf { maxOf(0.0, it.value) }.ifZero()
    Canvas(modifier = Modifier.width(38.dp).height(38.dp)) {
        if (total <= 0.0) return@Canvas
        var start = -90f
        segments.forEachIndexed { i, seg ->
            val share = maxOf(0.0, seg.value) / total
            if (share <= 0.0) return@forEachIndexed
            val color = canvasTone(canvas, seg.tone.ifBlank { PIE_CYCLE[i % PIE_CYCLE.size] }, "neutral")
            drawArc(color, start, 360f * share.toFloat(), useCenter = false,
                style = Stroke(width = 8.dp.toPx()))
            start += 360f * share.toFloat()
        }
    }
}

private fun Double.ifZero(): Double = if (this == 0.0) 1.0 else this
