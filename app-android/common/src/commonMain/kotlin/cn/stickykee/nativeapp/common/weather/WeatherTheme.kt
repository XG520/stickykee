package cn.stickykee.nativeapp.common.weather

/**
 * 天气主题核心模型（纯逻辑，可单测）。
 * 视觉与动画逻辑移植自开源项目 greywen/web-weather（MIT）：
 *  - 8 种天气：晴天 / 雨天 / 雪天 / 多云 / 雾天 / 冰冻 / 冰雹 / 沙尘暴
 *  - 时间 0–24 小时驱动昼夜压暗、太阳位置
 *  - 6 个时间段用于手动快速选择（对应代表性时刻）
 */

/** 天气类型（与开源项目 WeatherType 一一对应）。 */
enum class WeatherKind(val key: String, val label: String) {
    SUNNY("sunny", "晴天"),
    RAINY("rainy", "雨天"),
    SNOWY("snowy", "雪天"),
    CLOUDY("cloudy", "多云"),
    FOGGY("foggy", "雾天"),
    ICY("icy", "冰冻"),
    HAIL("hail", "冰雹"),
    SANDSTORM("sandstorm", "沙尘暴");

    companion object {
        fun fromKey(key: String?): WeatherKind = entries.firstOrNull { it.key == key } ?: SUNNY

        /**
         * WMO 天气代码 → 天气类型（对齐开源项目 WeatherProvider.mapWmoCodeToType）：
         * 96/99 → 冰雹；毛毛雨/雨/阵雨/95 → 雨天；冻雨/雪 → 雪天；45/48 → 雾天；
         * 低能见度 + 大风 + 无降水 → 沙尘暴；2/3 → 多云；0/1 且低于 0℃ → 冰冻；其余晴。
         * 代码 0/1（晴 / 晴间多云）再叠加实时云量：云量偏高时归为多云，避免「晴间多云 + 高云量」
         * 被误判成晴天、天空不画云。
         */
        fun fromWmo(
            code: Int,
            temperature: Double = 0.0,
            visibility: Double = 10_000.0,
            windSpeed: Double = 0.0,
            precipitation: Double = 0.0,
            cloudCover: Double = 10.0,
        ): WeatherKind {
            if (code == 96 || code == 99) return HAIL
            if (code in setOf(51, 53, 55, 61, 63, 65, 80, 81, 82, 95)) return RAINY
            if (code in setOf(56, 57, 66, 67, 71, 73, 75, 77, 85, 86)) return SNOWY
            if (code == 45 || code == 48) return FOGGY
            if (visibility < 2000 && windSpeed > 40 && precipitation < 1) return SANDSTORM
            if (temperature < 0 && code in 0..3) return ICY
            if (code == 2 || code == 3) return CLOUDY
            // 晴 / 晴间多云：云量达到阈值按多云处理（0 为纯晴，云量门槛更高；1 本就带云，门槛更低）
            val cloudyThreshold = if (code == 0) 60.0 else 35.0
            if (code == 0 || code == 1) {
                if (cloudCover >= cloudyThreshold) return CLOUDY
                return SUNNY
            }
            return SUNNY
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
) {
    val title: String get() = "${kind.label} · ${period.label}"
}

/** 手动选定的天气主题。 */
data class WeatherOverride(
    val kind: WeatherKind,
    val period: WeatherPeriod,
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
        WeatherKind.RAINY to (0xFF2C3B4F.toInt() to 0xFF5E7186.toInt()),
        WeatherKind.SNOWY to (0xFF637488.toInt() to 0xFFCBD5DF.toInt()),
        WeatherKind.CLOUDY to (0xFF8FAFC4.toInt() to 0xFFD8E4EB.toInt()),
        WeatherKind.FOGGY to (0xFF708292.toInt() to 0xFFB4C4CF.toInt()),
        WeatherKind.ICY to (0xFF0F4E63.toInt() to 0xFF45A9C6.toInt()),
        WeatherKind.HAIL to (0xFF27354A.toInt() to 0xFF5A6C80.toInt()),
        WeatherKind.SANDSTORM to (0xFF8A4E17.toInt() to 0xFFC99C47.toInt()),
    )

    /** 阴云类天气：日照被云削弱，时段光照 / 染色幅度按 0.55 折减，避免过暖过亮。 */
    private val OVERCAST_KINDS = setOf(
        WeatherKind.CLOUDY, WeatherKind.RAINY, WeatherKind.SNOWY,
        WeatherKind.FOGGY, WeatherKind.HAIL, WeatherKind.SANDSTORM,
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

    /**
     * 按「天气类型 × 时段」推导天空渐变（上 / 下）：
     * 先取白天基准色，再按时段剖面调节明度、饱和度与冷暖染色；阴云类天气自动折减日照幅度。
     */
    fun skyColors(kind: WeatherKind, period: WeatherPeriod): Pair<Int, Int> {
        val (top, bottom) = BASE_SKY[kind] ?: BASE_SKY[WeatherKind.SUNNY]!!
        val profile = PERIOD_PROFILE[period] ?: PERIOD_PROFILE[WeatherPeriod.NOON]!!
        val overcast = kind in OVERCAST_KINDS
        return adjustSky(top, profile, overcast) to adjustSky(bottom, profile, overcast)
    }

    private fun lerpChannel(v: Int, target: Int, k: Float): Int =
        (v + (target - v) * k).toInt().coerceIn(0, 255)

    private fun adjustSky(color: Int, p: PeriodProfile, overcast: Boolean): Int {
        val k = if (overcast) 0.55f else 1f
        var r = (color ushr 16) and 0xFF
        var g = (color ushr 8) and 0xFF
        var b = color and 0xFF

        // 明度：正向向白提亮，负向压暗
        val light = (p.light * k).coerceIn(-1f, 1f)
        if (light >= 0f) {
            r += ((255 - r) * light).toInt()
            g += ((255 - g) * light).toInt()
            b += ((255 - b) * light).toInt()
        } else {
            val f = 1f + light
            r = (r * f).toInt()
            g = (g * f).toInt()
            b = (b * f).toInt()
        }

        // 饱和度：正向拉开与灰均值的距离，负向收敛成灰
        val sat = (p.sat * k).coerceIn(-0.5f, 0.5f)
        if (sat != 0f) {
            val avg = (r + g + b) / 3f
            r = (avg + (r - avg) * (1f + sat)).toInt()
            g = (avg + (g - avg) * (1f + sat)).toInt()
            b = (avg + (b - avg) * (1f + sat)).toInt()
        }

        // 冷暖染色（清晨/上午/下午/傍晚偏暖，深夜偏冷蓝）
        val mix = (p.mix * k).coerceIn(0f, 0.5f)
        if (mix > 0f) {
            val tr = (p.tint ushr 16) and 0xFF
            val tg = (p.tint ushr 8) and 0xFF
            val tb = p.tint and 0xFF
            r = lerpChannel(r, tr, mix)
            g = lerpChannel(g, tg, mix)
            b = lerpChannel(b, tb, mix)
        }

        return (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or
            (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
    }

    /** 夜晚压暗系数（对齐 WeatherCanvas.tsx 的 darkness 计算）。 */
    fun darknessAt(hour: Float, kind: WeatherKind): Float {
        val h = ((hour % 24f) + 24f) % 24f
        var darkness = when {
            h < 6f -> 0.85f * (1f - h / 6f)
            h > 18f -> 0.85f * ((h - 18f) / 6f)
            else -> 0f
        }
        if (kind != WeatherKind.SUNNY) darkness *= 0.6f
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
        val thunder = m.weatherCode == 95 || m.weatherCode == 96 || m.weatherCode == 99 || m.windGusts > 60.0

        var particleCount: Int
        var speed: Float
        var intensity: Float
        when (kind) {
            WeatherKind.RAINY -> {
                val totalRain = m.rain + m.showers
                particleCount = clamp(Math.round(totalRain * 60.0).toDouble(), 50.0, 600.0).toInt()
                speed = clamp(1.0 + totalRain * 0.3, 1.0, 4.0).toFloat()
                intensity = clamp(totalRain / 10.0, 0.1, 1.0).toFloat()
            }
            WeatherKind.SNOWY -> {
                particleCount = clamp(Math.round(m.snowfall * 100.0).toDouble(), 30.0, 400.0).toInt()
                speed = clamp(0.5 + m.snowfall * 0.1, 0.3, 2.0).toFloat()
                intensity = clamp(m.snowfall / 5.0, 0.1, 1.0).toFloat()
            }
            WeatherKind.HAIL -> {
                val totalRain = m.rain + m.showers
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

    /**
     * 手动模式的默认参数：保证每种天气在手动切换时都有清晰可见的效果。
     * （在开源项目 DEFAULT_CONFIG 基础上，为云/雾/雨/雪/沙尘调高可视参数）
     */
    fun manualConfig(kind: WeatherKind, temperature: Float, timeHours: Float, lowEnd: Boolean): WeatherSimConfig {
        val base = WeatherSimConfig(temperature = temperature, timeHours = timeHours)
        val cfg = when (kind) {
            WeatherKind.SUNNY -> base.copy(intensity = 1.2f, cloudCover = 0.12f)
            WeatherKind.RAINY -> base.copy(particleCount = 180, speed = 1.4f, cloudCover = 0.65f, intensity = 0.7f, thunder = true)
            WeatherKind.SNOWY -> base.copy(particleCount = 140, speed = 0.8f, cloudCover = 0.45f, intensity = 0.8f)
            WeatherKind.CLOUDY -> base.copy(cloudCover = 0.8f)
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
     * - thunderOverride 可在手动模式下覆盖雷暴开关
     */
    fun resolve(
        metrics: WeatherMetrics? = null,
        hour: Int,
        minute: Int,
        manual: WeatherOverride? = null,
        lowEnd: Boolean = false,
        thunderOverride: Boolean? = null,
    ): WeatherTheme {
        val realHour = ((((hour % 24) + 24) % 24) + minute.coerceIn(0, 59) / 60f)
        if (manual != null) {
            val (top, bottom) = WeatherSimulation.skyColors(manual.kind, manual.period)
            val temp = (metrics?.temperature ?: 0.0).coerceIn(-10.0, 10.0).toFloat()
            var cfg = WeatherSimulation.manualConfig(manual.kind, temp, manual.period.hour, lowEnd)
            if (thunderOverride != null && (manual.kind == WeatherKind.RAINY || manual.kind == WeatherKind.HAIL)) {
                cfg = cfg.copy(thunder = thunderOverride)
            }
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
        val (top, bottom) = WeatherSimulation.skyColors(kind, period)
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
        )
    }
}

/** 手动主题持久化编码（如 "RAINY:DUSK"）。 */
fun WeatherOverride.encode(): String = "${kind.key}:${period.name}"

fun decodeWeatherOverride(text: String?): WeatherOverride? {
    if (text.isNullOrBlank()) return null
    val parts = text.split(':')
    if (parts.size != 2) return null
    val kind = WeatherKind.entries.firstOrNull { it.key == parts[0] } ?: return null
    val period = runCatching { WeatherPeriod.valueOf(parts[1]) }.getOrNull() ?: return null
    return WeatherOverride(kind, period)
}
