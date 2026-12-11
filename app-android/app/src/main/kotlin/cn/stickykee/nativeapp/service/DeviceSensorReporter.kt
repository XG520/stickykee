package cn.stickykee.nativeapp.service

import android.content.Context
import android.os.Build
import cn.stickykee.nativeapp.common.api.ApiException
import cn.stickykee.nativeapp.common.api.SensorApi
import cn.stickykee.nativeapp.common.util.SensorGates
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 原生上报器（规范 §2/§4）：读持久化上下文 → 采集（SensorCollector）→ 上报（SensorApi.report）→ 落盘。
 *
 * 关键规则：
 *  - 上报由原生定时驱动，不依赖 WebView / 前端页面存活，所以实例与设备都从 SensorContextStore 读；
 *  - 防重入：AtomicBoolean，心跳与事件触发并发时只跑一份；
 *  - 401/403（token 失效）：清理上下文（保留 url/token）并把错误返回给调用方；
 *  - 上报成功写 `sensor_last_report`（设置页与通知都读它）；
 *  - `device_tracker` 开启时按去抖 / 定期对齐规则推送位置（位移 <50m 不重复推，静止满 10 分钟重推对齐）。
 * 对外方法不抛异常，避免拖崩调用方协程或前台服务。
 */
class DeviceSensorReporter(
    private val context: Context,
    private val api: SensorApi,
    private val instanceId: Long = 0L,
    private val deviceId: String = "",
) {
    companion object {
        /** 前台标志（screen_state），由 MainActivity 的 onResume/onPause 维护。 */
        var foreground: Boolean
            get() = SensorCollector.foreground
            set(value) { SensorCollector.foreground = value }
    }

    private val inFlight = AtomicBoolean(false)

    /** UI 入口（设置页 / 外壳）：立即采集并上报一次，返回实际上报项数。 */
    suspend fun reportNow(
        enabled: Set<String>,
        deviceName: String,
        trigger: String = "periodic",
    ): Result<Int> {
        val snap = SensorContextStore.read(context)
        return doReport(snap, enabled, deviceName, trigger)
    }

    /**
     * 服务侧入口（调用方无协程）：按持久化上下文采集上报，结果（成功项数 / 失败原因）回调给 UI。
     * 内部用 runBlocking 完成一次网络调用，不需要协程作用域。
     */
    fun report(trigger: String, onResult: (Result<Int>) -> Unit = {}) {
        val snap = SensorContextStore.read(context)
        onResult(runBlocking { doReport(snap, snap.keys, snap.deviceName, trigger) })
    }

    private suspend fun doReport(
        snap: SensorContextStore.Snapshot,
        keys: Set<String>,
        deviceName: String,
        trigger: String,
    ): Result<Int> {
        val inst = if (instanceId > 0L) instanceId else snap.instanceId
        val dev = deviceId.ifBlank { snap.deviceId }
        if (inst <= 0L || dev.isBlank()) return Result.failure(IllegalStateException("未选择实例或设备"))
        if (keys.isEmpty()) return Result.success(0)
        if (!inFlight.compareAndSet(false, true)) return Result.failure(IllegalStateException("上一次上报仍在进行"))
        return try {
            val data = SensorCollector.collect(context, keys, trigger)
            if (data.isEmpty()) Result.success(0)
            else {
                try {
                    api.report(
                        instanceId = inst,
                        deviceId = dev,
                        deviceName = deviceName.ifBlank { snap.deviceName }.ifBlank { dev },
                        manufacturer = Build.MANUFACTURER.ifBlank { "unknown" },
                        model = Build.MODEL.ifBlank { "android" },
                        osName = "android",
                        osVersion = Build.VERSION.RELEASE.ifBlank { "unknown" },
                        sensors = data,
                    )
                } catch (e: Exception) {
                    // token 失效（401/403）：清会话字段后返回错误，下一轮登录重新写入上下文
                    if (isAuthError(e)) SensorContextStore.clearSession(context)
                    return Result.failure(e)
                }
                SensorContextStore.markReportAt(context)
                // 位置推送失败不影响传感器上报结果（device_tracker 不在 SENSOR_DEFS，走独立端点）
                runCatching { pushTracker(snap.copy(instanceId = inst, deviceId = dev)) }
                Result.success(data.size)
            }
        } finally {
            inFlight.set(false)
        }
    }

    /** device_tracker 推送：GPS 优先、网络点须过闸门；按 SensorGates 去抖与定期对齐。 */
    private suspend fun pushTracker(snap: SensorContextStore.Snapshot) {
        if (!snap.trackEnabled) return
        val fix = SensorCollector.trackedFix(context) ?: return
        val now = System.currentTimeMillis()
        val base = SensorContextStore.trackBase(context)
        val moved = if (base == null) 0.0
            else SensorGates.distanceMeters(base.lat, base.lng, fix.latitude, fix.longitude)
        val sincePush = if (base == null) 0L else now - base.ts
        if (!SensorGates.trackerPushDecision(base != null, moved, sincePush, now - fix.time)) return
        api.pushTracker(snap.instanceId, snap.deviceId, fix.latitude, fix.longitude, fix.accuracy.toDouble())
        SensorContextStore.saveTrackBase(context, SensorContextStore.Point(fix.latitude, fix.longitude, now))
    }

    private fun isAuthError(e: Exception): Boolean =
        e is ApiException.Unauthorized || (e is ApiException.Server && e.httpStatus == 403)
}
