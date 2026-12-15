package cn.stickykee.nativeapp.ui.launcher

import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.model.itemKey
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 桌面可展示的设备域（其余域不进桌面）。 */
val LAUNCHER_DOMAINS = listOf(
    "light", "switch", "fan", "humidifier", "climate",
    "cover", "lock", "binary_sensor", "sensor", "weather",
)

/** 桌面以更明显的色底高亮这些可控域的激活状态；操作统一放在设备抽屉中。 */
val CONTROL_DOMAINS = setOf("light", "switch", "fan", "humidifier", "lock")

/** 数值型传感器：单击打开历史折线图，而不是设备抽屉。 */
val SENSOR_NUMERIC_DOMAINS = setOf("sensor", "number", "input_number", "counter")

/**
 * 遥控器按键可绑定的实体域：开关 / 按钮 / 可控设备 / 场景 / 媒体等能接收命令的对象；
 * 纯传感器、状态传感器、天气等不可控对象不进候选。
 */
val REMOTE_BIND_DOMAINS = setOf(
    "light", "switch", "plug", "valve", "siren", "group",
    "fan", "humidifier", "climate", "water_heater", "cover",
    "lock", "media_player", "remote", "scene", "script",
    "automation", "button", "input_button", "input_boolean",
)

fun domainLabel(domain: String): String = when (domain) {
    "light" -> "灯光"
    "switch" -> "开关"
    "fan" -> "风扇"
    "humidifier" -> "加湿器"
    "climate" -> "空调"
    "cover" -> "窗帘"
    "lock" -> "门锁"
    "binary_sensor" -> "状态传感器"
    "sensor" -> "传感器"
    "weather" -> "天气"
    else -> domain
}

val OFF_STATES = setOf("off", "closed", "locked", "idle", "unavailable", "unknown")

/** 域可用服务（抽屉里的控制入口）；无控制能力的只读域返回空表。 */
fun actionsFor(domain: String): List<String> = when (domain) {
    "light", "switch", "fan", "humidifier" -> listOf("turn_on", "turn_off")
    "lock" -> listOf("lock", "unlock")
    "cover" -> listOf("open_cover", "close_cover")
    "climate" -> listOf("turn_on", "turn_off", "set_temperature")
    else -> emptyList()
}

fun isOn(e: DisplayEntity): Boolean = !OFF_STATES.contains(e.state)

/** 状态短文本（桌面副行 / 抽屉状态行）。 */
fun stateText(e: DisplayEntity): String {
    val s = e.state
    return when (s) {
        "" -> "—"
        "on" -> "开"
        "off" -> "关"
        "open" -> "开"
        "closed" -> "合"
        "locked" -> "上锁"
        "unlocked" -> "解锁"
        "unavailable" -> "离线"
        "unknown" -> "未知"
        else -> s + e.unit.orEmpty()
    }
}

fun displayName(e: DisplayEntity): String =
    e.friendlyName.ifBlank { e.entityId.substringAfter('.') }

/** 从 attributes 取字符串值（非原始值取 content 的转义串）。 */
fun attrString(e: DisplayEntity, key: String): String? {
    val obj = e.attributes as? JsonObject ?: return null
    val v = obj[key] ?: return null
    return runCatching { v.jsonPrimitive.content }.getOrNull()
}

/** attributes.entity_id 可能是单值或数组；取出引用列表。 */
private fun entityRefs(e: DisplayEntity): List<String> {
    val obj = e.attributes as? JsonObject ?: return emptyList()
    val ref = obj["entity_id"] ?: return emptyList()
    return when (ref) {
        is JsonArray -> runCatching { ref.map { it.jsonPrimitive.content } }.getOrDefault(emptyList())
        else -> listOf(runCatching { ref.jsonPrimitive.content }.getOrNull().orEmpty())
    }
}

/** 找到挂在同一设备上的传感器（如电量、信号），按 device_class 匹配。 */
fun linkedSensor(entities: Map<String, DisplayEntity>, entityId: String, deviceClass: String): DisplayEntity? {
    val byId = entities[entityId]
    val refs = entityRefs(byId ?: return null)
    for (id in refs) {
        val s = entities[id] ?: continue
        if (s.deviceClass == deviceClass) return s
    }
    // 回退：属性里带 entity_id 的同域传感器
    return entities.values.firstOrNull {
        it.deviceClass == deviceClass && entityRefs(it).contains(entityId) && it.entityId != entityId
    }
}

data class DeviceInfo(
    val battery: String?,
    val signal: String?,
    val area: String?,
    val updated: String,
)

fun deviceInfo(e: DisplayEntity, entities: Map<String, DisplayEntity>): DeviceInfo {
    val battery = linkedSensor(entities, e.entityId, "battery")
    val signal = linkedSensor(entities, e.entityId, "signal_strength")
    val raw = e.lastUpdated
    val time = raw.substringAfter('T', raw).substringBefore('Z').take(5)
    return DeviceInfo(
        battery = battery?.let { it.state + it.unit.orEmpty() },
        signal = signal?.let { it.state + it.unit.orEmpty() },
        area = e.area?.takeIf { it.isNotBlank() },
        updated = time.ifBlank { "—" },
    )
}

/** 网格占格单元：行优先找第一个能放下 w × h 的空位。 */
data class LauncherCell(val item: LauncherItem, val row: Int, val col: Int)

/** slot 编码基数（row * 64 + col），列数远小于 64，与历史落盘数据保持同一编码。 */
private const val SLOT_BASE = 64

internal fun blockFits(occ: HashSet<Long>, row: Int, col: Int, w: Int, h: Int, columns: Int): Boolean {
    if (col < 0 || col + w > columns) return false
    for (r in row until row + h) {
        for (c in col until col + w) {
            if (occ.contains(r * SLOT_BASE.toLong() + c)) return false
        }
    }
    return true
}

private fun markCells(occ: HashSet<Long>, row: Int, col: Int, w: Int, h: Int) {
    for (r in row until row + h) for (c in col until col + w) occ.add(r * SLOT_BASE.toLong() + c)
}

/**
 * 排布元素（小米桌面同款行优先 first-fit 打包）：
 * - 先落位指定格（slot ≥ 0，拖拽定位 / 长按空格添加），被拖元素优先钉住；
 * - 其余元素按行优先找第一个能放下 w×h 的空位；
 * - 超出本页主行数时延伸到续行承接；任何情况下都不回退到 (0,0) 与已有元素重叠，也不丢元素。
 */
fun placeCells(
    items: List<LauncherItem>,
    columns: Int,
    maxRows: Int = LauncherMetrics.ROWS_PER_PAGE,
    pinFirstId: String? = null,
): List<LauncherCell> {
    val occ = HashSet<Long>()
    val normalized = items
        .distinctBy(::itemKey)
        .map { it.copy(w = it.w.coerceIn(1, columns), h = it.h.coerceIn(1, 4)) }
    // 续行上限：脏数据 / 超容量时兜底，避免占用网格无限增长；余量足够一页内容延伸两屏以内
    val rowCap = (maxRows + columns * 2).coerceAtLeast(maxRows + 2)
    val pins = arrayOfNulls<LauncherCell>(normalized.size)

    fun tryPin(item: LauncherItem, row: Int, col: Int): Boolean {
        if (row < 0 || col < 0 || row + item.h > rowCap || col + item.w > columns) return false
        if (!blockFits(occ, row, col, item.w, item.h, columns)) return false
        markCells(occ, row, col, item.w, item.h)
        return true
    }

    // 被拖元素的落点优先：落点代表用户意图，先钉住，避免别的 pin 占掉拖拽块里的一格导致它闪现跳位。
    if (pinFirstId != null) {
        val index = normalized.indexOfFirst { itemKey(it) == pinFirstId }
        if (index >= 0) {
            val item = normalized[index]
            if (item.slot >= 0) {
                val row = item.slot / SLOT_BASE
                val col = item.slot % SLOT_BASE
                if (tryPin(item, row, col)) pins[index] = LauncherCell(item, row, col)
            }
        }
    }

    // 其余带指定格的条目；越界 / 冲突 / 越行都回退到自动排布，不强行占格。
    for (index in normalized.indices) {
        if (pins[index] != null) continue
        val item = normalized[index]
        if (item.slot < 0) continue
        val row = item.slot / SLOT_BASE
        val col = item.slot % SLOT_BASE
        if (tryPin(item, row, col)) pins[index] = LauncherCell(item, row, col)
    }

    val cells = ArrayList<LauncherCell>(normalized.size)
    normalized.forEachIndexed { index, item ->
        pins[index]?.let { cells += it; return@forEachIndexed }
        var placed = false
        outer@ for (row in 0 until rowCap) {
            for (col in 0 until columns) {
                if (blockFits(occ, row, col, item.w, item.h, columns)) {
                    markCells(occ, row, col, item.w, item.h)
                    cells += LauncherCell(item, row, col)
                    placed = true
                    break@outer
                }
            }
        }
        // 极端兜底：续行上限仍装不下（脏数据保护）时放到最后续行首列，不与其它条目争主格。
        if (!placed) cells += LauncherCell(item, rowCap - 1, 0)
    }
    return cells
}

fun maxRow(cells: List<LauncherCell>): Int =
    cells.maxOfOrNull { it.row + it.item.h - 1 } ?: 0

/**
 * 严格按一页容量打包：行优先 first-fit 找能放下 w×h 的空位；
 * 放不下的条目原样进入溢出表交给下一页承接 —— 不缩小卡片、不堆叠重叠。
 */
fun packPage(
    items: List<LauncherItem>,
    columns: Int,
    rows: Int,
): Pair<List<LauncherCell>, List<LauncherItem>> {
    val occ = HashSet<Long>()
    val normalized = items
        .distinctBy(::itemKey)
        .map { it.copy(w = it.w.coerceIn(1, columns), h = it.h.coerceIn(1, 4)) }
    val cells = ArrayList<LauncherCell>()
    val overflow = ArrayList<LauncherItem>()
    for (item in normalized) {
        var placed = false
        outer@ for (r in 0 until rows) {
            for (c in 0 until columns) {
                if (blockFits(occ, r, c, item.w, item.h, columns)) {
                    markCells(occ, r, c, item.w, item.h)
                    cells += LauncherCell(item, r, c)
                    placed = true
                    break@outer
                }
            }
        }
        if (!placed) overflow += item
    }
    return cells to overflow
}

/** 首次进入（无布局）时先铺功能入口，再按区域 → 名称补充设备实体。 */
fun defaultItems(entities: Map<String, DisplayEntity>, limit: Int = 24): List<LauncherItem> {
    val apps = APP_ENTRIES.map { LauncherItem(kind = "app", appId = it.appId) }
    // 默认铺一张全宽时钟小组件（顶部），替代原固定头部卡片
    val clock = presetItem("clock")?.let { LauncherItem(kind = "preset", presetId = it.presetId, w = it.w, h = it.h) }
    val icons = entities.values
        .filter { LAUNCHER_DOMAINS.contains(it.domain) }
        .sortedWith(compareBy({ it.area.orEmpty().lowercase() }, { displayName(it).lowercase() }))
        .take((limit - apps.size - 1).coerceAtLeast(0))
        .map { LauncherItem(kind = "icon", entityId = it.entityId) }
    return (apps + listOfNotNull(clock)) + icons
}
