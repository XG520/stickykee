package cn.stickykee.nativeapp.common.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 创建/同步到 HA 的日程内容。 */
@Serializable
data class CalendarEventInput(
    @SerialName("calendar_id") val calendarId: String? = null,
    @SerialName("client_ref") val clientRef: String,
    val title: String,
    val description: String = "",
    val location: String = "",
    @SerialName("start_date") val startDate: String,
    @SerialName("start_time") val startTime: String = "",
    @SerialName("end_date") val endDate: String = "",
    @SerialName("end_time") val endTime: String = "",
    @SerialName("all_day") val allDay: Boolean = false,
)

/** HA 日历目录项。 */
@Serializable
data class CalendarEntry(
    val entityId: String = "",
    val name: String = "",
    val category: String = "user",
    val canCreate: Boolean = false,
    val canDelete: Boolean = false,
    val canUpdate: Boolean = false,
)

/** HA 日历事件；日期/时间保留服务端归一化后的展示字段。 */
@Serializable
data class CalendarEvent(
    val id: String = "",
    @SerialName("calendar_id") val calendarId: String = "",
    val calendar: String = "",
    val title: String = "",
    val description: String = "",
    val location: String = "",
    val start: String = "",
    val end: String = "",
    @SerialName("all_day") val allDay: Boolean = false,
    @SerialName("start_date") val startDate: String = "",
    @SerialName("start_time") val startTime: String = "",
    @SerialName("end_date") val endDate: String = "",
    @SerialName("end_time") val endTime: String = "",
    @SerialName("local_ref") val localRef: String = "",
    val category: String = "user",
    @SerialName("can_delete") val canDelete: Boolean = false,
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
                category = o["category"]?.jsonPrimitive?.contentOrNull ?: "user",
                canCreate = o["can_create"]?.jsonPrimitive?.contentOrNull == "true",
                canDelete = o["can_delete"]?.jsonPrimitive?.contentOrNull == "true",
                canUpdate = o["can_update"]?.jsonPrimitive?.contentOrNull == "true",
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
                localRef = o["local_ref"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                category = o["category"]?.jsonPrimitive?.contentOrNull ?: "user",
                canDelete = o["can_delete"]?.jsonPrimitive?.contentOrNull == "true",
                source = o["source"]?.jsonPrimitive?.contentOrNull ?: "ha",
            ).takeIf { it.title.isNotBlank() }
        }
    }

    /** 在 HA 中创建事件；服务端会写入本地稳定引用并回查 UID。 */
    suspend fun createEvent(input: CalendarEventInput): CalendarEvent =
        api.post("$base/calendar/events", input)

    /** 删除 HA 事件；已有 UID 时直接删除，否则按本地引用和日期回查。 */
    suspend fun deleteEvent(
        calendarId: String,
        eventId: String = "",
        localRef: String = "",
        date: String = "",
    ) {
        api.delete<kotlinx.serialization.json.JsonElement>(
            "$base/calendar/events",
            buildMap {
                put("entity", calendarId)
                if (eventId.isNotBlank()) put("uid", eventId)
                if (localRef.isNotBlank()) put("local_ref", localRef)
                if (date.isNotBlank()) put("date", date)
            },
        )
    }
}
