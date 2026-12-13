package cn.stickykee.nativeapp.common.realtime

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocket
import cn.stickykee.nativeapp.common.api.NetTls
import cn.stickykee.nativeapp.common.api.platformWsClient
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import io.ktor.websocket.readReason
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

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
    private val httpOverride: HttpClient? = null,
) {
    /** 与 REST 同一套 TLS 策略：wss + 自签证书时同样要能连上，否则界面「已连接」只在 http 下成立 */
    private val http: HttpClient
        get() = httpOverride ?: if (NetTls.insecure) insecureWsClient else defaultWsClient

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

    /** 只有当前代次能写 session/status，杜绝旧连接延迟收尾污染新连接。 */
    @Volatile
    private var connectionGeneration: Int = 0

    @Volatile
    private var networkOnline: Boolean = true

    @Volatile
    private var stopped: Boolean = true

    /** 连接 WS。[url] 形如 `ws://host/api/v1/ws?instance=1&token=xxx&device=yyy`。 */
    fun connect(url: String) {
        // Compose / 生命周期回调可能重复发出同一地址；活动连接不重建，避免无意义的状态闪烁。
        if (this.url == url && !stopped && connectJob?.isActive == true) return
        this.url = url
        stopped = false
        restart(WsStatus.CONNECTING)
    }

    /** 手动恢复连接：取消旧通道并立即重连，不等待指数退避。 */
    fun reconnect() {
        if (url.isBlank()) return
        stopped = false
        restart(if (_status.value == WsStatus.DISCONNECTED) WsStatus.CONNECTING else WsStatus.RECONNECTING)
    }

    /** 系统网络回调：断网时暂停重试并明确显示断开，恢复后立即重建。 */
    fun onNetworkChange(online: Boolean) {
        if (networkOnline == online) return
        networkOnline = online
        if (!online) {
            connectionGeneration += 1
            connectJob?.cancel()
            connectJob = null
            session = null
            _status.value = WsStatus.DISCONNECTED
        } else if (!stopped && url.isNotBlank()) {
            restart(WsStatus.RECONNECTING)
        }
    }

    /** 停止连接与重连循环（登出/实例切换时调用）。 */
    fun stop() {
        stopped = true
        connectionGeneration += 1
        connectJob?.cancel()
        connectJob = null
        session = null
        _status.value = WsStatus.DISCONNECTED
    }

    private fun restart(initialStatus: WsStatus) {
        connectionGeneration += 1
        val generation = connectionGeneration
        connectJob?.cancel()
        session = null
        if (!networkOnline) {
            _status.value = WsStatus.DISCONNECTED
            return
        }
        _status.value = initialStatus
        connectJob = scope.launch { runLoop(generation, url, initialStatus) }
    }

    private fun owns(generation: Int): Boolean =
        WsConnectionPolicy.ownsConnection(connectionGeneration, generation) && !stopped && networkOnline

    private fun updateStatus(generation: Int, status: WsStatus) {
        if (owns(generation)) _status.value = status
    }

    /**
     * 上行二进制帧（通话音频）。未连接返回 false；已连接则在 scope 异步发送，不阻塞调用方
     * （采集线程每 20ms 调一次，丢一帧不影响通话）。
     */
    fun sendBinary(data: ByteArray): Boolean {
        if (_status.value != WsStatus.CONNECTED) return false
        val s = session ?: return false
        scope.launch { runCatching { s.send(Frame.Binary(true, data)) } }
        return true
    }

    // ---------- 连接循环 ----------

    private suspend fun runLoop(generation: Int, targetUrl: String, initialStatus: WsStatus) {
        var retry = 1
        while (currentCoroutineContext().isActive && owns(generation)) {
            updateStatus(generation, if (retry == 1) initialStatus else WsStatus.RECONNECTING)
            // 每次（重）连前重置首帧/seq 水位：新连接的首帧是权威全量快照，需按 replace 处理。
            store.beginConnection()
            var activeSession: DefaultClientWebSocketSession? = null
            try {
                http.webSocket(urlString = targetUrl) {
                    activeSession = this
                    if (!owns(generation)) return@webSocket
                    session = this
                    updateStatus(generation, WsStatus.CONNECTED)

                    // 只有连接稳定存活一段时间才重置退避。握手一成功就重置会让
                    // 「握手后立刻断开」的服务端异常永远停在 2s 重试，并造成状态闪跳。
                    val stable = CompletableDeferred<Unit>()
                    val stability = launch {
                        delay(CONNECTION_STABLE_MS)
                        stable.complete(Unit)
                    }
                    try {
                        // 心跳与读循环合并：任何下行帧都刷新活跃时间；超时主动结束半开连接。
                        readLoop(generation)
                    } finally {
                        stability.cancel()
                        if (stable.isCompleted) retry = 1
                    }
                }
            } catch (e: CancellationException) {
                // 只有外层任务取消才退出；session 自身的取消仍应进入重连。
                if (!currentCoroutineContext().isActive || !owns(generation)) throw e
            } catch (e: Exception) {
                // 连接失败 / 断线：仅当前代次进入退避重连。
                println("WsClient: connection failed gen=$generation ${e::class.simpleName}: ${e.message}")
            } finally {
                // 新连接可能已写入 session；旧连接只能清理自己持有的那一份。
                if (session === activeSession) session = null
                if (owns(generation)) println("WsClient: websocket ended gen=$generation retry=$retry")
            }
            if (!owns(generation)) break
            // 短暂等待系统网络状态回调：断网时直接落到 DISCONNECTED，不闪一帧 RECONNECTING。
            delay(DISCONNECT_GRACE_MS)
            if (!owns(generation)) break
            updateStatus(generation, WsConnectionPolicy.statusAfterDisconnect(stopped, networkOnline))
            delay(WsConnectionPolicy.backoffMs(retry))
            retry = (retry + 1).coerceAtMost(6)
        }
    }

    /** 读循环：解析每一帧 JSON，分发到 EntityStateStore；二进制帧转给音频管线；同时维持应用层心跳。 */
    private suspend fun DefaultClientWebSocketSession.readLoop(generation: Int) {
        var lastIncoming = TimeSource.Monotonic.markNow()
        var heartbeatFailed = false

        fun abortHeartbeat() {
            heartbeatFailed = true
            // 取消当前 session 的接收通道，让外层连接循环进入 RECONNECTING；
            // 不把 CancellationException 误当外层 stop，避免永久卡在旧状态。
            incoming.cancel()
        }

        // 服务端 90s 无上行会注销连接；20s 发一次应用层 ping，45s 无任何下行判定半开。
        val heartbeat = launch {
            while (isActive) {
                delay(HEARTBEAT_MS)
                if (lastIncoming.elapsedNow().inWholeMilliseconds >= HEARTBEAT_TIMEOUT_MS) {
                    abortHeartbeat()
                    runCatching {
                        close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "heartbeat timeout"))
                    }
                    break
                }
                runCatching { send(Frame.Text("""{"type":"ping"}""")) }
                    .onFailure { abortHeartbeat(); break }
            }
        }
        try {
            for (frame in incoming) {
                lastIncoming = TimeSource.Monotonic.markNow()
                when (frame) {
                    is Frame.Text -> handleFrame(frame.readText())
                    is Frame.Binary -> _audioFrames.tryEmit(frame.readBytes())
                    is Frame.Close -> println("WsClient: close frame gen=$generation reason=${frame.readReason()}")
                    else -> Unit
                }
            }
        } catch (e: CancellationException) {
            if (!heartbeatFailed) throw e
        } finally {
            heartbeat.cancel()
        }
    }

    /** 解析一帧 JSON 文本，按 type 分发；所有字段都经宽松解析器读取。 */
    private fun handleFrame(raw: String) {
        when (val type = WsFrameParser.frameType(raw)) {
            "state" -> WsFrameParser.state(raw)?.let(::handleParsedStateFrame)
            "pong" -> Unit // 心跳回复，连接存活确认（UI 可据此刷新在线）
            else -> {
                if (type != null) _events.tryEmit(type) // IM/通话等事件的 type 字符串（兼容现有 IM 逻辑）
                if (type != null) _signals.tryEmit(raw) // 完整原文交给 CallManager 解析 type=call 信令
                if (type == "prefs") {
                    val keys = WsFrameParser.keys(raw)
                    if (keys.isNotEmpty()) _prefsKeys.tryEmit(keys)
                }
            }
        }
    }

    /** state 帧：首帧全量 replace + 增量；seq 去重；stale 纠正；removed 清删。 */
    private fun handleParsedStateFrame(frame: WsStateFrame) {
        // null 字段代表「本次没有这类变更」，不能用空列表覆盖本地权威快照。
        if (frame.hasDataArray) {
            // 首帧：全量 replace（可清掉已删实体）；之后到达的 state 视为增量。
            if (!store.hasSnapshot()) {
                store.applyReplace(frame.entities)
            } else {
                store.applyIncrement(frame.entities)
            }
        }
        if (frame.hasRemovedArray) {
            // 服务端明确告知已删除的实体（HA 侧删除/改名）。
            store.applyRemoved(frame.removed)
        }

        // seq 去重：跳号说明丢帧，触发 REST 全量纠正（由上层观察 resync 执行）。
        val gp = frame.seq?.let { store.acceptSeq(it) } ?: false
        // stale：服务端标记快照可能过时 → 触发 REST 权威纠正。
        val st = frame.stale?.let { store.markStale(it) } ?: false
        if (gp || st) _resync.tryEmit(Unit)
    }

    companion object {
        /** 应用层心跳周期（服务端 90s 读超时，20s 留足重试余量）。 */
        private const val HEARTBEAT_MS = 20_000L
        /** 任意下行帧（含 pong / 服务端控制帧）的最大静默时间。 */
        private const val HEARTBEAT_TIMEOUT_MS = 45_000L
        /** 连接稳定判定窗口：短命连接不重置指数退避，避免状态反复跳变。 */
        private const val CONNECTION_STABLE_MS = 5_000L
        /** 断线确认窗口：等网络能力轮询落下，避免断网时先闪一帧「重连中」。 */
        private const val DISCONNECT_GRACE_MS = 1_000L
        /** 全局共享 WS Client（严格校验）。 */
        val defaultWsClient: HttpClient by lazy { platformWsClient(insecureTls = false) }

        /** 忽略证书的 WS Client：wss + 自签实例用，按需惰性创建。 */
        val insecureWsClient: HttpClient by lazy { platformWsClient(insecureTls = true) }
    }
}

/** 连接循环的纯状态规则，单测锁定旧连接隔离、断开状态和退避序列。 */
internal object WsConnectionPolicy {
    fun ownsConnection(activeGeneration: Int, callbackGeneration: Int): Boolean =
        activeGeneration == callbackGeneration

    fun statusAfterDisconnect(stopped: Boolean, online: Boolean): WsStatus = when {
        stopped || !online -> WsStatus.DISCONNECTED
        else -> WsStatus.RECONNECTING
    }

    fun backoffMs(retry: Int): Long {
        val level = retry.coerceIn(1, 6)
        return (2_000L shl (level - 1)).coerceAtMost(60_000L)
    }
}
