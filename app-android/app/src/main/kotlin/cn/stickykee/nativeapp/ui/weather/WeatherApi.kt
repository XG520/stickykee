package cn.stickykee.nativeapp.ui.weather

import cn.stickykee.nativeapp.common.weather.WeatherMetrics
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** 一次天气快照（Open-Meteo 当前天气 + 当日高低温 + 日出日落）。 */
data class WeatherSnapshot(
    val temperature: Double,
    val apparentTemperature: Double,
    val humidity: Int,
    val rain: Double,
    val showers: Double,
    val snowfall: Double,
    val precipitation: Double,
    val cloudCover: Double,
    val windSpeed: Double,
    val windDirection: Double,
    val windGusts: Double,
    val visibility: Double,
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
) {
    fun toMetrics(): WeatherMetrics = WeatherMetrics(
        temperature = temperature,
        apparentTemperature = apparentTemperature,
        humidity = humidity,
        rain = rain,
        showers = showers,
        snowfall = snowfall,
        precipitation = precipitation,
        cloudCover = cloudCover,
        windSpeed = windSpeed,
        windDirection = windDirection,
        windGusts = windGusts,
        visibility = visibility,
        weatherCode = weatherCode,
    )

    fun toJson(): String = JSONObject().apply {
        put("temperature", temperature)
        put("apparentTemperature", apparentTemperature)
        put("humidity", humidity)
        put("rain", rain)
        put("showers", showers)
        put("snowfall", snowfall)
        put("precipitation", precipitation)
        put("cloudCover", cloudCover)
        put("windSpeed", windSpeed)
        put("windDirection", windDirection)
        put("windGusts", windGusts)
        put("visibility", visibility)
        put("weatherCode", weatherCode)
        put("isDay", isDay)
        put("tempMax", tempMax)
        put("tempMin", tempMin)
        put("sunrise", sunrise)
        put("sunset", sunset)
        put("timezone", timezone)
        put("latitude", latitude)
        put("longitude", longitude)
        put("placeName", placeName)
        put("updatedAtMillis", updatedAtMillis)
    }.toString()

    companion object {
        fun fromJson(raw: String?): WeatherSnapshot? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val o = JSONObject(raw)
                WeatherSnapshot(
                    temperature = o.optDouble("temperature", 0.0),
                    apparentTemperature = o.optDouble("apparentTemperature", 0.0),
                    humidity = o.optInt("humidity", 0),
                    rain = o.optDouble("rain", 0.0),
                    showers = o.optDouble("showers", 0.0),
                    snowfall = o.optDouble("snowfall", 0.0),
                    precipitation = o.optDouble("precipitation", 0.0),
                    cloudCover = o.optDouble("cloudCover", 10.0),
                    windSpeed = o.optDouble("windSpeed", 0.0),
                    windDirection = o.optDouble("windDirection", 0.0),
                    windGusts = o.optDouble("windGusts", 0.0),
                    visibility = o.optDouble("visibility", 10000.0),
                    weatherCode = o.optInt("weatherCode", 0),
                    isDay = o.optBoolean("isDay", true),
                    tempMax = o.optDouble("tempMax", 0.0),
                    tempMin = o.optDouble("tempMin", 0.0),
                    sunrise = o.optString("sunrise", ""),
                    sunset = o.optString("sunset", ""),
                    timezone = o.optString("timezone", ""),
                    latitude = o.optDouble("latitude", 0.0),
                    longitude = o.optDouble("longitude", 0.0),
                    placeName = o.optString("placeName", ""),
                    updatedAtMillis = o.optLong("updatedAtMillis", 0L),
                )
            }.getOrNull()
        }
    }
}

/**
 * 免费公开天气 API（Open-Meteo，无需 API Key）+ BigDataCloud 免费逆地理编码。
 * 请求字段对齐开源项目 Web Weather，用于驱动粒子数量/风力/云量/雾浓度/冰雹/沙尘。
 */
object WeatherApi {

    private const val FORECAST_URL = "https://api.open-meteo.com/v1/forecast"
    private const val REVERSE_GEOCODE_URL = "https://api.bigdatacloud.net/data/reverse-geocode-client"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 10_000

    fun fetchWeather(latitude: Double, longitude: Double, placeName: String = ""): Result<WeatherSnapshot> =
        runCatching {
            val lat = String.format(Locale.US, "%.4f", latitude)
            val lon = String.format(Locale.US, "%.4f", longitude)
            val url = "$FORECAST_URL?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,apparent_temperature,relative_humidity_2m,rain,showers,snowfall,precipitation," +
                "weather_code,cloud_cover,wind_speed_10m,wind_direction_10m,wind_gusts_10m,visibility,is_day" +
                "&daily=temperature_2m_max,temperature_2m_min,sunrise,sunset" +
                "&timezone=auto&forecast_days=1"
            val root = JSONObject(httpGet(url))
            val current = root.getJSONObject("current")
            val daily = root.optJSONObject("daily")
            val normalizedPlace = placeName.ifBlank { reverseGeocode(latitude, longitude) }
            WeatherSnapshot(
                temperature = current.optDouble("temperature_2m", 0.0),
                apparentTemperature = current.optDouble("apparent_temperature", 0.0),
                humidity = current.optInt("relative_humidity_2m", 0),
                rain = current.optDouble("rain", 0.0),
                showers = current.optDouble("showers", 0.0),
                snowfall = current.optDouble("snowfall", 0.0),
                precipitation = current.optDouble("precipitation", 0.0),
                cloudCover = current.optDouble("cloud_cover", 10.0),
                windSpeed = current.optDouble("wind_speed_10m", 0.0),
                windDirection = current.optDouble("wind_direction_10m", 0.0),
                windGusts = current.optDouble("wind_gusts_10m", 0.0),
                visibility = current.optDouble("visibility", 10_000.0),
                weatherCode = current.optInt("weather_code", 0),
                isDay = current.optInt("is_day", 1) == 1,
                tempMax = daily?.optJSONArray("temperature_2m_max")?.optDouble(0, 0.0) ?: 0.0,
                tempMin = daily?.optJSONArray("temperature_2m_min")?.optDouble(0, 0.0) ?: 0.0,
                sunrise = daily?.optJSONArray("sunrise")?.optString(0).orEmpty(),
                sunset = daily?.optJSONArray("sunset")?.optString(0).orEmpty(),
                timezone = root.optString("timezone", "auto"),
                latitude = latitude,
                longitude = longitude,
                placeName = normalizedPlace,
                updatedAtMillis = System.currentTimeMillis(),
            )
        }

    private fun reverseGeocode(latitude: Double, longitude: Double): String {
        val lat = String.format(Locale.US, "%.4f", latitude)
        val lon = String.format(Locale.US, "%.4f", longitude)
        return runCatching {
            val url = "$REVERSE_GEOCODE_URL?latitude=$lat&longitude=$lon&localityLanguage=zh"
            val json = JSONObject(httpGet(url))
            val locality = json.optString("locality").trim()
            val city = json.optString("city").trim()
            val subdivision = json.optString("principalSubdivision").trim()
            val country = json.optString("countryName").trim()
            listOf(locality, city, subdivision, country)
                .firstOrNull { it.isNotEmpty() && it != "未知" }
                ?: String.format(Locale.US, "%.2f°, %.2f°", latitude, longitude)
        }.getOrElse { String.format(Locale.US, "%.2f°, %.2f°", latitude, longitude) }
    }

    private fun httpGet(urlText: String): String {
        var connection: HttpURLConnection? = null
        try {
            val url = URL(urlText)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "StickyKeeWeatherTheme/1.0")
            }
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection?.disconnect()
        }
    }
}

/** 定位（原生 LocationManager，不依赖 Google Play Services）。 */
object WeatherLocationProvider {

    data class LatLon(val latitude: Double, val longitude: Double)

    val DEFAULT_LOCATION = LatLon(31.2304, 121.4737)
    const val DEFAULT_PLACE = "默认位置（上海）"
}
