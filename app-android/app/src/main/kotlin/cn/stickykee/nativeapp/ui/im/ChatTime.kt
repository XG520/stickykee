package cn.stickykee.nativeapp.ui.im

import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * 微信风格的时间格式化（纯 JVM 逻辑，便于单测）。
 *
 * 服务端 `created_at` 为 RFC3339，例如 `2026-12-11T12:13:10Z`
 * 或 `2026-12-11T20:13:10+08:00`。解析失败时退化为取字符串里的 HH:mm，
 * 绝不因单条脏数据抛异常导致聊天页崩溃。
 */
object ChatTime {

    private val hhmm = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)

    /** 宽松解析：优先带偏移的 RFC3339，其次 ISO_INSTANT，全部失败返回 null。 */
    fun parse(iso: String): Instant? = runCatching {
        OffsetDateTime.parse(iso).toInstant()
    }.recoverCatching {
        Instant.parse(iso)
    }.getOrNull()

    private fun fallbackClock(iso: String): String {
        val i = iso.indexOf('T')
        return if (i >= 0 && iso.length >= i + 6) iso.substring(i + 1, i + 6) else iso.takeLast(5)
    }

    fun date(iso: String, zone: ZoneId = ZoneId.systemDefault()): LocalDate? =
        parse(iso)?.atZone(zone)?.toLocalDate()

    /** 气泡 / 会话列表的时钟部分：HH:mm。 */
    fun clock(iso: String, zone: ZoneId = ZoneId.systemDefault()): String {
        val instant = parse(iso) ?: return fallbackClock(iso)
        return hhmm.format(instant.atZone(zone))
    }

    /** 会话列表右侧时间：今天 HH:mm / 昨天 / 同年 MM/dd / 跨年 yyyy/MM/dd。 */
    fun conversation(
        iso: String,
        now: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val d = date(iso, zone) ?: return fallbackClock(iso)
        return when {
            d == now -> clock(iso, zone)
            d == now.minusDays(1) -> "昨天"
            d.year == now.year -> String.format(Locale.CHINA, "%02d/%02d", d.monthValue, d.dayOfMonth)
            else -> String.format(Locale.CHINA, "%04d/%02d/%02d", d.year, d.monthValue, d.dayOfMonth)
        }
    }

    /** 聊天区时间分隔：今天 HH:mm / 昨天 HH:mm / M月d日 HH:mm / yyyy年M月d日 HH:mm。 */
    fun divider(
        iso: String,
        now: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val d = date(iso, zone) ?: return fallbackClock(iso)
        val c = clock(iso, zone)
        return when {
            d == now -> c
            d == now.minusDays(1) -> "昨天 $c"
            d.year == now.year -> "${d.monthValue}月${d.dayOfMonth}日 $c"
            else -> "${d.year}年${d.monthValue}月${d.dayOfMonth}日 $c"
        }
    }

    /** 与上一条相隔 >= 5 分钟时插入时间分隔；脏数据按「不插入」保守处理。 */
    fun needsDivider(prevIso: String?, curIso: String): Boolean {
        if (prevIso == null) return true
        val a = parse(prevIso) ?: return false
        val b = parse(curIso) ?: return false
        return abs(b.epochSecond - a.epochSecond) >= 300L
    }
}
