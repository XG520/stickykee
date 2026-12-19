package cn.stickykee.nativeapp.band.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import android.os.Build
import java.io.ByteArrayOutputStream
import java.util.Locale

private fun ByteArray.hx(): String = this.toHex()

private fun hx(s: String): ByteArray = hexToBytes(s)

private fun bts(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

private fun join(vararg parts: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    for (p in parts) out.write(p)
    return out.toByteArray()
}

private fun u32le(v: Long): ByteArray = bts(
    (v and 0xFF).toInt(), ((v ushr 8) and 0xFF).toInt(),
    ((v ushr 16) and 0xFF).toInt(), ((v ushr 24) and 0xFF).toInt(),
)

class MiBandSessionTest {

    private class FakeTransport(
        override val kind: BandChannelKind,
        override var maxWriteSize: Int = 244,
    ) : BandRawTransport {
        val sent = ArrayList<Pair<ByteArray, BandV1Channel>>()

        override fun sendBytes(data: ByteArray, channel: BandV1Channel) {
            sent.add(data.copyOf() to channel)
        }

        fun clear() = sent.clear()

        fun hexes(): List<String> = sent.map { it.first.hx() }
    }

    private class RecordingListener : MiBandSession.Listener {
        val logs = ArrayList<String>()
        val authResults = ArrayList<Pair<Boolean, String>>()
        val batteries = ArrayList<BandBattery>()
        val devices = ArrayList<BandDeviceInfo>()
        val live = ArrayList<BandLiveStats>()
        val activity = ArrayList<BandActivityData>()

        override fun onLog(line: String) {
            logs.add(line)
        }

        override fun onAuthResult(ok: Boolean, message: String) {
            authResults.add(ok to message)
        }

        override fun onBattery(battery: BandBattery) {
            batteries.add(battery)
        }

        override fun onDeviceInfo(info: BandDeviceInfo) {
            devices.add(info)
        }

        override fun onLiveStats(stats: BandLiveStats) {
            live.add(stats)
        }

        override fun onActivityData(data: BandActivityData) {
            activity.add(data)
        }

        override fun onDeviceState(state: BandDeviceState) {}

        override fun onWatchfaces(watchfaces: List<BandWatchface>) {}

        override fun onWorkoutTypes(types: List<BandWorkoutType>) {}

        override fun onWorkoutStatus(status: BandWorkoutStatus) {}

        override fun onWatchfaceInstallProgress(percent: Int) {}

        override fun onWatchfaceInstallFinished(success: Boolean, message: String) {}

        override fun onFindPhone(start: Boolean) {}
    }

    private class AuthFixture(
        val session: MiBandSession,
        val transport: FakeTransport,
        val listener: RecordingListener,
        val authKey: ByteArray,
        val phoneNonce: ByteArray,
        val watchNonce: ByteArray,
        val keys: SessionKeys,
    )

    private fun buildConfirmCommand(
        keys: SessionKeys,
        phone: ByteArray,
        watch: ByteArray,
        deviceName: String,
        deviceType: Int,
    ): ByteArray {
        val region = Locale.getDefault().language.take(2).uppercase(Locale.ROOT)
        val companion = PbWriter()
            .varint(1, 0)
            .float(2, Build.VERSION.SDK_INT.toFloat())
            .string(3, deviceName)
            .varint(4, 224)
            .string(5, region)
        val nonce = keys.encryptionNonce + ByteArray(8)
        val proof = MiBandCrypto.hmacSha256(keys.encryptionKey, phone + watch)
        val encrypted = MiBandCrypto.aesCcmEncrypt(keys.encryptionKey, nonce, companion.toByteArray(), 4)
        val confirm = PbWriter().bytes(1, proof).bytes(2, encrypted)
        val account = PbWriter().message(32, confirm)
        return PbWriter().varint(1, 1).varint(2, 27).message(3, account).toByteArray()
    }

    private fun extractV2Frame(bytes: ByteArray): SppFrame =
        SppFrameDrain().feed(bytes).single()

    private fun v2DataFrame(seq: Int, channel: Int, opcode: Int, body: ByteArray): ByteArray =
        encodeFrame(SppFrameType.DATA, seq, join(bts(channel, opcode), body))

    private fun singleData(bytes: ByteArray): Triple<Int, ByteArray, ByteArray> {
        val f = extractV2Frame(bytes)
        assertEquals(SppFrameType.DATA, f.type)
        return Triple(f.payload[0].toInt() and 0x0F, f.payload.copyOfRange(1, 2), f.payload.copyOfRange(2, f.payload.size))
    }

    private fun v2AuthStart(authKey: ByteArray = ByteArray(16) { it.toByte() }): AuthFixture {
        val transport = FakeTransport(BandChannelKind.V2)
        val listener = RecordingListener()
        val session = MiBandSession(authKey, transport, listener)
        session.start()
        assertEquals(
            listOf("a5a5020016001d4d0101030001000002020000fc03020020000402001027"),
            transport.hexes(),
        )
        transport.clear()

        // SessionConfig 响应（opcode 2）
        val response = MiBandSppV2.START_SESSION_REQUEST.copyOf().also { it[0] = 2 }
        session.onBytes(encodeFrame(SppFrameType.SESSION_CONFIG, 0, response))
        assertEquals(1, transport.sent.size)
        val (channel, _, nonceBody) = singleData(transport.sent[0].first)
        assertEquals(1, channel)
        val nonceCmd = PbReader.parse(nonceBody)!!
        assertEquals(1L, nonceCmd.varint(1))
        assertEquals(26L, nonceCmd.varint(2))
        val phone = nonceCmd.message(3)!!.message(30)!!.bytes(1)!!
        assertEquals(16, phone.size)
        transport.clear()

        val watch = ByteArray(16) { (it + 32).toByte() }
        val okm = MiBandCrypto.hkdfSha256(authKey, phone + watch, "miwear-auth".toByteArray(), 64)
        val keys = SessionKeys(
            decryptionKey = okm.copyOfRange(0, 16),
            encryptionKey = okm.copyOfRange(16, 32),
            decryptionNonce = okm.copyOfRange(32, 36),
            encryptionNonce = okm.copyOfRange(36, 40),
        )
        val watchHmac = MiBandCrypto.hmacSha256(keys.decryptionKey, watch + phone)
        val reply = PbWriter().varint(1, 1).varint(2, 26)
            .message(3, PbWriter().message(31, PbWriter().bytes(1, watch).bytes(2, watchHmac)))
            .toByteArray()
        val replyFrame = v2DataFrame(1, 1, 1, reply)

        // 粘包/拆包：前半段不产生帧
        session.onBytes(replyFrame.copyOfRange(0, 5))
        assertTrue(transport.sent.isEmpty())
        session.onBytes(replyFrame.copyOfRange(5, replyFrame.size))

        // 先回 ACK（seq 1），再发 confirm（DATA seq 1）
        assertEquals(2, transport.sent.size)
        val ack = extractV2Frame(transport.sent[0].first)
        assertEquals(SppFrameType.ACK, ack.type)
        assertEquals(1, ack.seq)
        val (confirmChannel, _, confirmBody) = singleData(transport.sent[1].first)
        assertEquals(1, confirmChannel)
        assertEquals(1, extractV2Frame(transport.sent[1].first).seq)
        assertEquals(1, transport.sent[1].first[9].toInt()) // payload[1] = PLAIN
        assertArrayEquals(
            buildConfirmCommand(keys, phone, watch, "StickyKee", 0),
            confirmBody,
        )
        transport.clear()

        // 手环确认
        val confirmReply = v2DataFrame(2, 1, 1, PbWriter().varint(1, 1).varint(2, 27).toByteArray())
        session.onBytes(confirmReply)
        assertEquals(listOf(true to "authenticated"), listener.authResults)
        assertEquals(2, transport.sent.size) // ACK + 认证后自动下发的时钟命令
        val confirmAck = extractV2Frame(transport.sent[0].first)
        assertEquals(SppFrameType.ACK, confirmAck.type)
        assertEquals(2, confirmAck.seq)
        transport.clear()

        return AuthFixture(session, transport, listener, authKey, phone, watch, keys)
    }

    @Test
    fun v2AuthStateMachine() {
        val a = v2AuthStart()
        assertTrue(a.listener.logs.any { it.contains("SessionConfig response") })
        // 第二个 SessionConfig 不应重新开始 auth
        a.session.onBytes(encodeFrame(SppFrameType.SESSION_CONFIG, 0, MiBandSppV2.START_SESSION_REQUEST))
        assertTrue(a.transport.sent.isEmpty())
    }

    @Test
    fun v2AuthFailureOnWrongWatchHmac() {
        val authKey = ByteArray(16) { it.toByte() }
        val transport = FakeTransport(BandChannelKind.V2)
        val listener = RecordingListener()
        val session = MiBandSession(authKey, transport, listener)
        session.start()
        transport.clear()
        session.onBytes(encodeFrame(SppFrameType.SESSION_CONFIG, 0, MiBandSppV2.START_SESSION_REQUEST))
        val nonceBody = singleData(transport.sent[0].first).third
        val phone = PbReader.parse(nonceBody)!!.message(3)!!.message(30)!!.bytes(1)!!
        transport.clear()
        val watch = ByteArray(16) { (it + 32).toByte() }
        val badHmac = ByteArray(32) { 0x11 }
        val reply = PbWriter().varint(1, 1).varint(2, 26)
            .message(3, PbWriter().message(31, PbWriter().bytes(1, watch).bytes(2, badHmac)))
            .toByteArray()
        session.onBytes(v2DataFrame(1, 1, 1, reply))
        // 只有 ACK，没有 confirm
        assertEquals(1, transport.sent.size)
        assertEquals(SppFrameType.ACK, extractV2Frame(transport.sent[0].first).type)
        assertEquals(1, listener.authResults.size)
        assertFalse(listener.authResults[0].first)
        assertEquals("auth key mismatch", listener.authResults[0].second)

        // 缺失 verify 也同样失败
        val transport2 = FakeTransport(BandChannelKind.V2)
        val listener2 = RecordingListener()
        val session2 = MiBandSession(authKey, transport2, listener2)
        session2.start()
        transport2.clear()
        session2.onBytes(encodeFrame(SppFrameType.SESSION_CONFIG, 0, MiBandSppV2.START_SESSION_REQUEST))
        transport2.clear()
        session2.onBytes(v2DataFrame(1, 1, 1, PbWriter().varint(1, 1).varint(2, 26).toByteArray()))
        assertEquals(1, transport2.sent.size)
        assertEquals(1, listener2.authResults.size)
        assertFalse(listener2.authResults[0].first)
        assertTrue(phone.isNotEmpty())
    }

    @Test
    fun v2BatteryDeviceInfoAndLiveStats() {
        val a = v2AuthStart()
        val encKey = a.keys.encryptionKey
        val decKey = a.keys.decryptionKey

        a.session.requestBattery()
        assertEquals(1, a.transport.sent.size)
        val batteryFrame = extractV2Frame(a.transport.sent[0].first)
        assertEquals(3, batteryFrame.seq)
        assertEquals(2, batteryFrame.payload[1].toInt())
        assertEquals(
            "08021001",
            MiBandCrypto.aesCtrCrypt(encKey, encKey, batteryFrame.payload.copyOfRange(2, batteryFrame.payload.size)).hx(),
        )
        a.transport.clear()

        // battery 回复：(2,1) system.power.battery{level=78, state=1}
        val batteryPb = PbWriter().varint(1, 2).varint(2, 1)
            .message(4, PbWriter().message(2, PbWriter().message(1, PbWriter().varint(1, 78).varint(2, 1))))
            .toByteArray()
        a.session.onBytes(v2DataFrame(3, 1, 2, MiBandCrypto.aesCtrCrypt(decKey, decKey, batteryPb)))
        assertEquals(1, a.transport.sent.size)
        val batteryAck = extractV2Frame(a.transport.sent[0].first)
        assertEquals(SppFrameType.ACK, batteryAck.type)
        assertEquals(3, batteryAck.seq)
        assertEquals(listOf(BandBattery(78, true)), a.listener.batteries)
        a.transport.clear()

        // 充电状态缺失 -> charging = null
        val batteryPb2 = PbWriter().varint(1, 2).varint(2, 1)
            .message(4, PbWriter().message(2, PbWriter().message(1, PbWriter().varint(1, 20))))
            .toByteArray()
        a.session.onBytes(v2DataFrame(4, 1, 2, MiBandCrypto.aesCtrCrypt(decKey, decKey, batteryPb2)))
        assertEquals(BandBattery(20, null), a.listener.batteries.last())
        a.transport.clear()

        // device info (2,2)
        a.session.requestDeviceInfo()
        val infoFrame = extractV2Frame(a.transport.sent[0].first)
        assertEquals(4, infoFrame.seq)
        a.transport.clear()
        val infoPb = PbWriter().varint(1, 2).varint(2, 2)
            .message(
                4,
                PbWriter().message(
                    3,
                    PbWriter().bytes(1, "SN123".toByteArray())
                        .bytes(2, "1.2.3".toByteArray())
                        .bytes(4, "Mi Band 9".toByteArray()),
                ),
            )
            .toByteArray()
        a.session.onBytes(v2DataFrame(5, 1, 2, MiBandCrypto.aesCtrCrypt(decKey, decKey, infoPb)))
        assertEquals(
            listOf(BandDeviceInfo(serialNumber = "SN123", firmware = "1.2.3", model = "Mi Band 9")),
            a.listener.devices,
        )
        a.transport.clear()

        // live stats (8,47)
        a.session.startRealtimeStats()
        val liveFrame = extractV2Frame(a.transport.sent[0].first)
        assertEquals(5, liveFrame.seq)
        assertEquals(
            "0808102d",
            MiBandCrypto.aesCtrCrypt(encKey, encKey, liveFrame.payload.copyOfRange(2, liveFrame.payload.size)).hx(),
        )
        a.transport.clear()
        val livePb = PbWriter().varint(1, 8).varint(2, 47)
            .message(
                10,
                PbWriter().message(
                    39,
                    PbWriter().varint(1, 1234).varint(2, 56).varint(4, 88).varint(6, 5),
                ),
            )
            .toByteArray()
        a.session.onBytes(v2DataFrame(6, 1, 2, MiBandCrypto.aesCtrCrypt(decKey, decKey, livePb)))
        assertEquals(listOf(BandLiveStats(steps = 1234, calories = 56, heartRate = 88, standingHours = 5)), a.listener.live)

        // NACK：next=6，nack=1 -> 重发 seq 1..5
        a.transport.clear()
        a.session.onBytes(encodeFrame(SppFrameType.NACK, 1, ByteArray(0)))
        assertEquals(5, a.transport.sent.size)
        assertEquals(listOf(1, 2, 3, 4, 5), a.transport.sent.map { extractV2Frame(it.first).seq })

        // NACK 窗口外忽略
        a.transport.clear()
        a.session.onBytes(encodeFrame(SppFrameType.NACK, 6, ByteArray(0)))
        assertTrue(a.transport.sent.isEmpty())
    }

    @Test
    fun v2RequestsAreQueuedUntilAuthenticated() {
        val authKey = ByteArray(16) { (it + 5).toByte() }
        val transport = FakeTransport(BandChannelKind.V2)
        val listener = RecordingListener()
        val session = MiBandSession(authKey, transport, listener)

        // 未 start 时请求不抛异常，也不发送
        session.requestBattery()
        session.requestDeviceInfo()
        session.stopRealtimeStats()
        assertTrue(transport.sent.isEmpty())

        session.start()
        transport.clear()
        // SessionConfig 前 queued 命令不发送
        assertTrue(transport.sent.isEmpty())
        session.onBytes(encodeFrame(SppFrameType.SESSION_CONFIG, 0, MiBandSppV2.START_SESSION_REQUEST))
        assertEquals(1, transport.sent.size) // 只有 nonce
        val nonceBody = singleData(transport.sent[0].first).third
        val phone = PbReader.parse(nonceBody)!!.message(3)!!.message(30)!!.bytes(1)!!
        transport.clear()

        val watch = ByteArray(16) { (it + 9).toByte() }
        val okm = MiBandCrypto.hkdfSha256(authKey, phone + watch, "miwear-auth".toByteArray(), 64)
        val keys = SessionKeys(
            okm.copyOfRange(0, 16), okm.copyOfRange(16, 32), okm.copyOfRange(32, 36), okm.copyOfRange(36, 40),
        )
        val watchHmac = MiBandCrypto.hmacSha256(keys.decryptionKey, watch + phone)
        val reply = PbWriter().varint(1, 1).varint(2, 26)
            .message(3, PbWriter().message(31, PbWriter().bytes(1, watch).bytes(2, watchHmac)))
            .toByteArray()
        session.onBytes(v2DataFrame(1, 1, 1, reply))
        // ACK + confirm
        assertEquals(2, transport.sent.size)
        transport.clear()

        session.onBytes(v2DataFrame(2, 1, 1, PbWriter().varint(1, 1).varint(2, 27).toByteArray()))
        // ACK + 认证后时钟命令 + 3 条排队的加密命令（pending seq 2,3,4）
        assertEquals(5, transport.sent.size)
        assertEquals(SppFrameType.ACK, extractV2Frame(transport.sent[0].first).type)
        val expected = listOf("08021001", "08021002", "0808102e")
        for (i in 0 until 3) {
            val f = extractV2Frame(transport.sent[i + 2].first)
            assertEquals(SppFrameType.DATA, f.type)
            assertEquals(3 + i, f.seq)
            assertEquals(2, f.payload[1].toInt())
            assertEquals(
                expected[i],
                MiBandCrypto.aesCtrCrypt(keys.encryptionKey, keys.encryptionKey, f.payload.copyOfRange(2, f.payload.size)).hx(),
            )
        }
    }

    private fun makeActivityFile(id7: ByteArray, pad: Int, body: ByteArray): ByteArray {
        val head = join(id7, bts(pad), body)
        return join(head, u32le(MiBandCrypto.crc32(head)))
    }

    private fun idBytes(ts: Long, version: Int, subtype: Int): ByteArray =
        MiBandActivity.encodeFileId(ActivityFileId(ByteArray(0), ts, 0, version, 0, subtype, 0))

    private fun activityChunk(file: ByteArray, total: Int, num: Int, slice: ByteArray): ByteArray =
        join(bts(total and 0xFF, (total ushr 8) and 0xFF, num and 0xFF, (num ushr 8) and 0xFF), slice)

    @Test
    fun v2ActivitySync() {
        val a = v2AuthStart()
        val encKey = a.keys.encryptionKey
        val decKey = a.keys.decryptionKey

        // 两个 manual samples v2 文件：A ts=1000（含 HR 80），B ts=2000（含 HR 90）
        val idA = idBytes(1000, 2, 6)
        val fileA = makeActivityFile(idA, 0, join(u32le(1700000000), bts(0x11, 80)))
        val idB = idBytes(2000, 2, 6)
        val fileB = makeActivityFile(idB, 0, join(u32le(1700000100), bts(0x11, 90)))

        a.session.syncActivity()
        assertEquals(1, a.transport.sent.size)
        val todayFrame = extractV2Frame(a.transport.sent[0].first)
        assertEquals(3, todayFrame.seq) // nonce=0, confirm=1, clock=2
        assertEquals(
            "0808100152042a020800",
            MiBandCrypto.aesCtrCrypt(encKey, encKey, todayFrame.payload.copyOfRange(2, todayFrame.payload.size)).hx(),
        )
        a.transport.clear()

        // 今天列表 -> 请求昨天列表
        val todayReply = PbWriter().varint(1, 8).varint(2, 1)
            .message(10, PbWriter().bytes(2, idA)).toByteArray()
        a.session.onBytes(v2DataFrame(3, 1, 2, MiBandCrypto.aesCtrCrypt(decKey, decKey, todayReply)))
        assertEquals(2, a.transport.sent.size)
        val pastFrame = extractV2Frame(a.transport.sent[1].first)
        assertEquals(4, pastFrame.seq)
        assertEquals(
            "08081002",
            MiBandCrypto.aesCtrCrypt(encKey, encKey, pastFrame.payload.copyOfRange(2, pastFrame.payload.size)).hx(),
        )
        a.transport.clear()

        // 昨天列表 -> 按时间顺序先拉取 A
        val pastReply = PbWriter().varint(1, 8).varint(2, 2)
            .message(10, PbWriter().bytes(2, idB)).toByteArray()
        a.session.onBytes(v2DataFrame(4, 1, 2, MiBandCrypto.aesCtrCrypt(decKey, decKey, pastReply)))
        assertEquals(2, a.transport.sent.size)
        val fetchA = extractV2Frame(a.transport.sent[1].first)
        assertEquals(5, fetchA.seq)
        assertEquals(
            "0808100352091207" + idA.hx(),
            MiBandCrypto.aesCtrCrypt(encKey, encKey, fetchA.payload.copyOfRange(2, fetchA.payload.size)).hx(),
        )
        a.transport.clear()

        // A 分两片送达（channel 5，加密）
        val half = fileA.size / 2
        val part1 = activityChunk(fileA, 2, 1, fileA.copyOfRange(0, half))
        val part2 = activityChunk(fileA, 2, 2, fileA.copyOfRange(half, fileA.size))
        a.session.onBytes(v2DataFrame(5, 5, 2, MiBandCrypto.aesCtrCrypt(decKey, decKey, part1)))
        assertEquals(1, a.transport.sent.size) // 仅 ACK
        assertEquals(SppFrameType.ACK, extractV2Frame(a.transport.sent[0].first).type)
        assertEquals(5, extractV2Frame(a.transport.sent[0].first).seq)
        a.transport.clear()

        a.session.onBytes(v2DataFrame(6, 5, 2, MiBandCrypto.aesCtrCrypt(decKey, decKey, part2)))
        // ACK seq 6 + 拉取 B（seq 5）
        assertEquals(2, a.transport.sent.size)
        assertEquals(6, extractV2Frame(a.transport.sent[0].first).seq)
        val fetchB = extractV2Frame(a.transport.sent[1].first)
        assertEquals(6, fetchB.seq)
        assertEquals(
            "0808100352091207" + idB.hx(),
            MiBandCrypto.aesCtrCrypt(encKey, encKey, fetchB.payload.copyOfRange(2, fetchB.payload.size)).hx(),
        )
        a.transport.clear()

        // B 单片送达 -> 仅 ACK，完成回调
        val single = activityChunk(fileB, 1, 1, fileB)
        a.session.onBytes(v2DataFrame(7, 5, 2, MiBandCrypto.aesCtrCrypt(decKey, decKey, single)))
        assertEquals(1, a.transport.sent.size)
        assertEquals(SppFrameType.ACK, extractV2Frame(a.transport.sent[0].first).type)
        assertEquals(1, a.listener.activity.size)
        val data = a.listener.activity[0]
        assertTrue(data.daily.isEmpty())
        assertTrue(data.sleep.isEmpty())
        assertEquals(listOf(1700000000L to 80, 1700000100L to 90), data.manualHeartRates)

        // 完成时发出的唯一帧是 SPP ACK，没有发出任何 activity ACK（(8,5)）命令
        assertTrue(a.transport.sent.all { extractV2Frame(it.first).type == SppFrameType.ACK })
        a.transport.clear()

        // 不在同步中收到的 channel 5 包被忽略
        a.session.onBytes(v2DataFrame(8, 5, 2, MiBandCrypto.aesCtrCrypt(decKey, decKey, single)))
        assertEquals(1, a.transport.sent.size)
        assertEquals(1, a.listener.activity.size)
    }

    @Test
    fun v1HandshakeAndCommands() {
        val authKey = ByteArray(16) { (it + 1).toByte() }
        val transport = FakeTransport(BandChannelKind.V1, 244)
        val listener = RecordingListener()
        val session = MiBandSession(authKey, transport, listener)
        session.start()

        // step 1: 未加密单写，发到 CMD_WRITE
        assertEquals(1, transport.sent.size)
        assertEquals(BandV1Channel.CMD_WRITE, transport.sent[0].second)
        val w0 = transport.sent[0].first
        assertEquals("00000202", w0.copyOfRange(0, 4).hx())
        val nonceCmd = PbReader.parse(w0.copyOfRange(4, w0.size))!!
        assertEquals(1L, nonceCmd.varint(1))
        assertEquals(26L, nonceCmd.varint(2))
        val phone = nonceCmd.message(3)!!.message(30)!!.bytes(1)!!
        transport.clear()
        // 手环 ACK 了 nonce 单写（0052 上）
        session.onBytes(hx("00000300"), BandV1Channel.CMD_WRITE)
        assertTrue(transport.sent.isEmpty())

        val watch = ByteArray(16) { (it + 32).toByte() }
        val okm = MiBandCrypto.hkdfSha256(authKey, phone + watch, "miwear-auth".toByteArray(), 64)
        val keys = SessionKeys(
            okm.copyOfRange(0, 16), okm.copyOfRange(16, 32), okm.copyOfRange(32, 36), okm.copyOfRange(36, 40),
        )
        val watchHmac = MiBandCrypto.hmacSha256(keys.decryptionKey, watch + phone)
        val reply = PbWriter().varint(1, 1).varint(2, 26)
            .message(3, PbWriter().message(31, PbWriter().bytes(1, watch).bytes(2, watchHmac)))
            .toByteArray()

        // step 2: 认证回复从 CMD_READ 到达：ACK 写回 CMD_READ，confirm 写 CMD_WRITE
        session.onBytes(join(bts(0, 0, 2, 2), reply), BandV1Channel.CMD_READ)
        assertEquals(2, transport.sent.size)
        assertEquals(BandV1Channel.CMD_READ, transport.sent[0].second)
        assertEquals("00000300", transport.sent[0].first.hx())
        assertEquals(BandV1Channel.CMD_WRITE, transport.sent[1].second)
        val w1 = transport.sent[1].first
        assertEquals("00000202", w1.copyOfRange(0, 4).hx())
        assertArrayEquals(
            buildConfirmCommand(keys, phone, watch, "StickyKee", 0),
            w1.copyOfRange(4, w1.size),
        )
        transport.clear()

        // 手环确认（CMD_READ）
        val confirmReply = PbWriter().varint(1, 1).varint(2, 27).toByteArray()
        session.onBytes(join(bts(0, 0, 2, 2), confirmReply), BandV1Channel.CMD_READ)
        assertEquals(listOf(true to "authenticated"), listener.authResults)
        assertEquals(2, transport.sent.size) // ACK + 认证后自动下发的时钟命令
        assertEquals(BandV1Channel.CMD_READ, transport.sent[0].second)
        assertEquals("00000300", transport.sent[0].first.hx())
        transport.clear()
        // 手环 ACK 了 confirm 单写
        session.onBytes(hx("00000300"), BandV1Channel.CMD_WRITE)

        // 认证后命令加密，单写带 counter（从 1 开始）
        session.requestBattery()
        assertEquals(1, transport.sent.size)
        assertEquals(BandV1Channel.CMD_WRITE, transport.sent[0].second)
        val w2 = transport.sent[0].first
        assertEquals("000002010200", w2.copyOfRange(0, 6).hx())
        assertEquals(
            "08021001",
            MiBandCrypto.aesCcmDecrypt(
                keys.encryptionKey,
                MiV1Cipher.nonce(keys.encryptionNonce, 2),
                w2.copyOfRange(6, w2.size),
                4,
            )!!.hx(),
        )
        transport.clear()

        // 在途时请求排队，不立即写
        session.requestDeviceInfo()
        session.stopRealtimeStats()
        assertTrue(transport.sent.isEmpty())

        // CMD_WRITE 上的 ACK 放行下一条（counter 3）
        session.onBytes(hx("00000300"), BandV1Channel.CMD_WRITE)
        assertEquals(1, transport.sent.size)
        assertEquals(BandV1Channel.CMD_WRITE, transport.sent[0].second)
        val w3 = transport.sent[0].first
        assertEquals("000002010300", w3.copyOfRange(0, 6).hx())
        assertEquals(
            "08021002",
            MiBandCrypto.aesCcmDecrypt(
                keys.encryptionKey,
                MiV1Cipher.nonce(keys.encryptionNonce, 3),
                w3.copyOfRange(6, w3.size),
                4,
            )!!.hx(),
        )
        transport.clear()

        // 再 ACK -> counter 4 的 stop realtime
        session.onBytes(hx("00000300"), BandV1Channel.CMD_WRITE)
        val w4 = transport.sent[0].first
        assertEquals("000002010400", w4.copyOfRange(0, 6).hx())
        assertEquals(
            "0808102e",
            MiBandCrypto.aesCcmDecrypt(
                keys.encryptionKey,
                MiV1Cipher.nonce(keys.encryptionNonce, 4),
                w4.copyOfRange(6, w4.size),
                4,
            )!!.hx(),
        )
        transport.clear()

        // 手环加密回复从 CMD_READ 到达（decryption nonce counter 恒为 0）
        val batteryPb = PbWriter().varint(1, 2).varint(2, 1)
            .message(4, PbWriter().message(2, PbWriter().message(1, PbWriter().varint(1, 55).varint(2, 0))))
            .toByteArray()
        val fromWatch = MiBandCrypto.aesCcmEncrypt(
            keys.decryptionKey,
            MiV1Cipher.nonce(keys.decryptionNonce, 0),
            batteryPb,
            4,
        )
        session.onBytes(join(bts(0, 0, 2, 1), fromWatch), BandV1Channel.CMD_READ)
        assertEquals(listOf(BandBattery(55, false)), listener.batteries)
        assertEquals(1, transport.sent.size)
        assertEquals(BandV1Channel.CMD_READ, transport.sent[0].second)
        assertEquals("00000300", transport.sent[0].first.hx())

        // ACTIVITY 通道上的 ACK 也写回 ACTIVITY
        transport.clear()
        session.onBytes(join(bts(0, 0, 2, 2), batteryPb), BandV1Channel.ACTIVITY)
        assertEquals(1, transport.sent.size)
        assertEquals(BandV1Channel.ACTIVITY, transport.sent[0].second)
        assertEquals("00000300", transport.sent[0].first.hx())
        assertEquals(1, listener.batteries.size)
    }

    @Test
    fun v1ChunkedTransportUsesMaxWriteSize() {
        val authKey = ByteArray(16) { (it + 1).toByte() }
        val transport = FakeTransport(BandChannelKind.V1, 20)
        val listener = RecordingListener()
        val session = MiBandSession(authKey, transport, listener)
        session.start()
        // nonce 命令 24 字节 > 20-6 -> 分片控制帧 000000000200（首片 ACK 前不发切片）
        assertEquals(1, transport.sent.size)
        assertEquals(BandV1Channel.CMD_WRITE, transport.sent[0].second)
        assertEquals("000000000200", transport.sent[0].first.hx())
        // READY 后下发两个切片
        transport.clear()
        session.onBytes(hx("00000101"), BandV1Channel.CMD_WRITE)
        assertEquals(2, transport.sent.size)
        assertTrue(transport.sent.all { it.first.size <= 20 })
        assertTrue(transport.sent[0].first.hx().startsWith("0100"))
        assertTrue(transport.sent[1].first.hx().startsWith("0200"))

        // 非法/短数据不会崩溃
        session.onBytes(hx("0102"), BandV1Channel.CMD_READ)
        session.onBytes(ByteArray(0))
        assertTrue(listener.logs.isNotEmpty())
    }

    @Test
    fun safeBeforeStartAndAfterClose() {
        val transport = FakeTransport(BandChannelKind.V2)
        val listener = RecordingListener()
        val session = MiBandSession(ByteArray(16), transport, listener)
        session.onBytes(ByteArray(4))
        session.requestBattery()
        session.requestDeviceInfo()
        session.startRealtimeStats()
        session.stopRealtimeStats()
        session.syncActivity()
        assertTrue(transport.sent.isEmpty())
        session.start()
        session.close()
        transport.clear()
        session.requestBattery()
        session.syncActivity()
        session.onBytes(encodeFrame(SppFrameType.DATA, 0, bts(1, 1, 8, 2, 16, 1)))
        assertTrue(transport.sent.isEmpty())
    }
}
