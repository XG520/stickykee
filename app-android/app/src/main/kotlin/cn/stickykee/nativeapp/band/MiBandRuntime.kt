package cn.stickykee.nativeapp.band

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Vibrator
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat
import cn.stickykee.nativeapp.common.api.AssistantUser
import cn.stickykee.nativeapp.common.api.ImApi
import cn.stickykee.nativeapp.band.protocol.BandActivityData
import cn.stickykee.nativeapp.band.protocol.BandBattery
import cn.stickykee.nativeapp.band.protocol.BandChannelKind
import cn.stickykee.nativeapp.band.protocol.BandDeviceInfo
import cn.stickykee.nativeapp.band.protocol.BandDeviceState
import cn.stickykee.nativeapp.band.protocol.BandLiveStats
import cn.stickykee.nativeapp.band.protocol.BandWatchface
import cn.stickykee.nativeapp.band.protocol.BandWorkoutStatus
import cn.stickykee.nativeapp.band.protocol.BandWorkoutType
import cn.stickykee.nativeapp.band.protocol.BandWorkoutLocationPoint
import cn.stickykee.nativeapp.band.protocol.MiBandWorkoutProtocol
import cn.stickykee.nativeapp.band.protocol.BandSleepSummary
import cn.stickykee.nativeapp.band.protocol.SleepStage
import cn.stickykee.nativeapp.common.band.BluetoothReconnectController
import cn.stickykee.nativeapp.common.band.BluetoothReconnectState
import cn.stickykee.nativeapp.common.band.BluetoothReconnectStatus
import cn.stickykee.nativeapp.common.band.BluetoothReconnectPolicy
import cn.stickykee.nativeapp.common.band.PairedBandDevice
import cn.stickykee.nativeapp.common.band.ReconnectScheduler
import cn.stickykee.nativeapp.common.band.ReconnectTarget
import cn.stickykee.nativeapp.common.band.ReconnectTargetResolution
import cn.stickykee.nativeapp.common.band.SavedBandDevice
import cn.stickykee.nativeapp.common.health.SleepQualityAnalyzer
import cn.stickykee.nativeapp.common.health.SleepQualityReport
import cn.stickykee.nativeapp.common.health.SleepRawSample
import cn.stickykee.nativeapp.common.health.SleepStageId
import cn.stickykee.nativeapp.common.util.BandUpdateFrequencyPolicy
import cn.stickykee.nativeapp.common.weather.BandWeatherFormatter
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import cn.stickykee.nativeapp.band.protocol.BandRawTransport
import cn.stickykee.nativeapp.band.protocol.BandV1Channel
import cn.stickykee.nativeapp.band.protocol.BandInstalledApp
import cn.stickykee.nativeapp.band.protocol.MiBandQuickAppFile
import cn.stickykee.nativeapp.band.protocol.MiBandSession
import cn.stickykee.nativeapp.band.protocol.MiBandWatchfaceFile
import cn.stickykee.nativeapp.band.gnss.GnssEphemerisRepository
import cn.stickykee.nativeapp.band.gnss.GnssEphemerisStatus
import cn.stickykee.nativeapp.band.gnss.GnssVisibilityCalculator
import cn.stickykee.nativeapp.service.BandSensorReporter
import cn.stickykee.nativeapp.service.MiBandService
import cn.stickykee.nativeapp.service.NotificationService
import cn.stickykee.nativeapp.service.PhoneRingOverlay
import cn.stickykee.nativeapp.ui.weather.WeatherRepository
import cn.stickykee.nativeapp.ui.weather.WeatherThemeStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import android.net.Uri
import android.media.AudioManager
import android.media.RingtoneManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue

/**
 * 小米手环直连运行时（模拟「小米运动健康」的 BLE 客户端角色）：
 * 扫描 FE95 服务 → 连接 → 按固件选择 BLE V2（005E/005F）或 V1（0051/0052/0053）通道 →
 * 用 auth key 认证 → 读取电量 / 实时步数心率卡路里 / 活动文件（步数、睡眠等）。
 *
 * 协议细节在 `band.protocol` 包（参考 cobanov/freeband 的 MIT 实现与 Gadgetbridge 协议说明）。
 * 手环同一时刻只能被一个中心连接，使用时需停用「小米运动健康」，但不要在其中解绑设备，
 * 否则 auth key 会失效。
 */
object MiBandRuntime {

    private const val SERVICE_FE95 = "0000fe95-0000-1000-8000-00805f9b34fb"
    private val UUID_SERVICE = UUID.fromString(SERVICE_FE95)
    private val UUID_V1_CMD_READ = UUID.fromString("00000051-0000-1000-8000-00805f9b34fb")
    private val UUID_V1_CMD_WRITE = UUID.fromString("00000052-0000-1000-8000-00805f9b34fb")
    private val UUID_V1_ACTIVITY = UUID.fromString("00000053-0000-1000-8000-00805f9b34fb")
    private val UUID_V1_UPLOAD = UUID.fromString("00000055-0000-1000-8000-00805f9b34fb")
    private val UUID_V2_RX = UUID.fromString("0000005e-0000-1000-8000-00805f9b34fb")
    private val UUID_V2_TX = UUID.fromString("0000005f-0000-1000-8000-00805f9b34fb")
    private val UUID_CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private val SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")

    private const val CONNECT_TIMEOUT_MS = 15_000L
    private const val SCAN_TIMEOUT_MS = 20_000L
    private const val SYNC_INTERVAL_MS = 30 * 60 * 1000L
    private const val MAX_HEART_SAMPLES = 30
    // 连接活性监测：长时间收不到任何上行数据时先探测，仍无响应则重建连接，避免「假已连接」。
    // 心跳周期由 5s 放宽到 30s（仅维持会话活性，不改变任何数据上报/实时流频率），减少 BLE 唤醒。
    private const val HEARTBEAT_INTERVAL_MS = 30_000L
    private const val HEALTH_CHECK_MS = 15_000L
    private const val RX_IDLE_PROBE_MS = 35_000L
    private const val RX_STALE_MS = 75_000L

    enum class Phase { IDLE, SCANNING, CONNECTING, AUTHENTICATING, CONNECTED, SYNCING, ERROR }

    data class FoundDevice(val address: String, val name: String, val rssi: Int)

    data class UiState(
        val phase: Phase = Phase.IDLE,
        val statusText: String = "未连接",
        val scanResults: List<FoundDevice> = emptyList(),
        val savedDevices: List<MiBandSavedDevice> = emptyList(),
        val activeModel: MiBandModel = MiBandModel.GENERIC,
        val connectedName: String = "",
        val connectedAddress: String = "",
        val cache: MiBandCache = MiBandCache(),
        val watchfaces: List<BandWatchface> = emptyList(),
        val workoutTypes: List<BandWorkoutType> = emptyList(),
        val workoutStatus: BandWorkoutStatus? = null,
        val watchfaceInstalling: Boolean = false,
        val watchfaceInstallingId: String = "",
        val watchfaceDeletingId: String = "",
        val watchfaceInstallProgress: Int = 0,
        val watchfaceInstallMessage: String = "",
        val quickAppInstalling: Boolean = false,
        val quickAppInstallProgress: Int = 0,
        val quickAppInstallMessage: String = "",
        val quickApps: List<BandInstalledApp> = emptyList(),
        val heartSamples: List<Pair<Long, Int>> = emptyList(),
        val phoneRinging: Boolean = false,
        val logs: List<String> = emptyList(),
        val updateIntervalSec: Int = BandUpdateFrequencyPolicy.DEFAULT_SECONDS,
        val gnss: GnssEphemerisStatus = GnssEphemerisStatus(),
    )

    private val main = Handler(Looper.getMainLooper())
    private val sleepReportJson = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val reconnectScheduler = object : ReconnectScheduler {
        override fun schedule(delayMs: Long, action: () -> Unit): () -> Unit {
            val runnable = Runnable { action() }
            main.postDelayed(runnable, delayMs)
            return { main.removeCallbacks(runnable) }
        }
    }
    private val reconnectListener = object : BluetoothReconnectController.Listener {
        override fun onStartAttempt(target: ReconnectTarget, attempt: Int, isRetry: Boolean) {
            startBluetoothReconnectAttempt(target, attempt, isRetry)
        }

        override fun onCancelAttempt(reason: String) {
            cancelBluetoothReconnectAttempt(reason)
        }

        override fun onStatusChanged(status: BluetoothReconnectStatus) {
            applyBluetoothReconnectStatus(status)
        }

        override fun onFeedback(message: String, success: Boolean) {
            log(message)
            toast(message)
        }
    }
    private val bluetoothReconnectController = BluetoothReconnectController(reconnectScheduler).also {
        it.listener = reconnectListener
    }
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    private var appContext: Context? = null
    @Volatile
    private var gatt: BluetoothGatt? = null
    private var socket: BluetoothSocket? = null
    private var socketIn: InputStream? = null
    private var socketOut: OutputStream? = null
    private var sppReaderThread: Thread? = null
    private var sppWriterThread: Thread? = null
    private val sppWriteQueue = LinkedBlockingQueue<ByteArray>()
    private var sppBuffer = ByteArray(0)
    private var sppConnecting = false
    @Volatile private var sppConnectingSocket: BluetoothSocket? = null
    private var sppUseV2 = false
    private var sppSessionStarted = false
    private var session: MiBandSession? = null
    private var transport: GattTransport? = null
    private var sppTransport: SppTransport? = null
    private var scanned = LinkedHashMap<String, FoundDevice>()
    @Volatile private var scanCallback: ScanCallback? = null
    private var connectingAddress = ""
    @Volatile private var mtu = 23
    @Volatile private var authenticated = false
    private enum class ResourceKind { WATCHFACE, QUICK_APP }
    private data class PendingResource(
        val kind: ResourceKind,
        val id: String,
        val name: String,
        val bytes: ByteArray,
        val versionCode: Int = 0,
    )
    private var pendingResource: PendingResource? = null
    private var manualDisconnect = false
    /** 密钥不匹配时置位：停止通知/服务回调触发的自动重连，避免反复抢连手环、把官方 App 挤掉线。 */
    @Volatile private var authFailed = false
    @Volatile private var closed = false
    private var reconnectAttempts = 0
    private var autoSyncRunnable: Runnable? = null
    private var heartbeatRunnable: Runnable? = null
    private var healthRunnable: Runnable? = null
    private val weatherSyncLock = Any()
    @Volatile private var weatherSyncInFlight = false
    @Volatile private var weatherSyncQueued = false
    @Volatile private var weatherRetryAttempt = 0
    @Volatile private var weatherRetryRunnable: Runnable? = null
    private const val MAX_WEATHER_RETRIES = 2
    private const val WEATHER_RETRY_DELAY_FIRST_MS = 3_000L
    private const val WEATHER_RETRY_DELAY_SECOND_MS = 8_000L
    @Volatile private var lastRxAt = 0L
    @Volatile private var probeSentAt = 0L
    // 数据更新频率：手环实时流常开，手机端按配置档位节流接收、落盘与上报（详见 BandUpdateFrequencyPolicy）。
    @Volatile private var lastLiveAcceptAt = 0L
    @Volatile private var lastLiveStatsAt = 0L
    @Volatile private var liveStreamOn = false
    private var liveKeepaliveRunnable: Runnable? = null
    private const val LIVE_KEEPALIVE_MS = 30_000L
    /** 连续多久没收到实时帧才补发开启命令，健康流不再每 30 秒重复下发。 */
    private const val LIVE_KEEPALIVE_SILENCE_MS = 20_000L
    private var connectTimeout: Runnable? = null
    private var reconnectRunnable: Runnable? = null
    private var phoneRingtone: android.media.Ringtone? = null
    private var phoneRingStopRunnable: Runnable? = null
    @Volatile private var phoneRingingActive = false
    private var assistantFallback: (() -> Unit)? = null
    @Volatile private var assistantApi: ImApi? = null
    @Volatile private var assistantRunning = false
    private var lastAssistantAt = 0L

    // 同一条通知可能同时从系统通知监听（如 HA Companion）和 App 的 notify_apk 事件到达，
    // 这里按标题+正文在短窗口内去重，避免手环上出现两条相同提醒。
    private val recentPhoneNotifyAt = HashMap<String, Long>()
    private const val PHONE_NOTIFY_DEDUPE_MS = 20_000L

    // ---------- 手环运动 GPS 辅助（WorkoutOpenWatch / WorkoutOpenReply / WorkoutLocation） ----------
    private var workoutGpsAssist: WorkoutGpsAssist? = null
    private var workoutGpsTimeout: Runnable? = null
    private var workoutGpsStarted = false
    private var workoutGpsFixAcquired = false
    private var workoutStarted = false
    private var workoutGpsPointCount = 0
    private var workoutGpsSendFailedLogged = false
    private var pendingWorkoutOpenSport: Int? = null
    private var lastWorkoutGpsLocation: Location? = null
    private var lastWorkoutRepeatReplyLogAt = 0L
    // 实时流策略：应用在前台且手环页可见、或运动中常开；其余时间按档位开窗采样。
    @Volatile private var liveUiVisible = false
    @Volatile private var appInForeground = false
    private var backgroundSampleRunnable: Runnable? = null
    private var backgroundSampleStopRunnable: Runnable? = null
    private const val BACKGROUND_SAMPLE_WINDOW_MS = 12_000L
    private const val BACKGROUND_SAMPLE_MIN_INTERVAL_SEC = 60
    private const val WORKOUT_GPS_OPEN_TIMEOUT_MS = 30_000L
    // 手环不在线时的重连退避：5s → 10s → 20s → 40s → 60s 封顶，避免每 10 秒无限 RFCOMM 寻呼。
    private const val RECONNECT_BASE_DELAY_MS = 5_000L
    private const val RECONNECT_MAX_DELAY_MS = 60_000L
    private const val RECONNECT_MAX_SHIFT = 4

    // ---------- 星历（GPS 历书）子系统 ----------
    private var gnssRepository: GnssEphemerisRepository? = null
    private var workoutGpsRequestAtMs = 0L
    private var workoutGpsVisibilityLogged = false
    private var workoutGpsSlowFixLogged = false
    private var workoutGpsProviderEnabled: Boolean? = null
    private var lastGnssPhase: GnssEphemerisStatus.Phase? = null
    private var lastGnssMessage = ""
    private var lastLoggedGnssFetchedAt = -1L

    // ---------- 写队列（GATT 一次只允许一个未完成操作） ----------
    private class PendingWrite(val characteristic: BluetoothGattCharacteristic, val data: ByteArray)
    private val writeQueue = ArrayDeque<PendingWrite>()
    private var writeInFlight = false
    private var writeWatchdog: Runnable? = null

    // ---------- 对外接口 ----------

    fun load(context: Context) {
        appContext = context.applicationContext
        refreshFromStore()
    }

    fun refreshFromStore() {
        val ctx = appContext ?: return
        _state.value = _state.value.copy(
            cache = MiBandStore.cache(ctx),
            logs = MiBandStore.logs(ctx),
            savedDevices = MiBandStore.savedDevices(ctx),
            activeModel = MiBandStore.activeModel(ctx),
            connectedName = MiBandStore.deviceName(ctx),
            connectedAddress = MiBandStore.deviceAddress(ctx),
            updateIntervalSec = MiBandStore.updateIntervalSeconds(ctx),
            gnss = gnssRepo(ctx).cachedStatus(),
        )
    }

    // ---------- 星历（GPS 历书）对外接口 ----------

    private fun gnssRepo(ctx: Context): GnssEphemerisRepository =
        gnssRepository ?: GnssEphemerisRepository(ctx).also { gnssRepository = it }

    /**
     * 刷新 GPS 历书：force=true 为手动刷新（跳过冷却），false 为连接成功等场景的自动刷新。
     * 结果通过 [UiState.gnss] 推给界面，并在阶段/错误发生变化时写入日志，避免重复刷屏。
     */
    fun refreshGnssEphemeris(context: Context, force: Boolean = true) {
        val ctx = context.applicationContext
        appContext = ctx
        gnssRepo(ctx).refresh(force) { status -> main.post { applyGnssStatus(ctx, status) } }
    }

    /**
     * 仅补算可见卫星（不触网）：用于缓存命中、界面首次进入等场景，
     * 避免卡片停留在「待定位后计算」这种无信息状态。
     */
    fun refreshGnssVisibility(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        val status = _state.value.gnss
        if (!status.hasData) return
        val visibility = computeGnssVisibility(ctx, status) ?: return
        _state.value = _state.value.copy(gnss = status.copy(visibility = visibility))
    }

    private fun applyGnssStatus(ctx: Context, status: GnssEphemerisStatus) {
        val visibility = status.visibility ?: computeGnssVisibility(ctx, status)
        val next = status.copy(visibility = visibility)
        _state.value = _state.value.copy(gnss = next)
        val phaseChanged = lastGnssPhase != next.phase
        val messageChanged = lastGnssMessage != next.message
        val fetchChanged = next.fetchedAtMs != lastLoggedGnssFetchedAt
        lastGnssPhase = next.phase
        lastGnssMessage = next.message
        if (!phaseChanged && !messageChanged && !fetchChanged) return
        when (next.phase) {
            GnssEphemerisStatus.Phase.READY -> {
                // 缓存命中（fetchedAt 未变）不算「已更新」，避免重连时反复刷同一行日志。
                if (fetchChanged) {
                    lastLoggedGnssFetchedAt = next.fetchedAtMs
                    log(
                        ctx,
                        "星历已更新：${next.sourceLabel}，历书 ${next.healthyCount} 颗（第 ${next.week ?: 0} 周）" +
                            visibility?.let { "，当前可见卫星 ${it.label()}" }.orEmpty(),
                    )
                }
            }
            GnssEphemerisStatus.Phase.STALE -> log(
                ctx,
                "星历更新失败，暂用本地缓存（${next.ageLabel}，历书 ${next.healthyCount} 颗）：${next.message}",
            )
            GnssEphemerisStatus.Phase.FAILED -> log(ctx, "星历不可用：${next.message.ifBlank { "无可用历书" }}")
            else -> Unit
        }
    }

    private fun computeGnssVisibility(
        ctx: Context,
        status: GnssEphemerisStatus,
    ): cn.stickykee.nativeapp.band.gnss.GnssVisibilitySummary? {
        if (!status.hasData) return null
        val location = lastKnownPhoneLocation(ctx) ?: return _state.value.gnss.visibility
        val records = runCatching { gnssRepo(ctx).records() }.getOrDefault(emptyList())
        return GnssVisibilityCalculator.summarize(
            records = records,
            latitude = location.first,
            longitude = location.second,
            atUtcMillis = System.currentTimeMillis(),
            heightM = location.third,
        )
    }

    /** 读取系统缓存的手机最后位置（不主动发起定位，避免额外耗电）。 */
    private fun lastKnownPhoneLocation(ctx: Context): Triple<Double, Double, Double>? {
        if (!WorkoutGpsAssist.hasFineLocationPermission(ctx)) return null
        val lm = runCatching {
            ctx.getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager
        }.getOrNull() ?: return null
        val providers = listOf(
            android.location.LocationManager.GPS_PROVIDER,
            android.location.LocationManager.NETWORK_PROVIDER,
        )
        var best: android.location.Location? = null
        for (provider in providers) {
            val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (loc.latitude == 0.0 && loc.longitude == 0.0) continue
            if (best == null || loc.time > best.time) best = loc
        }
        val loc = best ?: return null
        val height = if (loc.hasAltitude()) loc.altitude else 0.0
        return Triple(loc.latitude, loc.longitude, height)
    }

    fun summary(context: Context): String {
        val ctx = context.applicationContext
        val enabled = MiBandStore.isEnabled(ctx)
        if (!enabled) return "未开启"
        if (MiBandStore.authKeyHex(ctx).isEmpty()) return "待填密钥"
        val st = _state.value
        return when (st.phase) {
            Phase.CONNECTED -> {
                val bat = st.cache.batteryLevel
                if (bat != null) "已连接 · 电量 $bat%" else "已连接"
            }
            Phase.CONNECTING, Phase.AUTHENTICATING -> "连接中…"
            Phase.SCANNING -> "扫描中…"
            Phase.SYNCING -> "同步中…"
            Phase.ERROR -> "连接异常"
            else -> if (MiBandStore.deviceAddress(ctx).isNotBlank()) "待连接" else "未选择设备"
        }
    }

    fun setEnabled(context: Context, on: Boolean) {
        appContext = context.applicationContext
        MiBandStore.setEnabled(context, on)
        if (on) {
            // 未授予蓝牙权限时不拉起 connectedDevice 前台服务（否则 A14+ 直接 SecurityException 崩溃）
            if (hasPermissions(context)) {
                MiBandService.start(context)
            } else {
                log(context, "直连已开启，等待蓝牙权限后启动手环服务")
            }
            if (hasPermissions(context) && MiBandStore.deviceAddress(context).isNotBlank() &&
                MiBandStore.parseAuthKey(MiBandStore.authKeyHex(context)) != null
            ) {
                connectSaved(context, userInitiated = true)
            }
        } else {
            disconnect(context, userInitiated = true)
            MiBandService.stop(context)
        }
        refreshFromStore()
    }

    /**
     * 蓝牙权限授予后的补拉入口：首次安装时用户先开直连再授权，需要在这里把前台服务拉起来并建连，
     * 避免「开关是开的但服务没起来」。
     */
    fun onBluetoothPermissionsGranted(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (!MiBandStore.isEnabled(ctx)) return
        if (!hasPermissions(ctx)) return
        MiBandService.start(ctx)
        refreshFromStore()
        if (MiBandStore.deviceAddress(ctx).isNotBlank() &&
            MiBandStore.parseAuthKey(MiBandStore.authKeyHex(ctx)) != null &&
            !hasLiveConnection() && !isConnecting()
        ) {
            connectSaved(ctx, userInitiated = true)
        }
    }

    /**
     * 修改手环数据更新频率：本地持久化 → 更新 UI → 若已认证则立即在现有连接上重排实时流周期，
     * 不重启应用、不重连手环；未连接时保存配置，待下次认证成功后自动下发。
     */
    fun setUpdateIntervalSeconds(context: Context, seconds: Int): Int {
        val ctx = context.applicationContext
        appContext = ctx
        val normalized = MiBandStore.setUpdateIntervalSeconds(ctx, seconds)
        _state.value = _state.value.copy(updateIntervalSec = normalized)
        val thresholdMs = BandUpdateFrequencyPolicy.acceptThresholdMs(normalized)
        log("数据更新频率设为 ${normalized} 秒（接收阈值 ${thresholdMs}ms）")
        lastLiveAcceptAt = 0L
        if (authenticated && session != null) {
            if (wantLiveStream()) {
                startRealtimeStream(forceDownlink = true)
            } else {
                enterBackgroundSampling()
            }
        } else {
            log("手环当前未连接，将在连接成功后按 ${normalized} 秒周期生效并开启实时流")
        }
        return normalized
    }

    /** 当前是否已有存活连接或正在建连，避免服务回调、手动点击、失败重连同时抢建 RFCOMM 通道。 */
    private fun hasLiveConnection(): Boolean = gatt != null || socket != null || session != null

    // 只以真实的建连线程/句柄判断；phase=CONNECTING 可能是「等待重连」，不能因此拦截重连。
    private fun isConnecting(): Boolean = sppConnecting

    /** 自动重连入口（服务启动/开机时调用，无权限或未配置则静默跳过）。 */
    fun autoConnectIfEnabled(context: Context) {
        appContext = context.applicationContext
        if (!MiBandStore.isEnabled(context)) return
        refreshFromStore()
        if (!hasPermissions(context)) {
            log(context, "缺少蓝牙权限，无法自动连接手环")
            return
        }
        if (bluetoothAdapter(context)?.isEnabled != true) {
            // 蓝牙关闭期间保持等待状态，由系统蓝牙 STATE_ON 广播触发重连
            bluetoothReconnectController.onBluetoothOff()
            return
        }
        // 自动重连状态机运行期间（含重试等待窗口）由其统一调度，避免心跳/服务启动触发并行建连
        if (bluetoothReconnectController.isReconnecting) return
        // 认证失败（密钥不匹配/过期）或用户手动断开后，通知补发等入口不得再偷偷建连抢通道
        if (manualDisconnect || authFailed) return
        // 已有排程中的退避重试时不要再拉起一次建连（通知补发等入口会频繁调用本函数）
        if (reconnectRunnable != null) return
        val address = MiBandStore.deviceAddress(context)
        val key = MiBandStore.parseAuthKey(MiBandStore.authKeyHex(context))
        if (address.isBlank() || key == null) return
        if (hasLiveConnection() || isConnecting()) return
        connectSaved(context, userInitiated = false)
    }

    /**
     * 全局蓝牙开关状态入口：由 MiBandService 动态接收器与 AndroidManifest 静态接收器共同调用。
     * 关闭时暂停并取消当前重连；开启时校验已配对手环并启动最多 2 次重试的自动重连。
     */
    fun onBluetoothStateChanged(context: Context, state: Int) {
        val ctx = context.applicationContext
        appContext = ctx
        main.post {
            when (state) {
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    if (MiBandStore.isEnabled(ctx)) {
                        // 系统蓝牙关闭后取消所有旧重连排程，统一等待 STATE_ON 广播
                        enterBluetoothOffWaiting(ctx)
                    } else {
                        bluetoothReconnectController.reset()
                    }
                }
                BluetoothAdapter.STATE_ON -> {
                    if (!MiBandStore.isEnabled(ctx)) return@post
                    // 用户可能已在广播前手动发起连接/已连接，避免自动重连重复建连
                    if (hasLiveConnection() || isConnecting()) return@post
                    refreshFromStore()
                    val resolution = resolveBluetoothReconnectTarget(ctx)
                    bluetoothReconnectController.onBluetoothOn(resolution)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun resolveBluetoothReconnectTarget(ctx: Context): ReconnectTargetResolution {
        val saved = MiBandStore.savedDevices(ctx).map {
            SavedBandDevice(it.address, it.name, it.authKeyHex)
        }
        val activeAddress = MiBandStore.deviceAddress(ctx)
        val hasPerm = hasPermissions(ctx)
        val adapter = bluetoothAdapter(ctx)
        val enabled = adapter?.isEnabled == true
        val paired = if (hasPerm && enabled) {
            runCatching {
                adapter?.bondedDevices?.map { PairedBandDevice(it.address, it.name.orEmpty()) }.orEmpty()
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        return BluetoothReconnectPolicy.resolveTarget(
            savedDevices = saved,
            pairedDevices = paired,
            activeAddress = activeAddress,
            bluetoothEnabled = enabled,
            directConnectEnabled = MiBandStore.isEnabled(ctx),
            hasPermissions = hasPerm,
        )
    }

    private fun startBluetoothReconnectAttempt(target: ReconnectTarget, attempt: Int, isRetry: Boolean) {
        val ctx = appContext ?: return
        if (!MiBandStore.isEnabled(ctx)) {
            bluetoothReconnectController.cancel("disabled")
            return
        }
        log(
            ctx,
            if (isRetry) "蓝牙自动重连：第 ${attempt - 1} 次重试 ${target.name} (${target.address})"
            else "蓝牙开启后自动重连 ${target.name} (${target.address})",
        )
        manualDisconnect = false
        closed = false
        val started = connect(ctx, target.address, userInitiated = false)
        if (started) {
            // connect() 内部会写通用“正在连接…”，这里恢复为带重试进度的自动重连状态
            updatePhase(Phase.CONNECTING, bluetoothReconnectController.status.message)
        } else {
            bluetoothReconnectController.onAttemptFailure("无法发起连接")
        }
    }

    private fun cancelBluetoothReconnectAttempt(reason: String) {
        val ctx = appContext ?: return
        log(ctx, "取消蓝牙自动重连：$reason")
        manualDisconnect = true
        clearPendingReconnect()
        closeGatt()
        if (reason == "bluetooth_off") {
            updatePhase(Phase.IDLE, "系统蓝牙已关闭，等待重新开启后自动重连手环")
        }
    }

    private fun applyBluetoothReconnectStatus(status: BluetoothReconnectStatus) {
        when (status.state) {
            BluetoothReconnectState.WAITING_BLUETOOTH -> updatePhase(Phase.IDLE, status.message)
            BluetoothReconnectState.RECONNECTING,
            BluetoothReconnectState.RETRY_WAIT,
            -> updatePhase(Phase.CONNECTING, status.message)
            BluetoothReconnectState.CONNECTED -> updatePhase(Phase.CONNECTED, status.message)
            BluetoothReconnectState.FAILED -> updatePhase(Phase.ERROR, status.message)
            BluetoothReconnectState.IDLE -> updatePhase(Phase.IDLE, status.message)
        }
        log(status.message)
    }

    fun saveAuthKey(context: Context, hex: String): Boolean {
        appContext = context.applicationContext
        if (hex.trim().isEmpty()) {
            MiBandStore.setAuthKeyHex(context, "")
            refreshFromStore()
            return true
        }
        val key = MiBandStore.parseAuthKey(hex) ?: return false
        MiBandStore.setAuthKeyHex(context, key.joinToString("") { "%02x".format(it) })
        refreshFromStore()
        reconnectWithNewKey(context)
        return true
    }

    /** 保存/导入新密钥后重置认证失败状态，并在直连开启时立即用新密钥重连。 */
    @SuppressLint("MissingPermission")
    private fun reconnectWithNewKey(context: Context) {
        val ctx = context.applicationContext
        authFailed = false
        manualDisconnect = false
        closed = false
        clearPendingReconnect()
        bluetoothReconnectController.reset()
        closeGatt()
        if (!MiBandStore.isEnabled(ctx) || !hasPermissions(ctx)) return
        if (MiBandStore.parseAuthKey(MiBandStore.authKeyHex(ctx)) == null) return
        if (bluetoothAdapter(ctx)?.isEnabled != true) return
        connectSaved(ctx, userInitiated = true)
    }

    private fun authKeyForAddress(context: Context, address: String): String =
        MiBandStore.deviceForAddress(context, address)?.authKeyHex?.takeIf { it.isNotBlank() }
            ?: MiBandStore.authKeyHex(context)

    fun saveDevice(context: Context, address: String, name: String) {
        appContext = context.applicationContext
        val ctx = context.applicationContext
        val prev = MiBandStore.deviceAddress(ctx)
        val wasEnabled = MiBandStore.isEnabled(ctx)
        MiBandStore.setDevice(ctx, address, name)
        refreshFromStore()
        if (prev.isNotBlank() && !prev.equals(address, ignoreCase = true)) {
            if (hasLiveConnection() || isConnecting() || _state.value.phase != Phase.IDLE) {
                disconnect(ctx, userInitiated = true)
            }
            if (wasEnabled) {
                manualDisconnect = false
                closed = false
                if (hasPermissions(ctx) && MiBandStore.parseAuthKey(authKeyForAddress(ctx, address)) != null) {
                    log(ctx, "切换手环：${MiBandModel.resolve(MiBandStore.activeDevice(ctx)).label} 协议")
                    connectSaved(ctx, userInitiated = true)
                }
            }
        }
    }

    /** 在多只已保存手环之间切换当前手环；已启用直连时自动断开旧手环并连接所选型号。 */
    fun selectSavedDevice(context: Context, address: String): Boolean {
        appContext = context.applicationContext
        val ctx = context.applicationContext
        val dev = MiBandStore.deviceForAddress(ctx, address) ?: return false
        val prev = MiBandStore.deviceAddress(ctx)
        if (prev.equals(address, ignoreCase = true)) {
            refreshFromStore()
            return true
        }
        MiBandStore.setActiveDevice(ctx, address)
        refreshFromStore()
        if (MiBandStore.isEnabled(ctx)) {
            if (hasLiveConnection() || isConnecting() || _state.value.phase != Phase.IDLE) {
                disconnect(ctx, userInitiated = true)
            }
            manualDisconnect = false
            closed = false
            if (hasPermissions(ctx) && MiBandStore.parseAuthKey(dev.authKeyHex) != null) {
                log(ctx, "切换到手环 ${dev.name.ifBlank { dev.address }}（${MiBandModel.resolve(dev).label} 协议）")
                connectSaved(ctx, userInitiated = true)
            } else {
                log(ctx, "已切换到手环 ${dev.name.ifBlank { dev.address }}，等待填写密钥或授权")
                updatePhase(Phase.IDLE, "待连接")
            }
        }
        return true
    }

    fun removeSavedDevice(context: Context, address: String) {
        appContext = context.applicationContext
        val ctx = context.applicationContext
        val wasActive = MiBandStore.deviceAddress(ctx).equals(address, ignoreCase = true)
        if (wasActive && (hasLiveConnection() || isConnecting())) disconnect(ctx, userInitiated = true)
        MiBandStore.removeDevice(ctx, address)
        refreshFromStore()
        if (wasActive && MiBandStore.isEnabled(ctx)) {
            manualDisconnect = false
            closed = false
            if (hasPermissions(ctx) && MiBandStore.parseAuthKey(MiBandStore.authKeyHex(ctx)) != null) {
                connectSaved(ctx, userInitiated = true)
            }
        }
    }

    /** 从用户选择的小米健康日志文件中解析并保存手环认证密钥（8 Pro / 9 Pro）；不覆盖已选蓝牙地址。 */
    fun importKeyFromLogUri(context: Context, uri: Uri): MiBandImportedKey? {
        appContext = context.applicationContext
        val text = readOfficialLogText(context, uri) ?: return null
        val imported = MiBandLogKeyImporter.parse(text) ?: return null

        val saved = MiBandStore.saveImportedKey(context, imported)
        refreshFromStore()
        val modelLabel = when (MiBandStore.importedModel(imported)) {
            MiBandModel.BAND_8_PRO -> "8 Pro"
            MiBandModel.BAND_9_PRO -> "9 Pro"
            else -> imported.model.ifBlank { "手环" }
        }
        if (!saved) {
            log(context, "已暂存 $modelLabel 密钥（${imported.sourceField}）${MiBandStore.maskKey(imported.authKeyHex)}，扫描绑定对应的手环后自动应用")
        } else {
            log(context, "已从日志导入 $modelLabel 密钥（${imported.sourceField}）${MiBandStore.maskKey(imported.authKeyHex)}")
            reconnectWithNewKey(context)
        }
        return imported
    }

    private fun readOfficialLogText(context: Context, uri: Uri): String? {
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                return stream.readBytes().toString(Charsets.UTF_8)
            }
        }
        runCatching {
            officialLogFiles().firstOrNull { it.exists() && it.canRead() }?.let { file ->
                return file.readText(Charsets.UTF_8)
            }
        }
        return null
    }

    private fun officialLogFiles(): List<File> = listOf(
        File("/sdcard/Android/data/com.mi.health/files/log/XiaomiFit.main.log"),
        File("/sdcard/Android/data/com.mi.health/files/log/XiaomiFit.device.log"),
        File("/sdcard/Android/data/com.xiaomi.wearable/files/log/XiaomiFit.main.log"),
        File("/sdcard/Android/data/com.xiaomi.wearable/files/log/XiaomiFit.device.log"),
    )

    fun clearLogs(context: Context) {
        MiBandStore.clearLogs(context.applicationContext)
        refreshFromStore()
    }

    fun hasPermissions(context: Context): Boolean {
        val ctx = context.applicationContext
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED
        }
    }

    @SuppressLint("MissingPermission")
    fun startScan(context: Context) {
        appContext = context.applicationContext
        val ctx = context.applicationContext
        if (!hasPermissions(ctx)) {
            log(ctx, "缺少蓝牙扫描权限")
            return
        }
        val scanner = bluetoothAdapter(ctx)?.bluetoothLeScanner
        if (scanner == null) {
            updatePhase(Phase.ERROR, "蓝牙不可用，请先打开蓝牙")
            log(ctx, "蓝牙未开启或无 BLE 支持")
            return
        }
        stopScan()
        scanned = LinkedHashMap()
        // 已与手机系统蓝牙配过对的小米手环在断连时往往发定向广播，普通 BLE 扫描扫不到；
        // 直接把系统已配对手环加入候选列表，选中后仍走 GATT LE 连接 + auth key 认证。
        runCatching {
            bluetoothAdapter(ctx)?.bondedDevices?.forEach { d ->
                val n = runCatching { d.name }.getOrNull().orEmpty()
                val lower = n.lowercase()
                if (lower.contains("band") || lower.contains("xiaomi") || lower.contains("mi ") ||
                    n.contains("手环") || n.contains("小米")
                ) {
                    scanned[d.address] = FoundDevice(d.address, n, 0)
                }
            }
        }
        _state.value = _state.value.copy(scanResults = scanned.values.sortedByDescending { it.rssi })
        updatePhase(Phase.SCANNING, "正在扫描附近的小米手环…")
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                onScanFound(result)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { onScanFound(it) }
            }

            override fun onScanFailed(errorCode: Int) {
                log(ctx, "扫描失败 errorCode=$errorCode")
                updatePhase(Phase.ERROR, "扫描失败（$errorCode）")
            }
        }
        scanCallback = cb
        runCatching {
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build(), cb)
        }.onFailure {
            scanCallback = null
            updatePhase(Phase.ERROR, "启动扫描失败：${it.message}")
            log(ctx, "启动扫描失败：${it.message}")
        }
        main.postDelayed({
            if (scanCallback === cb) {
                stopScan()
                if (_state.value.phase == Phase.SCANNING) updatePhase(Phase.IDLE, "扫描结束")
            }
        }, SCAN_TIMEOUT_MS)
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        val ctx = appContext ?: return
        val cb = scanCallback ?: return
        scanCallback = null
        runCatching { bluetoothAdapter(ctx)?.bluetoothLeScanner?.stopScan(cb) }
    }

    @SuppressLint("MissingPermission")
    private fun onScanFound(result: ScanResult) {
        val ctx = appContext ?: return
        val device = result.device ?: return
        val record = result.scanRecord
        val name = record?.deviceName?.takeIf { it.isNotBlank() }
            ?: runCatching { device.name }.getOrNull().orEmpty()
        // 小米手环有两种广播：普通广播带 FE95 服务 UUID，新版广播常见于 serviceData（0xFE95）。
        // 只查 serviceUuids 会漏掉只有 serviceData 的手环，导致扫描列表始终为空。
        val serviceHit = record?.serviceUuids?.any { it.uuid == UUID_SERVICE } == true ||
            record?.serviceData?.keys?.any { it.uuid == UUID_SERVICE } == true
        val saved = MiBandStore.deviceAddress(ctx)
        val lower = name.lowercase()
        val looksBand = lower.contains("xiaomi") || lower.contains("mi band") ||
            lower.contains("miband") || lower.contains("smart band") || lower.contains("band") ||
            name.contains("小米") || name.contains("手环")
        if (!looksBand && !serviceHit && device.address != saved) return
        val display = name.ifBlank { "Xiaomi 设备" }
        scanned[device.address] = FoundDevice(device.address, display, result.rssi)
        val list = scanned.values.sortedByDescending { it.rssi }
        _state.value = _state.value.copy(scanResults = list)
    }

    @SuppressLint("MissingPermission")
    fun connectSaved(context: Context, userInitiated: Boolean = true) {
        appContext = context.applicationContext
        val ctx = context.applicationContext
        val address = MiBandStore.deviceAddress(ctx)
        if (address.isBlank()) {
            if (userInitiated) log(ctx, "未选择手环设备")
            return
        }
        if (MiBandStore.parseAuthKey(MiBandStore.authKeyHex(ctx)) == null) {
            if (userInitiated) log(ctx, "请先填写 32 位十六进制 auth key")
            return
        }
        if (!hasPermissions(ctx)) {
            if (userInitiated) log(ctx, "缺少蓝牙权限")
            return
        }
        if (bluetoothAdapter(ctx)?.isEnabled != true) {
            if (MiBandStore.isEnabled(ctx)) {
                bluetoothReconnectController.onBluetoothOff()
            } else {
                log(ctx, "蓝牙未开启")
                updatePhase(Phase.ERROR, "蓝牙未开启")
            }
            return
        }
        if (isConnecting()) {
            log(ctx, "已在连接中，忽略重复连接请求")
            return
        }
        if (hasLiveConnection() && address == connectingAddress) {
            log(ctx, "手环已处于连接状态，忽略重复连接请求")
            return
        }
        if (userInitiated) {
            if (bluetoothReconnectController.isReconnecting) {
                bluetoothReconnectController.reset()
            }
        } else if (bluetoothReconnectController.isReconnecting) {
            return
        }
        connect(ctx, address, userInitiated)
    }

    @SuppressLint("MissingPermission")
    fun connect(context: Context, address: String, userInitiated: Boolean = true): Boolean {
        appContext = context.applicationContext
        val ctx = context.applicationContext
        if (!hasPermissions(ctx)) {
            log(ctx, "缺少蓝牙权限")
            return false
        }
        val adapter = bluetoothAdapter(ctx)
        if (adapter == null || !adapter.isEnabled) {
            updatePhase(Phase.ERROR, "蓝牙未开启")
            log(ctx, "蓝牙未开启")
            return false
        }
        if (MiBandStore.parseAuthKey(authKeyForAddress(ctx, address)) == null) {
            log(ctx, "auth key 格式不正确（需 32 位 hex）")
            return false
        }
        stopScan()
        clearPendingReconnect()
        if (hasLiveConnection() || isConnecting()) {
            closeGatt()
        }
        manualDisconnect = false
        closed = false
        connectingAddress = address
        authenticated = false
        // 仅手动连接重置退避计数与认证失败封锁；自动重连保留计数以逐次拉长间隔
        if (userInitiated) {
            reconnectAttempts = 0
            authFailed = false
        }
        val profile = MiBandStore.deviceForAddress(ctx, address)
        val name = profile?.name?.ifBlank { MiBandStore.deviceName(ctx) } ?: MiBandStore.deviceName(ctx)
        val model = profile?.model?.ifBlank { MiBandStore.deviceModel(ctx) } ?: MiBandStore.deviceModel(ctx)
        val hardware = profile?.hardwareModel.orEmpty()
        val bandModel = MiBandModel.resolve(profile ?: MiBandStore.activeDevice(ctx))
        val verbose = userInitiated || reconnectAttempts <= 1
        if (verbose) log(ctx, "按 ${bandModel.label} 协议连接 ${name.ifBlank { address }}（${bandModel.catalogModel}）")
        return if (isClassicSppBand(name, listOf(model, hardware).joinToString(" "), address)) {
            connectSpp(ctx, address, name, verbose)
        } else {
            connectGatt(ctx, address)
        }
    }

    /** 8 Pro / 9 Pro 走经典蓝牙 SPP 通道；普通 Band 仍走 BLE GATT。两者按绑定型号分别选择协议与表盘模型。 */
    private fun isClassicSppBand(name: String, model: String, address: String): Boolean {
        val n = name.lowercase()
        val m = model.lowercase()
        return n.contains("8 pro") || n.contains("9 pro") ||
            n.contains("band 8 pro") || n.contains("band 9 pro") ||
            m.contains("m67") || m.contains("n67") || m.contains("2303") || m.contains("24129")
    }

    @SuppressLint("MissingPermission")
    private fun connectGatt(context: Context, address: String): Boolean {
        appContext = context.applicationContext
        val ctx = context.applicationContext
        val adapter = bluetoothAdapter(ctx) ?: run {
            updatePhase(Phase.ERROR, "蓝牙不可用")
            return false
        }
        mtu = 23
        updatePhase(Phase.CONNECTING, "正在连接手环（BLE）…")
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull()
        if (device == null) {
            updatePhase(Phase.ERROR, "设备地址无效")
            log(ctx, "设备地址无效：$address")
            return false
        }
        log(ctx, "BLE 连接 ${MiBandStore.deviceName(ctx).ifBlank { address }} ($address)")
        val g = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(ctx, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(ctx, false, gattCallback)
        }
        if (g == null) {
            updatePhase(Phase.ERROR, "发起 BLE 连接失败")
            return false
        }
        gatt = g
        scheduleConnectTimeout()
        return true
    }

    // ---------- 经典蓝牙 SPP（8 Pro / 9 Pro） ----------

    @SuppressLint("MissingPermission")
    private fun connectSpp(ctx: Context, address: String, name: String, verbose: Boolean): Boolean {
        // RFCOMM 同一时刻只能有一个连接请求，否则两次 RFCOMM 互抢通道全部失败
        if (sppConnecting || hasLiveConnection()) {
            if (verbose) log(ctx, "SPP 已在连接或已连接，忽略重复建连")
            return false
        }
        val adapter = bluetoothAdapter(ctx) ?: run {
            updatePhase(Phase.ERROR, "蓝牙不可用")
            return false
        }
        runCatching { adapter.cancelDiscovery() }
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull()
        if (device == null) {
            updatePhase(Phase.ERROR, "设备地址无效")
            log(ctx, "设备地址无效：$address")
            return false
        }
        val sock = runCatching {
            try {
                device.createRfcommSocketToServiceRecord(SPP_UUID)
            } catch (_: Throwable) {
                device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
            }
        }.getOrNull()
        if (sock == null) {
            sppConnecting = false
            sppFail("无法创建 RFCOMM 通道")
            return true
        }
        sppConnecting = true
        sppConnectingSocket = sock
        updatePhase(Phase.CONNECTING, "正在连接经典蓝牙 SPP…")
        if (verbose) log(ctx, "SPP 连接 ${name.ifBlank { address }} ($address)")
        Thread {
            val connected = runCatching { sock.connect() }.isSuccess
            if (!connected) {
                main.post {
                    runCatching { sock.close() }
                    // 连接已被取消/替换时不再触发失败重连，避免旧线程误杀新会话
                    if (sppConnectingSocket === sock) {
                        sppFail("RFCOMM 连接失败（可能需要在系统蓝牙中配对手环）")
                    }
                }
                return@Thread
            }
            main.post {
                if (sppConnectingSocket !== sock || manualDisconnect || closed) {
                    runCatching { sock.close() }
                } else {
                    sppConnectingSocket = null
                    onSppConnected(ctx, sock)
                }
            }
        }.start()
        scheduleConnectTimeout()
        return true
    }

    @SuppressLint("MissingPermission")
    private fun onSppConnected(ctx: Context, sock: BluetoothSocket) {
        sppConnecting = false
        sppConnectingSocket = null
        if (manualDisconnect || !sock.isConnected) {
            runCatching { sock.close() }
            return
        }
        socket = sock
        socketIn = sock.inputStream
        socketOut = sock.outputStream
        sppBuffer = ByteArray(0)
        sppSessionStarted = false
        lastRxAt = System.currentTimeMillis()
        probeSentAt = 0L
        sppWriteQueue.clear()
        updatePhase(Phase.AUTHENTICATING, "SPP 已建立，协商协议版本…")
        log(ctx, "SPP 通道已建立，发送版本查询")
        sppWriterThread = Thread {
            while (true) {
                val data = runCatching { sppWriteQueue.take() }.getOrNull() ?: break
                runCatching {
                    socketOut?.write(data)
                    socketOut?.flush()
                }.onFailure {
                    main.post {
                        if (socket === sock) {
                            log(ctx, "SPP 写入失败：${it.message}")
                            handleLinkLost(ctx, "连接写入失败，正在重连…")
                        }
                    }
                    break
                }
            }
        }.also { it.start() }
        sppReaderThread = Thread {
            val buf = ByteArray(1024)
            while (!manualDisconnect && !closed) {
                val n = runCatching { socketIn?.read(buf) }.getOrNull() ?: break
                if (n < 0) break
                val chunk = buf.copyOfRange(0, n)
                main.post { if (socket === sock) onSppBytes(ctx, chunk) }
            }
            main.post {
                // 旧连接的读线程可能晚于新连接退出，只允许关闭它自己对应的 socket，避免误杀新连接。
                if (socket === sock) {
                    val wasAuthenticated = authenticated
                    if (wasAuthenticated) log(ctx, "手环连接已断开")
                    else log(ctx, "SPP 连接已断开")
                    handleLinkLost(ctx, "连接已断开，正在重连…")
                }
            }
        }.also { it.start() }
        // 诊断：先静默 3 秒，观察手环是否在 SPP 建立后主动下发帧
        main.postDelayed({ if (socket === sock) sppWriteQueue.offer(versionRequestPacket()) }, 3_000L)
    }

    private fun onSppBytes(ctx: Context, chunk: ByteArray) {
        lastRxAt = System.currentTimeMillis()
        probeSentAt = 0L
        if (session != null) {
            session?.onBytes(chunk, BandV1Channel.CMD_READ)
            return
        }
        // 诊断：记录 SPP 上收到的原始字节，用于比对官方 App 的帧格式
        log(ctx, "SPP 收到 ${chunk.size}B：" + chunk.take(48).joinToString("") { "%02x".format(it) })
        sppBuffer = sppBuffer + chunk
        val parsed = parseSppV1Version(sppBuffer) ?: return
        val (payload, total) = parsed
        sppBuffer = sppBuffer.copyOfRange(total, sppBuffer.size)
        log(ctx, "SPP 版本应答：" + payload.joinToString("") { "%02x".format(it) })
        sppUseV2 = payload.isNotEmpty() && (payload[0].toInt() and 0xFF) >= 2
        startSppSession(ctx)
    }

    private fun startSppSession(ctx: Context) {
        if (session != null) return
        val key = MiBandStore.parseAuthKey(authKeyForAddress(ctx, connectingAddress)) ?: return
        val transport = SppTransport(if (sppUseV2) BandChannelKind.SPP_V2 else BandChannelKind.SPP_V1)
        sppTransport = transport
        val s = MiBandSession(key, transport, sessionListener)
        session = s
        sppSessionStarted = true
        log(ctx, "SPP 会话启动，等待认证（协议 ${if (sppUseV2) "V2" else "V1"}）")
        s.start()
    }

    private fun versionRequestPacket(): ByteArray {
        // BA DC FE | channel=0 | flags=0xC0(flag+needsResponse) | payloadSize=3 | opcode=0 READ | seq=0 | dataType=0 PLAIN | EF
        return byteArrayOf(
            0xBA.toByte(), 0xDC.toByte(), 0xFE.toByte(),
            0x00, 0xC0.toByte(), 0x03, 0x00,
            0x00, 0x00, 0x00,
            0xEF.toByte(),
        )
    }

    private fun parseSppV1Version(buffer: ByteArray): Pair<ByteArray, Int>? {
        if (buffer.size < 11) return null
        if (buffer[0] != 0xBA.toByte() || buffer[1] != 0xDC.toByte() || buffer[2] != 0xFE.toByte()) return null
        val payloadSize = (buffer[5].toInt() and 0xFF) or ((buffer[6].toInt() and 0xFF) shl 8)
        val total = payloadSize + 8
        if (buffer.size < total) return null
        val payloadLength = payloadSize - 3
        if (payloadLength < 0 || buffer[total - 1] != 0xEF.toByte()) return null
        val payload = buffer.copyOfRange(10, 10 + payloadLength)
        return payload to total
    }

    private fun enterBluetoothOffWaiting(ctx: Context) {
        manualDisconnect = true
        clearPendingReconnect()
        reconnectAttempts = 0
        bluetoothReconnectController.onBluetoothOff()
        closeGatt()
        if (bluetoothReconnectController.status.state == BluetoothReconnectState.WAITING_BLUETOOTH) {
            updatePhase(Phase.IDLE, bluetoothReconnectController.status.message)
        }
        log(ctx, "系统蓝牙已关闭，暂停手环重连")
    }

    private fun sppFail(message: String) {
        val ctx = appContext ?: return
        log(ctx, message)
        clearPendingReconnect()
        closeSpp()
        if (MiBandStore.isEnabled(ctx) && bluetoothAdapter(ctx)?.isEnabled != true) {
            enterBluetoothOffWaiting(ctx)
            return
        }
        updatePhase(Phase.ERROR, message)
        if (bluetoothReconnectController.isReconnecting) {
            bluetoothReconnectController.onAttemptFailure(message)
        } else {
            scheduleAutoReconnect()
        }
    }

    private fun clearPendingReconnect() {
        reconnectRunnable?.let { main.removeCallbacks(it) }
        reconnectRunnable = null
        connectTimeout?.let { main.removeCallbacks(it) }
        connectTimeout = null
    }

    /** 通道断开/写入失败：先清理状态与安装中的 UI，再按配置自动重连。 */
    private fun handleLinkLost(ctx: Context, statusText: String) {
        val wasAuthenticated = authenticated
        closeSpp()
        authenticated = false
        if (closed || manualDisconnect) {
            if (_state.value.phase != Phase.IDLE && _state.value.phase != Phase.ERROR) {
                updatePhase(Phase.IDLE, "未连接")
            }
            return
        }
        if (MiBandStore.isEnabled(ctx) && bluetoothAdapter(ctx)?.isEnabled != true) {
            enterBluetoothOffWaiting(ctx)
            return
        }
        if (wasAuthenticated || MiBandStore.isEnabled(ctx)) {
            if (bluetoothReconnectController.isReconnecting) {
                bluetoothReconnectController.onAttemptFailure("连接已断开")
                return
            }
            updatePhase(Phase.CONNECTING, statusText)
            scheduleAutoReconnect()
        }
    }

    private fun nextReconnectDelayMs(): Long {
        val shift = reconnectAttempts.coerceIn(0, RECONNECT_MAX_SHIFT)
        return minOf(RECONNECT_MAX_DELAY_MS, RECONNECT_BASE_DELAY_MS shl shift)
    }

    private fun scheduleAutoReconnect() {
        val ctx = appContext ?: return
        if (!MiBandStore.isEnabled(ctx) || manualDisconnect) return
        if (bluetoothAdapter(ctx)?.isEnabled != true) {
            enterBluetoothOffWaiting(ctx)
            return
        }
        // 所有失败分支统一走这里排程，已有待执行重试时不重复叠加
        reconnectRunnable?.let { main.removeCallbacks(it) }
        val attempt = reconnectAttempts
        val delay = nextReconnectDelayMs()
        reconnectAttempts = attempt + 1
        val delaySec = delay / 1000L
        updatePhase(
            Phase.CONNECTING,
            if (attempt == 0) "连接已断开，${delaySec} 秒后重试" else "手环未响应，${delaySec} 秒后第 ${attempt} 次重试",
        )
        val retry = Runnable {
            reconnectRunnable = null
            connectSaved(ctx, userInitiated = false)
        }
        reconnectRunnable = retry
        main.postDelayed(retry, delay)
    }

    private fun closeSpp() {
        cancelLiveKeepalive()
        stopBackgroundSampling()
        stopHeartbeat()
        stopHealthCheck()
        autoSyncRunnable?.let { main.removeCallbacks(it) }
        autoSyncRunnable = null
        sppConnecting = false
        // 关闭仍在 connect() 阻塞中的 RFCOMM socket，避免超时/取消后旧线程滞留并与新连接互抢
        runCatching { sppConnectingSocket?.close() }
        sppConnectingSocket = null
        sppReaderThread?.interrupt()
        sppWriterThread?.interrupt()
        sppReaderThread = null
        sppWriterThread = null
        sppWriteQueue.clear()
        runCatching { session?.close() }
        session = null
        runCatching { socket?.close() }
        socket = null
        socketIn = null
        socketOut = null
        sppBuffer = ByteArray(0)
        sppUseV2 = false
        sppSessionStarted = false
        sppTransport = null
        authenticated = false
        watchfaceDeletingIdReset()
        lastRxAt = 0L
        probeSentAt = 0L
        resetWorkoutGps("连接已断开，停止运动定位辅助")
        resetInstallStateOnDisconnect("连接已断开，安装已中断")
    }

    private fun watchfaceDeletingIdReset() {
        if (_state.value.watchfaceDeletingId.isNotBlank()) {
            _state.value = _state.value.copy(watchfaceDeletingId = "")
        }
    }

    /** 连接断开或超时时清掉安装中的全局标记，避免全部卡片一直停在「安装中」。 */
    private fun resetInstallStateOnDisconnect(message: String) {
        val st = _state.value
        if (st.watchfaceInstalling || st.quickAppInstalling) {
            _state.value = st.copy(
                watchfaceInstalling = false,
                watchfaceInstallingId = "",
                quickAppInstalling = false,
                watchfaceInstallMessage = message,
                quickAppInstallMessage = message,
            )
            toast(message)
        } else if (st.watchfaceInstallingId.isNotEmpty()) {
            _state.value = st.copy(watchfaceInstallingId = "")
        }
    }

    /** 前台服务销毁时调用：释放 GATT 资源，不触发重连。 */
    fun hostDestroyed() {
        bluetoothReconnectController.reset()
        main.removeCallbacksAndMessages(null)
        manualDisconnect = true
        closed = true
        reconnectRunnable = null
        connectTimeout = null
        closeGatt()
        _state.value = _state.value.copy(phase = Phase.IDLE, statusText = "未连接")
    }

    fun disconnect(context: Context, userInitiated: Boolean = true) {
        appContext = context.applicationContext
        if (userInitiated) {
            bluetoothReconnectController.cancel("manual")
            manualDisconnect = true
        }
        stopPhoneRing()
        clearPendingReconnect()
        main.removeCallbacksAndMessages(null)
        closeGatt()
        authenticated = false
        updatePhase(Phase.IDLE, "未连接")
        log(context, "已断开连接")
    }

    fun syncNow(context: Context) {
        appContext = context.applicationContext
        val s = session
        if (s == null || !authenticated) {
            log(context, "未连接手环，无法同步")
            return
        }
        updatePhase(Phase.SYNCING, "正在同步活动数据…")
        runCatching { s.syncActivity() }.onFailure {
            log(context, "同步失败：${it.message}")
            updatePhase(Phase.CONNECTED, "已连接")
        }
        // 兜底：文件列表为空或设备不回数据时，避免界面长时间停留在「同步中」
        main.postDelayed({
            if (_state.value.phase == Phase.SYNCING) updatePhase(Phase.CONNECTED, "已连接")
        }, 20_000L)
    }

    fun syncClockNow(context: Context) {
        appContext = context.applicationContext
        val s = session ?: run {
            log(context, "未连接手环，无法同步时间")
            return
        }
        if (!authenticated) {
            log(context, "未连接手环，无法同步时间")
            return
        }
        runCatching { s.syncClock() }
            .onFailure { log(context, "同步手环时间失败：${it.message}") }
    }

    fun syncWeatherNow(context: Context, reason: String = "manual") {
        appContext = context.applicationContext
        if (reason != "queued" && !reason.startsWith("retry#")) {
            weatherRetryAttempt = 0
            cancelWeatherRetry()
        }
        val s = session
        if (s == null || !authenticated || !s.isSessionReady()) {
            log(context, "未连接手环，无法同步天气")
            return
        }
        synchronized(weatherSyncLock) {
            if (weatherSyncInFlight) {
                weatherSyncQueued = true
                log(context, "天气同步进行中，已排队等待（$reason）")
                return
            }
            weatherSyncInFlight = true
            weatherSyncQueued = false
        }
        Thread {
            var delivered = false
            var shouldRetry = false
            try {
                val snapshot = runBlocking {
                    runCatching { WeatherRepository.refreshBackground(context) }
                        .onFailure { log(context, "天气刷新异常：${it.message}") }
                        .getOrNull()
                        ?: runCatching { WeatherThemeStore.loadSnapshot(context) }
                            .onFailure { log(context, "读取天气缓存异常：${it.message}") }
                            .getOrNull()
                }
                if (snapshot == null) {
                    log(context, "暂无天气缓存，无法同步到手环")
                    shouldRetry = true
                    return@Thread
                }
                val payload = BandWeatherFormatter.normalize(
                    place = snapshot.placeName,
                    temperatureC = snapshot.temperature,
                    humidity = snapshot.humidity,
                    windSpeedMs = snapshot.windSpeed,
                    windDirection = snapshot.windDirection,
                    wmoCode = snapshot.weatherCode,
                    tempMax = snapshot.tempMax,
                    tempMin = snapshot.tempMin,
                    sunrise = snapshot.sunrise,
                    sunset = snapshot.sunset,
                    pressureHpa = snapshot.pressureMsl,
                )
                // 拉取天气期间可能断连/切换会话，发送前二次校验连接状态
                val currentSession = session
                if (currentSession !== s || !authenticated || !s.isSessionReady()) {
                    log(context, "天气已获取，但手环连接已断开，等待重连后推送（$reason）")
                    return@Thread
                }
                val ok = runCatching { currentSession.syncWeather(payload) }
                    .onFailure { log(context, "推送手环天气异常：${it.message}") }
                    .getOrDefault(false)
                if (ok) {
                    delivered = true
                    weatherRetryAttempt = 0
                    cancelWeatherRetry()
                    log(context, "手环天气已推送：${payload.place} ${payload.temperatureC}℃（$reason）")
                } else {
                    log(context, "手环天气推送失败：会话未就绪或写入异常")
                    shouldRetry = true
                }
            } catch (t: Throwable) {
                log(context, "同步手环天气失败：${t.message ?: t.javaClass.simpleName}")
                shouldRetry = true
            } finally {
                val runAgain = synchronized(weatherSyncLock) {
                    weatherSyncInFlight = false
                    val queued = weatherSyncQueued
                    weatherSyncQueued = false
                    queued
                }
                if (!delivered && shouldRetry && !runAgain) scheduleWeatherRetry(context, reason)
                if (runAgain) main.post { appContext?.let { syncWeatherNow(it, "queued") } }
            }
        }.start()
    }

    private fun scheduleWeatherRetry(context: Context, reason: String) {
        if (weatherRetryAttempt >= MAX_WEATHER_RETRIES) {
            log(context, "手环天气同步失败，已重试 $MAX_WEATHER_RETRIES 次，等待重连或手动刷新（$reason）")
            return
        }
        val attempt = weatherRetryAttempt + 1
        val delayMs = if (attempt == 1) WEATHER_RETRY_DELAY_FIRST_MS else WEATHER_RETRY_DELAY_SECOND_MS
        weatherRetryAttempt = attempt
        weatherRetryRunnable?.let { main.removeCallbacks(it) }
        val runnable = Runnable {
            weatherRetryRunnable = null
            val ctx = appContext ?: context
            if (authenticated) {
                log(ctx, "天气同步第 $attempt 次重试（$reason）")
                syncWeatherNow(ctx, "retry#$attempt")
            } else {
                log(ctx, "手环未连接，取消天气同步重试")
            }
        }
        weatherRetryRunnable = runnable
        main.postDelayed(runnable, delayMs)
    }

    private fun cancelWeatherRetry() {
        weatherRetryRunnable?.let { main.removeCallbacks(it) }
        weatherRetryRunnable = null
    }

    fun setAssistantFallback(fallback: () -> Unit) {
        assistantFallback = fallback
    }

    /** 注入聊天/助手 API；手环语音统一走自有 HA Assist 链路，不再尝试拉起小米小爱服务。 */
    fun setAssistantApi(api: ImApi?) {
        assistantApi = api
    }

    fun openVoiceAssistant(context: Context, fallback: (() -> Unit)? = assistantFallback) {
        val ctx = context.applicationContext
        val now = System.currentTimeMillis()
        if (now - lastAssistantAt < 1200L) return
        lastAssistantAt = now

        val api = assistantApi
        if (api == null) {
            log("手环助手链路未接入：打开聊天兜底页")
            fallback?.invoke()
            return
        }
        if (!hasMicrophonePermission(ctx)) {
            log("缺少麦克风权限，无法录音识别")
            pushAssistantReply("智家助手", "缺少麦克风权限，请在系统设置中允许录音")
            fallback?.invoke()
            return
        }
        if (assistantRunning) {
            log("手环助手正在识别中，忽略重复触发")
            return
        }
        assistantRunning = true
        Thread {
            try {
                runAssistantBridge(ctx, api)
            } catch (e: Exception) {
                log("手环助手链路失败：${e.message}")
                pushAssistantReply("智家助手", "助手暂时不可用：${e.message ?: "未知错误"}")
            } finally {
                assistantRunning = false
            }
        }.start()
    }

    private fun hasMicrophonePermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun runAssistantBridge(ctx: Context, api: ImApi) {
        log("手环语音：开始手机侧录音")
        val wav = recordAssistantWav(ctx) ?: run {
            pushAssistantReply("智家助手", "未识别到语音，请再试一次")
            return
        }
        val durationSec = (((wav.size - 44) / 32_000.0).toInt()).coerceIn(1, 60)
        runBlocking {
            val upload = api.sendAudio(AssistantUser, wav, "band-assistant.wav", durationSec)
            val transcript = upload.transcript?.trim().orEmpty()
            val history = api.history(AssistantUser, limit = 20)
            val reply = history
                .filter { it.from == AssistantUser && it.type == "text" && it.status != "recalled" && it.content.isNotBlank() }
                .let { messages ->
                    upload.replyId?.let { id -> messages.firstOrNull { it.id == id } }
                        ?: messages.maxByOrNull { it.id }
                }
                ?.content
                ?: "已发送语音，但未收到助手回复"
            val bandBody = when {
                transcript.isNotBlank() && reply.isNotBlank() -> "你说：$transcript\n$reply"
                transcript.isNotBlank() -> transcript
                else -> reply
            }
            pushAssistantReply("智家助手", bandBody)
            log("手环语音：HA 助手回复已推送到手环")
        }
    }

    /**
     * 专用来电通知入口：使用手环原生的 isCall 通知，展示来电界面并支持拒接 / 静音。
     * 返回是否已下发，便于调用方在响铃结束后决定是否补发清除指令。
     */
    fun pushIncomingCall(
        context: Context,
        title: String,
        number: String,
        epochSec: Long,
    ): Boolean {
        appContext = context.applicationContext
        val session = session ?: run {
            log("手环未连接，无法推送来电通知")
            return false
        }
        if (!authenticated) {
            log("手环未认证，无法推送来电通知")
            return false
        }
        val safeTitle = title.take(20).ifBlank { "未知号码" }
        val safeNumber = number.take(32).ifBlank { "未知号码" }
        return runCatching {
            session.pushIncomingCall(safeTitle, safeNumber, epochSec)
            true
        }.getOrElse {
            log("手环推送来电通知失败：${it.message}")
            false
        }
    }

    /** 来电结束 / 接通后清除手环来电界面，避免残留。 */
    fun dismissIncomingCall(context: Context) {
        appContext = context.applicationContext
        val session = session ?: return
        if (!authenticated) return
        runCatching { session.dismissIncomingCall() }
            .onFailure { log("清除手环来电提醒失败：${it.message}") }
    }

    /** 手环端点了“拒接”：需要系统授予 ANSWER_PHONE_CALLS（Android 9+）。 */
    private fun rejectCurrentCall(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            log("当前系统不支持应用内拒接来电")
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ANSWER_PHONE_CALLS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            log("未授权拒接电话权限，请在权限检查中授权")
            return
        }
        val ended = runCatching {
            context.getSystemService(TelecomManager::class.java)?.endCall() == true
        }.getOrElse {
            log("拒接来电失败：${it.message}")
            false
        }
        log(if (ended) "已拒接来电" else "系统未允许拒接来电")
    }

    /** 手环端点了“静音”：关闭铃声与震动，不结束通话。 */
    private fun muteCurrentRinger(context: Context) {
        runCatching {
            val audio = context.getSystemService(AudioManager::class.java)
            audio?.adjustStreamVolume(
                AudioManager.STREAM_RING,
                AudioManager.ADJUST_MUTE,
                0,
            )
            @Suppress("DEPRECATION")
            (context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)?.cancel()
            log("已静音当前来电")
        }.onFailure { log("静音来电失败：${it.message}") }
    }

    /**
     * 状态栏通知转发入口。
     *
     * 返回 false 表示「当前没有可用会话」，调用方（通知监听服务）可以稍后重试；
     * 返回 true 表示已下发、或按去重/开关规则主动丢弃。
     */
    fun pushPhoneNotification(
        context: Context,
        packageName: String,
        appName: String,
        title: String,
        body: String,
        epochSec: Long,
    ): Boolean {
        appContext = context.applicationContext
        val session = session ?: run {
            log("手环未连接，无法推送手机通知（已触发自动重连）")
            autoConnectIfEnabled(context)
            return false
        }
        if (!authenticated) {
            log("手环未认证，无法推送手机通知（等待认证）")
            if (!hasLiveConnection()) autoConnectIfEnabled(context)
            return false
        }
        val safeTitle = title.take(20)
        val safeBody = body.take(160)
        val nowMs = System.currentTimeMillis()
        if (shouldSkipPhoneNotify("$safeTitle\u0000$safeBody", nowMs)) {
            log("手环跳过重复通知：$safeTitle")
            return true
        }
        return runCatching {
            session.pushNotification(
                packageName = packageName,
                appName = appName.ifBlank { "手机通知" },
                title = safeTitle,
                body = safeBody,
                epochSec = epochSec,
            )
        }.onFailure { log("手环推送手机通知失败：${it.message}") }.isSuccess
    }

    private fun shouldSkipPhoneNotify(key: String, nowMs: Long): Boolean = synchronized(recentPhoneNotifyAt) {
        val last = recentPhoneNotifyAt[key]
        if (last != null && nowMs - last in 0 until PHONE_NOTIFY_DEDUPE_MS) {
            return true
        }
        recentPhoneNotifyAt[key] = nowMs
        if (recentPhoneNotifyAt.size > 64) {
            val cutoff = nowMs - PHONE_NOTIFY_DEDUPE_MS
            recentPhoneNotifyAt.entries.removeIf { it.value < cutoff }
        }
        false
    }

    private fun pushAssistantReply(title: String, body: String) {
        val session = session ?: run {
            log("手环未连接，无法推送助手回复")
            return
        }
        val safeTitle = title.take(20)
        val safeBody = body.take(160)
        runCatching {
            session.pushNotification(
                packageName = "cn.stickykee.nativeapp",
                appName = "智家助手",
                title = safeTitle,
                body = safeBody,
                epochSec = System.currentTimeMillis() / 1000,
            )
        }.onFailure { log("手环推送助手回复失败：${it.message}") }
    }

    /** 手机侧录制 16kHz / 16bit / 单声道 PCM，封装为 HA Assist pipeline 可直接解析的 WAV。 */
    private fun recordAssistantWav(context: Context): ByteArray? {
        val sampleRate = 16_000
        val channelConfig = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, encoding)
            .coerceAtLeast(sampleRate * 2 * 2)
        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                channelConfig,
                encoding,
                minBuf,
            )
        }.getOrNull() ?: runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                channelConfig,
                encoding,
                minBuf,
            )
        }.getOrNull() ?: return null
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            return null
        }

        val pcm = ByteArrayOutputStream()
        val chunk = ShortArray(1024)
        val maxRecordMs = 8_000L
        val startedAt = System.currentTimeMillis()
        var voiced = false
        var lastVoiceAt = 0L

        runCatching { recorder.startRecording() }.onFailure {
            runCatching { recorder.release() }
            return null
        }

        while (System.currentTimeMillis() - startedAt < maxRecordMs) {
            val read = recorder.read(chunk, 0, chunk.size)
            if (read < 0) break
            if (read == 0) continue
            val bytes = ByteArray(read * 2)
            var peak = 0
            for (i in 0 until read) {
                val sample = chunk[i].toInt()
                val offset = i * 2
                bytes[offset] = (sample and 0xFF).toByte()
                bytes[offset + 1] = ((sample ushr 8) and 0xFF).toByte()
                peak = maxOf(peak, kotlin.math.abs(sample))
            }
            pcm.write(bytes)
            val isVoice = peak > 80
            if (isVoice) {
                voiced = true
                lastVoiceAt = System.currentTimeMillis()
            } else if (voiced && System.currentTimeMillis() - lastVoiceAt > 1_200L) {
                break
            }
        }
        runCatching { recorder.stop() }
        runCatching { recorder.release() }

        if (!voiced || pcm.size() < sampleRate * 2 * 350 / 1000) return null
        return pcmToWav(pcm.toByteArray(), sampleRate)
    }

    private fun pcmToWav(pcm: ByteArray, sampleRate: Int): ByteArray {
        val header = ByteArrayOutputStream()
        fun writeLittleInt(value: Int) {
            header.write(byteArrayOf(
                (value and 0xFF).toByte(),
                ((value ushr 8) and 0xFF).toByte(),
                ((value ushr 16) and 0xFF).toByte(),
                ((value ushr 24) and 0xFF).toByte(),
            ))
        }
        fun writeLittleShort(value: Int) {
            header.write(byteArrayOf((value and 0xFF).toByte(), ((value ushr 8) and 0xFF).toByte()))
        }

        header.write("RIFF".toByteArray())
        writeLittleInt(36 + pcm.size)
        header.write("WAVE".toByteArray())
        header.write("fmt ".toByteArray())
        writeLittleInt(16)
        writeLittleShort(1)
        writeLittleShort(1)
        writeLittleInt(sampleRate)
        writeLittleInt(sampleRate * 2)
        writeLittleShort(2)
        writeLittleShort(16)
        header.write("data".toByteArray())
        writeLittleInt(pcm.size)
        header.write(pcm)
        return header.toByteArray()
    }

    fun refreshWatchfaces() {
        val s = session ?: return
        if (!authenticated) return
        runCatching { s.requestWatchfaceList() }
    }

    fun refreshQuickApps() {
        val s = session ?: return
        if (!authenticated) return
        runCatching { s.listQuickApps() }
    }

    fun uninstallQuickApp(id: String, sha: ByteArray) {
        val s = session ?: return
        if (!authenticated) {
            toast("未连接手环")
            return
        }
        runCatching { s.deleteQuickApp(id, sha) }
            .onFailure {
                log("卸载快应用失败：${it.message}")
                toast("卸载快应用失败")
            }
    }

    fun applyWatchface(id: String) {
        val s = session ?: return
        if (!authenticated || id.isBlank()) return
        runCatching { s.setWatchface(id) }
            .onFailure { log("切换表盘失败：${it.message}") }
    }

    fun removeWatchface(id: String) {
        val ctx = appContext ?: return
        val s = session ?: return
        if (!authenticated || id.isBlank()) return
        val st = _state.value
        if (st.watchfaceInstalling || st.quickAppInstalling) {
            toast("正在安装资源，请稍后再删除表盘")
            return
        }
        if (st.watchfaceDeletingId.isNotBlank()) {
            toast("正在删除其他表盘，请稍候")
            return
        }
        _state.value = _state.value.copy(watchfaceDeletingId = id)
        log(ctx, "删除表盘 $id")
        runCatching { s.deleteWatchface(id) }
            .onFailure {
                _state.value = _state.value.copy(watchfaceDeletingId = "")
                log(ctx, "删除表盘失败：${it.message}")
                toast("删除表盘失败：${it.message}")
            }
        // 设备回执会刷新列表并清除删除中状态；这里兜底避免无回执时按钮永久禁用。
        main.postDelayed({
            if (_state.value.watchfaceDeletingId == id) {
                _state.value = _state.value.copy(watchfaceDeletingId = "")
                refreshWatchfaces()
            }
        }, 8_000L)
    }

    /** 从文件选择器/系统分享导入资源文件，自动识别表盘 .bin 或快应用 .rpk。 */
    fun importBandResourceFromUri(context: Context, uri: Uri) {
        appContext = context.applicationContext
        val bytes = runCatching { readUriBytes(context, uri) }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            log(context, "读取资源文件失败")
            toast("读取资源文件失败")
            return
        }
        val displayName = runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) c.getString(idx) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "resource"
        val watchface = MiBandWatchfaceFile.parse(bytes, displayName)
        if (watchface != null) {
            val s = session
            if (s == null || !authenticated || !hasLiveConnection()) {
                pendingResource = PendingResource(ResourceKind.WATCHFACE, watchface.id, watchface.name, bytes)
                log(context, "已选择表盘 ${watchface.name}，连接手环后自动安装")
                toast("连接手环后自动安装 ${watchface.name}")
                connectSaved(context, userInitiated = false)
                return
            }
            log(context, "导入本地表盘 ${watchface.name}（ID ${watchface.id}，${bytes.size}B）")
            startInstall(context, s, watchface.id, watchface.name, bytes)
            return
        }
        val app = MiBandQuickAppFile.parse(bytes)
        if (app != null) {
            val s = session
            if (s == null || !authenticated || !hasLiveConnection()) {
                pendingResource = PendingResource(
                    ResourceKind.QUICK_APP,
                    app.packageName,
                    app.name,
                    bytes,
                    app.versionCode,
                )
                log(context, "已选择快应用 ${app.name}，连接手环后自动安装")
                toast("连接手环后自动安装 ${app.name}")
                connectSaved(context, userInitiated = false)
                return
            }
            log(context, "导入本地快应用 ${app.name}（${app.packageName} v${app.versionName}，${bytes.size}B）")
            startQuickAppInstall(context, s, app.packageName, app.name, app.versionCode, bytes)
            return
        }
        log(context, "无法识别的资源文件（需要表盘 .bin 或快应用 .rpk）")
        toast("无法识别的资源文件")
    }

    /** 安装本地快应用（.rpk）。 */
    private fun startQuickAppInstall(
        context: Context,
        s: MiBandSession,
        packageName: String,
        name: String,
        versionCode: Int,
        bytes: ByteArray,
    ) {
        val st = _state.value
        if (st.watchfaceInstalling || st.quickAppInstalling) {
            toast("正在安装其他资源，请稍候")
            return
        }
        _state.value = _state.value.copy(
            quickAppInstalling = true,
            quickAppInstallProgress = 0,
            quickAppInstallMessage = "正在上传 $name",
        )
        runCatching { s.installQuickApp(packageName, versionCode, bytes) }
            .onFailure {
                log(context, "安装快应用失败：${it.message}")
                _state.value = _state.value.copy(quickAppInstalling = false, quickAppInstallMessage = "安装失败")
            }
    }

    private fun toast(message: String) {
        main.post {
            val ctx = appContext ?: return@post
            android.widget.Toast.makeText(ctx, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    /** 安装已下载的表盘文件；[watchfaceId] 使用小米目录返回的数字 ID。返回是否已成功发起安装。 */
    fun installWatchfaceBytes(context: Context, watchfaceId: String, name: String, bytes: ByteArray): Boolean {
        appContext = context.applicationContext
        val st = _state.value
        if (st.watchfaceInstalling || st.quickAppInstalling) {
            log(context, "正在安装其他资源，请稍候")
            toast("正在安装其他资源，请稍候")
            return false
        }
        val s = session
        if (s == null || !authenticated || !hasLiveConnection()) {
            log(context, "未连接手环，无法安装表盘")
            toast("手环未连接，正在重连，请稍后重试")
            connectSaved(context, userInitiated = false)
            return false
        }
        if (watchfaceId.isBlank() || bytes.isEmpty()) {
            log(context, "表盘文件无效")
            toast("表盘文件无效")
            return false
        }
        return startInstall(context, s, watchfaceId, name, bytes)
    }

    private fun startInstall(
        context: Context,
        s: MiBandSession,
        watchfaceId: String,
        name: String,
        bytes: ByteArray,
    ): Boolean {
        val st = _state.value
        if (st.watchfaceInstalling || st.quickAppInstalling) {
            log(context, "正在安装其他资源，请稍候")
            toast("正在安装其他资源，请稍候")
            return false
        }
        _state.value = _state.value.copy(
            watchfaceInstalling = true,
            watchfaceInstallingId = watchfaceId,
            watchfaceInstallProgress = 0,
            watchfaceInstallMessage = "正在上传 $name",
        )
        return runCatching { s.installWatchface(watchfaceId, bytes) }
            .onFailure {
                log(context, "安装表盘失败：${it.message}")
                _state.value = _state.value.copy(
                    watchfaceInstalling = false,
                    watchfaceInstallingId = "",
                    watchfaceInstallMessage = "安装失败",
                )
            }
            .isSuccess
    }

    fun findWatch(start: Boolean) {
        val s = session ?: return
        if (!authenticated) {
            log("未连接手环，无法查找手环")
            return
        }
        runCatching { s.findWatch(start) }.onFailure { log("查找手环失败：${it.message}") }
    }

    fun ringPhoneNow() {
        startPhoneRing()
    }

    fun stopPhoneRingNow() {
        stopPhoneRing()
    }

    private fun readUriBytes(context: Context, uri: Uri): ByteArray {
        val resolver = context.contentResolver
        resolver.openInputStream(uri).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val read = input?.read(buffer) ?: break
                if (read <= 0) break
                output.write(buffer, 0, read)
            }
            return output.toByteArray()
        }
    }

    private fun startPhoneRing() {
        stopPhoneRing()
        val ctx = appContext ?: return
        runCatching {
            val audioManager = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audioManager.mode = AudioManager.MODE_RINGTONE
            val ringUri = RingtoneManager.getActualDefaultRingtoneUri(ctx, RingtoneManager.TYPE_RINGTONE)
            phoneRingtone = RingtoneManager.getRingtone(ctx, ringUri)
            phoneRingtone?.play()
            phoneRingStopRunnable = Runnable { stopPhoneRing() }
            phoneRingingActive = true
            main.postDelayed(phoneRingStopRunnable!!, 20_000L)
            main.post { showPhoneRingUi(ctx) }
        }.onFailure { log("手机响铃失败：${it.message}") }
    }

    private fun showPhoneRingUi(ctx: Context) {
        if (!phoneRingingActive) return
        _state.value = _state.value.copy(phoneRinging = true)
        PhoneRingOverlay.show(ctx) { stopPhoneRingNow() }
        NotificationService.showPhoneRing(ctx)
    }

    private fun stopPhoneRing() {
        phoneRingingActive = false
        phoneRingStopRunnable?.let { main.removeCallbacks(it) }
        phoneRingStopRunnable = null
        runCatching { phoneRingtone?.stop() }
        phoneRingtone = null
        runCatching {
            val audioManager = appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            audioManager?.mode = AudioManager.MODE_NORMAL
        }
        PhoneRingOverlay.hide()
        appContext?.let { NotificationService.cancelPhoneRing(it) }
        _state.value = _state.value.copy(phoneRinging = false)
    }

    fun refreshWorkoutTypes() {
        val s = session ?: return
        if (!authenticated) return
        runCatching { s.requestWorkoutTypes() }
    }

    // ---------- 手环运动 GPS 辅助 ----------

    /**
     * 手环打开需要 GPS 的户外运动时调用（WorkoutOpenWatch）：
     * 校验手机定位权限与 GPS 状态，启动临时 GPS 监听；权限不足回复 3/2/10，
     * 取得首个有效卫星定位后回复 0/2/2，运动期间以 WorkoutLocation 持续上报。
     */
    private fun handleWorkoutOpenRequest(sport: Int) {
        val ctx = appContext
        val s = session
        if (ctx == null || s == null || !authenticated) {
            // 手环在运动中会重复请求定位；此时若连接/认证未就绪，先挂起并拉起连接，
            // 认证成功后再补处理，避免手环一直停在「卫星定位中」。
            pendingWorkoutOpenSport = sport
            val reason = when {
                ctx == null -> "缺少应用上下文"
                s == null -> "手环会话已断开"
                else -> "尚未完成认证"
            }
            val line = "手环请求运动定位（运动=$sport），但$reason，已挂起请求并尝试恢复连接"
            if (ctx != null) log(ctx, line) else log(line)
            if (ctx != null && MiBandStore.isEnabled(ctx) && !manualDisconnect) {
                val phase = _state.value.phase
                if (phase != Phase.CONNECTED && phase != Phase.CONNECTING) {
                    connectSaved(ctx, userInitiated = false)
                }
            }
            return
        }
        pendingWorkoutOpenSport = null
        if (!WorkoutGpsAssist.hasFineLocationPermission(ctx)) {
            resetWorkoutGps()
            log(ctx, "手环请求运动定位（运动=$sport），缺少精确位置权限，回复 3/2/10")
            s.replyWorkoutOpen(MiBandWorkoutProtocol.REPLY_NO_PERMISSION)
            return
        }
        if (!WorkoutGpsAssist.isGpsEnabled(ctx)) {
            resetWorkoutGps()
            log(ctx, "手环请求运动定位（运动=$sport），手机 GPS 未开启，回复 3/2/10")
            s.replyWorkoutOpen(MiBandWorkoutProtocol.REPLY_NO_PERMISSION)
            return
        }
        // 注意：判据用「监听是否还在」而不是「本次运动是否已启动过」。
        // 若用 workoutGpsStarted，断开重连后残留的 true 会让新的运动请求被静默忽略，
        // 手环就会一直停在「卫星定位中」。
        if (workoutGpsAssist == null) {
            // 只有真正新建监听时才重置会话级状态；手环运行中会重复请求，
            // 重复请求不能把 workoutStarted / 首点标记打回 false，否则会中断上报。
            workoutStarted = false
            workoutGpsPointCount = 0
            workoutGpsSendFailedLogged = false
            workoutGpsRequestAtMs = System.currentTimeMillis()
            workoutGpsVisibilityLogged = false
            workoutGpsSlowFixLogged = false
            workoutGpsStarted = true
            workoutGpsFixAcquired = false
            val assist = WorkoutGpsAssist(
                context = ctx,
                onFix = { location -> main.post { handleWorkoutGpsFix(location) } },
                onError = { message -> main.post { log(ctx, "运动定位异常：$message") } },
                onSlowFix = { message -> main.post { handleWorkoutGpsSlowFix(ctx, message) } },
                onProviderState = { enabled -> main.post { handleWorkoutGpsProviderState(ctx, enabled) } },
            )
            workoutGpsAssist = assist
            assist.start()
            // 运动期间实时流保持常开（后台开窗采样会打断运动中的实时心率与点位节奏）。
            startRealtimeStream(forceDownlink = false)
            val gnss = _state.value.gnss
            log(
                ctx,
                "手环请求运动定位（运动=$sport），开始等待手机 GPS 定值；" +
                    "星历 ${gnss.stateLabel()}${if (gnss.hasData) "（${gnss.healthyCount} 颗，${gnss.ageLabel}）" else ""}",
            )
            if (!gnss.hasData) {
                // 星历缺失不影响手机定位辅助，但会拉长首点时间，这里主动补一次后台更新。
                refreshGnssEphemeris(ctx, force = false)
            }
            if (!WorkoutGpsAssist.hasBackgroundLocationPermission(ctx)) {
                log(ctx, "提示：未授予后台定位权限，锁屏或切后台时可能无法持续提供位置")
            }
        } else {
            // 手环会以约 10 秒间隔重复请求，直到收到回执才离开「卫星定位中」；
            // 这里用最近一次定值重新回执，避免它一直重试。
            lastWorkoutGpsLocation?.let { fix ->
                replyWorkoutGpsReady(ctx, s, fix)
                val now = System.currentTimeMillis()
                if (now - lastWorkoutRepeatReplyLogAt > 30_000L) {
                    lastWorkoutRepeatReplyLogAt = now
                    log(ctx, "手环重复请求运动定位（运动=$sport），已用最近定值重新回执 0/2/2")
                }
            }
        }
        scheduleWorkoutGpsTimeout()
    }

    private fun scheduleWorkoutGpsTimeout() {
        cancelWorkoutGpsTimeout()
        val r = Runnable {
            workoutGpsTimeout = null
            if (!workoutStarted) {
                resetWorkoutGps("手环未进入运动状态，停止运动定位辅助")
            }
        }
        workoutGpsTimeout = r
        main.postDelayed(r, WORKOUT_GPS_OPEN_TIMEOUT_MS)
    }

    private fun cancelWorkoutGpsTimeout() {
        workoutGpsTimeout?.let { main.removeCallbacks(it) }
        workoutGpsTimeout = null
    }

    private fun handleWorkoutGpsFix(location: Location) {
        val ctx = appContext ?: return
        val s = session ?: return
        if (!authenticated || !workoutGpsStarted) return
        lastWorkoutGpsLocation = location
        if (!workoutGpsFixAcquired) {
            if (!replyWorkoutGpsReady(ctx, s, location)) return
        }
        if (workoutStarted) {
            sendWorkoutLocationUpdate(location)
        }
    }

    /**
     * 回复手环「定位已就绪」（0/2/2）。手环会以约 10 秒间隔重复请求运动定位，
     * 每次都必须回执，否则它会一直停在「卫星定位中」。
     */
    private fun replyWorkoutGpsReady(ctx: Context, s: MiBandSession, location: Location): Boolean {
        val ok = s.replyWorkoutOpen(
            unknown1 = MiBandWorkoutProtocol.REPLY_OK,
            unknown2 = MiBandWorkoutProtocol.REPLY_UNKNOWN2,
            unknown3 = MiBandWorkoutProtocol.REPLY_UNKNOWN3_READY,
        )
        if (!ok) {
            if (!workoutGpsSendFailedLogged) {
                workoutGpsSendFailedLogged = true
                log(ctx, "运动定位回执发送失败（会话不可用或写入异常）")
            }
            return false
        }
        workoutGpsFixAcquired = true
        val latencyMs = if (workoutGpsRequestAtMs > 0L) {
            (System.currentTimeMillis() - workoutGpsRequestAtMs).coerceAtLeast(0L)
        } else {
            -1L
        }
        val fromSatellite = location.provider == LocationManager.GPS_PROVIDER
        val kind = if (fromSatellite) {
            "手机 GPS 定值"
        } else {
            "手机粗定位（卫星未定值，先用最近位置握手）"
        }
        log(
            ctx,
            "已获取$kind（精度 ${"%.0f".format(location.accuracy)}m" +
                (if (latencyMs >= 0) "，耗时 ${"%.1f".format(latencyMs / 1000.0)}s" else "") +
                "），回复手环 0/2/2",
        )
        logWorkoutGpsVisibility(ctx, location)
        return true
    }

    private fun handleWorkoutGpsSlowFix(ctx: Context, message: String) {
        if (workoutGpsSlowFixLogged) return
        workoutGpsSlowFixLogged = true
        val gnss = _state.value.gnss
        val detail = gnss.visibility?.let { "，星历推算当前可见卫星 ${it.label()}（仰角≥${it.minElevationDeg.toInt()}°）" }
            ?: "，星历 ${gnss.stateLabel()}${if (gnss.hasData) "（${gnss.ageLabel}）" else ""}"
        log(ctx, "$message$detail")
    }

    private fun handleWorkoutGpsProviderState(ctx: Context, enabled: Boolean) {
        val previous = workoutGpsProviderEnabled
        workoutGpsProviderEnabled = enabled
        // 首次回调只记录基线，不写日志，避免每次开始运动都多一条无关提示。
        if (previous == null || previous == enabled) return
        log(
            ctx,
            if (enabled) "手机 GPS 已开启，恢复运动定位监听" else "手机 GPS 已关闭，运动定位暂停（重新开启后自动恢复）",
        )
    }

    /** 首点到手后，用历书推算可见卫星数，作为「定值快慢」的可解释依据写入日志并回填界面。 */
    private fun logWorkoutGpsVisibility(ctx: Context, location: android.location.Location) {
        if (workoutGpsVisibilityLogged) return
        workoutGpsVisibilityLogged = true
        val records = runCatching { gnssRepo(ctx).records() }.getOrDefault(emptyList())
        val summary = GnssVisibilityCalculator.summarize(
            records = records,
            latitude = location.latitude,
            longitude = location.longitude,
            atUtcMillis = System.currentTimeMillis(),
            heightM = if (location.hasAltitude()) location.altitude else 0.0,
        )
        if (summary == null) {
            log(ctx, "星历：暂无可用历书，无法推算可见卫星（不影响手机定位辅助）")
            return
        }
        _state.value = _state.value.copy(gnss = _state.value.gnss.copy(visibility = summary))
        log(ctx, "星历推算可见卫星 ${summary.label()}（仰角≥${summary.minElevationDeg.toInt()}°，GPS ${summary.gps} 颗）")
    }

    private fun handleWorkoutStatusForGps(status: BandWorkoutStatus) {
        when (status.state) {
            0, 1 -> {
                // 0 started / 1 resumed：手环已开始或恢复运动，保持定位辅助直到结束
                val wasStarted = workoutStarted
                workoutStarted = true
                cancelWorkoutGpsTimeout()
                if (!wasStarted && workoutGpsStarted && workoutGpsFixAcquired) {
                    appContext?.let { log(it, "手环运动进行中，保持手机定位辅助") }
                }
            }
            3 -> {
                val wasActive = workoutGpsStarted
                val count = workoutGpsPointCount
                resetWorkoutGps()
                if (wasActive) {
                    appContext?.let { log(it, "运动结束，共发送 $count 个定位点，停止运动定位辅助") }
                }
            }
            else -> {
                // 2 paused：与 Gadgetbridge 行为一致，暂停期间仍保持定位监听，由手环处理轨迹
            }
        }
    }

    private fun sendWorkoutLocationUpdate(location: Location) {
        val ctx = appContext ?: return
        val s = session ?: return
        val timestampSec = location.time / 1000L
        if (timestampSec <= 0) return
        val point = BandWorkoutLocationPoint(
            timestampSec = timestampSec,
            latitude = location.latitude,
            longitude = location.longitude,
            altitude = if (location.hasAltitude()) location.altitude else 0.0,
            speed = if (location.hasSpeed()) location.speed else 0f,
            bearing = if (location.hasBearing()) location.bearing else 0f,
        )
        val ok = s.sendWorkoutLocation(point)
        if (ok) {
            workoutGpsPointCount += 1
            if (workoutGpsPointCount == 1) {
                log(ctx, "开始向手环上报运动定位（约 1Hz）")
            }
        } else if (!workoutGpsSendFailedLogged) {
            workoutGpsSendFailedLogged = true
            log(ctx, "运动定位上报失败（会话不可用或写入异常）")
        }
    }

    private fun resetWorkoutGps(reason: String? = null) {
        val had = workoutGpsStarted || workoutGpsAssist != null
        cancelWorkoutGpsTimeout()
        runCatching { workoutGpsAssist?.stop() }
        workoutGpsAssist = null
        workoutGpsStarted = false
        workoutGpsFixAcquired = false
        workoutStarted = false
        workoutGpsPointCount = 0
        workoutGpsSendFailedLogged = false
        workoutGpsRequestAtMs = 0L
        workoutGpsVisibilityLogged = false
        workoutGpsSlowFixLogged = false
        workoutGpsProviderEnabled = null
        pendingWorkoutOpenSport = null
        lastWorkoutGpsLocation = null
        lastWorkoutRepeatReplyLogAt = 0L
        if (had && reason != null) {
            appContext?.let { log(it, reason) }
        }
        // 运动结束后回到按需采样；手环页在前台可见时保持常开。
        if (had && authenticated && session != null) {
            if (wantLiveStream()) startRealtimeStream(forceDownlink = false) else enterBackgroundSampling()
        }
    }

    // ---------- GATT 回调 ----------

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            // 旧 GATT 句柄关闭后的迟到回调不能干扰当前新连接（蓝牙快速开关场景常见）
            if (g !== gatt) {
                runCatching { g.close() }
                return
            }
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                main.post {
                    if (g !== gatt) return@post
                    log("已建立 GATT 连接，协商 MTU…")
                    if (!g.requestMtu(517)) {
                        log("MTU 协商请求失败，继续服务发现")
                        g.discoverServices()
                    }
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                main.post {
                    if (g !== gatt) return@post
                    val wasAuthenticated = authenticated
                    authenticated = false
                    closeGatt()
                    // 诊断：连接失败（如 status=133）也走这个分支，记录 status 以区分「连不上」与「连上后断开」
                    if (!wasAuthenticated) log("连接未建立 status=$status")
                    if (wasAuthenticated) log("手环连接已断开")
                    val ctx = appContext
                    if (ctx != null && MiBandStore.isEnabled(ctx) && !manualDisconnect) {
                        if (bluetoothAdapter(ctx)?.isEnabled != true) {
                            // 系统蓝牙已关闭：不要继续消耗重试次数，等待 STATE_ON 广播统一恢复
                            enterBluetoothOffWaiting(ctx)
                            return@post
                        }
                        if (bluetoothReconnectController.isReconnecting) {
                            bluetoothReconnectController.onAttemptFailure(
                                if (wasAuthenticated) "手环连接已断开" else "连接未建立 status=$status",
                            )
                            return@post
                        }
                        // 统一走指数退避重连，避免短时间反复建连/寻呼手环
                        scheduleAutoReconnect()
                    } else if (bluetoothReconnectController.isReconnecting) {
                        // 蓝牙关闭流程中取消连接时由状态机接管，避免把状态覆盖成未连接
                        bluetoothReconnectController.onAttemptFailure("连接已取消")
                    } else {
                        updatePhase(Phase.IDLE, "未连接")
                    }
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, newMtu: Int, status: Int) {
            if (g !== gatt) return
            main.post {
                if (g !== gatt) return@post
                mtu = if (status == BluetoothGatt.GATT_SUCCESS) newMtu else 23
                log("MTU=$mtu")
                g.discoverServices()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (g !== gatt) return
            main.post {
                if (g !== gatt) return@post
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    log("服务发现失败 status=$status")
                    updatePhase(Phase.ERROR, "服务发现失败")
                    closeGatt()
                    return@post
                }
                log("发现服务：" + g.services.joinToString(" ") { shortUuid(it.uuid) })
                setupChannel(g)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (g !== gatt) return
            main.post {
                if (g !== gatt) return@post
                onCccdWritten(g, descriptor, status)
            }
        }

        @Deprecated("API 33 起改用带 value 的重载")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
            if (g !== gatt) return
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: return
            onNotify(characteristic.uuid, value)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (g !== gatt) return
            onNotify(characteristic.uuid, value)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (g !== gatt) return
            main.post {
                if (g === gatt) onWriteDone(status)
            }
        }
    }

    // ---------- 通道建立 ----------

    private val cccdQueue = ArrayDeque<BluetoothGattCharacteristic>()
    private var cccdInFlight = false
    private var v1CmdRead: BluetoothGattCharacteristic? = null
    private var v1CmdWrite: BluetoothGattCharacteristic? = null
    private var v1Activity: BluetoothGattCharacteristic? = null
    private var v1Upload: BluetoothGattCharacteristic? = null
    private var v2Rx: BluetoothGattCharacteristic? = null
    private var v2Tx: BluetoothGattCharacteristic? = null
    private var channelKind: BandChannelKind = BandChannelKind.V2

    @SuppressLint("MissingPermission")
    private fun setupChannel(g: BluetoothGatt) {
        val service = g.getService(UUID_SERVICE)
        if (service == null) {
            log("未找到 FE95 服务，设备可能不是受支持的小米手环")
            updatePhase(Phase.ERROR, "未找到小米 BLE 服务")
            closeGatt()
            return
        }
        val chars = service.characteristics
        fun find(u: UUID) = chars.firstOrNull { it.uuid == u }
        // 诊断：记录固件实际暴露的特征，便于判断该型号走哪条通道
        log("FE95 特征：" + chars.joinToString(" ") { shortUuid(it.uuid) + propTag(it) })
        v1CmdRead = find(UUID_V1_CMD_READ)
        v1CmdWrite = find(UUID_V1_CMD_WRITE)
        v1Activity = find(UUID_V1_ACTIVITY)
        v1Upload = find(UUID_V1_UPLOAD)
        v2Rx = find(UUID_V2_RX)
        v2Tx = find(UUID_V2_TX)
        val toNotify: List<BluetoothGattCharacteristic>
        if (v2Rx != null && v2Tx != null) {
            channelKind = BandChannelKind.V2
            toNotify = listOf(v2Rx!!)
            log("使用 BLE V2 通道（005E/005F）")
        } else if (v1CmdRead != null && v1CmdWrite != null && v1Activity != null) {
            channelKind = BandChannelKind.V1
            toNotify = listOfNotNull(v1CmdRead, v1CmdWrite, v1Activity)
            log("使用 BLE V1 通道（0051/0052/0053）")
        } else {
            log("未找到可用的手环数据通道：需要 005E/005F（V2）或 0051/0052/0053（V1）")
            updatePhase(Phase.ERROR, "设备不支持直连协议")
            closeGatt()
            return
        }
        updatePhase(Phase.AUTHENTICATING, "正在认证…")
        cccdQueue.clear()
        cccdInFlight = false
        for (c in toNotify) {
            runCatching { g.setCharacteristicNotification(c, true) }
            if (c.getDescriptor(UUID_CCCD) != null) cccdQueue.addLast(c)
        }
        if (cccdQueue.isEmpty()) startSession(g) else writeNextCccd(g)
    }

    /** 标准蓝牙 base UUID 缩短显示（0000005e → 005e），非标准形式保留完整 UUID。 */
    private fun shortUuid(u: UUID): String {
        val s = u.toString()
        val base = "-0000-1000-8000-00805f9b34fb"
        return if (s.length == 8 + base.length && s.startsWith("0000") && s.endsWith(base)) s.substring(4, 8) else s
    }

    /** 特征能力简写：r=可读、w=可写、n=可通知，用于日志判断通道是否可用。 */
    private fun propTag(c: BluetoothGattCharacteristic): String {
        val p = c.properties
        val tags = buildString {
            if (p and BluetoothGattCharacteristic.PROPERTY_READ != 0) append('r')
            if (p and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) append('w')
            if (p and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) append('n')
        }
        return if (tags.isEmpty()) "" else "($tags)"
    }

    @SuppressLint("MissingPermission")
    private fun writeNextCccd(g: BluetoothGatt) {
        if (cccdInFlight) return
        val c = cccdQueue.removeFirstOrNull()
        if (c == null) {
            startSession(g)
            return
        }
        val cccd = c.getDescriptor(UUID_CCCD) ?: run {
            writeNextCccd(g)
            return
        }
        cccdInFlight = true
        // Android GATT 同一时刻只能有一个未完成的描述符写操作，必须串行写，否则会丢回调卡死
        val ok = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                    BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
        } catch (e: Exception) {
            log("开启通知异常：${e.message}")
            false
        }
        if (!ok) {
            cccdInFlight = false
            log("开启通知失败，重试 ${c.uuid}")
            main.postDelayed({ if (gatt === g) writeNextCccd(g) }, 80L)
        }
    }

    private fun onCccdWritten(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
        cccdInFlight = false
        if (status != BluetoothGatt.GATT_SUCCESS) log("开启通知失败 status=$status (${descriptor.uuid})")
        // 不论成功失败都继续下一个 CCCD，避免单个特征异常导致整个认证流程卡死
        writeNextCccd(g)
    }

    private fun startSession(g: BluetoothGatt) {
        val ctx = appContext ?: return
        val key = MiBandStore.parseAuthKey(authKeyForAddress(ctx, connectingAddress)) ?: return
        val t = GattTransport(g, channelKind)
        transport = t
        val s = MiBandSession(key, t, sessionListener)
        cancelLiveKeepalive()
        liveStreamOn = false
        session = s
        s.start()
    }

    private val sessionListener = object : MiBandSession.Listener {
        override fun onLog(line: String) {
            log(line)
        }

        override fun onAuthResult(ok: Boolean, message: String) {
            main.post {
                if (ok) {
                    authFailed = false
                    authenticated = true
                    reconnectAttempts = 0
                    lastRxAt = System.currentTimeMillis()
                    probeSentAt = 0L
                    log("认证成功")
                    updatePhase(Phase.CONNECTED, "已连接")
                    bluetoothReconnectController.onAttemptSuccess()
                    val s = session ?: return@post
                    runCatching { s.requestBattery() }
                    runCatching { s.requestDeviceInfo() }
                    runCatching { s.requestDeviceState() }
                    runCatching { s.syncClock() }
                    runCatching { s.syncWeatherPrefs() }
                    runCatching { s.requestWeatherLocations() }
                    runCatching { s.requestWatchfaceList() }
                    runCatching { s.listQuickApps() }
                    runCatching { s.requestWorkoutTypes() }
                    // 应用在前台且手环页可见，或运动期间实时流常开；其余时间按档位开窗采样以降低手环耗电。
                    if (wantLiveStream()) {
                        startRealtimeStream(forceDownlink = false)
                    } else {
                        enterBackgroundSampling()
                    }
                    // 连接建立后按 TTL 自动刷新星历（新鲜则不请求，弱网不会反复打点）。
                    appContext?.let { ctx -> refreshGnssEphemeris(ctx, force = false) }
                    // 认证前挂起的运动定位请求，此时补处理，手环不用一直等「卫星定位中」。
                    pendingWorkoutOpenSport?.let { sport -> handleWorkoutOpenRequest(sport) }
                    scheduleAutoSync()
                    weatherRetryAttempt = 0
                    cancelWeatherRetry()
                    appContext?.let { syncWeatherNow(it, "connected") }
                    pendingResource?.let { pending ->
                        pendingResource = null
                        appContext?.let { ctx ->
                            when (pending.kind) {
                                ResourceKind.WATCHFACE -> {
                                    log(ctx, "安装待处理的表盘 ${pending.name}")
                                    startInstall(ctx, s, pending.id, pending.name, pending.bytes)
                                }
                                ResourceKind.QUICK_APP -> {
                                    log(ctx, "安装待处理的快应用 ${pending.name}")
                                    startQuickAppInstall(
                                        ctx,
                                        s,
                                        pending.id,
                                        pending.name,
                                        pending.versionCode,
                                        pending.bytes,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    authenticated = false
                    authFailed = true
                    log("认证失败：$message")
                    manualDisconnect = true
                    clearPendingReconnect()
                    closeGatt()
                    if (bluetoothReconnectController.isReconnecting) {
                        bluetoothReconnectController.onAttemptFailure("认证失败：$message")
                    } else {
                        updatePhase(Phase.ERROR, "认证失败：密钥错误或已失效，请重新导入密钥")
                    }
                    log("已停止自动重连：密钥不匹配时反复建连会把手环挤出官方 App 连接，导致手环反复重连/异常重启")
                }
            }
        }

        override fun onBattery(battery: BandBattery) {
            val ctx = appContext ?: return
            MiBandStore.putBattery(ctx, battery.level, battery.charging)
            refreshFromStore()
            notifyBandSensorChange(ctx)
        }

        override fun onDeviceInfo(info: BandDeviceInfo) {
            val ctx = appContext ?: return
            val text = listOf(info.model, info.firmware, info.serialNumber).filter { it.isNotBlank() }.joinToString(" · ")
            MiBandStore.putDeviceInfo(ctx, text, info.model, info.firmware, info.serialNumber)
            log("设备信息：$text")
            refreshFromStore()
            notifyBandSensorChange(ctx)
        }

        override fun onDeviceState(state: BandDeviceState) {
            val ctx = appContext ?: return
            MiBandStore.putDeviceState(ctx, state.worn, state.asleep)
            refreshFromStore()
            notifyBandSensorChange(ctx)
        }

        override fun onLiveStats(stats: BandLiveStats) {
            val ctx = appContext ?: return
            val now = System.currentTimeMillis()
            lastLiveStatsAt = now // 记录任意实时帧到达时间，供保活判断流是否真的静默
        val intervalSeconds = _state.value.updateIntervalSec
        if (!BandUpdateFrequencyPolicy.shouldAcceptLiveStats(
                    intervalSeconds = intervalSeconds,
                    lastAcceptedAtMs = lastLiveAcceptAt,
                    nowMs = now,
                )
            ) {
                return
            }
            lastLiveAcceptAt = now
            MiBandStore.putLiveStats(ctx, stats.steps, stats.calories, stats.heartRate, stats.standingHours)
            val heartSamples = if (stats.heartRate in 1..250) {
                mergeHeartSamples(_state.value.heartSamples, listOf(Instant.now().epochSecond to stats.heartRate))
            } else {
                _state.value.heartSamples
            }
            _state.value = _state.value.copy(cache = MiBandStore.cache(ctx), heartSamples = heartSamples)
            notifyBandSensorChange(ctx)
        }

        override fun onWatchfaces(watchfaces: List<BandWatchface>) {
            _state.value = _state.value.copy(watchfaces = watchfaces, watchfaceDeletingId = "")
        }

        override fun onWorkoutTypes(types: List<BandWorkoutType>) {
            _state.value = _state.value.copy(workoutTypes = types)
        }

        override fun onWorkoutOpenRequested(sport: Int, unknown2: Int?) {
            main.post { handleWorkoutOpenRequest(sport) }
        }

        override fun onWorkoutStatus(status: BandWorkoutStatus) {
            log("运动状态：类型=${status.sport} 状态=${status.state}")
            _state.value = _state.value.copy(workoutStatus = status)
            main.post { handleWorkoutStatusForGps(status) }
        }

        override fun onActivityData(data: BandActivityData) {
            val ctx = appContext ?: return
            applyActivityData(ctx, data)
        }

        override fun onWatchfaceInstallProgress(percent: Int) {
            _state.value = _state.value.copy(
                watchfaceInstalling = true,
                watchfaceInstallProgress = percent,
                watchfaceInstallMessage = "表盘上传中 $percent%",
            )
        }

        override fun onWatchfaceInstallFinished(success: Boolean, message: String) {
            _state.value = _state.value.copy(
                watchfaceInstalling = false,
                watchfaceInstallingId = "",
                watchfaceInstallProgress = if (success) 100 else _state.value.watchfaceInstallProgress,
                watchfaceInstallMessage = message,
            )
            log(message)
            toast(message)
        }

        override fun onQuickAppInstallProgress(percent: Int) {
            _state.value = _state.value.copy(
                quickAppInstalling = true,
                quickAppInstallProgress = percent,
                quickAppInstallMessage = "快应用上传中 $percent%",
            )
        }

        override fun onQuickAppInstallFinished(success: Boolean, message: String) {
            _state.value = _state.value.copy(
                quickAppInstalling = false,
                quickAppInstallProgress = if (success) 100 else _state.value.quickAppInstallProgress,
                quickAppInstallMessage = message,
            )
            log(message)
            toast(message)
        }

        override fun onQuickApps(apps: List<BandInstalledApp>) {
            _state.value = _state.value.copy(quickApps = apps)
        }

        override fun onQuickAppUninstallFinished(success: Boolean, id: String, message: String) {
            log(message)
            toast(message)
        }

        override fun onBandRequest(action: String, detail: String) {
            log("手环请求：$action $detail")
            when (action) {
                "assistant" -> appContext?.let { openVoiceAssistant(it) }
                "call_reject" -> appContext?.let { rejectCurrentCall(it) }
                "call_ignore" -> appContext?.let { muteCurrentRinger(it) }
            }
        }

        override fun onFindPhone(start: Boolean) {
            if (start) startPhoneRing() else stopPhoneRing()
        }

        override fun onWeatherRequested(locationCode: String?, locationName: String?) {
            main.post {
                if (!authenticated) return@post
                val ctx = appContext ?: return@post
                log(ctx, "手环请求天气：${locationName ?: locationCode ?: "当前位置"}，立即推送")
                syncWeatherNow(ctx, "band_request")
            }
        }
    }

    private fun applyActivityData(ctx: Context, data: BandActivityData) {
        val zone = ZoneId.systemDefault()
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        val today = Instant.now().atZone(zone).toLocalDate()
        val todayStr = today.format(fmt)
        // 取当天或最近一天的日汇总
        val daily = data.daily.maxByOrNull { it.dateEpochSec ?: 0L }
        if (daily != null) {
            val date = daily.dateEpochSec?.let { Instant.ofEpochSecond(it).atZone(zone).toLocalDate().format(fmt) } ?: todayStr
            MiBandStore.putToday(ctx, date, daily.steps, daily.calories, daily.distanceMeters, daily.hrResting)
            // 血氧只取「最近一天」的日汇总：手环日汇总里带 SpO2 均值/最低/最高（%），
            // 没有采样的日子三个槽位都是空，此时保留上一次有效值，避免卡片被空值刷掉。
            if (daily.spo2Avg != null || daily.spo2Min != null || daily.spo2Max != null) {
                MiBandStore.putSpo2(ctx, date, daily.spo2Avg, daily.spo2Min, daily.spo2Max)
                log(
                    "血氧：$date 日均 ${daily.spo2Avg ?: "-"}%" +
                        "（${daily.spo2Min ?: "-"}–${daily.spo2Max ?: "-"}%），来自手环日汇总",
                )
            } else {
                log("血氧：$date 手环日汇总未带血氧采样（手环全天血氧未开启或当日未佩戴测量）")
            }
        }
        val sleep = data.sleep.maxByOrNull { it.dateEpochSec ?: 0L } ?: data.sleep.maxByOrNull { it.totalMinutes }
        if (sleep != null) {
            val date = sleep.dateEpochSec?.let { Instant.ofEpochSecond(it).atZone(zone).toLocalDate().format(fmt) } ?: todayStr
            val report = runCatching { analyzeBandSleep(sleep) }.getOrElse { e ->
                MiBandStore.appendLog(appContext ?: ctx, "睡眠质量评估失败：${e.message}")
                null
            }
            val reportJson = report?.let { r ->
                runCatching { sleepReportJson.encodeToString(r) }.getOrNull()
            }
            MiBandStore.putSleep(
                ctx, date, sleep.totalMinutes, sleep.deepMinutes, sleep.lightMinutes,
                sleep.remMinutes, sleep.awakeMinutes,
                score = report?.score,
                reportJson = reportJson,
            )
        }
        log("活动数据：日汇总 ${data.daily.size} 条，睡眠 ${data.sleep.size} 条，手动心率 ${data.manualHeartRates.size} 条，明细心率 ${data.dailyHeartRates.size} 条")
        refreshFromStore()
        _state.value = _state.value.copy(
            heartSamples = mergeHeartSamples(
                _state.value.heartSamples,
                data.manualHeartRates + data.dailyHeartRates,
            ),
        )
        val rawJson = runCatching { bandActivityRawJson(data) }.getOrNull()
        BandSensorReporter.schedule(ctx, "activity_sync", rawJson)
        updatePhase(Phase.CONNECTED, "已连接")
    }

    /** 把手环活动文件的原始日汇总、睡眠阶段时间线和心率明细序列化为上报 raw 字段。 */
    private fun bandActivityRawJson(data: BandActivityData): String = buildJsonObject {
        put("source", "band_activity")
        put("daily", buildJsonArray {
            data.daily.forEach { d ->
                add(buildJsonObject {
                    d.dateEpochSec?.let { put("date_epoch_sec", it) }
                    d.steps?.let { put("steps", it) }
                    d.calories?.let { put("calories", it) }
                    d.distanceMeters?.let { put("distance_meters", it) }
                    d.hrResting?.let { put("hr_resting", it) }
                    d.hrMax?.let { put("hr_max", it) }
                    d.hrMin?.let { put("hr_min", it) }
                    d.hrAvg?.let { put("hr_avg", it) }
                    d.spo2Avg?.let { put("spo2_avg", it) }
                    d.spo2Min?.let { put("spo2_min", it) }
                    d.spo2Max?.let { put("spo2_max", it) }
                    d.standingHours?.let { put("standing_hours", it) }
                    d.stressAvg?.let { put("stress_avg", it) }
                })
            }
        })
        put("sleep", buildJsonArray {
            data.sleep.forEach { s ->
                add(buildJsonObject {
                    s.dateEpochSec?.let { put("date_epoch_sec", it) }
                    put("total_minutes", s.totalMinutes)
                    put("deep_minutes", s.deepMinutes)
                    put("light_minutes", s.lightMinutes)
                    put("rem_minutes", s.remMinutes)
                    put("awake_minutes", s.awakeMinutes)
                    s.bedTimeEpochSec?.let { put("bed_time_epoch_sec", it) }
                    s.wakeTimeEpochSec?.let { put("wake_time_epoch_sec", it) }
                    s.wakeCount?.let { put("wake_count", it) }
                    s.rawQuality?.let { put("raw_quality", it) }
                    put("stages", buildJsonArray {
                        s.stages.forEach { st ->
                            add(buildJsonObject {
                                put("timestamp_sec", st.timestampSec)
                                put("stage", st.stage.name)
                                put("raw", st.raw)
                                st.durationMinutes?.let { put("duration_minutes", it) }
                            })
                        }
                    })
                })
            }
        })
        put("manual_heart_rates", buildJsonArray {
            data.manualHeartRates.forEach { (ts, bpm) ->
                add(buildJsonObject { put("ts", ts); put("bpm", bpm) })
            }
        })
        put("daily_heart_rates", buildJsonArray {
            data.dailyHeartRates.forEach { (ts, bpm) ->
                add(buildJsonObject { put("ts", ts); put("bpm", bpm) })
            }
        })
    }.toString()

    private fun analyzeBandSleep(sleep: BandSleepSummary): SleepQualityReport? {
        val sorted = sleep.stages.sortedBy { it.timestampSec }
        val samples = sorted.mapIndexedNotNull { index, sample ->
            val stage = when (sample.stage) {
                SleepStage.AWAKE, SleepStage.NOT_SLEEP -> SleepStageId.WAKE
                SleepStage.LIGHT -> SleepStageId.LIGHT
                SleepStage.DEEP -> SleepStageId.DEEP
                SleepStage.REM -> SleepStageId.REM
                SleepStage.UNKNOWN -> null
            } ?: return@mapIndexedNotNull null
            val explicitSec = sample.durationMinutes?.takeIf { it > 0 }?.let { it * 60 }
            val nextTs = sorted.getOrNull(index + 1)?.timestampSec?.takeIf { it > sample.timestampSec }
            val endTs = nextTs ?: sleep.wakeTimeEpochSec?.takeIf { it > sample.timestampSec }
            val inferredSec = endTs?.let { (it - sample.timestampSec).coerceAtMost(12 * 3600L).toInt() }
            SleepRawSample(
                timestampSec = sample.timestampSec,
                stage = stage,
                durationSec = explicitSec ?: inferredSec,
            )
        }
        return if (samples.isNotEmpty()) {
            SleepQualityAnalyzer.analyze(samples)
        } else {
            SleepQualityAnalyzer.analyzeMinutes(
                sleep.totalMinutes, sleep.deepMinutes, sleep.lightMinutes,
                sleep.remMinutes, sleep.awakeMinutes,
            )
        }
    }

    private fun mergeHeartSamples(
        current: List<Pair<Long, Int>>,
        incoming: List<Pair<Long, Int>>,
    ): List<Pair<Long, Int>> {
        val byTime = LinkedHashMap<Long, Int>()
        (current + incoming)
            .filter { it.first > 0 && it.second in 1..250 }
            .sortedBy { it.first }
            .forEach { byTime[it.first] = it.second }
        return byTime.map { (ts, value) -> ts to value }.takeLast(MAX_HEART_SAMPLES)
    }

    private fun notifyBandSensorChange(ctx: Context) {
        BandSensorReporter.schedule(ctx, "band_update")
    }

    // ---------- 手环数据更新频率：配置下发与手机端节流 ----------

    /**
     * 向手环发送实时统计流开启命令；手环固件没有秒级频率字段，
     * 用于在鉴权成功与档位修改时开启/同步实时数据流。
     */
    private fun sendRealtimeStreamConfig(force: Boolean = false) {
        val s = session ?: return
        if (!force && liveStreamOn) return
        val ok = runCatching { s.startRealtimeStats() }.isSuccess
        if (ok) {
            liveStreamOn = true
        } else {
            log("下发手环更新频率命令失败")
        }
    }

    /**
     * 应用当前持久化的更新频率：
     *  - 保持手环实时流常开（避免频繁 stop/start 或重复开启导致首帧延迟、丢帧与掉线）；
     *  - 鉴权成功或档位修改时向手环下发实时流开启命令；
     *  - 手机端按配置档位节流接收、落盘与上报，修改档位后在现有会话上立即生效，不触发重连。
     */
    private fun cancelLiveKeepalive() {
        liveKeepaliveRunnable?.let { main.removeCallbacks(it) }
        liveKeepaliveRunnable = null
    }

    /** 手环实时统计流长时间静默后才补发一次开启命令，避免健康流被每 30 秒重复下发命令。 */
    private fun scheduleLiveKeepalive(seconds: Int) {
        cancelLiveKeepalive()
        if (!authenticated || session == null) return
        val r = object : Runnable {
            override fun run() {
                if (liveKeepaliveRunnable !== this) return
                if (!authenticated || session == null) return
                if (_state.value.updateIntervalSec != seconds) return
                val silentMs = System.currentTimeMillis() - lastLiveStatsAt
                if (lastLiveStatsAt <= 0L || silentMs >= LIVE_KEEPALIVE_SILENCE_MS) {
                    runCatching { session?.startRealtimeStats() }
                }
                main.postDelayed(this, LIVE_KEEPALIVE_MS)
            }
        }
        liveKeepaliveRunnable = r
        main.postDelayed(r, LIVE_KEEPALIVE_MS)
    }

    /**
     * 应用当前持久化的更新频率：
     *  - 保持手环实时流常开（避免频繁 stop/start 导致首帧延迟、丢帧与心率空值）；
     *  - 鉴权成功或档位修改时向手环下发实时流开启命令，并每 30 秒保活实时流；
     *  - 手机端按配置档位节流接收、落盘与上报，修改档位后在现有会话上立即生效，不触发重连。
     */
    private fun startRealtimeStream(forceDownlink: Boolean) {
        cancelLiveKeepalive()
        stopBackgroundSampling()
        if (!authenticated || session == null) return
        val seconds = BandUpdateFrequencyPolicy.normalize(_state.value.updateIntervalSec)
        sendRealtimeStreamConfig(force = forceDownlink)
        scheduleLiveKeepalive(seconds)
        log("数据更新频率生效：${seconds} 秒（手环实时流已开启，手机端按 ${seconds} 秒节流接收并上报）")
    }

    /** 当前是否应让手环实时流常开：应用在前台且手环页可见，或正在运动定位辅助。 */
    private fun wantLiveStream(): Boolean = (liveUiVisible && appInForeground) || workoutGpsAssist != null

    /** 手环页是否可见：可见且应用在前台时实时流常开，离开页面/退后台后切到按档位开窗采样。 */
    fun setLiveUiVisible(context: Context, visible: Boolean) {
        val ctx = context.applicationContext
        appContext = ctx
        if (liveUiVisible == visible) return
        liveUiVisible = visible
        if (!authenticated || session == null) return
        applyLiveStreamPolicy()
    }

    /**
     * 应用前后台切换（MainActivity.onStart/onStop 调用）。
     * 仅靠手环页的 DisposableEffect 无法感知 Home 键/息屏：那样 App 退到后台后 liveUiVisible 仍为 true，
     * 手环实时心率流会整夜常开并每 30 秒被重新下发开启命令，既耗电又干扰手环固件。
     */
    fun setAppInForeground(context: Context, foreground: Boolean) {
        val ctx = context.applicationContext
        appContext = ctx
        if (appInForeground == foreground) return
        appInForeground = foreground
        if (!authenticated || session == null) return
        applyLiveStreamPolicy()
    }

    private fun applyLiveStreamPolicy() {
        if (wantLiveStream()) startRealtimeStream(forceDownlink = false) else enterBackgroundSampling()
    }

    private fun stopBackgroundSampling() {
        backgroundSampleRunnable?.let { main.removeCallbacks(it) }
        backgroundSampleRunnable = null
        backgroundSampleStopRunnable?.let { main.removeCallbacks(it) }
        backgroundSampleStopRunnable = null
    }

    /**
     * 后台按需采样：手环实时流常开会让心率传感器持续工作，是手环耗电的主要来源。
     * 离开手环页/退到后台后改为「每 max(档位, 60) 秒开窗 12 秒」，采到数据即关闭；
     * 应用在前台且手环页可见、或运动期间仍常开，数据节奏与档位设置保持一致。
     */
    private fun enterBackgroundSampling() {
        cancelLiveKeepalive()
        stopBackgroundSampling()
        if (!authenticated || session == null) return
        val seconds = BandUpdateFrequencyPolicy.normalize(_state.value.updateIntervalSec)
        val intervalSec = maxOf(seconds, BACKGROUND_SAMPLE_MIN_INTERVAL_SEC).toLong()
        runCatching { session?.stopRealtimeStats() }
        liveStreamOn = false
        log(
            "实时流改为后台按需采样：每 ${intervalSec} 秒开窗 ${BACKGROUND_SAMPLE_WINDOW_MS / 1000} 秒" +
                "（应用前台手环页可见或运动期间仍常开）",
        )
        val r = object : Runnable {
            override fun run() {
                if (backgroundSampleRunnable !== this) return
                if (wantLiveStream() || !authenticated || session == null) return
                runCatching { session?.startRealtimeStats() }
                var stopRef: Runnable? = null
                val stop = Runnable {
                    if (backgroundSampleStopRunnable === stopRef) {
                        backgroundSampleStopRunnable = null
                        if (!wantLiveStream()) runCatching { session?.stopRealtimeStats() }
                    }
                }
                stopRef = stop
                backgroundSampleStopRunnable = stop
                main.postDelayed(stop, BACKGROUND_SAMPLE_WINDOW_MS)
                main.postDelayed(this, intervalSec * 1000L)
            }
        }
        backgroundSampleRunnable = r
        main.postDelayed(r, 1_500L)
    }

    private fun scheduleAutoSync() {
        autoSyncRunnable?.let { main.removeCallbacks(it) }
        val r = object : Runnable {
            override fun run() {
                val ctx = appContext ?: return
                if (authenticated) {
                    syncNow(ctx)
                    main.postDelayed(this, SYNC_INTERVAL_MS)
                }
            }
        }
        autoSyncRunnable = r
        main.postDelayed(r, 1500L)
        scheduleHeartbeat()
    }

    private fun scheduleHeartbeat() {
        heartbeatRunnable?.let { main.removeCallbacks(it) }
        val r = object : Runnable {
            override fun run() {
                if (authenticated) {
                    runCatching { session?.sendMmaHeartbeat() }
                    main.postDelayed(this, HEARTBEAT_INTERVAL_MS)
                }
            }
        }
        heartbeatRunnable = r
        main.postDelayed(r, 3_000L)
        scheduleHealthCheck()
    }

    /** 连接活性监测：长时间无上行数据先主动探测，仍无响应则断开并自动重连。 */
    private fun scheduleHealthCheck() {
        healthRunnable?.let { main.removeCallbacks(it) }
        val r = object : Runnable {
            override fun run() {
                if (!authenticated) return
                val installing = _state.value.watchfaceInstalling || _state.value.quickAppInstalling
                if (!installing) {
                    val now = System.currentTimeMillis()
                    val idle = now - lastRxAt
                    if (idle >= RX_STALE_MS) {
                        log("手环 ${idle / 1000} 秒无响应，连接可能已失效，正在重建连接")
                        val ctx = appContext ?: return
                        handleLinkLost(ctx, "连接已失效，正在重连…")
                        return
                    }
                    if (idle >= RX_IDLE_PROBE_MS && now - probeSentAt >= RX_IDLE_PROBE_MS) {
                        probeSentAt = now
                        runCatching { session?.requestBattery() }
                    }
                }
                main.postDelayed(this, HEALTH_CHECK_MS)
            }
        }
        healthRunnable = r
        main.postDelayed(r, HEALTH_CHECK_MS)
    }

    private fun stopHealthCheck() {
        healthRunnable?.let { main.removeCallbacks(it) }
        healthRunnable = null
        probeSentAt = 0L
    }

    private fun stopHeartbeat() {
        heartbeatRunnable?.let { main.removeCallbacks(it) }
        heartbeatRunnable = null
        stopHealthCheck()
    }

    // ---------- 数据通路 ----------

    private fun onNotify(uuid: UUID, value: ByteArray) {
        lastRxAt = System.currentTimeMillis()
        probeSentAt = 0L
        val s = session ?: return
        val channel = when (uuid) {
            UUID_V1_CMD_WRITE -> BandV1Channel.CMD_WRITE
            UUID_V1_ACTIVITY -> BandV1Channel.ACTIVITY
            UUID_V1_UPLOAD -> BandV1Channel.UPLOAD
            else -> BandV1Channel.CMD_READ
        }
        runCatching { s.onBytes(value, channel) }.onFailure { log("协议处理异常：${it.message}") }
    }

    private class GattTransport(private val g: BluetoothGatt, override val kind: BandChannelKind) : BandRawTransport {
        override val maxWriteSize: Int
            get() = (mtu - 3).coerceIn(20, 512)

        override fun sendBytes(data: ByteArray, channel: BandV1Channel) {
            if (kind == BandChannelKind.V2) {
                val tx = v2Tx ?: return
                val chunk = maxWriteSize
                var offset = 0
                while (offset < data.size) {
                    val end = minOf(offset + chunk, data.size)
                    enqueueWrite(tx, data.copyOfRange(offset, end))
                    offset = end
                }
            } else {
                val target = when (channel) {
                    BandV1Channel.CMD_WRITE -> v1CmdWrite
                    BandV1Channel.CMD_READ -> v1CmdRead
                    BandV1Channel.ACTIVITY -> v1Activity
                    BandV1Channel.UPLOAD -> v1Upload
                } ?: return
                enqueueWrite(target, data)
            }
        }

        private fun enqueueWrite(characteristic: BluetoothGattCharacteristic, data: ByteArray) {
            main.post {
                writeQueue.addLast(PendingWrite(characteristic, data))
                if (!writeInFlight) drainWrite()
            }
        }
    }

    private class SppTransport(override val kind: BandChannelKind) : BandRawTransport {
        override val maxWriteSize: Int = 990

        override fun sendBytes(data: ByteArray, channel: BandV1Channel) {
            sppWriteQueue.offer(data)
        }
    }

    @SuppressLint("MissingPermission")
    private fun drainWrite() {
        if (writeInFlight) return
        val g = gatt ?: return
        val next = writeQueue.removeFirstOrNull() ?: return
        writeInFlight = true
        val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeCharacteristic(next.characteristic, next.data, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) ==
                BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            next.characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            @Suppress("DEPRECATION")
            next.characteristic.value = next.data
            @Suppress("DEPRECATION")
            g.writeCharacteristic(next.characteristic)
        }
        if (!ok) {
            writeInFlight = false
            writeQueue.addFirst(next)
            main.postDelayed({ drainWrite() }, 20L)
            return
        }
        // 个别机型 no-response 写不回 onCharacteristicWrite，加看门狗避免队列卡死
        writeWatchdog?.let { main.removeCallbacks(it) }
        val wd = Runnable {
            if (writeInFlight) {
                writeInFlight = false
                drainWrite()
            }
        }
        writeWatchdog = wd
        main.postDelayed(wd, 400L)
    }

    private fun onWriteDone(status: Int) {
        writeInFlight = false
        writeWatchdog?.let { main.removeCallbacks(it) }
        if (status != BluetoothGatt.GATT_SUCCESS) log("写入失败 status=$status")
        drainWrite()
    }

    // ---------- 连接生命周期 ----------

    private fun scheduleConnectTimeout() {
        connectTimeout?.let { main.removeCallbacks(it) }
        val r = Runnable {
            connectTimeout = null
            val ctx = appContext ?: return@Runnable
            if (!authenticated && hasLiveConnection()) {
                log(ctx, "连接/认证超时（15 秒），关闭当前通道后重试")
                if (bluetoothReconnectController.isReconnecting) {
                    manualDisconnect = true
                    closeGatt()
                    bluetoothReconnectController.onAttemptFailure("连接超时（15 秒）")
                } else {
                    updatePhase(Phase.ERROR, "连接超时")
                    closeGatt()
                    if (MiBandStore.isEnabled(ctx) && !manualDisconnect) {
                        scheduleAutoReconnect()
                    }
                }
            }
        }
        connectTimeout = r
        main.postDelayed(r, CONNECT_TIMEOUT_MS)
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt() {
        stopHealthCheck()
        cancelLiveKeepalive()
        cancelWeatherRetry()
        autoSyncRunnable?.let { main.removeCallbacks(it) }
        autoSyncRunnable = null
        connectTimeout?.let { main.removeCallbacks(it) }
        connectTimeout = null
        writeWatchdog?.let { main.removeCallbacks(it) }
        writeWatchdog = null
        writeQueue.clear()
        writeInFlight = false
        closeSpp()
        runCatching { session?.close() }
        session = null
        transport = null
        val g = gatt
        gatt = null
        if (g != null) {
            runCatching { g.disconnect() }
            runCatching { g.close() }
        }
        v1CmdRead = null
        v1CmdWrite = null
        v1Activity = null
        v1Upload = null
        v2Rx = null
        v2Tx = null
        cccdQueue.clear()
        cccdInFlight = false
        authenticated = false
        liveStreamOn = false
        lastLiveAcceptAt = 0L
        lastRxAt = 0L
        probeSentAt = 0L
    }

    // ---------- 工具 ----------

    @SuppressLint("MissingPermission")
    private fun bluetoothAdapter(context: Context): BluetoothAdapter? = runCatching {
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        bm?.adapter
    }.getOrNull()

    private fun updatePhase(phase: Phase, text: String) {
        _state.value = _state.value.copy(phase = phase, statusText = text)
    }

    private fun log(context: Context, line: String) {
        if (appContext == null) appContext = context.applicationContext
        log(line)
    }

    private fun log(line: String) {
        val ctx = appContext ?: return
        MiBandStore.appendLog(ctx, line)
        _state.value = _state.value.copy(logs = MiBandStore.logs(ctx))
    }
}
