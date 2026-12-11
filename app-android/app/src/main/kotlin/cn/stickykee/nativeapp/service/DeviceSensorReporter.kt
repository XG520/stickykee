package cn.stickykee.nativeapp.service

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.telephony.TelephonyManager
import cn.stickykee.nativeapp.common.api.SensorApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 原生端本机传感器采集 / 上报器（对齐 docs/传感器原生采集开发规范.md）。
 *
 * 只采集启用项清单里的 key，逐项 try-catch；设备名由设置中的别名传入，
 * 传感器实体名由服务端 SENSOR_DEFS 的中文 Name 注册，这里只上报 key 和值。
 * 对外方法不抛异常，避免拖崩调用方协程。
 */
class DeviceSensorReporter(
    private val context: Context,
    private val api: SensorApi,
    private val instanceId: Long,
    private val deviceId: String,
) {
    companion object {
        /** 应用是否在前台，由 MainActivity 的 onResume/onPause 维护。 */
        @Volatile
        var foreground: Boolean = true
    }

    private val inFlight = AtomicBoolean(false)

    /** 立即采集并上报一次，返回实际上报的传感器项数。 */
    suspend fun reportNow(
        enabled: Set<String>,
        deviceName: String,
        trigger: String = "periodic",
    ): Result<Int> {
        if (instanceId <= 0L) return Result.failure(IllegalStateException("未选择实例"))
        if (!inFlight.compareAndSet(false, true)) return Result.success(0)
        return withContext(Dispatchers.IO) {
            try {
                val sensors = mutableMapOf<String, JsonElement>()
                for (key in enabled) {
                    runCatching { collect(key, trigger) }.getOrNull()?.let { sensors[key] = it }
                }
                if (sensors.isEmpty()) Result.success(0)
                else {
                    api.report(
                        instanceId = instanceId,
                        deviceId = deviceId,
                        deviceName = deviceName.ifBlank { deviceId },
                        manufacturer = Build.MANUFACTURER.ifBlank { "unknown" },
                        model = Build.MODEL.ifBlank { "android" },
                        osName = "android",
                        osVersion = Build.VERSION.RELEASE.ifBlank { "unknown" },
                        sensors = sensors,
                    )
                    Result.success(sensors.size)
                }
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                inFlight.set(false)
            }
        }
    }

    private fun collect(key: String, trigger: String): JsonObject? = when (key) {
        "battery_level" -> batteryLevel()?.let { buildJsonObject { put("state", it) } }
        "battery_state" -> batteryState()?.let { buildJsonObject { put("state", it) } }
        "connection_type" -> networkInfo().first.let { buildJsonObject { put("state", it) } }
        "network_quality" -> networkInfo().second.let { buildJsonObject { put("state", it) } }
        "wifi_ssid" -> wifiSsid()?.let { buildJsonObject { put("state", it) } }
        "bssid" -> wifiBssid()?.let { buildJsonObject { put("state", it) } }
        "screen_state" -> buildJsonObject { put("state", if (foreground) "on" else "off") }
        "current_time_zone" -> buildJsonObject {
            val tz = TimeZone.getDefault()
            put("state", tz.id)
            put("attributes", buildJsonObject { put("offset", (tz.rawOffset + tz.dstSavings) / 3_600_000.0) })
        }
        "last_update_trigger" -> buildJsonObject { put("state", trigger) }
        "app_version" -> appVersion()?.let { buildJsonObject { put("state", it) } }
        "light_sensor" -> oneShotLight()?.let { buildJsonObject { put("state", it) } }
        "proximity" -> oneShotProximity()?.let { (near, distance, max) ->
            buildJsonObject {
                put("state", if (near) "near" else "far")
                put("attributes", buildJsonObject {
                    put("distance", distance)
                    put("max_range", max)
                })
            }
        }
        else -> null
    }

    private fun batteryLevel(): Int? = runCatching {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val level = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (level != null && level in 0..100) level else {
            val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val l = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (l >= 0 && scale > 0) (l * 100 / scale) else null
        }
    }.getOrNull()

    private fun batteryState(): String? = runCatching {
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

    private fun networkInfo(): Pair<String, String> = runCatching {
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

    private fun wifiInfo(): android.net.wifi.WifiInfo? = runCatching {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        wm?.connectionInfo
    }.getOrNull()

    private fun wifiSsid(): String? = runCatching {
        wifiInfo()?.ssid?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
    }.getOrNull()

    private fun wifiBssid(): String? = runCatching {
        wifiInfo()?.bssid?.takeIf { it.isNotBlank() && it != "02:00:00:00:00:00" }
    }.getOrNull()

    private fun appVersion(): String? = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull()

    /** 光 / 接近传感器为瞬时事件型：注册监听取一帧即注销，取不到则不上报。 */
    private fun oneShotLight(): Int? = runCatching {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return null
        val sensor = sm.getDefaultSensor(Sensor.TYPE_LIGHT) ?: return null
        var value: Int? = null
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent?) { value = e?.values?.firstOrNull()?.toInt() }
            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
        }
        if (sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)) {
            Thread.sleep(120)
            sm.unregisterListener(listener)
        }
        value
    }.getOrNull()

    private fun oneShotProximity(): Triple<Boolean, Float, Float>? = runCatching {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return null
        val sensor = sm.getDefaultSensor(Sensor.TYPE_PROXIMITY) ?: return null
        var reading: Pair<Float, Float>? = null
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent?) {
                if (e != null) reading = (e.values.firstOrNull() ?: 0f) to sensor.maximumRange
            }
            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
        }
        if (sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)) {
            Thread.sleep(120)
            sm.unregisterListener(listener)
        }
        reading?.let { (distance, max) -> Triple(distance < max, distance, max) }
    }.getOrNull()
}
