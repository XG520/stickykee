package cn.stickykee.nativeapp.common.weather

import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * 天气主题核心模型（纯逻辑，可单测）。
 * 视觉与动画逻辑移植自开源项目 greywen/web-weather（MIT）：
 *  - 8 种天气：晴天 / 雨天 / 雪天 / 多云 / 雾天 / 冰冻 / 冰雹 / 沙尘暴
 *  - 时间 0–24 小时驱动昼夜压暗、太阳位置
 *  - 6 个时间段用于手动快速选择（对应代表性时刻）
 */

/** 天气大类：决定场景氛围与渲染归属；同一大类下的细分类（小雨/大雨/雷雨…）共享场景引擎但参数不同。 */
enum class WeatherFamily {
    SUNNY, CLOUDY, RAIN, SNOW, FOG, ICY, HAIL, SAND;
}

/**
 * 天气细分类（对齐 WMO 天气代码，跟随真实天气变化）：
 * 雨分毛毛雨 / 小雨 / 中雨 / 大雨 / 暴雨 / 雷阵雨；雪分小雪 / 中雪 / 大雪；
 * 云分多云 / 阴天；另有晴、雾、冰冻、冰雹、沙尘暴。
 */
enum class WeatherKind(val key: String, val label: String, val family: WeatherFamily) {
    SUNNY("sunny", "晴天", WeatherFamily.SUNNY),
    CLOUDY("cloudy", "多云", WeatherFamily.CLOUDY),
    OVERCAST("overcast", "阴天", WeatherFamily.CLOUDY),
    DRIZZLE("drizzle", "毛毛雨", WeatherFamily.RAIN),
    RAINY("rainy", "小雨", WeatherFamily.RAIN),
    MODERATE_RAIN("moderate_rain", "中雨", WeatherFamily.RAIN),
    HEAVY_RAIN("heavy_rain", "大雨", WeatherFamily.RAIN),
    STORM("storm", "暴雨", WeatherFamily.RAIN),
    THUNDERSTORM("thunderstorm", "雷阵雨", WeatherFamily.RAIN),
    LIGHT_SNOW("light_snow", "小雪", WeatherFamily.SNOW),
    SNOWY("snowy", "中雪", WeatherFamily.SNOW),
    HEAVY_SNOW("heavy_snow", "大雪", WeatherFamily.SNOW),
    FOGGY("foggy", "雾天", WeatherFamily.FOG),
    ICY("icy", "冰冻", WeatherFamily.ICY),
    HAIL("hail", "冰雹", WeatherFamily.HAIL),
    SANDSTORM("sandstorm", "沙尘暴", WeatherFamily.SAND);

    /** 雷暴开关是否对该类型有意义（雨天 / 冰雹）。 */
    val thunderCapable: Boolean get() = family == WeatherFamily.RAIN || this == HAIL

    companion object {
        fun fromKey(key: String?): WeatherKind = entries.firstOrNull { it.key == key } ?: SUNNY

        /**
         * WMO 天气代码 → 天气细分类（跟随真实天气变化）：
         *  0 晴 / 1 晴间多云（叠加云量阈值）；2 多云；3 阴天；
         *  45/48 雾；51/53/55/56/57 毛毛雨（含冻毛毛雨）；
         *  61/80 小雨（阵雨）；63/81 中雨（强阵雨）；65/66/67 大雨（冻雨）；82 暴雨；95 雷阵雨；
         *  96/99 冰雹（雷暴冰雹）；71/77/85 小雪（米雪/阵雪）；73 中雪；75/86 大雪（强阵雪）；
         *  低能见度 + 大风 + 无降水 → 沙尘暴；0℃ 以下晴/云 → 冰冻。
         */
        fun fromWmo(
            code: Int,
            temperature: Double = 0.0,
            visibility: Double = 10_000.0,
            windSpeed: Double = 0.0,
            precipitation: Double = 0.0,
            cloudCover: Double = 10.0,
        ): WeatherKind {
            when (code) {
                96, 99 -> return HAIL
                95 -> return THUNDERSTORM
                51, 53, 55, 56, 57 -> return DRIZZLE
                61, 80 -> return RAINY
                63, 81 -> return MODERATE_RAIN
                65, 66, 67 -> return HEAVY_RAIN
                82 -> return STORM
                71, 77, 85 -> return LIGHT_SNOW
                73 -> return SNOWY
                75, 86 -> return HEAVY_SNOW
                45, 48 -> return FOGGY
            }
            if (visibility < 2000 && windSpeed > 40 && precipitation < 1) return SANDSTORM
            if (temperature < 0 && code in 0..3) return ICY
            return when (code) {
                0 -> if (cloudCover >= 85) OVERCAST else if (cloudCover >= 60) CLOUDY else SUNNY
                1 -> if (cloudCover >= 85) OVERCAST else if (cloudCover >= 35) CLOUDY else SUNNY
                2 -> CLOUDY
                3 -> OVERCAST
                else -> SUNNY
            }
        }

        /** WMO 代码的细分中文描述（界面文案用）。 */
        fun detailLabel(code: Int): String = when (code) {
            0 -> "晴"
            1 -> "晴间多云"
            2 -> "多云"
            3 -> "阴"
            45, 48 -> "雾"
            51 -> "小毛毛雨"
            53 -> "毛毛雨"
            55 -> "大毛毛雨"
            56, 57 -> "冻毛毛雨"
            61 -> "小雨"
            63 -> "中雨"
            65 -> "大雨"
            66, 67 -> "冻雨"
            71 -> "小雪"
            73 -> "中雪"
            75 -> "大雪"
            77 -> "米雪"
            80 -> "阵雨"
            81 -> "强阵雨"
            82 -> "暴雨"
            85 -> "阵雪"
            86 -> "强阵雪"
            95 -> "雷阵雨"
            96, 99 -> "雷暴冰雹"
            else -> "未知天气"
        }
    }
}

/** 四季：按节气划分（立春~立夏为春，立夏~立秋为夏，立秋~立冬为秋，立冬~立春为冬）。 */
enum class Season(val key: String, val label: String) {
    SPRING("spring", "春"),
    SUMMER("summer", "夏"),
    AUTUMN("autumn", "秋"),
    WINTER("winter", "冬"),
}

/** 二十四节气（公历近似日期，足够视觉主题切换使用）。 */
data class SolarTerm(val name: String, val month: Int, val day: Int, val season: Season)

object SolarTerms {
    val ALL: List<SolarTerm> = listOf(
        SolarTerm("小寒", 1, 5, Season.WINTER),
        SolarTerm("大寒", 1, 20, Season.WINTER),
        SolarTerm("立春", 2, 4, Season.SPRING),
        SolarTerm("雨水", 2, 19, Season.SPRING),
        SolarTerm("惊蛰", 3, 5, Season.SPRING),
        SolarTerm("春分", 3, 20, Season.SPRING),
        SolarTerm("清明", 4, 4, Season.SPRING),
        SolarTerm("谷雨", 4, 20, Season.SPRING),
        SolarTerm("立夏", 5, 5, Season.SUMMER),
        SolarTerm("小满", 5, 21, Season.SUMMER),
        SolarTerm("芒种", 6, 5, Season.SUMMER),
        SolarTerm("夏至", 6, 21, Season.SUMMER),
        SolarTerm("小暑", 7, 7, Season.SUMMER),
        SolarTerm("大暑", 7, 22, Season.SUMMER),
        SolarTerm("立秋", 8, 7, Season.AUTUMN),
        SolarTerm("处暑", 8, 23, Season.AUTUMN),
        SolarTerm("白露", 9, 7, Season.AUTUMN),
        SolarTerm("秋分", 9, 23, Season.AUTUMN),
        SolarTerm("寒露", 10, 8, Season.AUTUMN),
        SolarTerm("霜降", 10, 23, Season.AUTUMN),
        SolarTerm("立冬", 11, 7, Season.WINTER),
        SolarTerm("小雪", 11, 22, Season.WINTER),
        SolarTerm("大雪", 12, 7, Season.WINTER),
        SolarTerm("冬至", 12, 21, Season.WINTER),
    )

    /** 给定公历月/日，返回当前所处节气（取最近一个已到来的节气，元旦~小寒前归冬至）。 */
    fun of(month: Int, day: Int): SolarTerm {
        val key = month * 100 + day
        var current = ALL.last() // 冬至兜底（跨年）
        for (term in ALL) {
            if (term.month * 100 + term.day <= key) current = term else break
        }
        return current
    }

    fun seasonOf(month: Int, day: Int): Season = of(month, day).season
}

/** 6 个时间段：用于手动选主题与自动判定，携带代表性时刻（小时）。 */
enum class WeatherPeriod(val label: String, val hour: Float) {
    DAWN("清晨", 6f),
    MORNING("上午", 9f),
    NOON("中午", 12.5f),
    AFTERNOON("下午", 15.5f),
    DUSK("傍晚", 18f),
    NIGHT("深夜", 23f);

    companion object {
        fun fromHour(hour: Int): WeatherPeriod {
            val h = ((hour % 24) + 24) % 24
            return when (h) {
                in 5..6 -> DAWN
                in 7..10 -> MORNING
                in 11..13 -> NOON
                in 14..16 -> AFTERNOON
                in 17..19 -> DUSK
                else -> NIGHT
            }
        }
    }
}

/** 天气观测指标（来自 Open-Meteo current 字段）。 */
data class WeatherMetrics(
    val temperature: Double = 0.0,
    val apparentTemperature: Double = 0.0,
    val humidity: Int = 0,
    val rain: Double = 0.0,
    val showers: Double = 0.0,
    val snowfall: Double = 0.0,
    val precipitation: Double = 0.0,
    val cloudCover: Double = 10.0,
    val windSpeed: Double = 0.0,
    val windDirection: Double = 0.0,
    val windGusts: Double = 0.0,
    val visibility: Double = 10_000.0,
    val weatherCode: Int = 0,
)

/** 渲染配置（与开源项目 WeatherConfig 字段一致）。 */
data class WeatherSimConfig(
    val particleCount: Int = 100,
    val speed: Float = 1f,
    val wind: Float = 0f,
    val intensity: Float = 1f,
    val temperature: Float = 0f,
    val timeHours: Float = 12f,
    val thunder: Boolean = false,
    val cloudCover: Float = 0.1f,
    val fogDensity: Float = 0.5f,
    val hailCount: Int = 30,
    val sandDensity: Float = 0.6f,
)

/** 一套可渲染天气主题（天气类型 × 时刻 + 配色 + 压暗 + 渲染配置）。 */
data class WeatherTheme(
    val kind: WeatherKind,
    val period: WeatherPeriod,
    /** 0–24 小时浮点时刻，驱动昼夜压暗与太阳位置 */
    val hour: Float,
    val skyTop: Int,
    val skyBottom: Int,
    /** 夜晚压暗层不透明度 0..0.85 */
    val darkness: Float,
    val config: WeatherSimConfig,
    val lowEnd: Boolean = false,
    val manual: Boolean = false,
    /** 当前季节（按节气自动判定） */
    val season: Season = Season.SUMMER,
    /** 当前节气名（如「大雪」） */
    val solarTerm: String = "",
) {
    val title: String get() = "${kind.label} · ${period.label}"
    val seasonLabel: String get() = if (solarTerm.isBlank()) "${season.label}季" else "${season.label} · $solarTerm"
    /** 含季节与节气的完整标题（界面展示用，如「阴天 · 上午 · 冬 · 大雪」） */
    val fullTitle: String get() = "$title · $seasonLabel"

    /**
     * 季节预览：临时把主题切到指定季节（使用该季节的代表节气与季节天空色），
     * 仅用于页面内预览，不改变实际日历判定与已保存设置。
     */
    fun previewSeason(season: Season): WeatherTheme {
        val term = when (season) {
            Season.SPRING -> "春分"
            Season.SUMMER -> "夏至"
            Season.AUTUMN -> "秋分"
            Season.WINTER -> "冬至"
        }
        val (top, bottom) = WeatherSimulation.skyColors(kind, period, season)
        return copy(season = season, solarTerm = term, skyTop = top, skyBottom = bottom)
    }
}

/** 手动选定的天气主题；wind 为本次选择随机生成的风向风力（正=向右，负=向左，0=无风）。 */
data class WeatherOverride(
    val kind: WeatherKind,
    val period: WeatherPeriod,
    val wind: Float = 0f,
)

/** 平滑插值两个 ARGB 颜色。 */
fun lerpArgb(a: Int, b: Int, t: Float): Int {
    val k = t.coerceIn(0f, 1f)
    val aA = (a ushr 24) and 0xFF
    val aR = (a ushr 16) and 0xFF
    val aG = (a ushr 8) and 0xFF
    val aB = a and 0xFF
    val bA = (b ushr 24) and 0xFF
    val bR = (b ushr 16) and 0xFF
    val bG = (b ushr 8) and 0xFF
    val bB = b and 0xFF
    val alpha = (aA + (bA - aA) * k).toInt()
    val r = (aR + (bR - aR) * k).toInt()
    val g = (aG + (bG - aG) * k).toInt()
    val bl = (aB + (bB - aB) * k).toInt()
    return (alpha shl 24) or (r shl 16) or (g shl 8) or bl
}

private fun lerpF(a: Float, b: Float, t: Float): Float = a + (b - a) * t

/** 主题切换过渡：配色、压暗与粒子参数同时平滑插值（时长 450ms < 500ms 响应要求）。 */
fun lerpWeatherTheme(a: WeatherTheme, b: WeatherTheme, t: Float): WeatherTheme {
    if (t >= 1f) return b
    if (t <= 0f) return a
    return b.copy(
        hour = lerpF(a.hour, b.hour, t),
        skyTop = lerpArgb(a.skyTop, b.skyTop, t),
        skyBottom = lerpArgb(a.skyBottom, b.skyBottom, t),
        darkness = lerpF(a.darkness, b.darkness, t),
        config = b.config.copy(
            particleCount = lerpF(a.config.particleCount.toFloat(), b.config.particleCount.toFloat(), t).toInt(),
            speed = lerpF(a.config.speed, b.config.speed, t),
            wind = lerpF(a.config.wind, b.config.wind, t),
            intensity = lerpF(a.config.intensity, b.config.intensity, t),
            temperature = lerpF(a.config.temperature, b.config.temperature, t),
            timeHours = lerpF(a.config.timeHours, b.config.timeHours, t),
            cloudCover = lerpF(a.config.cloudCover, b.config.cloudCover, t),
            fogDensity = lerpF(a.config.fogDensity, b.config.fogDensity, t),
            hailCount = lerpF(a.config.hailCount.toFloat(), b.config.hailCount.toFloat(), t).toInt(),
            sandDensity = lerpF(a.config.sandDensity, b.config.sandDensity, t),
        ),
    )
}

/** 迁移自 Web Weather 的渲染参数推导与配色表。 */
object WeatherSimulation {

    const val TRANSITION_MS = 450

    /**
     * 各天气类型「白天基准」天空渐变（上 / 下）。
     * 基准色优先保证天空基底清晰、饱和度足够，避免低饱和灰调发闷；
     * 时段光照（清晨 / 上午 / 中午 / 下午 / 傍晚 / 深夜）由 [skyColors] 在此基础上推导。
     */
    private val BASE_SKY: Map<WeatherKind, Pair<Int, Int>> = mapOf(
        WeatherKind.SUNNY to (0xFF2E9BE6.toInt() to 0xFFBFE6FB.toInt()),
        WeatherKind.CLOUDY to (0xFF8FAFC4.toInt() to 0xFFD8E4EB.toInt()),
        WeatherKind.OVERCAST to (0xFF6C859B.toInt() to 0xFFAEBECB.toInt()),
        WeatherKind.DRIZZLE to (0xFF5A6D80.toInt() to 0xFF9AAAB9.toInt()),
        WeatherKind.RAINY to (0xFF3E5065.toInt() to 0xFF7E90A3.toInt()),
        WeatherKind.MODERATE_RAIN to (0xFF334458.toInt() to 0xFF6A7D92.toInt()),
        WeatherKind.HEAVY_RAIN to (0xFF273548.toInt() to 0xFF51647A.toInt()),
        WeatherKind.STORM to (0xFF1A2536.toInt() to 0xFF3C4E63.toInt()),
        WeatherKind.THUNDERSTORM to (0xFF232B45.toInt() to 0xFF4E597B.toInt()),
        WeatherKind.LIGHT_SNOW to (0xFF78899D.toInt() to 0xFFD2DCE6.toInt()),
        WeatherKind.SNOWY to (0xFF637488.toInt() to 0xFFCBD5DF.toInt()),
        WeatherKind.HEAVY_SNOW to (0xFF4C5C70.toInt() to 0xFFB4C2D0.toInt()),
        WeatherKind.FOGGY to (0xFF708292.toInt() to 0xFFB4C4CF.toInt()),
        WeatherKind.ICY to (0xFF0F4E63.toInt() to 0xFF45A9C6.toInt()),
        WeatherKind.HAIL to (0xFF27354A.toInt() to 0xFF5A6C80.toInt()),
        WeatherKind.SANDSTORM to (0xFF8A4E17.toInt() to 0xFFC99C47.toInt()),
    )

    /** 阴云类天气：日照被云削弱，时段光照 / 染色幅度按 0.55 折减，避免过暖过亮。 */
    private val OVERCAST_FAMILIES = setOf(
        WeatherFamily.CLOUDY, WeatherFamily.RAIN, WeatherFamily.SNOW,
        WeatherFamily.FOG, WeatherFamily.HAIL, WeatherFamily.SAND,
    )

    /** 时段光照剖面：明度偏移、饱和度偏移、染色混合量与染色目标色。 */
    private data class PeriodProfile(
        val light: Float,
        val sat: Float,
        val mix: Float,
        val tint: Int,
    )

    private val PERIOD_PROFILE: Map<WeatherPeriod, PeriodProfile> = mapOf(
        WeatherPeriod.DAWN to PeriodProfile(0.04f, 0.05f, 0.12f, 0xFFFFB38A.toInt()),
        WeatherPeriod.MORNING to PeriodProfile(0.08f, 0.08f, 0.05f, 0xFFFFF1D6.toInt()),
        WeatherPeriod.NOON to PeriodProfile(0.14f, 0.09f, 0.02f, 0xFFFFFFFF.toInt()),
        WeatherPeriod.AFTERNOON to PeriodProfile(0.08f, 0.05f, 0.09f, 0xFFFFE0B0.toInt()),
        WeatherPeriod.DUSK to PeriodProfile(-0.05f, 0.06f, 0.18f, 0xFFFF9E7A.toInt()),
        WeatherPeriod.NIGHT to PeriodProfile(-0.30f, -0.06f, 0.20f, 0xFF16305C.toInt()),
    )

    /** 季节色调剖面：春季柔暖粉润、夏季明亮通透、秋季金黄温暖、冬季冷白清冽。 */
    private data class SeasonProfile(
        val light: Float,
        val sat: Float,
        val mix: Float,
        val tint: Int,
    )

    private val SEASON_PROFILE: Map<Season, SeasonProfile> = mapOf(
        Season.SPRING to SeasonProfile(0.03f, 0.07f, 0.07f, 0xFFF6CBDD.toInt()),
        Season.SUMMER to SeasonProfile(0.05f, 0.10f, 0.03f, 0xFFD6F0FF.toInt()),
        Season.AUTUMN to SeasonProfile(0.01f, 0.04f, 0.10f, 0xFFFFD49A.toInt()),
        Season.WINTER to SeasonProfile(-0.02f, -0.10f, 0.12f, 0xFFD4E4F4.toInt()),
    )

    /**
     * 按「天气类型 × 时段 × 季节」推导天空渐变（上 / 下）：
     * 先取白天基准色，再按时段剖面调节明度、饱和度与冷暖染色；阴云类天气自动折减日照幅度；
     * 最后叠加季节色调，让同一套天气在四季下呈现不同氛围。
     */
    fun skyColors(kind: WeatherKind, period: WeatherPeriod, season: Season = Season.SUMMER): Pair<Int, Int> {
        val (top, bottom) = BASE_SKY[kind] ?: BASE_SKY[WeatherKind.SUNNY]!!
        val profile = PERIOD_PROFILE[period] ?: PERIOD_PROFILE[WeatherPeriod.NOON]!!
        val overcast = kind.family in OVERCAST_FAMILIES
        val seasonProfile = SEASON_PROFILE[season] ?: SEASON_PROFILE[Season.SUMMER]!!
        val k = if (overcast) 0.55f else 1f
        return adjustSky(top, profile, overcast, seasonProfile, k) to
            adjustSky(bottom, profile, overcast, seasonProfile, k)
    }

    private fun adjustSky(color: Int, p: PeriodProfile, overcast: Boolean): Int =
        adjustSky(color, p, overcast, null, if (overcast) 0.55f else 1f)

    private fun adjustSky(
        color: Int,
        p: PeriodProfile,
        overcast: Boolean,
        seasonProfile: SeasonProfile?,
        seasonK: Float,
    ): Int {
        val k = if (overcast) 0.55f else 1f
        var r = (color ushr 16) and 0xFF
        var g = (color ushr 8) and 0xFF
        var b = color and 0xFF

        fun tone(light: Float, sat0: Float, mix0: Float, tint: Int) {
            // 明度：正向向白提亮，负向压暗
            val lightC = light.coerceIn(-1f, 1f)
            if (lightC >= 0f) {
                r += ((255 - r) * lightC).toInt()
                g += ((255 - g) * lightC).toInt()
                b += ((255 - b) * lightC).toInt()
            } else {
                val f = 1f + lightC
                r = (r * f).toInt()
                g = (g * f).toInt()
                b = (b * f).toInt()
            }
            // 饱和度：正向拉开与灰均值的距离，负向收敛成灰
            val sat = sat0.coerceIn(-0.5f, 0.5f)
            if (sat != 0f) {
                val avg = (r + g + b) / 3f
                r = (avg + (r - avg) * (1f + sat)).toInt()
                g = (avg + (g - avg) * (1f + sat)).toInt()
                b = (avg + (b - avg) * (1f + sat)).toInt()
            }
            // 冷暖染色
            val mix = mix0.coerceIn(0f, 0.5f)
            if (mix > 0f) {
                val tr = (tint ushr 16) and 0xFF
                val tg = (tint ushr 8) and 0xFF
                val tb = tint and 0xFF
                r = lerpChannel(r, tr, mix)
                g = lerpChannel(g, tg, mix)
                b = lerpChannel(b, tb, mix)
            }
        }

        // 先套时段光照剖面，再叠季节色调
        tone(p.light * k, p.sat * k, p.mix * k, p.tint)
        if (seasonProfile != null) {
            tone(
                seasonProfile.light * seasonK,
                seasonProfile.sat * seasonK,
                seasonProfile.mix * seasonK,
                seasonProfile.tint,
            )
        }

        return (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or
            (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
    }

    private fun lerpChannel(v: Int, target: Int, k: Float): Int =
        (v + (target - v) * k).toInt().coerceIn(0, 255)

    /** 夜晚压暗系数（对齐 WeatherCanvas.tsx 的 darkness 计算）。 */
    fun darknessAt(hour: Float, kind: WeatherKind): Float {
        val h = ((hour % 24f) + 24f) % 24f
        var darkness = when {
            h < 6f -> 0.85f * (1f - h / 6f)
            h > 18f -> 0.85f * ((h - 18f) / 6f)
            else -> 0f
        }
        if (kind.family != WeatherFamily.SUNNY) darkness *= 0.6f
        return darkness
    }

    private fun clamp(v: Double, min: Double, max: Double): Double = v.coerceIn(min, max)
    /**
     * 由真实天气指标推导渲染配置（对齐 mapWeatherDataToConfig）：
     * 雨量/雪量/风速/能见度 → 粒子数量、速度、风力、雷暴、云量、雾浓度、冰雹数、沙尘浓度。
     */
    fun configFromMetrics(
        kind: WeatherKind,
        m: WeatherMetrics,
        timeHours: Float,
        lowEnd: Boolean = false,
    ): WeatherSimConfig {
        val windSign = if (m.windDirection >= 90 && m.windDirection <= 270) 1f else -1f
        val wind = windSign * clamp(m.windSpeed / 25.0, 0.0, 2.0).toFloat()
        val cloudCover = clamp(m.cloudCover / 100.0, 0.0, 1.0).toFloat()
        val fogDensity = clamp(1.0 - m.visibility / 10000.0, 0.0, 1.0).toFloat()
        val temperature = clamp(m.temperature, -10.0, 10.0).toFloat()
        // 闪电只属于雷阵雨与雷暴冰雹；其它雨型/大风天气一律不打雷
        val thunder = kind == WeatherKind.THUNDERSTORM || kind == WeatherKind.HAIL

        var particleCount: Int
        var speed: Float
        var intensity: Float
        val totalRain = m.rain + m.showers
        when (kind) {
            WeatherKind.DRIZZLE -> {
                particleCount = clamp(80.0 + totalRain * 30.0, 70.0, 150.0).toInt()
                speed = clamp(0.8 + totalRain * 0.08, 0.8, 1.2).toFloat()
                intensity = clamp(0.25 + totalRain * 0.05, 0.2, 0.4).toFloat()
            }
            WeatherKind.RAINY -> {
                // 小雨 / 阵雨：稀疏雨丝、偏慢
                particleCount = clamp(Math.round(totalRain * 60.0).toDouble(), 80.0, 220.0).toInt()
                speed = clamp(1.0 + totalRain * 0.15, 1.0, 1.8).toFloat()
                intensity = clamp(totalRain / 10.0, 0.25, 0.55).toFloat()
            }
            WeatherKind.MODERATE_RAIN -> {
                particleCount = clamp(Math.round(totalRain * 60.0).toDouble(), 200.0, 360.0).toInt()
                speed = clamp(1.4 + totalRain * 0.2, 1.4, 2.4).toFloat()
                intensity = clamp(totalRain / 10.0, 0.5, 0.8).toFloat()
            }
            WeatherKind.HEAVY_RAIN -> {
                particleCount = clamp(Math.round(totalRain * 60.0).toDouble(), 340.0, 500.0).toInt()
                speed = clamp(1.9 + totalRain * 0.25, 1.9, 3.2).toFloat()
                intensity = clamp(totalRain / 10.0, 0.75, 1.0).toFloat()
            }
            WeatherKind.STORM -> {
                particleCount = clamp(Math.round(totalRain * 60.0).toDouble(), 460.0, 600.0).toInt()
                speed = clamp(2.6 + totalRain * 0.15, 2.6, 4.0).toFloat()
                intensity = 1f
            }
            WeatherKind.THUNDERSTORM -> {
                // 雷阵雨：中到大雨量级 + 固定闪电
                particleCount = clamp(Math.round(totalRain * 60.0).toDouble(), 380.0, 560.0).toInt()
                speed = clamp(2.2 + totalRain * 0.2, 2.2, 3.6).toFloat()
                intensity = clamp(totalRain / 10.0, 0.85, 1.0).toFloat()
            }
            WeatherKind.LIGHT_SNOW -> {
                particleCount = clamp(Math.round(m.snowfall * 100.0).toDouble(), 50.0, 120.0).toInt()
                speed = clamp(0.4 + m.snowfall * 0.1, 0.4, 0.9).toFloat()
                intensity = clamp(m.snowfall / 5.0, 0.25, 0.55).toFloat()
            }
            WeatherKind.SNOWY -> {
                particleCount = clamp(Math.round(m.snowfall * 100.0).toDouble(), 120.0, 260.0).toInt()
                speed = clamp(0.6 + m.snowfall * 0.1, 0.6, 1.3).toFloat()
                intensity = clamp(m.snowfall / 5.0, 0.5, 0.8).toFloat()
            }
            WeatherKind.HEAVY_SNOW -> {
                particleCount = clamp(Math.round(m.snowfall * 100.0).toDouble(), 240.0, 380.0).toInt()
                speed = clamp(0.9 + m.snowfall * 0.1, 0.9, 1.8).toFloat()
                intensity = clamp(m.snowfall / 5.0, 0.8, 1.0).toFloat()
            }
            WeatherKind.HAIL -> {
                particleCount = clamp(Math.round(totalRain * 30.0).toDouble(), 5.0, 30.0).toInt()
                speed = clamp(1.5 + m.windGusts * 0.02, 1.5, 4.0).toFloat()
                intensity = clamp(m.precipitation / 8.0, 0.3, 1.0).toFloat()
            }
            WeatherKind.SANDSTORM -> {
                particleCount = clamp(Math.round(m.windSpeed * 4.0).toDouble(), 80.0, 350.0).toInt()
                speed = clamp(m.windSpeed / 20.0, 1.0, 3.0).toFloat()
                intensity = clamp(m.windSpeed / 50.0, 0.3, 1.0).toFloat()
            }
            WeatherKind.SUNNY -> {
                particleCount = 0
                speed = 1f
                intensity = clamp(1.0 - cloudCover * 0.5, 0.5, 3.0).toFloat()
            }
            else -> {
                particleCount = 0
                speed = 1f
                intensity = 1f
            }
        }
        val hailCount = if (kind == WeatherKind.HAIL) {
            clamp(Math.round(m.precipitation * 15.0).toDouble(), 10.0, 150.0).toInt()
        } else {
            30
        }
        val sandDensity = if (kind == WeatherKind.SANDSTORM) {
            clamp(1.0 - m.visibility / 5000.0, 0.2, 1.0).toFloat()
        } else {
            0.6f
        }

        // 低端机降级：粒子数量减半，保证 60fps
        val finalCount = if (lowEnd) (particleCount * 0.5f).toInt().coerceAtLeast(if (particleCount > 0) 1 else 0) else particleCount
        val finalHail = if (lowEnd) (hailCount * 0.6f).toInt().coerceAtLeast(if (kind == WeatherKind.HAIL) 1 else 0) else hailCount

        return WeatherSimConfig(
            particleCount = finalCount,
            speed = speed,
            wind = wind,
            intensity = intensity,
            temperature = temperature,
            timeHours = timeHours,
            thunder = thunder,
            cloudCover = cloudCover,
            fogDensity = fogDensity,
            hailCount = finalHail,
            sandDensity = sandDensity,
        )
    }

    /** 手动模式下各类天气的随机风速区间（正负方向随机，量级对齐原项目 wind 范围）。 */
    private fun manualWindRange(kind: WeatherKind): Pair<Float, Float> = when (kind) {
        WeatherKind.DRIZZLE -> 0.3f to 0.7f
        WeatherKind.STORM, WeatherKind.THUNDERSTORM -> 0.8f to 1.4f
        WeatherKind.RAINY, WeatherKind.MODERATE_RAIN, WeatherKind.HEAVY_RAIN -> 0.5f to 1.1f
        WeatherKind.LIGHT_SNOW, WeatherKind.SNOWY, WeatherKind.HEAVY_SNOW -> 0.3f to 0.9f
        WeatherKind.SANDSTORM -> 0.9f to 1.6f
        WeatherKind.FOGGY -> 0.1f to 0.4f
        else -> 0f to 0f
    }

    /** 手动切换天气时随机生成风向与风力（每次选择重新随机）。 */
    fun randomManualWind(kind: WeatherKind): Float {
        val (min, max) = manualWindRange(kind)
        if (max <= 0f) return 0f
        val sign = if (Random.nextBoolean()) 1f else -1f
        return sign * (min + Random.nextFloat() * (max - min))
    }

    /** 旧版手动主题未存 wind 时的稳定兜底风向（同一类型+时段结果固定，不随重绘抖动）。 */
    fun defaultManualWind(kind: WeatherKind, period: WeatherPeriod): Float {
        val (min, max) = manualWindRange(kind)
        if (max <= 0f) return 0f
        val rng = Random(kind.ordinal * 7919 + period.ordinal * 131 + 17)
        val sign = if (rng.nextBoolean()) 1f else -1f
        return sign * (min + rng.nextFloat() * (max - min))
    }

    /**
     * 手动模式的默认参数：保证每种天气在手动切换时都有清晰可见的效果。
     * （在开源项目 DEFAULT_CONFIG 基础上，为云/雾/雨/雪/沙尘调高可视参数）
     */
    fun manualConfig(kind: WeatherKind, temperature: Float, timeHours: Float, lowEnd: Boolean): WeatherSimConfig {
        val base = WeatherSimConfig(temperature = temperature, timeHours = timeHours)
        val cfg = when (kind) {
            WeatherKind.SUNNY -> base.copy(intensity = 1.2f, cloudCover = 0.12f)
            WeatherKind.CLOUDY -> base.copy(cloudCover = 0.8f)
            WeatherKind.OVERCAST -> base.copy(cloudCover = 0.96f)
            WeatherKind.DRIZZLE -> base.copy(particleCount = 90, speed = 0.85f, cloudCover = 0.55f, intensity = 0.3f)
            WeatherKind.RAINY -> base.copy(particleCount = 150, speed = 1.1f, cloudCover = 0.62f, intensity = 0.5f)
            WeatherKind.MODERATE_RAIN -> base.copy(particleCount = 240, speed = 1.5f, cloudCover = 0.72f, intensity = 0.68f)
            WeatherKind.HEAVY_RAIN -> base.copy(particleCount = 360, speed = 2.0f, cloudCover = 0.84f, intensity = 0.85f)
            WeatherKind.STORM -> base.copy(particleCount = 520, speed = 2.8f, cloudCover = 0.95f, intensity = 1f)
            WeatherKind.THUNDERSTORM -> base.copy(particleCount = 420, speed = 2.3f, cloudCover = 0.90f, intensity = 0.95f, thunder = true)
            WeatherKind.LIGHT_SNOW -> base.copy(particleCount = 90, speed = 0.6f, cloudCover = 0.38f, intensity = 0.5f)
            WeatherKind.SNOWY -> base.copy(particleCount = 150, speed = 0.8f, cloudCover = 0.5f, intensity = 0.75f)
            WeatherKind.HEAVY_SNOW -> base.copy(particleCount = 280, speed = 1.1f, cloudCover = 0.65f, intensity = 0.9f)
            WeatherKind.FOGGY -> base.copy(fogDensity = 0.75f)
            WeatherKind.ICY -> base.copy(temperature = if (temperature < 0f) temperature else -4f, cloudCover = 0.2f)
            WeatherKind.HAIL -> base.copy(particleCount = 10, speed = 2f, cloudCover = 0.8f, hailCount = 40, intensity = 0.8f, thunder = true)
            WeatherKind.SANDSTORM -> base.copy(particleCount = 160, speed = 1.2f, wind = 1.2f, sandDensity = 0.75f)
        }
        if (!lowEnd) return cfg
        return cfg.copy(
            particleCount = (cfg.particleCount * 0.5f).toInt().coerceAtLeast(if (cfg.particleCount > 0) 1 else 0),
            hailCount = (cfg.hailCount * 0.6f).toInt().coerceAtLeast(1),
        )
    }
}

object WeatherThemeResolver {

    /**
     * 解析当前主题：
     * - manual 非空：手动主题（天气类型 + 时段代表时刻），温度沿用实时值
     * - 否则自动跟随实时天气代码与当前时刻（0–24 小时浮点）
     * - month/day 决定当前季节与节气（立春/立夏/立秋/立冬划分四季，二十四节气展示）
     */
    fun resolve(
        metrics: WeatherMetrics? = null,
        hour: Int,
        minute: Int,
        manual: WeatherOverride? = null,
        lowEnd: Boolean = false,
        month: Int = 6,
        day: Int = 1,
    ): WeatherTheme {
        val realHour = ((((hour % 24) + 24) % 24) + minute.coerceIn(0, 59) / 60f)
        val term = SolarTerms.of(month, day)
        val season = term.season
        if (manual != null) {
            val (top, bottom) = WeatherSimulation.skyColors(manual.kind, manual.period, season)
            val temp = (metrics?.temperature ?: 0.0).coerceIn(-10.0, 10.0).toFloat()
            val baseCfg = WeatherSimulation.manualConfig(manual.kind, temp, manual.period.hour, lowEnd)
            val wind = if (manual.wind != 0f) manual.wind else WeatherSimulation.defaultManualWind(manual.kind, manual.period)
            val cfg = if (wind != 0f) baseCfg.copy(wind = wind) else baseCfg
            return WeatherTheme(
                kind = manual.kind,
                period = manual.period,
                hour = manual.period.hour,
                skyTop = top,
                skyBottom = bottom,
                darkness = WeatherSimulation.darknessAt(manual.period.hour, manual.kind),
                config = cfg,
                lowEnd = lowEnd,
                manual = true,
                season = season,
                solarTerm = term.name,
            )
        }

        val m = metrics ?: WeatherMetrics()
        val kind = WeatherKind.fromWmo(
            code = m.weatherCode,
            temperature = m.temperature,
            visibility = m.visibility,
            windSpeed = m.windSpeed,
            precipitation = m.precipitation,
            cloudCover = m.cloudCover,
        )
        val period = WeatherPeriod.fromHour(hour)
        val (top, bottom) = WeatherSimulation.skyColors(kind, period, season)
        val config = WeatherSimulation.configFromMetrics(kind, m, realHour, lowEnd)
        return WeatherTheme(
            kind = kind,
            period = period,
            hour = realHour,
            skyTop = top,
            skyBottom = bottom,
            darkness = WeatherSimulation.darknessAt(realHour, kind),
            config = config,
            lowEnd = lowEnd,
            manual = false,
            season = season,
            solarTerm = term.name,
        )
    }
}

/** 手动主题持久化编码（如 "RAINY:DUSK" 或带随机风向 "rainy:DUSK:-0.73"）。 */
fun WeatherOverride.encode(): String {
    val base = "${kind.key}:${period.name}"
    if (wind == 0f) return base
    val w = (wind * 100f).roundToInt() / 100f
    return "$base:$w"
}

fun decodeWeatherOverride(text: String?): WeatherOverride? {
    if (text.isNullOrBlank()) return null
    val parts = text.split(':')
    if (parts.size < 2) return null
    val kind = WeatherKind.entries.firstOrNull { it.key == parts[0] } ?: return null
    val period = runCatching { WeatherPeriod.valueOf(parts[1]) }.getOrNull() ?: return null
    val wind = parts.getOrNull(2)?.toFloatOrNull() ?: 0f
    return WeatherOverride(kind, period, wind)
}
