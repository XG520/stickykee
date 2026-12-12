package cn.stickykee.nativeapp.common.util

/**
 * 库存到期分级（对齐 Web StockView.expiryView）：无日期 / 已过期 / ≤3 天 / ≤7 天 / 更远。
 * 纯函数、不依赖平台日期库，便于单测。
 */
object StockExpiry {

    enum class Level { None, Error, Accent, Muted }

    /** 距今天的天数；日期不可解析返回 null。todayEpochDay 为公历绝对天数。 */
    fun daysUntil(date: String, todayEpochDay: Long): Int? {
        val day = parseEpochDay(date) ?: return null
        return (day - todayEpochDay).toInt()
    }

    fun level(days: Int?): Level = when {
        days == null -> Level.None
        days <= 3 -> Level.Error
        days <= 7 -> Level.Accent
        else -> Level.Muted
    }

    /** 列表卡片用的短文案。 */
    fun shortText(days: Int?): String = when {
        days == null -> "无保质期"
        days < 0 -> "过期 ${-days} 天"
        days == 0 -> "今天到期"
        else -> "$days 天后到期"
    }

    /** 批次行用的完整文案：更远时退化为「MM-DD 到期」。 */
    fun fullText(date: String, days: Int?): String = when {
        days == null -> "无保质期"
        days < 0 -> "已过期 ${-days} 天"
        days == 0 -> "今天到期"
        days <= 3 -> "$days 天后到期"
        else -> "${monthDay(date)} 到期"
    }

    /** "2026-12-20" → "12-20"；不足 10 位时原样返回。 */
    fun monthDay(date: String): String {
        val s = date.trim()
        return if (s.length >= 10) s.substring(5, 10) else s
    }

    /** 公历日期 → 绝对天数（civil days 算法），可带时间后缀（只取前 10 位）。 */
    fun parseEpochDay(value: String): Long? {
        val m = DATE_PATTERN.matchAt(value.trim(), 0) ?: return null
        val year = m.groupValues[1].toLong()
        val month = m.groupValues[2].toLong()
        val day = m.groupValues[3].toLong()
        if (month !in 1..12 || day !in 1..31) return null
        val shiftedYear = if (month <= 2) year - 1 else year
        val era = (if (shiftedYear >= 0) shiftedYear else shiftedYear - 399) / 400
        val yearOfEra = shiftedYear - era * 400
        val dayOfYear = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
        val dayOfYearEra = yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
        return era * 146097 + dayOfYearEra - 719468
    }

    private val DATE_PATTERN = Regex("""^(\d{4})-(\d{2})-(\d{2})""")
}
