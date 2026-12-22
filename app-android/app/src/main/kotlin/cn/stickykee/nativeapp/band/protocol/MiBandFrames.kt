// 协议逻辑参考自 https://github.com/cobanov/freeband (MIT License, Copyright (c) 2026 Mert Cobanov)，按其许可使用
package cn.stickykee.nativeapp.band.protocol

import java.io.ByteArrayOutputStream

/** 小端/大端与 hex 工具。 */
internal fun ByteArray.toHex(): String = buildString(size * 2) {
    for (b in this@toHex) {
        val v = b.toInt() and 0xFF
        append("0123456789abcdef"[v ushr 4])
        append("0123456789abcdef"[v and 0x0F])
    }
}

internal fun hexToBytes(s: String): ByteArray {
    val clean = s.trim()
    require(clean.length % 2 == 0) { "hex length must be even" }
    val out = ByteArray(clean.length / 2)
    for (i in out.indices) {
        out[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
    return out
}

/**
 * 最小 proto2 写入器（与 freeband PBWriter 对齐）。
 * varint 以 64 位补码形式写出；sint 用 zigzag 编码。
 */
class PbWriter {
    private val out = ByteArrayOutputStream()

    fun varint(field: Int, value: Long): PbWriter {
        key(field, 0)
        putVarint(value)
        return this
    }

    fun varint(field: Int, value: Int): PbWriter = varint(field, value.toLong())

    fun bool(field: Int, value: Boolean): PbWriter = varint(field, if (value) 1L else 0L)

    fun sint(field: Int, value: Long): PbWriter = varint(field, (value shl 1) xor (value shr 63))

    fun fixed32(field: Int, value: Long): PbWriter {
        key(field, 5)
        for (i in 0 until 4) out.write(((value ushr (8 * i)) and 0xFF).toInt())
        return this
    }

    fun fixed64(field: Int, value: Long): PbWriter {
        key(field, 1)
        for (i in 0 until 8) out.write(((value ushr (8 * i)) and 0xFF).toInt())
        return this
    }

    fun float(field: Int, value: Float): PbWriter =
        fixed32(field, java.lang.Float.floatToRawIntBits(value).toLong() and 0xFFFFFFFFL)

    fun double(field: Int, value: Double): PbWriter = fixed64(field, java.lang.Double.doubleToRawLongBits(value))

    fun bytes(field: Int, value: ByteArray): PbWriter {
        key(field, 2)
        putVarint(value.size.toLong())
        out.write(value)
        return this
    }

    fun string(field: Int, value: String): PbWriter = bytes(field, value.toByteArray(Charsets.UTF_8))

    fun message(field: Int, value: PbWriter): PbWriter = bytes(field, value.toByteArray())

    fun raw(data: ByteArray): PbWriter {
        out.write(data)
        return this
    }

    fun toByteArray(): ByteArray = out.toByteArray()

    val bytes: ByteArray get() = out.toByteArray()

    private fun key(field: Int, wire: Int) {
        putVarint((field.toLong() shl 3) or wire.toLong())
    }

    private fun putVarint(value: Long) {
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write(v.toInt())
                return
            }
            out.write(((v and 0x7F).toInt()) or 0x80)
            v = v ushr 7
        }
    }
}

/**
 * 最小 proto2 读取器（与 freeband PBMessage 对齐）：
 * 每个字段保留最后一个 varint / length-delimited 值，未知字段按其 wire type 跳过。
 * 解析失败时 [parse] 返回 null。
 */
class PbReader private constructor(
    val varints: Map<Int, Long>,
    val blobs: Map<Int, ByteArray>,
    val blobLists: Map<Int, List<ByteArray>>,
    val fieldNumbers: List<Int>,
    private val fixed32s: Map<Int, Int>,
    private val fixed64s: Map<Int, Long>,
) {
    fun varint(field: Int): Long? = varints[field]
    fun fixed32(field: Int): Int? = fixed32s[field]
    fun fixed64(field: Int): Long? = fixed64s[field]
    fun float(field: Int): Float? = fixed32s[field]?.let { java.lang.Float.intBitsToFloat(it) }
    fun double(field: Int): Double? = fixed64s[field]?.let { java.lang.Double.longBitsToDouble(it) }
    fun bytes(field: Int): ByteArray? = blobs[field]
    fun string(field: Int): String? = blobs[field]?.toString(Charsets.UTF_8)
    fun message(field: Int): PbReader? = blobs[field]?.let { parse(it) }
    fun messages(field: Int): List<PbReader> =
        blobLists[field].orEmpty().mapNotNull { parse(it) }

    companion object {
        fun parse(data: ByteArray): PbReader? {
            val varints = LinkedHashMap<Int, Long>()
            val blobs = LinkedHashMap<Int, ByteArray>()
            val blobLists = LinkedHashMap<Int, MutableList<ByteArray>>()
            val numbers = ArrayList<Int>()
            val fixed32s = LinkedHashMap<Int, Int>()
            val fixed64s = LinkedHashMap<Int, Long>()
            var i = 0

            fun readVarint(): Long? {
                var result = 0L
                var shift = 0
                while (i < data.size && shift < 64) {
                    val b = data[i].toInt() and 0xFF
                    i++
                    result = result or ((b and 0x7F).toLong() shl shift)
                    if ((b and 0x80) == 0) return result
                    shift += 7
                }
                return null
            }

            while (i < data.size) {
                val key = readVarint() ?: return null
                val field = (key ushr 3).toInt()
                if (field <= 0) return null
                when ((key and 7L).toInt()) {
                    0 -> {
                        val v = readVarint() ?: return null
                        varints[field] = v
                    }
                    1 -> {
                        if (data.size - i < 8) return null
                        var v = 0L
                        for (j in 0 until 8) {
                            v = v or ((data[i + j].toLong() and 0xFF) shl (8 * j))
                        }
                        fixed64s[field] = v
                        i += 8
                    }
                    2 -> {
                        val n = readVarint() ?: return null
                        if (n < 0 || n > (data.size - i).toLong()) return null
                        val count = n.toInt()
                        val value = data.copyOfRange(i, i + count)
                        blobs[field] = value
                        blobLists.getOrPut(field) { mutableListOf() }.add(value)
                        i += count
                    }
                    5 -> {
                        if (data.size - i < 4) return null
                        var v = 0
                        for (j in 0 until 4) {
                            v = v or ((data[i + j].toInt() and 0xFF) shl (8 * j))
                        }
                        fixed32s[field] = v
                        i += 4
                    }
                    else -> return null
                }
                numbers.add(field)
            }
            return PbReader(
                varints,
                blobs,
                blobLists.mapValues { it.value.toList() },
                numbers,
                fixed32s,
                fixed64s,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// SPP v2 帧（BLE V2 / SPP v2 共用）：a5 a5 | type(4bit) | seq(u8) | len(u16 LE) | crc16(u16 LE) | payload
// ---------------------------------------------------------------------------

enum class SppFrameType(val value: Int) {
    NACK(0),
    ACK(1),
    SESSION_CONFIG(2),
    DATA(3),
}

data class SppFrame(val type: SppFrameType, val seq: Int, val payload: ByteArray)

/** 帧编码：CRC-16/ARC 只覆盖 payload。 */
fun encodeFrame(type: SppFrameType, seq: Int, payload: ByteArray = ByteArray(0)): ByteArray {
    val len = payload.size
    require(len <= 0xFFFF) { "payload too long: $len" }
    val crc = MiBandCrypto.crc16Arc(payload)
    val out = ByteArray(8 + len)
    out[0] = 0xA5.toByte()
    out[1] = 0xA5.toByte()
    out[2] = (type.value and 0x0F).toByte()
    out[3] = (seq and 0xFF).toByte()
    out[4] = (len and 0xFF).toByte()
    out[5] = ((len ushr 8) and 0xFF).toByte()
    out[6] = (crc and 0xFF).toByte()
    out[7] = ((crc ushr 8) and 0xFF).toByte()
    System.arraycopy(payload, 0, out, 8, len)
    return out
}

/**
 * 流式拆帧（对应 MiFrame.drain）：保留不完整帧供下次继续；
 * 前导字节之前的垃圾、非法类型（>3）与 CRC 错误的帧被丢弃。
 */
class SppFrameDrain {
    private var buf = ByteArray(0)
    private var size = 0

    val bufferedBytes: Int get() = size

    fun reset() {
        size = 0
    }

    fun feed(chunk: ByteArray): List<SppFrame> {
        append(chunk)
        return drain()
    }

    fun drain(): List<SppFrame> {
        val frames = ArrayList<SppFrame>()
        var pos = 0
        while (size - pos >= 2) {
            if ((buf[pos].toInt() and 0xFF) != 0xA5 || (buf[pos + 1].toInt() and 0xFF) != 0xA5) {
                var next = -1
                for (i in pos + 1 until size) {
                    if ((buf[i].toInt() and 0xFF) == 0xA5) {
                        next = i
                        break
                    }
                }
                pos = if (next < 0) size else next
                continue
            }
            if (size - pos < 3) break
            val typeValue = buf[pos + 2].toInt() and 0x0F
            if (typeValue > SppFrameType.DATA.value) {
                pos += 1
                continue
            }
            if (size - pos < 8) break
            val len = (buf[pos + 4].toInt() and 0xFF) or ((buf[pos + 5].toInt() and 0xFF) shl 8)
            if (size - pos < 8 + len) break
            val crc = (buf[pos + 6].toInt() and 0xFF) or ((buf[pos + 7].toInt() and 0xFF) shl 8)
            val payload = buf.copyOfRange(pos + 8, pos + 8 + len)
            val seq = buf[pos + 3].toInt() and 0xFF
            pos += 8 + len
            if (MiBandCrypto.crc16Arc(payload) == crc) {
                frames.add(SppFrame(SppFrameType.values()[typeValue], seq, payload))
            }
        }
        if (pos > 0) {
            val remaining = size - pos
            if (remaining > 0) System.arraycopy(buf, pos, buf, 0, remaining)
            size = remaining
        }
        return frames
    }

    private fun append(chunk: ByteArray) {
        if (size + chunk.size > buf.size) {
            var cap = maxOf(buf.size * 2, 256)
            while (cap < size + chunk.size) cap *= 2
            buf = buf.copyOf(cap)
        }
        System.arraycopy(chunk, 0, buf, size, chunk.size)
        size += chunk.size
    }
}

// ---------------------------------------------------------------------------
// SPP v2 SessionConfig / NACK 重发（对应 MiFrame.startSessionPayload / resendSeqs）
// ---------------------------------------------------------------------------

data class SessionConfigTlv(val tag: Int, val value: ByteArray)

data class SessionConfig(val opcode: Int, val tlvs: List<SessionConfigTlv>)

object MiBandSppV2 {
    const val TX_WINDOW = 32
    const val OPCODE_START_SESSION_REQUEST = 1
    const val OPCODE_START_SESSION_RESPONSE = 2

    /**
     * START_SESSION_REQUEST：
     * opcode 01；TLV（tag u8 | len u16 LE | value）：
     * tag 1 = 版本 01.00.00，tag 2 = 最大帧 0xFC00，tag 3 = TX 窗口 32，tag 4 = 超时 10000 ms。
     */
    val START_SESSION_REQUEST: ByteArray = byteArrayOf(
        0x01,
        0x01, 0x03, 0x00, 0x01, 0x00, 0x00,
        0x02, 0x02, 0x00, 0x00, 0xFC.toByte(),
        0x03, 0x02, 0x00, 0x20, 0x00,
        0x04, 0x02, 0x00, 0x10, 0x27,
    )

    fun startSessionRequestPayload(): ByteArray = START_SESSION_REQUEST.copyOf()

    fun encodeStartSessionFrame(seq: Int = 0): ByteArray =
        encodeFrame(SppFrameType.SESSION_CONFIG, seq, START_SESSION_REQUEST)

    /**
     * NACK 携带设备期望的下一个 seq（`nack`），`next` 是即将发送的 seq：
     * 返回从 nack 到 next-1（跨 255 回绕）的 seq，窗口外返回空。
     */
    fun resendSeqs(next: Int, nack: Int): List<Int> {
        val pending = ((next and 0xFF) - (nack and 0xFF)) and 0xFF
        if (pending <= 0 || pending > TX_WINDOW) return emptyList()
        return (0 until pending).map { ((nack and 0xFF) + it) and 0xFF }
    }

    /**
     * 解析 SESSION_CONFIG 帧 payload：首字节 opcode（1 请求 / 2 响应），随后为 tag u8 | len u16 LE | value。
     * 参考实现收到 SESSION_CONFIG 响应后不再回发任何帧，直接开始认证。
     */
    fun parseSessionConfig(payload: ByteArray): SessionConfig? {
        if (payload.isEmpty()) return null
        val opcode = payload[0].toInt() and 0xFF
        val tlvs = ArrayList<SessionConfigTlv>()
        var i = 1
        while (i + 3 <= payload.size) {
            val tag = payload[i].toInt() and 0xFF
            val len = (payload[i + 1].toInt() and 0xFF) or ((payload[i + 2].toInt() and 0xFF) shl 8)
            val start = i + 3
            if (len < 0 || start + len > payload.size) break
            tlvs.add(SessionConfigTlv(tag, payload.copyOfRange(start, start + len)))
            i = start + len
        }
        return SessionConfig(opcode, tlvs)
    }
}

// ---------------------------------------------------------------------------
// SPP V1 帧（经典蓝牙 BA DC FE … EF）
// ---------------------------------------------------------------------------

object MiBandSppV1 {
    const val OPCODE_READ = 0
    const val OPCODE_SEND = 2

    const val CHANNEL_VERSION = 0
    const val CHANNEL_PROTO_RX = 1
    const val CHANNEL_PROTO_TX = 2
    const val CHANNEL_FITNESS = 3
    const val CHANNEL_VOICE = 4
    const val CHANNEL_MASS = 5
    const val CHANNEL_OTA = 7

    const val DATA_TYPE_PLAIN = 0
    const val DATA_TYPE_ENCRYPTED = 1
    const val DATA_TYPE_AUTH = 2

    private const val PREAMBLE0 = 0xBA.toByte()
    private const val PREAMBLE1 = 0xDC.toByte()
    private const val PREAMBLE2 = 0xFE.toByte()
    private const val EPILOGUE = 0xEF.toByte()

    fun encode(
        channel: Int,
        opCode: Int,
        serial: Int,
        dataType: Int,
        payload: ByteArray,
    ): ByteArray {
        val out = ByteArray(11 + payload.size)
        out[0] = PREAMBLE0
        out[1] = PREAMBLE1
        out[2] = PREAMBLE2
        out[3] = (channel and 0x0F).toByte()
        out[4] = 0x80.toByte()
        out[5] = ((payload.size + 3) and 0xFF).toByte()
        out[6] = (((payload.size + 3) ushr 8) and 0xFF).toByte()
        out[7] = (opCode and 0xFF).toByte()
        out[8] = (serial and 0xFF).toByte()
        out[9] = (dataType and 0xFF).toByte()
        System.arraycopy(payload, 0, out, 10, payload.size)
        out[out.size - 1] = EPILOGUE
        return out
    }

    fun parse(buffer: ByteArray): Pair<SppV1Packet, Int>? {
        if (buffer.size < 11) return null
        var start = -1
        for (i in buffer.indices) {
            if ((buffer[i].toInt() and 0xFF) == 0xBA) {
                start = i
                break
            }
        }
        if (start < 0) return null
        if (buffer.size - start < 11) return null
        if (buffer[start + 1] != PREAMBLE1 || buffer[start + 2] != PREAMBLE2) return null

        val flags = buffer[start + 4].toInt() and 0xFF
        val payloadLength = (buffer[start + 5].toInt() and 0xFF) or
            ((buffer[start + 6].toInt() and 0xFF) shl 8)
        val bodyLength = payloadLength - 3
        val total = start + 10 + bodyLength + 1
        if (bodyLength < 0 || buffer.size < total) return null
        if (buffer[total - 1] != EPILOGUE) return null

        val packet = SppV1Packet(
            channel = buffer[start + 3].toInt() and 0x0F,
            flags = flags,
            opcode = buffer[start + 7].toInt() and 0xFF,
            serial = buffer[start + 8].toInt() and 0xFF,
            dataType = buffer[start + 9].toInt() and 0xFF,
            payload = buffer.copyOfRange(start + 10, total - 1),
        )
        return packet to total
    }
}

data class SppV1Packet(
    val channel: Int,
    val flags: Int,
    val opcode: Int,
    val serial: Int,
    val dataType: Int,
    val payload: ByteArray,
)

/** 从流式 RFCOMM 字节流中拆出完整 SPP V1 帧。 */
class SppV1Drain {
    private var buf = ByteArray(0)
    private var size = 0

    fun reset() {
        size = 0
    }

    fun feed(chunk: ByteArray): List<SppV1Packet> {
        append(chunk)
        val packets = ArrayList<SppV1Packet>()
        while (true) {
            val parsed = MiBandSppV1.parse(buf.copyOfRange(0, size)) ?: break
            val (packet, total) = parsed
            packets.add(packet)
            if (total <= 0) break
            val remaining = size - total
            if (remaining > 0) System.arraycopy(buf, total, buf, 0, remaining)
            size = remaining
        }
        return packets
    }

    private fun append(chunk: ByteArray) {
        if (size + chunk.size > buf.size) {
            var cap = maxOf(buf.size * 2, 256)
            while (cap < size + chunk.size) cap *= 2
            buf = buf.copyOf(cap)
        }
        System.arraycopy(chunk, 0, buf, size, chunk.size)
        size += chunk.size
    }
}

// ---------------------------------------------------------------------------
// BLE V1（docs/BLE-V1.md / MiProtocolV1.swift）
// ---------------------------------------------------------------------------

class SessionKeys(
    val decryptionKey: ByteArray,
    val encryptionKey: ByteArray,
    val decryptionNonce: ByteArray,
    val encryptionNonce: ByteArray,
)

/**
 * V1 每消息 AES-CCM：nonce = nonce4 || 00 00 00 00 || counter(u32 LE)。
 * 手机→手环用 encryptionKey/encryptionNonce 与消息 counter；手环→手机用 decryptionKey/decryptionNonce 且 counter 恒为 0。
 */
class MiV1Cipher(val keys: SessionKeys) {
    fun encrypt(plaintext: ByteArray, counter: Int): ByteArray =
        MiBandCrypto.aesCcmEncrypt(
            keys.encryptionKey,
            nonce(keys.encryptionNonce, (counter and 0xFFFF).toLong()),
            plaintext,
            4,
        )

    fun decrypt(ciphertextAndTag: ByteArray): ByteArray? =
        MiBandCrypto.aesCcmDecrypt(keys.decryptionKey, nonce(keys.decryptionNonce, 0), ciphertextAndTag, 4)

    companion object {
        fun nonce(base: ByteArray, counter: Long): ByteArray {
            require(base.size == 4) { "V1 nonce base must be 4 bytes" }
            val out = ByteArray(12)
            System.arraycopy(base, 0, out, 0, 4)
            val c = counter and 0xFFFFFFFFL
            out[8] = (c and 0xFF).toByte()
            out[9] = ((c ushr 8) and 0xFF).toByte()
            out[10] = ((c ushr 16) and 0xFF).toByte()
            out[11] = ((c ushr 24) and 0xFF).toByte()
            return out
        }
    }
}

sealed class MiV1Event {
    class Message(val body: ByteArray) : MiV1Event()
    data class Acknowledged(val accepted: Boolean) : MiV1Event()
    data class Undecryptable(val byteCount: Int) : MiV1Event()
    data class Unexpected(val detail: String) : MiV1Event()
}

/** 一个 V1 特征通道一次操作返回的待写入字节与事件。 */
class MiV1Output {
    val writes: MutableList<ByteArray> = ArrayList()
    val events: MutableList<MiV1Event> = ArrayList()

    fun append(other: MiV1Output) {
        writes.addAll(other.writes)
        events.addAll(other.events)
    }
}

/**
 * 单个 V1 特征的收发状态机（对应 MiV1Channel）：
 * 同一时刻仅一条消息在途；分片消息拆/合；ACK 回写到消息到达的同一特征。
 * 不做 I/O：调用方把返回的 writes 原样写入同一特征。
 */
class MiV1Channel(var maxWrite: Int = 244) {
    var cipher: MiV1Cipher? = null
    var encrypts: Boolean = false
        private set
    var counter: Int = 1
        private set

    private sealed class InFlight {
        object Single : InFlight()
        class Chunked(val body: ByteArray, val sliceSize: Int) : InFlight()
    }

    private val queue = ArrayDeque<ByteArray>()
    private var inFlight: InFlight? = null
    private var expectedSlices = 0
    private var incomingEncrypted = false
    private val slices = HashMap<Int, ByteArray>()

    val isReceiving: Boolean get() = expectedSlices > 0

    private val writeSize: Int get() = maxOf(maxWrite, 20)

    /** 手环确认认证：此后加密、counter 从 1 起，丢弃队列/在途/半收消息。 */
    fun authenticated() {
        encrypts = true
        counter = 1
        queue.clear()
        inFlight = null
        expectedSlices = 0
        slices.clear()
    }

    /** 入队一条消息；无在途消息时立即写出。 */
    fun send(message: ByteArray): MiV1Output {
        queue.addLast(message)
        return sendNext()
    }

    /** 处理该特征的一次 BLE 通知。 */
    fun receive(value: ByteArray): MiV1Output {
        val out = MiV1Output()
        if (value.size < 3) {
            out.events.add(MiV1Event.Unexpected("short value ${value.toHex()}"))
            return out
        }
        val chunk = (value[0].toInt() and 0xFF) or ((value[1].toInt() and 0xFF) shl 8)
        if (chunk != 0) {
            receiveSlice(chunk, value.copyOfRange(2, value.size), out)
            return out
        }
        val type = value[2].toInt() and 0xFF
        if (type > 3 || value.size < (if (type == 0) 6 else 4)) {
            out.events.add(MiV1Event.Unexpected("control ${value.toHex()}"))
            return out
        }
        when (type) {
            0 -> {
                if (expectedSlices > 0) {
                    out.events.add(
                        MiV1Event.Unexpected("chunked start with ${slices.size} of $expectedSlices slices pending"),
                    )
                }
                incomingEncrypted = (value[3].toInt() and 0xFF) == 1
                expectedSlices = (value[4].toInt() and 0xFF) or ((value[5].toInt() and 0xFF) shl 8)
                slices.clear()
                out.writes.add(byteArrayOf(0, 0, 1, 1))
            }
            1 -> chunkAcknowledgement(value[3].toInt() and 0xFF, value.copyOfRange(4, value.size), out)
            2 -> {
                // 单写消息：先 ACK，再解密/交付正文
                out.writes.add(byteArrayOf(0, 0, 3, 0))
                deliver(value.copyOfRange(4, value.size), (value[3].toInt() and 0xFF) == 1, out)
            }
            else -> {
                if (inFlight !is InFlight.Single) {
                    out.events.add(
                        MiV1Event.Unexpected("acknowledgement ${value.toHex()} with no single message in flight"),
                    )
                    return out
                }
                inFlight = null
                out.events.add(MiV1Event.Acknowledged((value[3].toInt() and 0xFF) == 0))
                out.append(sendNext())
            }
        }
        return out
    }

    /** 一段时间没有新分片：请求缺失分片（一次写尽可能多的序号）。 */
    fun requestMissing(): MiV1Output {
        val out = MiV1Output()
        if (expectedSlices <= 0) return out
        val missing = (1..expectedSlices).filter { !slices.containsKey(it) }
        if (missing.isEmpty()) return out
        val write = ByteArrayOutputStream()
        write.write(byteArrayOf(0, 0, 1, 5))
        for (index in missing.take((writeSize - 4) / 2)) write.write(u16(index))
        out.writes.add(write.toByteArray())
        return out
    }

    private fun sendNext(): MiV1Output {
        val out = MiV1Output()
        if (inFlight != null || queue.isEmpty()) return out
        val message = queue.removeFirst()
        var body = message
        var ctr: Int? = null
        val c = cipher
        if (encrypts && c != null) {
            ctr = counter
            body = c.encrypt(message, counter)
            counter = (counter + 1) and 0xFFFF
        }
        if (body.size + 6 <= writeSize) {
            val write = ByteArrayOutputStream()
            write.write(byteArrayOf(0, 0, 2, if (ctr == null) 2 else 1))
            if (ctr != null) write.write(u16(ctr))
            write.write(body)
            inFlight = InFlight.Single
            out.writes.add(write.toByteArray())
        } else {
            val whole = if (ctr != null) u16(ctr) + body else body
            val sliceSize = writeSize - 2
            val count = (whole.size + sliceSize - 1) / sliceSize
            inFlight = InFlight.Chunked(whole, sliceSize)
            out.writes.add(byteArrayOf(0, 0, 0, if (ctr == null) 0 else 1) + u16(count))
        }
        return out
    }

    private fun chunkAcknowledgement(subtype: Int, rest: ByteArray, out: MiV1Output) {
        val flight = inFlight
        if (flight !is InFlight.Chunked) {
            out.events.add(
                MiV1Event.Unexpected("chunk acknowledgement $subtype with no chunked message in flight"),
            )
            return
        }
        val body = flight.body
        val sliceSize = flight.sliceSize
        val count = (body.size + sliceSize - 1) / sliceSize
        fun slice(index: Int): ByteArray {
            val start = (index - 1) * sliceSize
            val end = minOf(start + sliceSize, body.size)
            return u16(index) + body.copyOfRange(start, end)
        }
        when (subtype) {
            1 -> for (index in 1..count) out.writes.add(slice(index))
            0, 2 -> {
                inFlight = null
                out.events.add(MiV1Event.Acknowledged(subtype == 0))
                out.append(sendNext())
            }
            5 -> {
                val wanted = ArrayList<Int>()
                var i = 0
                while (i + 1 < rest.size) {
                    wanted.add((rest[i].toInt() and 0xFF) or ((rest[i + 1].toInt() and 0xFF) shl 8))
                    i += 2
                }
                val valid = wanted.filter { it in 1..count }
                if (valid.isEmpty()) {
                    out.events.add(
                        MiV1Event.Unexpected("resend request ${rest.toHex()} for $count slices"),
                    )
                    return
                }
                for (index in valid) out.writes.add(slice(index))
            }
            else -> out.events.add(MiV1Event.Unexpected("chunk acknowledgement subtype $subtype"))
        }
    }

    private fun receiveSlice(index: Int, bytes: ByteArray, out: MiV1Output) {
        if (index > expectedSlices) {
            out.events.add(MiV1Event.Unexpected("slice $index of $expectedSlices"))
            return
        }
        slices[index] = bytes
        if (slices.size != expectedSlices) return
        out.writes.add(byteArrayOf(0, 0, 1, 0))
        val joined = ByteArrayOutputStream()
        for (i in 1..expectedSlices) slices[i]?.let { joined.write(it) }
        expectedSlices = 0
        slices.clear()
        deliver(joined.toByteArray(), incomingEncrypted, out)
    }

    private fun deliver(body: ByteArray, encrypted: Boolean, out: MiV1Output) {
        if (!encrypted) {
            out.events.add(MiV1Event.Message(body))
            return
        }
        val plain = cipher?.decrypt(body)
        if (plain == null) {
            out.events.add(MiV1Event.Undecryptable(body.size))
            return
        }
        out.events.add(MiV1Event.Message(plain))
    }

    private fun u16(value: Int): ByteArray =
        byteArrayOf((value and 0xFF).toByte(), ((value ushr 8) and 0xFF).toByte())
}
