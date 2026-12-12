package cn.stickykee.nativeapp.ui.floorplan

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Balcony
import androidx.compose.material.icons.rounded.Bathtub
import androidx.compose.material.icons.rounded.Bed
import androidx.compose.material.icons.rounded.Chair
import androidx.compose.material.icons.rounded.Countertops
import androidx.compose.material.icons.rounded.Curtains
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Hvac
import androidx.compose.material.icons.rounded.Kitchen
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MeetingRoom
import androidx.compose.material.icons.rounded.Power
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.TableRestaurant
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.ui.graphics.vector.ImageVector
import cn.stickykee.nativeapp.common.api.ApiException
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.DomainOf
import cn.stickykee.nativeapp.common.model.FloorplanDomains
import cn.stickykee.nativeapp.common.model.FpDevice
import cn.stickykee.nativeapp.common.model.FpRoom
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonObject

/**
 * 浮标 / 面板消费的设备运行时状态：`floorplan_doc.devices` 的落点 + 实体实时状态。
 * 状态推导对齐 HA 语义：`on/off`、`brightness`（0~255）、`current_position`、
 * `temperature`、`current_temperature`、`percentage`、`hvac_mode`。
 */
data class FpDeviceState(
    val doc: FpDevice,
    val entityId: String,
    val domain: String,
    val name: String,
    val roomName: String?,
    val on: Boolean,
    val available: Boolean,
    val brightness: Int, // 0~100
    val colorTemp: Int, // K
    val temperature: Float, // 目标温度
    val currentTemp: Float,
    val position: Int, // 窗帘开合 0~100
    val speed: Int, // 风扇档位 1~3
    val power: Float?, // 功率 W
    val mode: String, // 空调模式 cool / heat / fan / dry
    val updatedAt: String,
) {

    val controllable: Boolean get() = FloorplanDomains.isControllable(domain)

    /** 浮标数值胶囊文案（与原型 devLabel 一致）。 */
    val badge: String
        get() = when (domain) {
            "light" -> if (on) "$brightness%" else "关"
            "climate" -> if (on) "${temperature.toInt()}°" else "关"
            "cover" -> if (on || position > 0) "$position%" else "关"
            "switch", "plug" -> if (on) "${(power ?: 0f).toInt()}W" else "关"
            "fan" -> if (on) "$speed 档" else "关"
            "media_player" -> if (on) "播放中" else "待机"
            "sensor", "binary_sensor" -> if (on) "有活动" else "静止"
            else -> if (on) "开" else "关"
        }

    val stateText: String
        get() = when {
            !available -> "设备离线"
            domain == "sensor" || domain == "binary_sensor" -> badge
            on -> "已开启"
            else -> "已关闭"
        }

    /** 面板副标题：`客厅 · 灯光 · 已开启`。 */
    val subtitle: String
        get() = listOfNotNull(roomName, FloorplanDomains.label(domain), stateText).joinToString(" · ")
}

/** doc.devices + 实体表 → 运行时设备列表（保持文档顺序）。 */
object FloorplanDevices {

    fun resolve(
        devices: List<FpDevice>,
        rooms: List<FpRoom>,
        states: Map<String, DisplayEntity>,
    ): List<FpDeviceState> {
        val roomNames = rooms.associate { it.id to it.name }
        return devices.map { d ->
            val entity = states[d.entityId]
            val domain = entity?.domain?.takeIf { it.isNotBlank() } ?: DomainOf(d.entityId)
            val attrs = entity?.attributes?.let { el -> runCatching { el.jsonObject }.getOrNull() }
            val stateStr = entity?.state ?: "unavailable"
            val available = stateStr != "unavailable" && stateStr != "unknown"
            val brightnessRaw = attrs?.num("brightness") ?: 0f
            val pctRaw = attrs?.num("percentage")
            FpDeviceState(
                doc = d,
                entityId = d.entityId,
                domain = domain,
                name = entity?.friendlyName?.takeIf { it.isNotBlank() } ?: d.name,
                roomName = d.roomId?.let { roomNames[it] },
                on = FloorplanDomains.isActive(domain, stateStr),
                available = available,
                brightness = if (brightnessRaw > 0f) (brightnessRaw / 255f * 100f).toInt().coerceIn(0, 100) else 0,
                colorTemp = (attrs?.num("color_temp_kelvin") ?: attrs?.num("color_temp") ?: 3000f).toInt(),
                temperature = attrs?.num("temperature") ?: 26f,
                currentTemp = attrs?.num("current_temperature") ?: 0f,
                position = (attrs?.num("current_position") ?: pctRaw ?: 0f).toInt().coerceIn(0, 100),
                speed = speedOf(pctRaw, attrs?.num("step")),
                power = attrs?.num("power") ?: attrs?.num("current_power_w"),
                mode = attrs?.str("hvac_mode") ?: attrs?.str("mode") ?: "cool",
                updatedAt = entity?.lastUpdated.orEmpty(),
            )
        }
    }

    private fun speedOf(percentage: Float?, step: Float?): Int {
        val p = percentage ?: return 1
        if (step != null && step > 0f) return (p / step).toInt().coerceIn(1, 3)
        return when {
            p <= 40f -> 1
            p <= 70f -> 2
            else -> 3
        }
    }

    /** 房间开启统计：`开 N / 共 M`。 */
    fun roomStats(devices: List<FpDeviceState>, roomId: String): Pair<Int, Int> {
        val list = devices.filter { it.doc.roomId == roomId }
        return list.count { it.on } to list.size
    }
}

/** 域 / 房间图标（浮标、房间卡、面板共用一套 Material Rounded）。 */
object FpIcons {

    fun domain(domain: String): ImageVector = when (domain) {
        "light" -> Icons.Rounded.Lightbulb
        "climate" -> Icons.Rounded.AcUnit
        "cover" -> Icons.Rounded.Curtains
        "media_player" -> Icons.Rounded.Tv
        "switch", "plug" -> Icons.Rounded.Power
        "fan" -> Icons.Rounded.Air
        "lock" -> Icons.Rounded.Lock
        "sensor", "binary_sensor" -> Icons.Rounded.Sensors
        else -> Icons.Rounded.Hvac
    }

    fun room(name: String): ImageVector = when {
        name.contains("厨") -> Icons.Rounded.Kitchen
        name.contains("餐") -> Icons.Rounded.TableRestaurant
        name.contains("卧") -> Icons.Rounded.Bed
        name.contains("客") -> Icons.Rounded.Chair
        name.contains("卫") || name.contains("浴") -> Icons.Rounded.Bathtub
        name.contains("阳") -> Icons.Rounded.Balcony
        name.contains("书") || name.contains("工作") -> Icons.Rounded.MeetingRoom
        name.contains("台") -> Icons.Rounded.Countertops
        name.contains("餐") -> Icons.Rounded.Restaurant
        else -> Icons.Rounded.Home
    }
}

/**
 * 设备控制：先乐观预写（浮标立即变色），再 `POST /services`；失败解除预写并抛给页面提示。
 * 与 Web 端「点击即反馈、失败回滚」一致。
 */
class FloorplanControl(private val api: EntityApi) {

    suspend fun toggle(store: EntityStateStore, d: FpDeviceState) {
        if (!d.controllable) throw IllegalStateException("该设备只读")
        val target = !d.on
        store.applyOptimistic(d.entityId, if (target) "on" else "off")
        val service = when (d.domain) {
            "light", "climate", "fan", "media_player" -> if (target) "turn_on" else "turn_off"
            "cover" -> if (target) "open_cover" else "close_cover"
            "lock" -> if (target) "unlock" else "lock"
            else -> "toggle"
        }
        call(store, d, service, emptyMap())
    }

    suspend fun setBrightness(store: EntityStateStore, d: FpDeviceState, pct: Int) {
        store.applyOptimistic(d.entityId, "on")
        call(store, d, "turn_on", mapOf("brightness_pct" to JsonPrimitive(pct.coerceIn(1, 100))))
    }

    suspend fun setColorTemp(store: EntityStateStore, d: FpDeviceState, kelvin: Int) {
        store.applyOptimistic(d.entityId, "on")
        call(store, d, "turn_on", mapOf("color_temp_kelvin" to JsonPrimitive(kelvin)))
    }

    suspend fun setTemperature(store: EntityStateStore, d: FpDeviceState, celsius: Float) {
        store.applyOptimistic(d.entityId, "on")
        call(store, d, "set_temperature", mapOf("temperature" to JsonPrimitive(celsius)))
    }

    suspend fun setHvacMode(store: EntityStateStore, d: FpDeviceState, mode: String) {
        store.applyOptimistic(d.entityId, "on")
        call(store, d, "set_hvac_mode", mapOf("hvac_mode" to JsonPrimitive(mode)))
    }

    suspend fun setCoverPosition(store: EntityStateStore, d: FpDeviceState, pos: Int) {
        val p = pos.coerceIn(0, 100)
        store.applyOptimistic(d.entityId, if (p > 0) "open" else "closed")
        call(store, d, "set_cover_position", mapOf("position" to JsonPrimitive(p)))
    }

    suspend fun setFanSpeed(store: EntityStateStore, d: FpDeviceState, step: Int) {
        val s = step.coerceIn(1, 3)
        store.applyOptimistic(d.entityId, "on")
        call(store, d, "set_percentage", mapOf("percentage" to JsonPrimitive(s * 33)))
    }

    private suspend fun call(
        store: EntityStateStore,
        d: FpDeviceState,
        service: String,
        data: Map<String, JsonElement>,
    ) {
        try {
            api.callService(d.domain, service, d.entityId, data)
        } catch (e: CancellationException) {
            store.dropOptimistic(d.entityId)
            throw e
        } catch (e: Throwable) {
            store.dropOptimistic(d.entityId)
            throw e
        }
    }
}

// ---------- JSON 读取 ----------

private fun kotlinx.serialization.json.JsonObject.num(key: String): Float? {
    val p = this[key] as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    return p.floatOrNull
}

private fun kotlinx.serialization.json.JsonObject.str(key: String): String? {
    val p = this[key] as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    return p.content.takeIf { it.isNotBlank() }
}

/** 控制失败文案（不吞错，页面用 snackbar 展示）。 */
fun floorplanErrorText(e: Throwable): String = when (e) {
    is ApiException.Unauthorized -> "登录已失效，请重新登录"
    else -> e.message?.takeIf { it.isNotBlank() } ?: "操作失败，请稍后重试"
}
