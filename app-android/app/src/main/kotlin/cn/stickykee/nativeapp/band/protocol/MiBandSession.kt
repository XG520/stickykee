// 协议逻辑参考自 https://github.com/cobanov/freeband (MIT License, Copyright (c) 2026 Mert Cobanov)，按其许可使用
package cn.stickykee.nativeapp.band.protocol

import java.security.SecureRandom

enum class BandChannelKind { V1, V2 }

/** BLE V1 的四个特征通道（0051/0052/0053/0055）。 */
enum class BandV1Channel { CMD_WRITE, CMD_READ, ACTIVITY, UPLOAD }

interface BandRawTransport {
    val kind: BandChannelKind

    /** 当前 BLE 单次可写字节数（默认 20，协商 MTU 后更新）。 */
    val maxWriteSize: Int

    /**
     * V2 忽略 channel，统一写 005F（协议层输出完整 SPP 帧字节流，由 BLE 层按 maxWriteSize 切块）；
     * V1 按 channel 写对应特征（CMD_WRITE=0052, CMD_READ=0051, ACTIVITY=0053, UPLOAD=0055）。
     * V1 每次调用对应一次 BLE 写，分片/单写判断由协议层按 maxWriteSize 处理。
     */
    fun sendBytes(data: ByteArray, channel: BandV1Channel = BandV1Channel.CMD_WRITE)
}

data class BandBattery(val level: Int, val charging: Boolean?)

data class BandDeviceInfo(val serialNumber: String, val firmware: String, val model: String)

data class BandLiveStats(val steps: Int, val calories: Int, val heartRate: Int, val standingHours: Int)

data class ActivityFileId(
    val raw: ByteArray,
    val timestampSec: Long,
    val tz15Min: Int,
    val version: Int,
    val type: Int,
    val subtype: Int,
    val detailType: Int,
) {
    val hex: String get() = raw.toHex()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ActivityFileId) return false
        return timestampSec == other.timestampSec &&
            tz15Min == other.tz15Min &&
            version == other.version &&
            type == other.type &&
            subtype == other.subtype &&
            detailType == other.detailType &&
            raw.contentEquals(other.raw)
    }

    override fun hashCode(): Int {
        var h = raw.contentHashCode()
        h = 31 * h + timestampSec.hashCode()
        h = 31 * h + tz15Min
        h = 31 * h + version
        h = 31 * h + type
        h = 31 * h + subtype
        h = 31 * h + detailType
        return h
    }
}

data class BandDailySummary(
    val dateEpochSec: Long?,
    val steps: Int?,
    val calories: Int?,
    val distanceMeters: Int?,
    val hrResting: Int?,
    val hrMax: Int?,
    val hrMin: Int?,
    val hrAvg: Int?,
    val spo2Avg: Int?,
    val spo2Min: Int?,
    val spo2Max: Int?,
    val standingHours: Int?,
    val stressAvg: Int?,
)

data class BandSleepSummary(
    val dateEpochSec: Long?,
    val totalMinutes: Int,
    val deepMinutes: Int,
    val lightMinutes: Int,
    val remMinutes: Int,
    val awakeMinutes: Int,
    val bedTimeEpochSec: Long?,
    val wakeTimeEpochSec: Long?,
)

data class BandActivityData(
    val daily: List<BandDailySummary>,
    val sleep: List<BandSleepSummary>,
    val manualHeartRates: List<Pair<Long, Int>>, // epochSec -> bpm
)

/**
 * 小米手环 8/9 直连协议状态机（BLE V1 + V2）。
 * 纯协议层：不持有 BLE 连接，由外部通过 [BandRawTransport] 与 [onBytes] 驱动。
 * 所有公开方法线程安全；监听器回调与 transport 写入都在锁外执行。
 */
class MiBandSession(
    private val authKey: ByteArray,
    private val transport: BandRawTransport,
    private val listener: Listener,
) {
    interface Listener {
        fun onLog(line: String)
        fun onAuthResult(ok: Boolean, message: String)
        fun onBattery(battery: BandBattery)
        fun onDeviceInfo(info: BandDeviceInfo)
        fun onLiveStats(stats: BandLiveStats)
        fun onActivityData(data: BandActivityData)
    }

    private val lock = Any()
    private val sendLock = Any()
    private val random = SecureRandom()

    private val key16: ByteArray = ByteArray(16).also { out ->
        val n = minOf(authKey.size, 16)
        System.arraycopy(authKey, 0, out, 0, n)
    }

    private val drain = SppFrameDrain()
    private val v1Channels = LinkedHashMap<BandV1Channel, MiV1Channel>()

    private var started = false
    private var authed = false
    private var closed = false

    // V2 状态
    private var seq = 0
    private val sentFrames = HashMap<Int, ByteArray>()
    private var phoneNonce: ByteArray? = null
    private var keys: SessionKeys? = null

    // 认证前请求的排队命令（认证成功后按顺序加密发送）
    private val pendingCommands = ArrayList<ByteArray>()

    // 活动同步状态
    private enum class SyncStage { IDLE, LISTING_TODAY, LISTING_PAST, FETCHING, DONE }

    private var syncStage = SyncStage.IDLE
    private var assembler = MiBandActivity.Assembler()
    private var todayIds: List<ActivityFileId> = emptyList()
    private val fileQueue = ArrayList<ActivityFileId>()
    private var currentFile: ActivityFileId? = null
    private val receivedFiles = HashSet<ActivityFileId>()
    private val dailySummaries = ArrayList<BandDailySummary>()
    private val sleepSummaries = ArrayList<BandSleepSummary>()
    private val manualHeartRates = ArrayList<Pair<Long, Int>>()

    private class Batch {
        val writes = ArrayList<Pair<ByteArray, BandV1Channel>>()
        val events = ArrayList<() -> Unit>()

        fun write(data: ByteArray, channel: BandV1Channel) {
            writes.add(data to channel)
        }

        fun event(block: () -> Unit) {
            events.add(block)
        }
    }

    private fun runBatch(block: (Batch) -> Unit) {
        val batch = Batch()
        synchronized(lock) { block(batch) }
        if (batch.writes.isNotEmpty()) {
            synchronized(sendLock) {
                for ((data, channel) in batch.writes) {
                    try {
                        transport.sendBytes(data, channel)
                    } catch (t: Throwable) {
                        batch.events.add { listener.onLog("send failed: ${t.message}") }
                    }
                }
            }
        }
        for (event in batch.events) {
            try {
                event()
            } catch (_: Throwable) {
            }
        }
    }

    private fun log(batch: Batch, line: String) {
        batch.event { listener.onLog(line) }
    }

    // ------------------------------------------------------------------
    // 公开 API
    // ------------------------------------------------------------------

    /** BLE 连接并开启通知后调用：V2 先发 SessionConfig，收到响应后 auth；V1 直接 auth。 */
    fun start() {
        runBatch { batch ->
            if (closed) return@runBatch
            if (started) {
                log(batch, "start() called again, ignoring")
                return@runBatch
            }
            started = true
            resetConnectionLocked()
            if (transport.kind == BandChannelKind.V1) {
                initV1Channels()
                startAuth(batch)
            } else {
                log(batch, "→ SessionConfig")
                batch.write(MiBandSppV2.encodeStartSessionFrame(0), BandV1Channel.CMD_WRITE)
            }
        }
    }

    /**
     * BLE 通知原始字节喂入（线程安全）。
     * V2 忽略 channel 参数；V1 按 0051→CMD_READ、0052→CMD_WRITE、0053→ACTIVITY 分别喂入，
     * ACK 会写回消息到达的同一通道。
     */
    fun onBytes(chunk: ByteArray, channel: BandV1Channel = BandV1Channel.CMD_READ) {
        if (chunk.isEmpty()) return
        runBatch { batch ->
            if (closed || !started) return@runBatch
            if (transport.kind == BandChannelKind.V1) {
                v1Step(channel, { it.receive(chunk) }, batch)
            } else {
                for (frame in drain.feed(chunk)) handleV2Frame(frame, batch)
            }
        }
    }

    fun requestBattery() {
        runBatch { batch -> enqueueOrSend(simpleCommand(2, 1), batch) }
    }

    fun requestDeviceInfo() {
        runBatch { batch -> enqueueOrSend(simpleCommand(2, 2), batch) }
    }

    fun startRealtimeStats() {
        runBatch { batch -> enqueueOrSend(simpleCommand(8, 45), batch) }
    }

    fun stopRealtimeStats() {
        runBatch { batch -> enqueueOrSend(simpleCommand(8, 46), batch) }
    }

    /** 请求今天+昨天的文件列表 → 逐个拉取文件 → 解析 → 回调 onActivityData；不发送 ACK。 */
    fun syncActivity() {
        runBatch { batch ->
            if (closed) return@runBatch
            if (syncStage == SyncStage.LISTING_TODAY || syncStage == SyncStage.LISTING_PAST ||
                syncStage == SyncStage.FETCHING
            ) {
                log(batch, "syncActivity already in progress")
                return@runBatch
            }
            syncStage = SyncStage.LISTING_TODAY
            todayIds = emptyList()
            fileQueue.clear()
            currentFile = null
            receivedFiles.clear()
            assembler.reset()
            dailySummaries.clear()
            sleepSummaries.clear()
            manualHeartRates.clear()
            log(batch, "→ today's file list")
            enqueueOrSend(activityListCommand(today = true), batch)
        }
    }

    /** 释放状态。 */
    fun close() {
        runBatch { batch ->
            if (closed) return@runBatch
            closed = true
            started = false
            authed = false
            drain.reset()
            sentFrames.clear()
            keys = null
            phoneNonce = null
            v1Channels.clear()
            pendingCommands.clear()
            fileQueue.clear()
            currentFile = null
            receivedFiles.clear()
            assembler.reset()
            todayIds = emptyList()
            dailySummaries.clear()
            sleepSummaries.clear()
            manualHeartRates.clear()
            syncStage = SyncStage.IDLE
            seq = 0
            log(batch, "session closed")
        }
    }

    // ------------------------------------------------------------------
    // V2 帧处理
    // ------------------------------------------------------------------

    private fun handleV2Frame(frame: SppFrame, batch: Batch) {
        when (frame.type) {
            SppFrameType.SESSION_CONFIG -> {
                val cfg = MiBandSppV2.parseSessionConfig(frame.payload)
                if (cfg != null) {
                    val opcodeName = when (cfg.opcode) {
                        MiBandSppV2.OPCODE_START_SESSION_REQUEST -> "request"
                        MiBandSppV2.OPCODE_START_SESSION_RESPONSE -> "response"
                        else -> "opcode ${cfg.opcode}"
                    }
                    log(batch, "← SessionConfig $opcodeName, ${cfg.tlvs.size} TLV(s)")
                }
                if (phoneNonce == null && !authed) startAuth(batch)
            }
            SppFrameType.DATA -> {
                batch.write(encodeFrame(SppFrameType.ACK, frame.seq, ByteArray(0)), BandV1Channel.CMD_WRITE)
                decodeV2Data(frame, batch)
            }
            SppFrameType.NACK -> {
                val resend = MiBandSppV2.resendSeqs(seq, frame.seq)
                log(
                    batch,
                    if (resend.isEmpty()) "← NACK ${frame.seq}, nothing pending"
                    else "← NACK ${frame.seq}, resending ${resend.size}",
                )
                for (s in resend) {
                    sentFrames[s]?.let { batch.write(it, BandV1Channel.CMD_WRITE) }
                }
            }
            SppFrameType.ACK -> {}
        }
    }

    private fun decodeV2Data(frame: SppFrame, batch: Batch) {
        val payload = frame.payload
        if (payload.size < 2) return
        val channel = payload[0].toInt() and 0x0F
        val opcode = payload[1].toInt() and 0xFF
        var body = payload.copyOfRange(2, payload.size)
        if (opcode == OPCODE_ENCRYPTED) {
            val k = keys
            if (k == null) {
                log(batch, "← encrypted packet before keys, dropped")
                return
            }
            body = MiBandCrypto.aesCtrCrypt(k.decryptionKey, k.decryptionKey, body)
        }
        if (channel == CHANNEL_ACTIVITY) {
            receiveActivityChunk(body, batch)
            return
        }
        if (channel != CHANNEL_PROTOBUF) {
            log(batch, "← channel $channel not handled")
            return
        }
        handleCommandBytes(body, batch)
    }

    // ------------------------------------------------------------------
    // 发送
    // ------------------------------------------------------------------

    private fun enqueueOrSend(command: ByteArray, batch: Batch) {
        if (closed) return
        if (started && authed) {
            sendCommand(command, encrypted = true, batch)
        } else {
            pendingCommands.add(command)
        }
    }

    private fun sendCommand(protobuf: ByteArray, encrypted: Boolean, batch: Batch) {
        if (transport.kind == BandChannelKind.V1) {
            // V1 在 authenticated() 之后由通道自行加密并编号
            v1Step(BandV1Channel.CMD_WRITE, { it.send(protobuf) }, batch)
            return
        }
        var body = protobuf
        if (encrypted) {
            val k = keys ?: return
            body = MiBandCrypto.aesCtrCrypt(k.encryptionKey, k.encryptionKey, protobuf)
        }
        val payload = ByteArray(2 + body.size)
        payload[0] = CHANNEL_PROTOBUF.toByte()
        payload[1] = (if (encrypted) OPCODE_ENCRYPTED else OPCODE_PLAIN).toByte()
        System.arraycopy(body, 0, payload, 2, body.size)
        val frame = encodeFrame(SppFrameType.DATA, seq, payload)
        sentFrames[seq] = frame
        batch.write(frame, BandV1Channel.CMD_WRITE)
        seq = (seq + 1) and 0xFF
    }

    // ------------------------------------------------------------------
    // V1 通道
    // ------------------------------------------------------------------

    private fun initV1Channels() {
        v1Channels.clear()
        for (channel in BandV1Channel.values()) {
            v1Channels[channel] = MiV1Channel(transport.maxWriteSize)
        }
    }

    private fun v1Step(channel: BandV1Channel, step: (MiV1Channel) -> MiV1Output, batch: Batch) {
        val ch = v1Channels[channel]
        if (ch == null) {
            log(batch, "V1 channel $channel not initialized")
            return
        }
        ch.maxWrite = transport.maxWriteSize
        val out = step(ch)
        for (write in out.writes) batch.write(write, channel)
        for (event in out.events) v1Handle(channel, event, batch)
    }

    private fun v1Handle(channel: BandV1Channel, event: MiV1Event, batch: Batch) {
        when (event) {
            is MiV1Event.Message -> when (channel) {
                BandV1Channel.ACTIVITY -> receiveActivityChunk(event.body, batch)
                BandV1Channel.CMD_READ, BandV1Channel.CMD_WRITE -> handleCommandBytes(event.body, batch)
                BandV1Channel.UPLOAD -> log(batch, "← UPLOAD ${event.body.size} bytes, not used")
            }
            is MiV1Event.Acknowledged -> if (!event.accepted) log(batch, "← $channel refused a message")
            is MiV1Event.Undecryptable -> log(batch, "← $channel ${event.byteCount} bytes didn't decrypt")
            is MiV1Event.Unexpected -> log(batch, "← $channel ${event.detail}")
        }
    }

    // ------------------------------------------------------------------
    // 认证与命令
    // ------------------------------------------------------------------

    private fun resetConnectionLocked() {
        drain.reset()
        sentFrames.clear()
        seq = 0
        keys = null
        phoneNonce = null
        v1Channels.clear()
    }

    private fun startAuth(batch: Batch) {
        val nonce = ByteArray(16)
        random.nextBytes(nonce)
        phoneNonce = nonce
        log(batch, "→ auth 1/2")
        sendCommand(nonceCommand(nonce), encrypted = false, batch)
    }

    private fun handleAuthNonce(command: PbReader, batch: Batch) {
        val verify = command.message(3)?.message(31)
        val watchNonce = verify?.bytes(1)
        val watchHmac = verify?.bytes(2)
        if (watchNonce == null || watchHmac == null) {
            log(batch, "← auth reply without nonce/hmac (band held by Mi Fitness?)")
            batch.event { listener.onAuthResult(false, "auth reply missing nonce/hmac") }
            return
        }
        val phone = phoneNonce
        if (phone == null) {
            log(batch, "← unexpected auth nonce reply")
            return
        }
        val okm = MiBandCrypto.hkdfSha256(key16, phone + watchNonce, "miwear-auth".toByteArray(Charsets.UTF_8), 64)
        val sessionKeys = SessionKeys(
            decryptionKey = okm.copyOfRange(0, 16),
            encryptionKey = okm.copyOfRange(16, 32),
            decryptionNonce = okm.copyOfRange(32, 36),
            encryptionNonce = okm.copyOfRange(36, 40),
        )
        val expected = MiBandCrypto.hmacSha256(sessionKeys.decryptionKey, watchNonce + phone)
        if (!expected.contentEquals(watchHmac)) {
            log(batch, "← auth hmac mismatch (wrong auth key)")
            batch.event { listener.onAuthResult(false, "auth key mismatch") }
            return
        }
        keys = sessionKeys
        if (transport.kind == BandChannelKind.V1) {
            for (ch in v1Channels.values) ch.cipher = MiV1Cipher(sessionKeys)
        }
        val confirm = buildConfirmCommand(sessionKeys, phone, watchNonce)
        log(batch, "→ auth 2/2")
        sendCommand(confirm, encrypted = false, batch)
    }

    private fun handleAuthConfirm(batch: Batch) {
        if (authed) return
        if (transport.kind == BandChannelKind.V1) {
            for (ch in v1Channels.values) ch.authenticated()
        }
        authed = true
        log(batch, "auth ok")
        batch.event { listener.onAuthResult(true, "authenticated") }
        val pending = pendingCommands.toList()
        pendingCommands.clear()
        for (cmd in pending) sendCommand(cmd, encrypted = true, batch)
    }

    private fun handleCommandBytes(body: ByteArray, batch: Batch) {
        val command = PbReader.parse(body)
        if (command == null) {
            log(batch, "← malformed protobuf (${body.size} bytes)")
            return
        }
        val type = command.varint(1) ?: 0L
        val subtype = command.varint(2) ?: 0L
        when {
            type == 1L && subtype == 26L -> handleAuthNonce(command, batch)
            type == 1L && subtype == 27L -> handleAuthConfirm(batch)
            type == 2L && subtype == 1L -> handleBattery(command, batch)
            type == 2L && subtype == 2L -> handleDeviceInfo(command, batch)
            type == 2L && subtype == 78L -> log(batch, "← 2/78 device state")
            type == 2L && subtype == 79L -> log(batch, "← 2/79 device state push")
            type == 8L && subtype == 47L -> handleLiveStats(command, batch)
            type == 8L && subtype == 1L && syncStage == SyncStage.LISTING_TODAY -> handleTodayList(command, batch)
            type == 8L && subtype == 2L && syncStage == SyncStage.LISTING_PAST -> handlePastList(command, batch)
            type == 8L && (subtype == 3L || subtype == 5L) -> {}
            else -> log(batch, "← $type/$subtype not handled")
        }
    }

    private fun handleBattery(command: PbReader, batch: Batch) {
        val battery = command.message(4)?.message(2)?.message(1)
        val level = battery?.varint(1)
        if (level == null) {
            log(batch, "← 2/1 without battery level")
            return
        }
        val charging: Boolean? = battery.varint(2)?.let { it == 1L }
        log(batch, "← 2/1 battery $level" + (charging?.let { " charging=$it" } ?: ""))
        val result = BandBattery(level.toInt(), charging)
        batch.event { listener.onBattery(result) }
    }

    private fun handleDeviceInfo(command: PbReader, batch: Batch) {
        val info = command.message(4)?.message(3)
        if (info == null) {
            log(batch, "← 2/2 without deviceInfo")
            return
        }
        val device = BandDeviceInfo(
            serialNumber = info.string(1) ?: "",
            firmware = info.string(2) ?: "",
            model = info.string(4) ?: "",
        )
        log(batch, "← 2/2 device ${device.model}, firmware ${device.firmware}")
        batch.event { listener.onDeviceInfo(device) }
    }

    private fun handleLiveStats(command: PbReader, batch: Batch) {
        val stats = command.message(10)?.message(39) ?: return
        val live = BandLiveStats(
            steps = (stats.varint(1) ?: 0L).toInt(),
            calories = (stats.varint(2) ?: 0L).toInt(),
            heartRate = (stats.varint(4) ?: 0L).toInt(),
            standingHours = (stats.varint(6) ?: 0L).toInt(),
        )
        batch.event { listener.onLiveStats(live) }
    }

    // ------------------------------------------------------------------
    // 活动同步
    // ------------------------------------------------------------------

    private fun handleTodayList(command: PbReader, batch: Batch) {
        todayIds = MiBandActivity.parseFileIdList(activityFileIdBytes(command))
        log(batch, "← today ${todayIds.size} file(s); → past list")
        syncStage = SyncStage.LISTING_PAST
        sendCommand(activityListCommand(today = false), encrypted = true, batch)
    }

    private fun handlePastList(command: PbReader, batch: Batch) {
        val past = MiBandActivity.parseFileIdList(activityFileIdBytes(command))
        val all = LinkedHashSet<ActivityFileId>()
        all.addAll(todayIds)
        all.addAll(past)
        val ordered = all.sortedWith(MiBandActivity.fetchOrderComparator)
        log(batch, "← past ${past.size} file(s); ${ordered.size} to request")
        fileQueue.clear()
        fileQueue.addAll(ordered)
        currentFile = null
        receivedFiles.clear()
        syncStage = SyncStage.FETCHING
        fetchNextFile(batch)
    }

    private fun fetchNextFile(batch: Batch) {
        if (syncStage != SyncStage.FETCHING) return
        if (fileQueue.isEmpty()) {
            syncStage = SyncStage.DONE
            currentFile = null
            log(batch, "files done")
            emitActivityData(batch)
            return
        }
        val file = fileQueue.removeAt(0)
        currentFile = file
        assembler.reset()
        sendCommand(activityFetchCommand(file.raw), encrypted = true, batch)
    }

    private fun receiveActivityChunk(packet: ByteArray, batch: Batch) {
        if (syncStage != SyncStage.FETCHING) {
            log(batch, "← activity packet outside sync (${packet.size} bytes), ignored")
            return
        }
        val expected = currentFile ?: return
        when (val result = assembler.add(packet)) {
            is MiBandActivity.AssemblyResult.NeedMore -> {}
            is MiBandActivity.AssemblyResult.Complete -> {
                val data = result.file
                // 以内容开头自身的 7 字节 id 为准（手环可能晚到/乱序）
                val got = MiBandActivity.parseFileIdPrefix(data) ?: expected
                log(batch, "← file ${got.hex} (${data.size} bytes)")
                fileQueue.removeAll { it == got }
                if (receivedFiles.add(got)) {
                    val parsed = MiBandActivity.parseFile(data)
                    if (parsed.error != null) {
                        log(batch, "file ${got.hex} not parsed: ${parsed.error}")
                    } else {
                        parsed.toBandDaily()?.let { dailySummaries.add(it) }
                        parsed.toBandSleep()?.let { sleepSummaries.add(it) }
                        manualHeartRates.addAll(parsed.manualHeartRates())
                    }
                }
                if (got == expected) {
                    currentFile = null
                    fetchNextFile(batch)
                } else {
                    // 等到的是别的文件：当前请求的文件仍在等，重置重组器
                    assembler.reset()
                }
            }
            is MiBandActivity.AssemblyResult.Failed -> {
                log(batch, "file ${expected.hex} corrupt: ${result.reason}")
                currentFile = null
                fetchNextFile(batch)
            }
        }
    }

    private fun emitActivityData(batch: Batch) {
        val data = BandActivityData(
            daily = dailySummaries.toList(),
            sleep = sleepSummaries.toList(),
            manualHeartRates = manualHeartRates.toList(),
        )
        dailySummaries.clear()
        sleepSummaries.clear()
        manualHeartRates.clear()
        batch.event { listener.onActivityData(data) }
    }

    // ------------------------------------------------------------------
    // 命令编码
    // ------------------------------------------------------------------

    private fun simpleCommand(type: Int, subtype: Int): ByteArray =
        PbWriter().varint(1, type).varint(2, subtype).toByteArray()

    private fun nonceCommand(phoneNonce: ByteArray): ByteArray {
        val verify = PbWriter().bytes(1, phoneNonce)
        val account = PbWriter().message(30, verify)
        return PbWriter().varint(1, 1).varint(2, 26).message(3, account).toByteArray()
    }

    private fun buildConfirmCommand(keys: SessionKeys, phoneNonce: ByteArray, watchNonce: ByteArray): ByteArray {
        // CompanionDevice：device_type=ANDROID(0)，device_name，app_capability=0xFFFFFFFF
        val companion = PbWriter()
            .varint(1, DEVICE_TYPE_ANDROID)
            .string(3, DEVICE_NAME)
            .varint(4, 0xFFFFFFFFL)
        val ccmNonce = keys.encryptionNonce + ByteArray(8)
        val proof = MiBandCrypto.hmacSha256(keys.encryptionKey, phoneNonce + watchNonce)
        val encryptedCompanion = MiBandCrypto.aesCcmEncrypt(
            keys.encryptionKey,
            ccmNonce,
            companion.toByteArray(),
            4,
        )
        val confirm = PbWriter().bytes(1, proof).bytes(2, encryptedCompanion)
        val account = PbWriter().message(32, confirm)
        return PbWriter().varint(1, 1).varint(2, 27).message(3, account).toByteArray()
    }

    private fun activityListCommand(today: Boolean): ByteArray {
        val command = PbWriter().varint(1, 8).varint(2, if (today) 1 else 2)
        if (today) {
            val request = PbWriter().varint(1, 0)
            val health = PbWriter().message(5, request)
            command.message(10, health)
        }
        return command.toByteArray()
    }

    private fun activityFetchCommand(id: ByteArray): ByteArray {
        val health = PbWriter().bytes(2, id)
        return PbWriter().varint(1, 8).varint(2, 3).message(10, health).toByteArray()
    }

    private fun activityFileIdBytes(command: PbReader): ByteArray =
        command.message(10)?.bytes(2) ?: ByteArray(0)

    private companion object {
        const val DEVICE_TYPE_ANDROID = 0
        const val DEVICE_NAME = "StickyKee"
        const val CHANNEL_PROTOBUF = 1
        const val CHANNEL_ACTIVITY = 5
        const val OPCODE_PLAIN = 1
        const val OPCODE_ENCRYPTED = 2
    }
}
