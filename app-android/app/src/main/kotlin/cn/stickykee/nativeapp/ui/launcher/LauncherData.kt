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

private fun blockFits(occ: HashSet<Long>, row: Int, col: Int, w: Int, h: Int, columns: Int): Boolean {
    if (col + w > columns) return false
    for (r in row until row + h) {
        for (c in col until col + w) {
            if (occ.contains(r * 64L + c)) return false
        }
    }
    return true
}

/**
 * 排布元素：按唯一 key 排布，重复的设备/小组件只保留首次出现项，行数由实际占用决定。
 * 先落位指定格（slot ≥ 0，即长按空白格添加或拖拽定位的元素），剩余元素按行优先 first-fit 填空。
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
    val pins = ArrayList<LauncherCell?>(normalized.size)
    repeat(normalized.size) { pins += null }

    /**
     * 被拖元素的落点优先：落点代表用户意图。按 items 顺序处理 pin 时，先落位的别的 pin
     * 可能占掉拖拽块里的一格，于是拖拽块被拒、回退到自动排布 —— 表现就是「闪现跳到另一行」。
     */
    if (pinFirstId != null) {
        val index = normalized.indexOfFirst { itemKey(it) == pinFirstId }
        if (index >= 0) {
            val item = normalized[index]
            val slot = item.slot
            if (slot >= 0) {
                val row = slot / 64
                val col = slot % 64
                if (row >= 0 && row + item.h <= maxRows && col >= 0 && col < columns) {
                    for (r in row until row + item.h) {
                        for (c in col until col + item.w) occ.add(r * 64L + c)
                    }
                    pins[index] = LauncherCell(item, row, col)
                }
            }
        }
    }

    for (index in normalized.indices) {
        val item = normalized[index]
        if (pins[index] != null) continue
        val slot = item.slot
        if (slot < 0) continue
        val row = slot / 64
        val col = slot % 64
        // 超出本页行数上限的 slot（历史拖拽残留 / 超容量旧数据）直接忽略，回退自动排布，
        // 避免图标被排到屏幕外被悬浮操作区遮住
        if (row < 0 || row + item.h > maxRows || col < 0 || col >= columns ||
            !blockFits(occ, row, col, item.w, item.h, columns)
        ) {
            continue
        }
        for (r in row until row + item.h) {
            for (c in col until col + item.w) occ.add(r * 64L + c)
        }
        pins[index] = LauncherCell(item, row, col)
    }

    val cells = ArrayList<LauncherCell>(normalized.size)
    normalized.forEachIndexed { index, item ->
        val pin = pins[index]
        if (pin != null) {
            cells += pin
            return@forEachIndexed
        }
        var placed = false
        var row = 0
        while (!placed && row < maxRows) {
            for (col in 0 until columns) {
                if (blockFits(occ, row, col, item.w, item.h, columns)) {
                    for (r in row until row + item.h) {
                        for (c in col until col + item.w) occ.add(r * 64L + c)
                    }
                    cells += LauncherCell(item, row, col)
                    placed = true
                    break
                }
            }
            row += 1
        }
        if (!placed) cells += LauncherCell(item, 0, 0)
    }
    return cells
}

fun maxRow(cells: List<LauncherCell>): Int =
    cells.maxOfOrNull { it.row + it.item.h - 1 } ?: 0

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
