package cn.stickykee.nativeapp.ui.im

import android.content.Context
import android.media.MediaPlayer
import android.util.Log
import cn.stickykee.nativeapp.common.api.ImApi
import cn.stickykee.nativeapp.service.TtsService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * 当前播放状态：playing 为真时 messageId 指向正在朗读的消息；
 * error 非空表示本次朗读失败（已尝试回退），供聊天页给提示，不静默失败。
 */
data class TtsPlayback(
    val playing: Boolean = false,
    val messageId: Long? = null,
    val error: String? = null,
)

/**
 * 聊天助手 TTS 控制器：
 *  - engine == "system"（或 "browser"，前端合成在原生不可用）→ 直接走系统 TTS [TtsService.speakSystem]；
 *  - 其余（edge / edge:<voice> / HA 引擎 id / 空=智能）→ 调服务端 [ImApi.assistantTts] 取音频字节播放；
 *  - 服务端失败（异常 / 空字节）自动回退系统 TTS，保证文本不丢；
 *  - 再次点按同一消息 = 停止；点按别的消息 = 停掉旧的再播新的。
 * generation 令牌用于丢弃旧请求的回调（停止后晚到的网络结果不再出声）。
 */
class ChatTtsController(
    private val scope: CoroutineScope,
    private val context: Context,
) {
    private val _state = MutableStateFlow(TtsPlayback())
    val state: StateFlow<TtsPlayback> = _state.asStateFlow()

    private var player: MediaPlayer? = null
    private val generation = AtomicInteger(0)
    // 本机朗读用的是共享 TtsService（WebView 编辑器也在用），只在确实由本控制器发起时才中断
    private var systemSpeaking = false

    fun isPlaying(id: Long): Boolean = _state.value.playing && _state.value.messageId == id

    fun toggle(api: ImApi, id: Long, text: String, engine: String, rate: Float = 1f) {
        if (isPlaying(id)) {
            stop()
            return
        }
        stop()
        val gen = generation.incrementAndGet()
        _state.value = TtsPlayback(playing = true, messageId = id)
        if (engine == "system" || engine == "browser") playSystem(id, gen, text, rate)
        else playRemote(api, id, gen, text, engine, rate)
    }

    private fun playSystem(id: Long, gen: Int, text: String, rate: Float) {
        systemSpeaking = true
        TtsService.speakSystem(context, text, "chat_$id", rate) { _, ok, _, _ ->
            if (gen == generation.get()) {
                systemSpeaking = false
                if (ok) _state.value = TtsPlayback()
                else fail(gen, "本机朗读失败，文本未丢失")
            }
        }
    }

    private fun playRemote(api: ImApi, id: Long, gen: Int, text: String, engine: String, rate: Float) {
        scope.launch {
            val bytes = runCatching { api.assistantTts(text, engine) }
                .onFailure { Log.w(TAG, "assistantTts failed engine=$engine: ${it.message}") }
                .getOrNull()
            if (gen != generation.get()) return@launch
            // 服务端失败 / 空响应 → 回退系统 TTS
            if (bytes == null || bytes.isEmpty()) {
                fail(gen, "TTS 引擎无响应，已回退本机朗读")
                playSystem(id, gen, text, rate)
                return@launch
            }
            val file = File(context.cacheDir, "chat_tts.audio")
            val wrote = withContext(Dispatchers.IO) { runCatching { file.writeBytes(bytes) } }
            if (gen != generation.get()) return@launch
            wrote.onFailure {
                Log.w(TAG, "write tts audio failed: ${it.message}")
                fail(gen, "播放失败，已回退本机朗读")
                playSystem(id, gen, text, rate)
                return@launch
            }
            runCatching { playBytes(gen, file) }
                .onFailure {
                    Log.w(TAG, "play audio failed: ${it.message}")
                    fail(gen, "无法播放该音频，已回退本机朗读")
                    playSystem(id, gen, text, rate)
                }
        }
    }

    /** 文件写盘已在 IO 线程完成，这里只建播放器；prepareAsync 避免主线程卡顿。 */
    private fun playBytes(gen: Int, file: File) {
        releasePlayer()
        val mp = MediaPlayer()
        try {
            mp.setDataSource(file.absolutePath)
            player = mp
            mp.setOnPreparedListener { p ->
                if (gen == generation.get()) p.start() else runCatching { p.release() }
            }
            mp.setOnCompletionListener {
                if (gen == generation.get()) _state.value = TtsPlayback()
                releasePlayer()
            }
            mp.setOnErrorListener { _, _, _ ->
                if (gen == generation.get()) _state.value = TtsPlayback()
                releasePlayer()
                true
            }
            mp.prepareAsync()
        } catch (t: Throwable) {
            player = null
            runCatching { mp.release() }
            throw t
        }
    }

    private fun fail(gen: Int, message: String) {
        if (gen == generation.get()) _state.value = TtsPlayback(error = message)
    }

    fun stop() {
        generation.incrementAndGet()
        releasePlayer()
        TtsService.stopSystem()
        _state.value = TtsPlayback()
    }

    private fun releasePlayer() {
        player?.runCatching { stop() }
        player?.runCatching { release() }
        player = null
    }

    /** 页面销毁时调用：停止一切播放并释放资源。 */
    fun release() = stop()

    private companion object {
        const val TAG = "ChatTts"
    }
}
