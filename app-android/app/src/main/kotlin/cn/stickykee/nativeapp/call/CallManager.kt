package cn.stickykee.nativeapp.call

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import cn.stickykee.nativeapp.common.api.CallApi
import cn.stickykee.nativeapp.common.realtime.CallState
import cn.stickykee.nativeapp.common.realtime.CallStateHolder
import cn.stickykee.nativeapp.common.realtime.WsClient
import cn.stickykee.nativeapp.service.CallUiController
import cn.stickykee.nativeapp.service.NativePrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 语音通话主控（单例）：信令状态机 + 媒体启停 + 铃声 + 多设备协调。
 *
 * 与 Web 端互通：媒体走 WsClient 二进制帧（17B 头 + Opus 载荷），信令走 POST call 路由
 * 与 WS 文本帧 type=call。状态收口到 [CallStateHolder]，UI（CallOverlay）只订阅状态。
 */
object CallManager {

    private var appContext: Context? = null
    private var ws: WsClient? = null
    private var api: CallApi? = null
    private var me: String = ""
    private var deviceId: String = ""
    private var scope: CoroutineScope? = null
    private var collectJob: Job? = null

    // 跨线程访问（信号/音频在 Default，UI 操作在 Main），加 @Volatile 保证可见性
    @Volatile private var currentRoom: String? = null
    @Volatile private var peerId: String? = null
    private var peerName: String? = null
    private var owner: String? = null
    @Volatile private var mediaStarted: Boolean = false

    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private var focusRequest: AudioFocusRequest? = null
    private var am: AudioManager? = null

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * 绑定依赖并启动信令/音频收集（幂等：先 detach）。
     * 由 ShellScreen 在登录后调用，登出/销毁时 detach。
     */
    fun attach(
        context: Context,
        ws: WsClient,
        callApi: CallApi,
        me: String,
        deviceId: String,
        scope: CoroutineScope,
    ) {
        detach()

        appContext = context.applicationContext
        this.ws = ws
        this.api = callApi
        this.me = me
        this.deviceId = deviceId
        this.scope = scope
        am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

        val supervisor = SupervisorJob(scope.coroutineContext[Job])
        val childScope = CoroutineScope(scope.coroutineContext + supervisor)
        collectJob = supervisor

        childScope.launch {
            runCatching { ws.signals.collect { raw -> onSignal(raw) } }
        }
        childScope.launch {
            runCatching { ws.audioFrames.collect { bytes -> onAudioFrame(bytes) } }
        }
    }

    /** 当前是否已绑定信令通道（后台前台服务存活时即为 true）。 */
    fun isAttached(): Boolean = scope != null && ws != null && api != null

    /** 解绑：取消收集、清理本地状态（不发 leave，避免登出时误挂断其它设备的通话）。 */
    fun detach() {
        appContext?.let { CallUiController.dismiss(it) }
        collectJob?.cancel()
        collectJob = null
        stopMedia()
        stopRingtone()
        currentRoom = null
        peerId = null
        peerName = null
        owner = null
        mediaStarted = false
        if (CallStateHolder.isActive) CallStateHolder.transition(CallState.Idle)
        appContext = null
        ws = null
        api = null
        me = ""
        deviceId = ""
        scope = null
        am = null
    }

    /** 发起通话：创建房间，进入 Outgoing（等对方接听后才开麦，与 Web 对齐）。 */
    fun startCall(calleeId: String, calleeName: String) {
        val sc = scope ?: return
        if (CallStateHolder.isActive) return
        sc.launch {
            runCatching {
                val resp = api?.start(listOf(calleeId), deviceId) ?: error("CallApi 未绑定")
                // ApiClient.postJson 已剥外层，resp 即 data：{id, owner, members, offline}
                val roomId = resp.jsonObject["id"]?.jsonPrimitive?.contentOrNull ?: error("缺少房间 id")
                currentRoom = roomId
                owner = me
                peerId = calleeId
                peerName = calleeName
                CallStateHolder.transition(CallState.Outgoing(calleeId, calleeName))
            }.onFailure {
                CallStateHolder.transition(CallState.Idle)
                currentRoom = null
                peerId = null
                peerName = null
                owner = null
            }
        }
    }

    /** 接听：加入房间，进入 InCall 并启动媒体。 */
    fun accept() {
        val sc = scope ?: return
        if (CallStateHolder.state.value !is CallState.Incoming) return
        sc.launch {
            runCatching {
                val room = currentRoom ?: error("无房间")
                api?.join(room, deviceId)
                CallStateHolder.transition(CallState.InCall(peerId ?: "", System.currentTimeMillis()))
                startMedia()
                stopRingtone()
            }.onFailure {
                endCall("error", peerId ?: "")
            }
        }
    }

    /** 拒接。 */
    fun reject() {
        val sc = scope ?: return
        val state = CallStateHolder.state.value
        if (state !is CallState.Incoming) return
        val callerId = state.callerId
        sc.launch {
            runCatching { currentRoom?.let { api?.reject(it, deviceId) } }
            endCall("rejected", callerId)
        }
    }

    /** 挂断：离开房间并结束。 */
    fun hangup() {
        val sc = scope ?: return
        val room = currentRoom ?: return
        sc.launch {
            runCatching { api?.leave(room, deviceId) }
            endCall("ended", peerId ?: "")
        }
    }


    // ---------- 信令分发 ----------

    private fun onSignal(raw: String) {
        runCatching {
            val obj = json.parseToJsonElement(raw).jsonObject
            if (obj["type"]?.jsonPrimitive?.contentOrNull != "call") return@runCatching
            val event = obj["event"]?.jsonPrimitive?.contentOrNull ?: return@runCatching
            when (event) {
                "invite" -> onInvite(obj)
                "joined" -> onJoined(obj)
                "left" -> onLeft(obj)
                "reject" -> onReject(obj)
                "ended" -> onEnded(obj)
                "resumed" -> onResumed(obj)
            }
        }
    }

    private fun onInvite(obj: JsonObject) {
        if (CallStateHolder.isActive) return // 已在通话中，忽略新邀请（忙）
        val room = obj["room"]?.jsonPrimitive?.contentOrNull ?: return
        val from = obj["from"]?.jsonPrimitive?.contentOrNull ?: return
        currentRoom = room
        peerId = from
        peerName = from
        owner = obj["owner"]?.jsonPrimitive?.contentOrNull
        CallStateHolder.transition(CallState.Incoming(from, from))
        startRingtone()
        // 系统级来电通知 + 超级岛 + 全屏/悬浮唤醒（后台服务运行时也生效）
    }

    private fun onJoined(obj: JsonObject) {
        if (obj["room"]?.jsonPrimitive?.contentOrNull != currentRoom) return
        val user = obj["user"]?.jsonPrimitive?.contentOrNull ?: return
        val device = obj["device"]?.jsonPrimitive?.contentOrNull ?: return
        if (device == deviceId) return // 本设备触发，已在本地处理
        if (user == me) {
            // 我的另一台设备接听了
            endCall("已在其它设备接听", peerId ?: "")
            return
        }
        if (user == peerId && CallStateHolder.state.value is CallState.Outgoing) {
            // 对方接听：主叫方从 Outgoing 进入 InCall 并开麦
            CallStateHolder.transition(CallState.InCall(peerId ?: "", System.currentTimeMillis()))
            startMedia()
        }
    }

    private fun onLeft(obj: JsonObject) {
        if (obj["room"]?.jsonPrimitive?.contentOrNull != currentRoom) return
        val device = obj["device"]?.jsonPrimitive?.contentOrNull ?: return
        if (device == deviceId) return // 本设备触发
        val user = obj["user"]?.jsonPrimitive?.contentOrNull
        val ended = obj["ended"]?.jsonPrimitive?.booleanOrNull == true
        if (ended || user == peerId) endCall("ended", peerId ?: "")
    }

    private fun onReject(obj: JsonObject) {
        if (obj["room"]?.jsonPrimitive?.contentOrNull != currentRoom) return
        val from = obj["from"]?.jsonPrimitive?.contentOrNull ?: return
        if (from == peerId) endCall("rejected", peerId ?: "")
    }

    private fun onEnded(obj: JsonObject) {
        val reason = obj["reason"]?.jsonPrimitive?.contentOrNull ?: "ended"
        endCall(reason, peerId ?: "")
    }

    private fun onResumed(obj: JsonObject) {
        // WS 重连补发：若仍在通话中但媒体断了，恢复媒体
        if (obj["room"]?.jsonPrimitive?.contentOrNull != currentRoom) return
        if (!CallStateHolder.isActive) return
        if (CallStateHolder.state.value !is CallState.InCall) return
        if (!mediaStarted) startMedia()
    }

    // ---------- 音频 ----------

    private fun onAudioFrame(bytes: ByteArray) {
        val room = currentRoom ?: return
        if (!mediaStarted) return
        if (bytes.size < 17 || bytes[0].toInt() != 1) return
        val roomId = String(bytes, 1, 16).trimEnd('\u0000')
        if (roomId != room) return
        OpusAudioPipe.feed(bytes.copyOfRange(17, bytes.size))
    }

    private fun startMedia() {
        if (mediaStarted) return
        val ctx = appContext ?: return
        val room = currentRoom ?: return
        mediaStarted = true
        val manager = am ?: (ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager).also { am = it }
        manager?.mode = AudioManager.MODE_IN_COMMUNICATION
        requestAudioFocus(manager)
        OpusAudioPipe.start(room) { frame ->
            runCatching { ws?.sendBinary(frame) }
        }
    }

    private fun stopMedia() {
        OpusAudioPipe.stop()
        abandonFocus()
        am?.mode = AudioManager.MODE_NORMAL
        mediaStarted = false
    }

    private fun requestAudioFocus(manager: AudioManager?) {
        if (manager == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes)
            .build()
        focusRequest = request
        manager.requestAudioFocus(request)
    }

    private fun abandonFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { am?.abandonAudioFocusRequest(it) }
        }
        focusRequest = null
    }

    // ---------- 铃声 ----------

    private val ringAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private fun startRingtone() {
        val ctx = appContext ?: return
        // 重复来电/重复触发时先停掉旧铃声，避免多个 Ringtone 叠加播放无人释放
        stopRingtone()
        val custom = NativePrefs.callRingtoneUri(ctx)
        val defaultUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        val uri = if (custom.isNotBlank()) android.net.Uri.parse(custom) else defaultUri
        val ring = runCatching { RingtoneManager.getRingtone(ctx, uri) }.getOrNull()
            ?: runCatching { RingtoneManager.getRingtone(ctx, defaultUri) }.getOrNull()
        runCatching {
            ring?.let {
                ringtone = it.apply {
                    audioAttributes = ringAttributes
                    isLooping = true
                    play()
                }
            }
        }
        runCatching {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator = vib?.apply {
                vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 1000), 0))
            }
        }
    }

    private fun stopRingtone() {
        runCatching { ringtone?.stop() }
        ringtone = null
        runCatching { vibrator?.cancel() }
        vibrator = null
    }

    // ---------- 结束 ----------

    private fun endCall(reason: String, peer: String) {
        stopMedia()
        stopRingtone()
        currentRoom = null
        peerId = null
        peerName = null
        owner = null
        mediaStarted = false
        CallStateHolder.transition(CallState.Ended(reason, peer))
        appContext?.let { CallUiController.dismiss(it) }
        scope?.launch {
            delay(800)
            if (CallStateHolder.state.value is CallState.Ended) {
                CallStateHolder.transition(CallState.Idle)
            }
        }
    }
}


