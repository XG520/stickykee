package cn.stickykee.nativeapp.ui.weather

import android.content.Context
import android.content.SharedPreferences

/** 天气主题偏好与天气快照持久化（沿用 NativePrefs 的 SharedPreferences 模式）。 */
object WeatherThemeStore {

    const val PREFS_NAME = "weather_theme_prefs"
    private const val KEY_ENABLED = "weather_bg_enabled"
    private const val KEY_AUTO = "weather_auto"
    private const val KEY_MANUAL = "weather_manual"
    private const val KEY_THUNDER = "weather_thunder"
    private const val KEY_SNAPSHOT = "weather_snapshot"

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun isAuto(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO, true)

    fun setAuto(context: Context, auto: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO, auto).apply()
    }

    fun loadManual(context: Context): String? = prefs(context).getString(KEY_MANUAL, null)

    fun saveManual(context: Context, encoded: String?) {
        prefs(context).edit().putString(KEY_MANUAL, encoded).apply()
    }

    fun isThunder(context: Context): Boolean = prefs(context).getBoolean(KEY_THUNDER, false)

    fun setThunder(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_THUNDER, on).apply()
    }

    fun loadSnapshot(context: Context): WeatherSnapshot? =
        WeatherSnapshot.fromJson(prefs(context).getString(KEY_SNAPSHOT, null))

    fun saveSnapshot(context: Context, snapshot: WeatherSnapshot) {
        prefs(context).edit().putString(KEY_SNAPSHOT, snapshot.toJson()).apply()
    }
}
