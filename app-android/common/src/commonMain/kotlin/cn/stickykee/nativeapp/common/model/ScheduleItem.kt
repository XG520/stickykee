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
) {
    val kindText: String
        get() = when (kind) {
            "work" -> "工作"
            "off" -> "休假"
            else -> "其他"
        }

    val timeText: String
        get() = when {
            start.isBlank() -> ""
            end.isBlank() -> start
            else -> "$start-$end"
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
            parse(raw).filter { it.date == day }.sortedWith(compareBy({ it.start }, { it.title }))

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
                kind = kind.trim().ifBlank { "other" },
            )
        }
    }
}
