package cn.stickykee.nativeapp.ui.cardeditor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.stickykee.nativeapp.common.model.CARD_LABELS
import cn.stickykee.nativeapp.common.model.CardAction
import cn.stickykee.nativeapp.common.model.CardBinding
import cn.stickykee.nativeapp.common.model.CardNode
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.NativeCard
import cn.stickykee.nativeapp.common.model.PieSegment
import cn.stickykee.nativeapp.common.model.normalizeCard
import cn.stickykee.nativeapp.common.model.stickyJson
import cn.stickykee.nativeapp.ui.card.cardValues
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * 原生卡片编辑器的状态容器与纯逻辑，行为逐条照搬 docs/apk-card-designer-prototype.html。
 * 求值与摘要复用 ui/card/CardRuntime（resolve / evalWhen / cardValues / nodeSummary），
 * 本文件只负责：状态、历史快照栈、示例值、JSON 解析与应用、校验规则。
 */

/** 原型 demoEntities：编辑器示例数据源（仅预览，不写 JSON）。 */
data class DemoEntity(val entity: String, val name: String, val unit: String, val sample: String)

val DEMO_ENTITIES = listOf(
    DemoEntity("sensor.living_room_temp", "客厅温度", "°C", "22.3"),
    DemoEntity("sensor.living_room_humidity", "客厅湿度", "%", "46"),
    DemoEntity("sensor.outdoor_temp", "室外温度", "°C", "18.7"),
    DemoEntity("sensor.device_battery", "设备电量", "%", "82"),
    DemoEntity("switch.living_room", "客厅灯", "", "on"),
)

/** 强调色循环（原型 TONE_CYCLE，pie 分段与解析默认色）。 */
val TONE_CYCLE = listOf("primary", "info", "ok", "warn", "err")

/** 下拉选项表（原型 select 的 option 文案，逐字对齐）。 */
val STYLE_OPTIONS = listOf("hero" to "突出", "lg" to "大", "md" to "标准", "sm" to "辅助")
val TONE_OPTIONS = listOf(
    "neutral" to "默认", "primary" to "琥珀", "ok" to "绿色",
    "warn" to "橙色", "err" to "红色", "info" to "蓝色",
)
val CARD_COLOR_OPTIONS = listOf("primary" to "琥珀", "ok" to "绿色", "warn" to "橙色", "err" to "红色", "info" to "蓝色")
val ICON_OPTIONS = listOf(
    "thermostat" to "温度", "home" to "房屋", "light" to "灯光", "water" to "水滴", "plug" to "插座",
    "remote" to "遥控器",
)
val ACTION_ON_OPTIONS = listOf("click" to "点击", "longpress" to "长按", "double" to "双击")
val SIZE_OPTIONS = listOf("1" to "1 格", "2" to "2 格", "3" to "3 格", "4" to "4 格")

/** 元素抽屉分组（原型 .component-list：常用内容 / 文字与信息 / 进阶显示）。 */
data class ComponentItem(val type: String, val label: String, val glyph: String, val hint: String)
data class ComponentGroup(val title: String, val collapsible: Boolean, val items: List<ComponentItem>)

val NODE_GROUPS = listOf(
    ComponentGroup("常用内容", false, listOf(
        ComponentItem("value", "数值", "123", "温度、电量"),
        ComponentItem("chip", "状态", "●", "开、关、在线"),
        ComponentItem("toggle", "开关", "◉", "直接控制设备"),
        ComponentItem("sparkline", "趋势", "⌁", "查看近期变化"),
    )),
    ComponentGroup("文字与信息", true, listOf(
        ComponentItem("label", "文字", "文", "添加说明"),
        ComponentItem("icon", "图标", "◇", "突出设备状态"),
        ComponentItem("list", "列表", "≡", "显示多行内容"),
    )),
    ComponentGroup("进阶显示", true, listOf(
        ComponentItem("bar", "进度条", "▰", "显示完成度"),
        ComponentItem("button", "操作按钮", "↗", "执行 HA 动作"),
        ComponentItem("gauge", "仪表", "◔", "显示范围数值"),
        ComponentItem("pie", "饼图", "◕", "比较多个数值"),
    )),
)

/** 卡片默认示例（原型 initialCard，「恢复示例」用）。 */
fun defaultCard(): NativeCard = normalizeCard(
    NativeCard(
        id = "c1",
        title = "客厅温度",
        icon = "thermostat",
        w = 1,
        h = 1,
        color = "primary",
        bindings = listOf(
            CardBinding(
                alias = "t",
                entity = "sensor.living_room_temp",
                unit = "°C",
                precision = 1,
                map = mapOf("on" to "开", "off" to "关"),
            ),
        ),
        nodes = listOf(
            CardNode(t = "value", text = "{{t}}", style = "hero", tone = "primary"),
            CardNode(t = "bar", value = "{{t}}", min = 10.0, max = 30.0, tone = "primary"),
            CardNode(t = "label", text = "室内温度", style = "sm", tone = "neutral"),
        ),
        actions = listOf(CardAction(on = "click", svc = "light.toggle")),
    ),
)

/** 元素默认值（原型 defaultNode）。 */
fun defaultNode(type: String): CardNode = when (type) {
    "value" -> CardNode(t = type, text = "{{t}}", style = "hero", tone = "primary")
    "label" -> CardNode(t = type, text = "新文字", style = "md", tone = "neutral")
    "bar" -> CardNode(t = type, value = "{{t}}", min = 0.0, max = 100.0, tone = "primary")
    "icon" -> CardNode(t = type, text = "设备状态", style = "md", tone = "neutral")
    "chip" -> CardNode(t = type, text = "状态", style = "sm", tone = "ok")
    "toggle" -> CardNode(t = type, text = "开关", style = "md", tone = "neutral")
    "button" -> CardNode(t = type, text = "执行操作", svc = "light.toggle", style = "md", tone = "primary")
    "list" -> CardNode(t = type, items = listOf("项目一", "项目二"), style = "md", tone = "neutral")
    "sparkline" -> CardNode(t = type, points = emptyList(), style = "md", tone = "primary")
    "gauge" -> CardNode(t = type, value = "{{t}}", min = 0.0, max = 100.0, style = "md", tone = "primary")
    "pie" -> CardNode(
        t = type,
        segments = listOf(
            PieSegment("一级", 40.0, "primary"),
            PieSegment("二级", 35.0, "info"),
            PieSegment("其他", 25.0, "ok"),
        ),
        style = "md",
        tone = "primary",
    )
    else -> CardNode(t = type, text = "")
}

/** 编辑器状态：字段与原型全局变量一一对应（card / selectedIndex / samples / history / 开合状态）。 */
class CardEditorState(startCard: NativeCard) {

    var card by mutableStateOf(normalizeCard(startCard))
    var selectedIndex by mutableStateOf(0)

    /** as → 示例值（仅预览）；samplesTouched 记录用户手动改过的变量。 */
    val samples = mutableStateMapOf<String, String>()
    val samplesTouched = mutableStateListOf<String>()

    /** 快照栈（JSON 字符串，上限 40，超限 shift）。 */
    val history = mutableStateListOf<String>()

    var jsonText by mutableStateOf("")
    var jsonError by mutableStateOf("")

    var editorTab by mutableStateOf("content") // content / appearance
    var editing by mutableStateOf(false)
    var drawerOpen by mutableStateOf(false)     // .library.open
    var moreMenuOpen by mutableStateOf(false)
    var jsonOpen by mutableStateOf(false)
    var advancedOpen by mutableStateOf(false)
    var moreTypesOpen by mutableStateOf(true)

    var previewMode by mutableStateOf("phone")  // phone(2 列) / wall(4 列)
    var previewTheme by mutableStateOf("dark")  // 独立于 app 主题

    var toastMessage by mutableStateOf("")
    var toastTick by mutableStateOf(0)

    // 同一字段的一次编辑只入栈一次（改前快照），避免逐字符刷爆 40 条历史
    private var editScope: String? = null

    private val prettyJson = Json { ignoreUnknownKeys = true; prettyPrint = true }

    // ---------- 基础工具 ----------

    fun toast(message: String) {
        toastMessage = message
        toastTick += 1
    }

    fun pushHistory() {
        history.add(stickyJson.encodeToString(NativeCard.serializer(), card))
        if (history.size > 40) history.removeAt(0)
        editScope = null
    }

    fun undo() {
        if (history.isEmpty()) return
        val snapshot = history.removeAt(history.size - 1)
        runCatching { stickyJson.decodeFromString(NativeCard.serializer(), snapshot) }.getOrNull()?.let { card = it }
        clampSelection()
        editScope = null
        syncJson()
        toast("已撤销")
    }

    fun canUndo(): Boolean = history.isNotEmpty()

    private fun clampSelection() {
        val maxIndex = maxOf(0, card.nodes.size - 1)
        selectedIndex = selectedIndex.coerceIn(0, maxIndex)
    }

    /** 卡片 JSON（面板展示 / 复制 / 导出）。 */
    fun encodeCard(): String = prettyJson.encodeToString(NativeCard.serializer(), card)

    fun syncJson() {
        jsonText = encodeCard()
    }

    // ---------- 示例数据 ----------

    /** 原型 ensureSamples：重建示例值，仅保留用户手动改过的。 */
    fun ensureSamples() {
        val defaults = cardValues(card, emptyMap()) // 复用 CardRuntime 的 defaultSample
        val next = card.bindings.associate { b ->
            val kept = samples[b.alias]
            b.alias to (if (kept != null && samplesTouched.contains(b.alias)) kept else defaults[b.alias] ?: "42")
        }
        samples.clear()
        samples.putAll(next)
    }

    /** 预览取值：实体实时状态优先，无状态时回退示例值 / 默认示例。 */
    fun values(entities: Map<String, DisplayEntity>): Map<String, String> {
        val defaults = cardValues(card, emptyMap())
        return card.bindings.associate { b ->
            val live = entities[b.entity]?.state?.takeIf { it.isNotBlank() }
            val sample = samples[b.alias]
            b.alias to (live ?: if (samplesTouched.contains(b.alias) && sample != null) sample else (defaults[b.alias] ?: "42"))
        }
    }

    fun setSample(alias: String, raw: String) {
        val value = raw.trim()
        samples[alias] = value
        if (value.isNotEmpty()) samplesTouched.add(alias)
    }

    // ---------- 元素 ----------

    val currentNode: CardNode? get() = card.nodes.getOrNull(selectedIndex)

    fun inspectorKind(): String = currentNode?.let { CARD_LABELS[it.t] ?: it.t } ?: "卡片"

    /** 元素摘要（原型 node-summary），并把 {{变量}} 替换成实体名称。 */
    fun summaryFor(node: CardNode, entities: Map<String, DisplayEntity>): String {
        val base = cn.stickykee.nativeapp.ui.card.nodeSummary(node)
        return VAR_PATTERN.replace(base) { m ->
            val key = m.groupValues[1]
            val binding = card.bindings.firstOrNull { it.alias == key }
            entityName(binding?.entity.orEmpty(), entities).ifBlank { "实时数据" }
        }
    }

    fun entityName(entityId: String, entities: Map<String, DisplayEntity>): String {
        entities[entityId]?.friendlyName?.takeIf { it.isNotBlank() }?.let { return it }
        return DEMO_ENTITIES.firstOrNull { it.entity == entityId }?.name.orEmpty()
    }

    /** 元素引用到的绑定下标（value / bar / gauge 的「数据来源」）。 */
    fun referencedBindingIndex(node: CardNode): Int {
        val key = VAR_PATTERN.find(node.text)?.groupValues?.get(1)
            ?: VAR_PATTERN.find(node.value)?.groupValues?.get(1)
            ?: return -1
        return card.bindings.indexOfFirst { it.alias == key }
    }

    fun selectNode(index: Int) {
        selectedIndex = index.coerceIn(0, maxOf(0, card.nodes.size - 1))
        editorTab = "content"
        editing = true
    }

    fun addNode(type: String) {
        pushHistory()
        card = card.copy(nodes = card.nodes + defaultNode(type))
        selectedIndex = card.nodes.size - 1
        ensureSamples()
        syncJson()
        drawerOpen = false
        editorTab = "content"
        editing = true
        toast("已添加${CARD_LABELS[type] ?: type}")
    }

    fun removeNode(index: Int) {
        if (index !in card.nodes.indices) return
        pushHistory()
        card = card.copy(nodes = card.nodes.filterIndexed { i, _ -> i != index })
        clampSelection()
        syncJson()
    }

    /** ↑ / ↓ 排序（原型 drag 排序在手机上隐藏，此处保留点按移动）。 */
    fun moveNode(from: Int, to: Int) {
        if (to < 0 || to >= card.nodes.size) return
        pushHistory()
        val list = card.nodes.toMutableList()
        val tmp = list[from]
        list[from] = list[to]
        list[to] = tmp
        card = card.copy(nodes = list)
        selectedIndex = to
        syncJson()
    }

    /** 拖拽落点（保持原型 splice 语义：插入到目标位置）。 */
    fun moveNodeTo(from: Int, target: Int) {
        if (from !in card.nodes.indices || target == from) return
        pushHistory()
        val list = card.nodes.toMutableList()
        val moved = list.removeAt(from)
        list.add(target.coerceIn(0, list.size), moved)
        card = card.copy(nodes = list)
        selectedIndex = target.coerceIn(0, maxOf(0, list.size - 1))
        syncJson()
    }

    fun duplicateNode() {
        val node = currentNode ?: return
        pushHistory()
        val list = card.nodes.toMutableList()
        list.add(selectedIndex + 1, node)
        card = card.copy(nodes = list)
        selectedIndex += 1
        syncJson()
        toast("已复制元素")
    }

    fun clearNodes() {
        if (card.nodes.isEmpty()) return
        pushHistory()
        card = card.copy(nodes = emptyList())
        selectedIndex = 0
        syncJson()
        toast("已清空元素")
    }

    // ---------- 元素字段（改前写栈，一次编辑会话只入栈一次） ----------

    private fun beginEdit(scope: String) {
        if (editScope != scope) {
            pushHistory()
            editScope = scope
        }
    }

    fun updateNodeField(key: String, raw: String) {
        val node = currentNode ?: return
        beginEdit("node:$selectedIndex:$key")
        val next = when (key) {
            "text" -> node.copy(text = raw)
            "value" -> node.copy(value = raw)
            "svc" -> node.copy(svc = raw)
            "link" -> node.copy(link = raw)
            "when" -> node.copy(whenExpr = raw)
            "style" -> node.copy(style = raw.ifBlank { "md" })
            "tone" -> node.copy(tone = raw.ifBlank { "neutral" })
            "min" -> node.copy(min = raw.toDoubleOrNull() ?: node.min)
            "max" -> node.copy(max = raw.toDoubleOrNull() ?: node.max)
            "items" -> node.copy(items = raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() })
            "points" -> node.copy(points = raw.split(POINT_SPLIT).mapNotNull { it.toDoubleOrNull() })
            "segments" -> node.copy(segments = parseSegments(raw))
            else -> node
        }
        card = card.copy(nodes = card.nodes.toMutableList().also { it[selectedIndex] = next })
        syncJson()
    }

    /** 原型 segments 解析：每行 `标签=数值`，正则 `^(.*?)[=:：]\s*(-?[\d.]+)$`。 */
    private fun parseSegments(raw: String): List<PieSegment> {
        return raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.mapIndexed { index, line ->
            val match = SEGMENT_PATTERN.matchEntire(line)
            val tone = TONE_CYCLE[index % TONE_CYCLE.size]
            if (match != null) {
                val label = match.groupValues[1].trim().ifBlank { "分段${index + 1}" }
                PieSegment(label, match.groupValues[2].toDoubleOrNull() ?: 0.0, tone)
            } else {
                val number = line.toDoubleOrNull()
                if (number != null) PieSegment("分段${index + 1}", number, tone)
                else PieSegment(line, 1.0, tone)
            }
        }
    }

    // ---------- 数据绑定（上限 4） ----------

    fun addBinding() {
        if (card.bindings.size >= 4) return
        pushHistory()
        var index = card.bindings.size + 1
        while (card.bindings.any { it.alias == "v$index" }) index += 1
        card = card.copy(bindings = card.bindings + CardBinding(alias = "v$index", entity = "sensor.new_entity"))
        ensureSamples()
        syncJson()
    }

    fun removeBinding(index: Int) {
        if (card.bindings.size <= 1 || index !in card.bindings.indices) return
        pushHistory()
        card = card.copy(bindings = card.bindings.filterIndexed { i, _ -> i != index })
        ensureSamples()
        syncJson()
    }

    fun updateBinding(index: Int, key: String, raw: String) {
        val binding = card.bindings.getOrNull(index) ?: return
        beginEdit("binding:$index:$key")
        val next = when (key) {
            "as" -> binding.copy(alias = raw)
            "unit" -> binding.copy(unit = raw)
            "entity" -> binding.copy(entity = raw.trim())
            "precision" -> binding.copy(precision = (raw.toIntOrNull() ?: 0).coerceIn(0, 6))
            "map" -> binding.copy(map = parseMap(raw))
            else -> binding
        }
        card = card.copy(bindings = card.bindings.toMutableList().also { it[index] = next })
        if (key == "entity" && !samplesTouched.contains(next.alias)) samples.remove(next.alias)
        ensureSamples()
        syncJson()
    }

    /** 「数据来源」下拉：选中示例实体后同步 unit 并重置示例值（原型 quick-entity）。 */
    fun selectEntity(index: Int, entity: DemoEntity) {
        val binding = card.bindings.getOrNull(index) ?: return
        beginEdit("binding:$index:entity")
        val next = binding.copy(entity = entity.entity, unit = entity.unit)
        card = card.copy(bindings = card.bindings.toMutableList().also { it[index] = next })
        samplesTouched.remove(next.alias)
        samples.remove(next.alias)
        ensureSamples()
        syncJson()
        toast("已选择${entity.name}")
    }

    // ---------- 交互动作 ----------

    fun addAction() {
        pushHistory()
        card = card.copy(actions = card.actions + CardAction(on = "click", svc = "light.toggle"))
        syncJson()
    }

    fun removeAction(index: Int) {
        if (index !in card.actions.indices) return
        pushHistory()
        card = card.copy(actions = card.actions.filterIndexed { i, _ -> i != index })
        syncJson()
    }

    /** svc 与 link 互斥（原型 actionKey）。 */
    fun updateAction(index: Int, key: String, raw: String) {
        val action = card.actions.getOrNull(index) ?: return
        beginEdit("action:$index:$key")
        val next = when (key) {
            "svc" -> action.copy(on = action.on, svc = raw, link = "")
            "link" -> action.copy(on = action.on, svc = "", link = raw)
            "on" -> action.copy(on = raw.ifBlank { "click" })
            else -> action
        }
        card = card.copy(actions = card.actions.toMutableList().also { it[index] = next })
        syncJson()
    }

    // ---------- 遥控器按键 ----------

    /** 更新遥控器按键绑定（entity / service / command / label）。 */
    fun updateKey(index: Int, field: String, raw: String) {
        val key = card.keys.getOrNull(index) ?: return
        beginEdit("key:$index:$field")
        val next = when (field) {
            "entity" -> key.copy(entity = raw.trim())
            "service" -> key.copy(service = raw.trim())
            "command" -> key.copy(command = raw.trim())
            "label" -> key.copy(label = raw)
            else -> key
        }
        card = card.copy(keys = card.keys.toMutableList().also { it[index] = next })
        syncJson()
    }

    /** 卡片级字段（title / icon / color / w / h 不写栈，与原型一致）。 */
    fun updateCardField(key: String, raw: String) {
        card = when (key) {
            "title" -> card.copy(title = raw)
            "icon" -> card.copy(icon = raw)
            "color" -> card.copy(color = raw)
            "w" -> card.copy(w = (raw.toIntOrNull() ?: card.w).coerceIn(1, 4))
            "h" -> card.copy(h = (raw.toIntOrNull() ?: card.h).coerceIn(1, 4))
            else -> card
        }
        syncJson()
    }

    // ---------- 高级 JSON ----------

    /** 应用 JSON：先写栈，解析失败则弹出快照并写错误（原型 apply-json）。 */
    fun applyJson() {
        pushHistory()
        val parsed = runCatching {
            val element = prettyJson.parseToJsonElement(jsonText)
            if (element !is JsonObject) error("需要包含 nodes[] 与 bindings[]")
            if (element["nodes"] !is JsonArray || element["bindings"] !is JsonArray) {
                error("需要包含 nodes[] 与 bindings[]")
            }
            val next = stickyJson.decodeFromJsonElement(NativeCard.serializer(), element)
            if (next.bindings.size > 4) error("一个卡片最多配置 4 个绑定")
            normalizeCard(next)
        }
        if (parsed.isSuccess) {
            card = parsed.getOrThrow()
            clampSelection()
            jsonError = ""
            ensureSamples()
            toast("已应用到预览")
        } else {
            if (history.isNotEmpty()) history.removeAt(history.size - 1)
            jsonError = "JSON 无法应用：${parsed.exceptionOrNull()?.message.orEmpty()}"
        }
    }

    fun updateJsonText(raw: String) {
        jsonText = raw
    }

    fun restoreDemo() {
        pushHistory()
        card = defaultCard()
        selectedIndex = 0
        samples.clear()
        samplesTouched.clear()
        jsonError = ""
        ensureSamples()
        syncJson()
        toast("已恢复示例卡片")
    }

    // ---------- 检查（原型 collectIssues，逐条照搬） ----------

    fun issues(): List<String> {
        val result = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        card.bindings.forEachIndexed { index, binding ->
            if (!NAME_PATTERN.matches(binding.alias)) {
                result += "绑定 ${index + 1}：变量名需小写字母开头，只含 a-z 0-9 _"
            }
            if (seen.contains(binding.alias)) {
                result += "绑定 ${index + 1}：变量名重复 ${binding.alias}"
            }
            seen += binding.alias
            if (!ENTITY_PATTERN.matches(binding.entity)) {
                result += "绑定 ${index + 1}：entity 需形如 sensor.living_room_temp"
            }
        }
        card.nodes.forEachIndexed { index, node ->
            if (!CARD_LABELS.containsKey(node.t)) {
                result += "元素 ${index + 1}：未知类型 ${node.t}"
            }
            val refs = listOf(node.text, node.value, node.whenExpr).filter { it.isNotEmpty() }.joinToString(" ")
            VAR_PATTERN.findAll(refs).forEach { match ->
                val key = match.groupValues[1]
                if (!card.bindings.any { it.alias == key }) {
                    result += "元素 ${index + 1}：引用了未定义的变量 $key"
                }
            }
            if (node.whenExpr.isNotEmpty() && !node.whenExpr.trim().startsWith("{{")) {
                result += "元素 ${index + 1}：显示条件需以 {{变量}} 开头"
            }
        }
        if (card.bindings.size > 4) result += "绑定最多 4 个"
        return result
    }

    private companion object {
        val VAR_PATTERN = Regex("\\{\\{([\\w-]+)\\}\\}")
        val SEGMENT_PATTERN = Regex("^(.*?)[=:：]\\s*(-?[\\d.]+)$")
        val POINT_SPLIT = Regex("[\\s,，]+")
        val NAME_PATTERN = Regex("^[a-z][a-z0-9_]*$")
        val ENTITY_PATTERN = Regex("^[a-z_]+\\.[a-z0-9_]+$")
    }
}

/** 状态映射字符串解析（原型 `key=value` 逗号对）。 */
private fun parseMap(raw: String): Map<String, String> {
    val map = LinkedHashMap<String, String>()
    raw.split(Regex("[,，]")).map { it.trim() }.filter { it.isNotEmpty() }.forEach { pair ->
        val parts = pair.split("=")
        if (parts.size >= 2) map[parts[0].trim()] = parts[1].trim()
    }
    return map
}
