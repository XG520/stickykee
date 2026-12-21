package cn.stickykee.nativeapp.common.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * 传感器端点。GET /sensors/definitions 返回后端定义的传感器清单（key/label/desc/icon）；
 * 逐设备开关与上报间隔存于 prefs `sensor_config`，JSON 结构：
 * `{"<deviceId>": {"_interval": "60", "<sensorKey>": "true", ...}, ...}`（与 Web 端逐字段一致）。
 */
class SensorApi(private val api: ApiClient) {

    /** 一条传感器定义（icon 为 mdi:xxx 名称，原生端按 key 映射 material 图标）。 */
    data class Def(
        val key: String,
        val label: String,
        val desc: String,
        val icon: String,
        val virtual: Boolean = false,
    )

    suspend fun definitions(): List<Def> {
        val arr = api.getJson("sensors/definitions").jsonArray
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val k = o.str("key") ?: return@mapNotNull null
            Def(
                key = k,
                label = o.str("label") ?: k,
                desc = o.str("desc").orEmpty(),
                icon = o.str("icon").orEmpty(),
                virtual = o["virtual"]?.let { it is kotlinx.serialization.json.JsonPrimitive && it.contentOrNull == "true" } == true,
            )
        }
    }

    /** 读当前全量 sensor_config：设备 id → 配置键值（全部字符串化）。 */
    suspend fun loadAll(): MutableMap<String, MutableMap<String, String>> {
        val raw = (api.getJson("prefs") as? JsonObject)
            ?.get(PrefsApi.Keys.SENSOR_CONFIG) as? JsonPrimitive
        val text = raw?.contentOrNull.orEmpty()
        if (text.isBlank()) return mutableMapOf()
        val out = mutableMapOf<String, MutableMap<String, String>>()
        runCatching {
            val obj = Json.parseToJsonElement(text).jsonObject
            for ((dev, v) in obj) {
                val devObj = v as? JsonObject ?: continue
                val devMap = mutableMapOf<String, String>()
                for ((k, v2) in devObj) {
                    devMap[k] = (v2 as? JsonPrimitive)?.contentOrNull.orEmpty()
                }
                out[dev] = devMap
            }
        }
        return out
    }

    /** 读-改-写 sensor_config：[block] 修改全量映射后整体写回 prefs。
     *  服务端要求 sensor_config 的值是**字符串化的 JSON**（Web 端 JSON.stringify 后提交），
     *  提交对象会被判 bad_request。字符串化前把开关转回原生 JSON 布尔、_interval 转数字
     *  ——Web 端用 `!!mine[key]` 判断开关且直接写布尔，写字符串会让 Web 把 "false" 误判为开启。 */
    suspend fun update(block: (MutableMap<String, MutableMap<String, String>>) -> Unit) {
        val all = loadAll()
        block(all)
        val configJson = JsonObject(
            all.mapValues { (_, dev) -> JsonObject(dev.mapValues { (k, v) ->
                when {
                    k == "_interval" -> JsonPrimitive(v.toIntOrNull() ?: 60)
                    v == "true" -> JsonPrimitive(true)
                    v == "false" -> JsonPrimitive(false)
                    else -> JsonPrimitive(v)
                }
            }) },
        )
        PrefsApi(api).put(
            PrefsApi.Keys.SENSOR_CONFIG to Json.encodeToString(
                kotlinx.serialization.json.JsonElement.serializer(),
                configJson,
            ),
        )
    }

    /**
     * 上报本机传感器数据（POST /instances/{id}/sensors/report）。
     * 设备与传感器实体由服务端经 HA mobile_app 协议注册：设备用 [deviceName]，
     * 实体名取服务端 SENSOR_DEFS 的中文 Name；只上传本次采集到的 key。
     */
    suspend fun report(
        instanceId: Long,
        deviceId: String,
        deviceName: String,
        manufacturer: String,
        model: String,
        osName: String,
        osVersion: String,
        sensors: Map<String, JsonElement>,
        bandDeviceId: String = "",
        bandDeviceName: String = "",
        bandModel: String = "",
        bandOnly: Boolean = false,
    ) {
        api.postUnit(
            "instances/$instanceId/sensors/report",
            buildJsonObject {
                put("device_id", deviceId)
                put("device_name", deviceName)
                put("manufacturer", manufacturer)
                put("model", model)
                put("os_name", osName)
                put("os_version", osVersion)
                put("sensors", JsonObject(sensors))
                if (bandDeviceId.isNotBlank()) {
                    put("band_device_id", bandDeviceId)
                    put("band_device_name", bandDeviceName)
                    put("band_model", bandModel)
                    put("band_only", bandOnly)
                }
            },
        )
    }

    /**
     * 手环原始数据 + 处理后指标批量上报（POST /instances/{id}/band/records）。
     * 服务端先事务落库（按 record_id 幂等），再自动完成 HA 手环设备注册与状态同步。
     */
    suspend fun reportBandRecords(
        instanceId: Long,
        bandDeviceId: String,
        bandDeviceName: String,
        bandModel: String,
        manufacturer: String,
        osVersion: String,
        trigger: String,
        records: JsonArray,
    ) {
        api.postUnit(
            "instances/$instanceId/band/records",
            buildJsonObject {
                put("band_device_id", bandDeviceId)
                put("band_device_name", bandDeviceName)
                put("band_model", bandModel)
                put("manufacturer", manufacturer)
                put("os_version", osVersion)
                put("trigger", trigger)
                put("records", records)
            },
        )
    }

    /**
     * device_tracker 位置推送（POST /instances/{id}/location）。
     * device_tracker 不在 SENSOR_DEFS 中，只能走这个位置端点让 HA 按 zone 计算在家/离家；
     * payload 与 Web 端 / 旧安卓壳一致（device_id/lat/lng/accuracy），不传 location_name。
     */
    suspend fun pushTracker(instanceId: Long, deviceId: String, lat: Double, lng: Double, accuracy: Double) {
        api.postUnit(
            "instances/$instanceId/location",
            buildJsonObject {
                put("device_id", deviceId)
                put("lat", lat)
                put("lng", lng)
                put("accuracy", accuracy)
            },
        )
    }

    private fun JsonObject.str(k: String): String? =
        (this[k] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.contentOrNull
}
