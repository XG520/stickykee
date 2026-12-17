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
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import cn.stickykee.nativeapp.band.protocol.BandActivityData
import cn.stickykee.nativeapp.band.protocol.BandBattery
import cn.stickykee.nativeapp.band.protocol.BandChannelKind
import cn.stickykee.nativeapp.band.protocol.BandDeviceInfo
import cn.stickykee.nativeapp.band.protocol.BandLiveStats
import cn.stickykee.nativeapp.band.protocol.BandRawTransport
import cn.stickykee.nativeapp.band.protocol.BandV1Channel
import cn.stickykee.nativeapp.band.protocol.MiBandSession
import cn.stickykee.nativeapp.service.MiBandService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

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

    private const val CONNECT_TIMEOUT_MS = 15_000L
    private const val SCAN_TIMEOUT_MS = 20_000L
    private const val SYNC_INTERVAL_MS = 30 * 60 * 1000L

    enum class Phase { IDLE, SCANNING, CONNECTING, AUTHENTICATING, CONNECTED, SYNCING, ERROR }

    data class FoundDevice(val address: String, val name: String, val rssi: Int)

    data class UiState(
        val phase: Phase = Phase.IDLE,
        val statusText: String = "未连接",
        val scanResults: List<FoundDevice> = emptyList(),
        val connectedName: String = "",
        val connectedAddress: String = "",
        val cache: MiBandCache = MiBandCache(),
        val logs: List<String> = emptyList(),
    )

    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    private var appContext: Context? = null
    private var gatt: BluetoothGatt? = null
    private var session: MiBandSession? = null
    private var transport: GattTransport? = null
    private var scanned = LinkedHashMap<String, FoundDevice>()
    @Volatile private var scanCallback: ScanCallback? = null
    private var connectingAddress = ""
    @Volatile private var mtu = 23
    @Volatile private var authenticated = false
    private var manualDisconnect = false
    private var reconnectAttempts = 0
    private var autoSyncRunnable: Runnable? = null
    private var connectTimeout: Runnable? = null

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
            connectedName = MiBandStore.deviceName(ctx),
            connectedAddress = MiBandStore.deviceAddress(ctx),
        )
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
            MiBandService.start(context)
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

    /** 自动重连入口（服务启动/开机时调用，无权限或未配置则静默跳过）。 */
    fun autoConnectIfEnabled(context: Context) {
        appContext = context.applicationContext
        if (!MiBandStore.isEnabled(context)) return
        refreshFromStore()
        if (!hasPermissions(context)) {
            log(context, "缺少蓝牙权限，无法自动连接手环")
            return
        }
        val address = MiBandStore.deviceAddress(context)
        val key = MiBandStore.parseAuthKey(MiBandStore.authKeyHex(context))
        if (address.isBlank() || key == null) return
        if (gatt != null) return
        connectSaved(context, userInitiated = false)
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
        return true
    }

    fun saveDevice(context: Context, address: String, name: String) {
        appContext = context.applicationContext
        MiBandStore.setDevice(context, address, name)
        refreshFromStore()
    }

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
        _state.value = _state.value.copy(scanResults = emptyList())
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
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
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
        val name = runCatching { device.name }.getOrNull().orEmpty()
        val record = result.scanRecord
        val serviceHit = record?.serviceUuids?.any { it.uuid == UUID_SERVICE } == true
        val saved = MiBandStore.deviceAddress(ctx)
        val looksBand = name.contains("Xiaomi", ignoreCase = true) || name.contains("Mi Band", ignoreCase = true) ||
            name.contains("Smart Band", ignoreCase = true) || name.contains("Band", ignoreCase = true)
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
        connect(ctx, address, userInitiated)
    }

    @SuppressLint("MissingPermission")
    fun connect(context: Context, address: String, userInitiated: Boolean = true) {
        appContext = context.applicationContext
        val ctx = context.applicationContext
        if (!hasPermissions(ctx)) {
            log(ctx, "缺少蓝牙权限")
            return
        }
        val adapter = bluetoothAdapter(ctx)
        if (adapter == null || !adapter.isEnabled) {
            updatePhase(Phase.ERROR, "蓝牙未开启")
            log(ctx, "蓝牙未开启")
            return
        }
        val key = MiBandStore.parseAuthKey(MiBandStore.authKeyHex(ctx))
        if (key == null) {
            log(ctx, "auth key 格式不正确（需 32 位 hex）")
            return
        }
        stopScan()
        closeGatt()
        manualDisconnect = false
        connectingAddress = address
        authenticated = false
        mtu = 23
        updatePhase(Phase.CONNECTING, "正在连接手环…")
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull()
        if (device == null) {
            updatePhase(Phase.ERROR, "设备地址无效")
            log(ctx, "设备地址无效：$address")
            return
        }
        log(ctx, "连接 ${MiBandStore.deviceName(ctx).ifBlank { address }} ($address)")
        val g = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(ctx, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(ctx, false, gattCallback)
        }
        if (g == null) {
            updatePhase(Phase.ERROR, "发起连接失败")
            return
        }
        gatt = g
        scheduleConnectTimeout()
    }

    /** 前台服务销毁时调用：释放 GATT 资源，不触发重连。 */
    fun hostDestroyed() {
        main.removeCallbacksAndMessages(null)
        manualDisconnect = true
        closeGatt()
        _state.value = _state.value.copy(phase = Phase.IDLE, statusText = "未连接")
    }

    fun disconnect(context: Context, userInitiated: Boolean = true) {
        appContext = context.applicationContext
        if (userInitiated) manualDisconnect = true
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

    // ---------- GATT 回调 ----------

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                main.post {
                    log("已建立 GATT 连接，协商 MTU…")
                    if (!g.requestMtu(517)) {
                        log("MTU 协商请求失败，继续服务发现")
                        g.discoverServices()
                    }
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                main.post {
                    val wasAuthenticated = authenticated
                    authenticated = false
                    closeGatt()
                    if (wasAuthenticated) log("手环连接已断开")
                    if (MiBandStore.isEnabled(appContext!!) && !manualDisconnect) {
                        val delay = minOf(30_000L, 3_000L * (reconnectAttempts + 1))
                        reconnectAttempts += 1
                        updatePhase(Phase.CONNECTING, "连接断开，${delay / 1000} 秒后重试")
                        main.postDelayed({ connectSaved(appContext!!, userInitiated = false) }, delay)
                    } else {
                        updatePhase(Phase.IDLE, "未连接")
                    }
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, newMtu: Int, status: Int) {
            main.post {
                mtu = if (status == BluetoothGatt.GATT_SUCCESS) newMtu else 23
                log("MTU=$mtu")
                g.discoverServices()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            main.post {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    log("服务发现失败 status=$status")
                    updatePhase(Phase.ERROR, "服务发现失败")
                    closeGatt()
                    return@post
                }
                setupChannel(g)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            main.post { onCccdWritten(g, descriptor, status) }
        }

        @Deprecated("API 33 起改用带 value 的重载")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: return
            onNotify(characteristic.uuid, value)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            onNotify(characteristic.uuid, value)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            main.post { onWriteDone(status) }
        }
    }

    // ---------- 通道建立 ----------

    private var pendingCccd = 0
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
            log("未找到可用的手环数据通道")
            updatePhase(Phase.ERROR, "设备不支持直连协议")
            closeGatt()
            return
        }
        pendingCccd = toNotify.size
        updatePhase(Phase.AUTHENTICATING, "正在认证…")
        for (c in toNotify) {
            g.setCharacteristicNotification(c, true)
            val cccd = c.getDescriptor(UUID_CCCD)
            if (cccd == null) {
                pendingCccd -= 1
                continue
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            } else {
                @Suppress("DEPRECATION")
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
        }
        if (pendingCccd <= 0) startSession(g)
    }

    private fun onCccdWritten(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
        pendingCccd -= 1
        if (status != BluetoothGatt.GATT_SUCCESS) log("开启通知失败 status=$status")
        if (pendingCccd <= 0) startSession(g)
    }

    private fun startSession(g: BluetoothGatt) {
        val ctx = appContext ?: return
        val key = MiBandStore.parseAuthKey(MiBandStore.authKeyHex(ctx)) ?: return
        val t = GattTransport(g, channelKind)
        transport = t
        val s = MiBandSession(key, t, sessionListener)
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
                    authenticated = true
                    reconnectAttempts = 0
                    log("认证成功")
                    updatePhase(Phase.CONNECTED, "已连接")
                    val s = session ?: return@post
                    runCatching { s.requestBattery() }
                    runCatching { s.requestDeviceInfo() }
                    runCatching { s.startRealtimeStats() }
                    scheduleAutoSync()
                } else {
                    authenticated = false
                    log("认证失败：$message")
                    updatePhase(Phase.ERROR, "认证失败：$message")
                    manualDisconnect = true
                    closeGatt()
                }
            }
        }

        override fun onBattery(battery: BandBattery) {
            val ctx = appContext ?: return
            MiBandStore.putBattery(ctx, battery.level, battery.charging)
            refreshFromStore()
        }

        override fun onDeviceInfo(info: BandDeviceInfo) {
            val ctx = appContext ?: return
            val text = listOf(info.model, info.firmware, info.serialNumber).filter { it.isNotBlank() }.joinToString(" · ")
            MiBandStore.putDeviceInfo(ctx, text)
            log("设备信息：$text")
            refreshFromStore()
        }

        override fun onLiveStats(stats: BandLiveStats) {
            val ctx = appContext ?: return
            MiBandStore.putLiveStats(ctx, stats.steps, stats.calories, stats.heartRate, stats.standingHours)
            _state.value = _state.value.copy(cache = MiBandStore.cache(ctx))
        }

        override fun onActivityData(data: BandActivityData) {
            val ctx = appContext ?: return
            applyActivityData(ctx, data)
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
        }
        val sleep = data.sleep.maxByOrNull { it.dateEpochSec ?: 0L } ?: data.sleep.maxByOrNull { it.totalMinutes }
        if (sleep != null) {
            val date = sleep.dateEpochSec?.let { Instant.ofEpochSecond(it).atZone(zone).toLocalDate().format(fmt) } ?: todayStr
            MiBandStore.putSleep(ctx, date, sleep.totalMinutes, sleep.deepMinutes, sleep.lightMinutes, sleep.remMinutes, sleep.awakeMinutes)
        }
        log("活动数据：日汇总 ${data.daily.size} 条，睡眠 ${data.sleep.size} 条，手动心率 ${data.manualHeartRates.size} 条")
        refreshFromStore()
        updatePhase(Phase.CONNECTED, "已连接")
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
    }

    // ---------- 数据通路 ----------

    private fun onNotify(uuid: UUID, value: ByteArray) {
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
            if (!authenticated && (gatt != null)) {
                log("连接/认证超时")
                updatePhase(Phase.ERROR, "连接超时")
                closeGatt()
                if (MiBandStore.isEnabled(appContext!!) && !manualDisconnect) {
                    main.postDelayed({ connectSaved(appContext!!, userInitiated = false) }, 5000L)
                }
            }
        }
        connectTimeout = r
        main.postDelayed(r, CONNECT_TIMEOUT_MS + 10_000L)
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt() {
        autoSyncRunnable?.let { main.removeCallbacks(it) }
        autoSyncRunnable = null
        connectTimeout?.let { main.removeCallbacks(it) }
        connectTimeout = null
        writeWatchdog?.let { main.removeCallbacks(it) }
        writeWatchdog = null
        writeQueue.clear()
        writeInFlight = false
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
        pendingCccd = 0
        authenticated = false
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
