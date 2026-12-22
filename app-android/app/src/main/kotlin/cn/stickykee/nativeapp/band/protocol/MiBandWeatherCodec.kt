package cn.stickykee.nativeapp.band.protocol

import cn.stickykee.nativeapp.common.weather.BandWeatherPayload
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 小米手环 type 10 天气协议编码（对齐 Gadgetbridge XiaomiWeatherService）。
 *
 * 单地点推送顺序：
 * 1. 10/10 设置温度单位为摄氏度
 * 2. 10/7  添加天气位置（metadata.locationKey 与位置 code 一致）
 * 3. 10/6  设置位置列表
 * 4. 10/0  当前天气（仅 Weather.current）
 * 5. 10/1  当日预报（仅 Weather.forecast）
 */
object MiBandWeatherCodec {
    const val TYPE_WEATHER = 10
    const val SUBTYPE_CURRENT = 0
    const val SUBTYPE_DAILY_FORECAST = 1
    const val SUBTYPE_HOURLY_FORECAST = 2
    const val SUBTYPE_REQUEST_CONDITIONS = 3
    const val SUBTYPE_GET_LOCATIONS = 5
    const val SUBTYPE_SET_LOCATIONS = 6
    const val SUBTYPE_ADD_LOCATION = 7
    const val SUBTYPE_REMOVE_LOCATIONS = 8
    const val SUBTYPE_GET_PREFS = 9
    const val SUBTYPE_SET_PREFS = 10

    const val TEMPERATURE_SCALE_CELSIUS = 1

    data class EncodedWeatherCommand(
        val subtype: Int,
        val label: String,
        val bytes: ByteArray,
    )

    fun buildCommands(
        payload: BandWeatherPayload,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): List<EncodedWeatherCommand> {
        val publicationTimestamp = isoWithColon(nowMillis, timeZone)
        val sunriseIso = isoTimeToday(payload.sunrise, nowMillis, timeZone)
        val sunsetIso = isoTimeToday(payload.sunset, nowMillis, timeZone)

        val metadata = PbWriter()
            .string(1, publicationTimestamp)
            .string(2, "")
            .string(3, payload.place)
            .string(4, payload.locationKey)
            .bool(5, true)

        val location = PbWriter()
            .string(1, payload.locationKey)
            .string(2, payload.place)
        val locations = PbWriter().message(1, location)
        val prefs = PbWriter().varint(1, TEMPERATURE_SCALE_CELSIUS)

        val current = PbWriter()
            .message(1, metadata)
            .varint(2, payload.conditionCode)
            .message(3, unitValue(payload.temperatureC, "℃"))
            .message(4, unitValue(payload.humidity, "%"))
            .message(5, unitValue(payload.windDirection, payload.windBeaufort.toString()))
            .message(6, unitValue(payload.uv, ""))
            .message(7, unitValue(payload.aqi, "Unknown"))
            .message(8, PbWriter()) // 空 WeatherWarnings
            .float(9, payload.pressureHpa * 100f) // hPa -> Pa

        val conditionRange = range(payload.conditionCode, payload.conditionCode)
        val temperatureRange = range(payload.tempMin, payload.tempMax)
        val sunriseSunset = PbWriter().string(1, sunriseIso).string(2, sunsetIso)
        val entry = PbWriter()
            .message(1, unitValue(payload.aqi, "Unknown"))
            .message(2, conditionRange)
            .message(3, temperatureRange)
            .string(4, "℃")
            .message(5, sunriseSunset)
        val entries = PbWriter().message(1, entry)
        val forecast = PbWriter().message(1, metadata).message(2, entries)

        return listOf(
            EncodedWeatherCommand(
                SUBTYPE_SET_PREFS,
                "天气单位设置",
                command(SUBTYPE_SET_PREFS, PbWriter().message(6, prefs)),
            ),
            EncodedWeatherCommand(
                SUBTYPE_ADD_LOCATION,
                "添加天气位置",
                command(SUBTYPE_ADD_LOCATION, PbWriter().message(5, location)),
            ),
            EncodedWeatherCommand(
                SUBTYPE_SET_LOCATIONS,
                "设置天气位置列表",
                command(SUBTYPE_SET_LOCATIONS, PbWriter().message(4, locations)),
            ),
            EncodedWeatherCommand(
                SUBTYPE_CURRENT,
                "当前天气",
                command(SUBTYPE_CURRENT, PbWriter().message(1, current)),
            ),
            EncodedWeatherCommand(
                SUBTYPE_DAILY_FORECAST,
                "每日预报",
                command(SUBTYPE_DAILY_FORECAST, PbWriter().message(2, forecast)),
            ),
        )
    }

    private fun command(subtype: Int, weather: PbWriter): ByteArray =
        PbWriter()
            .varint(1, TYPE_WEATHER)
            .varint(2, subtype)
            .message(12, weather)
            .toByteArray()

    private fun unitValue(value: Int, unit: String): PbWriter =
        PbWriter().string(1, unit).sint(2, value.toLong())

    private fun range(from: Int, to: Int): PbWriter =
        PbWriter().sint(1, from.toLong()).sint(2, to.toLong())

    /** `yyyy-MM-dd'T'HH:mm:ss+08:00`（本地时区，偏移带冒号），对齐官方实现。 */
    fun isoWithColon(epochMillis: Long, timeZone: TimeZone = TimeZone.getDefault()): String {
        val raw = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US)
            .apply { this.timeZone = timeZone }
            .format(Date(epochMillis))
        return if (raw.length >= 5) raw.substring(0, raw.length - 2) + ":" + raw.substring(raw.length - 2) else raw
    }

    /** 把 `HH:mm` 组合成当天的完整 ISO 时间；非法时间返回空串。 */
    fun isoTimeToday(hhmm: String, nowMillis: Long, timeZone: TimeZone = TimeZone.getDefault()): String {
        val m = Regex("^(\\d{2}):(\\d{2})$").matchEntire(hhmm) ?: return ""
        val hour = m.groupValues[1].toIntOrNull() ?: return ""
        val minute = m.groupValues[2].toIntOrNull() ?: return ""
        if (hour !in 0..23 || minute !in 0..59) return ""
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            .apply { this.timeZone = timeZone }
            .format(Date(nowMillis))
        val offsetRaw = SimpleDateFormat("Z", Locale.US)
            .apply { this.timeZone = timeZone }
            .format(Date(nowMillis))
        val offset = if (offsetRaw.length >= 5) {
            offsetRaw.substring(0, offsetRaw.length - 2) + ":" + offsetRaw.substring(offsetRaw.length - 2)
        } else {
            offsetRaw
        }
        return "${date}T$hhmm:00$offset"
    }
}