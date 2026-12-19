package cn.stickykee.nativeapp.common.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** HA 日历目录项。 */
@Serializable
data class CalendarEntry(
    val entityId: String = "",
    val name: String = "",
)

/** HA 日历事件；日期/时间保留服务端归一化后的展示字段。 */
@Serializable
data class CalendarEvent(
    val id: String = "",
    val calendarId: String = "",
    val calendar: String = "",
    val title: String = "",
    val description: String = "",
    val location: String = "",
    val start: String = "",
    val end: String = "",
    val allDay: Boolean = false,
    val startDate: String = "",
    val startTime: String = "",
    val endDate: String = "",
    val endTime: String = "",
    val source: String = "ha",
)

/**
 * 日历事件 API（对齐 server `/instances/{id}/calendars` 与 `/calendar/events`）。
 * 服务端代理读取 HA REST；客户端不直接暴露 HA 地址或 token。
 */
class CalendarApi(
    private val api: ApiClient,
    private val instanceId: Long,
) {
    private val base = "instances/$instanceId"

    suspend fun listCalendars(): List<CalendarEntry> {
        val root = api.getJson("$base/calendars") as? JsonArray ?: return emptyList()
        return root.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            CalendarEntry(
                entityId = o["entity_id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                name = o["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            ).takeIf { it.entityId.isNotBlank() }
        }
    }

    suspend fun events(start: String? = null, end: String? = null, entity: String? = null): List<CalendarEvent> {
        val params = buildMap<String, String?> {
            if (!start.isNullOrBlank()) put("start", start)
            if (!end.isNullOrBlank()) put("end", end)
            if (!entity.isNullOrBlank()) put("entity", entity)
        }
        val root = api.getJson("$base/calendar/events", params) as? JsonArray ?: return emptyList()
        return root.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            CalendarEvent(
                id = o["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                calendarId = o["calendar_id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                calendar = o["calendar"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                title = o["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                description = o["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                location = o["location"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                start = o["start"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                end = o["end"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                allDay = o["all_day"]?.jsonPrimitive?.contentOrNull == "true",
                startDate = o["start_date"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                startTime = o["start_time"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                endDate = o["end_date"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                endTime = o["end_time"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                source = o["source"]?.jsonPrimitive?.contentOrNull ?: "ha",
            ).takeIf { it.title.isNotBlank() }
        }
    }
}
