package cn.stickykee.nativeapp.common.sync

import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.api.ApiException
import cn.stickykee.nativeapp.common.event.EventBus
import cn.stickykee.nativeapp.common.event.LayoutSaved
import cn.stickykee.nativeapp.common.event.SyncDone
import cn.stickykee.nativeapp.common.event.SyncFailed
import cn.stickykee.nativeapp.common.event.SyncRequested
import cn.stickykee.nativeapp.common.event.SyncStatus
import cn.stickykee.nativeapp.common.model.stickyJson
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 同步目标：把「某个域的布局键」抽象成可读写的内容通道。
 * 同步服务只面向这个接口工作，不引用布局状态模块的任何类型。
 */
interface SyncTarget {
    val scope: String
    val key: String
    /** 云端内容（原始 JSON），无备份返回 null */
    suspend fun fetch(): String?
    suspend fun push(json: String)
    fun friendly(t: Throwable): String
}

/** 通用 /prefs 键值实现：与卡片 / 桌面布局使用同一套键值机制。 */
class PrefsSyncTarget(
    override val scope: String,
    override val key: String,
    private val api: ApiClient,
) : SyncTarget {
    override suspend fun fetch(): String? =
        api.getJson("prefs").jsonObject[key]?.jsonPrimitive?.content?.ifBlank { null }

    override suspend fun push(json: String) {
        api.putJson("prefs", buildJsonObject { put(key, JsonPrimitive(json)) })
    }

    override fun friendly(t: Throwable): String =
        if (t is ApiException) t.friendly() else t.message ?: "未知错误"
}

/**
 * 同步参数（持久化在本地存储，用户可在设置中调整）。
 * 布局改动默认自动上传，冷启动/登录后自动拉取云端备份；手动按钮仍保留用于重试。
 */
@Serializable
data class SyncConfig(
    /** 冲突策略：local（本地优先，上传覆盖云端） / server（云端优先，下载覆盖本地） */
    val policy: String = "local",
    /** 单次网络操作超时（ms），超时只报状态、不回滚本地内容 */
    val timeoutMs: Long = 15_000L,
    /** 离线写入：网络不可达时改动先落本地并挂起，联网后自动重试上传 */
    val offlineWrites: Boolean = true,
    /** 本地布局改动自动上传到服务端 */
    val autoUpload: Boolean = true,
    /** 冷启动/登录后自动拉取云端布局备份 */
    val autoDownload: Boolean = true,
    /** 云端推送热刷新：收到 WS prefs 广播时自动拉取 */
    val remotePushRefresh: Boolean = true,
)

/** 同步状态（供设置页查看）。status: idle / running / ok / error / skip */
data class SyncState(
    val status: String = "idle",
    val pending: List<String> = emptyList(),
    val lastSyncAt: Long = 0L,
    val lastResult: String = "",
)

/**
 * 自动同步服务：布局改动防抖后上传；收到 [SyncRequested] 时执行手动上传 / 下载。
 *
 * 全部运行在独立协程作用域 + [Dispatchers.Default]（非 UI 线程），
 * 网络往返、JSON 解析、状态更新都不占用渲染帧，实体状态的毫秒级更新不受影响（§4）。
 * 与布局状态模块的唯一联系是事件总线（§7）：这里只读事件里的 JSON，不引用布局状态类型。
 */
class SyncService(
    private val bus: EventBus,
    private val targets: List<SyncTarget>,
    private val kv: KeyValueStore,
    private val log: (String) -> Unit = {},
    /** 墙钟时间由调用方注入（commonMain 不能用 System.currentTimeMillis），仅用于状态展示 */
    private val clock: () -> Long = { 0L },
) {
    companion object {
        private const val CONFIG_KEY = "sync_config"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val configFlow = MutableStateFlow(SyncConfig())
    private val stateFlow = MutableStateFlow(SyncState())

    val config: StateFlow<SyncConfig> = configFlow
    val state: StateFlow<SyncState> = stateFlow

    /** 各域最新的本地内容（由 LayoutSaved 喂入）与待同步集合 */
    private val latest = HashMap<String, String>()
    private val pending = LinkedHashSet<String>()
    private val uploadJobs = HashMap<String, Job>()

    fun start() {
        scope.launch {
            runCatching { loadConfig() }
            bus.events.collect { e ->
                when (e) {
                    is LayoutSaved -> {
                        latest[e.scope] = e.json
                        if (e.pending) {
                            markPending(e.scope)
                            scheduleAutoUpload(e.scope)
                        }
                    }
                    is SyncRequested -> runSync(e.scope, e.direction)
                    else -> Unit
                }
            }
        }
    }

    fun stop() = scope.cancel()

    fun setConfig(c: SyncConfig) {
        configFlow.value = c
        scope.launch {
            runCatching { kv.putString(CONFIG_KEY, stickyJson.encodeToString(SyncConfig.serializer(), c)) }
        }
    }

    private suspend fun loadConfig() {
        val raw = kv.getString(CONFIG_KEY) ?: return
        runCatching { stickyJson.decodeFromString(SyncConfig.serializer(), raw) }
            .getOrNull()?.let { configFlow.value = it }
    }

    private fun markPending(s: String) {
        if (!pending.add(s)) return
        stateFlow.value = stateFlow.value.copy(pending = pending.toList())
    }

    private fun scheduleAutoUpload(s: String) {
        if (!configFlow.value.autoUpload) return
        uploadJobs[s]?.cancel()
        uploadJobs[s] = scope.launch {
            delay(800L)
            runSync(s, "upload")
        }
    }

    private suspend fun runSync(s: String, request: String) {
        val target = targets.firstOrNull { it.scope == s } ?: return
        val cfg = configFlow.value
        // auto：有本地未上传内容优先上传，否则拉取云端备份
        val direction = if (request == "auto") {
            if (pending.contains(s)) "upload" else "download"
        } else request
        // 本地没有待同步内容时不上传：避免用空布局覆盖云端备份
        if (direction == "upload" && !pending.contains(s)) {
            publishStatus(s, "skip", "$s：本地没有待同步的改动（本地优先策略下上传会覆盖云端备份）")
            return
        }
        // 本地优先 + 有未上传改动：不拉取覆盖
        if (direction == "download" && cfg.policy == "local" && pending.contains(s)) {
            publishStatus(s, "skip", "$s：本地有未上传的改动，按「本地优先」跳过云端覆盖")
            return
        }

        stateFlow.value = stateFlow.value.copy(status = "running")
        publishStatus(s, "running", "正在同步…")
        val local = latest[s]
        val outcome: Result<String?> = runCatching {
            withTimeout(cfg.timeoutMs) {
                if (direction == "upload") {
                    val json = local ?: return@withTimeout null
                    target.push(json)
                    json
                } else target.fetch()
            }
        }
        val err = outcome.exceptionOrNull()
        if (err != null) {
            val isOffline = err is TimeoutCancellationException || err is ApiException.Network
            val msg = if (err is TimeoutCancellationException)
                "同步超时（${cfg.timeoutMs}ms），请检查网络后重试"
            else target.friendly(err)
            log("sync $direction $s FAILED offline=$isOffline raw=${err.message ?: err}")
            // 只报状态异常，本地内容保持原样（不回滚）；业务/解析类错误不标记离线
            stateFlow.value = stateFlow.value.copy(
                status = "error",
                lastSyncAt = clock(),
                lastResult = msg,
            )
            bus.publish(SyncFailed(s, msg, err.message.orEmpty(), offline = isOffline))
            return
        }

        val payload = outcome.getOrNull()
        if (payload == null) {
            publishStatus(s, "skip", if (direction == "upload") "$s：没有可上传的本地内容" else "$s：云端没有该布局的备份")
            return
        }

        val at = clock()
        if (direction == "upload") {
            pending.remove(s)
            stateFlow.value = stateFlow.value.copy(status = "ok", pending = pending.toList(), lastSyncAt = at, lastResult = "$s 已上传")
            log("sync upload $s ok key=${target.key}")
        } else {
            stateFlow.value = stateFlow.value.copy(status = "ok", lastSyncAt = at, lastResult = "$s 已下载")
            log("sync download $s ok key=${target.key}")
        }
        // 回传结果：上传成功让布局模块复位挂起状态；下载内容按策略决定是否覆盖
        bus.publish(SyncDone(s, direction, payload))
    }

    private fun publishStatus(s: String, stateName: String, detail: String) {
        stateFlow.value = stateFlow.value.copy(status = stateName, lastResult = detail)
        bus.publish(SyncStatus(s, stateName, detail))
    }
}
