package cn.stickykee.nativeapp.common.weather

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 即将推送到小米手环的天气数据（已做边界/异常值清洗）。
 * 字段语义与小米手环 type 10 天气协议一致，便于纯 JVM 单测。
 */
data class BandWeatherPayload(
    val place: String,
    val temperatureC: Int,
    val humidity: Int,
    val windSpeedMs: Double,
    val windBeaufort: Int,
    val windDirection: Int,
    val wmoCode: Int,
    val conditionCode: Int,
    val tempMax: Int,
    val tempMin: Int,
    val sunrise: String,
    val sunset: String,
    val uv: Int = 0,
    val aqi: Int = 0,
    val pressureHpa: Int = 0,
) {
    val locationKey: String get() = BandWeatherFormatter.locationKey(place)
}

/** 天气数据清洗、条件码映射与手环协议参数归一化。 */
object BandWeatherFormatter {
    const val DEFAULT_PLACE = "当前位置"
    const val DEFAULT_SUNRISE = "06:00"
    const val DEFAULT_SUNSET = "18:00"
    private const val MAX_PLACE_LENGTH = 32
    private val HHMM_REGEX = Regex("^\\d{2}:\\d{2}$")

    /** 与 Gadgetbridge `getLocationKey` 对齐：`accu:<abs(hashCode) % 1000000>`。 */
    fun locationKey(place: String): String {
        val h = place.hashCode().toLong()
        return "accu:${abs(h) % 1_000_000L}"
    }

    /** 蒲福风级 0-12 级。 */
    fun beaufort(windSpeedMs: Double): Int {
        val v = sanitizeWindSpeed(windSpeedMs)
        return when {
            v < 0.3 -> 0
            v < 1.6 -> 1
            v < 3.4 -> 2
            v < 5.5 -> 3
            v < 8.0 -> 4
            v < 10.8 -> 5
            v < 13.9 -> 6
            v < 17.2 -> 7
            v < 20.8 -> 8
            v < 24.5 -> 9
            v < 28.5 -> 10
            v < 32.7 -> 11
            else -> 12
        }
    }

    /**
     * Open-Meteo WMO 天气码 → 小米手环天气图标条件码。
     * 与 `XiaomiWeatherConditions` 对齐；未知值回退多云(1)，避免设备不认识的 >33 条件码。
     */
    fun wmoToXiaomiCondition(wmoCode: Int): Int = when (wmoCode) {
        0 -> 0 // 晴
        1, 2 -> 1 // 多云
        3 -> 2 // 阴
        45, 48 -> 18 // 雾/霾
        51, 53, 55, 56, 57 -> 7 // 小雨/冻雨
        61, 63, 65, 66, 67 -> 8 // 中到大雨
        71, 73, 75, 77 -> 15 // 降雪
        80, 81, 82 -> 3 // 阵雨
        85, 86 -> 13 // 阵雪
        95 -> 4 // 雷暴
        96, 99 -> 5 // 冰雹
        else -> 1
    }

    /**
     * 清洗原始天气数据。任何缺失/NaN/越界字段都会被收敛到安全范围，
     * 保证手环协议不会因脏数据发送非法值或格式化异常。
     */
    fun normalize(
        place: String?,
        temperatureC: Double,
        humidity: Int,
        windSpeedMs: Double,
        windDirection: Double,
        wmoCode: Int,
        tempMax: Double,
        tempMin: Double,
        sunrise: String?,
        sunset: String?,
        uv: Int = 0,
        aqi: Int = 0,
        pressureHpa: Double = 0.0,
    ): BandWeatherPayload {
        val cleanPlace = place?.trim()?.take(MAX_PLACE_LENGTH)?.ifBlank { DEFAULT_PLACE } ?: DEFAULT_PLACE
        val temp = sanitizeTemperature(temperatureC)
        var maxTemp = if (tempMax.isFinite()) sanitizeTemperature(tempMax) else temp
        var minTemp = if (tempMin.isFinite()) sanitizeTemperature(tempMin) else temp
        // 高低温缺失（都是 0 且当前温度非 0）时回退当前温度
        if (maxTemp == 0 && minTemp == 0 && temp != 0) {
            maxTemp = temp
            minTemp = temp
        }
        if (maxTemp < minTemp) {
            val t = maxTemp
            maxTemp = minTemp
            minTemp = t
        }
        val wind = sanitizeWindSpeed(windSpeedMs)
        val dir = if (windDirection.isFinite()) {
            (((windDirection.roundToInt() % 360) + 360) % 360)
        } else {
            0
        }
        val cleanCode = if (wmoCode in 0..99) wmoCode else 0
        return BandWeatherPayload(
            place = cleanPlace,
            temperatureC = temp,
            humidity = humidity.coerceIn(0, 100),
            windSpeedMs = wind,
            windBeaufort = beaufort(wind),
            windDirection = dir,
            wmoCode = cleanCode,
            conditionCode = wmoToXiaomiCondition(cleanCode),
            tempMax = maxTemp,
            tempMin = minTemp,
            sunrise = normalizeTime(sunrise, DEFAULT_SUNRISE),
            sunset = normalizeTime(sunset, DEFAULT_SUNSET),
            uv = uv.coerceIn(0, 15),
            aqi = aqi.coerceIn(0, 500),
            pressureHpa = if (pressureHpa.isFinite()) pressureHpa.roundToInt().coerceIn(0, 1200) else 0,
        )
    }

    fun normalizeTime(raw: String?, fallback: String): String {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return fallback
        val hhmm = if (s.contains('T')) s.substringAfter('T').take(5) else s.take(5)
        if (!HHMM_REGEX.matches(hhmm)) return fallback
        val hour = hhmm.substring(0, 2).toIntOrNull() ?: return fallback
        val minute = hhmm.substring(3, 5).toIntOrNull() ?: return fallback
        return if (hour in 0..23 && minute in 0..59) hhmm else fallback
    }

    private fun sanitizeTemperature(v: Double): Int =
        if (v.isFinite()) v.roundToInt().coerceIn(-60, 60) else 0

    private fun sanitizeWindSpeed(v: Double): Double =
        if (v.isFinite()) v.coerceIn(0.0, 60.0) else 0.0
}