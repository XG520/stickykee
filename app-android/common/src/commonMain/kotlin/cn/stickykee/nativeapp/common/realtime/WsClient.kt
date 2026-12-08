package cn.stickykee.nativeapp.common.realtime

import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.stickyJson
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.http.HttpMethod
import io.ktor.serialization.kotlinx.json.json
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.decodeFromJsonElement

/** WS 连接状态（UI 据此显示在线/离线）。 */
enum class WsStatus { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING }

/**
 * Ktor WebSocket 客户端：连接 / 自动重连（指数退避）/ 应用层心跳 ping-pong / 帧分发。
 *
 * 与 Web 端区别：原生端只有一个 WS 通道（Ktor），没有「JS WS + 原生 OkHttp WS」双通道回退。
 * 断线由指数退避自动重连；10s 无 state 帧由调用方（上层协程）触发 REST 兜底。
 *
 * 下行帧类型分发（type 字段）：
 *  - state     首帧全量 replace + 增量；含 seq/stale/removed
 *  - ping      应用层心跳（服务端回 pong）
 *  - 其它       暂忽略（S5 IM/通话信号再处理）
 *
 * 上行：仅应用层心跳 {"type":"ping"}；上行二进制帧（语音）走专门通道，此处不发。
 */
class WsClient(
    private val store: EntityStateStore,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val http: HttpClient = defaultWsClient,
) {
    private val _status = MutableStateFlow(WsStatus.DISCONNECTED)
    val status: StateFlow<WsStatus> = _status.asStateFlow()

    /** 非 state 帧的类型事件（im / call / notify_apk / prefs / reload / instances），供 UI 侧消费。 */
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val events: SharedFlow<String> = _events.asSharedFlow()

    /** 需要 REST 权威纠偏的信号：seq 跳号（丢帧）或服务端标记 stale。 */
    private val _resync = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val resync: SharedFlow<Unit> = _resync.asSharedFlow()

    /** 所有非 state/pong 帧的完整原文 JSON（CallManager 据此解析 type=call 等信令）。 */
    private val _signals = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val signals: SharedFlow<String> = _signals.asSharedFlow()

    /** prefs 帧的受影响键（{"type":"prefs","keys":[...]}），UI 按前缀过滤决定布局是否热重载。 */
    private val _prefsKeys = MutableSharedFlow<List<String>>(extraBufferCapacity = 32)
    val prefsKeys: SharedFlow<List<String>> = _prefsKeys.asSharedFlow()

    /** 收到的 WS 二进制帧原始字节（通话音频：17 字节头 + Opus 载荷）。 */
    private val _audioFrames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    val audioFrames: SharedFlow<ByteArray> = _audioFrames.asSharedFlow()

    /** 当前活动的 WS session（供上行二进制帧发送）。@Volatile 保证多线程可见。 */
    @Volatile
    private var session: DefaultClientWebSocketSession? = null

    private var connectJob: Job? = null
    private var url: String = ""

    /** 连接 WS。[url] 形如 `ws://host/api/v1/ws?instance=1&token=xxx&device=yyy`。 */
    fun connect(url: String) {
        this.url = url
        stop()
        connectJob = scope.launch { runLoop() }
    }

    /** 停止连接与重连循环（登出/实例切换时调用）。 */
    fun stop() {
        connectJob?.cancel()
        connectJob = null
        session = null
        _status.value = WsStatus.DISCONNECTED
    }

    /**
     * 上行二进制帧（通话音频）。未连接返回 false；已连接则在 scope 异步发送，不阻塞调用方
     * （采集线程每 20ms 调一次，丢一帧不影响通话）。
     */
    fun sendBinary(data: ByteArray): Boolean {
        val s = session ?: return false
        scope.launch { runCatching { s.send(Frame.Binary(true, data)) } }
        return true
    }

    // ---------- 连接循环 ----------

    private suspend fun runLoop() {
        var retry = 1
        while (scope.isActive) {
            _status.value = if (retry == 1) WsStatus.CONNECTING else WsStatus.RECONNECTING
            // 每次（重）连前重置首帧/seq 水位：新连接的首帧是权威全量快照，需按 replace 处理。
            store.beginConnection()
            try {
                http.webSocket(urlString = url) {
                    // url 是完整 ws(s):// 地址（含 instance/token/device 查询参数）
                    session = this
                    _status.value = WsStatus.CONNECTED
                    retry = 1 // 连上了，重置退避
                    // 心跳与读循环合并：收到任何帧都重置「读超时」
                    readLoop()
                }
            } catch (e: CancellationException) {
                throw e // 主动取消，正常退出
            } catch (e: Exception) {
                // 连接失败 / 断线
            } finally {
                session = null
            }
            _status.value = WsStatus.RECONNECTING
            val backoff = (2_000L shl (retry - 1)).coerceAtMost(60_000L)
            delay(backoff)
            retry = (retry + 1).coerceAtMost(6)
        }
    }

    /** 读循环：解析每一帧 JSON，分发到 EntityStateStore；二进制帧转给音频管线；同时维持应用层心跳。 */
    private suspend fun DefaultClientWebSocketSession.readLoop() {
        // 服务端 90s 无上行会注销连接，原生侧需自己保活（Web 端由 JS 定时器负责）。
        val heartbeat = launch {
            while (isActive) {
                delay(HEARTBEAT_MS)
                runCatching { send(Frame.Text("""{"type":"ping"}""")) }.onFailure { break }
            }
        }
        try {
            for (frame in incoming) {
                when (frame) {
                    is Frame.Text -> handleFrame(frame.readText())
                    is Frame.Binary -> _audioFrames.tryEmit(frame.readBytes())
                    else -> Unit
                }
            }
        } catch (e: CancellationException) {
            throw e
        } finally {
            heartbeat.cancel()
        }
    }

    /** 解析一帧 JSON 文本，按 type 分发。 */
    private fun handleFrame(raw: String) {
        val json = runCatching { stickyJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        when (val type = json["type"]?.jsonPrimitive?.contentOrNull) {
            "state" -> handleStateFrame(json)
            "pong" -> Unit // 心跳回复，连接存活确认（UI 可据此刷新在线）
            else -> {
                if (type != null) _events.tryEmit(type) // IM/通话等事件的 type 字符串（兼容现有 IM 逻辑）
                if (type != null) _signals.tryEmit(raw) // 完整原文交给 CallManager 解析 type=call 信令
                if (type == "prefs") {
                    val keys = json["keys"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
                    if (keys.isNotEmpty()) _prefsKeys.tryEmit(keys)
                }
            }
        }
    }

    /** state 帧：首帧全量 replace + 增量；seq 去重；stale 纠正；removed 清删。 */
    private fun handleStateFrame(obj: Map<String, JsonElement>) {
        val data = obj["data"]?.jsonArray ?: return
        val list = runCatching {
            data.map { stickyJson.decodeFromJsonElement<DisplayEntity>(it) }
        }.getOrNull() ?: return

        // 首帧：全量 replace（可清掉已删实体）；之后到达的 state 视为增量。
        if (!store.hasSnapshot()) {
            store.applyReplace(list)
        } else {
            store.applyIncrement(list)
        }

        // seq 去重：跳号说明丢帧，触发 REST 全量纠正（由上层观察 resync 执行）。
        val gp = obj["seq"]?.jsonPrimitive?.longOrNull?.let { store.acceptSeq(it) } ?: false
        // stale：服务端标记快照可能过时 → 触发 REST 权威纠正。
        val st = obj["stale"]?.jsonPrimitive?.booleanOrNull?.let { store.markStale(it) } ?: false
        if (gp || st) _resync.tryEmit(Unit)
        // removed：服务端明确告知已删除的实体（HA 侧删除/改名）。
        obj["removed"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }
            ?.let { store.applyRemoved(it) }
    }

    companion object {
        /** 应用层心跳周期（服务端 90s 读超时，20s 留足重试余量）。 */
        private const val HEARTBEAT_MS = 20_000L
        /** 全局共享 WS Client。 */
        val defaultWsClient: HttpClient by lazy {
            HttpClient {
                install(WebSockets)
                // ContentNegotiation 对 WS 帧非必需，但保留用于未来 JSON 序列化
            }
        }
    }
}
