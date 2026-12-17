package cn.stickykee.nativeapp.ui.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class AlmanacDataTest {
    private val data: AlmanacData by lazy {
        val f = sequenceOf(
            File("src/main/assets/almanac.bin"),
            File("app/src/main/assets/almanac.bin"),
        ).firstOrNull { it.exists() } ?: error("almanac.bin not found")
        AlmanacData(f.readBytes())
    }

    @Test
    fun rangeCovers1901to2101() {
        assertEquals(LocalDate.of(1901, 1, 1), data.minDate)
        assertEquals(LocalDate.of(2101, 12, 31), data.maxDate)
        assertNotNull(data.day(LocalDate.of(1901, 1, 1)))
        assertNotNull(data.day(LocalDate.of(2101, 12, 31)))
        assertEquals(null, data.day(LocalDate.of(1900, 12, 31)))
        assertEquals(null, data.day(LocalDate.of(2102, 1, 1)))
    }

    @Test
    fun todaySample20261217() {
        val d = data.day(LocalDate.of(2026, 12, 17))!!
        assertEquals(11, d.lunarMonth)
        assertEquals(9, d.lunarDay)
        assertEquals("冬月初九", d.lunarFull)
        assertEquals("", d.solarTerm)
        assertEquals("", d.festivalCell)
        assertEquals("丙午年 庚子月 乙丑日", d.ganzhiLine)
        assertEquals("马", d.shengXiao)
        assertEquals("海中金", d.wuXing)
        assertEquals("(己未)羊 煞东", d.chongSha)
        assertEquals("斗吉", d.xiuLine)
        assertEquals("西北", d.positionXi)
        assertEquals("东北", d.positionCai)
        assertEquals("西南", d.positionFu)
        assertEquals("嫁娶、纳采、订盟、造车器、祭祀、祈福、造庙、安香、出火、出行、归宁、入学、入宅、交易、立券、求医、治病、修造、动土、竖柱、上梁、盖屋、起基、安门", d.yi)
        assertEquals("斋醮、伐木、作梁、安葬、行丧", d.ji)
        assertEquals("天恩、四相、阴德、守日、吉期、六合、普护、宝光", d.jiShen)
        assertEquals("三丧、鬼哭", d.xiongSha)
        assertEquals("乙不栽植千株不长；丑不冠带主不还乡", d.pengZu)
        assertEquals("二黑土 坤(西南) 天璇 玄空[巨门 凶] 奇门[天芮 大凶 死门 阴] 太乙[摄提 凶神]", d.nineStar)
    }

    @Test
    fun springFestival2026() {
        val d = data.day(LocalDate.of(2026, 2, 17))!!
        assertEquals("正月初一", d.lunarFull)
        assertEquals("春节", d.festivalCell)
        assertEquals("春节", d.festivalDetail)
        assertEquals("丙午年 庚寅月 壬戌日", d.ganzhiLine)
        assertEquals("马", d.shengXiao)
        assertEquals("大海水", d.wuXing)
        assertEquals("室吉", d.xiuLine)
        assertEquals("正南", d.positionXi)
        assertEquals("正南", d.positionCai)
        assertEquals("东南", d.positionFu)
        assertEquals("嫁娶、入宅", d.ji)
    }

    @Test
    fun leapMonthAndFestivals() {
        val leap = data.day(LocalDate.of(2025, 7, 25))!!
        assertEquals(-6, leap.lunarMonth)
        assertEquals(1, leap.lunarDay)
        assertEquals("闰六月", leap.lunarMonthText)
        assertEquals("闰六月初一", leap.lunarFull)
        assertEquals("乙巳年 癸未月 乙未日", leap.ganzhiLine)
        assertEquals("蛇", leap.shengXiao)

        val nationalDay = data.day(LocalDate.of(2026, 10, 1))!!
        assertEquals("国庆节", nationalDay.festivalCell)
        assertEquals("国庆节", nationalDay.festivalDetail)
    }

    @Test
    fun solarTermPresentAndFollowsCalendar() {
        // 2026 年大雪（12 月 7 日）
        val daxue = data.day(LocalDate.of(2026, 12, 7))!!
        assertEquals("大雪", daxue.solarTerm)
        // 非节气日为空
        val plain = data.day(LocalDate.of(2026, 12, 9))!!
        assertEquals("", plain.solarTerm)
        // 节气只出现在节气当天（不连续）
        var count = 0
        var cur = LocalDate.of(2026, 1, 1)
        while (cur.year == 2026) {
            val d = data.day(cur)
            if (d != null && d.solarTerm.isNotEmpty()) {
                count++
                assertFalse(d.solarTerm == "大雪" && cur.monthValue != 12)
            }
            cur = cur.plusDays(1)
        }
        assertTrue("2026 年节气数应约为 24，实际 $count", count in 23..25)
    }
}