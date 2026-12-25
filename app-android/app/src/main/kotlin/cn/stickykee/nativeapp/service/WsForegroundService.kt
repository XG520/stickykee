package cn.stickykee.nativeapp.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import cn.stickykee.nativeapp.MainActivity
import cn.stickykee.nativeapp.band.MiBandRuntime
import cn.stickykee.nativeapp.band.MiBandStore
import cn.stickykee.nativeapp.call.CallManager
import cn.stickykee.nativeapp.common.realtime.CallStateHolder
import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.api.CallApi
import cn.stickykee.nativeapp.common.api.ImApi
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.common.realtime.WsClient
import cn.stickykee.nativeapp.common.realtime.WsStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 前台保活 + 后台实时通道：
 *  - 常驻低重要性通知保进程；
 *  - 自建 WS 连接（登录态从 NativePrefs 读取，不依赖 Activity 存活），
 *    收到消息推送时弹通知 / 超级岛；
 *  - 把同一个 WS 绑定给 [CallManager]，在 App 退后台/锁屏时仍能收到来电信令，
 *    触发全屏唤醒 + 悬浮来电 + 超级岛来电。
 *
 * 登出时由 UI 层 stop()，服务销毁会解绑 CallManager 并断 WS。
 */
class WsForegroundService : Service() {

    companion object {
        private const val CHANNEL_ID = "stickykee_native_keepalive"
        private const val NOTIF_ID = 20261207

        /** 启动保活服务（登录成功且会话元数据落盘后调用）。 */
        fun start(context: Context) {
            val app = context.applicationContext
            runCatching {
                val intent = Intent(app, WsForegroundService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(app, intent)
                } else {
                    app.startService(intent)
                }
            }
        }

        /** 停止保活服务（登出时调用）。 */
        fun stop(context: Context) {
            val app = context.applicationContext
            runCatching { app.stopService(Intent(app, WsForegroundService::class.java)) }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wsClient: WsClient? = null
    private var imApi: ImApi? = null
    private var eventsJob: Job? = null
    private var signalsJob: Job? = null
    private var statusJob: Job? = null
    private var callUiJob: Job? = null
    private var activeKey: String = ""
    // 同一条外部通知可能同时来自服务端广播与 HA mobile_app 事件，短窗口内去重。
    private val recentExternalNotify = ArrayDeque<Pair<String, Long>>()

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        // 前台服务声明失败（个别 ROM 对 specialUse 类型限制）时不能让异常抛到主线程把进程带崩
        val promoted = runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                buildNotification("实时连接已建立"),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                } else {
                    0
                },
            )
        }.onFailure {
            cn.stickykee.nativeapp.service.KeepAlive.log(this, "实时连接前台服务启动失败", it.message.orEmpty())
        }.isSuccess
        if (!promoted) {
            stopSelf()
            return
        }
        ensureRealtime()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureRealtime()
        // START_STICKY：进程被杀后系统自动重启服务（持久化会话仍在则自动重连）
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureRealtime() {
        if (!NativePrefs.hasSession(this)) {
            // 未登录/已登出：退出前台服务，不保留后台连接
            stopSelf()
            return
        }
        val baseUrl = NativePrefs.baseUrl(this)
        val token = NativePrefs.token(this)
        val username = NativePrefs.username(this)
        val instanceId = NativePrefs.instanceId(this)
        val deviceId = NativePrefs.deviceId(this).ifBlank {
            Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) ?: "native"
        }
        if (instanceId <= 0L) return
        val key = "$baseUrl|$token|$username|$instanceId|$deviceId"
        if (key == activeKey && wsClient != null && CallManager.isAttached()) return
        teardownRealtime()

        val api = ApiClient(baseUrl).also { it.configureAuth(token) }
        val ws = WsClient(EntityStateStore())
        val im = ImApi(api)
        val callApi = CallApi(api)
        wsClient = ws
        imApi = im
        activeKey = key

        CallManager.attach(applicationContext, ws, callApi, username, deviceId, scope)
        callUiJob = scope.launch {
            runCatching {
                CallStateHolder.state.collect { st ->
                    runCatching { CallUiController.apply(applicationContext, st) }
                }
            }
        }
        ws.connect(
            api.wsUrl(
                "ws",
                mapOf(
                    "instance" to instanceId.toString(),
                    "token" to token,
                    "device" to deviceId,
                ),
            ),
        )
        eventsJob = scope.launch {
            runCatching {
                ws.events.collect { type ->
                    if (type == "im") notifyLatestUnread(im)
                }
            }
        }
        // 处理 HA mobile_app / 后端广播的 notify_apk：本机通知 + 直接推送到手环。
        signalsJob = scope.launch {
            runCatching {
                ws.signals.collect { raw -> handleSignal(raw) }
            }
        }
        statusJob = scope.launch {
            runCatching {
                ws.status.collect { st ->
                    if (st == WsStatus.CONNECTED) notifyLatestUnread(im)
                }
            }
        }
    }

    private suspend fun notifyLatestUnread(im: ImApi) {
        runCatching { im.conversations() }.onSuccess { list ->
            val latest = list.filter { it.unread > 0 }.maxByOrNull { it.last.createdAt } ?: return
            val lastId = latest.last.id
            if (lastId <= NativePrefs.lastImNotifyMessageId(this)) return
            NativePrefs.setLastImNotifyMessageId(this, lastId)
            val preview = when (latest.last.type) {
                "text" -> latest.last.content
                "image" -> "[图片]"
                "audio" -> "[语音]"
                "device" -> "[设备]"
                "share" -> "[仪表盘共享]"
                "call" -> "[通话]"
                else -> "新消息"
            }
            NotificationService.showMessage(
                this,
                latest.user,
                preview.ifBlank { "新消息" },
                NativePrefs.isImDnd(this),
            )
            // 自己的通知会被 BandNotificationService 忽略，这里直接把手环当通知出口（聊天到手环）。
            if (MiBandStore.isEnabled(this)) {
                MiBandRuntime.pushPhoneNotification(
                    context = this,
                    packageName = this.packageName,
                    appName = "聊天",
                    title = latest.user,
                    body = preview.ifBlank { "新消息" },
                    epochSec = System.currentTimeMillis() / 1000L,
                )
            }
        }
    }

    /** 处理 WS 完整信号帧：notify_apk（HA 通知 / 后端止盈止损提醒）→ 手机通知 + 手环。 */
    private fun handleSignal(raw: String) {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
        when (obj.optString("type")) {
            "notify_apk" -> {
                val title = obj.optString("title").trim().ifBlank { "HA 通知" }
                val message = obj.optString("message").trim()
                if (message.isEmpty()) return
                val nowMs = System.currentTimeMillis()
                if (isDuplicateExternalNotify(title, message, nowMs)) return
                NotificationService.showMarketAlert(this, title, message)
                if (MiBandStore.isEnabled(this)) {
                    MiBandRuntime.pushPhoneNotification(
                        context = this,
                        packageName = this.packageName,
                        appName = "HA通知",
                        title = title,
                        body = message,
                        epochSec = nowMs / 1000L,
                    )
                }
            }
        }
    }

    private fun isDuplicateExternalNotify(title: String, message: String, nowMs: Long): Boolean {
        val key = "$title\u0000$message"
        recentExternalNotify.removeAll { nowMs - it.second > 30_000L }
        if (recentExternalNotify.any { it.first == key }) return true
        recentExternalNotify.addLast(key to nowMs)
        if (recentExternalNotify.size > 16) recentExternalNotify.removeFirst()
        return false
    }

    private fun teardownRealtime() {
        eventsJob?.cancel(); eventsJob = null
        signalsJob?.cancel(); signalsJob = null
        statusJob?.cancel(); statusJob = null
        callUiJob?.cancel(); callUiJob = null
        runCatching { CallUiController.dismiss(applicationContext) }
        runCatching { CallManager.detach() }
        runCatching { wsClient?.stop() }
        wsClient = null
        imApi = null
        activeKey = ""
    }

    override fun onDestroy() {
        teardownRealtime()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        scope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "实时连接保活",
                NotificationManager.IMPORTANCE_LOW, // 低重要性：无提示音、不打扰
            ).apply {
                description = "保持后台实时连接不断开，用于消息通知与来电唤醒"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val launchIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Sticky Kee 运行中")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(launchIntent)
            .setOngoing(true)
            .build()
    }
}