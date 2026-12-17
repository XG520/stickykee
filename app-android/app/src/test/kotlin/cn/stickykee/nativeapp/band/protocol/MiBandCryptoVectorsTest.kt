package cn.stickykee.nativeapp.band.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 协议测试向量：来源 freeband ios_tests_protocol_main.swift / check_vectors.py
 * （期望值由独立实现 RFC 5869 / RFC 3610 / NIST CTR 计算）。
 */
class MiBandCryptoVectorsTest {

    private fun hex(s: String): ByteArray = hexToBytes(s)
    private fun toHex(b: ByteArray): String = b.toHex()

    private val key = ByteArray(16) { it.toByte() }
    private val phone = ByteArray(16) { (it + 16).toByte() }
    private val watch = ByteArray(16) { (it + 32).toByte() }
    private val ccmNonce = ByteArray(12) { (it + 48).toByte() }
    private val shortText = "hello".toByteArray(Charsets.UTF_8)
    private val longText = "BandProbe companion device test vector!".toByteArray(Charsets.UTF_8)
    private val ctrInput = ByteArray(40) { ((it * 7) and 0xFF).toByte() }

    private val okmHex =
        "d738074e6570abb50d001db70f497a37923e295e02aecb7619a8e1b9f574c988" +
            "8676d22523869a15ee4340ac1bab5e35044aed283e7cace9aad41acb59fe75eb"

    private fun sessionKeys(): SessionKeys {
        val okm = MiBandCrypto.hkdfSha256(key, phone + watch, "miwear-auth".toByteArray(), 64)
        return SessionKeys(
            decryptionKey = okm.copyOfRange(0, 16),
            encryptionKey = okm.copyOfRange(16, 32),
            decryptionNonce = okm.copyOfRange(32, 36),
            encryptionNonce = okm.copyOfRange(36, 40),
        )
    }

    @Test
    fun crcVectors() {
        assertEquals(0xBB3D, MiBandCrypto.crc16Arc("123456789".toByteArray()))
        assertEquals(0xCBF43926L, MiBandCrypto.crc32("123456789".toByteArray()))
        assertEquals(0L, MiBandCrypto.crc32(ByteArray(0)))
        assertEquals(0, MiBandCrypto.crc16Arc(ByteArray(0)))
    }

    @Test
    fun hmacVector() {
        val decKey = hex(okmHex).copyOfRange(0, 16)
        val expected = "17aa8eecac21d9d71cba6ea653d126d77abc2f4d0357f1cce01d433d40e42235"
        // watch_hmac = HMAC-SHA256(decKey, watch || phone)
        assertEquals(expected, toHex(MiBandCrypto.hmacSha256(decKey, watch + phone)))
    }

    @Test
    fun hkdfVectorAndKeySplit() {
        val okm = MiBandCrypto.hkdfSha256(key, phone + watch, "miwear-auth".toByteArray(), 64)
        assertEquals(okmHex, toHex(okm))
        val k = sessionKeys()
        assertEquals("d738074e6570abb50d001db70f497a37", toHex(k.decryptionKey))
        assertEquals("923e295e02aecb7619a8e1b9f574c988", toHex(k.encryptionKey))
        assertEquals("8676d225", toHex(k.decryptionNonce))
        assertEquals("23869a15", toHex(k.encryptionNonce))
    }

    @Test
    fun aesCcmVectors() {
        assertEquals("af0b64a54c86161f4d", toHex(MiBandCrypto.aesCcmEncrypt(key, ccmNonce, shortText, 4)))
        assertEquals(
            "850f66ad737777e154492ec72450f2503e6b4f7795c9b01fc021a537c7bb8e9c" +
                "b5fa31ab45db8b8c945215",
            toHex(MiBandCrypto.aesCcmEncrypt(key, ccmNonce, longText, 4)),
        )
        assertEquals("c76cbf7d", toHex(MiBandCrypto.aesCcmEncrypt(key, ccmNonce, ByteArray(0), 4)))
        val withAad = MiBandCrypto.aesCcmEncrypt(key, ccmNonce, longText, 4, "bind-data".toByteArray())
        assertEquals(
            "850f66ad737777e154492ec72450f2503e6b4f7795c9b01fc021a537c7bb8e9c" +
                "b5fa31ab45db8b07d0e9c5",
            toHex(withAad),
        )
        assertArrayEquals(longText, MiBandCrypto.aesCcmDecrypt(key, ccmNonce, withAad, 4, "bind-data".toByteArray()))
    }

    @Test
    fun aesCcmRoundTripAndTamper() {
        val ct = hex("850f66ad737777e154492ec72450f2503e6b4f7795c9b01fc021a537c7bb8e9cb5fa31ab45db8b8c945215")
        assertArrayEquals(longText, MiBandCrypto.aesCcmDecrypt(key, ccmNonce, ct, 4))
        // 篡改正文
        val tampered = ct.copyOf()
        tampered[0] = (tampered[0].toInt() xor 1).toByte()
        assertNull(MiBandCrypto.aesCcmDecrypt(key, ccmNonce, tampered, 4))
        // 篡改 tag
        val badTag = ct.copyOf()
        badTag[badTag.size - 1] = (badTag[badTag.size - 1].toInt() xor 1).toByte()
        assertNull(MiBandCrypto.aesCcmDecrypt(key, ccmNonce, badTag, 4))
        // 过短
        assertNull(MiBandCrypto.aesCcmDecrypt(key, ccmNonce, ByteArray(3), 4))
        // 错误 key
        val wrongKey = key.copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() }
        assertNull(MiBandCrypto.aesCcmDecrypt(wrongKey, ccmNonce, ct, 4))
    }

    @Test
    fun aesCtrVector() {
        val expected = "0a9305a05d4dda74c9fcd2159208883372149211ea8be83732754bb28f6fdd05faca7a46ed1fafe9"
        val out = MiBandCrypto.aesCtrCrypt(key, key, ctrInput)
        assertEquals(expected, toHex(out))
        assertArrayEquals(ctrInput, MiBandCrypto.aesCtrCrypt(key, key, out))
    }

    @Test
    fun pbReaderToleratesUnknownFieldsAndRejectsTruncated() {
        val msg = PbWriter()
            .varint(1, 7)
            .bytes(2, byteArrayOf(1, 2, 3))
            .fixed32(3, 0x11223344L)
            .string(4, "hi")
            .toByteArray()
        val r = PbReader.parse(msg)!!
        assertEquals(7L, r.varint(1))
        assertArrayEquals(byteArrayOf(1, 2, 3), r.bytes(2))
        assertEquals("hi", r.string(4))
        assertEquals(listOf(1, 2, 3, 4), r.fieldNumbers)
        assertNull(PbReader.parse(msg.copyOf(msg.size - 1)))
        assertNull(PbReader.parse(bytes(0x08)))
        // 多字节 varint（0xFFFFFFFF，5 字节）
        val big = PbWriter().varint(1, 0xFFFFFFFFL).toByteArray()
        assertEquals(6, big.size) // 1 字节 key + 5 字节 varint
        assertEquals(0xFFFFFFFFL, PbReader.parse(big)!!.varint(1))
    }

    private fun sessionStartPayload(): ByteArray = hex(
        "0101030001000002020000fc03020020000402001027",
    )

    @Test
    fun sessionConfigFrameAndParse() {
        val expected = "a5a5020016001d4d0101030001000002020000fc03020020000402001027"
        assertEquals(expected, toHex(encodeFrame(SppFrameType.SESSION_CONFIG, 0, sessionStartPayload())))
        val frame = hex(expected)
        assertArrayEquals(MiBandSppV2.startSessionRequestPayload(), frame.copyOfRange(8, frame.size))
        val cfg = MiBandSppV2.parseSessionConfig(frame.copyOfRange(8, frame.size))!!
        assertEquals(MiBandSppV2.OPCODE_START_SESSION_REQUEST, cfg.opcode)
        assertEquals(4, cfg.tlvs.size)
        assertArrayEquals(byteArrayOf(1, 0, 0), cfg.tlvs[0].value)
        assertEquals(1, cfg.tlvs[0].tag)
        assertEquals(0xFC00, (cfg.tlvs[1].value[0].toInt() and 0xFF) or ((cfg.tlvs[1].value[1].toInt() and 0xFF) shl 8))
        assertEquals(32, (cfg.tlvs[2].value[0].toInt() and 0xFF) or ((cfg.tlvs[2].value[1].toInt() and 0xFF) shl 8))
        assertEquals(10000, (cfg.tlvs[3].value[0].toInt() and 0xFF) or ((cfg.tlvs[3].value[1].toInt() and 0xFF) shl 8))
    }

    @Test
    fun frameDrainStickyAndGarbage() {
        val f1 = encodeFrame(SppFrameType.DATA, 7, bytes(1, 2, 0xAA))
        val f2 = encodeFrame(SppFrameType.ACK, 9, ByteArray(0))
        val buf = bytes(0x00, 0xA5) + f1 + f2 + bytes(0xA5, 0xA5, 3)
        val drain = SppFrameDrain()
        val frames = drain.feed(buf)
        assertEquals(2, frames.size)
        assertEquals(SppFrameType.DATA, frames[0].type)
        assertEquals(7, frames[0].seq)
        assertArrayEquals(bytes(1, 2, 0xAA), frames[0].payload)
        assertEquals(SppFrameType.ACK, frames[1].type)
        assertEquals(9, frames[1].seq)
        assertEquals(0, frames[1].payload.size)
        // 不完整的尾部帧保留在缓冲中（a5 a5 03）
        assertEquals(3, drain.bufferedBytes)
        assertEquals(0, drain.feed(ByteArray(0)).size)

        // 逐字节喂入
        val drain2 = SppFrameDrain()
        val all = ArrayList<SppFrame>()
        val stream = concat(f1, f2)
        for (b in stream) all.addAll(drain2.feed(bytes(b.toInt() and 0xFF)))
        assertEquals(2, all.size)
        assertEquals(0, drain2.bufferedBytes)

        // CRC 错误帧被丢弃
        val bad = f1.copyOf()
        bad[bad.size - 1] = (bad[bad.size - 1].toInt() xor 0xFF).toByte()
        val drain3 = SppFrameDrain()
        val out3 = drain3.feed(bad + f2)
        assertEquals(1, out3.size)
        assertEquals(SppFrameType.ACK, out3[0].type)

        // 非法类型 > 3 被跳过
        val invalidType = bytes(0xA5, 0xA5, 0x07, 0x00, 0x00, 0x00, 0x00, 0x00) + f2
        val out4 = SppFrameDrain().feed(invalidType)
        assertEquals(1, out4.size)
        assertEquals(SppFrameType.ACK, out4[0].type)
    }

    @Test
    fun nackResendSeqs() {
        assertEquals(listOf(1, 2), MiBandSppV2.resendSeqs(3, 1))
        assertEquals(listOf(250, 251, 252, 253, 254, 255, 0), MiBandSppV2.resendSeqs(1, 250))
        assertEquals(emptyList<Int>(), MiBandSppV2.resendSeqs(5, 5))
        assertEquals(emptyList<Int>(), MiBandSppV2.resendSeqs(0, 100))
        assertEquals((0 until 32).toList(), MiBandSppV2.resendSeqs(32, 0))
        assertEquals(emptyList<Int>(), MiBandSppV2.resendSeqs(33, 0))
    }

    private fun nonceCommand(phoneNonce: ByteArray): ByteArray {
        val verify = PbWriter().bytes(1, phoneNonce)
        val account = PbWriter().message(30, verify)
        return PbWriter().varint(1, 1).varint(2, 26).message(3, account).toByteArray()
    }

    private fun confirmCommand(keys: SessionKeys, phoneNonce: ByteArray, watchNonce: ByteArray, deviceName: String): ByteArray {
        val companion = PbWriter()
            .varint(1, 1)
            .string(3, deviceName)
            .varint(4, 0xFFFFFFFFL)
        val nonce = keys.encryptionNonce + ByteArray(8)
        val proof = MiBandCrypto.hmacSha256(keys.encryptionKey, phoneNonce + watchNonce)
        val encrypted = MiBandCrypto.aesCcmEncrypt(keys.encryptionKey, nonce, companion.toByteArray(), 4)
        val confirm = PbWriter().bytes(1, proof).bytes(2, encrypted)
        val account = PbWriter().message(32, confirm)
        return PbWriter().varint(1, 1).varint(2, 27).message(3, account).toByteArray()
    }

    @Test
    fun commandVectors() {
        assertEquals(
            "0801101a1a15f201120a10101112131415161718191a1b1c1d1e1f",
            toHex(nonceCommand(phone)),
        )
        assertEquals(
            "0801101b1a3e82023b0a207e6e4d786282c1af4441b2ed315da93c8ae2c820a72df584d62315d73913a9dc" +
                "1217806ca21561ee28be15582142ea0d5b694f411f82ce2739",
            toHex(confirmCommand(sessionKeys(), phone, watch, "BandProbe")),
        )
        assertEquals("08021001", toHex(PbWriter().varint(1, 2).varint(2, 1).toByteArray()))
        assertEquals("0808102d", toHex(PbWriter().varint(1, 8).varint(2, 45).toByteArray()))
        assertEquals("0808102e", toHex(PbWriter().varint(1, 8).varint(2, 46).toByteArray()))
        val today = PbWriter().varint(1, 8).varint(2, 1)
            .message(10, PbWriter().message(5, PbWriter().varint(1, 0))).toByteArray()
        assertEquals("0808100152042a020800", toHex(today))
        assertEquals("08081002", toHex(PbWriter().varint(1, 8).varint(2, 2).toByteArray()))
        val id = hex("00f15365040001")
        val fetch = PbWriter().varint(1, 8).varint(2, 3).message(10, PbWriter().bytes(2, id)).toByteArray()
        assertEquals("080810035209120700f15365040001", toHex(fetch))
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    // ------------------------------------------------------------------
    // BLE V1 向量
    // ------------------------------------------------------------------

    private fun u16(value: Int) = bytes(value and 0xFF, (value ushr 8) and 0xFF)

    private fun concat(vararg parts: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        for (p in parts) out.write(p)
        return out.toByteArray()
    }

    private fun v1Plain(text: String): ByteArray = concat(bytes(0, 0, 2, 2), hex(text))

    private fun v1Encrypted(ctr: Int, body: ByteArray): ByteArray =
        concat(bytes(0, 0, 2, 1), u16(ctr), body)

    private fun messageBytes(events: List<MiV1Event>): List<String> =
        events.filterIsInstance<MiV1Event.Message>().map { toHex(it.body) }

    @Test
    fun v1NonceVector() {
        assertEquals(
            "01020304000000000d0c0b0a",
            toHex(MiV1Cipher.nonce(bytes(1, 2, 3, 4), 0x0A0B0C0D)),
        )
    }

    @Test
    fun v1PlainQueue() {
        val ch = MiV1Channel(244)
        val nonceCmd = hex("0801101a1a15f201120a10101112131415161718191a1b1c1d1e1f")
        val batteryCmd = hex("08021001")
        val out1 = ch.send(nonceCmd)
        assertEquals(
            listOf("000002020801101a1a15f201120a10101112131415161718191a1b1c1d1e1f"),
            out1.writes.map { toHex(it) },
        )
        val out2 = ch.send(batteryCmd)
        assertTrue(out2.writes.isEmpty())
        val out3 = ch.receive(hex("00000300"))
        assertEquals(listOf("0000020208021001"), out3.writes.map { toHex(it) })
        assertEquals(listOf<MiV1Event>(MiV1Event.Acknowledged(true)), out3.events)
    }

    @Test
    fun v1EncryptedSingle() {
        val keys = sessionKeys()
        val ch = MiV1Channel(244)
        ch.cipher = MiV1Cipher(keys)
        ch.authenticated()
        val batteryCmd = hex("08021001")
        val out1 = ch.send(batteryCmd)
        assertEquals(listOf("000002010100b829652961312f1b"), out1.writes.map { toHex(it) })
        val outAck = ch.receive(hex("00000300"))
        assertTrue(outAck.writes.isEmpty())
        assertEquals(listOf<MiV1Event>(MiV1Event.Acknowledged(true)), outAck.events)
        val out2 = ch.send(batteryCmd)
        assertEquals(listOf("0000020102001662ba83a016b80e"), out2.writes.map { toHex(it) })
    }

    @Test
    fun v1EncryptedChunked() {
        val keys = sessionKeys()
        val ch = MiV1Channel(20)
        ch.cipher = MiV1Cipher(keys)
        ch.authenticated()
        val big = ByteArray(40) { it.toByte() }
        val out1 = ch.send(big)
        assertEquals(listOf("000000010300"), out1.writes.map { toHex(it) })
        val outReady = ch.receive(hex("00000101"))
        assertEquals(
            listOf(
                "01000100b02a772bfbeefd68193947db0a33826e",
                "020067b8bac66c1b6a478e1c373e3e4a9bd81c62",
                "03000adfb197ef5b53eb6b35",
            ),
            outReady.writes.map { toHex(it) },
        )
        val outResend = ch.receive(hex("000001050200"))
        assertEquals(listOf("020067b8bac66c1b6a478e1c373e3e4a9bd81c62"), outResend.writes.map { toHex(it) })
        val outDone = ch.receive(hex("00000100"))
        assertTrue(outDone.writes.isEmpty())
        assertEquals(listOf<MiV1Event>(MiV1Event.Acknowledged(true)), outDone.events)
    }

    @Test
    fun v1PlainChunkedAndRefused() {
        val ch = MiV1Channel(20)
        val plain30 = ByteArray(30) { (it + 0x80).toByte() }
        val out1 = ch.send(plain30)
        assertEquals(listOf("000000000200"), out1.writes.map { toHex(it) })
        val outReady = ch.receive(hex("00000101"))
        assertEquals(
            listOf(
                "0100808182838485868788898a8b8c8d8e8f9091",
                "020092939495969798999a9b9c9d",
            ),
            outReady.writes.map { toHex(it) },
        )
        val outRefused = ch.receive(hex("00000102"))
        assertTrue(outRefused.writes.isEmpty())
        assertEquals(listOf<MiV1Event>(MiV1Event.Acknowledged(false)), outRefused.events)
    }

    @Test
    fun v1IncomingSingle() {
        val keys = sessionKeys()
        val ch = MiV1Channel(20)
        ch.cipher = MiV1Cipher(keys)
        val outPlain = ch.receive(v1Plain("77617463682073617973206869"))
        assertEquals(listOf("00000300"), outPlain.writes.map { toHex(it) })
        assertEquals(listOf("77617463682073617973206869"), messageBytes(outPlain.events))

        val outEnc = ch.receive(hex("000002018a9bbedfd6e561eae3c3e501164ac97b59"))
        assertEquals(listOf("00000300"), outEnc.writes.map { toHex(it) })
        assertEquals(listOf("77617463682073617973206869"), messageBytes(outEnc.events))

        val outBad = ch.receive(hex("000002015a5a5a5a5a5a5a5a"))
        assertEquals(listOf("00000300"), outBad.writes.map { toHex(it) })
        assertEquals(listOf<MiV1Event>(MiV1Event.Undecryptable(8)), outBad.events)
    }

    @Test
    fun v1IncomingChunked() {
        val keys = sessionKeys()
        val ch = MiV1Channel(20)
        ch.cipher = MiV1Cipher(keys)
        val inBigHex = "fffefdfcfbfaf9f8f7f6f5f4f3f2f1f0efeeedecebeae9e8e7e6e5e4e3e2e1e0dfdedddcdbdad9d8d7"
        val outStart = ch.receive(hex("000000010300"))
        assertEquals(listOf("00000101"), outStart.writes.map { toHex(it) })
        assertTrue(ch.isReceiving)
        val outS2 = ch.receive(hex("02004f9b9c5d438e9ffc8a9bf327522ca3990d52"))
        assertTrue(outS2.writes.isEmpty())
        val outMissing = ch.requestMissing()
        assertEquals(listOf("0000010501000300"), outMissing.writes.map { toHex(it) })
        val outS1 = ch.receive(hex("010002043740453feb736d46309d8c0910019de0"))
        assertTrue(outS1.writes.isEmpty())
        assertTrue(ch.isReceiving)
        val outS3 = ch.receive(hex("030033945bf416c57b4680"))
        assertEquals(listOf("00000100"), outS3.writes.map { toHex(it) })
        assertEquals(listOf(inBigHex), messageBytes(outS3.events))
        assertFalse(ch.isReceiving)
        assertTrue(ch.requestMissing().writes.isEmpty())
    }

    @Test
    fun v1AuthResetQueueAndCounter() {
        val keys = sessionKeys()
        val ch = MiV1Channel(244)
        ch.cipher = MiV1Cipher(keys)
        val nonceCmd = hex("0801101a1a15f201120a10101112131415161718191a1b1c1d1e1f")
        val outPlain = ch.send(nonceCmd)
        assertTrue(toHex(outPlain.writes[0]).startsWith("00000202"))
        ch.authenticated()
        val outEnc = ch.send(hex("08021001"))
        assertEquals("000002010100b829652961312f1b", toHex(outEnc.writes[0]))

        // 在途时入队的消息在 ACK 后按 counter 递增发出
        val ch2 = MiV1Channel(244)
        ch2.cipher = MiV1Cipher(keys)
        ch2.authenticated()
        ch2.send(hex("08021001"))
        val queued = ch2.send(hex("0808102d"))
        assertTrue(queued.writes.isEmpty())
        val ack = ch2.receive(hex("00000300"))
        assertEquals(1, ack.writes.size)
        assertTrue(toHex(ack.writes[0]).startsWith("000002010200"))
        val body = ack.writes[0].copyOfRange(6, ack.writes[0].size)
        assertArrayEquals(
            hex("0808102d"),
            MiBandCrypto.aesCcmDecrypt(keys.encryptionKey, MiV1Cipher.nonce(keys.encryptionNonce, 2), body, 4),
        )
    }

    @Test
    fun v1UnexpectedInputs() {
        val ch = MiV1Channel(20)
        val short = ch.receive(byteArrayOf(1, 2))
        assertEquals(1, short.events.filterIsInstance<MiV1Event.Unexpected>().size)
        val ctrl = ch.receive(hex("00000300"))
        assertEquals(1, ctrl.events.filterIsInstance<MiV1Event.Unexpected>().size)
        val slice = ch.receive(hex("0100aa"))
        assertEquals(1, slice.events.filterIsInstance<MiV1Event.Unexpected>().size)
        assertNotNull(short.events.firstOrNull())
    }
}
