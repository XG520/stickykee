package cn.stickykee.weathertheme.theme

/**
 * 时间段：决定天空渐变、日月位置与星空强度。
 * 小时区间采用左闭右开：[startHour, endHour)；深夜跨零点（20:00–05:00）。
 */
enum class TimePeriod(val label: String, val startHour: Int, val endHourExclusive: Int) {
    DAWN("清晨", 5, 7),
    MORNING("上午", 7, 11),
    NOON("中午", 11, 14),
    AFTERNOON("下午", 14, 17),
    DUSK("傍晚", 17, 20),
    NIGHT("深夜", 20, 5);

    /** 是否为夜间（用月亮与星空代替太阳）。 */
    val isNight: Boolean get() = this == NIGHT || this == DAWN || this == DUSK

    companion object {
        fun fromHour(hour: Int): TimePeriod {
            val h = ((hour % 24) + 24) % 24
            return when (h) {
                in 5..6 -> DAWN
                in 7..10 -> MORNING
                in 11..13 -> NOON
                in 14..16 -> AFTERNOON
                in 17..19 -> DUSK
                else -> NIGHT
            }
        }
    }
}

/** 一天中某时刻在时段内的进度（0..1），用于日月沿弧线移动。 */
fun TimePeriod.progressAt(hour: Int, minute: Int): Float {
    val totalMinutes = ((hour % 24) + 24) % 24 * 60 + minute.coerceIn(0, 59)
    val startMinutes = startHour * 60
    val spanMinutes = ((endHourExclusive - startHour + 24) % 24).let { if (it == 0) 24 else it } * 60
    var offset = totalMinutes - startMinutes
    if (offset < 0) offset += 24 * 60
    return (offset.toFloat() / spanMinutes).coerceIn(0f, 1f)
}
