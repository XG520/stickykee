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
    fun userScheduleParserExcludesImportedHaCalendarEvents() {
        val raw = """[
            {"id":"local-1","date":"2026-12-19","title":"家庭会议","source":"local"},
            {"id":"ha-1","date":"2026-12-24","title":"平安夜","source":"ha","category":"holiday","calendar":"中国日历"}
        ]"""

        val items = ScheduleItem.parseUserEvents(raw)

        assertEquals(1, items.size)
        assertEquals("家庭会议", items.single().title)
    }

    @Test
    fun legacyUnknownKindFallsBackToOther() {
        val raw = """[{"date":"2026-12-14","title":"会议","kind":"unknown"}]"""
        val item = ScheduleItem.parse(raw).first()
        assertEquals("other", item.canonicalKind)
        assertEquals("一次", item.repeatText)
    }

    @Test
    fun lunarBirthdayIsNotClassifiedAsAlmanac() {
        val category = ScheduleItem.inferHaCategory(
            "calendar.tianyuan_nong_li_birthday_reminder",
            "TianYuan 农历 生日提醒",
        )
        assertEquals("birthday", category)
    }

    @Test
    fun writableChineseCalendarIsNotTreatedAsHoliday() {
        assertEquals(
            "user",
            ScheduleItem.inferHaCategory("calendar.zhong_guo_ri_li", "中国日历"),
        )
        assertEquals(
            "holiday",
            ScheduleItem.inferHaCategory("calendar.zhong_guo", "中国"),
        )
    }

    @Test
    fun userHaEventCanShowDeleteEvenBeforeCapabilityFlag() {
        val item = ScheduleItem.fromHaEvent(
            eventId = "uid-1",
            calendarId = "calendar.personal",
            calendar = "个人日历",
            title = "会议",
            description = "",
            location = "",
            startDate = "2026-12-19",
            startTime = "10:00",
            endDate = "2026-12-19",
            endTime = "11:00",
            allDay = false,
        )
        assertTrue(item.canDeleteFromHa)
    }
}
