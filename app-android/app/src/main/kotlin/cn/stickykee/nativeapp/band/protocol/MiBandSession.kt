// 协议逻辑参考自 https://github.com/cobanov/freeband (MIT License, Copyright (c) 2026 Mert Cobanov)，按其许可使用
package cn.stickykee.nativeapp.band.protocol

import android.os.Build
import cn.stickykee.nativeapp.common.weather.BandWeatherPayload
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.Timer
import java.util.TimerTask

enum class BandChannelKind { V1, V2, SPP_V1, SPP_V2 }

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

data class BandDeviceState(val worn: Boolean?, val asleep: Boolean?)

data class BandLiveStats(val steps: Int, val calories: Int, val heartRate: Int, val standingHours: Int)

data class BandWatchface(
    val id: String,
    val name: String,
    val active: Boolean,
    val canDelete: Boolean,
)

data class BandWorkoutType(val type: Int, val unknown2: Int?)

data class BandWorkoutStatus(
    val sport: Int,
    val state: Int,
    val timestampSec: Long,
    val fileIds: ByteArray,
)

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
    /** 手环原始阶段时间线；用于睡眠质量算法的 AASM 四阶段分段评估。 */
    val stages: List<SleepStageSample> = emptyList(),
    val wakeCount: Int? = null,
    val rawQuality: Int? = null,
)

data class BandActivityData(
    val daily: List<BandDailySummary>,
    val sleep: List<BandSleepSummary>,
    val manualHeartRates: List<Pair<Long, Int>>, // epochSec -> bpm
    val dailyHeartRates: List<Pair<Long, Int>> = emptyList(),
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
        fun onDeviceState(state: BandDeviceState)
        fun onLiveStats(stats: BandLiveStats)
        fun onWatchfaces(watchfaces: List<BandWatchface>)
        fun onWorkoutTypes(types: List<BandWorkoutType>)
        fun onWorkoutStatus(status: BandWorkoutStatus)
        /** 手环请求开启需要 GPS 的运动（type 8 / subtype 30，health field 25）。 */
        fun onWorkoutOpenRequested(sport: Int, unknown2: Int?) {}
        fun onActivityData(data: BandActivityData)
        fun onWatchfaceInstallProgress(percent: Int)
        fun onWatchfaceInstallFinished(success: Boolean, message: String)
        fun onQuickAppInstallProgress(percent: Int) {}
        fun onQuickAppInstallFinished(success: Boolean, message: String) {}
        fun onQuickApps(apps: List<BandInstalledApp>) {}
        fun onQuickAppUninstallFinished(success: Boolean, id: String, message: String) {}
        fun onBandRequest(action: String, detail: String) {}
        fun onFindPhone(start: Boolean)

        /** 手环主动请求天气（type 10 / subtype 3）；location 为空表示当前定位。 */
        fun onWeatherRequested(locationCode: String?, locationName: String?) {}
    }

    private val lock = Any()
    private val sendLock = Any()
    private val random = SecureRandom()

    private val key16: ByteArray = ByteArray(16).also { out ->
        val n = minOf(authKey.size, 16)
        System.arraycopy(authKey, 0, out, 0, n)
    }

    private val drain = SppFrameDrain()
    private val sppV1Drain = SppV1Drain()
    private val v1Channels = LinkedHashMap<BandV1Channel, MiV1Channel>()

    private var started = false
    private var authed = false
    private var closed = false

    // V2 状态
    private var seq = 0
    private val sentFrames = HashMap<Int, ByteArray>()
    private var phoneNonce: ByteArray? = null
    private var keys: SessionKeys? = null
    private var sppV1Serial = 0
    private var sppV1EncCounter = 0
    private var mmaSn = 0
    private var heartbeatLogged = false
    private var voiceReadyAt = 0L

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
    private val dailyHeartRates = ArrayList<Pair<Long, Int>>()

    private enum class InstallKind { WATCHFACE, QUICK_APP }
    private data class PendingInstall(
        val kind: InstallKind,
        val id: String,
        val bytes: ByteArray,
        val dataType: Int = 16,
        val versionCode: Int = 0,
    )
    private var pendingInstall: PendingInstall? = null
    private var installTimeout: Timer? = null
    private var quickAppTimeout: Timer? = null
    private var deletingQuickAppId: String? = null
    private var lastVoicePreview: String? = null
    private var voiceChunkCount = 0
    private var uploadChunkSize = 2048

    private class Batch {
        val writes = ArrayList<Pair<ByteArray, BandV1Channel>>()
        val events = ArrayList<() -> Unit>()
        var sendFailed = false

        fun write(data: ByteArray, channel: BandV1Channel) {
            writes.add(data to channel)
        }

        fun event(block: () -> Unit) {
            events.add(block)
        }
    }

    private fun runBatch(block: (Batch) -> Unit): Batch {
        val batch = Batch()
        synchronized(lock) { block(batch) }
        if (batch.writes.isNotEmpty()) {
            synchronized(sendLock) {
                for ((data, channel) in batch.writes) {
                    try {
                        transport.sendBytes(data, channel)
                    } catch (t: Throwable) {
                        batch.sendFailed = true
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
        return batch
    }

    private fun log(batch: Batch, line: String) {
        batch.event { listener.onLog(line) }
    }

    /** 诊断用十六进制预览，超过 max 字节时截断。 */
    private fun hexPreview(data: ByteArray, max: Int = 32): String =
        if (data.size <= max) data.toHex() else data.copyOfRange(0, max).toHex() + "…(${data.size}B)"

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
            log(batch, "通道：${transport.kind}")
            when (transport.kind) {
                BandChannelKind.V1 -> {
                    initV1Channels()
                    startAuth(batch)
                }
                BandChannelKind.SPP_V1 -> startAuth(batch)
                BandChannelKind.SPP_V2 -> {
                    log(batch, "→ SessionConfig")
                    batch.write(MiBandSppV2.encodeStartSessionFrame(0), BandV1Channel.CMD_WRITE)
                }
                BandChannelKind.V2 -> {
                    log(batch, "→ SessionConfig")
                    batch.write(MiBandSppV2.encodeStartSessionFrame(0), BandV1Channel.CMD_WRITE)
                }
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
            when (transport.kind) {
                BandChannelKind.V1 -> v1Step(channel, { it.receive(chunk) }, batch)
                BandChannelKind.SPP_V1 -> for (packet in sppV1Drain.feed(chunk)) handleSppV1Packet(packet, batch)
                BandChannelKind.SPP_V2, BandChannelKind.V2 ->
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

    fun requestDeviceState() {
        runBatch { batch -> enqueueOrSend(simpleCommand(2, 78), batch) }
    }

    /** 将手机当前日期、时间与时区写入手环（type 2 / subtype 3，System.clock）。 */
    fun syncClock() {
        runBatch { batch ->
            val now = Calendar.getInstance()
            val tz = TimeZone.getDefault()
            val date = PbWriter()
                .varint(1, now[Calendar.YEAR])
                .varint(2, now[Calendar.MONTH] + 1)
                .varint(3, now[Calendar.DAY_OF_MONTH])
            val time = PbWriter()
                .varint(1, now[Calendar.HOUR_OF_DAY])
                .varint(2, now[Calendar.MINUTE])
                .varint(3, now[Calendar.SECOND])
            val tzWriter = PbWriter()
                .sint(1, tz.rawOffset / (15 * 60_000L))
                .sint(2, tz.dstSavings / (15 * 60_000L))
                .string(3, tz.id)
            val clock = PbWriter()
                .message(1, date)
                .message(2, time)
                .message(3, tzWriter)
                .bool(4, false)
            val system = PbWriter().message(4, clock)
            val command = PbWriter()
                .varint(1, 2)
                .varint(2, 3)
                .message(4, system)
            log(batch, "→ 同步手环时间")
            enqueueOrSend(command.toByteArray(), batch)
        }
    }

    /** 会话是否已启动、认证完成且未关闭，可安全发送命令。 */
    fun isSessionReady(): Boolean = synchronized(lock) { started && authed && !closed }

    /**
     * 向手环推送天气（type 10，Weather 字段 12）。
     * 按 Gadgetbridge 官方顺序发送：温度单位、添加位置、位置列表、当前天气、当日预报。
     * @return 是否全部命令已写入传输层；未认证/已关闭/写入异常返回 false。
     */
    fun syncWeather(payload: BandWeatherPayload): Boolean {
        if (!isSessionReady()) return false
        val commands = MiBandWeatherCodec.buildCommands(payload)
        val batch = runBatch { b ->
            if (closed || !started || !authed) {
                log(b, "天气推送跳过：手环会话未认证或已关闭")
                return@runBatch
            }
            for (cmd in commands) {
                enqueueOrSend(cmd.bytes, b)
                log(b, "→ 天气 10/${cmd.subtype} ${cmd.label}")
            }
            log(
                b,
                "→ 推送天气：${payload.place} ${payload.temperatureC}℃ · 湿度 ${payload.humidity}% · " +
                    "风 ${payload.windBeaufort} 级 · 条件码 ${payload.conditionCode}",
            )
        }
        return batch.writes.isNotEmpty() && !batch.sendFailed
    }

    /** 设置手环天气温度单位为摄氏度（type 10 / subtype 10）。 */
    fun syncWeatherPrefs() {
        runBatch { batch ->
            val prefs = PbWriter().varint(1, MiBandWeatherCodec.TEMPERATURE_SCALE_CELSIUS)
            val cmd = PbWriter()
                .varint(1, MiBandWeatherCodec.TYPE_WEATHER)
                .varint(2, MiBandWeatherCodec.SUBTYPE_SET_PREFS)
                .message(12, PbWriter().message(6, prefs))
                .toByteArray()
            enqueueOrSend(cmd, batch)
        }
    }

    /** 请求手环当前天气位置列表（type 10 / subtype 5）。 */
    fun requestWeatherLocations() {
        runBatch { batch ->
            enqueueOrSend(simpleCommand(MiBandWeatherCodec.TYPE_WEATHER, MiBandWeatherCodec.SUBTYPE_GET_LOCATIONS), batch)
        }
    }

    /**
     * 向手环推送一条应用通知（type 7 / Notification 字段 9）。
     * 用于把 HA 助手回复回显到手环通知中心；正文过长时由手环侧截断展示。
     */
    fun pushNotification(packageName: String, appName: String, title: String, body: String, epochSec: Long) {
        runBatch { batch ->
            val timestamp = SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.getDefault()).format(Date(epochSec * 1000))
            val notification3 = PbWriter()
                .string(1, packageName)
                .string(2, appName)
                .string(3, title)
                .string(4, "")
                .string(5, body)
                .string(6, timestamp)
                .varint(7, epochSec)
            val notification2 = PbWriter().message(1, notification3)
            val notification = PbWriter().message(3, notification2)
            val command = PbWriter()
                .varint(1, 7)
                .varint(2, 0)
                .message(9, notification)
            enqueueOrSend(command.toByteArray(), batch)
            log(batch, "→ 推送通知：$appName / $title")
        }
    }

    /**
     * 推送专用来电通知（Notification3.isCall=true，固定 package/appName="phone"）。
     * 手环会按来电界面展示联系人 / 号码，并支持拒接 / 静音回传。
     */
    fun pushIncomingCall(title: String, number: String, epochSec: Long) {
        runBatch { batch ->
            val timestamp = SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.getDefault()).format(Date(epochSec * 1000))
            val notification3 = PbWriter()
                .string(1, "phone")
                .string(2, "phone")
                .string(3, title)
                .string(4, "")
                .string(5, number)
                .string(6, timestamp)
                .varint(7, 0)
                .varint(8, 1) // isCall = true
                .varint(11, 0) // repliesAllowed = false（未配置快捷短信回复）
            val notification2 = PbWriter().message(1, notification3)
            val notification = PbWriter().message(3, notification2)
            val command = PbWriter()
                .varint(1, 7)
                .varint(2, 0)
                .message(9, notification)
            enqueueOrSend(command.toByteArray(), batch)
            log(batch, "→ 推送来电：$title")
        }
    }

    /** 来电结束 / 被手机侧处理时清除手环上的来电界面。 */
    fun dismissIncomingCall() {
        runBatch { batch ->
            val notificationId = PbWriter()
                .varint(1, 0)
                .string(2, "phone")
            val dismiss = PbWriter().message(1, notificationId)
            val notification = PbWriter().message(4, dismiss)
            val command = PbWriter()
                .varint(1, 7)
                .varint(2, 1)
                .message(9, notification)
            enqueueOrSend(command.toByteArray(), batch)
            log(batch, "→ 清除手环来电提醒")
        }
    }

    fun requestWatchfaceList() {
        runBatch { batch -> enqueueOrSend(simpleCommand(4, 0), batch) }
    }

    fun setWatchface(watchfaceId: String) {
        runBatch { batch ->
            val watchface = PbWriter().string(2, watchfaceId)
            val command = PbWriter()
                .varint(1, 4)
                .varint(2, 1)
                .message(6, watchface)
            enqueueOrSend(command.toByteArray(), batch)
        }
    }

    fun deleteWatchface(watchfaceId: String) {
        runBatch { batch ->
            val watchface = PbWriter().string(2, watchfaceId)
            val command = PbWriter()
                .varint(1, 4)
                .varint(2, 2)
                .message(6, watchface)
            enqueueOrSend(command.toByteArray(), batch)
        }
    }

    /** 向手环请求安装本地表盘文件；等待设备安装回执后进入分块上传。 */
    fun installWatchface(id: String, bytes: ByteArray) {
        runBatch { batch ->
            if (closed || id.isBlank() || bytes.isEmpty()) {
                log(batch, "安装表盘参数无效")
                return@runBatch
            }
            if (pendingInstall != null) {
                log(batch, "正在安装其他资源，请稍候")
                batch.event { listener.onWatchfaceInstallFinished(false, "正在安装其他资源") }
                return@runBatch
            }
            pendingInstall = PendingInstall(InstallKind.WATCHFACE, id, bytes)
            val installStart = PbWriter()
                .string(1, id)
                .varint(2, bytes.size)
            val watchface = PbWriter().message(6, installStart)
            val command = PbWriter()
                .varint(1, 4)
                .varint(2, 4)
                .message(6, watchface)
            log(batch, "→ 请求安装表盘 $id（${bytes.size}B）")
            enqueueOrSend(command.toByteArray(), batch)
            scheduleInstallTimeout(pendingInstall!!, 20_000L, "等待手环安装回执超时")
        }
    }

    /** 向手环请求安装 Vela 快应用（.rpk）：ThirdpartyApp 准备 → MASS(type=64) 上传 → 等待安装结果。 */
    fun installQuickApp(packageName: String, versionCode: Int, bytes: ByteArray) {
        runBatch { batch ->
            if (closed || packageName.isBlank() || bytes.isEmpty()) {
                log(batch, "安装快应用参数无效")
                batch.event { listener.onQuickAppInstallFinished(false, "快应用参数无效") }
                return@runBatch
            }
            if (pendingInstall != null) {
                log(batch, "正在安装其他资源，请稍候")
                batch.event { listener.onQuickAppInstallFinished(false, "正在安装其他资源") }
                return@runBatch
            }
            pendingInstall = PendingInstall(
                kind = InstallKind.QUICK_APP,
                id = packageName,
                bytes = bytes,
                dataType = 64,
                versionCode = versionCode,
            )
            val install = PbWriter()
                .string(1, packageName)
                .varint(2, QUICK_APP_INSTALL_VERSION)
                .varint(3, bytes.size)
            val thirdparty = PbWriter().message(2, install)
            val command = PbWriter()
                .varint(1, 20)
                .varint(2, 1)
                .message(22, thirdparty)
            log(batch, "→ 请求安装快应用 $packageName（v$versionCode，${bytes.size}B）")
            enqueueOrSend(command.toByteArray(), batch)
            scheduleInstallTimeout(pendingInstall!!, 20_000L, "等待手环快应用安装回执超时")
        }
    }

    /** 查询手环内已安装的快应用列表（type=20 subtype=0）。 */
    fun listQuickApps() {
        runBatch { batch ->
            if (closed) return@runBatch
            log(batch, "→ 请求已安装快应用列表")
            enqueueOrSend(listQuickAppsCommand(), batch)
        }
    }

    /** 卸载手环内已安装的快应用（type=20 subtype=3，rpkDel{id, sha}）。 */
    fun deleteQuickApp(id: String, sha: ByteArray) {
        runBatch { batch ->
            if (closed || id.isBlank()) {
                batch.event { listener.onQuickAppUninstallFinished(false, id, "快应用卸载参数无效") }
                return@runBatch
            }
            if (pendingInstall != null) {
                log(batch, "正在安装其他资源，暂时无法卸载")
                batch.event { listener.onQuickAppUninstallFinished(false, id, "正在安装其他资源") }
                return@runBatch
            }
            if (deletingQuickAppId != null) {
                log(batch, "已有快应用卸载任务进行中")
                batch.event { listener.onQuickAppUninstallFinished(false, id, "正在卸载其他快应用") }
                return@runBatch
            }
            deletingQuickAppId = id
            val info = PbWriter()
                .string(1, id)
                .apply { if (sha.isNotEmpty()) bytes(2, sha) }
            val rpk = PbWriter().message(5, info)
            val command = PbWriter()
                .varint(1, 20)
                .varint(2, 3)
                .message(22, rpk)
            log(batch, "→ 请求卸载快应用 $id")
            enqueueOrSend(command.toByteArray(), batch)
            scheduleQuickAppListQuery(900L, "查询快应用列表确认卸载结果")
        }
    }

    /** 命令手环响铃查找手环；start=false 表示停止响铃。 */
    fun findWatch(start: Boolean) {
        runBatch { batch ->
            val system = PbWriter().varint(5, if (start) 0L else 1L)
            val command = PbWriter()
                .varint(1, 2)
                .varint(2, 18)
                .message(4, system)
            log(batch, "→ 查找手环 ${if (start) "开始" else "停止"}")
            enqueueOrSend(command.toByteArray(), batch)
        }
    }

    fun requestWorkoutTypes() {
        runBatch { batch -> enqueueOrSend(simpleCommand(2, 39), batch) }
    }

    /**
     * 回复手环的运动定位请求（type=8 / subtype=30，health field 26）：
     * 3,2,10 表示无定位权限；0,2,2 表示手机 GPS 已取得定值。
     */
    fun replyWorkoutOpen(
        unknown1: Int,
        unknown2: Int = MiBandWorkoutProtocol.REPLY_UNKNOWN2,
        unknown3: Int = MiBandWorkoutProtocol.REPLY_UNKNOWN3_NOT_READY,
    ): Boolean {
        if (!isSessionReady()) return false
        val command = MiBandWorkoutProtocol.openReplyCommand(unknown1, unknown2, unknown3)
        val batch = runBatch { b ->
            if (closed || !started || !authed) return@runBatch
            log(b, "→ 运动定位回执：unknown1=$unknown1 unknown2=$unknown2 unknown3=$unknown3")
            enqueueOrSend(command, b)
        }
        return batch.writes.isNotEmpty() && !batch.sendFailed
    }

    /** 运动期间向手环上报手机 GPS 位置（type=8 / subtype=48，health field 40）。 */
    fun sendWorkoutLocation(point: BandWorkoutLocationPoint): Boolean {
        if (!isSessionReady()) return false
        val command = MiBandWorkoutProtocol.locationCommand(point)
        val batch = runBatch { b ->
            if (closed || !started || !authed) return@runBatch
            enqueueOrSend(command, b)
        }
        return batch.writes.isNotEmpty() && !batch.sendFailed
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
            sppV1Drain.reset()
            sentFrames.clear()
            keys = null
            phoneNonce = null
            sppV1Serial = 0
            sppV1EncCounter = 0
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
            lastVoicePreview = null
            voiceChunkCount = 0
            voiceReadyAt = 0L
            pendingInstall = null
            deletingQuickAppId = null
            installTimeout?.cancel()
            installTimeout = null
            quickAppTimeout?.cancel()
            quickAppTimeout = null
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
        if (transport.kind == BandChannelKind.SPP_V1) {
            val parsed = PbReader.parse(protobuf)
            val type = parsed?.varint(1)?.toInt() ?: 0
            val subtype = parsed?.varint(2)?.toInt() ?: 0
            val isAuth = type == 1 && subtype >= 17
            val dataType = when {
                isAuth -> MiBandSppV1.DATA_TYPE_AUTH
                encrypted -> MiBandSppV1.DATA_TYPE_ENCRYPTED
                else -> MiBandSppV1.DATA_TYPE_PLAIN
            }
            val body = if (dataType == MiBandSppV1.DATA_TYPE_ENCRYPTED) {
                encryptSppV1(protobuf) ?: return
            } else {
                protobuf
            }
            batch.write(
                MiBandSppV1.encode(
                    channel = MiBandSppV1.CHANNEL_PROTO_TX,
                    opCode = MiBandSppV1.OPCODE_SEND,
                    serial = sppV1Serial++,
                    dataType = dataType,
                    payload = body,
                ),
                BandV1Channel.CMD_WRITE,
            )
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
    // SPP V1（经典蓝牙）：BA DC FE … EF
    // ------------------------------------------------------------------

    private fun handleSppV1Packet(packet: SppV1Packet, batch: Batch) {
        if (packet.channel == MiBandSppV1.CHANNEL_VERSION) return
        var body = packet.payload
        if (packet.dataType == MiBandSppV1.DATA_TYPE_ENCRYPTED) {
            val k = keys
            if (k == null) {
                log(batch, "← SPP V1 encrypted reply before session keys")
                return
            }
            body = decryptSppV1(k, packet.payload) ?: run {
                log(batch, "← SPP V1 encrypted reply did not decrypt (${packet.payload.size}B, ch=${packet.channel})，回退原始帧")
                packet.payload
            }
        }
        when (packet.channel) {
            MiBandSppV1.CHANNEL_FITNESS -> receiveActivityChunk(body, batch)
            MiBandSppV1.CHANNEL_PROTO_RX, MiBandSppV1.CHANNEL_PROTO_TX -> {
                if (isMmaControlCommand(body)) handleVoicePacket(body, packet.channel, packet.dataType, batch)
                else handleCommandBytes(body, batch)
            }
            MiBandSppV1.CHANNEL_VOICE -> handleVoicePacket(body, packet.channel, packet.dataType, batch)
            else -> log(batch, "← SPP V1 未处理通道 ${packet.channel}，dataType=${packet.dataType}")
        }
    }

    private fun mmaKnownOpcode(opcode: Int): Boolean = opcode in setOf(
        0x01, 0x02, 0x04, 0x06, 0x07, 0x08, 0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10,
        0x30, 0x32, 0x34, 0x40, 0x41,
    ) || opcode in 0xD0..0xD3

    private fun isMmaControlCommand(body: ByteArray): Boolean {
        if (body.size < 4) return false
        val opcode = body[1].toInt() and 0xFF
        val length = ((body[2].toInt() and 0xFF) shl 8) or (body[3].toInt() and 0xFF)
        // 短命令才按 MMA 控制帧处理；400B 级语音/数据分片不回 ACK，避免蓝牙栈被响应刷屏。
        return mmaKnownOpcode(opcode) && length <= body.size - 4 && body.size <= 16
    }

    /**
     * 语音通道上既有 MMA 语音控制命令，也有 16kHz 录音数据流。
     * 控制短帧按 MMA 头解析；大段音频流只计数并保留首帧/抽样预览，避免误判成 protobuf。
     */
    private fun handleVoicePacket(body: ByteArray, channel: Int, dataType: Int, batch: Batch) {
        if (body.isEmpty()) return
        val preview = hexPreview(body, 24)
        if (isMmaControlCommand(body)) {
            val header = ((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF)
            val opcode = header and 0xFF
            val length = ((body[2].toInt() and 0xFF) shl 8) or (body[3].toInt() and 0xFF)
            val isResponse = header and 0x8000 == 0
            val sn = body.getOrNull(4)?.toInt()?.and(0xFF) ?: 0
            val relatedOp = body.getOrNull(5)?.toInt()?.and(0xFF) ?: 0
            log(
                batch,
                "← MMA ${body.size}B ch=$channel type=$dataType resp=$isResponse opcode=0x${opcode.toString(16)} len=$length sn=$sn related=0x${relatedOp.toString(16)}：$preview",
            )
            val legacyVoiceFallback = opcode in 0x01..0x02 && System.currentTimeMillis() >= voiceReadyAt
            val isAssistantCommand = (!isResponse && (
                opcode in 0xD0..0xD3 ||
                    opcode == 0x40 ||
                    opcode in setOf(0x30, 0x32, 0x34)
                )) || legacyVoiceFallback
            if (isAssistantCommand) {
                batch.event { listener.onBandRequest("assistant", "voice=0x${opcode.toString(16)} $preview") }
            }
            // 响应帧不再回响应；命令帧按 Success 回包，避免侧端 2 秒超时。
            if (!isResponse || legacyVoiceFallback) {
                sendVoiceMmaResponse(
                    opcode = opcode,
                    incomingChannel = channel,
                    sn = sn,
                    status = 0,
                    relatedOp = relatedOp,
                    includeRelatedOp = length >= 2,
                    batch = batch,
                )
            }
            return
        }
        voiceChunkCount++
        if (voiceChunkCount == 1 || voiceChunkCount % 10 == 0) {
            log(batch, "← 语音流 ${body.size}B ch=$channel type=$dataType（第 $voiceChunkCount 帧）：$preview")
        }
    }

    /** MMA 0x41 心跳：5 秒级间隔保活，避免设备把主机判定为离线。 */
    fun sendMmaHeartbeat() {
        runBatch { batch ->
            val sn = (mmaSn++ and 0xFF).toByte()
            val header = byteArrayOf(0xC0.toByte(), 0x41.toByte())
            val payload = byteArrayOf(sn)
            val length = byteArrayOf((payload.size ushr 8).toByte(), payload.size.toByte())
            val mma = header + length + payload
            val k = keys
            val body = if (k == null) mma else encryptSppV1(mma) ?: return@runBatch
            batch.write(
                MiBandSppV1.encode(
                    channel = MiBandSppV1.CHANNEL_PROTO_TX,
                    opCode = MiBandSppV1.OPCODE_SEND,
                    serial = sppV1Serial++,
                    dataType = if (k == null) MiBandSppV1.DATA_TYPE_PLAIN else MiBandSppV1.DATA_TYPE_ENCRYPTED,
                    payload = body,
                ),
                BandV1Channel.CMD_WRITE,
            )
            if (!heartbeatLogged) {
                heartbeatLogged = true
                log(batch, "→ MMA 心跳已发出")
            }
        }
    }

    private fun sendVoiceMmaResponse(
        opcode: Int,
        incomingChannel: Int,
        sn: Int,
        status: Int,
        relatedOp: Int = 0,
        includeRelatedOp: Boolean = true,
        batch: Batch,
    ) {
        // MMA 响应头：bit15=0 响应、bit14=0 不需重传、App 类型 0、Opcode 保持原命令号。
        val header = byteArrayOf(0x00, opcode.toByte())
        val payload = when {
            opcode == 0x01 && includeRelatedOp ->
                byteArrayOf(status.toByte(), sn.toByte(), relatedOp.toByte())
            else ->
                byteArrayOf(status.toByte(), sn.toByte())
        }
        val length = byteArrayOf((payload.size ushr 8).toByte(), payload.size.toByte())
        val mma = header + length + payload
        val k = keys
        val body = if (k == null) mma else encryptSppV1(mma) ?: return
        batch.write(
            MiBandSppV1.encode(
                channel = MiBandSppV1.CHANNEL_PROTO_TX,
                opCode = MiBandSppV1.OPCODE_SEND,
                serial = sppV1Serial++,
                dataType = if (k == null) MiBandSppV1.DATA_TYPE_PLAIN else MiBandSppV1.DATA_TYPE_ENCRYPTED,
                payload = body,
            ),
            BandV1Channel.CMD_WRITE,
        )
        log(batch, "→ MMA 响应 opcode=0x${opcode.toString(16)} ch=${MiBandSppV1.CHANNEL_PROTO_TX}（入站 ch=$incomingChannel） status=$status sn=$sn related=0x${relatedOp.toString(16)}")
    }

    private fun encryptSppV1(plain: ByteArray): ByteArray? {
        val k = keys ?: return null
        sppV1EncCounter++
        val counter = sppV1EncCounter
        val ciphertext = MiBandCrypto.aesCcmEncrypt(
            k.encryptionKey,
            v1Nonce(k.encryptionNonce, counter),
            plain,
            4,
        )
        return byteArrayOf((counter and 0xFF).toByte(), ((counter ushr 8) and 0xFF).toByte()) + ciphertext
    }

    private fun decryptSppV1(k: SessionKeys, payload: ByteArray): ByteArray? {
        if (payload.size >= 2) {
            val counter = (payload[0].toInt() and 0xFF) or ((payload[1].toInt() and 0xFF) shl 8)
            val stripped = payload.copyOfRange(2, payload.size)
            val plain = MiBandCrypto.aesCcmDecrypt(
                k.decryptionKey,
                v1Nonce(k.decryptionNonce, counter),
                stripped,
                4,
            )
            if (plain != null) return plain
            if (payload.size >= 4) {
                return MiBandCrypto.aesCcmDecrypt(
                    k.decryptionKey,
                    v1Nonce(k.decryptionNonce, 0),
                    payload,
                    4,
                )
            }
            return null
        }
        return MiBandCrypto.aesCcmDecrypt(k.decryptionKey, v1Nonce(k.decryptionNonce, 0), payload, 4)
    }

    private fun v1Nonce(base: ByteArray, counter: Int): ByteArray {
        val out = ByteArray(12)
        System.arraycopy(base, 0, out, 0, minOf(base.size, 4))
        out[8] = (counter and 0xFF).toByte()
        out[9] = ((counter ushr 8) and 0xFF).toByte()
        out[10] = ((counter ushr 16) and 0xFF).toByte()
        out[11] = ((counter ushr 24) and 0xFF).toByte()
        return out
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
        sppV1Drain.reset()
        sentFrames.clear()
        seq = 0
        keys = null
        phoneNonce = null
        sppV1Serial = 0
        sppV1EncCounter = 0
        v1Channels.clear()
        lastVoicePreview = null
        voiceChunkCount = 0
        voiceReadyAt = 0L
    }

    private fun startAuth(batch: Batch) {
        val nonce = ByteArray(16)
        random.nextBytes(nonce)
        phoneNonce = nonce
        log(batch, "→ auth 1/2")
        sendCommand(nonceCommand(nonce), encrypted = false, batch)
    }

    private fun handleAuthNonce(command: PbReader, batch: Batch, raw: ByteArray) {
        val verify = command.message(3)?.message(31)
        val watchNonce = verify?.bytes(1)
        val watchHmac = verify?.bytes(2)
        if (watchNonce == null || watchHmac == null) {
            log(batch, "← auth reply without nonce/hmac (band held by Mi Fitness?)")
            // 诊断：记录应答的实际结构，用于判断该型号是否用了不同的认证字段
            log(batch, "  结构 ${if (verify == null) "无 3/31" else "有 3/31"} raw=${hexPreview(raw)}")
            batch.event { listener.onAuthResult(false, "auth reply missing nonce/hmac") }
            return
        }
        val phone = phoneNonce
        if (phone == null) {
            log(batch, "← unexpected auth nonce reply")
            return
        }
        val okm = MiBandCrypto.authStep3Hmac(key16, phone, watchNonce)
        val sessionKeys = SessionKeys(
            decryptionKey = okm.copyOfRange(0, 16),
            encryptionKey = okm.copyOfRange(16, 32),
            decryptionNonce = okm.copyOfRange(32, 36),
            encryptionNonce = okm.copyOfRange(36, 40),
        )
        val expected = MiBandCrypto.hmacSha256(sessionKeys.decryptionKey, watchNonce + phone)
        if (!expected.contentEquals(watchHmac)) {
            log(batch, "← auth hmac mismatch (wrong auth key)")
            // 诊断：比对密钥与两侧 hmac，可区分「密钥不是这台手机的」与「该型号认证算法不同」
            log(batch, "  key16=${hexPreview(key16, 8)} 期望=${hexPreview(expected, 16)} 实际=${hexPreview(watchHmac, 16)}")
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
        voiceReadyAt = System.currentTimeMillis() + 5_000L
        log(batch, "auth ok")
        batch.event { listener.onAuthResult(true, "authenticated") }
        sendCommand(clockCommand(), encrypted = true, batch)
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
            type == 1L && subtype == 26L -> handleAuthNonce(command, batch, body)
            type == 1L && subtype == 27L -> handleAuthConfirm(batch)
            type == 2L && subtype == 1L -> handleBattery(command, batch)
            type == 2L && subtype == 2L -> handleDeviceInfo(command, batch)
            type == 2L && subtype == 78L -> log(batch, "← 2/78 device state")
            type == 2L && subtype == 79L -> handleDeviceState(command, batch)
            type == 2L && subtype == 23L -> {}
            type == 8L && subtype == 47L -> handleLiveStats(command, batch)
            type == 8L && subtype == 1L && syncStage == SyncStage.LISTING_TODAY -> handleTodayList(command, batch)
            type == 8L && subtype == 2L && syncStage == SyncStage.LISTING_PAST -> handlePastList(command, batch)
            type == 8L && (subtype == 3L || subtype == 5L) -> {}
            type == 18L && subtype == 0L -> {}
            type == 4L && subtype == 0L -> handleWatchfaceList(command, batch)
            type == 4L && subtype == 1L -> log(batch, "← 4/1 切换表盘回执")
            type == 4L && subtype == 2L -> {
                log(batch, "← 4/2 删除表盘回执，刷新列表")
                requestWatchfaceList()
            }
            type == 4L && subtype == 4L -> handleWatchfaceInstallStatus(command, batch)
            type == 20L && subtype == 0L -> handleQuickAppList(command, batch)
            type == 20L && subtype == 1L -> handleQuickAppPrepare(command, batch)
            type == 20L && subtype == 2L -> handleQuickAppInstallResult(command, batch)
            type == 20L && subtype == 3L -> log(batch, "← 快应用卸载应答")
            type == 22L && subtype == 0L -> handleUploadAck(command, batch)
            type == 2L && subtype == 17L -> handleFindPhone(command, batch)
            type == 2L && subtype == 39L -> handleWorkoutTypes(command, batch)
            type == 7L && subtype == 2L -> {
                log(batch, "← 7/2 手环请求：拒接来电")
                batch.event { listener.onBandRequest("call_reject", "") }
            }
            type == 7L && subtype == 5L -> {
                log(batch, "← 7/5 手环请求：静音来电")
                batch.event { listener.onBandRequest("call_ignore", "") }
            }
            type == 8L && subtype == 26L -> handleWorkoutStatus(command, batch)
            type == 8L && subtype == 30L -> handleWorkoutOpen(command, batch)
            type == MiBandWeatherCodec.TYPE_WEATHER.toLong() -> handleWeatherCommand(command, batch)
            else -> {
                val detail = "$type/$subtype ${hexPreview(body)}"
                log(batch, "← $detail not handled")
                batch.event { listener.onBandRequest("unknown", detail) }
            }
        }
    }

    private fun handleWeatherCommand(command: PbReader, batch: Batch) {
        val subtype = command.varint(2)?.toInt() ?: -1
        val status = command.varint(100)?.toInt()
        val weather = command.message(12)
        when (subtype) {
            MiBandWeatherCodec.SUBTYPE_CURRENT ->
                logWeatherAck(batch, "当前天气", status)
            MiBandWeatherCodec.SUBTYPE_DAILY_FORECAST ->
                logWeatherAck(batch, "每日预报", status)
            MiBandWeatherCodec.SUBTYPE_HOURLY_FORECAST ->
                logWeatherAck(batch, "逐小时预报", status)
            MiBandWeatherCodec.SUBTYPE_ADD_LOCATION ->
                logWeatherAck(batch, "添加天气位置", status)
            MiBandWeatherCodec.SUBTYPE_SET_LOCATIONS ->
                logWeatherAck(batch, "设置天气位置列表", status)
            MiBandWeatherCodec.SUBTYPE_REMOVE_LOCATIONS ->
                logWeatherAck(batch, "删除天气位置", status)
            MiBandWeatherCodec.SUBTYPE_SET_PREFS ->
                logWeatherAck(batch, "温度单位设置", status)
            MiBandWeatherCodec.SUBTYPE_GET_PREFS ->
                logWeatherAck(batch, "读取天气偏好", status)
            MiBandWeatherCodec.SUBTYPE_GET_LOCATIONS -> {
                if (status == 1) {
                    log(batch, "← 10/5 天气位置列表：设备不支持多位置（status=1）")
                } else if (status != null && status != 0) {
                    log(batch, "← 10/5 获取天气位置失败 status=$status")
                } else {
                    val locations = weather?.message(4)?.messages(1).orEmpty()
                    val names = locations.joinToString(",") { it.string(2) ?: it.string(1).orEmpty() }
                    log(batch, "← 10/5 天气位置 ${locations.size} 个" + if (names.isNotBlank()) "：$names" else "")
                }
            }
            MiBandWeatherCodec.SUBTYPE_REQUEST_CONDITIONS -> {
                if (status != null && status != 0) {
                    log(batch, "← 10/3 手环请求天气但状态异常 status=$status")
                    return
                }
                val loc = weather?.message(5)
                val code = loc?.string(1)?.takeIf { it.isNotBlank() }
                val name = loc?.string(2)?.takeIf { it.isNotBlank() }
                log(batch, "← 10/3 手环请求天气：${name ?: code ?: "当前位置"}")
                batch.event { listener.onWeatherRequested(code, name) }
            }
            else -> log(batch, "← 10/$subtype 天气命令 status=${status ?: "无"}")
        }
    }

    private fun logWeatherAck(batch: Batch, label: String, status: Int?) {
        val result = when (status) {
            null -> "已收到"
            0 -> "成功"
            1 -> "设备不支持"
            else -> "失败(status=$status)"
        }
        log(batch, "← 10 天气回执：$label $result")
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

    private fun handleDeviceState(command: PbReader, batch: Batch) {
        val system = command.message(4) ?: return
        val basic = system.message(48)
        val state = system.message(49)
        val charging: Long? = basic?.varint(1) ?: state?.varint(1)
        val worn: Long? = basic?.varint(3) ?: state?.varint(2)
        val asleep: Long? = basic?.varint(4) ?: state?.varint(3)
        val battery: Long? = basic?.varint(2)
        log(
            batch,
            "← 2/79 状态：充电=$charging 佩戴=$worn 睡眠=$asleep" +
                (battery?.let { " 电量=$it" } ?: ""),
        )
        batch.event {
            listener.onDeviceState(BandDeviceState(
                worn = worn?.let { it == 1L },
                asleep = asleep?.let { it == 1L },
            ))
        }
    }

    private fun handleWatchfaceList(command: PbReader, batch: Batch) {
        val watchfaceRoot = command.message(6) ?: return
        val list = watchfaceRoot.message(1) ?: return
        val watchfaces = list.messages(1).map { item ->
            BandWatchface(
                id = item.string(1) ?: "",
                name = item.string(2) ?: "",
                active = item.varint(3) == 1L,
                canDelete = item.varint(4) == 1L,
            )
        }
        log(batch, "← 表盘列表 ${watchfaces.size} 个")
        watchfaces.firstOrNull()?.let {
            log(batch, "  首个：${it.name.ifBlank { it.id }} active=${it.active} 删除=${it.canDelete}")
        }
        batch.event { listener.onWatchfaces(watchfaces) }
    }

    /** 手环 PrepareStatus 枚举（wear_common.proto）对应的可读说明。 */
    private fun prepareStatusName(status: Long): String = when (status) {
        0L -> "READY"
        1L -> "BUSY"
        2L -> "DUPLICATED"
        3L -> "LOW_STORAGE"
        4L -> "LOW_BATTERY"
        5L -> "DOWNGRADE"
        6L -> "OP_NOT_SUPPORT"
        7L -> "EXCEED_QUANTITY_LIMIT"
        8L -> "NETWORK_ERROR"
        255L -> "FAILED"
        else -> "UNKNOWN"
    }

    private fun prepareStatusMessage(status: Long): String = when (status) {
        1L -> "手环正忙（BUSY），请稍后重试"
        2L -> "该表盘/快应用已安装过，请勿重复安装"
        3L -> "手环存储空间不足（LOW_STORAGE），请先删除不用的表盘或快应用"
        4L -> "手环电量过低（LOW_BATTERY），请充电后重试"
        5L -> "版本降级被拒绝（DOWNGRADE），可能是表盘 ID 冲突"
        6L -> "手环不支持该操作（OP_NOT_SUPPORT）"
        7L -> "手环内资源数量已达上限（EXCEED_QUANTITY_LIMIT），请删除部分资源"
        8L -> "手环网络错误（NETWORK_ERROR）"
        255L -> "安装失败（FAILED），请重试"
        else -> "设备拒绝安装（status=$status）"
    }

    private fun handleWatchfaceInstallStatus(command: PbReader, batch: Batch) {
        val watchface = command.message(6) ?: return
        val status = watchface.varint(5) ?: 0L
        val pending = pendingInstall
        if (pending == null || pending.kind != InstallKind.WATCHFACE) {
            log(batch, "← 表盘安装回执，但本地无待安装任务")
            return
        }
        if (status != 0L) {
            cancelInstallTimeout()
            log(batch, "← 表盘安装被拒绝，status=$status（${prepareStatusName(status)}）")
            pendingInstall = null
            val reason = prepareStatusMessage(status)
            batch.event { listener.onWatchfaceInstallFinished(false, reason) }
            return
        }
        log(batch, "← 表盘安装准备完成，开始上传资源")
        scheduleInstallTimeout(pending, 60_000L, "表盘资源上传/安装超时")
        requestUpload(pending, batch)
    }

    private fun handleQuickAppPrepare(command: PbReader, batch: Batch) {
        val pending = pendingInstall
        if (pending == null || pending.kind != InstallKind.QUICK_APP) {
            log(batch, "← 快应用安装准备响应，但本地无待安装任务")
            return
        }
        val response = command.message(22)?.message(3)
        val status = response?.varint(1) ?: 0L
        val slice = response?.varint(2)
        if (status != 0L) {
            cancelInstallTimeout()
            log(batch, "← 快应用安装准备失败，status=$status（${prepareStatusName(status)}）")
            pendingInstall = null
            batch.event { listener.onQuickAppInstallFinished(false, prepareStatusMessage(status)) }
            return
        }
        log(batch, "← 快应用安装准备完成" + (slice?.let { "，slice=$it" } ?: ""))
        scheduleInstallTimeout(pending, 60_000L, "快应用资源上传/安装超时")
        requestUpload(pending, batch)
    }

    private fun handleQuickAppInstallResult(command: PbReader, batch: Batch) {
        val pending = pendingInstall
        if (pending == null || pending.kind != InstallKind.QUICK_APP) {
            log(batch, "← 快应用安装结果，但本地无待安装任务")
            return
        }
        val code = command.message(22)?.message(4)?.varint(1)
        cancelInstallTimeout()
        quickAppTimeout?.cancel()
        quickAppTimeout = null
        pendingInstall = null
        if (code == 0L) {
            log(batch, "← 快应用安装成功 ${pending.id}")
            batch.event { listener.onQuickAppInstallFinished(true, "快应用安装完成") }
            enqueueOrSend(listQuickAppsCommand(), batch)
        } else {
            log(batch, "← 快应用安装失败 code=$code")
            batch.event { listener.onQuickAppInstallFinished(false, "快应用安装失败（code=$code）") }
        }
    }

    private fun handleQuickAppList(command: PbReader, batch: Batch) {
        val thirdparty = command.message(22)
        val list = thirdparty?.message(1)
        if (list == null) {
            log(batch, "← 20/0 响应（非快应用列表）")
            return
        }
        val apps = list.messages(1).mapNotNull { info ->
            val id = info.string(1)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = info.string(5)?.takeIf { it.isNotBlank() } ?: id
            BandInstalledApp(id = id, name = name, sha = info.bytes(2) ?: ByteArray(0))
        }
        val packages = apps.map { it.id }
        log(batch, "← 快应用列表 ${apps.size} 个" + if (packages.isNotEmpty()) "：${packages.joinToString()}" else "")
        batch.event { listener.onQuickApps(apps) }
        val deleting = deletingQuickAppId
        if (deleting != null) {
            quickAppTimeout?.cancel()
            quickAppTimeout = null
            deletingQuickAppId = null
            val removed = deleting !in packages
            if (removed) {
                log(batch, "← 快应用已卸载 $deleting")
                batch.event { listener.onQuickAppUninstallFinished(true, deleting, "快应用已卸载") }
            } else {
                log(batch, "← 卸载后列表仍包含 $deleting")
                batch.event { listener.onQuickAppUninstallFinished(false, deleting, "快应用卸载失败") }
            }
        }
        val pending = pendingInstall
        if (pending != null && pending.kind == InstallKind.QUICK_APP) {
            cancelInstallTimeout()
            quickAppTimeout?.cancel()
            quickAppTimeout = null
            pendingInstall = null
            if (pending.id in packages) {
                log(batch, "← 已确认快应用安装：${pending.id}")
                batch.event { listener.onQuickAppInstallFinished(true, "快应用安装完成") }
            } else {
                log(batch, "← 快应用列表未包含 ${pending.id}")
                batch.event { listener.onQuickAppInstallFinished(false, "快应用未安装成功") }
            }
        }
    }

    private fun handleUploadAck(command: PbReader, batch: Batch) {
        val pending = pendingInstall ?: run {
            log(batch, "← 数据上传回执，但本地无待安装任务")
            return
        }
        val upload = command.message(24) ?: return
        val ack = upload.message(2) ?: return
        val unknown2 = ack.varint(2) ?: 0L
        val resumePosition = ack.varint(4) ?: 0L
        uploadChunkSize = ack.varint(5)?.toInt()?.coerceIn(256, 4096) ?: 2048
        if (unknown2 != 0L || resumePosition != 0L) {
            log(batch, "← 上传回执异常：unknown2=$unknown2 resume=$resumePosition")
            cancelInstallTimeout()
            val kind = pending.kind
            pendingInstall = null
            batch.event {
                if (kind == InstallKind.QUICK_APP) {
                    listener.onQuickAppInstallFinished(false, "上传握手失败")
                } else {
                    listener.onWatchfaceInstallFinished(false, "上传握手失败")
                }
            }
            return
        }
        log(batch, "← 上传握手完成，chunkSize=$uploadChunkSize")
        scheduleInstallTimeout(
            pending,
            if (pending.kind == InstallKind.WATCHFACE) 60_000L else 30_000L,
            "资源上传超时",
        )
        doUpload(pending, batch)
    }

    private fun handleFindPhone(command: PbReader, batch: Batch) {
        val system = command.message(4) ?: return
        val find = system.varint(5) ?: 0L
        val start = find == 0L
        log(batch, "← 手环请求查找手机：${if (start) "开始响铃" else "停止响铃"}")
        batch.event { listener.onFindPhone(start) }
    }

    private fun requestUpload(pending: PendingInstall, batch: Batch) {
        val md5 = MessageDigest.getInstance("MD5").digest(pending.bytes)
        val request = PbWriter()
            .varint(1, pending.dataType)
            .bytes(2, md5)
            .varint(3, pending.bytes.size)
        val upload = PbWriter().message(1, request)
        val command = PbWriter()
            .varint(1, 22)
            .varint(2, 0)
            .message(24, upload)
        val label = if (pending.kind == InstallKind.WATCHFACE) "表盘" else "快应用"
        log(batch, "→ 请求上传${label}资源 ${pending.bytes.size}B（type=${pending.dataType}）")
        sendCommand(command.toByteArray(), encrypted = true, batch)
    }

    private fun doUpload(pending: PendingInstall, batch: Batch) {
        val md5 = MessageDigest.getInstance("MD5").digest(pending.bytes)
        val inner = ByteArray(2 + 16 + 4 + pending.bytes.size)
        inner[0] = 0
        inner[1] = pending.dataType.toByte()
        System.arraycopy(md5, 0, inner, 2, 16)
        writeLe32(inner, 18, pending.bytes.size)
        System.arraycopy(pending.bytes, 0, inner, 22, pending.bytes.size)
        val crc = MiBandCrypto.crc32(inner)
        val payload = ByteArray(inner.size + 4)
        System.arraycopy(inner, 0, payload, 0, inner.size)
        writeLe32(payload, inner.size, crc.toInt())

        val partSize = (uploadChunkSize - 4).coerceAtLeast(64)
        val totalParts = ((payload.size + partSize - 1) / partSize).coerceAtLeast(1)
        for (index in 0 until totalParts) {
            val start = index * partSize
            val end = minOf(start + partSize, payload.size)
            val chunk = ByteArray(4 + end - start)
            writeLe16(chunk, 0, totalParts)
            writeLe16(chunk, 2, index + 1)
            System.arraycopy(payload, start, chunk, 4, end - start)
            sendDataChunk(chunk, batch)
            val percent = ((index + 1) * 100 / totalParts).coerceIn(0, 100)
            batch.event {
                if (pending.kind == InstallKind.WATCHFACE) {
                    listener.onWatchfaceInstallProgress(percent)
                } else {
                    listener.onQuickAppInstallProgress(percent)
                }
            }
        }

        if (pending.kind == InstallKind.WATCHFACE) {
            cancelInstallTimeout()
            log(batch, "← 表盘资源上传完成 ${totalParts}/${totalParts}")
            pendingInstall = null
            batch.event { listener.onWatchfaceInstallFinished(true, "表盘上传完成") }
            runBatch { finishBatch ->
                setWatchfaceLocked(pending.id, finishBatch)
                requestWatchfaceListLocked(finishBatch)
            }
            return
        }

        log(batch, "← 快应用资源上传完成 ${totalParts}/${totalParts}，等待手环确认")
        scheduleQuickAppListFallback(pending.id)
    }

    /**
     * 安装看门狗：设备不回执或上传停滞时清掉 pendingInstall 并回调失败，
     * 避免 UI 永远停在「安装中」、后续安装一直被「正在安装其他资源」阻塞。
     */
    private fun scheduleInstallTimeout(pending: PendingInstall, delayMs: Long, label: String) {
        installTimeout?.cancel()
        val timer = Timer("MiBandInstallTimeout", true)
        installTimeout = timer
        timer.schedule(
            object : TimerTask() {
                override fun run() {
                    runBatch { batch ->
                        val current = pendingInstall
                        if (current === pending) {
                            log(batch, "安装超时：$label")
                            pendingInstall = null
                            installTimeout?.cancel()
                            installTimeout = null
                            if (current.kind == InstallKind.WATCHFACE) {
                                batch.event { listener.onWatchfaceInstallFinished(false, "安装超时，请检查手环连接后重试") }
                            } else {
                                batch.event { listener.onQuickAppInstallFinished(false, "快应用安装超时") }
                            }
                        }
                    }
                }
            },
            delayMs,
        )
    }

    private fun cancelInstallTimeout() {
        installTimeout?.cancel()
        installTimeout = null
    }

    private fun scheduleQuickAppListFallback(packageName: String) {
        quickAppTimeout?.cancel()
        val timer = Timer("MiBandQuickAppResult", true)
        quickAppTimeout = timer
        timer.schedule(
            object : TimerTask() {
                override fun run() {
                    runBatch { batch ->
                        val pending = pendingInstall
                        if (pending != null && pending.kind == InstallKind.QUICK_APP && pending.id == packageName) {
                            log(batch, "未收到快应用安装结果，查询已安装快应用列表")
                            enqueueOrSend(listQuickAppsCommand(), batch)
                        }
                    }
                }
            },
            10_000L,
        )
    }

    private fun scheduleQuickAppListQuery(delayMs: Long, label: String) {
        quickAppTimeout?.cancel()
        val timer = Timer("MiBandQuickAppList", true)
        quickAppTimeout = timer
        timer.schedule(
            object : TimerTask() {
                override fun run() {
                    runBatch { batch ->
                        if (!closed) {
                            log(batch, label)
                            enqueueOrSend(listQuickAppsCommand(), batch)
                        }
                    }
                }
            },
            delayMs,
        )
    }

    private fun listQuickAppsCommand(): ByteArray =
        PbWriter().varint(1, 20).varint(2, 0).toByteArray()

    private fun setWatchfaceLocked(id: String, batch: Batch) {
        val watchface = PbWriter().string(2, id)
        val command = PbWriter()
            .varint(1, 4)
            .varint(2, 1)
            .message(6, watchface)
        enqueueOrSend(command.toByteArray(), batch)
    }

    private fun requestWatchfaceListLocked(batch: Batch) {
        enqueueOrSend(simpleCommand(4, 0), batch)
    }

    private fun sendDataChunk(chunk: ByteArray, batch: Batch) {
        when (transport.kind) {
            BandChannelKind.V1 -> v1Step(BandV1Channel.UPLOAD, { it.send(chunk) }, batch)
            BandChannelKind.SPP_V1 -> batch.write(
                MiBandSppV1.encode(
                    channel = MiBandSppV1.CHANNEL_MASS,
                    opCode = MiBandSppV1.OPCODE_SEND,
                    serial = sppV1Serial++,
                    dataType = MiBandSppV1.DATA_TYPE_PLAIN,
                    payload = chunk,
                ),
                BandV1Channel.CMD_WRITE,
            )
            else -> {
                val payload = ByteArray(2 + chunk.size)
                payload[0] = CHANNEL_DATA.toByte()
                payload[1] = OPCODE_PLAIN.toByte()
                System.arraycopy(chunk, 0, payload, 2, chunk.size)
                val frame = encodeFrame(SppFrameType.DATA, seq, payload)
                sentFrames[seq] = frame
                batch.write(frame, BandV1Channel.CMD_WRITE)
                seq = (seq + 1) and 0xFF
            }
        }
    }

    private fun writeLe16(out: ByteArray, offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun writeLe32(out: ByteArray, offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        out[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        out[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun handleWorkoutTypes(command: PbReader, batch: Batch) {
        val system = command.message(4) ?: return
        val types = system.message(14) ?: return
        val workoutTypes = types.messages(1).map { item ->
            BandWorkoutType(
                type = (item.varint(1) ?: 0L).toInt(),
                unknown2 = item.varint(2)?.toInt(),
            )
        }
        log(batch, "← 运动类型 ${workoutTypes.size} 个")
        batch.event { listener.onWorkoutTypes(workoutTypes) }
    }

    private fun handleWorkoutStatus(command: PbReader, batch: Batch) {
        val health = command.message(10) ?: return
        val status = health.message(20) ?: return
        val workout = BandWorkoutStatus(
            sport = (status.varint(3) ?: 0L).toInt(),
            state = (status.varint(4) ?: 0L).toInt(),
            timestampSec = status.varint(1) ?: 0L,
            fileIds = status.bytes(5) ?: ByteArray(0),
        )
        log(batch, "← 运动状态：类型=${workout.sport} 状态=${workout.state}")
        batch.event { listener.onWorkoutStatus(workout) }
    }

    private fun handleWorkoutOpen(command: PbReader, batch: Batch) {
        val health = command.message(10) ?: return
        health.message(26)?.let { reply ->
            log(batch, "← 运动开启回执：状态=${reply.varint(1) ?: 0}")
        }
        val open = health.message(25) ?: return
        val sport = (open.varint(1) ?: 0L).toInt()
        val unknown2 = open.varint(2)?.toInt()
        log(batch, "← 手环请求开启运动：类型=$sport")
        batch.event { listener.onWorkoutOpenRequested(sport, unknown2) }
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
        todayIds.forEachIndexed { index, id ->
            log(
                batch,
                "← today #${index} id=${id.hex} kind=${MiBandActivity.kindOf(id)} type=${id.type} subtype=${id.subtype} detail=${id.detailType} version=${id.version} ts=${id.timestampSec}",
            )
        }
        log(batch, "← today ${todayIds.size} file(s); → past list")
        syncStage = SyncStage.LISTING_PAST
        sendCommand(activityListCommand(today = false), encrypted = true, batch)
    }

    private fun handlePastList(command: PbReader, batch: Batch) {
        val past = MiBandActivity.parseFileIdList(activityFileIdBytes(command))
        past.forEachIndexed { index, id ->
            log(
                batch,
                "← past #${index} id=${id.hex} kind=${MiBandActivity.kindOf(id)} type=${id.type} subtype=${id.subtype} detail=${id.detailType} version=${id.version} ts=${id.timestampSec}",
            )
        }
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

    private fun acceptActivityFile(data: ByteArray, batch: Batch): ActivityFileId? {
        val got = MiBandActivity.parseFileIdPrefix(data) ?: return null
        log(batch, "← file ${got.hex} (${data.size} bytes)")
        fileQueue.removeAll { it == got }
        if (!receivedFiles.add(got)) return got
        val parsed = MiBandActivity.parseFile(data)
        val sleepSummary = parsed.toBandSleep()
        if (parsed.error != null) {
            log(batch, "file ${got.hex} not parsed: ${parsed.error}; warnings=${parsed.warnings}")
        } else {
            log(
                batch,
                "file ${got.hex} parsed: kind=${parsed.kind} body=${parsed.payloadLength} sleepStages=${parsed.sleepStages != null} sleepDetails=${parsed.sleepDetails != null} sleepMinutes=${sleepSummary?.totalMinutes} warnings=${parsed.warnings}",
            )
            parsed.toBandDaily()?.let { dailySummaries.add(it) }
            sleepSummary?.let { sleepSummaries.add(it) }
            manualHeartRates.addAll(parsed.manualHeartRates())
            dailyHeartRates.addAll(parsed.dailyHeartRates())
        }
        return got
    }

    private fun receiveActivityChunk(packet: ByteArray, batch: Batch) {
        if (syncStage != SyncStage.FETCHING) {
            val total = if (packet.size >= 2) (packet[0].toUByte().toInt() or (packet[1].toUByte().toInt() shl 8)) else -1
            val num = if (packet.size >= 4) (packet[2].toUByte().toInt() or (packet[3].toUByte().toInt() shl 8)) else -1
            val prefix = packet.copyOfRange(0, minOf(11, packet.size)).toHex()
            if (total == 1 && num == 1 && packet.size >= 8) {
                acceptActivityFile(packet.copyOfRange(4, packet.size), batch)
            } else {
                log(batch, "← activity packet outside sync (${packet.size}B) chunk=$num/$total prefix=$prefix")
            }
            return
        }
        val expected = currentFile ?: return
        when (val result = assembler.add(packet)) {
            is MiBandActivity.AssemblyResult.NeedMore -> {}
            is MiBandActivity.AssemblyResult.Complete -> {
                val got = acceptActivityFile(result.file, batch) ?: expected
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
            dailyHeartRates = dailyHeartRates.toList(),
        )
        dailySummaries.clear()
        sleepSummaries.clear()
        manualHeartRates.clear()
        dailyHeartRates.clear()
        batch.event { listener.onActivityData(data) }
    }

    // ------------------------------------------------------------------
    // 命令编码
    // ------------------------------------------------------------------

    private fun simpleCommand(type: Int, subtype: Int): ByteArray =
        PbWriter().varint(1, type).varint(2, subtype).toByteArray()

    private fun clockCommand(): ByteArray {
        val now = Calendar.getInstance()
        val tz = TimeZone.getDefault()
        val zoneOffset = now.get(Calendar.ZONE_OFFSET) / 1000 / 60 / 15
        val dstOffset = now.get(Calendar.DST_OFFSET) / 1000 / 60 / 15
        val date = PbWriter()
            .varint(1, now.get(Calendar.YEAR))
            .varint(2, now.get(Calendar.MONTH) + 1)
            .varint(3, now.get(Calendar.DAY_OF_MONTH))
        val time = PbWriter()
            .varint(1, now.get(Calendar.HOUR_OF_DAY))
            .varint(2, now.get(Calendar.MINUTE))
            .varint(3, now.get(Calendar.SECOND))
            .varint(4, now.get(Calendar.MILLISECOND))
        val timezone = PbWriter()
            .sint(1, zoneOffset.toLong())
            .sint(2, dstOffset.toLong())
            .string(3, tz.id)
        val clock = PbWriter()
            .message(1, date)
            .message(2, time)
            .message(3, timezone)
            .bool(4, false)
        val system = PbWriter().message(4, clock)
        return PbWriter()
            .varint(1, 2)
            .varint(2, 3)
            .message(4, system)
            .toByteArray()
    }

    private fun nonceCommand(phoneNonce: ByteArray): ByteArray {
        val verify = PbWriter().bytes(1, phoneNonce)
        val account = PbWriter().message(30, verify)
        return PbWriter().varint(1, 1).varint(2, 26).message(3, account).toByteArray()
    }

    private fun buildConfirmCommand(keys: SessionKeys, phoneNonce: ByteArray, watchNonce: ByteArray): ByteArray {
        // AuthDeviceInfo：unknown1=0，phoneApiLevel=SDK 版本，phoneName=机型，unknown3=224，region=两位语言码。
        val region = Locale.getDefault().language.take(2).uppercase(Locale.ROOT)
        val deviceInfo = PbWriter()
            .varint(1, 0)
            .float(2, Build.VERSION.SDK_INT.toFloat())
            .string(3, Build.MODEL ?: "StickyKee")
            .varint(4, 224)
            .string(5, region)
        val ccmNonce = keys.encryptionNonce + ByteArray(8)
        val proof = MiBandCrypto.hmacSha256(keys.encryptionKey, phoneNonce + watchNonce)
        val encryptedDeviceInfo = MiBandCrypto.aesCcmEncrypt(
            keys.encryptionKey,
            ccmNonce,
            deviceInfo.toByteArray(),
            4,
        )
        val confirm = PbWriter().bytes(1, proof).bytes(2, encryptedDeviceInfo)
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
        const val CHANNEL_PROTOBUF = 1
        const val CHANNEL_DATA = 2
        const val CHANNEL_ACTIVITY = 5
        const val OPCODE_PLAIN = 1
        const val OPCODE_ENCRYPTED = 2

        /** AstroBox 安装快应用时固定下发的版本标记。 */
        const val QUICK_APP_INSTALL_VERSION = 114514
    }
}
