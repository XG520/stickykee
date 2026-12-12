package cn.stickykee.nativeapp.common.api

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** 轨迹点：t 为毫秒时间戳，lat/lng 为 WGS-84 坐标。 */
data class TrackPoint(val t: Long, val lat: Double, val lng: Double)

/** 轨迹回放结果：from/to 为毫秒时间戳，可能缺失（缺失时取首/末点 t）。 */
data class TrackResult(
    val points: List<TrackPoint> = emptyList(),
    val from: Long? = null,
    val to: Long? = null,
)

/**
 * 移动轨迹 API（对齐 server `/instances/{id}/history/track`，与 Web 端 api.track 一致）。
 * 返回 points 按 t 升序、服务端已抽稀、WGS-84 坐标；显示前需转 GCJ-02。
 */
class TrackApi(
    private val api: ApiClient,
    private val instanceId: Long,
) {
    /**
     * 拉取指定实体的移动轨迹。
     * @param entity 实体 id（优先设备下的 sensor.*_suo_zai_wei_zhi / geocoded_location，
     *               兼容 device_tracker.xxx / person.xxx）
     * @param startSec 可选起始 unix 秒
     * @param endSec 可选结束 unix 秒
     */
    suspend fun track(entity: String, startSec: Long? = null, endSec: Long? = null): TrackResult {
        val params = buildMap<String, String?> {
            put("entity", entity)
            put("max_points", "1500")
            if (startSec != null) put("start", startSec.toString())
            if (endSec != null) put("end", endSec.toString())
        }
        val root = api.getJson("instances/$instanceId/history/track", params) as? JsonObject
            ?: return TrackResult()
        return parse(root)
    }

    private fun parse(obj: JsonObject): TrackResult {
        val arr = obj["points"]?.jsonArray ?: JsonArray(emptyList())
        val points = arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val t = o["t"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            val lat = o["lat"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val lng = o["lng"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            TrackPoint(t, lat, lng)
        }
        return TrackResult(
            points = points,
            from = obj["from"]?.jsonPrimitive?.longOrNull,
            to = obj["to"]?.jsonPrimitive?.longOrNull,
        )
    }
}
