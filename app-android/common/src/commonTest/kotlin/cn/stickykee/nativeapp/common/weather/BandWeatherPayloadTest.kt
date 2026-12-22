package cn.stickykee.nativeapp.common.weather

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BandWeatherPayloadTest {

    @Test
    fun locationKeyMatchesGadgetbridgeFormat() {
        val place = "成都市"
        val expected = "accu:${abs(place.hashCode().toLong()) % 1_000_000L}"
        assertEquals(expected, BandWeatherFormatter.locationKey(place))
        assertTrue(BandWeatherFormatter.locationKey(place).matches(Regex("^accu:\\d+$")))
    }

    @Test
    fun wmoCodesMapToXiaomiConditionsWithinKnownRange() {
        assertEquals(0, BandWeatherFormatter.wmoToXiaomiCondition(0))
        assertEquals(1, BandWeatherFormatter.wmoToXiaomiCondition(2))
        assertEquals(2, BandWeatherFormatter.wmoToXiaomiCondition(3))
        assertEquals(7, BandWeatherFormatter.wmoToXiaomiCondition(53))
        assertEquals(8, BandWeatherFormatter.wmoToXiaomiCondition(65))
        assertEquals(15, BandWeatherFormatter.wmoToXiaomiCondition(73))
        assertEquals(13, BandWeatherFormatter.wmoToXiaomiCondition(85))
        assertEquals(3, BandWeatherFormatter.wmoToXiaomiCondition(81))
        assertEquals(4, BandWeatherFormatter.wmoToXiaomiCondition(95))
        assertEquals(5, BandWeatherFormatter.wmoToXiaomiCondition(99))
        assertEquals(18, BandWeatherFormatter.wmoToXiaomiCondition(45))
        // 未知条件码回退 1，避免 >33 导致部分手环崩溃
        assertEquals(1, BandWeatherFormatter.wmoToXiaomiCondition(88))
        assertEquals(1, BandWeatherFormatter.wmoToXiaomiCondition(999))
    }

    @Test
    fun beaufortScaleBoundaries() {
        assertEquals(0, BandWeatherFormatter.beaufort(0.0))
        assertEquals(1, BandWeatherFormatter.beaufort(0.3))
        assertEquals(3, BandWeatherFormatter.beaufort(3.4))
        assertEquals(6, BandWeatherFormatter.beaufort(10.8))
        assertEquals(12, BandWeatherFormatter.beaufort(40.0))
        assertEquals(0, BandWeatherFormatter.beaufort(Double.NaN))
        assertEquals(0, BandWeatherFormatter.beaufort(-5.0))
    }

    @Test
    fun normalizeCleanValidSnapshot() {
        val p = BandWeatherFormatter.normalize(
            place = " 成都市 ",
            temperatureC = 18.6,
            humidity = 62,
            windSpeedMs = 4.2,
            windDirection = 135.4,
            wmoCode = 3,
            tempMax = 21.2,
            tempMin = 12.4,
            sunrise = "2026-12-22T07:52",
            sunset = "2026-12-22T18:03",
            uv = 3,
            aqi = 45,
            pressureHpa = 1013.2,
        )
        assertEquals("成都市", p.place)
        assertEquals(19, p.temperatureC)
        assertEquals(62, p.humidity)
        assertEquals(21, p.tempMax)
        assertEquals(12, p.tempMin)
        assertEquals(3, p.windBeaufort)
        assertEquals(135, p.windDirection)
        assertEquals(2, p.conditionCode)
        assertEquals("07:52", p.sunrise)
        assertEquals("18:03", p.sunset)
        assertEquals(1013, p.pressureHpa)
        assertEquals(BandWeatherFormatter.locationKey("成都市"), p.locationKey)
    }

    @Test
    fun normalizeFixesAbnormalMissingAndOutOfRangeValues() {
        val p = BandWeatherFormatter.normalize(
            place = "   ",
            temperatureC = Double.NaN,
            humidity = 250,
            windSpeedMs = Double.POSITIVE_INFINITY,
            windDirection = Double.NaN,
            wmoCode = 5000,
            tempMax = 0.0,
            tempMin = 0.0,
            sunrise = "not-a-time",
            sunset = "25:99",
            uv = 99,
            aqi = -3,
            pressureHpa = Double.NaN,
        )
        assertEquals(BandWeatherFormatter.DEFAULT_PLACE, p.place)
        assertEquals(0, p.temperatureC)
        assertEquals(100, p.humidity)
        assertEquals(0.0, p.windSpeedMs)
        assertEquals(0, p.windBeaufort)
        assertEquals(0, p.windDirection)
        assertEquals(0, p.wmoCode)
        assertEquals(0, p.conditionCode)
        assertEquals(0, p.tempMax)
        assertEquals(0, p.tempMin)
        assertEquals(BandWeatherFormatter.DEFAULT_SUNRISE, p.sunrise)
        assertEquals(BandWeatherFormatter.DEFAULT_SUNSET, p.sunset)
        assertEquals(15, p.uv)
        assertEquals(0, p.aqi)
        assertEquals(0, p.pressureHpa)
        assertFalse(p.place.isBlank())
    }

    @Test
    fun normalizeFallsBackToCurrentTemperatureWhenDailyMissing() {
        val p = BandWeatherFormatter.normalize(
            place = "成都",
            temperatureC = 20.0,
            humidity = 50,
            windSpeedMs = 1.0,
            windDirection = 360.0,
            wmoCode = 0,
            tempMax = 0.0,
            tempMin = 0.0,
            sunrise = "",
            sunset = null,
            pressureHpa = 1200.0,
        )
        assertEquals(20, p.tempMax)
        assertEquals(20, p.tempMin)
        assertEquals(0, p.windDirection)
        assertEquals(1200, p.pressureHpa)
    }

    @Test
    fun normalizeSwapsReversedTempRangeAndClampsTemperature() {
        val p = BandWeatherFormatter.normalize(
            place = "成都",
            temperatureC = 150.0,
            humidity = -10,
            windSpeedMs = 100.0,
            windDirection = -30.0,
            wmoCode = 0,
            tempMax = 5.0,
            tempMin = 30.0,
            sunrise = "07:02:11",
            sunset = "18:30",
        )
        assertEquals(60, p.temperatureC)
        assertEquals(0, p.humidity)
        assertEquals(60.0, p.windSpeedMs)
        assertEquals(12, p.windBeaufort)
        assertEquals(330, p.windDirection)
        assertEquals(30, p.tempMax)
        assertEquals(5, p.tempMin)
        assertEquals("07:02", p.sunrise)
        assertEquals("18:30", p.sunset)
    }
}