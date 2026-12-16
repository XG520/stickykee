package cn.stickykee.weathertheme.theme

/** 手动选定的主题（天气大类 + 时段）。 */
data class ThemeOverride(
    val condition: WeatherCondition,
    val period: TimePeriod,
)

/** 某设备档位下的粒子预算：低端机减半，保证 60fps 与内存占用。 */
data class ParticleBudget(
    val rain: Int,
    val snow: Int,
    val stars: Int,
    val clouds: Int,
    val fogBands: Int,
)

object ThemeResolver {

    fun budgetFor(lowEnd: Boolean): ParticleBudget =
        if (lowEnd) ParticleBudget(rain = 70, snow = 55, stars = 50, clouds = 5, fogBands = 3)
        else ParticleBudget(rain = 150, snow = 110, stars = 110, clouds = 8, fogBands = 5)

    /** 主题切换过渡时长（毫秒），低于需求要求的 500ms 响应上限。 */
    const val TRANSITION_MS = 450

    /**
     * 解析当前应展示的主题：
     * - manual 非空：手动主题优先（忽略实时天气与时间）
     * - 否则自动跟随实时天气代码与当前时段
     */
    fun resolve(
        weatherCode: Int?,
        hour: Int,
        minute: Int,
        manual: ThemeOverride? = null,
        lowEnd: Boolean = false,
    ): ThemeSpec {
        val condition = manual?.condition ?: WeatherCondition.fromWmo(weatherCode ?: 0)
        val period = manual?.period ?: TimePeriod.fromHour(hour)
        val base = ThemeCatalog.themeFor(condition, period)
        return base.copy(
            orbProgress = if (manual != null) 0.5f else period.progressAt(hour, minute),
            lowEnd = lowEnd,
        )
    }
}
