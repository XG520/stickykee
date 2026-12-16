package cn.stickykee.nativeapp.common.weather

/**
 * 天气主题体系（纯逻辑，可单测）：
 * 7 种天气大类 × 6 个时间段 = 42 套可视化主题，全部由渐变与矢量 Canvas 程序化生成，
 * 不依赖任何位图资源（APK 零资源增量）。
 */

/** 天气大类：决定主题的视觉基调（云量、降水、雷电、雾、星空）。 */
enum class WeatherCondition(val label: String) {
    CLEAR("晴天"),
    PARTLY_CLOUDY("多云"),
    CLOUDY("阴天"),
    RAIN("雨天"),
    SNOW("雪天"),
    THUNDERSTORM("雷暴"),
    FOG("雾霾");

    companion object {
        /** WMO 4677 天气代码（Open-Meteo weather_code）→ 天气大类。 */
        fun fromWmo(code: Int): WeatherCondition = when (code) {
            0 -> CLEAR
            1, 2 -> PARTLY_CLOUDY
            3 -> CLOUDY
            45, 48 -> FOG
            in 51..67, in 80..82 -> RAIN
            in 71..77, 85, 86 -> SNOW
            in 95..99 -> THUNDERSTORM
            else -> CLEAR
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

/** 时间段：决定天空渐变、日月位置与星空强度。深夜跨零点：20:00–05:00。 */
enum class WeatherPeriod(val label: String, val startHour: Int, val endHourExclusive: Int) {
    DAWN("清晨", 5, 7),
    MORNING("上午", 7, 11),
    NOON("中午", 11, 14),
    AFTERNOON("下午", 14, 17),
    DUSK("傍晚", 17, 20),
    NIGHT("深夜", 20, 5);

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

/** 一天中某时刻在时段内的进度（0..1），用于太阳/月亮沿弧线移动。 */
fun WeatherPeriod.progressAt(hour: Int, minute: Int): Float {
    val totalMinutes = ((hour % 24) + 24) % 24 * 60 + minute.coerceIn(0, 59)
    val startMinutes = startHour * 60
    val spanHours = ((endHourExclusive - startHour + 24) % 24).let { if (it == 0) 24 else it }
    val spanMinutes = spanHours * 60
    var offset = totalMinutes - startMinutes
    if (offset < 0) offset += 24 * 60
    return (offset.toFloat() / spanMinutes).coerceIn(0f, 1f)
}

/** 天空与前景配色（ARGB 整数）。 */
data class WeatherPalette(
    val skyTop: Int,
    val skyMid: Int,
    val skyBottom: Int,
    val accent: Int,
    val textHi: Int,
    val textLow: Int,
    val cloud: Int,
    val precip: Int,
    val orb: Int,
    val orbGlow: Int,
    val star: Int,
)

enum class WeatherPrecipitation { NONE, RAIN, SNOW }

enum class WeatherOrb { SUN, MOON }

/** 一套完整的可渲染天气主题：天气 × 时段 + 场景参数。 */
data class WeatherTheme(
    val condition: WeatherCondition,
    val period: WeatherPeriod,
    val palette: WeatherPalette,
    /** 云层密度 0..1 */
    val cloudAmount: Float,
    val precipitation: WeatherPrecipitation,
    /** 降水强度 0..1 */
    val precipAmount: Float,
    /** 雾带强度 0..1 */
    val fogAmount: Float,
    /** 可见星点比例 0..1 */
    val starAmount: Float,
    /** 是否触发闪电 */
    val lightning: Boolean,
    val orb: WeatherOrb,
    /** 日月在弧线上的进度 0..1 */
    val orbProgress: Float,
    /** 日月不透明度（阴雨被云遮挡） */
    val orbAlpha: Float,
    /** 低端机降级（粒子数量减半） */
    val lowEnd: Boolean = false,
) {
    val title: String get() = "${condition.label} · ${period.label}"
}

/** 手动选定的天气主题。 */
data class WeatherOverride(
    val condition: WeatherCondition,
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

fun lerpWeatherPalette(a: WeatherPalette, b: WeatherPalette, t: Float): WeatherPalette = WeatherPalette(
    skyTop = lerpArgb(a.skyTop, b.skyTop, t),
    skyMid = lerpArgb(a.skyMid, b.skyMid, t),
    skyBottom = lerpArgb(a.skyBottom, b.skyBottom, t),
    accent = lerpArgb(a.accent, b.accent, t),
    textHi = lerpArgb(a.textHi, b.textHi, t),
    textLow = lerpArgb(a.textLow, b.textLow, t),
    cloud = lerpArgb(a.cloud, b.cloud, t),
    precip = lerpArgb(a.precip, b.precip, t),
    orb = lerpArgb(a.orb, b.orb, t),
    orbGlow = lerpArgb(a.orbGlow, b.orbGlow, t),
    star = lerpArgb(a.star, b.star, t),
)

/** 主题切换过渡：颜色与粒子密度同时平滑插值。 */
fun lerpWeatherTheme(a: WeatherTheme, b: WeatherTheme, t: Float): WeatherTheme {
    if (t >= 1f) return b
    if (t <= 0f) return a
    return b.copy(
        palette = lerpWeatherPalette(a.palette, b.palette, t),
        cloudAmount = lerpF(a.cloudAmount, b.cloudAmount, t),
        precipAmount = lerpF(a.precipAmount, b.precipAmount, t),
        fogAmount = lerpF(a.fogAmount, b.fogAmount, t),
        starAmount = lerpF(a.starAmount, b.starAmount, t),
        orbProgress = lerpF(a.orbProgress, b.orbProgress, t),
        orbAlpha = lerpF(a.orbAlpha, b.orbAlpha, t),
    )
}

/** 7 种天气 × 6 个时间段的程序化配色表。 */
object WeatherThemeCatalog {

    private data class PeriodBase(
        val top: Int,
        val mid: Int,
        val bottom: Int,
        val accent: Int,
        val orb: Int,
        val orbGlow: Int,
        val starAlpha: Float,
        val cloudTone: Int,
    )

    private data class ConditionMod(
        val tint: Int,
        val tintStrength: Float,
        val cloudAmount: Float,
        val precipitation: WeatherPrecipitation,
        val precipAmount: Float,
        val fogAmount: Float,
        val starMultiplier: Float,
        val lightning: Boolean,
        val orbAlpha: Float,
    )

    private val periods: Map<WeatherPeriod, PeriodBase> = mapOf(
        WeatherPeriod.DAWN to PeriodBase(
            top = 0xFF1B2A5B.toInt(), mid = 0xFF6C4A7A.toInt(), bottom = 0xFFF2A65A.toInt(),
            accent = 0xFFFFD9A0.toInt(), orb = 0xFFFFE7A8.toInt(), orbGlow = 0xFFFFC078.toInt(),
            starAlpha = 0.35f, cloudTone = 0xFFE7B9A4.toInt(),
        ),
        WeatherPeriod.MORNING to PeriodBase(
            top = 0xFF2F80ED.toInt(), mid = 0xFF6CB8F6.toInt(), bottom = 0xFFD6F0FF.toInt(),
            accent = 0xFFFFF1C1.toInt(), orb = 0xFFFFF3B0.toInt(), orbGlow = 0xFFFFE08A.toInt(),
            starAlpha = 0f, cloudTone = 0xFFFFFFFF.toInt(),
        ),
        WeatherPeriod.NOON to PeriodBase(
            top = 0xFF1E88E5.toInt(), mid = 0xFF56B4F5.toInt(), bottom = 0xFFBDE9FF.toInt(),
            accent = 0xFFEAF7FF.toInt(), orb = 0xFFFFFDE7.toInt(), orbGlow = 0xFFFFF59D.toInt(),
            starAlpha = 0f, cloudTone = 0xFFFFFFFF.toInt(),
        ),
        WeatherPeriod.AFTERNOON to PeriodBase(
            top = 0xFF2C6FB7.toInt(), mid = 0xFF6FA8DC.toInt(), bottom = 0xFFFFD9A0.toInt(),
            accent = 0xFFFFE7C2.toInt(), orb = 0xFFFFF3B0.toInt(), orbGlow = 0xFFFFD180.toInt(),
            starAlpha = 0f, cloudTone = 0xFFFFF2E0.toInt(),
        ),
        WeatherPeriod.DUSK to PeriodBase(
            top = 0xFF1A1F4D.toInt(), mid = 0xFF7B3F6E.toInt(), bottom = 0xFFF08A5D.toInt(),
            accent = 0xFFFFC29B.toInt(), orb = 0xFFFFB877.toInt(), orbGlow = 0xFFFF8A50.toInt(),
            starAlpha = 0.45f, cloudTone = 0xFFF3C0B0.toInt(),
        ),
        WeatherPeriod.NIGHT to PeriodBase(
            top = 0xFF050B1C.toInt(), mid = 0xFF0E1B3D.toInt(), bottom = 0xFF1B2A55.toInt(),
            accent = 0xFFBCD4FF.toInt(), orb = 0xFFF2F5FF.toInt(), orbGlow = 0xFF9FC4FF.toInt(),
            starAlpha = 1f, cloudTone = 0xFF3A4666.toInt(),
        ),
    )

    private val conditionMods: Map<WeatherCondition, ConditionMod> = mapOf(
        WeatherCondition.CLEAR to ConditionMod(
            tint = 0xFF8FA3B8.toInt(), tintStrength = 0f,
            cloudAmount = 0.12f, precipitation = WeatherPrecipitation.NONE, precipAmount = 0f,
            fogAmount = 0f, starMultiplier = 1f, lightning = false, orbAlpha = 1f,
        ),
        WeatherCondition.PARTLY_CLOUDY to ConditionMod(
            tint = 0xFF8FA3B8.toInt(), tintStrength = 0.15f,
            cloudAmount = 0.5f, precipitation = WeatherPrecipitation.NONE, precipAmount = 0f,
            fogAmount = 0f, starMultiplier = 0.45f, lightning = false, orbAlpha = 0.85f,
        ),
        WeatherCondition.CLOUDY to ConditionMod(
            tint = 0xFF7C8A99.toInt(), tintStrength = 0.45f,
            cloudAmount = 0.95f, precipitation = WeatherPrecipitation.NONE, precipAmount = 0f,
            fogAmount = 0.05f, starMultiplier = 0f, lightning = false, orbAlpha = 0.35f,
        ),
        WeatherCondition.RAIN to ConditionMod(
            tint = 0xFF4A5A6B.toInt(), tintStrength = 0.55f,
            cloudAmount = 1f, precipitation = WeatherPrecipitation.RAIN, precipAmount = 0.7f,
            fogAmount = 0.1f, starMultiplier = 0f, lightning = false, orbAlpha = 0.15f,
        ),
        WeatherCondition.SNOW to ConditionMod(
            tint = 0xFFC0CAD6.toInt(), tintStrength = 0.4f,
            cloudAmount = 0.85f, precipitation = WeatherPrecipitation.SNOW, precipAmount = 0.8f,
            fogAmount = 0.05f, starMultiplier = 0f, lightning = false, orbAlpha = 0.25f,
        ),
        WeatherCondition.THUNDERSTORM to ConditionMod(
            tint = 0xFF262F3D.toInt(), tintStrength = 0.65f,
            cloudAmount = 1f, precipitation = WeatherPrecipitation.RAIN, precipAmount = 1f,
            fogAmount = 0.08f, starMultiplier = 0f, lightning = true, orbAlpha = 0.1f,
        ),
        WeatherCondition.FOG to ConditionMod(
            tint = 0xFFAAB4BA.toInt(), tintStrength = 0.55f,
            cloudAmount = 0.35f, precipitation = WeatherPrecipitation.NONE, precipAmount = 0f,
            fogAmount = 1f, starMultiplier = 0f, lightning = false, orbAlpha = 0.2f,
        ),
    )

    /** 生成指定天气与时间段的主题（不含低端机标记，由调用方叠加）。 */
    fun themeFor(condition: WeatherCondition, period: WeatherPeriod): WeatherTheme {
        val base = periods.getValue(period)
        val mod = conditionMods.getValue(condition)

        val skyTop = lerpArgb(base.top, mod.tint, mod.tintStrength)
        val skyMid = lerpArgb(base.mid, mod.tint, mod.tintStrength)
        val skyBottom = lerpArgb(base.bottom, mod.tint, mod.tintStrength * 0.85f)
        val cloudTone = if (mod.tintStrength > 0.3f) {
            lerpArgb(base.cloudTone, 0xFFD7DEE6.toInt(), 0.35f)
        } else {
            base.cloudTone
        }
        val isMoon = period == WeatherPeriod.NIGHT
        val starAmount = (base.starAlpha * mod.starMultiplier).coerceIn(0f, 1f)

        return WeatherTheme(
            condition = condition,
            period = period,
            palette = WeatherPalette(
                skyTop = skyTop,
                skyMid = skyMid,
                skyBottom = skyBottom,
                accent = base.accent,
                textHi = 0xFFFFFFFF.toInt(),
                textLow = lerpArgb(0xFFFFFFFF.toInt(), 0xFFDCE8F7.toInt(), 0.35f),
                cloud = cloudTone,
                precip = if (mod.precipitation == WeatherPrecipitation.SNOW) 0xFFFFFFFF.toInt() else 0xFFCFE3F7.toInt(),
                orb = base.orb,
                orbGlow = base.orbGlow,
                star = 0xFFFFFFFF.toInt(),
            ),
            cloudAmount = mod.cloudAmount,
            precipitation = mod.precipitation,
            precipAmount = mod.precipAmount,
            fogAmount = mod.fogAmount,
            starAmount = starAmount,
            lightning = mod.lightning,
            orb = if (isMoon) WeatherOrb.MOON else WeatherOrb.SUN,
            orbProgress = 0.5f,
            orbAlpha = mod.orbAlpha,
        )
    }
}

/** 某设备档位下的粒子预算：低端机减半，保证 60fps 与内存占用。 */
data class WeatherParticleBudget(
    val rain: Int,
    val snow: Int,
    val stars: Int,
    val clouds: Int,
    val fogBands: Int,
)

object WeatherThemeResolver {

    fun budgetFor(lowEnd: Boolean): WeatherParticleBudget =
        if (lowEnd) WeatherParticleBudget(rain = 70, snow = 55, stars = 50, clouds = 5, fogBands = 3)
        else WeatherParticleBudget(rain = 150, snow = 110, stars = 110, clouds = 8, fogBands = 5)

    /** 主题切换过渡时长（毫秒），低于 500ms 的响应要求。 */
    const val TRANSITION_MS = 450

    /**
     * 解析当前主题：
     * - manual 非空：手动主题优先（忽略实时天气与时间）
     * - 否则自动跟随天气代码与当前时段
     */
    fun resolve(
        weatherCode: Int?,
        hour: Int,
        minute: Int,
        manual: WeatherOverride? = null,
        lowEnd: Boolean = false,
    ): WeatherTheme {
        val condition = manual?.condition ?: WeatherCondition.fromWmo(weatherCode ?: 0)
        val period = manual?.period ?: WeatherPeriod.fromHour(hour)
        val base = WeatherThemeCatalog.themeFor(condition, period)
        return base.copy(
            orbProgress = if (manual != null) 0.5f else period.progressAt(hour, minute),
            lowEnd = lowEnd,
        )
    }
}

/** 手动主题持久化编码（如 "RAIN:DUSK"）。 */
fun WeatherOverride.encode(): String = "${condition.name}:${period.name}"

fun decodeWeatherOverride(text: String?): WeatherOverride? {
    if (text.isNullOrBlank()) return null
    val parts = text.split(':')
    if (parts.size != 2) return null
    val condition = runCatching { WeatherCondition.valueOf(parts[0]) }.getOrNull() ?: return null
    val period = runCatching { WeatherPeriod.valueOf(parts[1]) }.getOrNull() ?: return null
    return WeatherOverride(condition, period)
}
