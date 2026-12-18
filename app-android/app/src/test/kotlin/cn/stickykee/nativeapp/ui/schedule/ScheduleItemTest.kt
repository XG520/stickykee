package cn.stickykee.nativeapp.ui.schedule

import cn.stickykee.nativeapp.common.model.ScheduleItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleItemTest {
    @Test
    fun annualSpecialDayMatchesTodayAndNormalizesFields() {
        val raw = """[{"id":"1","date":"2025-10-01","title":"结婚纪念日","kind":"纪念日","repeat":"周年"}]"""
        val items = ScheduleItem.parse(raw)
        assertEquals(1, items.size)
        val item = items.first()
        assertEquals("anniversary", item.canonicalKind)
        assertEquals("yearly", item.canonicalRepeat)
        assertTrue(item.matchesDay("2026-10-01"))
        assertFalse(item.matchesDay("2026-10-02"))
        assertTrue(item.isUpcoming("2026-09-30"))
        assertTrue(item.isUpcoming("2026-10-02"))
    }

    @Test
    fun legacyUnknownKindFallsBackToOther() {
        val raw = """[{"date":"2026-12-14","title":"会议","kind":"unknown"}]"""
        val item = ScheduleItem.parse(raw).first()
        assertEquals("other", item.canonicalKind)
        assertEquals("一次", item.repeatText)
    }
}
