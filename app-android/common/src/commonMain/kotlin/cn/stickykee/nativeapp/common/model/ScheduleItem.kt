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
            )
        }
    }
}
