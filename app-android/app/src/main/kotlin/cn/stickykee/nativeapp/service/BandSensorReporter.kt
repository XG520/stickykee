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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 手环传感器即时上报器（批量 + 原始数据 + 本地待发送队列 + 失败重试）。
 *
 * 与手机传感器心跳解耦：MiBandRuntime 收到电量、实时步数/心率、活动汇总后调用 [schedule]。
 * 每条上报记录同时携带处理后指标（metrics，保持旧 HA 实体兼容）和手环原始数据（raw），
 * 先写入本地 SharedPreferences 队列，再批量 POST /instances/{id}/band/records；
 * 服务端先事务落库（按 record_id 幂等），随后完成 HA mobile_app 设备注册与状态同步。
 * 网络失败时记录保留在本地队列，下一次事件或延迟重试自动补发。
 */
object BandSensorReporter {

    private const val QUEUE_PREFS = "band_upload_queue"
    private const val KEY_QUEUE = "queue"
    private const val MAX_QUEUE = 200
    private const val BATCH_SIZE = 50
    private const val MAX_RETRY = 2

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = AtomicBoolean(false)
    private val queueLock = Any()
    private val retryLock = AtomicBoolean(false)

    @Volatile private var lastReportAt = 0L
    @Volatile private var lastFingerprint = ""
    @Volatile private var flushRequested = false

    /** 复用 ApiClient/SensorApi（含 HTTP 连接池），避免每次手环上报都新建客户端与线程池。 */
    private var cachedApiKey: String = ""
    private var cachedApi: SensorApi? = null

    private fun apiFor(snap: SensorContextStore.Snapshot): SensorApi {
        val key = snap.serverUrl + "\u0000" + snap.token
        synchronized(this) {
            if (key == cachedApiKey) cachedApi?.let { return it }
            val client = ApiClient(snap.serverUrl).apply { configureAuth(snap.token) }
            val api = SensorApi(client)
            cachedApiKey = key
            cachedApi = api
            return api
        }
    }

    fun schedule(context: Context, trigger: String, rawJson: String? = null) {
        val appCtx = context.applicationContext ?: context
        scope.launch {
            runCatching { report(appCtx, trigger, rawJson) }
        }
    }

    /**
     * 采集当前手环指标并加入上报队列，然后批量发送。
     * @param rawJson 手环原始活动数据（可选）；为空时使用当前本地缓存生成快照。
     */
    suspend fun report(context: Context, trigger: String, rawJson: String? = null): Result<Int> {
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
        val fingerprint = sensors.toString() + "|" + rawJson.orEmpty()
        // 去重闸门与用户配置的更新频率保持一致：1 秒档允许每秒上报，长周期档位避免窗口内重复刷写。
        val minGapMs = MiBandStore.updateIntervalSeconds(context) * 1_000L
        if (now - lastReportAt < minGapMs && fingerprint == lastFingerprint) {
            return Result.success(0)
        }

        val raw = rawJson?.takeIf { it.isNotBlank() }?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
            ?: buildCacheRaw(cache)
        val record = buildJsonObject {
            put("record_id", UUID.randomUUID().toString())
            put("record_type", if (rawJson != null) "activity" else "snapshot")
            put("trigger", trigger)
            put("observed_at", now)
            put("raw", raw)
            put("metrics", JsonObject(sensors))
        }.toString()
        enqueue(context, snap.instanceId, record)
        lastReportAt = now
        lastFingerprint = fingerprint

        val bandName = MiBandStore.deviceName(context).ifBlank { cache.model }.ifBlank { "小米手环" }
        val bandModel = cache.model.ifBlank { "Smart Band" }
        val bandOs = cache.firmware.ifBlank { "1.0.0" }

        if (!inFlight.compareAndSet(false, true)) {
            flushRequested = true
            return Result.success(sensors.size)
        }
        return try {
            val ok = flushInternal(context, snap, bandId, bandName, bandModel, bandOs, trigger)
            if (ok) Result.success(sensors.size) else Result.failure(IllegalStateException("手环数据上报失败，已加入本地重试队列"))
        } catch (e: Exception) {
            if (isAuthError(e)) SensorContextStore.clearSession(context) else scheduleRetry(context, trigger)
            Result.failure(e)
        } finally {
            inFlight.set(false)
            if (flushRequested) {
                flushRequested = false
                schedule(context, trigger, null)
            }
        }
    }

    private suspend fun flushInternal(
        context: Context,
        snap: SensorContextStore.Snapshot,
        bandId: String,
        bandName: String,
        bandModel: String,
        bandOs: String,
        trigger: String,
    ): Boolean {
        val api = apiFor(snap)
        var allOk = true
        var guard = 0
        while (guard++ < 10) {
            val batch = peekBatch(context, snap.instanceId)
            if (batch.isEmpty()) break
            val ids = batch.mapNotNull { runCatching { Json.parseToJsonElement(it).jsonObject["record_id"]?.toString()?.trim('"') }.getOrNull() }
            val records: JsonArray = buildJsonArray { batch.forEach { add(Json.parseToJsonElement(it)) } }
            var lastError: Exception? = null
            var sent = false
            for (attempt in 0..MAX_RETRY) {
                try {
                    api.reportBandRecords(
                        instanceId = snap.instanceId,
                        bandDeviceId = bandId,
                        bandDeviceName = bandName,
                        bandModel = bandModel,
                        manufacturer = "小米",
                        osVersion = bandOs,
                        trigger = trigger,
                        records = records,
                    )
                    sent = true
                    break
                } catch (e: Exception) {
                    lastError = e
                    if (isAuthError(e)) {
                        SensorContextStore.clearSession(context)
                        return false
                    }
                    if (attempt < MAX_RETRY) delay(400L * (attempt + 1))
                }
            }
            if (!sent) {
                allOk = false
                scheduleRetry(context, trigger)
                if (lastError != null && isAuthError(lastError)) return false
                break
            }
            removeRecords(context, snap.instanceId, ids)
        }
        return allOk
    }

    private fun scheduleRetry(context: Context, trigger: String) {
        if (!retryLock.compareAndSet(false, true)) return
        val appCtx = context.applicationContext ?: context
        scope.launch {
            try {
                delay(15_000L)
                retryLock.set(false)
                report(appCtx, "$trigger-retry", null)
            } catch (_: Exception) {
                retryLock.set(false)
            }
        }
    }

    // ---------------- 本地持久化队列（按 instance_id 隔离，避免切换账号串数据） ----------------

    private fun enqueue(context: Context, instanceId: Long, recordJson: String) {
        synchronized(queueLock) {
            val list = loadQueueLocked(context, instanceId)
            list.add(recordJson)
            while (list.size > MAX_QUEUE) list.removeAt(0)
            saveQueueLocked(context, instanceId, list)
        }
    }

    private fun peekBatch(context: Context, instanceId: Long): List<String> = synchronized(queueLock) {
        loadQueueLocked(context, instanceId).take(BATCH_SIZE)
    }

    private fun removeRecords(context: Context, instanceId: Long, ids: List<String>) {
        if (ids.isEmpty()) return
        val idSet = ids.toSet()
        synchronized(queueLock) {
            val list = loadQueueLocked(context, instanceId).filter { rec ->
                val rid = runCatching { Json.parseToJsonElement(rec).jsonObject["record_id"]?.toString()?.trim('"') }.getOrNull()
                rid == null || rid !in idSet
            }
            saveQueueLocked(context, instanceId, list)
        }
    }

    private fun loadQueueLocked(context: Context, instanceId: Long): MutableList<String> {
        val prefs = context.getSharedPreferences(QUEUE_PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_QUEUE, null) ?: return mutableListOf()
        return runCatching {
            val obj = JSONObject(raw)
            val storedInstance = obj.optLong("instance_id", -1L)
            if (storedInstance != instanceId) return mutableListOf()
            val arr = obj.optJSONArray("records") ?: JSONArray()
            MutableList(arr.length()) { i -> arr.optString(i) }.filter { it.isNotBlank() }.toMutableList()
        }.getOrElse { mutableListOf() }
    }

    private fun saveQueueLocked(context: Context, instanceId: Long, list: List<String>) {
        val prefs = context.getSharedPreferences(QUEUE_PREFS, Context.MODE_PRIVATE)
        val obj = JSONObject()
        obj.put("instance_id", instanceId)
        obj.put("records", JSONArray(list))
        prefs.edit().putString(KEY_QUEUE, obj.toString()).apply()
    }

    // ---------------- 原始数据快照 ----------------

    private fun buildCacheRaw(cache: MiBandCache): JsonObject = buildJsonObject {
        put("source", "cache_snapshot")
        cache.batteryLevel?.let { put("battery_level", it) }
        cache.charging?.let { put("charging", it) }
        cache.liveSteps?.let { put("live_steps", it) }
        cache.liveCalories?.let { put("live_calories", it) }
        cache.liveHeartRate?.let { put("live_heart_rate", it) }
        cache.liveStandingHours?.let { put("live_standing_hours", it) }
        cache.worn?.let { put("worn", it) }
        cache.asleep?.let { put("asleep", it) }
        put("today", buildJsonObject {
            put("date", cache.todayDate)
            cache.todaySteps?.let { put("steps", it) }
            cache.todayCalories?.let { put("calories", it) }
            cache.todayDistanceMeters?.let { put("distance_meters", it) }
            cache.todayHrResting?.let { put("hr_resting", it) }
        })
        put("sleep", buildJsonObject {
            cache.todaySleepMinutes?.let { put("total_minutes", it) }
            cache.sleepDeepMinutes?.let { put("deep_minutes", it) }
            cache.sleepLightMinutes?.let { put("light_minutes", it) }
            cache.sleepRemMinutes?.let { put("rem_minutes", it) }
            cache.sleepAwakeMinutes?.let { put("awake_minutes", it) }
            cache.sleepScore?.let { put("score", it) }
        })
        cache.sleepReportJson?.takeIf { it.isNotBlank() }?.let { text ->
            runCatching { Json.parseToJsonElement(text) }.getOrNull()?.let { put("sleep_report", it) }
        }
        put("device", buildJsonObject {
            put("model", cache.model)
            put("firmware", cache.firmware)
            put("serial_number", cache.serialNumber)
        })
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