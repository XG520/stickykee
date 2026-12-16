package cn.stickykee.weathertheme.data

import cn.stickykee.weathertheme.theme.ThemeOverride
import cn.stickykee.weathertheme.theme.TimePeriod
import cn.stickykee.weathertheme.theme.WeatherCondition

/** 一次天气快照（Open-Meteo 当前天气 + 当日高低温 + 日出日落）。 */
data class WeatherSnapshot(
    val temperature: Double,
    val apparentTemperature: Double,
    val humidity: Int,
    val windSpeed: Double,
    val weatherCode: Int,
    val isDay: Boolean,
    val tempMax: Double,
    val tempMin: Double,
    val sunrise: String,
    val sunset: String,
    val timezone: String,
    val latitude: Double,
    val longitude: Double,
    val placeName: String,
    val updatedAtMillis: Long,
)

/** 主题偏好：默认自动模式；手动模式下使用选定的天气 × 时段。 */
data class ThemeSettings(
    val auto: Boolean = true,
    val override: ThemeOverride? = null,
)

/**
 * 刷新策略（纯逻辑，可单测）：
 * 每 30 分钟刷新一次；数据缺失或距上次成功刷新达到间隔即视为过期。
 */
object RefreshPolicy {
    const val INTERVAL_MS: Long = 30L * 60L * 1000L

    fun isStale(lastUpdatedMillis: Long, nowMillis: Long): Boolean =
        lastUpdatedMillis <= 0L || nowMillis - lastUpdatedMillis >= INTERVAL_MS

    fun nextRefreshAt(lastUpdatedMillis: Long): Long =
        if (lastUpdatedMillis <= 0L) 0L else lastUpdatedMillis + INTERVAL_MS
}

/** 手动主题在偏好里的编码（如 "RAIN:DUSK"），纯逻辑便于测试与持久化。 */
fun ThemeOverride.encode(): String = "${condition.name}:${period.name}"

fun decodeThemeOverride(text: String?): ThemeOverride? {
    if (text.isNullOrBlank()) return null
    val parts = text.split(':')
    if (parts.size != 2) return null
    val condition = runCatching { WeatherCondition.valueOf(parts[0]) }.getOrNull() ?: return null
    val period = runCatching { TimePeriod.valueOf(parts[1]) }.getOrNull() ?: return null
    return ThemeOverride(condition, period)
}
