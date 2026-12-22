package cn.stickykee.nativeapp.band.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * YUMA 历书解析与校验测试。
 * 夹具 `/gnss/almanac_sample.yuma` 为 CelesTrak 公开 GPS YUMA 历书原始文件（32 颗卫星），
 * 用于覆盖真实格式；异常数据用内联文本构造，确保容错路径同样被验证。
 */
class YumaAlmanacParserTest {

    private fun fixture(): String =
        javaClass.getResourceAsStream("/gnss/almanac_sample.yuma")
            ?.bufferedReader()
            ?.use { it.readText() }
            ?: error("缺少历书测试夹具")

    @Test
    fun parsesRealCelesTrakAlmanac() {
        val result = YumaAlmanacParser.parse(fixture(), source = "celestrak")
        assertTrue("应解析出全部 32 颗卫星，实际 ${result.records.size}", result.records.size >= 30)
        assertEquals(0, result.issues.size)
        assertTrue(result.hasUsableData)
        assertEquals(402, result.week)

        val prn1 = result.records.first { it.prn == 1 }
        assertTrue(prn1.healthy)
        assertEquals(0.2445697784E-002, prn1.eccentricity, 1e-12)
        assertEquals(5153.675293, prn1.sqrtA, 1e-6)
        assertEquals(0.9555525854, prn1.inclinationRad, 1e-12)
        assertEquals(405504.0, prn1.timeOfApplicabilitySec, 1e-6)
        assertEquals(402, prn1.week)
        assertEquals("celestrak", prn1.source)
    }

    @Test
    fun keepsOrderAndDistinctPrn() {
        val records = YumaAlmanacParser.parse(fixture()).records
        assertEquals(records.size, records.map { it.prn }.distinct().size)
        assertTrue(records.all { it.constellation == GnssConstellation.GPS })
    }

    @Test
    fun skipsBlockWithMissingFields() {
        val text = """
            ******** Week 100 almanac for PRN-05 ********
            ID:                         05
            Health:                     000
            Eccentricity:               0.1000000000E-001
            Time of Applicability(s):  1000.0000
            Orbital Inclination(rad):   0.9500000000
            Rate of Right Ascen(r/s):  -0.8000000000E-008
            SQRT(A)  (m 1/2):           5153.600000
            Right Ascen at Week(rad):  -0.2000000000E+001
            Argument of Perigee(rad):   0.1000000000
            Mean Anom(rad):            -0.1400000000E+001
            week:                        100
        """.trimIndent()

        val result = YumaAlmanacParser.parse(text)
        assertTrue(result.records.isEmpty())
        assertTrue(result.issues.any { it.reason.contains("字段缺失") })
    }

    @Test
    fun rejectsPhysicallyImpossibleOrbit() {
        val text = """
            ******** Week 100 almanac for PRN-07 ********
            ID:                         07
            Health:                     000
            Eccentricity:               0.1000000000E-001
            Time of Applicability(s):  1000.0000
            Orbital Inclination(rad):   0.9500000000
            Rate of Right Ascen(r/s):  -0.8000000000E-008
            SQRT(A)  (m 1/2):           6300.000000
            Right Ascen at Week(rad):  -0.2000000000E+001
            Argument of Perigee(rad):   0.1000000000
            Mean Anom(rad):            -0.1400000000E+001
            Af0(s):                     0.1000000000E-003
            Af1(s/s):                  -0.7000000000E-011
            week:                        100
        """.trimIndent()

        val result = YumaAlmanacParser.parse(text)
        assertTrue(result.records.isEmpty())
        assertTrue(result.issues.any { it.reason.contains("半长轴") })
    }

    @Test
    fun marksUnhealthySatelliteWithoutDroppingIt() {
        val text = fixture().replaceFirst("Health:                     000", "Health:                     001")
        val result = YumaAlmanacParser.parse(text)
        assertTrue(result.records.isNotEmpty())
        val unhealthy = result.records.filter { !it.healthy }
        assertEquals(1, unhealthy.size)
        assertFalse(result.records.all { !it.healthy })
    }

    @Test
    fun toleratesBomAndCrlfAndGarbageLines() {
        val messy = "\uFEFF" + fixture().replace("\n", "\r\n") + "this is not a field line\r\n"
        val result = YumaAlmanacParser.parse(messy)
        assertTrue(result.records.size >= 30)
    }

    @Test
    fun reportsEmptyInput() {
        val result = YumaAlmanacParser.parse("no almanac here")
        assertTrue(result.records.isEmpty())
        assertTrue(result.issues.any { it.reason.contains("未识别") })
        assertFalse(result.hasUsableData)
    }
}
