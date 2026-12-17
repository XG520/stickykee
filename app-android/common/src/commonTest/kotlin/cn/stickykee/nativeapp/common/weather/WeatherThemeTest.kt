package cn.stickykee.nativeapp.common.weather

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class WeatherThemeTest {

    @Test
    fun wmoCodesMapToOpenSourceWeatherKinds() {
        assertEquals(WeatherKind.SUNNY, WeatherKind.fromWmo(0, 10.0))
        assertEquals(WeatherKind.SUNNY, WeatherKind.fromWmo(1, 10.0))
        assertEquals(WeatherKind.CLOUDY, WeatherKind.fromWmo(2, 10.0))
        assertEquals(WeatherKind.OVERCAST, WeatherKind.fromWmo(3, 10.0))
        assertEquals(WeatherKind.FOGGY, WeatherKind.fromWmo(45, 10.0))
        assertEquals(WeatherKind.FOGGY, WeatherKind.fromWmo(48, 10.0))
        assertEquals(WeatherKind.DRIZZLE, WeatherKind.fromWmo(51, 10.0))
        assertEquals(WeatherKind.DRIZZLE, WeatherKind.fromWmo(55, 10.0))
        assertEquals(WeatherKind.RAINY, WeatherKind.fromWmo(61, 10.0))
        assertEquals(WeatherKind.MODERATE_RAIN, WeatherKind.fromWmo(63, 10.0))
        assertEquals(WeatherKind.HEAVY_RAIN, WeatherKind.fromWmo(65, 10.0))
        assertEquals(WeatherKind.STORM, WeatherKind.fromWmo(82, 10.0))
        assertEquals(WeatherKind.THUNDERSTORM, WeatherKind.fromWmo(95, 10.0))
        assertEquals(WeatherKind.LIGHT_SNOW, WeatherKind.fromWmo(71, -2.0))
        assertEquals(WeatherKind.SNOWY, WeatherKind.fromWmo(73, -2.0))
        assertEquals(WeatherKind.HEAVY_SNOW, WeatherKind.fromWmo(75, -2.0))
        assertEquals(WeatherKind.HEAVY_SNOW, WeatherKind.fromWmo(86, -2.0))
        assertEquals(WeatherKind.HAIL, WeatherKind.fromWmo(96, 10.0))
        assertEquals(WeatherKind.HAIL, WeatherKind.fromWmo(99, 10.0))
        assertEquals(WeatherKind.ICY, WeatherKind.fromWmo(0, -5.0))
        assertEquals(WeatherKind.SANDSTORM, WeatherKind.fromWmo(0, 10.0, visibility = 1500.0, windSpeed = 50.0, precipitation = 0.0))
        // 有降水时不判为沙尘暴
        assertEquals(WeatherKind.RAINY, WeatherKind.fromWmo(61, 10.0, visibility = 1500.0, windSpeed = 50.0, precipitation = 2.0))
    }

    @Test
    fun sunnyCodesFallBackToCloudyByCloudCover() {
        // 晴 / 晴间多云但云量偏高 → 多云，避免高云量被误判成晴天
        assertEquals(WeatherKind.CLOUDY, WeatherKind.fromWmo(1, 10.0, cloudCover = 43.0))
        assertEquals(WeatherKind.CLOUDY, WeatherKind.fromWmo(0, 10.0, cloudCover = 65.0))
        // 云量低时仍按晴处理
        assertEquals(WeatherKind.SUNNY, WeatherKind.fromWmo(1, 10.0, cloudCover = 12.0))
        assertEquals(WeatherKind.SUNNY, WeatherKind.fromWmo(0, 10.0, cloudCover = 20.0))
    }

    @Test
    fun eightKindsAndSixPeriodsMatchOpenSource() {
        assertEquals(16, WeatherKind.entries.size)
        assertEquals(6, WeatherPeriod.entries.size)
        assertEquals(WeatherPeriod.DAWN, WeatherPeriod.fromHour(5))
        assertEquals(WeatherPeriod.MORNING, WeatherPeriod.fromHour(7))
        assertEquals(WeatherPeriod.NOON, WeatherPeriod.fromHour(12))
        assertEquals(WeatherPeriod.AFTERNOON, WeatherPeriod.fromHour(15))
        assertEquals(WeatherPeriod.DUSK, WeatherPeriod.fromHour(18))
        assertEquals(WeatherPeriod.NIGHT, WeatherPeriod.fromHour(23))
        assertEquals(WeatherPeriod.NIGHT, WeatherPeriod.fromHour(2))
    }

    @Test
    fun skyColorsArePerKindAndPerPeriodDistinct() {
        for (kind in WeatherKind.entries) {
            for (period in WeatherPeriod.entries) {
                val (top, bottom) = WeatherSimulation.skyColors(kind, period)
                assertNotEquals(top, bottom)
                // 上部天空偏深、近地平线偏亮白，上下明度差为正，保证层次清晰
                assertTrue(skyLuma(top) < skyLuma(bottom), "$kind/$period 天空上下层次倒置")
            }
        }
        // 同一天气不同时段配色应有差异（昼夜/冷暖光照）
        val noon = WeatherSimulation.skyColors(WeatherKind.SUNNY, WeatherPeriod.NOON)
        val night = WeatherSimulation.skyColors(WeatherKind.SUNNY, WeatherPeriod.NIGHT)
        assertNotEquals(noon, night)
        assertTrue(skyLuma(noon.first) > skyLuma(night.first))
    }

    private fun skyLuma(color: Int): Float {
        val r = (color ushr 16) and 0xFF
        val g = (color ushr 8) and 0xFF
        val b = color and 0xFF
        return 0.299f * r + 0.587f * g + 0.114f * b
    }

    @Test
    fun darknessFollowsSunCycle() {
        assertEquals(0f, WeatherSimulation.darknessAt(12f, WeatherKind.SUNNY), 0.001f)
        assertEquals(0.85f, WeatherSimulation.darknessAt(0f, WeatherKind.SUNNY), 0.001f)
        assertEquals(0.85f, WeatherSimulation.darknessAt(24f, WeatherKind.SUNNY), 0.001f)
        // 非晴天夜晚压暗系数 × 0.6
        assertEquals(0.85f * 0.6f, WeatherSimulation.darknessAt(0f, WeatherKind.RAINY), 0.001f)
        assertEquals(0.425f, WeatherSimulation.darknessAt(3f, WeatherKind.SUNNY), 0.001f)
    }

    @Test
    fun autoModeDerivesConfigFromLiveMetrics() {
        val m = WeatherMetrics(
            temperature = 8.0,
            rain = 2.0,
            showers = 1.0,
            precipitation = 3.0,
            cloudCover = 90.0,
            windSpeed = 20.0,
            windDirection = 180.0,
            weatherCode = 63,
        )
        val theme = WeatherThemeResolver.resolve(metrics = m, hour = 15, minute = 30)
        assertEquals(WeatherKind.MODERATE_RAIN, theme.kind)
        assertEquals(WeatherPeriod.AFTERNOON, theme.period)
        assertEquals(15.5f, theme.hour, 0.001f)
        assertEquals(200, theme.config.particleCount)
        assertEquals(2.0f, theme.config.speed, 0.001f)
        assertEquals(0.9f, theme.config.cloudCover, 0.001f)
        assertTrue(theme.config.wind > 0f)
        assertTrue(!theme.config.thunder)
        assertTrue(!theme.manual)
    }

    @Test
    fun thunderAndHailAndSandstormConfigs() {
        val storm = WeatherMetrics(weatherCode = 95, rain = 5.0, precipitation = 5.0)
        val stormTheme = WeatherThemeResolver.resolve(storm, hour = 18, minute = 0)
        assertEquals(WeatherKind.THUNDERSTORM, stormTheme.kind)
        assertTrue(stormTheme.config.thunder)

        val hail = WeatherThemeResolver.resolve(WeatherMetrics(weatherCode = 96, precipitation = 4.0, rain = 1.0), hour = 12, minute = 0)
        assertEquals(WeatherKind.HAIL, hail.kind)
        assertEquals(60, hail.config.hailCount)
        assertTrue(hail.config.thunder)

        // 非雷阵雨一律不打雷：暴雨/大雨/中雨/小雨/毛毛雨，即使阵风很大也不触发闪电
        for (code in listOf(51, 61, 63, 65, 82)) {
            val t = WeatherThemeResolver.resolve(
                WeatherMetrics(weatherCode = code, rain = 6.0, precipitation = 6.0, windGusts = 90.0),
                hour = 12, minute = 0,
            )
            assertTrue(!t.config.thunder, "code $code 不应打雷")
        }
        // 手动模式同样：只有雷阵雨/冰雹才有闪电
        for (kind in WeatherKind.entries) {
            val t = WeatherThemeResolver.resolve(hour = 12, minute = 0, manual = WeatherOverride(kind, WeatherPeriod.NOON))
            assertEquals(kind == WeatherKind.THUNDERSTORM || kind == WeatherKind.HAIL, t.config.thunder, "$kind 雷暴标记错误")
        }

        val sand = WeatherThemeResolver.resolve(
            WeatherMetrics(weatherCode = 0, visibility = 1200.0, windSpeed = 48.0, precipitation = 0.0),
            hour = 12, minute = 0,
        )
        assertEquals(WeatherKind.SANDSTORM, sand.kind)
        assertEquals(192, sand.config.particleCount)
        assertTrue(sand.config.sandDensity > 0.7f)
    }

    @Test
    fun manualOverrideIgnoresLiveWeather() {
        val manual = WeatherOverride(WeatherKind.SNOWY, WeatherPeriod.NIGHT)
        val theme = WeatherThemeResolver.resolve(
            metrics = WeatherMetrics(weatherCode = 95, temperature = 12.0),
            hour = 12,
            minute = 0,
            manual = manual,
        )
        assertEquals(WeatherKind.SNOWY, theme.kind)
        assertEquals(WeatherPeriod.NIGHT, theme.period)
        assertEquals(23f, theme.hour, 0.001f)
        assertTrue(theme.manual)
        assertTrue(theme.config.particleCount > 0)
        assertTrue(theme.darkness > 0.4f)
    }

    @Test
    fun allFortyEightThemesResolve() {
        assertEquals(96, WeatherKind.entries.size * WeatherPeriod.entries.size)
        val seen = mutableSetOf<Pair<Int, Int>>()
        for (kind in WeatherKind.entries) {
            for (period in WeatherPeriod.entries) {
                val theme = WeatherThemeResolver.resolve(
                    hour = period.hour.toInt(),
                    minute = 0,
                    manual = WeatherOverride(kind, period),
                )
                assertEquals(kind, theme.kind)
                assertEquals(period, theme.period)
                seen.add(theme.skyTop to theme.skyBottom)
            }
        }
        // 分时段光照后，同一天气不同时段配色不再完全相同；48 套主题全部可解析
        assertTrue(seen.size >= 8)
    }

    @Test
    fun lowEndBudgetHalvesParticles() {
        val m = WeatherMetrics(weatherCode = 63, rain = 6.0, precipitation = 6.0)
        val normal = WeatherThemeResolver.resolve(m, 12, 0, lowEnd = false)
        val low = WeatherThemeResolver.resolve(m, 12, 0, lowEnd = true)
        assertEquals((normal.config.particleCount / 2), low.config.particleCount)
        assertTrue(low.config.particleCount < normal.config.particleCount)
        assertEquals(450, WeatherSimulation.TRANSITION_MS)
        assertTrue(WeatherSimulation.TRANSITION_MS < 500)
    }

    @Test
    fun themeInterpolatesSmoothlyOnSwitch() {
        val a = WeatherThemeResolver.resolve(WeatherMetrics(weatherCode = 0), 12, 0)
        val b = WeatherThemeResolver.resolve(WeatherMetrics(weatherCode = 75, snowfall = 1.0), 23, 0)
        assertEquals(a.skyTop, lerpWeatherTheme(a, b, 0f).skyTop)
        assertEquals(b.skyTop, lerpWeatherTheme(a, b, 1f).skyTop)
        val mid = lerpWeatherTheme(a, b, 0.5f)
        assertNotEquals(a.skyTop, mid.skyTop)
        assertNotEquals(b.skyTop, mid.skyTop)
        assertTrue(mid.darkness > a.darkness && mid.darkness < b.darkness)
    }

    @Test
    fun backgroundColorInterpolation() {
        assertEquals(0x11223344, lerpArgb(0x11223344, 0x55667788, 0f))
        assertEquals(0x55667788, lerpArgb(0x11223344, 0x55667788, 1f))
        assertEquals(0x22334466, lerpArgb(0x11223344, 0x33445588, 0.5f))
    }

    @Test
    fun overrideEncodingRoundTrips() {
        val override = WeatherOverride(WeatherKind.SANDSTORM, WeatherPeriod.DAWN)
        assertEquals("sandstorm:DAWN", override.encode())
        assertEquals(override, decodeWeatherOverride("sandstorm:DAWN"))
        // 带随机风向的手动主题可往返持久化
        val windy = WeatherOverride(WeatherKind.HEAVY_RAIN, WeatherPeriod.NOON, -0.73f)
        assertEquals("heavy_rain:NOON:-0.73", windy.encode())
        assertEquals(windy, decodeWeatherOverride("heavy_rain:NOON:-0.73"))
        val manualWindy = WeatherThemeResolver.resolve(hour = 12, minute = 0, manual = windy)
        assertEquals(-0.73f, manualWindy.config.wind, 0.001f)
        assertEquals(null, decodeWeatherOverride("BAD"))
        assertEquals(null, decodeWeatherOverride(null))
        assertEquals(null, decodeWeatherOverride("unknown:NOON"))
    }

    @Test
    fun solarTermsAndSeasonsFollowCalendar() {
        assertEquals(24, SolarTerms.ALL.size)
        // 立春起为春、立夏起为夏、立秋起为秋、立冬起为冬
        assertEquals(Season.WINTER, SolarTerms.seasonOf(1, 3))
        assertEquals("冬至", SolarTerms.of(1, 3).name)
        assertEquals(Season.SPRING, SolarTerms.seasonOf(2, 4))
        assertEquals("立春", SolarTerms.of(2, 4).name)
        assertEquals("清明", SolarTerms.of(4, 10).name)
        assertEquals(Season.SUMMER, SolarTerms.seasonOf(5, 5))
        assertEquals("夏至", SolarTerms.of(6, 25).name)
        assertEquals(Season.AUTUMN, SolarTerms.seasonOf(8, 7))
        assertEquals("白露", SolarTerms.of(9, 10).name)
        assertEquals(Season.WINTER, SolarTerms.seasonOf(11, 7))
        assertEquals("大雪", SolarTerms.of(12, 17).name)
        // 解析出的主题带上季节与节气，并影响天空配色
        val winter = WeatherThemeResolver.resolve(WeatherMetrics(weatherCode = 0), 12, 0, month = 12, day = 17)
        val summer = WeatherThemeResolver.resolve(WeatherMetrics(weatherCode = 0), 12, 0, month = 6, day = 25)
        assertEquals(Season.WINTER, winter.season)
        assertEquals("大雪", winter.solarTerm)
        assertEquals(Season.SUMMER, summer.season)
        assertNotEquals(winter.skyTop, summer.skyTop)
        assertTrue(winter.fullTitle.contains("大雪"))
    }

    @Test
    fun refreshPolicyUsesThirtyMinuteInterval() {
        assertEquals(30L * 60L * 1000L, WeatherRefreshPolicy.INTERVAL_MS)
        val base = 1_700_000_000_000L
        assertTrue(WeatherRefreshPolicy.isStale(0L, base))
        assertEquals(false, WeatherRefreshPolicy.isStale(base, base + WeatherRefreshPolicy.INTERVAL_MS - 1))
        assertTrue(WeatherRefreshPolicy.isStale(base, base + WeatherRefreshPolicy.INTERVAL_MS))
        assertEquals(base + WeatherRefreshPolicy.INTERVAL_MS, WeatherRefreshPolicy.nextRefreshAt(base))
    }
}
