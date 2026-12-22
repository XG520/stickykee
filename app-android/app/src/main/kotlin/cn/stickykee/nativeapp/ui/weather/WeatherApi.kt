package cn.stickykee.nativeapp.ui.weather

import cn.stickykee.nativeapp.common.weather.WeatherMetrics
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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
    val pressureMsl: Double = 0.0,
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

    fun toJson(): String = buildJsonObject {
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
        put("pressureMsl", pressureMsl)
    }.toString()

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        fun fromJson(raw: String?): WeatherSnapshot? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val o = json.parseToJsonElement(raw) as? JsonObject ?: return null
                WeatherSnapshot(
                    temperature = o.doubleOr("temperature", 0.0),
                    apparentTemperature = o.doubleOr("apparentTemperature", 0.0),
                    humidity = o.doubleOr("humidity", 0.0).toInt(),
                    rain = o.doubleOr("rain", 0.0),
                    showers = o.doubleOr("showers", 0.0),
                    snowfall = o.doubleOr("snowfall", 0.0),
                    precipitation = o.doubleOr("precipitation", 0.0),
                    cloudCover = o.doubleOr("cloudCover", 10.0),
                    windSpeed = o.doubleOr("windSpeed", 0.0),
                    windDirection = o.doubleOr("windDirection", 0.0),
                    windGusts = o.doubleOr("windGusts", 0.0),
                    visibility = o.doubleOr("visibility", 10000.0),
                    weatherCode = o.doubleOr("weatherCode", 0.0).toInt(),
                    isDay = o.boolOr("isDay", true),
                    tempMax = o.doubleOr("tempMax", 0.0),
                    tempMin = o.doubleOr("tempMin", 0.0),
                    sunrise = o.stringOr("sunrise", ""),
                    sunset = o.stringOr("sunset", ""),
                    timezone = o.stringOr("timezone", ""),
                    latitude = o.doubleOr("latitude", 0.0),
                    longitude = o.doubleOr("longitude", 0.0),
                    placeName = o.stringOr("placeName", ""),
                    updatedAtMillis = o.doubleOr("updatedAtMillis", 0.0).toLong(),
                    pressureMsl = o.doubleOr("pressureMsl", 0.0),
                )
            }.getOrNull()
        }
    }
}

private fun JsonObject.doubleOr(key: String, default: Double): Double = runCatching {
    (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.takeIf { it.isFinite() }
}.getOrNull() ?: default

private fun JsonObject.stringOr(key: String, default: String): String =
    runCatching { (this[key] as? JsonPrimitive)?.contentOrNull }.getOrNull() ?: default

private fun JsonObject.boolOr(key: String, default: Boolean): Boolean = runCatching {
    val p = this[key] as? JsonPrimitive ?: return default
    when (p.contentOrNull?.lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> default
    }
}.getOrDefault(default)

/**
 * 免费公开天气 API（Open-Meteo，无需 API Key）+ BigDataCloud 免费逆地理编码。
 * 请求字段对齐开源项目 Web Weather，用于驱动粒子数量/风力/云量/雾浓度/冰雹/沙尘。
 */
object WeatherApi {

    private const val FORECAST_URL = "https://api.open-meteo.com/v1/forecast"
    private const val REVERSE_GEOCODE_URL = "https://api.bigdatacloud.net/data/reverse-geocode-client"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 10_000
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** 纯函数：解析 Open-Meteo 预报响应，便于单测异常/缺失字段场景。 */
    fun parseForecast(
        raw: String,
        latitude: Double,
        longitude: Double,
        placeName: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): WeatherSnapshot? = runCatching {
        val root = json.parseToJsonElement(raw) as? JsonObject ?: return null
        val current = root["current"] as? JsonObject ?: return null
        val daily = root["daily"] as? JsonObject
        fun dailyAt(key: String, index: Int = 0): String? =
            (daily?.get(key) as? JsonArray)?.getOrNull(index)?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }

        WeatherSnapshot(
            temperature = current.doubleOr("temperature_2m", 0.0),
            apparentTemperature = current.doubleOr("apparent_temperature", 0.0),
            humidity = current.doubleOr("relative_humidity_2m", 0.0).toInt(),
            rain = current.doubleOr("rain", 0.0),
            showers = current.doubleOr("showers", 0.0),
            snowfall = current.doubleOr("snowfall", 0.0),
            precipitation = current.doubleOr("precipitation", 0.0),
            cloudCover = current.doubleOr("cloud_cover", 10.0),
            windSpeed = current.doubleOr("wind_speed_10m", 0.0),
            windDirection = current.doubleOr("wind_direction_10m", 0.0),
            windGusts = current.doubleOr("wind_gusts_10m", 0.0),
            visibility = current.doubleOr("visibility", 10_000.0),
            weatherCode = current.doubleOr("weather_code", 0.0).toInt(),
            isDay = current.doubleOr("is_day", 1.0) == 1.0,
            tempMax = dailyAt("temperature_2m_max")?.toDoubleOrNull() ?: 0.0,
            tempMin = dailyAt("temperature_2m_min")?.toDoubleOrNull() ?: 0.0,
            sunrise = dailyAt("sunrise").orEmpty(),
            sunset = dailyAt("sunset").orEmpty(),
            timezone = root.stringOr("timezone", "auto"),
            latitude = latitude,
            longitude = longitude,
            placeName = placeName,
            updatedAtMillis = nowMillis,
            pressureMsl = current.doubleOr("pressure_msl", 0.0),
        )
    }.getOrNull()

    fun fetchWeather(latitude: Double, longitude: Double, placeName: String = ""): Result<WeatherSnapshot> =
        runCatching {
            val lat = String.format(Locale.US, "%.4f", latitude)
            val lon = String.format(Locale.US, "%.4f", longitude)
            val url = "$FORECAST_URL?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,apparent_temperature,relative_humidity_2m,rain,showers,snowfall,precipitation," +
                "weather_code,cloud_cover,wind_speed_10m,wind_direction_10m,wind_gusts_10m,visibility,is_day,pressure_msl" +
                "&daily=temperature_2m_max,temperature_2m_min,sunrise,sunset" +
                "&timezone=auto&forecast_days=1"
            val body = httpGet(url)
            val normalizedPlace = placeName.ifBlank { reverseGeocode(latitude, longitude) }
            parseForecast(body, latitude, longitude, normalizedPlace)
                ?: throw IllegalStateException("天气数据解析失败")
        }

    private fun reverseGeocode(latitude: Double, longitude: Double): String {
        val lat = String.format(Locale.US, "%.4f", latitude)
        val lon = String.format(Locale.US, "%.4f", longitude)
        return runCatching {
            val url = "$REVERSE_GEOCODE_URL?latitude=$lat&longitude=$lon&localityLanguage=zh"
            val root = json.parseToJsonElement(httpGet(url)) as? JsonObject ?: return@runCatching fallbackPlace(latitude, longitude)
            val locality = root.stringOr("locality", "").trim()
            val city = root.stringOr("city", "").trim()
            val subdivision = root.stringOr("principalSubdivision", "").trim()
            val country = root.stringOr("countryName", "").trim()
            listOf(locality, city, subdivision, country)
                .firstOrNull { it.isNotEmpty() && it != "未知" }
                ?: fallbackPlace(latitude, longitude)
        }.getOrElse { fallbackPlace(latitude, longitude) }
    }

    private fun fallbackPlace(latitude: Double, longitude: Double): String =
        String.format(Locale.US, "%.2f°, %.2f°", latitude, longitude)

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
            if (code !in 200..299) {
                val errorBody = runCatching {
                    connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }?.take(200)
                }.getOrNull().orEmpty()
                throw IllegalStateException("HTTP $code ${errorBody}".trim())
            }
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