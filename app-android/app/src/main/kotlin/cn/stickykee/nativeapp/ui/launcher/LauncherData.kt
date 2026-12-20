package cn.stickykee.nativeapp.ui.launcher

import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.model.itemKey
import kotlin.math.abs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 桌面可展示的设备域（其余域不进桌面）。 */
val LAUNCHER_DOMAINS = listOf(
    "light", "switch", "input_boolean", "fan", "humidifier", "climate",
    "cover", "lock", "binary_sensor", "sensor", "weather",
    // 数值实体：桌面图标点按打开滑杆调节（number.set_value / input_number.set_value）
    "number", "input_number",
)

/** 桌面以更明显的色底高亮这些可控域的激活状态；操作统一放在设备抽屉中。 */
val CONTROL_DOMAINS = setOf("light", "switch", "input_boolean", "fan", "humidifier", "lock")

/** 数值型传感器：单击打开历史折线图，而不是设备抽屉。 */
val SENSOR_NUMERIC_DOMAINS = setOf("sensor", "number", "input_number", "counter")

/**
 * 点按直接执行的动作域：场景 / 脚本 / 自动化 / 按钮 —— 单击即触发，不开设备抽屉。
 * 与可控域（可在「直切 / 抽屉」间切换偏好）不同，这类实体没有可切换的双态，执行即终点。
 */
val EXECUTE_DOMAINS = setOf("scene", "script", "automation", "button", "input_button")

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
    "plug" -> "插座"
    "fan" -> "风扇"
    "humidifier" -> "加湿器"
    "climate" -> "空调"
    "water_heater" -> "热水器"
    "cover" -> "窗帘"
    "lock" -> "门锁"
    "vacuum" -> "扫地机"
    "siren" -> "警笛"
    "valve" -> "阀门"
    "camera" -> "摄像头"
    "remote" -> "遥控器"
    "media_player" -> "影音"
    "binary_sensor" -> "状态传感器"
    "sensor" -> "传感器"
    "number", "input_number" -> "数值"
    "counter" -> "计数"
    "weather" -> "天气"
    "person" -> "人员"
    "device_tracker" -> "定位"
    "group" -> "分组"
    "scene" -> "场景"
    "script" -> "脚本"
    "automation" -> "自动化"
    "button", "input_button" -> "按钮"
    "input_boolean" -> "布尔开关"
    else -> domain
}

val OFF_STATES = setOf("off", "closed", "locked", "idle", "unavailable", "unknown")

/** 域可用服务（抽屉里的控制入口）；无控制能力的只读域返回空表。 */
fun actionsFor(domain: String): List<String> = when (domain) {
    "light", "switch", "input_boolean", "plug", "valve", "siren", "group", "remote" ->
        listOf("toggle", "turn_on", "turn_off")
    "fan", "humidifier" -> listOf("turn_on", "turn_off")
    "lock" -> listOf("lock", "unlock")
    "cover" -> listOf("open_cover", "close_cover", "stop_cover")
    "climate", "water_heater" -> listOf("turn_on", "turn_off", "set_temperature")
    "media_player" -> listOf(
        "media_play_pause", "media_next_track", "media_previous_track",
        "volume_up", "volume_down",
    )
    "vacuum" -> listOf("start", "stop", "pause", "return_to_base")
    "scene", "script" -> listOf("turn_on")
    "automation" -> listOf("trigger")
    "button", "input_button" -> listOf("press")
    else -> emptyList()
}

/** 动作域单击直接调用的默认服务（EXECUTE_DOMAINS 用）。 */
fun executeService(domain: String): String = when (domain) {
    "automation" -> "trigger"
    "button", "input_button" -> "press"
    else -> "turn_on"
}

/** 抽屉动作按钮的中文标签；未收录的服务回退原服务名。 */
fun serviceLabel(svc: String): String = when (svc) {
    "turn_on" -> "开"
    "turn_off" -> "关"
    "toggle" -> "切换"
    "lock" -> "上锁"
    "unlock" -> "解锁"
    "open_cover" -> "打开"
    "close_cover" -> "关闭"
    "stop_cover" -> "停止"
    "set_temperature" -> "调温度"
    "set_cover_position" -> "定位"
    "set_hvac_mode" -> "模式"
    "media_play_pause" -> "播放/暂停"
    "media_stop" -> "停止"
    "media_next_track" -> "下一首"
    "media_previous_track" -> "上一首"
    "volume_up" -> "音量+"
    "volume_down" -> "音量-"
    "start" -> "开始清扫"
    "stop" -> "停止"
    "pause" -> "暂停"
    "return_to_base" -> "回充"
    "locate" -> "找设备"
    "trigger" -> "执行"
    "press" -> "按下"
    else -> svc
}

/** 抽屉里作为主按钮（强调色底）的服务。 */
fun isPrimaryService(svc: String): Boolean = svc in setOf(
    "turn_on", "lock", "open_cover", "media_play_pause", "trigger", "press", "start",
)

fun isOn(e: DisplayEntity): Boolean = !OFF_STATES.contains(e.state)

/** 状态短文本（桌面副行 / 抽屉状态行）。 */
fun stateText(e: DisplayEntity): String {
    val s = e.state
    return when (s) {
        "" -> "—"
        "on" -> "开"
        "off" -> "关"
        "open" -> "开"
        "opening" -> "开启中"
        "closed" -> "合"
        "closing" -> "关闭中"
        "locked" -> "上锁"
        "unlocked" -> "解锁"
        "locking" -> "上锁中"
        "unlocking" -> "解锁中"
        "jammed" -> "故障"
        "playing" -> "播放中"
        "paused" -> "已暂停"
        "idle" -> "空闲"
        "standby" -> "待机"
        "home" -> "在家"
        "not_home" -> "外出"
        "unavailable" -> "离线"
        "unknown" -> "未知"
        else -> s + e.unit.orEmpty()
    }
}

/** 实体是否离线 / 状态未知（卡片应置灰、不把状态当数值展示）。 */
fun isOffline(e: DisplayEntity): Boolean = e.state in setOf("unavailable", "unknown", "")

fun displayName(e: DisplayEntity): String =
    e.friendlyName.ifBlank { e.entityId.substringAfter('.') }

/** 从 attributes 取字符串值（非原始值取 content 的转义串）。 */
fun attrString(e: DisplayEntity, key: String): String? {
    val obj = e.attributes as? JsonObject ?: return null
    val v = obj[key] ?: return null
    return runCatching { v.jsonPrimitive.content }.getOrNull()
}

/** 从 attributes 取字符串数组（如 hvac_modes / preset_modes）。 */
fun attrStringList(e: DisplayEntity, key: String): List<String> {
    val obj = e.attributes as? JsonObject ?: return emptyList()
    val arr = obj[key] as? JsonArray ?: return emptyList()
    return arr.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }
}

/** 空调 HVAC 模式中文标签。 */
fun hvacModeLabel(mode: String): String = when (mode) {
    "off" -> "关机"
    "heat" -> "制热"
    "cool" -> "制冷"
    "heat_cool", "auto" -> "自动"
    "dry" -> "除湿"
    "fan_only", "fan" -> "送风"
    "eco" -> "节能"
    "idle" -> "空闲"
    else -> mode
}

/** 风扇预设档位中文标签。 */
fun fanPresetLabel(mode: String): String = when (mode) {
    "auto" -> "自动"
    "standard" -> "标准"
    "comfortable" -> "舒适"
    "eco" -> "节能"
    "silent" -> "静音"
    "turbo" -> "强劲"
    "light" -> "轻柔"
    "medium" -> "中档"
    "high" -> "高速"
    "low" -> "低速"
    "focus" -> "专注"
    "window" -> "换气"
    "breeze" -> "微风"
    else -> mode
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

private val DEAD_SENSOR_STATES = setOf("", "unknown", "unavailable")

private fun reading(e: DisplayEntity?): String? =
    e?.state?.trim()?.takeIf { it.isNotEmpty() && it !in DEAD_SENSOR_STATES }

/** 人员实体追踪的设备 id：优先 source（当前定位来源），再补 device_trackers；普通实体就是自己。 */
private fun trackerIds(e: DisplayEntity): List<String> {
    if (e.domain != "person") return listOf(e.entityId)
    val ids = LinkedHashSet<String>()
    attrString(e, "source")?.trim()?.takeIf { it.isNotEmpty() }?.let(ids::add)
    attrStringList(e, "device_trackers").forEach { it.trim().takeIf(String::isNotEmpty)?.let(ids::add) }
    return ids.toList()
}

private fun trackerDevices(e: DisplayEntity, entities: Map<String, DisplayEntity>): List<DisplayEntity> =
    trackerIds(e).mapNotNull { id -> entities[id] ?: e.takeIf { it.entityId == id } }.distinctBy { it.entityId }

/**
 * 同一台设备衍生的传感器：HA 手机伴侣等集成不会把传感器写进 device_trackers / entity_id，
 * 而是以「设备名 + 后缀」命名（如 小米15-3-原生 电池电量 / 所在位置）。按名称前缀关联。
 */
private fun sameDeviceSensor(
    entities: Map<String, DisplayEntity>,
    device: DisplayEntity,
    predicate: (DisplayEntity, String) -> Boolean,
): DisplayEntity? {
    val prefix = displayName(device).trim()
    if (prefix.isEmpty()) return null
    for (s in entities.values) {
        if (s.domain != "sensor" || s.entityId == device.entityId || reading(s) == null) continue
        val name = displayName(s).trim()
        val suffix = when {
            name == prefix -> ""
            name.startsWith("$prefix ") -> name.removePrefix(prefix).trim()
            name.startsWith("$prefix-") -> name.removePrefix(prefix).trimStart('-').trim()
            else -> continue
        }
        if (suffix.isNotEmpty() && predicate(s, suffix)) return s
    }
    return null
}

private fun formatBattery(state: String, unit: String?): String {
    val s = state.trim()
    if (s.endsWith("%")) return s
    val u = unit?.trim().orEmpty()
    return when {
        u.isNotEmpty() -> "$s$u"
        s.toDoubleOrNull() != null -> "$s%"
        else -> s
    }
}

private fun formatSignal(sensor: DisplayEntity, raw: String): String {
    val u = sensor.unit?.trim().orEmpty()
    if (u.isEmpty()) return raw
    return "$raw $u"
}

private fun resolveBattery(e: DisplayEntity, entities: Map<String, DisplayEntity>): String? {
    val devices = trackerDevices(e, entities)
    // 1) 实体关系：属性 entity_id 关联的 battery 传感器
    for (d in devices) {
        linkedSensor(entities, d.entityId, "battery")?.let { s ->
            reading(s)?.let { return formatBattery(it, s.unit) }
        }
    }
    // 2) 同设备名称前缀匹配（手机伴侣：小米15-3-原生 电池电量）
    for (d in devices) {
        sameDeviceSensor(entities, d) { s, suffix ->
            s.deviceClass == "battery" || suffix.contains("电池") || suffix.contains("电量")
        }?.let { s ->
            reading(s)?.let { return formatBattery(it, s.unit) }
        }
    }
    if (e.deviceClass == "battery") reading(e)?.let { return formatBattery(it, e.unit) }
    return null
}

private fun resolveSignal(e: DisplayEntity, entities: Map<String, DisplayEntity>): String? {
    val devices = trackerDevices(e, entities)
    // 1) 明确的信号强度传感器
    for (d in devices) {
        linkedSensor(entities, d.entityId, "signal_strength")?.let { s ->
            reading(s)?.let { return formatSignal(s, it) }
        }
    }
    // 2) 同设备名称前缀：信号强度 > 网络类型/质量 > Wi-Fi 名称
    val passes: List<(DisplayEntity, String) -> Boolean> = listOf(
        { s, suffix -> s.deviceClass == "signal_strength" || suffix.contains("信号") },
        { _, suffix -> suffix.contains("网络类型") || suffix.contains("网络质量") },
        { _, suffix ->
            suffix.contains("Wi-Fi 名称") || suffix.contains("WiFi 名称") ||
                suffix.contains("wifi 名称") || suffix.contains("Wi-Fi名称") || suffix.contains("WiFi名称")
        },
    )
    for (predicate in passes) {
        for (d in devices) {
            sameDeviceSensor(entities, d, predicate)?.let { s ->
                reading(s)?.let { raw ->
                    return if (s.deviceClass == "signal_strength") formatSignal(s, raw) else raw
                }
            }
        }
    }
    return null
}

/** 把完整地址压缩成适合抽屉窄格的区域名：四川省成都市金牛区… → 金牛区。 */
internal fun shortAreaName(address: String): String {
    val s = address.trim()
    if (s.isEmpty()) return ""
    val cityIdx = s.indexOf('市')
    val start = if (cityIdx >= 0) cityIdx + 1 else 0
    val endIdx = s.indexOfAny(charArrayOf('区', '县', '旗'), startIndex = start)
    if (endIdx > start) {
        val district = s.substring(start, endIdx + 1)
        return if (district.length <= 5) district else district.takeLast(4)
    }
    return s.take(6)
}

internal fun resolveArea(e: DisplayEntity, entities: Map<String, DisplayEntity>): String? {
    e.area?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    val devices = trackerDevices(e, entities)
    if (e.domain != "person") {
        for (d in devices) d.area?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return null
    }
    // 1) 已进入的 HA 区域（zone）
    attrStringList(e, "in_zones").firstOrNull()?.let { zid ->
        entities[zid]?.let { z ->
            displayName(z).trim().takeIf { it.isNotEmpty() }?.let { return it.take(6) }
        }
    }
    if (e.state == "home") {
        entities["zone.home"]?.let { z ->
            displayName(z).trim().takeIf { it.isNotEmpty() }?.let { return it.take(6) }
        }
    }
    // 2) 定位器附带的地理位置传感器（如 小米15-3-原生 所在位置）
    for (d in devices) {
        val geo = sameDeviceSensor(entities, d) { _, suffix ->
            suffix.contains("所在位置") || suffix == "位置" || suffix.endsWith("位置")
        }
        reading(geo)?.let { addr ->
            val short = shortAreaName(addr)
            if (short.isNotEmpty()) return short
        }
    }
    // 3) 定位器自身所在区域
    for (d in devices) {
        attrStringList(d, "in_zones").firstOrNull()?.let { zid ->
            entities[zid]?.let { z ->
                displayName(z).trim().takeIf { it.isNotEmpty() }?.let { return it.take(6) }
            }
        }
    }
    return null
}

fun deviceInfo(e: DisplayEntity, entities: Map<String, DisplayEntity>): DeviceInfo {
    val raw = e.lastUpdated
    val time = raw.substringAfter('T', raw).substringBefore('Z').take(5)
    return DeviceInfo(
        battery = resolveBattery(e, entities),
        signal = resolveSignal(e, entities),
        area = resolveArea(e, entities),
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

/** 行优先找第一个能放下 w×h 的空位（新增 / 自动排布用，按列表顺序补满）。 */
private fun firstFree(
    occ: HashSet<Long>, w: Int, h: Int, columns: Int, rowCap: Int,
): Pair<Int, Int>? {
    for (row in 0 until rowCap) {
        for (col in 0 until columns) {
            if (blockFits(occ, row, col, w, h, columns)) return row to col
        }
    }
    return null
}

/**
 * 就近找空位：被挤掉、原槽被占的元素，回退到离原槽曼哈顿距离最近的空位，
 * 而不是行优先从 (0,0) 抢占第一排首格（小米桌面口径：尽量留在原位附近）。
 * 同距离按行优先 tiebreak，结果稳定。
 */
private fun nearestFree(
    occ: HashSet<Long>, homeRow: Int, homeCol: Int,
    w: Int, h: Int, columns: Int, rowCap: Int,
): Pair<Int, Int>? {
    var best: Pair<Int, Int>? = null
    var bestDist = Int.MAX_VALUE
    for (row in 0 until rowCap) {
        for (col in 0 until columns) {
            if (!blockFits(occ, row, col, w, h, columns)) continue
            val dist = abs(row - homeRow) + abs(col - homeCol)
            if (dist < bestDist) {
                bestDist = dist
                best = row to col
            }
        }
    }
    return best
}

/**
 * 排布元素（小米桌面同款行优先 first-fit 打包）：
 * - 先落位指定格（slot ≥ 0，拖拽定位 / 长按空格添加），被拖元素优先钉住；
 * - 钉不住的已有元素回到原槽附近最近的空位；无槽位的新元素按行优先 first-fit 补满；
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
        .map { it.copy(w = it.w.coerceIn(1, columns), h = it.h.coerceIn(1, 5)) }
    // 续行上限：脏数据 / 超容量时兜底，避免占用网格无限增长；余量足够一页内容延伸两屏以内
    val rowCap = (maxRows + columns * 2).coerceAtLeast(maxRows + 2)
    val pins = arrayOfNulls<LauncherCell>(normalized.size)

    /**
     * 钉住指定格：越界槽位**夹取**到可放置范围，而不是直接丢弃钉位。
     * 丢弃钉位会让该元素掉进行优先补满，同时把这一格让给别的元素 ——
     * 表现为「拖一个、动一串」。夹取保证「本来放得下就留在原处附近」。
     */
    fun tryPin(item: LauncherItem, rowIn: Int, colIn: Int): Pair<Int, Int>? {
        if (rowIn < 0 || colIn < 0) return null
        val col = colIn.coerceIn(0, maxOf(0, columns - item.w))
        // 行也夹到「本页可见行」内：越界钉位若按续行上限（rowCap）放行，元素会被钉在
        // 屏幕外的那一行 —— 渲染只画 maxRows 行，用户看到的就是「卡片不见了」。
        // 夹取后仍然冲突（真的塞不下）会返回 null，走回退逻辑延伸到续行。
        val row = if (rowIn + item.h > maxRows) maxOf(0, maxRows - item.h) else rowIn
        if (!blockFits(occ, row, col, item.w, item.h, columns)) return null
        markCells(occ, row, col, item.w, item.h)
        return row to col
    }

    // 被拖元素的落点优先：落点代表用户意图，先钉住，避免别的 pin 占掉拖拽块里的一格导致它闪现跳位。
    if (pinFirstId != null) {
        val index = normalized.indexOfFirst { itemKey(it) == pinFirstId }
        if (index >= 0) {
            val item = normalized[index]
            if (item.slot >= 0) {
                tryPin(item, item.slot / SLOT_BASE, item.slot % SLOT_BASE)?.let {
                    pins[index] = LauncherCell(item, it.first, it.second)
                }
            }
        }
    }

    // 其余带指定格的条目；冲突时回退到自动排布，越界值先夹取再判冲突。
    for (index in normalized.indices) {
        if (pins[index] != null) continue
        val item = normalized[index]
        if (item.slot < 0) continue
        tryPin(item, item.slot / SLOT_BASE, item.slot % SLOT_BASE)?.let {
            pins[index] = LauncherCell(item, it.first, it.second)
        }
    }

    val cells = ArrayList<LauncherCell>(normalized.size)
    normalized.forEachIndexed { index, item ->
        pins[index]?.let { cells += it; return@forEachIndexed }
        // 回退位：有原槽（拖拽 / 已落盘布局）的元素优先回到原槽附近的空位；
        // 全新、无槽位的元素按列表顺序行优先补满。避免被挤元素被 (0,0) 首格吸走。
        val homeRow = if (item.slot >= 0) item.slot / SLOT_BASE else 0
        val homeCol = if (item.slot >= 0) item.slot % SLOT_BASE else 0
        val pos = if (item.slot >= 0)
            nearestFree(occ, homeRow, homeCol, item.w, item.h, columns, rowCap)
        else
            firstFree(occ, item.w, item.h, columns, rowCap)
        if (pos != null) {
            markCells(occ, pos.first, pos.second, item.w, item.h)
            cells += LauncherCell(item, pos.first, pos.second)
            return@forEachIndexed
        }
        // 极端兜底：续行上限仍装不下（脏数据保护）时放到最后续行首列，不与其它条目争主格。
        cells += LauncherCell(item, rowCap - 1, 0)
    }
    return cells
}

fun maxRow(cells: List<LauncherCell>): Int =
    cells.maxOfOrNull { it.row + it.item.h - 1 } ?: 0

/**
 * 横屏 / 平板桌面重排：竖屏保存的 slot 只有 4 列，横屏列数变多后直接沿用会把元素钉在左半边、
 * 右侧大片留空，还会因行数变少溢到 dock 下方。这里按原布局的阅读顺序（行优先）清空旧槽位，
 * 再用当前窗口的列数重新 first-fit 排进整屏，只影响当前窗口显示，不改写存储。
 */
fun landscapePacked(
    items: List<LauncherItem>,
    columns: Int,
    rows: Int,
): List<LauncherItem> {
    if (items.isEmpty() || columns <= 0) return items
    val ordered = items.withIndex()
        .sortedWith(
            compareBy(
                { if (it.value.slot >= 0) it.value.slot / SLOT_BASE else Int.MAX_VALUE },
                { if (it.value.slot >= 0) it.value.slot % SLOT_BASE else Int.MAX_VALUE },
                { it.index },
            ),
        )
        .map { it.value }
    return packItemsForViewport(ordered, columns, rows)
}

/** 按给定顺序清空槽位、用目标列数重新排布并写回计算出的 slot。 */
fun packItemsForViewport(
    items: List<LauncherItem>,
    columns: Int,
    rows: Int,
): List<LauncherItem> {
    if (items.isEmpty() || columns <= 0) return items
    val cells = placeCells(items.map { it.copy(slot = -1) }, columns, rows)
    return cells
        .sortedWith(compareBy({ it.row }, { it.col }))
        .map { it.item.copy(slot = it.row * SLOT_BASE + it.col) }
}

/**
 * 严格按一页容量打包：先钉住已落位且放得下的条目（保留用户摆位），其余行优先 first-fit
 * 找空位；放不下的条目原样进入溢出表交给下一页承接 —— 不缩小卡片、不堆叠重叠，也不把
 * 已有槽位的条目按列表顺序冲到 (0,0)。
 */
fun packPage(
    items: List<LauncherItem>,
    columns: Int,
    rows: Int,
): Pair<List<LauncherCell>, List<LauncherItem>> {
    val occ = HashSet<Long>()
    val normalized = items
        .distinctBy(::itemKey)
        .map { it.copy(w = it.w.coerceIn(1, columns), h = it.h.coerceIn(1, 5)) }
    val cells = ArrayList<LauncherCell>()
    val overflow = ArrayList<LauncherItem>()
    val placed = HashSet<String>()

    // 1. 优先保留已落位条目：槽位越界先夹取（不丢钉位），只有真冲突才进入下面的自动补满。
    for (item in normalized) {
        if (item.slot < 0) continue
        if (item.h > rows || item.w > columns) continue
        val row = (item.slot / SLOT_BASE).coerceIn(0, rows - item.h)
        val col = (item.slot % SLOT_BASE).coerceIn(0, columns - item.w)
        if (!blockFits(occ, row, col, item.w, item.h, columns)) continue
        markCells(occ, row, col, item.w, item.h)
        cells += LauncherCell(item, row, col)
        placed += itemKey(item)
    }

    // 2. 其余条目行优先补满本页；一页放不下的整体进溢出表，拆到后续页承接。
    for (item in normalized) {
        if (placed.contains(itemKey(item))) continue
        var done = false
        outer@ for (r in 0 until rows) {
            for (c in 0 until columns) {
                if (blockFits(occ, r, c, item.w, item.h, columns)) {
                    markCells(occ, r, c, item.w, item.h)
                    cells += LauncherCell(item, r, c)
                    placed += itemKey(item)
                    done = true
                    break@outer
                }
            }
        }
        if (!done) overflow += item
    }
    return cells to overflow
}

/** 首次进入（无布局）时先铺功能入口，再按区域 → 名称补充设备实体。 */
fun defaultItems(entities: Map<String, DisplayEntity>, limit: Int = 24): List<LauncherItem> {
    val apps = APP_ENTRIES.filterNot { it.quick }.map { LauncherItem(kind = "app", appId = it.appId) }
    // 默认铺一张全宽时钟小组件（顶部），替代原固定头部卡片
    val clock = presetItem("clock")?.let { LauncherItem(kind = "preset", presetId = it.presetId, w = it.w, h = it.h) }
    val icons = entities.values
        .filter { LAUNCHER_DOMAINS.contains(it.domain) }
        .sortedWith(compareBy({ it.area.orEmpty().lowercase() }, { displayName(it).lowercase() }))
        .take((limit - apps.size - 1).coerceAtLeast(0))
        .map { LauncherItem(kind = "icon", entityId = it.entityId) }
    return (apps + listOfNotNull(clock)) + icons
}
