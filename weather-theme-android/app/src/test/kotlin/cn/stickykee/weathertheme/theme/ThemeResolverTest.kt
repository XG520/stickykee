package cn.stickykee.weathertheme.theme

import cn.stickykee.weathertheme.data.decodeThemeOverride
import cn.stickykee.weathertheme.data.encode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeResolverTest {

    @Test
    fun wmoCodesMapToExpectedConditions() {
        assertEquals(WeatherCondition.CLEAR, WeatherCondition.fromWmo(0))
        assertEquals(WeatherCondition.PARTLY_CLOUDY, WeatherCondition.fromWmo(1))
        assertEquals(WeatherCondition.PARTLY_CLOUDY, WeatherCondition.fromWmo(2))
        assertEquals(WeatherCondition.CLOUDY, WeatherCondition.fromWmo(3))
        assertEquals(WeatherCondition.FOG, WeatherCondition.fromWmo(45))
        assertEquals(WeatherCondition.FOG, WeatherCondition.fromWmo(48))
        assertEquals(WeatherCondition.RAIN, WeatherCondition.fromWmo(61))
        assertEquals(WeatherCondition.RAIN, WeatherCondition.fromWmo(65))
        assertEquals(WeatherCondition.RAIN, WeatherCondition.fromWmo(80))
        assertEquals(WeatherCondition.RAIN, WeatherCondition.fromWmo(82))
        assertEquals(WeatherCondition.SNOW, WeatherCondition.fromWmo(71))
        assertEquals(WeatherCondition.SNOW, WeatherCondition.fromWmo(86))
        assertEquals(WeatherCondition.THUNDERSTORM, WeatherCondition.fromWmo(95))
        assertEquals(WeatherCondition.THUNDERSTORM, WeatherCondition.fromWmo(99))
        assertEquals(WeatherCondition.CLEAR, WeatherCondition.fromWmo(12345))
    }

    @Test
    fun timePeriodBoundariesMatchSpec() {
        assertEquals(TimePeriod.NIGHT, TimePeriod.fromHour(0))
        assertEquals(TimePeriod.NIGHT, TimePeriod.fromHour(4))
        assertEquals(TimePeriod.DAWN, TimePeriod.fromHour(5))
        assertEquals(TimePeriod.DAWN, TimePeriod.fromHour(6))
        assertEquals(TimePeriod.MORNING, TimePeriod.fromHour(7))
        assertEquals(TimePeriod.MORNING, TimePeriod.fromHour(10))
        assertEquals(TimePeriod.NOON, TimePeriod.fromHour(11))
        assertEquals(TimePeriod.NOON, TimePeriod.fromHour(13))
        assertEquals(TimePeriod.AFTERNOON, TimePeriod.fromHour(14))
        assertEquals(TimePeriod.AFTERNOON, TimePeriod.fromHour(16))
        assertEquals(TimePeriod.DUSK, TimePeriod.fromHour(17))
        assertEquals(TimePeriod.DUSK, TimePeriod.fromHour(19))
        assertEquals(TimePeriod.NIGHT, TimePeriod.fromHour(20))
        assertEquals(TimePeriod.NIGHT, TimePeriod.fromHour(23))
    }

    @Test
    fun autoModeFollowsWeatherAndTime() {
        val theme = ThemeResolver.resolve(weatherCode = 63, hour = 18, minute = 30)
        assertEquals(WeatherCondition.RAIN, theme.condition)
        assertEquals(TimePeriod.DUSK, theme.period)
        assertEquals(Precipitation.RAIN, theme.precipitation)
        assertTrue(theme.precipAmount > 0.5f)
        assertTrue(theme.cloudAmount >= 0.9f)
        assertEquals(OrbKind.SUN, theme.orbKind)
        assertEquals(TimePeriod.DUSK.progressAt(18, 30), theme.orbProgress, 0.0001f)
    }

    @Test
    fun nightUsesMoonAndStars() {
        val clear = ThemeResolver.resolve(weatherCode = 0, hour = 23, minute = 0)
        assertEquals(TimePeriod.NIGHT, clear.period)
        assertEquals(OrbKind.MOON, clear.orbKind)
        assertEquals(1f, clear.starAmount, 0.001f)

        val overcast = ThemeResolver.resolve(weatherCode = 3, hour = 23, minute = 0)
        assertEquals(0f, overcast.starAmount, 0.001f)
        assertTrue(overcast.orbAlpha < 0.5f)
    }

    @Test
    fun manualOverrideIgnoresLiveWeather() {
        val manual = ThemeOverride(WeatherCondition.SNOW, TimePeriod.NIGHT)
        val theme = ThemeResolver.resolve(
            weatherCode = 95,
            hour = 12,
            minute = 15,
            manual = manual,
        )
        assertEquals(WeatherCondition.SNOW, theme.condition)
        assertEquals(TimePeriod.NIGHT, theme.period)
        assertEquals(Precipitation.SNOW, theme.precipitation)
        assertEquals(OrbKind.MOON, theme.orbKind)
        assertEquals(0.5f, theme.orbProgress, 0.0001f)
    }

    @Test
    fun allFortyTwoThemesAreGenerated() {
        assertEquals(42, WeatherCondition.entries.size * TimePeriod.entries.size)
        val seen = mutableSetOf<Triple<Int, Int, Precipitation>>()
        for (condition in WeatherCondition.entries) {
            for (period in TimePeriod.entries) {
                val spec = ThemeCatalog.themeFor(condition, period)
                assertEquals(condition, spec.condition)
                assertEquals(period, spec.period)
                // 天空三个颜色都有值且不相同
                assertNotEquals(0, spec.palette.skyTop)
                assertNotEquals(spec.palette.skyTop, spec.palette.skyBottom)
                if (condition == WeatherCondition.PARTLY_CLOUDY || condition == WeatherCondition.CLOUDY) {
                    assertTrue((spec.cloudAmount - 0.5f) < 0.0001f || spec.cloudAmount > 0.9f)
                }
                seen.add(Triple(spec.palette.skyTop, spec.palette.skyBottom, spec.precipitation))
            }
        }
        assertEquals(42, seen.size)
    }

    @Test
    fun weatherConditionChangesRenderingParameters() {
        val clear = ThemeCatalog.themeFor(WeatherCondition.CLEAR, TimePeriod.NOON)
        val thunder = ThemeCatalog.themeFor(WeatherCondition.THUNDERSTORM, TimePeriod.NOON)
        assertTrue(clear.cloudAmount < 0.2f)
        assertTrue(thunder.cloudAmount >= 0.99f)
        assertTrue(thunder.lightning)
        assertTrue(thunder.precipAmount >= 0.99f)
        assertNotEquals(clear.palette.skyTop, thunder.palette.skyTop)
    }

    @Test
    fun lowEndBudgetIsSmallerThanStandard() {
        val standard = ThemeResolver.budgetFor(false)
        val lowEnd = ThemeResolver.budgetFor(true)
        assertTrue(lowEnd.rain < standard.rain)
        assertTrue(lowEnd.snow < standard.snow)
        assertTrue(lowEnd.stars < standard.stars)
        assertTrue(lowEnd.clouds < standard.clouds)
        assertTrue(lowEnd.fogBands < standard.fogBands)
        assertEquals(450, ThemeResolver.TRANSITION_MS)
        assertTrue(ThemeResolver.TRANSITION_MS < 500)
    }

    @Test
    fun paletteAndSpecInterpolateSmoothly() {
        assertEquals(0x11223344, lerpArgb(0x11223344, 0xAABBCCDD.toInt(), 0f))
        assertEquals(0xAABBCCDD.toInt(), lerpArgb(0x11223344, 0xAABBCCDD.toInt(), 1f))
        val mid = lerpArgb(0x00000000, 0xFFFFFFFF.toInt(), 0.5f)
        assertEquals(0x7F7F7F7F, mid)

        val a = ThemeCatalog.themeFor(WeatherCondition.CLEAR, TimePeriod.NOON)
        val b = ThemeCatalog.themeFor(WeatherCondition.THUNDERSTORM, TimePeriod.NIGHT)
        val half = lerpSpec(a, b, 0.5f)
        assertEquals(b.condition, half.condition)
        assertEquals(a.palette.skyTop, lerpSpec(a, b, 0f).palette.skyTop)
        assertTrue(half.cloudAmount > a.cloudAmount && half.cloudAmount < b.cloudAmount)
    }

    @Test
    fun periodProgressSpansZeroMidnightCorrectly() {
        assertEquals(0f, TimePeriod.NIGHT.progressAt(20, 0), 0.001f)
        assertEquals(0.6667f, TimePeriod.NIGHT.progressAt(2, 0), 0.01f)
        assertEquals(0.5f, TimePeriod.NOON.progressAt(12, 30), 0.001f)
        assertEquals(1f, TimePeriod.DAWN.progressAt(7, 0), 0.001f)
    }

    @Test
    fun overrideEncodingRoundTrips() {
        val override = ThemeOverride(WeatherCondition.THUNDERSTORM, TimePeriod.DAWN)
        val encoded = override.encode()
        assertEquals("THUNDERSTORM:DAWN", encoded)
        assertEquals(override, decodeThemeOverride(encoded))
        assertEquals(null, decodeThemeOverride("BAD"))
        assertEquals(null, decodeThemeOverride(null))
        assertEquals(null, decodeThemeOverride("UNKNOWN:NOON"))
    }
}
