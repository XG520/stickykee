package cn.stickykee.nativeapp.common.weather

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class WeatherThemeTest {

    @Test
    fun wmoCodesMapToExpectedConditions() {
        assertEquals(WeatherCondition.CLEAR, WeatherCondition.fromWmo(0))
        assertEquals(WeatherCondition.PARTLY_CLOUDY, WeatherCondition.fromWmo(1))
        assertEquals(WeatherCondition.CLOUDY, WeatherCondition.fromWmo(3))
        assertEquals(WeatherCondition.FOG, WeatherCondition.fromWmo(45))
        assertEquals(WeatherCondition.RAIN, WeatherCondition.fromWmo(61))
        assertEquals(WeatherCondition.RAIN, WeatherCondition.fromWmo(82))
        assertEquals(WeatherCondition.SNOW, WeatherCondition.fromWmo(71))
        assertEquals(WeatherCondition.SNOW, WeatherCondition.fromWmo(86))
        assertEquals(WeatherCondition.THUNDERSTORM, WeatherCondition.fromWmo(95))
        assertEquals(WeatherCondition.CLEAR, WeatherCondition.fromWmo(12345))
    }

    @Test
    fun timePeriodBoundariesMatchSpec() {
        assertEquals(WeatherPeriod.NIGHT, WeatherPeriod.fromHour(0))
        assertEquals(WeatherPeriod.NIGHT, WeatherPeriod.fromHour(4))
        assertEquals(WeatherPeriod.DAWN, WeatherPeriod.fromHour(5))
        assertEquals(WeatherPeriod.MORNING, WeatherPeriod.fromHour(7))
        assertEquals(WeatherPeriod.NOON, WeatherPeriod.fromHour(11))
        assertEquals(WeatherPeriod.AFTERNOON, WeatherPeriod.fromHour(14))
        assertEquals(WeatherPeriod.DUSK, WeatherPeriod.fromHour(17))
        assertEquals(WeatherPeriod.NIGHT, WeatherPeriod.fromHour(20))
        assertEquals(WeatherPeriod.NIGHT, WeatherPeriod.fromHour(23))
    }

    @Test
    fun autoModeFollowsWeatherAndTime() {
        val theme = WeatherThemeResolver.resolve(weatherCode = 63, hour = 18, minute = 30)
        assertEquals(WeatherCondition.RAIN, theme.condition)
        assertEquals(WeatherPeriod.DUSK, theme.period)
        assertEquals(WeatherPrecipitation.RAIN, theme.precipitation)
        assertTrue(theme.precipAmount > 0.5f)
        assertEquals(WeatherOrb.SUN, theme.orb)
        assertEquals(WeatherPeriod.DUSK.progressAt(18, 30), theme.orbProgress, 0.0001f)
    }

    @Test
    fun nightUsesMoonAndStars() {
        val clear = WeatherThemeResolver.resolve(weatherCode = 0, hour = 23, minute = 0)
        assertEquals(WeatherPeriod.NIGHT, clear.period)
        assertEquals(WeatherOrb.MOON, clear.orb)
        assertEquals(1f, clear.starAmount, 0.001f)
        val overcast = WeatherThemeResolver.resolve(weatherCode = 3, hour = 23, minute = 0)
        assertEquals(0f, overcast.starAmount, 0.001f)
    }

    @Test
    fun manualOverrideIgnoresLiveWeather() {
        val manual = WeatherOverride(WeatherCondition.SNOW, WeatherPeriod.NIGHT)
        val theme = WeatherThemeResolver.resolve(weatherCode = 95, hour = 12, minute = 15, manual = manual)
        assertEquals(WeatherCondition.SNOW, theme.condition)
        assertEquals(WeatherPeriod.NIGHT, theme.period)
        assertEquals(WeatherPrecipitation.SNOW, theme.precipitation)
        assertEquals(WeatherOrb.MOON, theme.orb)
        assertEquals(0.5f, theme.orbProgress, 0.0001f)
    }

    @Test
    fun allFortyTwoThemesAreGenerated() {
        assertEquals(42, WeatherCondition.entries.size * WeatherPeriod.entries.size)
        val seen = mutableSetOf<Triple<Int, Int, WeatherPrecipitation>>()
        for (condition in WeatherCondition.entries) {
            for (period in WeatherPeriod.entries) {
                val theme = WeatherThemeCatalog.themeFor(condition, period)
                assertEquals(condition, theme.condition)
                assertEquals(period, theme.period)
                assertNotEquals(theme.palette.skyTop, theme.palette.skyBottom)
                seen.add(Triple(theme.palette.skyTop, theme.palette.skyBottom, theme.precipitation))
            }
        }
        assertEquals(42, seen.size)
    }

    @Test
    fun weatherConditionChangesRenderingParameters() {
        val clear = WeatherThemeCatalog.themeFor(WeatherCondition.CLEAR, WeatherPeriod.NOON)
        val thunder = WeatherThemeCatalog.themeFor(WeatherCondition.THUNDERSTORM, WeatherPeriod.NOON)
        assertTrue(clear.cloudAmount < 0.2f)
        assertTrue(thunder.cloudAmount >= 0.99f)
        assertTrue(thunder.lightning)
        assertTrue(thunder.precipAmount >= 0.99f)
        assertNotEquals(clear.palette.skyTop, thunder.palette.skyTop)
    }

    @Test
    fun lowEndBudgetIsSmallerAndTransitionUnder500ms() {
        val standard = WeatherThemeResolver.budgetFor(false)
        val lowEnd = WeatherThemeResolver.budgetFor(true)
        assertTrue(lowEnd.rain < standard.rain)
        assertTrue(lowEnd.snow < standard.snow)
        assertTrue(lowEnd.stars < standard.stars)
        assertTrue(lowEnd.clouds < standard.clouds)
        assertTrue(lowEnd.fogBands < standard.fogBands)
        assertEquals(450, WeatherThemeResolver.TRANSITION_MS)
        assertTrue(WeatherThemeResolver.TRANSITION_MS < 500)
    }

    @Test
    fun paletteAndThemeInterpolateSmoothly() {
        assertEquals(0x11223344, lerpArgb(0x11223344, 0xAABBCCDD.toInt(), 0f))
        assertEquals(0xAABBCCDD.toInt(), lerpArgb(0x11223344, 0xAABBCCDD.toInt(), 1f))
        assertEquals(0x7F7F7F7F, lerpArgb(0x00000000, 0xFFFFFFFF.toInt(), 0.5f))

        val a = WeatherThemeCatalog.themeFor(WeatherCondition.CLEAR, WeatherPeriod.NOON)
        val b = WeatherThemeCatalog.themeFor(WeatherCondition.THUNDERSTORM, WeatherPeriod.NIGHT)
        val half = lerpWeatherTheme(a, b, 0.5f)
        assertEquals(b.condition, half.condition)
        assertEquals(a.palette.skyTop, lerpWeatherTheme(a, b, 0f).palette.skyTop)
        assertTrue(half.cloudAmount > a.cloudAmount && half.cloudAmount < b.cloudAmount)
    }

    @Test
    fun periodProgressSpansZeroMidnightCorrectly() {
        assertEquals(0f, WeatherPeriod.NIGHT.progressAt(20, 0), 0.001f)
        assertEquals(0.6667f, WeatherPeriod.NIGHT.progressAt(2, 0), 0.01f)
        assertEquals(0.5f, WeatherPeriod.NOON.progressAt(12, 30), 0.001f)
        assertEquals(1f, WeatherPeriod.DAWN.progressAt(7, 0), 0.001f)
    }

    @Test
    fun overrideEncodingRoundTrips() {
        val override = WeatherOverride(WeatherCondition.THUNDERSTORM, WeatherPeriod.DAWN)
        assertEquals("THUNDERSTORM:DAWN", override.encode())
        assertEquals(override, decodeWeatherOverride("THUNDERSTORM:DAWN"))
        assertEquals(null, decodeWeatherOverride("BAD"))
        assertEquals(null, decodeWeatherOverride(null))
        assertEquals(null, decodeWeatherOverride("UNKNOWN:NOON"))
    }

    @Test
    fun refreshPolicyUsesThirtyMinuteInterval() {
        assertEquals(30L * 60L * 1000L, WeatherRefreshPolicy.INTERVAL_MS)
        val base = 1_700_000_000_000L
        assertTrue(WeatherRefreshPolicy.isStale(0L, base))
        assertEquals(false, WeatherRefreshPolicy.isStale(base, base + WeatherRefreshPolicy.INTERVAL_MS - 1))
        assertTrue(WeatherRefreshPolicy.isStale(base, base + WeatherRefreshPolicy.INTERVAL_MS))
        assertEquals(0L, WeatherRefreshPolicy.nextRefreshAt(0L))
        assertEquals(base + WeatherRefreshPolicy.INTERVAL_MS, WeatherRefreshPolicy.nextRefreshAt(base))
    }
}
