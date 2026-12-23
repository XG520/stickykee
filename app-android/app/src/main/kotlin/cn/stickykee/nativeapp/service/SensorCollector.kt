package cn.stickykee.nativeapp.service

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Geocoder
import android.location.GpsStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Handler
import android.os.HandlerThread
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import cn.stickykee.nativeapp.band.MiBandCache
import cn.stickykee.nativeapp.band.MiBandStore
import cn.stickykee.nativeapp.common.health.SleepQualityReport
import cn.stickykee.nativeapp.common.util.SensorGates
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.TimeZone

/**
 * 原生唯一采集器（规范 §5.1）：按启用项逐项采集，每项 runCatching，失败只跳过该项。
 *
 * 定位集中在这里维护（GPS + NETWORK + PASSIVE 多 provider 监听），采集与 device_tracker
 * 共用同一份缓存，保证「无 fix / 旧 fix / 网络点跳飞」不会污染 HA 实体：
 *  - 只有卫星定位点能建立可信锚点（并落盘，重启后 10 分钟内仍可校验）；
 *  - 网络点须连续两次自洽（≤100m）或距锚点 <500m 才采信；
 *  - 逆地理只用卫星定位的坐标做缓存（缓存空则每次请求，失败保留旧值）；
 *  - 公网 IP 缓存 5 分钟；卫星数取 GpsStatus 在搜计数。
 * 阈值判定集中在 commonMain 的 SensorGates，本文件只负责取数与落盘。
 */
object SensorCollector {

    private val sleepReportJson = Json { ignoreUnknownKeys = true }

    /** 应用是否在前台（screen_state），由 MainActivity 的 onResume/onPause 维护。 */
    @Volatile
    var foreground: Boolean = true

    /**
     * 位置显著变化回调（后台地理围栏的关键触发）：
     * 通过闸门的定位点相对上一次可信点位移达到阈值时立即通知，供心跳服务即时上报，
     * 不再依赖下一轮定时心跳。回调在定位线程触发，实现方需自行切到服务线程。
     */
    @Volatile
    var onSignificantMove: ((Location) -> Unit)? = null

    /** 位置变化通知阈值与去抖，避免边走边刷导致上报风暴。 */
    private const val MOVE_NOTIFY_M = 50.0
    private const val MOVE_NOTIFY_MIN_GAP_MS = 15_000L
    @Volatile private var lastMoveNotifyAt = 0L

    // ---------- 定位缓存 ----------

    @Volatile private var gpsFix: Location? = null
    @Volatile private var gpsFixAt: Long = 0L
    @Volatile private var netFix: Location? = null
    @Volatile private var netFixAt: Long = 0L
    /** 最近一次通过闸门的定位（GPS 或可信网络点），用于逆地理，避免旧 GPS 点把所在位置钉在家里。 */
    @Volatile private var lastAcceptedFix: Location? = null
    @Volatile private var prevNetPoint: Location? = null
    @Volatile private var anchorPersistAt: Long = 0L

    private var locThread: HandlerThread? = null
    private var locHandler: Handler? = null
    private var locManager: LocationManager? = null
    private var locListener: LocationListener? = null

    // ---------- 环境光 / 接近：懒注册监听，缓存最近读数 ----------

    @Volatile private var lightValue: Int? = null
    @Volatile private var proxNear: Boolean? = null
    @Volatile private var proxDistance: Float = 0f
    @Volatile private var proxMaxRange: Float = 0f
    private var sensorManager: SensorManager? = null
    private var sensorListener: SensorEventListener? = null
    private var sensorsRegistered: Boolean = false
    private var sensorTypesWanted: Set<Int> = emptySet()

    // ---------- 逆地理 / 公网 IP 缓存 ----------

    @Volatile private var geocodeCache: String = ""
    @Volatile private var geocodePoint: SensorContextStore.Point? = null
    @Volatile private var publicIpCache: String = ""
    @Volatile private var publicIpAt: Long = 0L
    private var geocoder: Geocoder? = null

    private const val PUBLIC_IP_TTL_MS = 5 * 60 * 1000L
    private const val ANCHOR_PERSIST_THROTTLE_MS = 60 * 1000L
    /** 逆地理地址复用半径：位移小于该值复用原地址，超过则必须重新解析，不能沿用旧地址。 */
    private const val GEOCODE_REUSE_METERS = SensorGates.GEOCODE_REUSE_MAX_M
    private const val IP_SOURCES = "https://api.ipify.org,https://ifconfig.me/ip,https://ipecho.net/plain,https://ipinfo.io/ip"

    /** 手环传感器 key 清单：采集与即时上报共用，不按 8 Pro / 9 Pro 型号分支。 */
    val BAND_SENSOR_KEYS: Set<String> = setOf(
        "band_battery", "band_charging", "band_steps", "band_calories", "band_distance",
        "band_heart_rate", "band_hr_resting", "band_standing", "band_sleep", "band_spo2",
    )

    /**
     * 依赖持续定位监听的传感器项。只有启用项命中这里（或开启 device_tracker 轨迹）时
     * 才注册 GPS/NETWORK/PASSIVE 监听；仅订阅电池、网络等传感器时不启动定位，避免后台
     * GNSS 常驻耗电。启用这些项时监听参数（5s/0m、多 provider、阈值闸门）保持不变。
     */
    val LOCATION_SENSOR_KEYS: Set<String> = SensorGates.LOCATION_SENSOR_KEYS

    fun needsLocation(keys: Set<String>, trackEnabled: Boolean): Boolean =
        SensorGates.needsLocation(keys, trackEnabled)

    /**
     * 按启用项同步定位监听：需要定位时保持原有注册逻辑，否则立即注销释放 GNSS。
     */
    fun syncLocationTrackingFor(context: Context, keys: Set<String>, trackEnabled: Boolean) {
        if (needsLocation(keys, trackEnabled)) syncLocationTracking(context) else stopLocationTracking()
    }

    /**
     * 采集启用项：key → `{state, attributes?}`（SensorApi.report 的 sensors 结构）。
     * 每项独立 runCatching，任何一项失败只跳过该项，不中断整批。
     */
    fun collect(context: Context, keys: Set<String>, trigger: String): Map<String, JsonElement> {
        if (keys.isEmpty()) return emptyMap()
        syncSensorListeners(context, keys)
        syncLocationTrackingFor(context, keys, SensorContextStore.read(context).trackEnabled)
        val out = LinkedHashMap<String, JsonElement>()
        for (key in keys) {
            // 手环数据由 BandSensorReporter 按独立手环设备上报；手机心跳不采集 band_*，
            // 避免同一批数据在手机 mobile_app 下再注册一份。
            if (key in BAND_SENSOR_KEYS) continue
            runCatching { collectOne(context, key, trigger) }.getOrNull()?.let { out[key] = it }
        }
        return out
    }

    /** 只采集手环缓存；连接/无数据时对应项自然跳过，供手环数据变更后即时上报。 */
    fun collectBand(context: Context, trigger: String): Map<String, JsonElement> {
        val out = LinkedHashMap<String, JsonElement>()
        for (key in BAND_SENSOR_KEYS) {
            runCatching { collectOne(context, key, trigger) }.getOrNull()?.let { out[key] = it }
        }
        return out
    }

    /**
     * device_tracker / 里程用取位：GPS 优先，网络点须过 §3 闸门；缓存无新鲜点时
     * 退到最后已知位置（监听未建立前靠 lastKnown），拿不到返回 null（不上报该项）。
     */
    @Suppress("DEPRECATION")
    fun trackedFix(context: Context): Location? {
        val now = System.currentTimeMillis()
        val fresh = gpsFix?.takeIf { SensorGates.isFresh(now - gpsFixAt) }
        if (fresh != null) {
            lastAcceptedFix = fresh
            return fresh
        }
        val net = netFix?.takeIf { SensorGates.isFresh(now - netFixAt) && trackedPointOk(context, it) }
        if (net != null) {
            lastAcceptedFix = net
            return net
        }
        val lm = locationManager(context) ?: return null
        if (!hasLocationPermission(context)) return null
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
            val last = runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
            if (last != null && SensorGates.isFresh(now - last.time) && SensorGates.accuracyOk(last.accuracy.toDouble())) {
                // device_tracker 会直接采信这个 lastKnown 点，逆地理缓存也必须同步为同一坐标；
                // 否则后续没有新 fix 时，所在位置传感器会退回旧家坐标解析的地址。
                lastAcceptedFix = last
                return last
            }
        }
        return null
    }

    /** 注册多 provider 监听（幂等）；无权限或 provider 不可用时静默跳过。 */
    fun syncLocationTracking(context: Context) {
        if (locListener != null) return
        if (!hasLocationPermission(context)) return
        val lm = locationManager(context) ?: return
        val thread = HandlerThread("sk-sensor-location").also { it.start() }
        locThread = thread
        val handler = Handler(thread.looper)
        locHandler = handler
        locManager = lm
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                acceptLocation(context, location)
            }

            // minSdk 26 仍可能被回调，保留空实现避免高版本行为差异
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}

            @Deprecated("API 30 起不再回调")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
        }
        locListener = listener
        // 在监听线程内注册，回调直接投递到该线程的 Looper（兼容低版本 API）
        // 5s / 0m：1s 的 GPS 轮询在后台会明显抬升耗电，5s 已足够围栏触发的及时性
        handler.post {
            // 注册任务可能与关闭竞争：执行前确认仍是当前监听，避免关闭后仍残留定位回调
            if (locListener !== listener) return@post
            for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
                runCatching { lm.requestLocationUpdates(provider, 5000L, 0f, listener) }
            }
        }
    }

    /** 注销监听并结束监听线程（服务销毁时调用）。 */
    fun stopLocationTracking() {
        val lm = locManager
        val listener = locListener
        if (lm != null && listener != null) runCatching { lm.removeUpdates(listener) }
        locListener = null
        locManager = null
        locHandler = null
        locThread?.quitSafely()
        locThread = null
    }

    /** 释放光 / 接近监听（服务销毁时调用）。 */
    fun releaseSensorListeners() {
        val sm = sensorManager
        val listener = sensorListener
        if (sm != null && listener != null && sensorsRegistered) runCatching { sm.unregisterListener(listener) }
        sensorsRegistered = false
        sensorTypesWanted = emptySet()
        sensorListener = null
        sensorManager = null
    }

    // ---------- 逐项采集 ----------

    private fun collectOne(context: Context, key: String, trigger: String): JsonObject? {
        val band = if (key.startsWith("band_")) MiBandStore.cache(context) else MiBandCache()
        return when (key) {
        "battery_level" -> batteryLevel(context)?.let { buildJsonObject { put("state", it) } }
        "battery_state" -> batteryState(context)?.let { buildJsonObject { put("state", it) } }
        "connection_type" -> networkInfo(context).first.let { buildJsonObject { put("state", it) } }
        "network_quality" -> networkInfo(context).second.let { buildJsonObject { put("state", it) } }
        "wifi_ssid" -> wifiSsid(context)?.let { buildJsonObject { put("state", it) } }
        "bssid" -> wifiBssid(context)?.let { buildJsonObject { put("state", it) } }
        "screen_state" -> buildJsonObject { put("state", if (foreground) "on" else "off") }
        "public_ip" -> publicIp().let { buildJsonObject { put("state", it) } }
        "current_time_zone" -> buildJsonObject {
            val tz = TimeZone.getDefault()
            put("state", tz.id)
            put("attributes", buildJsonObject { put("offset", (tz.rawOffset + tz.dstSavings) / 3_600_000.0) })
        }
        "last_update_trigger" -> buildJsonObject { put("state", trigger) }
        "app_version" -> appVersion(context)?.let { buildJsonObject { put("state", it) } }
        "light_sensor" -> lightValue?.let { buildJsonObject { put("state", it) } }
        "proximity" -> proxNear?.let { near ->
            buildJsonObject {
                put("state", if (near) "near" else "far")
                put("attributes", buildJsonObject {
                    put("distance", proxDistance)
                    put("max_range", proxMaxRange)
                })
            }
        }
        "geocoded_location" -> geocode(context)
        // 汽车组与 GPS 组：无有效卫星定位时整个键跳过（不用网络定位顶替）
        "car_speed" -> gpsFix?.let { fix ->
            buildJsonObject {
                put("state", String.format(Locale.US, "%.2f", fix.speed * 3.6))
                put("attributes", motionAttributes(fix))
            }
        }
        "car_heading" -> gpsFix?.let { fix ->
            if (fix.bearing < 0f) null else buildJsonObject {
                put("state", headingName(fix.bearing.toDouble()))
                put("attributes", motionAttributes(fix))
            }
        }
        "driving" -> gpsFix?.let { fix ->
            val on = SensorContextStore.drivingAfter(context, fix.speed * 3.6)
            buildJsonObject {
                put("state", if (on) "driving" else "parked")
                put("attributes", motionAttributes(fix))
            }
        }
        "trip_today" -> gpsFix?.let { fix ->
            val point = SensorContextStore.Point(fix.latitude, fix.longitude, fix.time)
            val km = SensorContextStore.accumulateTrip(context, point, fix.accuracy.toDouble())
            buildJsonObject {
                put("state", String.format(Locale.US, "%.2f", km))
                put("attributes", motionAttributes(fix))
            }
        }
        "altitude" -> gpsFix?.takeIf { !it.altitude.isNaN() }?.let { fix ->
            buildJsonObject {
                put("state", String.format(Locale.US, "%.1f", fix.altitude))
                put("attributes", motionAttributes(fix))
            }
        }
        "gps_accuracy" -> gpsFix?.let { fix ->
            buildJsonObject {
                put("state", String.format(Locale.US, "%.1f", fix.accuracy))
                put("attributes", motionAttributes(fix))
            }
        }
        "gps_satellites" -> gpsFix?.let { fix ->
            val count = satelliteCount(context, fix)
            if (count < 0) null else buildJsonObject {
                put("state", count)
                put("attributes", motionAttributes(fix))
            }
        }
        "location" -> trackedFix(context)?.let { fix ->
            buildJsonObject {
                put("state", "${fix.latitude},${fix.longitude}")
                put("attributes", motionAttributes(fix))
            }
        }
        // 小米手环直连数据（由 MiBandRuntime 连接并缓存，未连接/无数据时跳过该项）
        "band_battery" -> band.batteryLevel?.let { buildJsonObject { put("state", it) } }
        "band_charging" -> band.batteryLevel?.let {
            val state = when (band.charging) {
                true -> "charging"
                false -> "discharging"
                null -> null
            }
            state?.let { s -> buildJsonObject { put("state", s) } }
        }
        "band_steps" -> (band.liveSteps ?: band.todaySteps)?.let { buildJsonObject { put("state", it) } }
        "band_calories" -> (band.liveCalories ?: band.todayCalories)?.let { buildJsonObject { put("state", it) } }
        "band_distance" -> band.todayDistanceMeters?.let { buildJsonObject { put("state", it) } }
        "band_heart_rate" -> band.liveHeartRate?.takeIf { it > 0 }?.let { buildJsonObject { put("state", it) } }
        "band_hr_resting" -> band.todayHrResting?.takeIf { it > 0 }?.let { buildJsonObject { put("state", it) } }
        "band_standing" -> band.liveStandingHours?.let { buildJsonObject { put("state", it) } }
        "band_spo2" -> band.spo2Avg?.takeIf { it in 50..100 }?.let { avg ->
            buildJsonObject {
                put("state", avg)
                put("attributes", buildJsonObject {
                    band.spo2Min?.takeIf { it in 50..100 }?.let { put("min_percent", it) }
                    band.spo2Max?.takeIf { it in 50..100 }?.let { put("max_percent", it) }
                    if (band.spo2Date.isNotBlank()) put("date", band.spo2Date)
                    put("source", "band_daily_details")
                })
            }
        }
        "band_sleep" -> band.todaySleepMinutes?.let { total ->
            val report = band.sleepReportJson?.let { raw ->
                runCatching {
                    sleepReportJson.decodeFromString<SleepQualityReport>(raw)
                }.getOrNull()
            }
            buildJsonObject {
                put("state", total)
                put("attributes", buildJsonObject {
                    band.sleepDeepMinutes?.let { put("deep_minutes", it) }
                    band.sleepLightMinutes?.let { put("light_minutes", it) }
                    band.sleepRemMinutes?.let { put("rem_minutes", it) }
                    band.sleepAwakeMinutes?.let { put("awake_minutes", it) }
                    put("date", band.todayDate)
                    if (report != null) {
                        put("score", report.score)
                        put("grade", report.grade.label)
                        put("sleep_efficiency_percent", report.sleepEfficiencyPercent)
                        put("sleep_onset_latency_minutes", report.sleepOnsetLatencyMinutes)
                        put("awakenings", report.awakenings)
                        put("waso_minutes", report.wakeAfterSleepOnsetMinutes)
                        put("deep_percent", report.deepPercent)
                        put("rem_percent", report.remPercent)
                        put("confidence", report.confidence)
                        put("algorithm_version", report.algorithmVersion)
                    } else {
                        band.sleepScore?.let { put("score", it) }
                    }
                })
            }
        }
        else -> null
        }
    }

    private fun motionAttributes(fix: Location): JsonObject = buildJsonObject {
        put("lat", fix.latitude)
        put("lng", fix.longitude)
        put("accuracy", fix.accuracy.toDouble())
        put("provider", fix.provider.orEmpty())
    }

    // ---------- 定位质量闸门 ----------

    private fun acceptLocation(context: Context, location: Location) {
        val now = System.currentTimeMillis()
        // 注册监听瞬间系统会投递几十分钟前的缓存 fix，必须先过新鲜度与精度闸门
        if (!SensorGates.isFresh(now - location.time)) return
        if (!SensorGates.accuracyOk(location.accuracy.toDouble())) return
        // 先记录上一个可信点，更新缓存后再判断位移，避免拿自己比自己
        val prev = lastAcceptedFix
        val moved = if (prev == null) Double.MAX_VALUE
            else SensorGates.distanceMeters(prev.latitude, prev.longitude, location.latitude, location.longitude)
        if (location.provider == LocationManager.GPS_PROVIDER) {
            gpsFix = location
            gpsFixAt = location.time
            lastAcceptedFix = location
            persistAnchor(context, location)
        } else {
            if (!trackedPointOk(context, location)) return
            netFix = location
            netFixAt = location.time
            lastAcceptedFix = location
        }
        // 位移达到阈值（例如跨进/跨出地理围栏）时立即通知，不必等下一轮心跳
        if (moved >= MOVE_NOTIFY_M && now - lastMoveNotifyAt >= MOVE_NOTIFY_MIN_GAP_MS) {
            lastMoveNotifyAt = now
            onSignificantMove?.invoke(location)
        }
    }

    /** 非卫星点的可信性：锚点缺失/过期放行，否则须距锚点 <500m 或连续两次自洽。 */
    private fun trackedPointOk(context: Context, location: Location): Boolean {
        if (!SensorGates.accuracyOk(location.accuracy.toDouble())) return false
        val anchor = SensorContextStore.anchor(context)
        val anchorAge = if (anchor == null) -1L else System.currentTimeMillis() - anchor.ts
        val distAnchor = if (anchor == null) 0.0
            else SensorGates.distanceMeters(anchor.lat, anchor.lng, location.latitude, location.longitude)
        val prev = prevNetPoint
        val distPrevNet = if (prev == null || prev.provider == LocationManager.GPS_PROVIDER) -1.0
            else SensorGates.distanceMeters(prev.latitude, prev.longitude, location.latitude, location.longitude)
        val ok = SensorGates.networkTrusted(anchorAge, distAnchor, distPrevNet)
        prevNetPoint = location
        return ok
    }

    private fun persistAnchor(context: Context, location: Location) {
        val now = System.currentTimeMillis()
        if (now - anchorPersistAt < ANCHOR_PERSIST_THROTTLE_MS) return
        anchorPersistAt = now
        SensorContextStore.saveAnchor(context, SensorContextStore.Point(location.latitude, location.longitude, location.time))
    }

    // ---------- 各采集项实现（失败返回 null，由调用方跳过） ----------

    private fun batteryLevel(context: Context): Int? = runCatching {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val level = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (level != null && level in 0..100) level else {
            val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val l = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (l >= 0 && scale > 0) (l * 100 / scale) else null
        }
    }.getOrNull()

    private fun batteryState(context: Context): String? = runCatching {
        val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        when (sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "charging"
            BatteryManager.BATTERY_STATUS_FULL -> "full"
            BatteryManager.BATTERY_STATUS_DISCHARGING,
            BatteryManager.BATTERY_STATUS_NOT_CHARGING,
            -> "discharging"
            else -> null
        }
    }.getOrNull()

    private fun networkInfo(context: Context): Pair<String, String> = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val transport = when {
            caps == null -> "unavailable"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "unavailable"
        }
        val quality = if (transport == "cellular") {
            val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            cellularQuality(tm?.networkType)
        } else transport
        transport to quality
    }.getOrElse { "unavailable" to "unavailable" }

    private fun cellularQuality(type: Int?): String = when (type) {
        TelephonyManager.NETWORK_TYPE_NR -> "5g"
        TelephonyManager.NETWORK_TYPE_LTE -> "4g"
        TelephonyManager.NETWORK_TYPE_UMTS,
        TelephonyManager.NETWORK_TYPE_HSDPA,
        TelephonyManager.NETWORK_TYPE_HSUPA,
        TelephonyManager.NETWORK_TYPE_HSPA,
        TelephonyManager.NETWORK_TYPE_EVDO_0,
        TelephonyManager.NETWORK_TYPE_EVDO_A,
        TelephonyManager.NETWORK_TYPE_EVDO_B,
        TelephonyManager.NETWORK_TYPE_EHRPD,
        -> "3g"
        TelephonyManager.NETWORK_TYPE_GSM,
        TelephonyManager.NETWORK_TYPE_GPRS,
        TelephonyManager.NETWORK_TYPE_EDGE,
        TelephonyManager.NETWORK_TYPE_CDMA,
        TelephonyManager.NETWORK_TYPE_1xRTT,
        -> "2g"
        else -> "cellular"
    }

    private fun wifiInfo(context: Context): android.net.wifi.WifiInfo? = runCatching {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        wm?.connectionInfo
    }.getOrNull()

    private fun wifiSsid(context: Context): String? =
        wifiInfo(context)?.ssid?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }

    private fun wifiBssid(context: Context): String? =
        wifiInfo(context)?.bssid?.takeIf { it.isNotBlank() && it != "02:00:00:00:00:00" }

    private fun appVersion(context: Context): String? = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull()

    /** 公网 IP：5 分钟缓存，多源回退；全部失败时保留旧值（不覆盖为空）。 */
    private fun publicIp(): String {
        if (publicIpCache.isNotBlank() && System.currentTimeMillis() - publicIpAt < PUBLIC_IP_TTL_MS) return publicIpCache
        for (source in IP_SOURCES.split(',')) {
            val ip = runCatching { fetchPublicIp(source) }.getOrNull()
            if (!ip.isNullOrBlank()) {
                publicIpCache = ip
                publicIpAt = System.currentTimeMillis()
                return publicIpCache
            }
        }
        return publicIpCache
    }

    private fun fetchPublicIp(url: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 4000
        conn.readTimeout = 4000
        conn.setRequestProperty("User-Agent", "StickyKeeNative/1.0")
        try {
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8).trim()
            return body.lineSequence().firstOrNull { IP_PATTERN.matches(it) }
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    /**
     * 逆地理：与 device_tracker 使用同一份最新可信定位（GPS 或通过闸门的网络点），
     * 不再只看 GPS 缓存，避免离开家后只有网络定位时仍显示旧 GPS 点解析的家里地址。
     *
     * 坐标不变（约 <100m）时复用缓存地址；超过 100m 必须重新解析。
     * 若远处解析失败，返回坐标兜底而不是回退旧地址，并保留旧缓存坐标以便下次心跳继续重试解析。
     */
    private fun geocode(context: Context): JsonObject? {
        val fix = trackedFix(context) ?: lastAcceptedFix ?: return null
        val cached = geocodeCache
        val point = geocodePoint
        val moved = if (point == null) Double.MAX_VALUE
            else SensorGates.distanceMeters(point.lat, point.lng, fix.latitude, fix.longitude)
        val reusable = SensorGates.geocodeCacheReusable(
            hasCache = cached.isNotBlank(),
            hasCachePoint = point != null,
            movedMeters = moved,
            reuseMaxM = GEOCODE_REUSE_METERS,
        )
        if (reusable) {
            return geocodeJson(cached, fix)
        }
        val found = if (Geocoder.isPresent()) {
            val gm = geocoder ?: Geocoder(context, Locale.CHINA).also { geocoder = it }
            runCatching {
                gm.getFromLocation(fix.latitude, fix.longitude, 1)
                    ?.firstOrNull()?.let { it.getAddressLine(0).ifBlank { it.adminArea.orEmpty() } }
            }.getOrNull()
        } else null
        if (!found.isNullOrBlank()) {
            geocodeCache = found
            geocodePoint = SensorContextStore.Point(fix.latitude, fix.longitude, fix.time)
            return geocodeJson(found, fix)
        }
        // 仍在缓存地址附近且解析暂时失败：沿用附近地址；已经远离则坐标兜底，绝不把旧家地址报成当前位置。
        if (reusable) {
            return geocodeJson(cached, fix)
        }
        return geocodeJson(
            String.format(Locale.US, "%.5f,%.5f", fix.latitude, fix.longitude),
            fix,
        )
    }

    private fun geocodeJson(state: String, fix: Location): JsonObject = buildJsonObject {
        put("state", state)
        put("attributes", buildJsonObject { put("lat", fix.latitude); put("lng", fix.longitude) })
    }

    /** 卫星数：fix extras 优先，否则用 GpsStatus 在搜计数（优先实际参与定位的数量）。 */
    private fun satelliteCount(context: Context, fix: Location): Int {
        val fromExtras = fix.extras?.getInt("satellites", -1) ?: -1
        if (fromExtras >= 0) return fromExtras
        val lm = locationManager(context) ?: return -1
        @Suppress("DEPRECATION")
        val status = runCatching { lm.getGpsStatus(null) }.getOrNull() ?: return -1
        var used = 0
        var tracked = 0
        for (satellite in status.satellites) {
            tracked += 1
            if (satellite.usedInFix()) used += 1
        }
        return if (used > 0) used else tracked
    }

    private fun headingName(bearing: Double): String {
        val directions = listOf("北", "东北", "东", "东南", "南", "西南", "西", "西北")
        return directions[((bearing + 22.5) % 360 / 45).toInt()]
    }

    /**
     * 按启用项同步环境光 / 接近传感器监听：只有订阅 light_sensor / proximity 时才注册，
     * 两者都未启用时立即注销，避免无关传感器常驻拉高采样耗电。
     */
    private fun syncSensorListeners(context: Context, keys: Set<String>) {
        val wanted = buildSet {
            if ("light_sensor" in keys) add(Sensor.TYPE_LIGHT)
            if ("proximity" in keys) add(Sensor.TYPE_PROXIMITY)
        }
        if (wanted.isEmpty()) {
            if (sensorsRegistered || sensorListener != null) releaseSensorListeners()
            return
        }
        if (sensorsRegistered && wanted == sensorTypesWanted) return
        if (sensorsRegistered || sensorListener != null) releaseSensorListeners()
        val sm = (context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager).also { sensorManager = it }
        if (sm == null) return
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                val sensor = event?.sensor ?: return
                val value = event.values.firstOrNull() ?: return
                when (sensor.type) {
                    Sensor.TYPE_LIGHT -> lightValue = value.toInt()
                    Sensor.TYPE_PROXIMITY -> {
                        proxMaxRange = sensor.maximumRange
                        proxDistance = value
                        proxNear = proxDistance < proxMaxRange
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        sensorListener = listener
        var registered = false
        for (type in wanted) {
            val sensor = runCatching { sm.getDefaultSensor(type) }.getOrNull() ?: continue
            if (runCatching { sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL) }.getOrDefault(false)) registered = true
        }
        sensorsRegistered = registered
        sensorTypesWanted = wanted
    }

    private fun locationManager(context: Context): LocationManager? = runCatching {
        context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    }.getOrNull()

    private val IP_PATTERN = Regex("^(\\d{1,3}\\.){3}\\d{1,3}$")

    private fun hasLocationPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
}
