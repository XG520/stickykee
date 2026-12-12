package cn.stickykee.nativeapp.common.util

/**
 * 每日库存提醒的触发时刻计算（纯函数）：给定当前时刻与本地时区偏移，
 * 算出「今天该时刻」或「明天同一时刻」的 epoch 毫秒——今天的时间已过则顺延到次日。
 */
object StockReminderSchedule {

    /** "HH:mm" → 当天内的分钟数；格式不符返回 null。 */
    fun parseTimeMinutes(text: String): Int? {
        val m = TIME_PATTERN.matchAt(text.trim(), 0) ?: return null
        val hour = m.groupValues[1].toInt()
        val minute = m.groupValues[2].toInt()
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour * 60 + minute
    }

    /** 下一次触发时刻（epoch 毫秒）。offsetMinutes 为本地时区相对 UTC 的分钟数。 */
    fun nextTriggerMillis(nowMillis: Long, offsetMinutes: Int, timeMinutes: Int): Long {
        val dayMillis = 86_400_000L
        val localNow = nowMillis + offsetMinutes * 60_000L
        val localDayStart = floorDiv(localNow, dayMillis) * dayMillis
        var targetLocal = localDayStart + timeMinutes * 60_000L
        if (targetLocal <= localNow) targetLocal += dayMillis
        return targetLocal - offsetMinutes * 60_000L
    }

    private fun floorDiv(value: Long, divisor: Long): Long {
        val q = value / divisor
        return if (value % divisor != 0L && (value < 0L) != (divisor < 0L)) q - 1 else q
    }

    private val TIME_PATTERN = Regex("""^(\d{1,2}):(\d{2})$""")
}
