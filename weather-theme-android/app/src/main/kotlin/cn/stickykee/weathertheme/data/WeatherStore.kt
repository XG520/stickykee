package cn.stickykee.weathertheme.data

import android.content.Context
import cn.stickykee.weathertheme.theme.ThemeOverride
import org.json.JSONObject

/** 天气快照与主题偏好的本地持久化（SharedPreferences）。 */
object WeatherStore {

    private const val PREFS_NAME = "weather_theme_store"
    private const val KEY_SNAPSHOT = "weather_snapshot"
    private const val KEY_AUTO = "theme_auto"
    private const val KEY_MANUAL = "theme_manual"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadSnapshot(context: Context): WeatherSnapshot? {
        val raw = prefs(context).getString(KEY_SNAPSHOT, null) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            WeatherSnapshot(
                temperature = o.optDouble("temperature", 0.0),
                apparentTemperature = o.optDouble("apparentTemperature", 0.0),
                humidity = o.optInt("humidity", 0),
                windSpeed = o.optDouble("windSpeed", 0.0),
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

    fun saveSnapshot(context: Context, snapshot: WeatherSnapshot) {
        val o = JSONObject().apply {
            put("temperature", snapshot.temperature)
            put("apparentTemperature", snapshot.apparentTemperature)
            put("humidity", snapshot.humidity)
            put("windSpeed", snapshot.windSpeed)
            put("weatherCode", snapshot.weatherCode)
            put("isDay", snapshot.isDay)
            put("tempMax", snapshot.tempMax)
            put("tempMin", snapshot.tempMin)
            put("sunrise", snapshot.sunrise)
            put("sunset", snapshot.sunset)
            put("timezone", snapshot.timezone)
            put("latitude", snapshot.latitude)
            put("longitude", snapshot.longitude)
            put("placeName", snapshot.placeName)
            put("updatedAtMillis", snapshot.updatedAtMillis)
        }
        prefs(context).edit().putString(KEY_SNAPSHOT, o.toString()).apply()
    }

    fun loadThemeSettings(context: Context): ThemeSettings {
        val p = prefs(context)
        val auto = p.getBoolean(KEY_AUTO, true)
        val manual = decodeThemeOverride(p.getString(KEY_MANUAL, null))
        return ThemeSettings(auto = auto, override = manual)
    }

    fun saveThemeSettings(context: Context, settings: ThemeSettings) {
        prefs(context).edit()
            .putBoolean(KEY_AUTO, settings.auto)
            .putString(KEY_MANUAL, settings.override?.encode())
            .apply()
    }

    fun saveManualTheme(context: Context, override: ThemeOverride) {
        prefs(context).edit()
            .putBoolean(KEY_AUTO, false)
            .putString(KEY_MANUAL, override.encode())
            .apply()
    }

    fun saveAutoMode(context: Context) {
        prefs(context).edit().putBoolean(KEY_AUTO, true).apply()
    }
}
