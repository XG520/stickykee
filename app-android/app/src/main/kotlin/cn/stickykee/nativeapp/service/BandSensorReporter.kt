package cn.stickykee.nativeapp.service

import android.content.Context
import android.os.Build
import cn.stickykee.nativeapp.band.MiBandCache
import cn.stickykee.nativeapp.band.MiBandStore
import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.api.ApiException
import cn.stickykee.nativeapp.common.api.SensorApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 手环传感器即时上报器。
 *
 * 与手机传感器心跳解耦：MiBandRuntime 收到电量、实时步数/心率、活动汇总后调用 [schedule]，
 * 采集器只映射 `MiBandCache` 通用字段，不区分 8 Pro / 9 Pro 型号。手环设备标识取 MAC（无 MAC 时退到序列号），
 * 因此其他手机安装本 APK 并绑定同一手环后，也会更新同一台 HA 手环设备。
 */
object BandSensorReporter {

    private const val MIN_GAP_MS = 3_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = AtomicBoolean(false)

    @Volatile private var lastReportAt = 0L
    @Volatile private var lastFingerprint = ""

    fun schedule(context: Context, trigger: String) {
        scope.launch {
            runCatching { report(context, trigger) }
        }
    }

    suspend fun report(context: Context, trigger: String): Result<Int> {
        val snap = SensorContextStore.read(context)
        if (snap.serverUrl.isBlank() || snap.token.isBlank() || snap.instanceId <= 0L || snap.deviceId.isBlank()) {
            return Result.failure(IllegalStateException("传感器上报上下文未就绪"))
        }

        val cache = MiBandStore.cache(context)
        val sensors = SensorCollector.collectBand(context, trigger)
        if (sensors.isEmpty()) return Result.success(0)

        val bandId = bandDeviceId(context, cache)
        if (bandId.isBlank()) return Result.failure(IllegalStateException("手环标识缺失"))

        val now = System.currentTimeMillis()
        val fingerprint = sensors.toString()
        if (now - lastReportAt < MIN_GAP_MS && fingerprint == lastFingerprint) return Result.success(0)

        if (!inFlight.compareAndSet(false, true)) {
            return Result.failure(IllegalStateException("上一次手环上报仍在进行"))
        }
        return try {
            val client = ApiClient(snap.serverUrl).apply { configureAuth(snap.token) }
            val api = SensorApi(client)
            val bandName = MiBandStore.deviceName(context).ifBlank { cache.model }.ifBlank { "小米手环" }
            val bandModel = cache.model.ifBlank { "Smart Band" }
            api.report(
                instanceId = snap.instanceId,
                deviceId = snap.deviceId,
                deviceName = snap.deviceName.ifBlank { snap.deviceId },
                // 兼容旧后端时顶层仍描述上报手机；手环型号只放在 band_* 字段，
                // 避免旧逻辑把手机 mobile_app 设备的型号/系统改成手环。
                manufacturer = Build.MANUFACTURER.ifBlank { "android" },
                model = Build.MODEL.ifBlank { "android" },
                osName = "android",
                osVersion = Build.VERSION.RELEASE.ifBlank { "unknown" },
                sensors = sensors,
                bandDeviceId = bandId,
                bandDeviceName = bandName,
                bandModel = bandModel,
                bandOnly = true,
            )
            lastReportAt = now
            lastFingerprint = fingerprint
            Result.success(sensors.size)
        } catch (e: Exception) {
            if (isAuthError(e)) SensorContextStore.clearSession(context)
            Result.failure(e)
        } finally {
            inFlight.set(false)
        }
    }

    /** 稳定手环设备 ID：MAC 优先；没有 MAC 时用序列号，避免按手机 ANDROID_ID 区分。 */
    private fun bandDeviceId(context: Context, cache: MiBandCache): String {
        val mac = MiBandStore.deviceAddress(context).uppercase().filter { it.isLetterOrDigit() }
        if (mac.isNotBlank()) return "band_$mac"
        val serial = cache.serialNumber.uppercase().filter { it.isLetterOrDigit() }
        if (serial.isNotBlank()) return "band_sn_$serial"
        return ""
    }

    private fun isAuthError(e: Exception): Boolean =
        e is ApiException.Unauthorized || (e is ApiException.Server && e.httpStatus == 403)
}
