package cn.stickykee.weathertheme.theme

/**
 * 7 种天气 × 6 个时段 = 42 套主题的程序化配色表。
 * 不依赖任何位图资源，全部由渐变色 + Canvas 矢量绘制生成，保证 APK 体积小、任意分辨率清晰。
 */
object ThemeCatalog {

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
        val precipitation: Precipitation,
        val precipAmount: Float,
        val fogAmount: Float,
        val starMultiplier: Float,
        val lightning: Boolean,
        val orbAlpha: Float,
        val orbKind: OrbKind,
    )

    private val periods: Map<TimePeriod, PeriodBase> = mapOf(
        TimePeriod.DAWN to PeriodBase(
            top = 0xFF1B2A5B.toInt(), mid = 0xFF6C4A7A.toInt(), bottom = 0xFFF2A65A.toInt(),
            accent = 0xFFFFD9A0.toInt(), orb = 0xFFFFE7A8.toInt(), orbGlow = 0xFFFFC078.toInt(),
            starAlpha = 0.35f, cloudTone = 0xFFE7B9A4.toInt(),
        ),
        TimePeriod.MORNING to PeriodBase(
            top = 0xFF2F80ED.toInt(), mid = 0xFF6CB8F6.toInt(), bottom = 0xFFD6F0FF.toInt(),
            accent = 0xFFFFF1C1.toInt(), orb = 0xFFFFF3B0.toInt(), orbGlow = 0xFFFFE08A.toInt(),
            starAlpha = 0f, cloudTone = 0xFFFFFFFF.toInt(),
        ),
        TimePeriod.NOON to PeriodBase(
            top = 0xFF1E88E5.toInt(), mid = 0xFF56B4F5.toInt(), bottom = 0xFFBDE9FF.toInt(),
            accent = 0xFFEAF7FF.toInt(), orb = 0xFFFFFDE7.toInt(), orbGlow = 0xFFFFF59D.toInt(),
            starAlpha = 0f, cloudTone = 0xFFFFFFFF.toInt(),
        ),
        TimePeriod.AFTERNOON to PeriodBase(
            top = 0xFF2C6FB7.toInt(), mid = 0xFF6FA8DC.toInt(), bottom = 0xFFFFD9A0.toInt(),
            accent = 0xFFFFE7C2.toInt(), orb = 0xFFFFF3B0.toInt(), orbGlow = 0xFFFFD180.toInt(),
            starAlpha = 0f, cloudTone = 0xFFFFF2E0.toInt(),
        ),
        TimePeriod.DUSK to PeriodBase(
            top = 0xFF1A1F4D.toInt(), mid = 0xFF7B3F6E.toInt(), bottom = 0xFFF08A5D.toInt(),
            accent = 0xFFFFC29B.toInt(), orb = 0xFFFFB877.toInt(), orbGlow = 0xFFFF8A50.toInt(),
            starAlpha = 0.45f, cloudTone = 0xFFF3C0B0.toInt(),
        ),
        TimePeriod.NIGHT to PeriodBase(
            top = 0xFF050B1C.toInt(), mid = 0xFF0E1B3D.toInt(), bottom = 0xFF1B2A55.toInt(),
            accent = 0xFFBCD4FF.toInt(), orb = 0xFFF2F5FF.toInt(), orbGlow = 0xFF9FC4FF.toInt(),
            starAlpha = 1f, cloudTone = 0xFF3A4666.toInt(),
        ),
    )

    private val conditionMods: Map<WeatherCondition, ConditionMod> = mapOf(
        WeatherCondition.CLEAR to ConditionMod(
            tint = 0xFF8FA3B8.toInt(), tintStrength = 0f,
            cloudAmount = 0.12f, precipitation = Precipitation.NONE, precipAmount = 0f,
            fogAmount = 0f, starMultiplier = 1f, lightning = false, orbAlpha = 1f,
            orbKind = OrbKind.SUN,
        ),
        WeatherCondition.PARTLY_CLOUDY to ConditionMod(
            tint = 0xFF8FA3B8.toInt(), tintStrength = 0.15f,
            cloudAmount = 0.5f, precipitation = Precipitation.NONE, precipAmount = 0f,
            fogAmount = 0f, starMultiplier = 0.45f, lightning = false, orbAlpha = 0.85f,
            orbKind = OrbKind.SUN,
        ),
        WeatherCondition.CLOUDY to ConditionMod(
            tint = 0xFF7C8A99.toInt(), tintStrength = 0.45f,
            cloudAmount = 0.95f, precipitation = Precipitation.NONE, precipAmount = 0f,
            fogAmount = 0.05f, starMultiplier = 0f, lightning = false, orbAlpha = 0.35f,
            orbKind = OrbKind.SUN,
        ),
        WeatherCondition.RAIN to ConditionMod(
            tint = 0xFF4A5A6B.toInt(), tintStrength = 0.55f,
            cloudAmount = 1f, precipitation = Precipitation.RAIN, precipAmount = 0.7f,
            fogAmount = 0.1f, starMultiplier = 0f, lightning = false, orbAlpha = 0.15f,
            orbKind = OrbKind.SUN,
        ),
        WeatherCondition.SNOW to ConditionMod(
            tint = 0xFFC0CAD6.toInt(), tintStrength = 0.4f,
            cloudAmount = 0.85f, precipitation = Precipitation.SNOW, precipAmount = 0.8f,
            fogAmount = 0.05f, starMultiplier = 0f, lightning = false, orbAlpha = 0.25f,
            orbKind = OrbKind.SUN,
        ),
        WeatherCondition.THUNDERSTORM to ConditionMod(
            tint = 0xFF262F3D.toInt(), tintStrength = 0.65f,
            cloudAmount = 1f, precipitation = Precipitation.RAIN, precipAmount = 1f,
            fogAmount = 0.08f, starMultiplier = 0f, lightning = true, orbAlpha = 0.1f,
            orbKind = OrbKind.SUN,
        ),
        WeatherCondition.FOG to ConditionMod(
            tint = 0xFFAAB4BA.toInt(), tintStrength = 0.55f,
            cloudAmount = 0.35f, precipitation = Precipitation.NONE, precipAmount = 0f,
            fogAmount = 1f, starMultiplier = 0f, lightning = false, orbAlpha = 0.2f,
            orbKind = OrbKind.SUN,
        ),
    )

    /** 生成指定天气与时间段的主题（不含低端机标记，由调用方叠加）。 */
    fun themeFor(condition: WeatherCondition, period: TimePeriod): ThemeSpec {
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
        val textHi = 0xFFFFFFFF.toInt()
        val textLow = lerpArgb(0xFFFFFFFF.toInt(), 0xFFDCE8F7.toInt(), 0.35f)
        val panel = 0x33FFFFFF

        val isMoon = period == TimePeriod.NIGHT
        val starAmount = (base.starAlpha * mod.starMultiplier).coerceIn(0f, 1f)

        return ThemeSpec(
            condition = condition,
            period = period,
            palette = ThemePalette(
                skyTop = skyTop,
                skyMid = skyMid,
                skyBottom = skyBottom,
                accent = base.accent,
                textHi = textHi,
                textLow = textLow,
                cloud = cloudTone,
                precip = if (mod.precipitation == Precipitation.SNOW) 0xFFFFFFFF.toInt() else 0xFFCFE3F7.toInt(),
                orb = if (isMoon) base.orb else base.orb,
                orbGlow = base.orbGlow,
                star = 0xFFFFFFFF.toInt(),
                panel = panel,
            ),
            cloudAmount = mod.cloudAmount,
            precipitation = mod.precipitation,
            precipAmount = mod.precipAmount,
            fogAmount = mod.fogAmount,
            starAmount = starAmount,
            lightning = mod.lightning,
            orbKind = if (isMoon) OrbKind.MOON else OrbKind.SUN,
            orbProgress = 0.5f,
            orbAlpha = mod.orbAlpha,
        )
    }
}
