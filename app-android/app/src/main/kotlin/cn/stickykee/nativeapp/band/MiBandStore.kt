package cn.stickykee.nativeapp.band

import android.content.Context
import android.content.SharedPreferences

/** 手环缓存数据（连接期间实时值 + 最近一次活动文件同步的当日汇总）。 */
data class MiBandCache(
    val batteryLevel: Int? = null,
    val charging: Boolean? = null,
    val liveSteps: Int? = null,
    val liveCalories: Int? = null,
    val liveHeartRate: Int? = null,
    val liveStandingHours: Int? = null,
    val todayDate: String = "",
    val todaySteps: Int? = null,
    val todayCalories: Int? = null,
    val todayDistanceMeters: Int? = null,
    val todayHrResting: Int? = null,
    val todaySleepMinutes: Int? = null,
    val sleepDeepMinutes: Int? = null,
    val sleepLightMinutes: Int? = null,
    val sleepRemMinutes: Int? = null,
    val sleepAwakeMinutes: Int? = null,
    val syncedAt: Long = 0L,
    val deviceInfo: String = "",
    val model: String = "",
    val firmware: String = "",
    val serialNumber: String = "",
    val worn: Boolean? = null,
    val asleep: Boolean? = null,
)

/** 小米手环直连的本地持久化：认证密钥、设备地址、连接开关与最近一次数据缓存。 */
object MiBandStore {

    private const val PREFS = "mi_band_prefs"
    private const val MAX_LOGS = 300

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean("enabled", false)
    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("enabled", on).apply()
    }

    /** 通知转发白名单：空集合表示不限制，非空时仅转发所选应用。 */
    fun notificationWhitelist(context: Context): Set<String> =
        prefs(context).getStringSet("notify_app_whitelist", emptySet())?.toSet().orEmpty()

    fun setNotificationWhitelist(context: Context, packages: Set<String>) {
        prefs(context).edit().putStringSet("notify_app_whitelist", packages.toSet()).apply()
    }

    fun isNotificationAllowed(context: Context, packageName: String): Boolean =
        allowedByWhitelist(notificationWhitelist(context), packageName)

    internal fun allowedByWhitelist(whitelist: Set<String>, packageName: String): Boolean =
        whitelist.isEmpty() || packageName in whitelist

    fun authKeyHex(context: Context): String = prefs(context).getString("auth_key_hex", "") ?: ""
    fun setAuthKeyHex(context: Context, hex: String) {
        prefs(context).edit().putString("auth_key_hex", hex.trim().lowercase()).apply()
    }

    fun deviceAddress(context: Context): String = prefs(context).getString("device_address", "") ?: ""
    fun deviceName(context: Context): String = prefs(context).getString("device_name", "") ?: ""
    fun deviceModel(context: Context): String = prefs(context).getString("device_model_meta", "") ?: ""

    fun setDevice(context: Context, address: String, name: String) {
        prefs(context).edit()
            .putString("device_address", address)
            .putString("device_name", name)
            .remove("device_model_meta")
            .apply()
    }

    fun setDeviceName(context: Context, name: String) {
        prefs(context).edit().putString("device_name", name).apply()
    }

    fun setDeviceModel(context: Context, model: String) {
        prefs(context).edit().putString("device_model_meta", model.trim()).apply()
    }

    /** 16 字节密钥解析：去掉分隔符/0x 前缀，必须 32 位 hex。 */
    fun parseAuthKey(hex: String): ByteArray? {
        val clean = hex.trim().removePrefix("0x").removePrefix("0X")
            .replace(" ", "").replace(":", "").replace("-", "").replace("\n", "")
        if (clean.length != 32 || !clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        return ByteArray(16) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    fun maskKey(hex: String): String {
        val clean = hex.trim().removePrefix("0x").removePrefix("0X")
        if (clean.length < 8) return ""
        return clean.take(4) + "…" + clean.takeLast(4)
    }

    // ---------- 缓存数据 ----------

    private fun SharedPreferences.intOrNull(key: String): Int? =
        if (contains(key)) getInt(key, 0) else null

    fun cache(context: Context): MiBandCache {
        val p = prefs(context)
        return MiBandCache(
            batteryLevel = p.intOrNull("battery_level"),
            charging = if (p.contains("charging")) p.getBoolean("charging", false) else null,
            liveSteps = p.intOrNull("live_steps"),
            liveCalories = p.intOrNull("live_calories"),
            liveHeartRate = p.intOrNull("live_heart_rate"),
            liveStandingHours = p.intOrNull("live_standing_hours"),
            todayDate = p.getString("today_date", "") ?: "",
            todaySteps = p.intOrNull("today_steps"),
            todayCalories = p.intOrNull("today_calories"),
            todayDistanceMeters = p.intOrNull("today_distance_m"),
            todayHrResting = p.intOrNull("today_hr_resting"),
            todaySleepMinutes = p.intOrNull("today_sleep_min"),
            sleepDeepMinutes = p.intOrNull("sleep_deep_min"),
            sleepLightMinutes = p.intOrNull("sleep_light_min"),
            sleepRemMinutes = p.intOrNull("sleep_rem_min"),
            sleepAwakeMinutes = p.intOrNull("sleep_awake_min"),
            syncedAt = p.getLong("synced_at", 0L),
            deviceInfo = p.getString("device_info", "") ?: "",
            model = p.getString("device_model", "") ?: "",
            firmware = p.getString("device_firmware", "") ?: "",
            serialNumber = p.getString("device_serial", "") ?: "",
            worn = if (p.contains("device_worn")) p.getBoolean("device_worn", false) else null,
            asleep = if (p.contains("device_asleep")) p.getBoolean("device_asleep", false) else null,
        )
    }

    fun putBattery(context: Context, level: Int, charging: Boolean?) {
        val e = prefs(context).edit().putInt("battery_level", level)
        if (charging != null) e.putBoolean("charging", charging)
        e.apply()
    }

    fun putLiveStats(context: Context, steps: Int, calories: Int, heartRate: Int, standingHours: Int) {
        prefs(context).edit()
            .putInt("live_steps", steps)
            .putInt("live_calories", calories)
            .putInt("live_heart_rate", heartRate)
            .putInt("live_standing_hours", standingHours)
            .apply()
    }

    fun putDeviceInfo(context: Context, info: String, model: String, firmware: String, serial: String) {
        prefs(context).edit()
            .putString("device_info", info)
            .putString("device_model", model)
            .putString("device_firmware", firmware)
            .putString("device_serial", serial)
            .apply()
    }

    fun putDeviceState(context: Context, worn: Boolean?, asleep: Boolean?) {
        val e = prefs(context).edit()
        if (worn != null) e.putBoolean("device_worn", worn)
        if (asleep != null) e.putBoolean("device_asleep", asleep)
        e.apply()
    }

    fun putToday(context: Context, date: String, steps: Int?, calories: Int?, distance: Int?, hrResting: Int?) {
        val e = prefs(context).edit().putString("today_date", date)
        if (steps != null) e.putInt("today_steps", steps)
        if (calories != null) e.putInt("today_calories", calories)
        if (distance != null) e.putInt("today_distance_m", distance)
        if (hrResting != null) e.putInt("today_hr_resting", hrResting)
        e.putLong("synced_at", System.currentTimeMillis())
        e.apply()
    }

    fun putSleep(context: Context, date: String, total: Int, deep: Int, light: Int, rem: Int, awake: Int) {
        prefs(context).edit()
            .putString("today_date", date)
            .putInt("today_sleep_min", total)
            .putInt("sleep_deep_min", deep)
            .putInt("sleep_light_min", light)
            .putInt("sleep_rem_min", rem)
            .putInt("sleep_awake_min", awake)
            .putLong("synced_at", System.currentTimeMillis())
            .apply()
    }

    // ---------- 调试日志 ----------

    fun logs(context: Context): List<String> {
        val raw = prefs(context).getString("logs", "") ?: ""
        if (raw.isEmpty()) return emptyList()
        return raw.split('\n')
    }

    fun appendLog(context: Context, line: String) {
        val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        val next = (logs(context) + "$stamp $line").takeLast(MAX_LOGS)
        prefs(context).edit().putString("logs", next.joinToString("\n")).apply()
    }

    fun clearLogs(context: Context) {
        prefs(context).edit().remove("logs").apply()
    }
}
