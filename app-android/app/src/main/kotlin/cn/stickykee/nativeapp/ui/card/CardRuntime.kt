package cn.stickykee.nativeapp.ui.card

import cn.stickykee.nativeapp.common.model.CARD_GLYPHS
import cn.stickykee.nativeapp.common.model.CardBinding
import cn.stickykee.nativeapp.common.model.CardNode
import cn.stickykee.nativeapp.common.model.NativeCard
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.ui.theme.Palette
import androidx.compose.ui.graphics.Color
import java.util.Locale

/**
 * 卡片渲染契约（严格对齐 docs/apk-card-designer-prototype.html 的 resolve / evalWhen）。
 * 主页与编辑器共用同一份逻辑，保证「预览所见 = 主页所得」。
 */

private val VAR_PATTERN = Regex("\\{\\{([\\w-]+)\\}\\}")
private val WHEN_COMPARE = Regex("^\\{\\{\\s*([\\w-]+)\\s*\\}\\}\\s*(==|!=|>=|<=|>|<)\\s*(.+)$")
private val WHEN_TRUTHY = Regex("^\\{\\{\\s*([\\w-]+)\\s*\\}\\}$")

/** 按指定小数位格式化（对齐 JS toFixed，固定使用不本地化的点号）。 */
fun fixed(value: Double, precision: Int): String =
    String.format(Locale.ROOT, "%.${precision.coerceIn(0, 6)}f", value)

/**
 * 绑定取值：实体实时状态优先，实体缺失时回退原型示例值（仅预览，不写回卡片）。
 * 返回 alias → 原始状态字符串（map / precision 在 resolve 阶段应用）。
 */
fun cardValues(card: NativeCard, entities: Map<String, DisplayEntity>): Map<String, String> {
    return card.bindings.associate { b ->
        val state = entities[b.entity]?.state
        b.alias to (if (state.isNullOrEmpty()) defaultSample(b) else state)
    }
}

/** 原型 defaultSample：无实体数据时的示例值。 */
private fun defaultSample(binding: CardBinding): String {
    val firstMapKey = binding.map.keys.firstOrNull()
    if (firstMapKey != null) return firstMapKey
    return when (binding.entity.substringBefore('.').lowercase()) {
        "light", "switch", "input_boolean", "binary_sensor", "fan" -> "on"
        else -> when (binding.unit) {
            "°C" -> "22.3"
            "%" -> "46"
            "W", "kWh" -> "128"
            else -> "42"
        }
    }
}

/** 替换 {{变量}}：map 命中优先，数值按 precision 格式化。 */
fun resolve(card: NativeCard, text: String, values: Map<String, String>): String {
    if (text.isEmpty()) return ""
    return VAR_PATTERN.replace(text) { m ->
        val key = m.groupValues[1]
        val binding = card.bindings.firstOrNull { it.alias == key }
        val raw = values[key] ?: return@replace "{{$key}}"
        binding?.map?.get(raw)?.let { return@replace it }
        val number = raw.toDoubleOrNull()
        if (number != null && binding != null) fixed(number, binding.precision) else raw
    }
}

/** 显示条件：比较式或真值式；未通过视为隐藏。空条件恒真（对齐原型 evalWhen）。 */
fun evalWhen(condition: String, values: Map<String, String>): Boolean {
    val text = condition.trim()
    if (text.isEmpty()) return true

    val compare = WHEN_COMPARE.matchEntire(text)
    if (compare != null) {
        val raw = values[compare.groupValues[1]]
        val rhs = compare.groupValues[3].trim().trim('"', '\'')
        val left = raw?.toDoubleOrNull()
        val right = rhs.toDoubleOrNull()
        if (left != null && right != null) {
            return when (compare.groupValues[2]) {
                "==" -> left == right
                "!=" -> left != right
                ">" -> left > right
                "<" -> left < right
                ">=" -> left >= right
                "<=" -> left <= right
                else -> false
            }
        }
        return when (compare.groupValues[2]) {
            "==" -> raw == rhs
            "!=" -> raw != rhs
            else -> false
        }
    }

    val truthy = WHEN_TRUTHY.matchEntire(text)
    if (truthy != null) {
        val value = values[truthy.groupValues[1]]
        return value != null && value != "" && value != "0" && value != "false" &&
            value != "off" && value != "offline"
    }
    return true
}

/** 节点/卡片色调 → 调色板颜色（neutral 落到中性文本色，对齐原型 toneColor）。 */
fun toneColor(palette: Palette, tone: String, cardColor: String): Color {
    val key = if (tone.isBlank()) cardColor else tone
    return when (key) {
        "primary" -> palette.accent
        "ok" -> palette.ok
        "warn" -> palette.warn
        "err" -> palette.err
        "info" -> palette.info
        else -> palette.textMid
    }
}

/** 卡片图标字形（未匹配回退 ◈）。 */
fun glyph(icon: String): String = CARD_GLYPHS[icon] ?: "◈"

/** 节点摘要（编辑器元素列表用，对齐原型 nodeSummary）。 */
fun nodeSummary(node: CardNode): String {
    if (node.t == "pie") {
        return node.segments.joinToString("、") { "${it.label}=${it.value}" }.ifBlank { "示例数据" }
    }
    if (node.t == "sparkline") {
        return node.points.take(5).joinToString(", ").ifBlank { "示例序列" }
    }
    if (node.t == "gauge" || node.t == "bar") {
        return "${node.value.ifBlank { "{{t}}" }} · ${node.min}~${node.max}"
    }
    return node.text.ifBlank { node.value }
        .ifBlank { node.items.joinToString("、") }
        .ifBlank { node.svc }
        .ifBlank { node.link }
        .ifBlank { "示例内容" }
}
