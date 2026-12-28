package cn.stickykee.nativeapp.band

import android.content.Context
import android.content.SharedPreferences
import cn.stickykee.nativeapp.common.util.BandUpdateFrequencyPolicy
import org.json.JSONArray
import org.json.JSONObject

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
    val sleepScore: Double? = null,
    val sleepReportJson: String? = null,
    /** 手环日汇总里的血氧（SpO2）均值/最低/最高，来自 DAILY_DETAILS 第 16/18/20 槽位。 */
    val spo2Avg: Int? = null,
    val spo2Min: Int? = null,
    val spo2Max: Int? = null,
    val spo2Date: String = "",
    val spo2UpdatedAt: Long = 0L,
    val syncedAt: Long = 0L,
    val deviceInfo: String = "",
    val model: String = "",
    val firmware: String = "",
    val serialNumber: String = "",
    val worn: Boolean? = null,
    val asleep: Boolean? = null,
)

/** 已绑定的单只手环配置；每只手环独立保存地址、密钥与型号，切换时互不覆盖。 */
data class MiBandSavedDevice(
    val address: String = "",
    val name: String = "",
    /** 导入日志/商店使用的协议型号（如 miwear.watch.n67cn、lchz.watch.m67）。 */
    val model: String = "",
    val authKeyHex: String = "",
    val deviceInfo: String = "",
    val firmware: String = "",
    val serialNumber: String = "",
    /** 手环上报的硬件型号（如 M2303B1）。 */
    val hardwareModel: String = "",
)

/** 手环型号与对应协议/表盘商店模型。8 Pro 与 9 Pro 必须按各自绑定的型号走对应协议。 */
enum class MiBandModel(val label: String, val catalogModel: String) {
    BAND_8_PRO("8 Pro", "lchz.watch.m67"),
    BAND_9_PRO("9 Pro", "miwear.watch.n67cn"),
    GENERIC("通用", "lchz.watch.m67");

    companion object {
        fun resolve(device: MiBandSavedDevice?): MiBandModel {
            if (device == null) return GENERIC
            val s = listOf(device.model, device.name, device.hardwareModel).joinToString(" ").lowercase()
            return when {
                s.contains("n67") || s.contains("9 pro") || s.contains("band 9") -> BAND_9_PRO
                s.contains("m67") || s.contains("8 pro") || s.contains("band 8") -> BAND_8_PRO
                else -> GENERIC
            }
        }
    }
}

/** 小米手环直连的本地持久化：多只手环配置、当前激活设备、连接开关与按设备隔离的数据缓存。 */
object MiBandStore {

    private const val PREFS = "mi_band_prefs"
    private const val MAX_LOGS = 800
    private const val KEY_DEVICES = "saved_devices_json"
    private const val KEY_UPDATE_INTERVAL_SEC = "update_interval_sec"

    private val CACHE_KEYS = listOf(
        "battery_level", "charging", "live_steps", "live_calories", "live_heart_rate",
        "live_standing_hours", "today_date", "today_steps", "today_calories", "today_distance_m",
        "today_hr_resting", "today_sleep_min", "sleep_deep_min", "sleep_light_min",
        "sleep_rem_min", "sleep_awake_min", "sleep_score", "sleep_report_json", "synced_at",
        "device_info", "device_model",
        "device_firmware", "device_serial", "device_worn", "device_asleep",
    )

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean("enabled", false)
    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("enabled", on).apply()
    }

    /**
     * 手环数据更新频率（秒）：本地持久化，应用重启后沿用；读取时统一约束到合法区间，
     * 旧版本无该键或数据异常时回退到默认档位。
     */
    fun updateIntervalSeconds(context: Context): Int = runCatching {
        BandUpdateFrequencyPolicy.normalize(
            prefs(context).getInt(KEY_UPDATE_INTERVAL_SEC, BandUpdateFrequencyPolicy.DEFAULT_SECONDS),
        )
    }.getOrDefault(BandUpdateFrequencyPolicy.DEFAULT_SECONDS)

    fun setUpdateIntervalSeconds(context: Context, seconds: Int): Int {
        val normalized = BandUpdateFrequencyPolicy.normalize(seconds)
        prefs(context).edit().putInt(KEY_UPDATE_INTERVAL_SEC, normalized).apply()
        return normalized
    }

    /** 通知转发白名单：空集合表示不限制，非空时仅转发所选应用。 */
    fun notificationWhitelist(context: Context): Set<String> =
        prefs(context).getStringSet("notify_app_whitelist", emptySet())?.toSet().orEmpty()

    fun setNotificationWhitelist(context: Context, packages: Set<String>) {
        prefs(context).edit().putStringSet("notify_app_whitelist", packages.toSet()).apply()
    }

    fun isNotificationAllowed(context: Context, packageName: String): Boolean =
        allowedByWhitelist(notificationWhitelist(context), packageName)

    /** 来电通知独立开关：直接监听系统来电广播，不依赖通知使用权。 */
    fun callNotificationsEnabled(context: Context): Boolean =
        prefs(context).getBoolean("notify_incoming_call", true)

    fun setCallNotificationsEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("notify_incoming_call", on).apply()
    }

    /** 短信通知独立开关：直接监听系统短信广播，不依赖通知使用权。 */
    fun smsNotificationsEnabled(context: Context): Boolean =
        prefs(context).getBoolean("notify_sms", true)

    fun setSmsNotificationsEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("notify_sms", on).apply()
    }

    internal fun allowedByWhitelist(whitelist: Set<String>, packageName: String): Boolean =
        whitelist.isEmpty() || packageName in whitelist

    // ---------- 多手环配置 ----------

    private fun cachePrefix(address: String): String =
        "dev_${address.uppercase().filter { it.isLetterOrDigit() }}_"

    private fun deviceFromJson(o: JSONObject): MiBandSavedDevice = MiBandSavedDevice(
        address = o.optString("address", "").trim(),
        name = o.optString("name", ""),
        model = o.optString("model", ""),
        authKeyHex = o.optString("authKeyHex", "").lowercase(),
        deviceInfo = o.optString("deviceInfo", ""),
        firmware = o.optString("firmware", ""),
        serialNumber = o.optString("serialNumber", ""),
        hardwareModel = o.optString("hardwareModel", ""),
    )

    private fun deviceToJson(d: MiBandSavedDevice): JSONObject = JSONObject().apply {
        put("address", d.address)
        put("name", d.name)
        put("model", d.model)
        put("authKeyHex", d.authKeyHex)
        put("deviceInfo", d.deviceInfo)
        put("firmware", d.firmware)
        put("serialNumber", d.serialNumber)
        put("hardwareModel", d.hardwareModel)
    }

    private fun writeDevices(p: SharedPreferences, list: List<MiBandSavedDevice>) {
        val arr = JSONArray()
        list.forEach { arr.put(deviceToJson(it)) }
        p.edit().putString(KEY_DEVICES, arr.toString()).apply()
    }

    /** 把旧版本单设备 prefs 迁移为第一条手环配置，并把旧缓存复制到该设备命名空间。 */
    private fun migrateLegacy(p: SharedPreferences): MutableList<MiBandSavedDevice> {
        val list = mutableListOf<MiBandSavedDevice>()
        val addr = p.getString("device_address", "")?.trim().orEmpty()
        val legacyModel = p.getString("device_model_meta", "")?.trim().orEmpty()
        val legacyCacheModel = p.getString("device_model", "")?.trim().orEmpty()
        if (addr.isNotBlank()) {
            val dev = MiBandSavedDevice(
                address = addr,
                name = p.getString("device_name", "").orEmpty(),
                model = legacyModel.ifBlank {
                    if (legacyCacheModel.uppercase().startsWith("M") || legacyCacheModel.contains("2303") || legacyCacheModel.contains("24129")) "" else legacyCacheModel
                },
                authKeyHex = p.getString("auth_key_hex", "").orEmpty().lowercase(),
                deviceInfo = p.getString("device_info", "").orEmpty(),
                firmware = p.getString("device_firmware", "").orEmpty(),
                serialNumber = p.getString("device_serial", "").orEmpty(),
                hardwareModel = legacyCacheModel,
            )
            list.add(dev)
            val prefix = cachePrefix(addr)
            val edit = p.edit()
            for (key in CACHE_KEYS) {
                val dst = prefix + key
                if (p.contains(dst) || !p.contains(key)) continue
                val value = p.all[key]
                when (value) {
                    is Int -> edit.putInt(dst, value)
                    is Long -> edit.putLong(dst, value)
                    is Boolean -> edit.putBoolean(dst, value)
                    is String -> edit.putString(dst, value)
                }
            }
            edit.apply()
        }
        writeDevices(p, list)
        return list
    }

    private fun loadDevices(p: SharedPreferences): MutableList<MiBandSavedDevice> {
        val raw = p.getString(KEY_DEVICES, null)
        if (raw == null) return migrateLegacy(p)
        val list = mutableListOf<MiBandSavedDevice>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val d = deviceFromJson(arr.getJSONObject(i))
                if (d.address.isNotBlank()) list.add(d)
            }
        }
        return list
    }

    fun savedDevices(context: Context): List<MiBandSavedDevice> = loadDevices(prefs(context))

    fun activeDevice(context: Context): MiBandSavedDevice? {
        val p = prefs(context)
        val list = loadDevices(p)
        val active = p.getString("device_address", "")?.trim().orEmpty()
        return list.firstOrNull { it.address.equals(active, ignoreCase = true) } ?: list.firstOrNull()
    }

    fun deviceForAddress(context: Context, address: String): MiBandSavedDevice? =
        loadDevices(prefs(context)).firstOrNull { it.address.equals(address, ignoreCase = true) }

    /** 绑定/选择一只手环：已有相同地址则更新名称，不会覆盖其他手环的密钥和型号。 */
    fun setDevice(context: Context, address: String, name: String) {
        val p = prefs(context)
        val list = loadDevices(p)
        val wasNoActive = list.none { it.address.equals(p.getString("device_address", ""), ignoreCase = true) }
        val idx = list.indexOfFirst { it.address.equals(address, ignoreCase = true) }
        if (idx >= 0) {
            val old = list[idx]
            list[idx] = old.copy(name = name.trim().ifBlank { old.name })
        } else {
            val hint = (name + " " + p.getString("device_info", "")).lowercase()
            val looks9Pro = hint.contains("9 pro") || hint.contains("n67")
            val looks8Pro = hint.contains("8 pro") || hint.contains("m67")
            val pending9 = looks9Pro && p.getString(KEY_PENDING_9PRO_KEY, "").orEmpty().isNotBlank()
            val pending8 = looks8Pro && p.getString(KEY_PENDING_8PRO_KEY, "").orEmpty().isNotBlank()
            // 尚未绑定任何手环时先填写的密钥/型号作为新设备的初始配置。
            val pendingKey = when {
                pending9 -> p.getString(KEY_PENDING_9PRO_KEY, "").orEmpty()
                pending8 -> p.getString(KEY_PENDING_8PRO_KEY, "").orEmpty()
                wasNoActive -> p.getString("auth_key_hex", "").orEmpty()
                else -> ""
            }
            val pendingModel = when {
                pending9 -> p.getString(KEY_PENDING_9PRO_MODEL, "").orEmpty()
                pending8 -> p.getString(KEY_PENDING_8PRO_MODEL, "").orEmpty()
                wasNoActive -> p.getString("device_model_meta", "").orEmpty()
                else -> ""
            }
            val pendingName = when {
                pending9 -> p.getString(KEY_PENDING_9PRO_NAME, "").orEmpty()
                pending8 -> p.getString(KEY_PENDING_8PRO_NAME, "").orEmpty()
                else -> ""
            }
            list.add(
                MiBandSavedDevice(
                    address = address,
                    name = name.trim().ifBlank { pendingName },
                    model = pendingModel,
                    authKeyHex = pendingKey,
                ),
            )
            if (pending9) p.edit().remove(KEY_PENDING_9PRO_KEY).remove(KEY_PENDING_9PRO_MODEL).remove(KEY_PENDING_9PRO_NAME).apply()
            if (pending8) p.edit().remove(KEY_PENDING_8PRO_KEY).remove(KEY_PENDING_8PRO_MODEL).remove(KEY_PENDING_8PRO_NAME).apply()
        }
        writeDevices(p, list)
        val e = p.edit().putString("device_address", address)
        if (wasNoActive) e.remove("auth_key_hex").remove("device_model_meta").remove("device_name")
        e.apply()
    }

    fun setActiveDevice(context: Context, address: String) {
        val p = prefs(context)
        val list = loadDevices(p)
        if (list.any { it.address.equals(address, ignoreCase = true) }) {
            p.edit().putString("device_address", address).apply()
        }
    }

    fun removeDevice(context: Context, address: String) {
        val p = prefs(context)
        val list = loadDevices(p)
        val removed = list.firstOrNull { it.address.equals(address, ignoreCase = true) } ?: return
        list.removeAll { it.address.equals(address, ignoreCase = true) }
        writeDevices(p, list)
        val prefix = cachePrefix(removed.address)
        val e = p.edit()
        CACHE_KEYS.forEach { e.remove(prefix + it) }
        if (p.getString("device_address", "").equals(address, ignoreCase = true)) {
            e.putString("device_address", list.firstOrNull()?.address.orEmpty())
        }
        e.apply()
    }

    fun authKeyHex(context: Context): String {
        val p = prefs(context)
        val active = activeDevice(context)
        return if (active != null) active.authKeyHex else p.getString("auth_key_hex", "").orEmpty()
    }

    fun setAuthKeyHex(context: Context, hex: String) {
        val p = prefs(context)
        val clean = hex.trim().lowercase()
        val list = loadDevices(p)
        val activeAddr = p.getString("device_address", "")?.trim().orEmpty()
        val idx = list.indexOfFirst { it.address.equals(activeAddr, ignoreCase = true) }
        if (idx >= 0) {
            list[idx] = list[idx].copy(authKeyHex = clean)
            writeDevices(p, list)
        } else {
            p.edit().putString("auth_key_hex", clean).apply()
        }
    }

    fun deviceAddress(context: Context): String {
        val p = prefs(context)
        val addr = p.getString("device_address", "")?.trim().orEmpty()
        if (addr.isNotBlank()) return addr
        return loadDevices(p).firstOrNull()?.address.orEmpty()
    }

    fun deviceName(context: Context): String = activeDevice(context)?.name ?: ""
    fun deviceModel(context: Context): String = activeDevice(context)?.model ?: ""

    fun setDeviceName(context: Context, name: String) {
        val p = prefs(context)
        val list = loadDevices(p)
        val activeAddr = p.getString("device_address", "")?.trim().orEmpty()
        val idx = list.indexOfFirst { it.address.equals(activeAddr, ignoreCase = true) }
        if (idx >= 0) {
            list[idx] = list[idx].copy(name = name.trim())
            writeDevices(p, list)
        } else {
            p.edit().putString("device_name", name.trim()).apply()
        }
    }

    fun setDeviceModel(context: Context, model: String) {
        val p = prefs(context)
        val list = loadDevices(p)
        val activeAddr = p.getString("device_address", "")?.trim().orEmpty()
        val idx = list.indexOfFirst { it.address.equals(activeAddr, ignoreCase = true) }
        if (idx >= 0) {
            list[idx] = list[idx].copy(model = model.trim())
            writeDevices(p, list)
        } else {
            p.edit().putString("device_model_meta", model.trim()).apply()
        }
    }

    /** 从日志文本判断这台手环的协议型号；未命中时返回 GENERIC。 */
    fun importedModel(imported: MiBandImportedKey): MiBandModel {
        val s = (imported.model + " " + imported.name).lowercase()
        return when {
            s.contains("n67") || s.contains("9 pro") || s.contains("手环9") -> MiBandModel.BAND_9_PRO
            s.contains("m67") || s.contains("8 pro") || s.contains("手环8") -> MiBandModel.BAND_8_PRO
            else -> MiBandModel.GENERIC
        }
    }

    /**
     * 将日志导入的密钥写入型号匹配的手环（优先当前激活设备），支持 8 Pro 与 9 Pro。
     * 若当前只有其他型号的手环则不覆盖它，而是按型号暂存，等扫描绑定对应型号时自动应用。
     * @return true 已写入某只手环；false 已暂存等待绑定。
     */
    fun saveImportedKey(context: Context, imported: MiBandImportedKey): Boolean {
        val p = prefs(context)
        val list = loadDevices(p).toMutableList()
        val activeAddr = p.getString("device_address", "")?.trim().orEmpty()
        val targetModel = importedModel(imported)
        val key = imported.authKeyHex.lowercase()
        var idx = if (targetModel != MiBandModel.GENERIC) {
            list.indexOfFirst { it.address.equals(activeAddr, ignoreCase = true) && MiBandModel.resolve(it) == targetModel }
        } else {
            -1
        }
        if (idx < 0 && targetModel != MiBandModel.GENERIC) {
            idx = list.indexOfFirst { MiBandModel.resolve(it) == targetModel }
        }
        if (idx < 0) {
            if (list.isEmpty()) {
                p.edit()
                    .putString("auth_key_hex", key)
                    .putString("device_model_meta", imported.model.ifBlank { targetModel.catalogModel })
                    .putString("device_name", imported.name)
                    .apply()
                return true
            }
            val (pk, pm, pn) = when (targetModel) {
                MiBandModel.BAND_8_PRO -> Triple(KEY_PENDING_8PRO_KEY, KEY_PENDING_8PRO_MODEL, KEY_PENDING_8PRO_NAME)
                else -> Triple(KEY_PENDING_9PRO_KEY, KEY_PENDING_9PRO_MODEL, KEY_PENDING_9PRO_NAME)
            }
            p.edit()
                .putString(pk, key)
                .putString(pm, imported.model.ifBlank { targetModel.catalogModel })
                .putString(pn, imported.name)
                .apply()
            return false
        }
        val old = list[idx]
        val keepModel = old.model.takeIf { MiBandModel.resolve(old) == targetModel }
            ?: imported.model.ifBlank { targetModel.catalogModel }
        list[idx] = old.copy(
            authKeyHex = key,
            model = keepModel,
            name = old.name.ifBlank { imported.name },
        )
        writeDevices(p, list)
        return true
    }

    /** 旧入口保留，等价于 saveImportedKey（同时兼容 8 Pro / 9 Pro）。 */
    fun saveImportedNineProKey(context: Context, imported: MiBandImportedKey) {
        saveImportedKey(context, imported)
    }

    private const val KEY_PENDING_9PRO_KEY = "pending_9pro_auth_key"
    private const val KEY_PENDING_9PRO_MODEL = "pending_9pro_model"
    private const val KEY_PENDING_9PRO_NAME = "pending_9pro_name"
    private const val KEY_PENDING_8PRO_KEY = "pending_8pro_auth_key"
    private const val KEY_PENDING_8PRO_MODEL = "pending_8pro_model"
    private const val KEY_PENDING_8PRO_NAME = "pending_8pro_name"

    fun hasPendingNinePro(context: Context): Boolean =
        prefs(context).getString(KEY_PENDING_9PRO_KEY, "").orEmpty().isNotBlank()

    fun hasPendingEightPro(context: Context): Boolean =
        prefs(context).getString(KEY_PENDING_8PRO_KEY, "").orEmpty().isNotBlank()

    fun hasPendingKey(context: Context): Boolean = hasPendingNinePro(context) || hasPendingEightPro(context)

    /** 当前手环应使用的协议/表盘模型：按绑定手环自身型号判断，而不是全局最后一台。 */
    fun activeModel(context: Context): MiBandModel = MiBandModel.resolve(activeDevice(context))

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

    // ---------- 缓存数据（按当前激活手环地址隔离） ----------

    private fun activePrefix(p: SharedPreferences): String {
        val addr = p.getString("device_address", "")?.trim().orEmpty()
        return if (addr.isBlank()) "" else cachePrefix(addr)
    }

    private fun SharedPreferences.intOrNull(key: String): Int? =
        if (contains(key)) getInt(key, 0) else null

    fun cache(context: Context): MiBandCache {
        val p = prefs(context)
        val prefix = activePrefix(p)
        fun k(key: String) = prefix + key
        return MiBandCache(
            batteryLevel = p.intOrNull(k("battery_level")),
            charging = if (p.contains(k("charging"))) p.getBoolean(k("charging"), false) else null,
            liveSteps = p.intOrNull(k("live_steps")),
            liveCalories = p.intOrNull(k("live_calories")),
            liveHeartRate = p.intOrNull(k("live_heart_rate")),
            liveStandingHours = p.intOrNull(k("live_standing_hours")),
            todayDate = p.getString(k("today_date"), "") ?: "",
            todaySteps = p.intOrNull(k("today_steps")),
            todayCalories = p.intOrNull(k("today_calories")),
            todayDistanceMeters = p.intOrNull(k("today_distance_m")),
            todayHrResting = p.intOrNull(k("today_hr_resting")),
            todaySleepMinutes = p.intOrNull(k("today_sleep_min")),
            sleepDeepMinutes = p.intOrNull(k("sleep_deep_min")),
            sleepLightMinutes = p.intOrNull(k("sleep_light_min")),
            sleepRemMinutes = p.intOrNull(k("sleep_rem_min")),
            sleepAwakeMinutes = p.intOrNull(k("sleep_awake_min")),
            sleepScore = if (p.contains(k("sleep_score"))) p.getFloat(k("sleep_score"), 0f).toDouble() else null,
            sleepReportJson = p.getString(k("sleep_report_json"), null),
            spo2Avg = p.intOrNull(k("spo2_avg")),
            spo2Min = p.intOrNull(k("spo2_min")),
            spo2Max = p.intOrNull(k("spo2_max")),
            spo2Date = p.getString(k("spo2_date"), "") ?: "",
            spo2UpdatedAt = p.getLong(k("spo2_updated_at"), 0L),
            syncedAt = p.getLong(k("synced_at"), 0L),
            deviceInfo = p.getString(k("device_info"), "") ?: "",
            model = p.getString(k("device_model"), "") ?: "",
            firmware = p.getString(k("device_firmware"), "") ?: "",
            serialNumber = p.getString(k("device_serial"), "") ?: "",
            worn = if (p.contains(k("device_worn"))) p.getBoolean(k("device_worn"), false) else null,
            asleep = if (p.contains(k("device_asleep"))) p.getBoolean(k("device_asleep"), false) else null,
        )
    }

    private fun cacheKey(p: SharedPreferences, key: String): String = activePrefix(p) + key

    fun putBattery(context: Context, level: Int, charging: Boolean?) {
        val p = prefs(context)
        val e = p.edit().putInt(cacheKey(p, "battery_level"), level)
        if (charging != null) e.putBoolean(cacheKey(p, "charging"), charging)
        e.apply()
    }

    fun putLiveStats(context: Context, steps: Int, calories: Int, heartRate: Int, standingHours: Int) {
        val p = prefs(context)
        p.edit()
            .putInt(cacheKey(p, "live_steps"), steps)
            .putInt(cacheKey(p, "live_calories"), calories)
            .putInt(cacheKey(p, "live_heart_rate"), heartRate)
            .putInt(cacheKey(p, "live_standing_hours"), standingHours)
            .apply()
    }

    fun putDeviceInfo(context: Context, info: String, model: String, firmware: String, serial: String) {
        val p = prefs(context)
        p.edit()
            .putString(cacheKey(p, "device_info"), info)
            .putString(cacheKey(p, "device_model"), model)
            .putString(cacheKey(p, "device_firmware"), firmware)
            .putString(cacheKey(p, "device_serial"), serial)
            .apply()
        // 同时把硬件型号补进当前设备配置，便于协议识别（例如 M2303B1 对应 8 Pro）。
        val list = loadDevices(p)
        val activeAddr = p.getString("device_address", "")?.trim().orEmpty()
        val idx = list.indexOfFirst { it.address.equals(activeAddr, ignoreCase = true) }
        if (idx >= 0 && model.isNotBlank() && list[idx].hardwareModel != model) {
            list[idx] = list[idx].copy(hardwareModel = model)
            writeDevices(p, list)
        }
    }

    fun putDeviceState(context: Context, worn: Boolean?, asleep: Boolean?) {
        val p = prefs(context)
        val e = p.edit()
        if (worn != null) e.putBoolean(cacheKey(p, "device_worn"), worn)
        if (asleep != null) e.putBoolean(cacheKey(p, "device_asleep"), asleep)
        e.apply()
    }

    fun putToday(context: Context, date: String, steps: Int?, calories: Int?, distance: Int?, hrResting: Int?) {
        val p = prefs(context)
        val e = p.edit().putString(cacheKey(p, "today_date"), date)
        if (steps != null) e.putInt(cacheKey(p, "today_steps"), steps)
        if (calories != null) e.putInt(cacheKey(p, "today_calories"), calories)
        if (distance != null) e.putInt(cacheKey(p, "today_distance_m"), distance)
        if (hrResting != null) e.putInt(cacheKey(p, "today_hr_resting"), hrResting)
        e.putLong(cacheKey(p, "synced_at"), System.currentTimeMillis())
        e.apply()
    }

    fun putSleep(
        context: Context,
        date: String,
        total: Int,
        deep: Int,
        light: Int,
        rem: Int,
        awake: Int,
        score: Double? = null,
        reportJson: String? = null,
    ) {
        val p = prefs(context)
        val e = p.edit()
            .putString(cacheKey(p, "today_date"), date)
            .putInt(cacheKey(p, "today_sleep_min"), total)
            .putInt(cacheKey(p, "sleep_deep_min"), deep)
            .putInt(cacheKey(p, "sleep_light_min"), light)
            .putInt(cacheKey(p, "sleep_rem_min"), rem)
            .putInt(cacheKey(p, "sleep_awake_min"), awake)
            .putLong(cacheKey(p, "synced_at"), System.currentTimeMillis())
        if (score != null) e.putFloat(cacheKey(p, "sleep_score"), score.toFloat()) else e.remove(cacheKey(p, "sleep_score"))
        if (reportJson != null) e.putString(cacheKey(p, "sleep_report_json"), reportJson) else e.remove(cacheKey(p, "sleep_report_json"))
        e.apply()
    }

    /** 保存手环日汇总里的血氧（SpO2）；三个值都为空时表示当天手环没有血氧采样，保留旧值不动。 */
    fun putSpo2(context: Context, date: String, avg: Int?, min: Int?, max: Int?) {
        if (avg == null && min == null && max == null) return
        val p = prefs(context)
        val e = p.edit()
            .putString(cacheKey(p, "spo2_date"), date)
            .putLong(cacheKey(p, "spo2_updated_at"), System.currentTimeMillis())
        if (avg != null) e.putInt(cacheKey(p, "spo2_avg"), avg) else e.remove(cacheKey(p, "spo2_avg"))
        if (min != null) e.putInt(cacheKey(p, "spo2_min"), min) else e.remove(cacheKey(p, "spo2_min"))
        if (max != null) e.putInt(cacheKey(p, "spo2_max"), max) else e.remove(cacheKey(p, "spo2_max"))
        e.apply()
    }

    // ---------- 调试日志 ----------

    /**
     * 同步过程中一次会连续产生上百条解析日志；此前每条都整表重写 SharedPreferences，
     * 造成明显的主线程/磁盘 IO 耗电。现改为内存累积 + 1.5 秒防抖落盘，读取仍即时可见。
     */
    private const val LOG_PERSIST_DELAY_MS = 1_500L
    private val logLock = Any()
    private var logCache: MutableList<String>? = null
    private var logPersistPending = false
    private var logAppContext: Context? = null

    private fun loadLogs(context: Context): MutableList<String> {
        val raw = prefs(context).getString("logs", "") ?: ""
        return if (raw.isEmpty()) mutableListOf() else raw.split('\n').toMutableList()
    }

    fun logs(context: Context): List<String> = synchronized(logLock) {
        (logCache ?: loadLogs(context).also { logCache = it }).toList()
    }

    fun appendLog(context: Context, line: String) {
        val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        synchronized(logLock) {
            val app = context.applicationContext ?: context
            logAppContext = app
            val cache = logCache ?: loadLogs(app).also { logCache = it }
            cache.add("$stamp $line")
            while (cache.size > MAX_LOGS) cache.removeAt(0)
            if (!logPersistPending) {
                logPersistPending = true
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                    { persistLogs() },
                    LOG_PERSIST_DELAY_MS,
                )
            }
        }
    }

    private fun persistLogs() {
        synchronized(logLock) {
            logPersistPending = false
            val ctx = logAppContext ?: return
            val text = logCache.orEmpty().joinToString("\n")
            prefs(ctx).edit().putString("logs", text).apply()
        }
    }

    fun clearLogs(context: Context) {
        synchronized(logLock) {
            logCache = mutableListOf()
            logAppContext = context.applicationContext ?: context
            logPersistPending = false
            prefs(context).edit().remove("logs").apply()
        }
    }
}