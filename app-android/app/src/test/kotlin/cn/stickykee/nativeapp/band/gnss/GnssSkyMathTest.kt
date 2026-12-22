package cn.stickykee.nativeapp.band.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * 星历轨道推算与可见性计算测试。
 * 校验点：GPS 星座轨道半径区间、方位角/仰角值域、可见性排序、坐标容错。
 */
class GnssSkyMathTest {

    private val records: List<GnssAlmanacRecord> by lazy {
        val text = javaClass.getResourceAsStream("/gnss/almanac_sample.yuma")
            ?.bufferedReader()
            ?.use { it.readText() }
            ?: error("缺少历书测试夹具")
        YumaAlmanacParser.parse(text).records
    }

    /** 2026-12-22T03:00:00Z，与夹具历书（第 402 周）同期。 */
    private val sampleEpochMs = Instant.parse("2026-12-22T03:00:00Z").toEpochMilli()

    @Test
    fun gpsEpochMapsToWeekZero() {
        val time = GnssSkyMath.gpsTime(GnssSkyMath.GPS_EPOCH_UTC_MS)
        assertEquals(0, time.week)
        assertEquals(GnssSkyMath.GPS_UTC_LEAP_SECONDS.toDouble(), time.secondsOfWeek, 1e-6)
    }

    @Test
    fun gpsTimeAdvancesByOneWeek() {
        val weekMs = 7L * 24 * 60 * 60 * 1000
        val next = GnssSkyMath.gpsTime(GnssSkyMath.GPS_EPOCH_UTC_MS + weekMs)
        assertEquals(1, next.week)
        assertEquals(GnssSkyMath.GPS_UTC_LEAP_SECONDS.toDouble(), next.secondsOfWeek, 1e-6)
    }

    @Test
    fun observerEcefMatchesWgs84EquatorRadius() {
        val observer = GnssSkyMath.observerEcef(0.0, 0.0, 0.0)
        assertEquals(6_378_137.0, observer.x, 1.0)
        assertEquals(0.0, observer.y, 1e-6)
        assertEquals(0.0, observer.z, 1e-6)
    }

    @Test
    fun almanacPropagationStaysInGpsOrbitBand() {
        val gpsTime = GnssSkyMath.gpsTime(sampleEpochMs)
        records.take(10).forEach { record ->
            val satellite = GnssSkyMath.satelliteEcef(record, gpsTime.secondsOfWeek)
            assertNotNull("PRN-${record.prn} 应可推算", satellite)
            val radius = satellite!!.normM
            assertTrue(
                "PRN-${record.prn} 轨道半径 ${radius / 1000} km 超出 GPS 星座区间",
                radius in 25_000_000.0..28_500_000.0,
            )
        }
    }

    @Test
    fun topocentricAnglesAreInValidRange() {
        val gpsTime = GnssSkyMath.gpsTime(sampleEpochMs)
        val observer = GnssSkyMath.observerEcef(30.658, 104.064, 500.0)
        records.take(10).forEach { record ->
            val satellite = GnssSkyMath.satelliteEcef(record, gpsTime.secondsOfWeek) ?: return@forEach
            val (azimuth, elevation) = GnssSkyMath.topocentric(satellite, observer, 30.658, 104.064)
            assertTrue(azimuth in 0.0..360.0)
            assertTrue(elevation in -90.0..90.0)
        }
    }

    @Test
    fun visibilityAtChengduIsSortedAndAboveMask() {
        val first = GnssSkyMath.visibleSatellites(
            records = records,
            latitudeDeg = 30.658,
            longitudeDeg = 104.064,
            heightM = 500.0,
            atUtcMillis = sampleEpochMs,
        )
        assertTrue("成都上空应能看到卫星，实际 ${first.size}", first.isNotEmpty())
        println("[gnss] 成都 30.658N/104.064E 2026-12-22T03:00Z 可见卫星 ${first.size} 颗：" +
            first.take(8).joinToString { "PRN${it.prn}@${"%.1f".format(it.elevationDeg)}°" })
        assertTrue(first.size <= records.size)
        first.forEach {
            assertTrue(it.elevationDeg >= GnssEphemerisPolicy.VISIBILITY_MIN_ELEVATION_DEG)
            assertTrue(it.azimuthDeg in 0.0..360.0)
        }
        assertEquals(first.sortedByDescending { it.elevationDeg }, first)

        // 同一时刻同一位置必须可复现（纯函数，无随机量）。
        val second = GnssSkyMath.visibleSatellites(
            records = records,
            latitudeDeg = 30.658,
            longitudeDeg = 104.064,
            heightM = 500.0,
            atUtcMillis = sampleEpochMs,
        )
        assertEquals(first, second)
    }

    @Test
    fun happyPathSummaryMatchesVisibilityList() {
        val summary = GnssVisibilityCalculator.summarize(
            records = records,
            latitude = 30.658,
            longitude = 104.064,
            atUtcMillis = sampleEpochMs,
            heightM = 500.0,
        )
        assertNotNull(summary)
        val expected = GnssSkyMath.visibleSatellites(
            records = records,
            latitudeDeg = 30.658,
            longitudeDeg = 104.064,
            heightM = 500.0,
            atUtcMillis = sampleEpochMs,
        ).size
        assertEquals(expected, summary!!.total)
        assertEquals(expected, summary.gps)
        assertEquals(0, summary.beidou)
    }

    @Test
    fun summaryRejectsInvalidCoordinatesAndEmptyAlmanac() {
        assertNull(GnssVisibilityCalculator.summarize(records, 0.0, 0.0, sampleEpochMs))
        assertNull(GnssVisibilityCalculator.summarize(records, Double.NaN, 104.0, sampleEpochMs))
        assertNull(GnssVisibilityCalculator.summarize(emptyList(), 30.658, 104.064, sampleEpochMs))
    }

    @Test
    fun almanacAgeIsZeroWithinOwnWeek() {
        val gpsTime = GnssSkyMath.gpsTime(sampleEpochMs)
        assertEquals(0L, GnssSkyMath.almanacAgeHours(gpsTime.week, sampleEpochMs))
        assertEquals(168L, GnssSkyMath.almanacAgeHours(gpsTime.week - 1, sampleEpochMs))
    }
}
