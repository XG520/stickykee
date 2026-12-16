package cn.stickykee.weathertheme.data

import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * 免费公开天气 API（Open-Meteo，无需 API Key）+ BigDataCloud 免费逆地理编码。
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
                "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,is_day,wind_speed_10m" +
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
                windSpeed = current.optDouble("wind_speed_10m", 0.0),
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

    /** 逆地理编码获取中文地名；失败时退回经纬度文案。 */
    fun reverseGeocode(latitude: Double, longitude: Double): String {
        val lat = String.format(Locale.US, "%.4f", latitude)
        val lon = String.format(Locale.US, "%.4f", longitude)
        return runCatching {
            val url = "$REVERSE_GEOCODE_URL?latitude=$lat&longitude=$lon&localityLanguage=zh"
            val json = JSONObject(httpGet(url))
            val locality = json.optString("locality").trim()
            val city = json.optString("city").trim()
            val subdivision = json.optString("principalSubdivision").trim()
            val country = json.optString("countryName").trim()
            val candidates = listOf(locality, city, subdivision, country).filter { it.isNotEmpty() && it != "未知" }
            candidates.firstOrNull() ?: String.format(Locale.US, "%.2f°, %.2f°", latitude, longitude)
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
                setRequestProperty("User-Agent", "WeatherThemeAndroid/1.0")
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader: BufferedReader ->
                reader.readText()
            }
        } finally {
            connection?.disconnect()
        }
    }
}
