package cn.stickykee.nativeapp.service

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import cn.stickykee.nativeapp.MainActivity
import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.api.SensorApi
import kotlinx.coroutines.runBlocking

/**
 * 传感器采集心跳前台服务（foregroundServiceType=location）。
 *
 * 采集上报必须由原生定时驱动，不能依赖 WebView / 前端页面存活：
 *  - 只在「实例 + 设备 + 启用项」都存在时运行，无启用项不采集并停止；
 *  - 启动立即上报一次，之后按持久化间隔排程心跳（设置页保存/切换开关会重启服务重排）；
 *  - 每次心跳前从服务端刷新本设备启用项与间隔，拉取失败用本地缓存值；
 *  - 电量 / 网络类型变化立即上报（trigger=event），事件按 30s 去抖避免回调风暴；
 *  - 定位监听在 SensorCollector（GPS + NETWORK + PASSIVE，按 §3 闸门更新缓存）。
 *
 * 服务侧不用协程作用域：Handler + HandlerThread 排程，网络调用以 runBlocking 单帧完成。
 * 进程被杀后 START_STICKY 自动重启，开机由 SensorBootReceiver 拉起。
 */
class SensorHeartbeatService : Service() {

    companion object {
        private const val CHANNEL_ID = "stickykee_sensor_heartbeat"
        private const val NOTIF_ID = 20261211
        private const val EVENT_MIN_GAP_MS = 30_000L
        private const val EXTRA_IMMEDIATE = "immediate"
        private const val ACTION_HEARTBEAT_ALARM = "cn.stickykee.nativeapp.action.SENSOR_HEARTBEAT_ALARM"
        private const val ALARM_REQUEST_CODE = 40703
        /** 闹钟比 Handler 心跳晚触发，仅在 CPU 休眠导致 Handler 停摆时兜底。 */
        private const val ALARM_GRACE_MS = 15_000L
        /** 服务端启用项刷新间隔：不必每次心跳都拉取配置，UI 保存时重启服务会立即生效。 */
        private const val CONFIG_REFRESH_GAP_MS = 5 * 60_000L
        /** 单轮采集/上报的 CPU 唤醒上限：完成后立即释放，不再永久持有 PARTIAL_WAKE_LOCK。 */
        private const val WAKE_LOCK_TIMEOUT_MS = 90_000L

        /** 用户主动停止（登出/关开关）：此时 onDestroy 不能触发保活重启。 */
        @Volatile private var userStopped = false

        /**
         * 启动（或重排）心跳服务：登录、实例切换、设置页保存开关时调用。
         * `immediate=false` 只按当前间隔重排心跳（调用方已经自己上报过一次时避免重复）。
         */
        fun start(context: Context, immediate: Boolean = true) {
            userStopped = false
            val intent = Intent(context, SensorHeartbeatService::class.java)
                .putExtra(EXTRA_IMMEDIATE, immediate)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        /** 停止心跳服务（登出 / 无启用项时调用）。 */
        fun stop(context: Context) {
            userStopped = true
            context.stopService(Intent(context, SensorHeartbeatService::class.java))
        }
    }

    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private var client: ApiClient? = null
    private var sensorApi: SensorApi? = null
    private var reporter: DeviceSensorReporter? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var lastEventAt = 0L
    private var lastConfigRefreshAt = 0L
    private var lastBatteryLevel = -1
    private var lastBatteryState = ""
    private var lastTransport = ""
    private var batteryReceiver: BroadcastReceiver? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    /** 是否成功以前台服务形式常驻；为 false 时不再安排重启，避免无权限期间反复拉起退出。 */
    private var foregroundPromoted = false

    private val heartbeat = object : Runnable {
        override fun run() {
            // 仅在真正执行采集/上报的这一小段时间持有 CPU 唤醒锁，完成后在 onReported 释放
            acquireWakeLock(WAKE_LOCK_TIMEOUT_MS)
            val snap = refreshConfig()
            if (snap == null) {
                KeepAlive.log(this@SensorHeartbeatService, "心跳停止：上下文不完整")
                releaseWakeLock()
                stopSelf()
                return
            }
            applyLocationRuntime(snap)
            registerBatteryAndNetwork(snap)
            KeepAlive.log(this@SensorHeartbeatService, "心跳触发", "间隔 ${snap.intervalSec}s")
            val intervalMs = snap.intervalSec.coerceIn(10, 3600) * 1000L
            // 先排下一次：即使本轮网络上报耗时或失败，也不会让心跳链断掉
            handler.removeCallbacks(this)
            handler.postDelayed(this, intervalMs)
            scheduleAlarm(intervalMs + ALARM_GRACE_MS)
            reporter?.report("periodic") { result -> onReported("periodic", result) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("sk-sensor-heartbeat").also { it.start() }
        handler = Handler(thread.looper)
        createNotificationChannel()
        foregroundPromoted = startForegroundInternal()
        if (!foregroundPromoted) {
            // 前台服务起不来（缺权限 / 系统拒绝），直接退出，不能让异常继续抛到主线程
            KeepAlive.log(this, "采集服务退出：前台服务无法启动")
            stopSelf()
            return
        }
        KeepAlive.log(this, "采集服务创建")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foregroundPromoted) {
            stopSelf()
            return START_NOT_STICKY
        }
        val fromAlarm = intent?.action == ACTION_HEARTBEAT_ALARM
        if (fromAlarm && userStopped) {
            stopSelf()
            return START_NOT_STICKY
        }
        userStopped = false
        val snap = SensorContextStore.read(this)
        if (!SensorContextStore.complete(snap)) {
            KeepAlive.log(this, "采集服务退出：上下文不完整")
            stopSelf()
            return START_NOT_STICKY
        }
        KeepAlive.log(this, "采集服务启动", "启用 ${snap.keys.size} 项 / 间隔 ${snap.intervalSec}s${if (fromAlarm) " / 闹钟唤醒" else ""}")
        if (!KeepAlive.ignoringBatteryOptimizations(this)) {
            KeepAlive.log(this, "尚未加入电池优化白名单", "系统可能限制深度休眠期间的网络与定时唤醒")
        }
        ensureReporter(snap)
        if (snap.keys.any { it.startsWith("band_") }) MiBandService.start(this)
        // 仅按启用项注册定位监听：仅订阅电池/网络等传感器时不启动 GNSS
        applyLocationRuntime(snap)
        registerBatteryAndNetwork(snap)
        handler.removeCallbacks(heartbeat)
        // 调用方已经自己上报过一次时（immediate=false）只重排心跳，避免重复上报；
        // 闹钟兜底触发时强制立刻补一轮，修复深度休眠后 Handler 停摆的问题。
        if (fromAlarm || intent?.getBooleanExtra(EXTRA_IMMEDIATE, true) != false) {
            // 闹钟唤醒时由系统短暂持锁拉起服务；在切换 Handler 线程前先续上本轮采集所需的短时锁
            acquireWakeLock(WAKE_LOCK_TIMEOUT_MS)
            handler.post(heartbeat)
        } else {
            val delayMs = snap.intervalSec.coerceIn(10, 3600) * 1000L
            handler.postDelayed(heartbeat, delayMs)
            scheduleAlarm(delayMs + ALARM_GRACE_MS)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        val stillEnabled = SensorContextStore.complete(SensorContextStore.read(this))
        handler.removeCallbacksAndMessages(null)
        cancelAlarm()
        releaseWakeLock()
        batteryReceiver?.let { runCatching { unregisterReceiver(it) } }
        batteryReceiver = null
        networkCallback?.let { cb ->
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            runCatching { cm?.unregisterNetworkCallback(cb) }
        }
        networkCallback = null
        SensorCollector.onSignificantMove = null
        SensorCollector.stopLocationTracking()
        SensorCollector.releaseSensorListeners()
        thread.quitSafely()
        val canKeepAlive = stillEnabled && !userStopped && foregroundPromoted
        KeepAlive.log(
            this,
            "采集服务销毁",
            when {
                userStopped || !stillEnabled -> "用户已停用"
                !foregroundPromoted -> "前台服务未起来，暂不重启"
                else -> "仍启用，安排重启"
            },
        )
        // 仍处于启用状态说明是被系统回收而非用户关闭，用 AlarmManager 立即拉回
        if (canKeepAlive) scheduleRestart()
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val stillEnabled = SensorContextStore.complete(SensorContextStore.read(this))
        val canKeepAlive = stillEnabled && !userStopped && foregroundPromoted
        KeepAlive.log(this, "任务被移除", if (canKeepAlive) "安排重启" else "不重启")
        if (canKeepAlive) scheduleRestart()
        super.onTaskRemoved(rootIntent)
    }

    // ---------- 后台心跳保活：CPU 唤醒锁 + AlarmManager 兜底 ----------

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock(timeoutMs: Long) {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        runCatching {
            val wl = wakeLock ?: pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "stickykee:sensor-heartbeat")
                .also {
                    it.setReferenceCounted(false)
                    wakeLock = it
                }
            // 到点由系统自动释放，避免网络卡死时 CPU 被永久唤醒
            wl.acquire(timeoutMs.coerceAtLeast(1_000L))
        }.onFailure { KeepAlive.log(this, "获取 CPU 唤醒锁失败", it.message.orEmpty()) }
    }

    private fun releaseWakeLock() {
        val wl = wakeLock
        wakeLock = null
        runCatching { if (wl?.isHeld == true) wl.release() }
    }

    private fun alarmPendingIntent(create: Boolean): PendingIntent? {
        val intent = Intent(this, SensorHeartbeatService::class.java).setAction(ACTION_HEARTBEAT_ALARM)
        val flags = PendingIntent.FLAG_IMMUTABLE or
            if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(this, ALARM_REQUEST_CODE, intent, flags)
        } else {
            PendingIntent.getService(this, ALARM_REQUEST_CODE, intent, flags)
        }
    }

    private fun scheduleAlarm(delayMs: Long) {
        runCatching {
            val am = getSystemService(AlarmManager::class.java) ?: return
            val pi = alarmPendingIntent(true) ?: return
            val triggerAt = SystemClock.elapsedRealtime() + delayMs.coerceAtLeast(5_000L)
            val exactAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            if (exactAllowed) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
            }
        }.onFailure { KeepAlive.log(this, "排程心跳闹钟失败", it.message.orEmpty()) }
    }

    private fun cancelAlarm() {
        runCatching {
            val am = getSystemService(AlarmManager::class.java) ?: return
            val pi = alarmPendingIntent(false) ?: return
            am.cancel(pi)
            pi.cancel()
        }
    }

    /** 被杀后 1 秒由系统重新拉起（前台服务 + START_STICKY 的兜底）。 */
    private fun scheduleRestart() {
        runCatching {
            val restart = Intent(applicationContext, SensorHeartbeatService::class.java)
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(this, 40702, restart, flags)
            } else {
                PendingIntent.getService(this, 40702, restart, flags)
            }
            val am = getSystemService(AlarmManager::class.java) ?: return
            am.set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 1_000L, pi)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ---------- 心跳与事件 ----------

    /**
     * 从服务端刷新本设备启用项与间隔并落盘；拉取失败返回本地缓存值。
     * 返回 null 表示上下文不完整（无 token / 实例 / 设备 / 启用项），调用方据此停止服务。
     */
    private fun refreshConfig(): SensorContextStore.Snapshot? {
        val snap = SensorContextStore.read(this)
        if (!SensorContextStore.complete(snap)) return null
        val now = SystemClock.elapsedRealtime()
        if (!cn.stickykee.nativeapp.common.util.SensorGates.configRefreshDue(now, lastConfigRefreshAt, CONFIG_REFRESH_GAP_MS)) return snap
        lastConfigRefreshAt = now
        val api = sensorApi ?: return null
        val all = runCatching { runBlocking { api.loadAll() } }.getOrNull() ?: return snap
        val mine = all[snap.deviceId] ?: return snap
        val keys = mine.filter { it.value == "true" }.keys
        if (keys.isEmpty()) {
            // 服务端已把所有采集项关掉：落盘空集合让心跳自行停止，不能继续按旧的启用列表上报
            SensorContextStore.save(this, snap.serverUrl, snap.token, snap.instanceId, snap.deviceId, snap.deviceName, emptySet(), snap.intervalSec, snap.trackEnabled)
            return null
        }
        val interval = mine["_interval"]?.toIntOrNull()?.coerceIn(10, 3600) ?: snap.intervalSec
        // 配置未变化时不重复整表写 SharedPreferences
        if (keys == snap.keys && interval == snap.intervalSec) return snap
        SensorContextStore.save(this, snap.serverUrl, snap.token, snap.instanceId, snap.deviceId, snap.deviceName, keys, interval, snap.trackEnabled)
        return SensorContextStore.read(this)
    }

    private fun reportEvent(trigger: String = "event") {
        val snap = SensorContextStore.read(this)
        if (!SensorContextStore.complete(snap)) return
        val now = System.currentTimeMillis()
        if (now - lastEventAt < EVENT_MIN_GAP_MS) return
        lastEventAt = now
        acquireWakeLock(WAKE_LOCK_TIMEOUT_MS)
        reporter?.report(trigger) { result -> onReported(trigger, result) }
    }

    /** 按当前启用项同步定位与地理围栏回调，定位项关闭时立即注销监听。 */
    private fun applyLocationRuntime(snap: SensorContextStore.Snapshot) {
        val needLocation = SensorCollector.needsLocation(snap.keys, snap.trackEnabled)
        SensorCollector.onSignificantMove = if (needLocation) {
            { handler.post { reportEvent("geofence") } }
        } else null
        SensorCollector.syncLocationTrackingFor(this, snap.keys, snap.trackEnabled)
    }

    /** 上报结果回写通知（成功显示项数与时间，失败显示原因）。 */
    private fun onReported(trigger: String, result: Result<Int>) {
        // 本轮采集/上报已结束，立即释放 CPU 唤醒锁
        releaseWakeLock()
        val text = result.fold(
            onSuccess = { "上次上报 $trigger：$it 项" },
            onFailure = { "上次上报失败：${it.message.orEmpty()}" },
        )
        KeepAlive.log(
            this,
            "上报完成",
            result.fold({ "$trigger · $it 项" }, { "$trigger · 失败：${it.message.orEmpty()}" }),
        )
        notify(text)
    }

    // ---------- 电量 / 网络事件 ----------

    private fun registerBatteryAndNetwork(snap: SensorContextStore.Snapshot) {
        val needBattery = "battery_level" in snap.keys || "battery_state" in snap.keys
        val needNetwork = "connection_type" in snap.keys || "network_quality" in snap.keys
        if (!needBattery) {
            batteryReceiver?.let { runCatching { unregisterReceiver(it) } }
            batteryReceiver = null
        }
        if (batteryReceiver == null && needBattery) {
            // 先用粘性广播取基线：注册瞬间会投递一次，不比对基线会把启动上报重复触发一遍
            val sticky = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            lastBatteryLevel = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            lastBatteryState = batteryStateOf(sticky)
            lastTransport = currentTransport()
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    val percent = if (level >= 0 && scale > 0) level * 100 / scale else -1
                    val state = batteryStateOf(intent)
                    if (percent == lastBatteryLevel && state == lastBatteryState) return
                    lastBatteryLevel = percent
                    lastBatteryState = state
                    reportEvent()
                }
            }
            batteryReceiver = receiver
            registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }

        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (!needNetwork) {
            networkCallback?.let { cb -> runCatching { cm?.unregisterNetworkCallback(cb) } }
            networkCallback = null
        }
        if (cm != null && networkCallback == null && needNetwork) {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { onTransportChanged() }
                override fun onLost(network: Network) { onTransportChanged() }
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { onTransportChanged() }
            }
            networkCallback = callback
            runCatching { cm.registerNetworkCallback(NetworkRequest.Builder().build(), callback) }
        }
    }

    private fun onTransportChanged() {
        val transport = currentTransport()
        if (transport == lastTransport) return
        lastTransport = transport
        reportEvent()
    }

    private fun currentTransport(): String {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) } ?: return "unavailable"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "unavailable"
        }
    }

    private fun batteryStateOf(intent: Intent?): String =
        when (intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "charging"
            BatteryManager.BATTERY_STATUS_FULL -> "full"
            BatteryManager.BATTERY_STATUS_DISCHARGING,
            BatteryManager.BATTERY_STATUS_NOT_CHARGING,
            -> "discharging"
            else -> ""
        }

    // ---------- 通知与上报出口 ----------

    /**
     * 按持久化上下文构建上报出口：token 变化（改密后服务端重发会话）时重建客户端。
     * 上报器不缓存实例 / 设备，每次上报都从持久化上下文读，实例切换后自然生效。
     */
    private fun ensureReporter(snap: SensorContextStore.Snapshot) {
        val existing = client
        if (existing == null || existing.baseUrl != snap.serverUrl || existing.token != snap.token) {
            client = ApiClient(snap.serverUrl).also { it.configureAuth(snap.token) }
            sensorApi = SensorApi(client!!)
        }
        if (reporter == null) reporter = DeviceSensorReporter(this, sensorApi!!)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "传感器采集",
                NotificationManager.IMPORTANCE_LOW, // 低重要性：无提示音、不打扰
            ).apply {
                description = "按间隔持续采集并上报本机传感器数据"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    /**
     * Android 14+ 必须按 Manifest 声明的类型启动前台服务，否则 startForeground 直接抛 SecurityException 杀死进程。
     * 规则：
     *  - 只有「前台定位 + 后台定位」都已授权时才用 location 类型（闹钟/开机从后台拉起时系统要求后台定位权限）；
     *  - 否则退化为 dataSync（无需运行时权限），定位采集由 SensorCollector 自行按权限闸门降级；
     *  - startForeground 失败时再兜底重试一次 dataSync，仍失败则让调用方停服而不是崩溃。
     */
    private fun startForegroundInternal(): Boolean {
        val fineGranted = ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val backgroundGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val locationType = fineGranted && backgroundGranted
        val type = if (locationType) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        val first = runCatching {
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification("按间隔采集中"), type)
        }.onFailure {
            KeepAlive.log(this, "采集前台服务启动失败", "type=$type · ${it.message.orEmpty()}")
        }.isSuccess
        if (first) return true
        if (type == ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) return false
        return runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                buildNotification("按间隔采集中"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        }.onFailure {
            KeepAlive.log(this, "采集前台服务 dataSync 兜底失败", it.message.orEmpty())
        }.isSuccess
    }

    private fun buildNotification(text: String): Notification {
        val launchIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("传感器采集运行中")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(launchIntent)
            .setOngoing(true)
            .build()
    }

    private fun notify(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
    }
}
