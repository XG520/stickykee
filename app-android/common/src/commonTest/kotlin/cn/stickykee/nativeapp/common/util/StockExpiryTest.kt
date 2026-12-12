package cn.stickykee.nativeapp.common.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 库存到期分级与每日提醒触发时刻的回归。
 */
class StockExpiryTest {

    @Test
    fun epochDayAnchorsToUnixEpochAndLeapYear() {
        assertEquals(0L, StockExpiry.parseEpochDay("1970-01-01"))
        assertEquals(19782L, StockExpiry.parseEpochDay("2024-02-29"))
        // 带时间后缀只取前 10 位
        assertEquals(19782L, StockExpiry.parseEpochDay("2024-02-29T08:00:00Z"))
        assertNull(StockExpiry.parseEpochDay("12-20"))
        assertNull(StockExpiry.parseEpochDay("2026-13-01"))
    }

    @Test
    fun daysUntilUsesInclusiveDayBoundary() {
        val today = StockExpiry.parseEpochDay("2026-12-12")!!
        assertEquals(0, StockExpiry.daysUntil("2026-12-12", today))
        assertEquals(1, StockExpiry.daysUntil("2026-12-13", today))
        assertEquals(-2, StockExpiry.daysUntil("2026-12-10", today))
        assertNull(StockExpiry.daysUntil("", today))
    }

    @Test
    fun levelMatchesWebThresholds() {
        assertEquals(StockExpiry.Level.None, StockExpiry.level(null))
        assertEquals(StockExpiry.Level.Error, StockExpiry.level(-1))
        assertEquals(StockExpiry.Level.Error, StockExpiry.level(3))
        assertEquals(StockExpiry.Level.Accent, StockExpiry.level(4))
        assertEquals(StockExpiry.Level.Accent, StockExpiry.level(7))
        assertEquals(StockExpiry.Level.Muted, StockExpiry.level(8))
    }

    @Test
    fun textsMatchWebExpiryView() {
        assertEquals("无保质期", StockExpiry.shortText(null))
        assertEquals("过期 3 天", StockExpiry.shortText(-3))
        assertEquals("今天到期", StockExpiry.shortText(0))
        assertEquals("5 天后到期", StockExpiry.shortText(5))
        assertEquals("已过期 3 天", StockExpiry.fullText("2026-12-09", -3))
        assertEquals("12-20 到期", StockExpiry.fullText("2026-12-20", 8))
        assertEquals("12-20", StockExpiry.monthDay("2026-12-20"))
    }

    @Test
    fun reminderTimeRollsToNextDayWhenAlreadyPassed() {
        assertEquals(540, StockReminderSchedule.parseTimeMinutes("09:00"))
        assertNull(StockReminderSchedule.parseTimeMinutes("9:5"))
        assertNull(StockReminderSchedule.parseTimeMinutes("24:00"))

        // 同一天的 09:00 尚未过 → 今天触发
        assertEquals(9 * 3_600_000L, StockReminderSchedule.nextTriggerMillis(0L, 0, 540))
        // UTC 00:00、本地 +8：本地 08:00，今天 09:00 未到 → UTC 01:00
        assertEquals(3_600_000L, StockReminderSchedule.nextTriggerMillis(0L, 480, 540))
        // 本地 10:00（UTC 02:00）已过 09:00 → 本地次日 09:00（UTC 次日 01:00）
        assertEquals(90_000_000L, StockReminderSchedule.nextTriggerMillis(7_200_000L, 480, 540))
    }
}
