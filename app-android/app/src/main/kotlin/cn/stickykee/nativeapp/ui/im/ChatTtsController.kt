package cn.stickykee.nativeapp.ui.im

import android.content.Context
import android.media.MediaPlayer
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

/** 当前播放状态：playing 为真时 messageId 指向正在朗读的消息。 */
data class TtsPlayback(val playing: Boolean = false, val messageId: Long? = null)

/**
 * 聊天助手 TTS 控制器：
 *  - engine == "system" → 直接走系统 TTS（[TtsService.speakSystem]）；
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
    private var generation = 0

    fun isPlaying(id: Long): Boolean = _state.value.playing && _state.value.messageId == id

    fun toggle(api: ImApi, id: Long, text: String, engine: String) {
        if (isPlaying(id)) {
            stop()
            return
        }
        stop()
        val gen = ++generation
        _state.value = TtsPlayback(playing = true, messageId = id)
        when {
            engine == "system" -> playSystem(id, gen, text)
            else -> playRemote(api, id, gen, text, engine)
        }
    }

    private fun playSystem(id: Long, gen: Int, text: String) {
        TtsService.speakSystem(context, text, "chat_$id") { _, ok, _, _ ->
            if (gen == generation) _state.value = TtsPlayback()
        }
    }

    private fun playRemote(api: ImApi, id: Long, gen: Int, text: String, engine: String) {
        scope.launch {
            val bytes = runCatching { api.assistantTts(text, engine) }.getOrNull()
            if (gen != generation) return@launch
            // 服务端失败 / 空响应 → 回退系统 TTS
            if (bytes.isNullOrEmpty()) {
                playSystem(id, gen, text)
                return@launch
            }
            withContext(Dispatchers.Main) {
                if (gen != generation) return@withContext
                runCatching { playBytes(id, gen, bytes) }
                    .onFailure { playSystem(id, gen, text) }
            }
        }
    }

    private fun playBytes(id: Long, gen: Int, bytes: ByteArray) {
        releasePlayer()
        val file = File(context.cacheDir, "chat_tts.mp3")
        file.writeBytes(bytes)
        val mp = MediaPlayer()
        player = mp
        mp.setOnCompletionListener {
            if (gen == generation) _state.value = TtsPlayback()
            releasePlayer()
        }
        mp.setOnErrorListener { _, _, _ ->
            if (gen == generation) _state.value = TtsPlayback()
            releasePlayer()
            true
        }
        mp.setDataSource(file.absolutePath)
        mp.prepare()
        mp.start()
    }

    fun stop() {
        generation++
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
}
