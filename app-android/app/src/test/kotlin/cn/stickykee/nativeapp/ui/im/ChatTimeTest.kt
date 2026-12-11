package cn.stickykee.nativeapp.ui.im

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** 微信风格时间格式化的纯逻辑回归（含脏数据兜底）。 */
class ChatTimeTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = LocalDate.of(2026, 12, 11)

    @Test
    fun `parse accepts UTC and offset RFC3339`() {
        assertNotNull(ChatTime.parse("2026-12-11T12:13:10Z"))
        assertNotNull(ChatTime.parse("2026-12-11T20:13:10+08:00"))
        assertEquals(null, ChatTime.parse("not-a-time"))
    }

    @Test
    fun `clock renders local HH mm`() {
        assertEquals("12:13", ChatTime.clock("2026-12-11T12:13:10Z", ZoneId.of("UTC")))
        assertEquals("20:13", ChatTime.clock("2026-12-11T20:13:10+08:00", zone))
    }

    @Test
    fun `conversation time uses today yesterday and dates`() {
        assertEquals("12:13", ChatTime.conversation("2026-12-11T12:13:10+08:00", now, zone))
        assertEquals("昨天", ChatTime.conversation("2026-12-10T09:00:00+08:00", now, zone))
        assertEquals("12/09", ChatTime.conversation("2026-12-09T09:00:00+08:00", now, zone))
        assertEquals("2025/12/31", ChatTime.conversation("2025-12-31T09:00:00+08:00", now, zone))
    }

    @Test
    fun `divider keeps clock plus relative date`() {
        assertEquals("12:13", ChatTime.divider("2026-12-11T12:13:10+08:00", now, zone))
        assertEquals("昨天 09:00", ChatTime.divider("2026-12-10T09:00:00+08:00", now, zone))
        assertEquals("12月9日 09:00", ChatTime.divider("2026-12-09T09:00:00+08:00", now, zone))
        assertEquals("2025年12月31日 09:00", ChatTime.divider("2025-12-31T09:00:00+08:00", now, zone))
    }

    @Test
    fun `divider appears for first message and gaps of five minutes`() {
        val base = "2026-12-11T12:00:00+08:00"
        assertTrue(ChatTime.needsDivider(null, base))
        assertFalse(ChatTime.needsDivider(base, "2026-12-11T12:04:59+08:00"))
        assertTrue(ChatTime.needsDivider(base, "2026-12-11T12:05:00+08:00"))
        assertFalse(ChatTime.needsDivider("garbage", base))
    }

    @Test
    fun `dirty timestamps never throw and always yield a label`() {
        assertTrue(ChatTime.clock("garbage").isNotEmpty())
        assertTrue(ChatTime.conversation("garbage", now, zone).isNotEmpty())
        assertTrue(ChatTime.divider("garbage", now, zone).isNotEmpty())
        assertTrue(ChatTime.conversation("2026-12-11T", now, zone).isNotEmpty())
    }
}
