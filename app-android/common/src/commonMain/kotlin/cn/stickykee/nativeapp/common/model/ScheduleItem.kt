package cn.stickykee.nativeapp.common.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * 用户日程偏好（与 Web 端 `schedules` JSON 数组、服务端 holiday 传感器联动）。
 * 单条坏数据只跳过，不阻断页面既有账本/库存等数据源。
 */
@Serializable
data class ScheduleItem(
    val id: String = "",
    val date: String = "",
    val start: String = "",
    val end: String = "",
    val title: String = "",
    val note: String = "",
    val kind: String = "other",
    val repeat: String = "once",
    /** ha 表示来自 HA 日历事件，本地只读展示；缺省为本地账号日程。 */
    val source: String = "local",
    /** HA 日历事件所属日历名称。 */
    val calendar: String = "",
    /** HA 日历实体 ID，例如 calendar.personal。 */
    val calendarId: String = "",
    /** HA 原始事件 ID，用于去重与删除。 */
    val externalId: String = "",
    /** HA 原始描述/地点，详情弹层使用；本地日程仍使用 note。 */
    val description: String = "",
    /** user/birthday/holiday/almanac，用于折叠订阅型日历噪声。 */
    val category: String = "user",
    /** HA 服务端根据 supported_features 判断该事件是否可删除。 */
    val haDeletable: Boolean = false,
) {
    val canonicalKind: String
        get() = normalizeKind(kind)

    val canonicalRepeat: String
        get() = normalizeRepeat(repeat)

    val kindText: String
        get() = when (canonicalKind) {
            "work" -> "工作"
            "off" -> "休假"
            "anniversary" -> "纪念日"
            "birthday" -> "生日"
            "festival" -> "节日"
            "special" -> "特殊"
            else -> "其他"
        }

    val repeatText: String
        get() = if (canonicalRepeat == "yearly") "每年" else "一次"

    val timeText: String
        get() = when {
            start.isBlank() -> ""
            end.isBlank() -> start
            else -> "$start-$end"
        }

    val isHaEvent: Boolean get() = source == "ha"

    val isInformationalCalendar: Boolean
        get() = isHaEvent && (category == "holiday" || category == "almanac")

    val canDeleteFromHa: Boolean
        get() = isHaEvent && calendarId.isNotBlank() && externalId.isNotBlank() &&
            (haDeletable || category == "user")

    val sourceText: String
        get() = when {
            !isHaEvent -> "本地"
            category == "holiday" -> "HA节假日"
            category == "almanac" -> "HA黄历"
            category == "birthday" -> "HA生日"
            else -> "HA日历"
        }

    fun matchesDay(day: String): Boolean {
        if (date == day) return true
        return canonicalRepeat == "yearly" && date.length >= 10 && day.length >= 10 &&
            date.substring(5) == day.substring(5)
    }

    fun isUpcoming(day: String): Boolean {
        if (canonicalRepeat == "yearly") return true
        return date >= day
    }

    companion object {
        private val dateRegex = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        private val timeRegex = Regex("^\\d{2}:\\d{2}$")

        fun parse(raw: String?): List<ScheduleItem> {
            val text = raw?.trim().orEmpty()
            if (text.isEmpty()) return emptyList()
            return runCatching { stickyJson.decodeFromString(ListSerializer(ScheduleItem.serializer()), text) }
                .getOrNull()
                .orEmpty()
                .mapNotNull { it.normalize() }
                .filter { it.date.isNotBlank() && it.title.isNotBlank() }
        }

        fun parseToday(raw: String?, day: String): List<ScheduleItem> =
            parse(raw).filter { it.matchesDay(day) }.sortedWith(compareBy({ it.start }, { it.title }))

        /** 用户日程事件；旧版本误写入 schedules 的 HA 订阅日历事件不进入日程 UI。 */
        fun parseUserEvents(raw: String?): List<ScheduleItem> =
            parse(raw).filterNot { it.isHaEvent }

        fun parseTodayUserEvents(raw: String?, day: String): List<ScheduleItem> =
            parseUserEvents(raw).filter { it.matchesDay(day) }
                .sortedWith(compareBy({ it.start }, { it.title }))

        /** 把 HA 日历事件转成日程展示项；非法日期/标题在调用侧过滤。 */
        fun fromHaEvent(
            eventId: String,
            calendarId: String,
            calendar: String,
            title: String,
            description: String,
            location: String,
            startDate: String,
            startTime: String,
            endDate: String,
            endTime: String,
            allDay: Boolean,
            category: String = "user",
            haDeletable: Boolean = false,
        ): ScheduleItem {
            val effectiveCategory = category.takeIf { it in listOf("birthday", "holiday", "almanac", "user") }
                ?: inferHaCategory(calendarId, calendar)
            val note = listOf(calendar, location, description).filter { it.isNotBlank() }.joinToString(" · ")
            return ScheduleItem(
                id = "ha-${calendarId}-$eventId",
                date = startDate,
                start = startTime,
                end = endTime,
                title = title,
                note = note,
                kind = "other",
                repeat = "once",
                source = "ha",
                calendar = calendar,
                calendarId = calendarId,
                externalId = eventId,
                description = listOf(location, description).filter { it.isNotBlank() }.joinToString("\n"),
                category = effectiveCategory,
                haDeletable = haDeletable,
            )
        }

        /** 判断 HA 拉取到的事件是否就是已保存在本地、并已同步的同一条日程。 */
        fun belongsToLocal(
            local: ScheduleItem,
            eventId: String,
            calendarId: String,
            localRef: String,
        ): Boolean {
            if (localRef.isNotBlank() && localRef == local.id) return true
            if (eventId.isNotBlank() && eventId == local.externalId) return true
            return calendarId.isNotBlank() &&
                calendarId == local.calendarId &&
                eventId.isNotBlank() &&
                eventId == local.externalId
        }

        fun inferHaCategory(calendarId: String, calendarName: String): String {
            val text = "$calendarId $calendarName".lowercase()
            fun containsAny(vararg keys: String): Boolean = keys.any { text.contains(it.lowercase()) }
            val entitySuffix = calendarId.removePrefix("calendar.")
            val holidayByText = containsAny("holiday", "festival", "jiejiari", "节假日", "法定假日", "放假安排")
            val holidayByEntity = entitySuffix == "zhong_guo" || calendarName.trim() == "中国"
            return when {
                containsAny("birthday", "anniversary", "生日", "纪念", "周年") -> "birthday"
                holidayByText || holidayByEntity -> "holiday"
                containsAny("almanac", "huangli", "nong_li", "nongli", "农历", "黄历", "历法", "干支") -> "almanac"
                else -> "user"
            }
        }

        fun isValidDate(value: String): Boolean = dateRegex.matches(value.trim())

        fun isValidTime(value: String): Boolean = value.isBlank() || timeRegex.matches(value.trim())

        fun normalizeKind(raw: String?): String = when (raw?.trim()?.lowercase().orEmpty()) {
            "work", "工作", "上班", "工作日", "出差" -> "work"
            "off", "休假", "休息", "请假", "调休" -> "off"
            "anniversary", "纪念日", "周年", "结婚纪念日" -> "anniversary"
            "birthday", "生日", "诞辰" -> "birthday"
            "festival", "节日", "假日" -> "festival"
            "special", "特殊", "特殊日子" -> "special"
            else -> "other"
        }

        fun normalizeRepeat(raw: String?): String = when (raw?.trim()?.lowercase().orEmpty()) {
            "yearly", "annual", "每年", "年", "周年" -> "yearly"
            else -> "once"
        }

        private fun ScheduleItem.normalize(): ScheduleItem? {
            val cleanTitle = title.trim()
            if (!dateRegex.matches(date.trim()) || cleanTitle.isEmpty()) return null
            return copy(
                id = id.trim().take(40),
                date = date.trim(),
                start = start.trim().takeIf { timeRegex.matches(it) }.orEmpty(),
                end = end.trim().takeIf { timeRegex.matches(it) }.orEmpty(),
                title = cleanTitle.take(80),
                note = note.trim().take(120),
                kind = normalizeKind(kind),
                repeat = normalizeRepeat(repeat),
                source = if (source == "ha") "ha" else "local",
                calendar = calendar.trim().take(120),
                calendarId = calendarId.trim().take(120),
                externalId = externalId.trim().take(256),
                description = description.trim().take(2000),
                category = category.trim().take(32).ifBlank { "user" },
                haDeletable = haDeletable,
            )
        }
    }
}
