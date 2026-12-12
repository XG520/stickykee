package cn.stickykee.nativeapp.service

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Arrays
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

object TtsService {
    private const val TAG = "TtsService"
    private const val TRUSTED_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    private const val CHROMIUM_FULL_VERSION = "155.0.4283.45"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/155.0.0.0 Safari/537.36 Edg/155.0.0.0"
    private const val ORIGIN = "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private val pool: ThreadPoolExecutor by lazy {
        ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue())
    }

    private val generation = AtomicInteger(0)
    private var tts: TextToSpeech? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun speakEdgeSync(text: String?, voice: String?): String {
        return try {
            synth(text, voice) ?: ""
        } catch (e: Exception) {
            Log.e(TAG, "speakEdgeSync error", e)
            ""
        }
    }

    fun speakEdgeAsync(
        text: String?,
        voice: String?,
        req: String?,
        onResult: (req: String, ok: Boolean, audio: String, mime: String) -> Unit
    ) {
        val gen = generation.get()
        val safeReq = req ?: ""
        pool.execute {
            try {
                if (generation.get() != gen) return@execute
                val audio = synth(text, voice)
                if (generation.get() != gen) return@execute
                if (audio == null || audio.isEmpty()) {
                    onResult(safeReq, false, "", "")
                } else {
                    onResult(safeReq, true, audio, "audio/mpeg")
                }
            } catch (e: Exception) {
                Log.e(TAG, "speakEdgeAsync error", e)
                if (generation.get() == gen) {
                    onResult(safeReq, false, "", "")
                }
            }
        }
    }

    fun cancelEdge() {
        generation.incrementAndGet()
        pool.queue.clear()
    }

    fun edgeVoicesJson(): String {
        return try {
            val m = voices()
            val sb = StringBuilder("{")
            var first = true
            for ((k, v) in m) {
                if (!first) sb.append(",")
                sb.append("\"").append(k).append("\":\"").append(v).append("\"")
                first = false
            }
            sb.append("}")
            sb.toString()
        } catch (e: Exception) {
            Log.e(TAG, "edgeVoicesJson error", e)
            "{}"
        }
    }

    @Volatile
    private var ttsReady = false

    fun speakSystem(
        context: Context,
        text: String?,
        req: String?,
        rate: Float = 1f,
        onResult: (req: String, ok: Boolean, audio: String, mime: String) -> Unit
    ) {
        val safeReq = req ?: ("sys" + System.currentTimeMillis())
        try {
            mainHandler.post {
                try {
                    val t = tts
                    if (t == null) {
                        // 首次：必须在 OnInitListener 回调（主线程）里再朗读，
                        // 否则引擎尚未初始化，setLanguage/speak 会直接失败。
                        val created = TextToSpeech(context.applicationContext) { status ->
                            if (status != TextToSpeech.SUCCESS) {
                                ttsReady = false
                                Log.e(TAG, "TTS init failed: $status")
                                onResult(safeReq, false, "", "")
                            } else {
                                ttsReady = true
                                doSpeak(safeReq, text, rate, onResult)
                            }
                        }
                        tts = created
                    } else {
                        if (!ttsReady) {
                            onResult(safeReq, false, "", "")
                            return@post
                        }
                        doSpeak(safeReq, text, rate, onResult)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "speakSystem error", e)
                    ttsReady = false
                    onResult(safeReq, false, "", "")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "speakSystem post error", e)
            onResult(safeReq, false, "", "")
        }
    }

    /** 主线程：语言检查 + 注册进度监听 + 朗读；结果经 onResult 回传。 */
    private fun doSpeak(
        req: String,
        text: String?,
        rate: Float,
        onResult: (req: String, ok: Boolean, audio: String, mime: String) -> Unit
    ) {
        try {
            val t = tts
            if (t == null) {
                onResult(req, false, "", "")
                return
            }
            val langRes = t.setLanguage(Locale.CHINESE)
            if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                ttsReady = false
                onResult(req, false, "", "")
                return
            }
            // 语速走偏好（设置页滑杆），限定在引擎可接受的安全区间
            runCatching { t.setSpeechRate(rate.coerceIn(0.5f, 2f)) }
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}

                override fun onDone(utteranceId: String?) {
                    onResult(req, true, "ok", "")
                }

                override fun onError(utteranceId: String?) {
                    ttsReady = false
                    onResult(req, false, "", "")
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    ttsReady = false
                    onResult(req, false, "", "")
                }

                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    // stopSystem 打断也算已处理，立即解除前端等待
                    onResult(req, true, "ok", "")
                }
            })
            val res = t.speak(text ?: "", TextToSpeech.QUEUE_FLUSH, null, req)
            if (res < 0) {
                ttsReady = false
                onResult(req, false, "", "")
                return
            }
            ttsReady = true
        } catch (e: Exception) {
            Log.e(TAG, "doSpeak error", e)
            ttsReady = false
            onResult(req, false, "", "")
        }
    }

    fun stopSystem() {
        try {
            mainHandler.post {
                try {
                    tts?.stop()
                } catch (e: Exception) {
                    Log.e(TAG, "stopSystem error", e)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "stopSystem post error", e)
        }
    }

    private fun synth(text: String?, voice: String?): String? {
        if (text == null || text.trim().isEmpty()) return null
        val voiceName = if (voice == null || voice.isEmpty()) "zh-CN-XiaoxiaoNeural" else voice

        val connId = uuid()
        val ts = System.currentTimeMillis().toString()
        val gec = secMsgGec()

        val url = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1" +
            "?TrustedClientToken=" + TRUSTED_TOKEN +
            "&ConnectionId=" + connId +
            "&Sec-MS-GEC=" + gec +
            "&Sec-MS-GEC-Version=2-" + CHROMIUM_FULL_VERSION

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept-Encoding", "gzip, deflate, br, zstd")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Pragma", "no-cache")
            .header("Cache-Control", "no-cache")
            .header("Origin", ORIGIN)
            .build()

        val audioBuf = ByteArrayOutputStream()
        val latch = CountDownLatch(1)
        val failed = booleanArrayOf(false)

        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                try {
                    val audio = JSONObject()
                    val meta = JSONObject()
                    meta.put("sentenceBoundaryEnabled", false)
                    meta.put("wordBoundaryEnabled", false)
                    audio.put("metadataoptions", meta)
                    audio.put("outputFormat", "audio-24khz-48kbitrate-mono-mp3")
                    val synthesis = JSONObject()
                    synthesis.put("audio", audio)
                    val context = JSONObject()
                    context.put("synthesis", synthesis)
                    val cfg = JSONObject()
                    cfg.put("context", context)

                    val header = "X-Timestamp:" + ts + "\r\n" +
                        "X-RequestId:" + connId + "\r\n" +
                        "Content-Type:application/json; charset=utf-8\r\n" +
                        "Path:speech.config\r\n\r\n"
                    webSocket.send(header + cfg.toString())

                    val ssml = "<speak xmlns=\"http://www.w3.org/2001/10/synthesis\" " +
                        "xmlns:mstts=\"http://www.w3.org/2001/mstts\" version=\"1.0\" xml:lang=\"zh-CN\">" +
                        "<voice name=\"" + voiceName + "\">" +
                        "<prosody rate=\"+0%\" pitch=\"+0Hz\" volume=\"medium\">" +
                        escapeXml(text) +
                        "</prosody></voice></speak>"
                    val ssmlHeader = "X-Timestamp:" + ts + "\r\n" +
                        "X-RequestId:" + connId + "\r\n" +
                        "Content-Type:application/ssml+xml\r\n" +
                        "Path:ssml\r\n\r\n"
                    webSocket.send(ssmlHeader + ssml)
                } catch (e: Exception) {
                    Log.e(TAG, "send config/ssml failed", e)
                    failed[0] = true
                    latch.countDown()
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val data = bytes.toByteArray()
                if (data.size > 2) {
                    val hdrLen = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
                    if (2 + hdrLen <= data.size) {
                        audioBuf.write(data, 2 + hdrLen, data.size - 2 - hdrLen)
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text != null && text.contains("Path:turn.end")) {
                    webSocket.close(1000, "done")
                    latch.countDown()
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.e(TAG, "websocket failure", t)
                failed[0] = true
                latch.countDown()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                latch.countDown()
            }
        })

        try {
            val ok = latch.await(30, TimeUnit.SECONDS)
            if (!ok) {
                ws.cancel()
                Log.e(TAG, "timeout")
                return null
            }
        } catch (e: InterruptedException) {
            ws.cancel()
            return null
        }

        if (failed[0] || audioBuf.size() == 0) {
            return null
        }

        val audio = audioBuf.toByteArray()
        return Base64.encodeToString(audio, Base64.NO_WRAP)
    }

    private fun secMsgGec(): String {
        return try {
            // 与 Java 一致：先做 long 整除再转 double
            var ticks = (System.currentTimeMillis() / 1000L).toDouble()
            ticks += 11644473600.0
            ticks -= ticks % 300.0
            ticks *= 1e7
            val strToHash = String.format(Locale.US, "%.0f", ticks) + TRUSTED_TOKEN
            val data = strToHash.toByteArray(StandardCharsets.US_ASCII)
            val digest = drmSha256Digest(data)
            val cs = drmCs64(data, digest)
            hexLE(cs[0]) + hexLE(cs[1]) + "-" + hexUpper(digest)
        } catch (e: Exception) {
            Log.e(TAG, "secMsgGec error", e)
            ""
        }
    }

    private val SHA256_INITIAL = intArrayOf(
        0x6A09E667, 0xBB67AE85.toInt(), 0x3C6EF372, 0xA54FF53A.toInt(),
        0x510E527F, 0x9B05688C.toInt(), 0x1F83D9AB, 0x5BE0CD19
    )
    private val SHA256_STATE = intArrayOf(
        0xFD9FBEA2.toInt(), 0x91243CE7.toInt(), 0xBE499094.toInt(), 0xCD2E1E0A.toInt(),
        0x6C006F49, 0x04BD35AB, 0xFEB0A7E4.toInt(), 0x03EFFBD2
    )
    private val SHA256_SCHEDULE = intArrayOf(
        0xEB24BF9E.toInt(), 0x1558691F, 0xA0C09EE2.toInt(), 0x0CFA32BA,
        0xA622EE8C.toInt(), 0xD1DD9491.toInt(), 0xC0DD25A0.toInt(), 0xF9E70AB6.toInt(),
        0xF0C31573.toInt(), 0x7058CE4E, 0x7188E606, 0x00E5AB33,
        0xD258B060.toInt(), 0x72766564
    )
    private val K = intArrayOf(
        0x428A2F98, 0x71374491, 0xB5C0FBCF.toInt(), 0xE9B5DBA5.toInt(),
        0x3956C25B, 0x59F111F1, 0x923F82A4.toInt(), 0xAB1C5ED5.toInt(),
        0xD807AA98.toInt(), 0x12835B01, 0x243185BE, 0x550C7DC3,
        0x72BE5D74, 0x80DEB1FE.toInt(), 0x9BDC06A7.toInt(), 0xC19BF174.toInt(),
        0xE49B69C1.toInt(), 0xEFBE4786.toInt(), 0x0FC19DC6, 0x240CA1CC,
        0x2DE92C6F, 0x4A7484AA, 0x5CB0A9DC, 0x76F988DA,
        0x983E5152.toInt(), 0xA831C66D.toInt(), 0xB00327C8.toInt(), 0xBF597FC7.toInt(),
        0xC6E00BF3.toInt(), 0xD5A79147.toInt(), 0x06CA6351, 0x14292967,
        0x27B70A85, 0x2E1B2138, 0x4D2C6DFC, 0x53380D13,
        0x650A7354, 0x766A0ABB, 0x81C2C92E.toInt(), 0x92722C85.toInt(),
        0xA2BFE8A1.toInt(), 0xA81A664B.toInt(), 0xC24B8B70.toInt(), 0xC76C51A3.toInt(),
        0xD192E819.toInt(), 0xD6990624.toInt(), 0xF40E3585.toInt(), 0x106AA070,
        0x19A4C116, 0x1E376C08, 0x2748774C, 0x34B0BCB5,
        0x391C0CB3, 0x4ED8AA4A, 0x5B9CCA4F, 0x682E6FF3,
        0x748F82EE, 0x78A5636F, 0x84C87814.toInt(), 0x8CC70208.toInt(),
        0x90BEFFFA.toInt(), 0xA4506CEB.toInt(), 0xBEF9A3F7.toInt(), 0xC67178F2.toInt()
    )
    private val SHA256_ADJUSTMENT = 0xC9DC06A7.toInt()
    private const val SIGMA0_ADJUSTMENT = 0x059C0B80
    private const val SIGMA1_ADJUSTMENT = 0x000B92C0
    private val CS64_COEFFICIENTS = arrayOf(
        intArrayOf(0xE82E91B1.toInt(), 0xB32700D0.toInt()), intArrayOf(0x44DE24C6, 0x88DFF51D.toInt()),
        intArrayOf(0x3BEB65BC, 0x29514038), intArrayOf(0xC89C5933.toInt(), 0xB328CBDF.toInt()),
        intArrayOf(0x8D1EC211.toInt(), 0xD405B4D5.toInt()), intArrayOf(0x314EF5D5, 0x26E55F3C),
        intArrayOf(0xE92491B1.toInt(), 0x607801C6), intArrayOf(0xF0A5B9D5.toInt(), 0x82B2C1FB.toInt()),
        intArrayOf(0x06064CF3, 0xFA51A3DA.toInt()), intArrayOf(0xDA79FA60.toInt(), 0x207CC464),
        intArrayOf(0xBED20560.toInt(), 0x3C3C74F3), intArrayOf(0x89F9C9F8.toInt(), 0xD2D14B61.toInt()),
        intArrayOf(0x35FA38C6, 0xBB04A2C1.toInt()), intArrayOf(0xCB49E3C6.toInt(), 0xC5626167.toInt())
    )
    private val CS64_FACTOR = 0x82893933.toInt()
    private val CS64_ADJUSTMENT0 = 0xF2F90B1A.toInt()
    private const val CS64_ADJUSTMENT1 = 0x0B1A0000

    private fun rol16(v: Int): Int {
        return (v shl 16) or (v ushr 16)
    }

    private fun sig0(v: Int): Int {
        return (v ushr 7) xor (v shl 25) xor (v ushr 18) xor (v shl 14) xor (v ushr 3)
    }

    private fun sig1(v: Int): Int {
        return (v ushr 17) xor (v shl 15) xor (v ushr 19) xor (v shl 13) xor (v ushr 10)
    }

    private fun drmRounds(state: IntArray, words: IntArray, firstRound: Int, blockConst: Boolean): IntArray {
        val k = K.copyOf()
        if (blockConst) k[14] = SHA256_ADJUSTMENT
        var a = state[0]; var b = state[1]; var c = state[2]; var d = state[3]
        var e = state[4]; var f = state[5]; var g = state[6]; var h = state[7]
        for (i in firstRound until 64) {
            val s1 = Integer.rotateRight(e, 6) xor Integer.rotateRight(e, 11) xor Integer.rotateRight(e, 25)
            val t1 = h + s1 + (g xor (e and (f xor g))) + k[i] + words[i]
            val s0 = Integer.rotateRight(a, 2) xor Integer.rotateRight(a, 13) xor Integer.rotateRight(a, 22)
            val t2 = s0 + ((a and b) or (c and (a or b)))
            h = g; g = f; f = e
            e = d + t1
            d = c; c = b; b = a
            a = t1 + t2
        }
        return intArrayOf(a, b, c, d, e, f, g, h)
    }

    private fun drmSha256Init(prefix: ByteArray): IntArray {
        val words = IntArray(64)
        words[14] = ((prefix[0].toInt() and 0xFF) shl 16) or ((prefix[1].toInt() and 0xFF) shl 8) or (prefix[2].toInt() and 0xFF)
        words[15] = ((prefix[3].toInt() and 0xFF) shl 24) or ((prefix[4].toInt() and 0xFF) shl 16) or
            ((prefix[5].toInt() and 0xFF) shl 8) or (prefix[6].toInt() and 0xFF)
        for (index in 16 until 30) {
            var value = SHA256_SCHEDULE[index - 16]
            if (index - 2 >= 14) {
                value += if (index == 16) (sig1(words[index - 2]) xor SIGMA1_ADJUSTMENT) else sig1(words[index - 2])
            }
            if (index - 7 >= 14) {
                value += words[index - 7]
            }
            if (index - 15 >= 14) {
                value += if (index == 29) (sig0(words[index - 15]) xor SIGMA0_ADJUSTMENT) else sig0(words[index - 15])
            }
            words[index] = value
        }
        words[30] = sig1(words[28]) + words[23] + sig0(words[15]) + words[14] + SHA256_ADJUSTMENT - K[14]
        for (index in 31 until 64) {
            val x = words[index - 2]; val y = words[index - 15]
            words[index] = sig1(x) + words[index - 7] + sig0(y) + words[index - 16]
        }
        val working = drmRounds(SHA256_STATE, words, 14, true)
        val out = IntArray(8)
        for (i in 0 until 8) {
            out[i] = SHA256_INITIAL[i] + working[i]
        }
        return out
    }

    private fun drmSha256Digest(data: ByteArray): ByteArray {
        val length = 57 + data.size
        var pad = (55 - length) % 64
        if (pad < 0) pad += 64
        val padded = ByteArray(data.size - 7 + 1 + pad + 8)
        System.arraycopy(data, 7, padded, 0, data.size - 7)
        padded[data.size - 7] = 0x80.toByte()
        val bitLen = length.toLong() * 8
        val lenOff = padded.size - 8
        for (i in 0 until 8) {
            padded[lenOff + i] = (bitLen ushr (56 - 8 * i)).toByte()
        }
        val state = drmSha256Init(Arrays.copyOf(data, 7))
        for (off in 0 until padded.size step 64) {
            val words = IntArray(64)
            for (i in 0 until 16) {
                val j = off + i * 4
                words[i] = ((padded[j].toInt() and 0xFF) shl 24) or ((padded[j + 1].toInt() and 0xFF) shl 16) or
                    ((padded[j + 2].toInt() and 0xFF) shl 8) or (padded[j + 3].toInt() and 0xFF)
            }
            for (index in 16 until 64) {
                val x = words[index - 2]; val y = words[index - 15]
                words[index] = sig1(x) + words[index - 7] + sig0(y) + words[index - 16]
            }
            val w = drmRounds(state, words, 0, false)
            for (i in 0 until 8) {
                state[i] += w[i]
            }
        }
        val out = ByteArray(32)
        for (i in 0 until 8) {
            out[i * 4] = (state[i] ushr 24).toByte()
            out[i * 4 + 1] = (state[i] ushr 16).toByte()
            out[i * 4 + 2] = (state[i] ushr 8).toByte()
            out[i * 4 + 3] = state[i].toByte()
        }
        return out
    }

    private fun drmCs64(data: ByteArray, digest: ByteArray): IntArray {
        val keyA = (digest[0].toInt() and 0xFF) or ((digest[1].toInt() and 0xFF) shl 8) or
            ((digest[2].toInt() and 0xFF) shl 16) or ((digest[3].toInt() and 0xFF) shl 24) or 1
        val keyB = (digest[4].toInt() and 0xFF) or ((digest[5].toInt() and 0xFF) shl 8) or
            ((digest[6].toInt() and 0xFF) shl 16) or ((digest[7].toInt() and 0xFF) shl 24) or 1
        val f0 = keyA * CS64_FACTOR
        val f1 = keyB * CS64_FACTOR

        val terms = IntArray(28)
        val offsets = IntArray(28)
        var n = 0
        for (i in 0 until 14) {
            terms[n] = CS64_COEFFICIENTS[i][0] * (if (i % 2 == 0) f0 else f1)
            offsets[n] = CS64_COEFFICIENTS[i][1]
            n++
        }

        val raw = ByteArray(data.size + 1)
        System.arraycopy(data, 0, raw, 1, data.size)
        var wordCount = (raw.size + 3) / 4
        if (wordCount % 2 == 1) wordCount++
        val buf = Arrays.copyOf(raw, wordCount * 4)
        for (i in 0 until wordCount) {
            val w = (buf[i * 4].toInt() and 0xFF) or ((buf[i * 4 + 1].toInt() and 0xFF) shl 8) or
                ((buf[i * 4 + 2].toInt() and 0xFF) shl 16) or ((buf[i * 4 + 3].toInt() and 0xFF) shl 24)
            var term: Int
            var off: Int
            if (i % 2 == 0) {
                term = w * keyA
                off = rol16(w) * 0xEF0569FB.toInt()
            } else {
                term = w * keyB
                off = rol16(w) * 0xC31713DB.toInt()
            }
            if (i == 0) {
                term += CS64_ADJUSTMENT0 * f0
                off += CS64_ADJUSTMENT1
            }
            terms[n] = term
            offsets[n] = off
            n++
        }

        var swapAcc = 0; var swapLast = 0; var st = 0; var acc = 0
        for (i in 0 until n step 2) {
            val x = terms[i]; val y = terms[i + 1]

            var t = rol16(offsets[i] + x)
            var q = t * 0x76F50F34
            swapAcc += rol16(q) * 0xC3EFEA97.toInt() + q
            t = rol16(offsets[i + 1] + y)
            q = t * 0x1881CE3C
            swapLast = rol16(q) * 0x35BD1EC9 + q
            swapAcc += swapLast

            st = st * keyA + x
            st = rol16(st) * 0xCF98B111.toInt()
            st = rol16(st) * 0x87085B9F.toInt()
            st = rol16(st) * 0x12CEB96D
            st = rol16(st) * 0x257E1D83
            acc += st

            t = st * keyB + y
            t = rol16(t) * 0xA27416F5.toInt()
            t = rol16(t) * 0xD38396FF.toInt()
            st = rol16(rol16(t) * 0x7C932B89) * 0xBFA49F69.toInt()
            acc += st
        }
        return intArrayOf(swapLast xor st, swapAcc xor acc)
    }

    private fun hexLE(w: Int): String {
        return String.format(Locale.US, "%02X%02X%02X%02X", w and 0xFF, (w ushr 8) and 0xFF, (w ushr 16) and 0xFF, (w ushr 24) and 0xFF)
    }

    private fun hexUpper(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            sb.append(String.format(Locale.US, "%02X", b))
        }
        return sb.toString()
    }

    private fun uuid(): String {
        return UUID.randomUUID().toString().replace("-", "")
    }

    private fun escapeXml(s: String): String {
        return s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }

    /** 设置页用的音色列表（保持 voices() 的定义顺序，避免 JSON 往返丢序）。 */
    fun edgeVoices(): List<Pair<String, String>> = voices().toList()

    private fun voices(): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        m["zh-CN-XiaoxiaoNeural"] = "晓晓（女声，温柔）"
        m["zh-CN-YunxiNeural"] = "云希（男声，阳光）"
        m["zh-CN-YunjianNeural"] = "云健（男声，沉稳）"
        m["zh-CN-XiaoyiNeural"] = "晓伊（女声，活泼）"
        m["zh-CN-YunyangNeural"] = "云扬（男声，新闻）"
        m["zh-CN-XiaohanNeural"] = "晓涵（女声，知性）"
        m["zh-CN-XiaomoNeural"] = "晓墨（女声，成熟）"
        m["zh-CN-YunxiaNeural"] = "云夏（男声，青年）"
        return m
    }
}