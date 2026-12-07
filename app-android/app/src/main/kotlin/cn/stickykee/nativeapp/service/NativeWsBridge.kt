package cn.stickykee.nativeapp.service

import android.util.Base64
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 给 WebView 页面提供原生 WebSocket 接管（旧 APK 同协议）：
 *  - JS 调 startNativeWs(url) 后，连接由原生 Ktor 维护，后台不被冻结；
 *  - 文本帧经 window.__nativeWsFrame(text) 注入；
 *  - open/close 经 window.__nativeWsEvent(type) 注入；
 *  - sendNativeWs / sendNativeWsBinary 发文本 / 二进制帧。
 */
class NativeWsBridge(
    private val dispatchJs: (String) -> Unit,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val client = HttpClient(OkHttp) { install(WebSockets) }

    @Volatile
    private var session: DefaultClientWebSocketSession? = null

    @Volatile
    private var stopped = true

    @Volatile
    private var loopJob: Job? = null

    /** 启动连接（幂等：重复调用先断开旧连接）。 */
    fun start(url: String) {
        stop()
        stopped = false
        loopJob = scope.launch { runLoop(url) }
    }

    /** 停止连接，不再重连、不再派发事件。 */
    fun stop() {
        stopped = true
        loopJob?.cancel()
        loopJob = null
        // 取消协程时 webSocket 块会退出并关闭底层连接
        session = null
    }

    /** 发送文本帧；无连接返回 false。 */
    fun send(text: String): Boolean {
        val current = session ?: return false
        if (stopped) return false
        scope.launch {
            runCatching { current.send(Frame.Text(text)) }
        }
        return true
    }

    /** 发送 Base64 编码的二进制帧；解码失败或无连接返回 false。 */
    fun sendBinary(base64: String): Boolean {
        val current = session ?: return false
        if (stopped) return false
        val bytes = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull() ?: return false
        scope.launch {
            runCatching { current.send(Frame.Binary(true, bytes)) }
        }
        return true
    }

    private suspend fun runLoop(url: String) {
        var backoff = 2_000L
        while (!stopped && scope.isActive) {
            try {
                client.webSocket(urlString = url) {
                    session = this
                    backoff = 2_000L // 连上后重置退避
                    event("open")
                    val heartbeat = launch {
                        while (isActive && !stopped) {
                            delay(20_000L)
                            if (stopped) break
                            runCatching { send(Frame.Text("""{"type":"ping"}""")) }
                                .onFailure { break }
                        }
                    }
                    try {
                        for (frame in incoming) {
                            if (stopped) break
                            if (frame is Frame.Text) frameEvent(frame.readText())
                            // 二进制帧（语音）暂不解析
                        }
                    } finally {
                        heartbeat.cancel()
                        session = null
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 连接失败/异常：走下方退避重连
            } finally {
                session = null
            }

            if (stopped) break
            event("close")
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(60_000L)
        }
    }

    private fun event(type: String) {
        dispatchJs("window.__nativeWsEvent&&window.__nativeWsEvent(${JSONObject.quote(type)})")
    }

    private fun frameEvent(text: String) {
        dispatchJs("window.__nativeWsFrame&&window.__nativeWsFrame(${JSONObject.quote(text)})")
    }
}
