package cn.stickykee.nativeapp.call

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import eu.buney.kopus.OpusApplication
import eu.buney.kopus.OpusDecoder
import eu.buney.kopus.OpusEncoder
import eu.buney.kopus.encode
import eu.buney.kopus.setBitrate
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * 通话音频管线：采集 → Opus 编码 → 上行；下行 → Opus 解码 → 播放。
 *
 * 媒体走 WsClient 的二进制帧，帧格式 [1B 版本=1][16B roomID 补 0][Opus 载荷]，
 * 与 Web 端 app/src/utils/voice.js 完全一致（48kHz / 单声道 / 20ms 帧 / 24kbps / PCM 16bit）。
 * 服务端只把帧转发给房间内其他成员（不回显），因此无需回声消除。
 *
 * 编解码用 kopus（eu.buney.kopus:kopus，Android JNI 自带各 ABI 的 libopus），
 * 比特流与 Web 端 libopus 互通。
 */
object OpusAudioPipe {

    const val SAMPLE_RATE = 48000
    const val CHANNELS = 1
    const val FRAME_SIZE = 960          // 20ms @ 48kHz
    const val BITRATE = 24000
    const val HEADER_LEN = 17
    const val HEADER_VERSION: Byte = 1
    const val ROOM_ID_LEN = 16

    private val running = AtomicBoolean(false)
    private var encoder: OpusEncoder? = null
    private var decoder: OpusDecoder? = null
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private var captureThread: Thread? = null
    private var playbackThread: Thread? = null
    private val playQueue = LinkedBlockingQueue<ByteArray>(100)

    /** 是否已静音（采集线程据此跳过编码发送）。 */
    @Volatile
    var isMuted: Boolean = false
        private set

    /** 启动采集与播放；onFrame 回传完整上行帧（17B 头 + Opus），由 CallManager 经 WS 发送。 */
    fun start(roomId: String, onFrame: (ByteArray) -> Unit) {
        stop()

        val enc = OpusEncoder(sampleRate = SAMPLE_RATE, channels = CHANNELS, application = OpusApplication.Voip)
            .apply { setBitrate(BITRATE) }
        val dec = OpusDecoder(sampleRate = SAMPLE_RATE, channels = CHANNELS)

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val bufSize = maxOf(minBuf, FRAME_SIZE * 2 * 4)

        val rec = runCatching {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                )
                .setBufferSizeInBytes(bufSize)
                .build()
        }.getOrNull() ?: run {
            runCatching { enc.close() }
            runCatching { dec.close() }
            return
        }

        val minTrackBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val trackBufSize = maxOf(minTrackBuf, FRAME_SIZE * 2 * 4)

        val trk = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                )
                .setBufferSizeInBytes(trackBufSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: run {
            runCatching { rec.release() }
            runCatching { enc.close() }
            runCatching { dec.close() }
            return
        }

        encoder = enc
        decoder = dec
        record = rec
        track = trk
        playQueue.clear()
        running.set(true)

        runCatching { rec.startRecording() }
        runCatching { trk.play() }

        captureThread = thread(name = "OpusCapture", isDaemon = true) {
            val pcm = ShortArray(FRAME_SIZE)
            val roomIdBytes = roomId.toByteArray(Charsets.US_ASCII)
            val copyLen = minOf(roomIdBytes.size, ROOM_ID_LEN)
            while (running.get()) {
                runCatching {
                    val n = rec.read(pcm, 0, FRAME_SIZE)
                    if (n == FRAME_SIZE && !isMuted) {
                        val opus = enc.encode(pcm)
                        if (opus.isNotEmpty()) {
                            // ByteArray 默认补 0，roomID 不足 16B 的位置自然是 0x00
                            val frame = ByteArray(HEADER_LEN + opus.size)
                            frame[0] = HEADER_VERSION
                            System.arraycopy(roomIdBytes, 0, frame, 1, copyLen)
                            System.arraycopy(opus, 0, frame, HEADER_LEN, opus.size)
                            onFrame(frame)
                        }
                    }
                }
            }
        }

        playbackThread = thread(name = "OpusPlayback", isDaemon = true) {
            val pcm = ShortArray(FRAME_SIZE)
            val empty = ByteArray(0)
            while (running.get()) {
                runCatching {
                    val packet = playQueue.poll(20, TimeUnit.MILLISECONDS)
                    // 队列空：len=0 触发 libopus 的 PLC（丢包隐藏），避免 AudioTrack 欠载产生卡顿
                    val samples = if (packet != null && packet.isNotEmpty()) {
                        dec.decode(packet, 0, packet.size, pcm, 0, FRAME_SIZE, false)
                    } else {
                        dec.decode(empty, 0, 0, pcm, 0, FRAME_SIZE, false)
                    }
                    if (samples > 0) {
                        trk.write(pcm, 0, minOf(samples, pcm.size))
                    }
                }
            }
        }
    }

    /** 喂入一帧已剥离 17B 头的 Opus 载荷到播放队列；队列满则丢弃最旧帧（防积压延迟）。 */
    fun feed(opusPacket: ByteArray) {
        if (!playQueue.offer(opusPacket)) {
            playQueue.poll()
            playQueue.offer(opusPacket)
        }
    }

    /** 静音：true 时采集线程跳过编码发送（不发任何帧）。 */
    fun setMuted(muted: Boolean) {
        isMuted = muted
    }

    /** 停止并释放全部资源；可重复 start/stop 不泄漏、不崩溃。 */
    fun stop() {
        running.set(false)
        captureThread?.interrupt()
        playbackThread?.interrupt()
        runCatching { record?.stop() }
        runCatching { record?.release() }
        runCatching { track?.stop() }
        runCatching { track?.release() }
        runCatching { encoder?.close() }
        runCatching { decoder?.close() }
        playQueue.clear()
        record = null
        track = null
        encoder = null
        decoder = null
        captureThread = null
        playbackThread = null
    }
}
