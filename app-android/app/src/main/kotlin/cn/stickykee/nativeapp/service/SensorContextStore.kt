package cn.stickykee.nativeapp.service

import android.content.Context
import cn.stickykee.nativeapp.common.util.SensorGates

/**
 * 传感器采集上下文持久化（键名与旧安卓壳保持一致）。
 *
 * 采集上报必须由原生定时驱动，不能依赖 WebView / 前端页面存活，所以「服务器地址、token、
 * 实例、设备、启用项、间隔」必须落在服务侧可读的同步存储里：登录后由 UI 写入，后台服务与
 * 开机自启都只读这一份。401/403（token 失效）时清理会话字段但保留 url/token。
 */
object SensorContextStore {
    const val KEY_URL = "sensor_ctx_server_url"
    const val KEY_TOKEN = "sensor_ctx_token"
    const val KEY_INSTANCE = "sensor_ctx_instance"
    const val KEY_DEVICE = "sensor_ctx_device"
    const val KEY_DEVNAME = "sensor_ctx_devname"
    const val KEY_KEYS = "sensor_ctx_keys"
    const val KEY_TRACK = "sensor_ctx_track"
    const val KEY_INTERVAL = "sensor_interval"
    const val KEY_LAST_REPORT = "sensor_last_report"

    /** 上次成功推送 device_tracker 的基线：纬度,经度,时间戳（去抖与定期对齐用）。 */
    const val KEY_TRACK_BASE = "sensor_ctx_track_base"

    /** 当日里程与所属日期（跨天清零）。 */
    const val KEY_TRIP_KM = "sensor_trip_km"
    const val KEY_TRIP_DAY = "sensor_trip_day"

    /** 里程基准点：纬度,经度,时间戳（持久化防重启丢里程）。 */
    const val KEY_TRIP_BASE = "sensor_trip_base"

    /** 可信锚点（只有卫星定位能建立）：跳飞校验与冷启兜底用。 */
    const val KEY_ANCHOR_LAT = "sensor_track_anchor_lat"
    const val KEY_ANCHOR_LNG = "sensor_track_anchor_lng"
    const val KEY_ANCHOR_TS = "sensor_track_anchor_ts"

    /** 行驶状态滞回结果（跨进程保持，避免重启后抖动）。 */
    const val KEY_DRIVING = "sensor_driving"

    /** 采集/上报运行所需的完整上下文快照。 */
    data class Snapshot(
        val serverUrl: String,
        val token: String,
        val instanceId: Long,
        val deviceId: String,
        val deviceName: String,
        val keys: Set<String>,
        val trackEnabled: Boolean,
        val intervalSec: Int,
    )

    /** 带时间戳的坐标点（锚点 / 里程基准 / 推送基线三种用途共用同一形态）。 */
    data class Point(val lat: Double, val lng: Double, val ts: Long)

    private const val DEFAULT_INTERVAL_SEC = 60

    private fun prefs(context: Context) = NativePrefs.prefs(context)

    /**
     * 写入上下文（UI 在登录、实例切换、设置保存时调用）。
     * 间隔按规范口径夹到 10~3600 秒；`trackEnabled` 决定是否推送 device_tracker。
     */
    fun save(
        context: Context,
        serverUrl: String,
        token: String,
        instanceId: Long,
        deviceId: String,
        deviceName: String,
        keys: Set<String>,
        intervalSec: Int,
        trackEnabled: Boolean,
    ) {
        prefs(context).edit()
            .putString(KEY_URL, serverUrl.trimEnd('/'))
            .putString(KEY_TOKEN, token)
            .putString(KEY_INSTANCE, instanceId.toString())
            .putString(KEY_DEVICE, deviceId)
            .putString(KEY_DEVNAME, deviceName)
            .putString(KEY_KEYS, keys.joinToString(","))
            .putBoolean(KEY_TRACK, trackEnabled)
            .putInt(KEY_INTERVAL, intervalSec.coerceIn(10, 3600))
            .apply()
    }

    /** 读取上下文（服务侧无协程，全部同步读；缺失字段返回空值由调用方判断）。 */
    fun read(context: Context): Snapshot {
        val p = prefs(context)
        return Snapshot(
            serverUrl = p.getString(KEY_URL, "").orEmpty(),
            token = p.getString(KEY_TOKEN, "").orEmpty(),
            instanceId = p.getString(KEY_INSTANCE, "").orEmpty().toLongOrNull() ?: 0L,
            deviceId = p.getString(KEY_DEVICE, "").orEmpty(),
            deviceName = p.getString(KEY_DEVNAME, "").orEmpty(),
            keys = p.getString(KEY_KEYS, "").orEmpty().split(',').filter { it.isNotBlank() }.toSet(),
            trackEnabled = p.getBoolean(KEY_TRACK, false),
            intervalSec = p.getInt(KEY_INTERVAL, DEFAULT_INTERVAL_SEC),
        )
    }

    /** 是否具备采集上报的最小条件：url + token + 实例 + 设备 + 启用项（无启用项时不采集）。 */
    fun complete(snap: Snapshot): Boolean =
        snap.serverUrl.isNotBlank() && snap.token.isNotBlank() &&
            snap.instanceId > 0L && snap.deviceId.isNotBlank() && snap.keys.isNotEmpty()

    fun runnable(context: Context): Boolean = complete(read(context))

    /** 401/403（token 失效）：清理会话字段，保留 url/token（与旧壳行为一致）。 */
    fun clearSession(context: Context) {
        prefs(context).edit()
            .remove(KEY_INSTANCE)
            .remove(KEY_DEVICE)
            .remove(KEY_DEVNAME)
            .remove(KEY_KEYS)
            .remove(KEY_TRACK)
            .apply()
    }

    /** 上报成功后记录时间戳；设置页与通知都读它。 */
    fun markReportAt(context: Context) {
        prefs(context).edit().putLong(KEY_LAST_REPORT, System.currentTimeMillis()).apply()
    }

    fun lastReportAt(context: Context): Long = prefs(context).getLong(KEY_LAST_REPORT, 0L)

    // ---------- 滞回 / 累计 / 锚点状态 ----------

    /** 行驶状态滞回：按 SensorGates 判定并落盘（2~5km/h 区间保持上一次状态）。 */
    fun drivingAfter(context: Context, speedKmh: Double): Boolean {
        val on = SensorGates.drivingState(prefs(context).getBoolean(KEY_DRIVING, false), speedKmh)
        prefs(context).edit().putBoolean(KEY_DRIVING, on).apply()
        return on
    }

    /** 当日里程：累计本次位移并落盘（跨天先清零，闸门见 SensorGates）。 */
    fun accumulateTrip(context: Context, point: Point, accuracyM: Double): Double {
        val p = prefs(context)
        val today = java.time.LocalDate.now().toString()
        // SharedPreferences 只有 Float 精度：里程以 Float 落盘、Double 参与计算
        val km = p.getFloat(KEY_TRIP_KM, 0f).toDouble()
        val day = p.getString(KEY_TRIP_DAY, "").orEmpty()
        if (day != today) {
            // 跨天清零：按自然日累计，换天从 0 开始并以当前点重新建立基准
            prefs(context).edit()
                .putFloat(KEY_TRIP_KM, 0f)
                .putString(KEY_TRIP_DAY, today)
                .putString(KEY_TRIP_BASE, encodePoint(point))
                .apply()
            return 0.0
        }
        val base = decodePoint(p.getString(KEY_TRIP_BASE, ""))
        if (base == null) {
            prefs(context).edit().putString(KEY_TRIP_BASE, encodePoint(point)).apply()
            return km
        }
        val stepMs = point.ts - base.ts
        val meters = SensorGates.distanceMeters(base.lat, base.lng, point.lat, point.lng)
        val next = SensorGates.accumulateTripKm(km, meters, accuracyM, stepMs)
        prefs(context).edit()
            .putString(KEY_TRIP_BASE, encodePoint(point))
            .putFloat(KEY_TRIP_KM, next.toFloat())
            .apply()
        return next
    }

    /** 当前里程（只读，不推进基准点）。 */
    fun tripKm(context: Context): Double = prefs(context).getFloat(KEY_TRIP_KM, 0f).toDouble()

    fun anchor(context: Context): Point? =
        Point(
            prefs(context).getFloat(KEY_ANCHOR_LAT, 0f).toDouble(),
            prefs(context).getFloat(KEY_ANCHOR_LNG, 0f).toDouble(),
            prefs(context).getLong(KEY_ANCHOR_TS, 0L),
        ).takeIf { it.lat != 0.0 && it.lng != 0.0 }

    fun saveAnchor(context: Context, point: Point) {
        prefs(context).edit()
            .putFloat(KEY_ANCHOR_LAT, point.lat.toFloat())
            .putFloat(KEY_ANCHOR_LNG, point.lng.toFloat())
            .putLong(KEY_ANCHOR_TS, point.ts)
            .apply()
    }

    fun trackBase(context: Context): Point? = decodePoint(prefs(context).getString(KEY_TRACK_BASE, ""))

    fun saveTrackBase(context: Context, point: Point) {
        prefs(context).edit().putString(KEY_TRACK_BASE, encodePoint(point)).apply()
    }

    /** 坐标串统一用 `纬度,经度,时间戳` 存储；解析失败视为无基线。 */
    private fun encodePoint(point: Point) = "${point.lat},${point.lng},${point.ts}"

    private fun decodePoint(raw: String?): Point? {
        val parts = raw.orEmpty().split(',')
        if (parts.size != 3) return null
        val lat = parts[0].toDoubleOrNull() ?: return null
        val lng = parts[1].toDoubleOrNull() ?: return null
        val ts = parts[2].toLongOrNull() ?: return null
        return Point(lat, lng, ts)
    }
}
