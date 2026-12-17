package cn.stickykee.nativeapp.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import cn.stickykee.nativeapp.MainActivity
import cn.stickykee.nativeapp.call.CallManager
import cn.stickykee.nativeapp.common.realtime.CallState
import cn.stickykee.nativeapp.common.realtime.CallStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 通话前台服务 + 悬浮来电通知：
 *  - 来电：发全屏唤醒通知（小米超级岛 call 样式），并在有悬浮窗权限时展示顶部悬浮来电卡片；
 *  - 去电 / 通话中：更新为常驻通话通知（带挂断动作）；
 *  - 结束 / 空闲：移除悬浮卡、关闭通知并停止服务。
 *
 * 铃声、震动与媒体由 [CallManager] 自己负责，这里只负责系统级通知/悬浮 UI。
 */
class CallForegroundService : Service() {

    companion object {
        private const val ACTION_START = "cn.stickykee.nativeapp.action.CALL_SERVICE_START"
        private const val WAKE_TAG = "stickykee:incoming-call"

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(
                    context.applicationContext,
                    Intent(context.applicationContext, CallForegroundService::class.java).setAction(ACTION_START),
                )
            }
        }

        /** 立即撤销通知；服务若在运行会自行 stopSelf（亦可由状态流驱动）。 */
        fun dismiss(context: Context) {
            val app = context.applicationContext
            NotificationService.cancelCall(app)
            runCatching { app.stopService(Intent(app, CallForegroundService::class.java)) }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateJob: Job? = null
    private var overlayView: View? = null
    private var overlayCaller: String = ""
    private var wakeLock: PowerManager.WakeLock? = null
    private var foregroundStarted = false

    private lateinit var wm: WindowManager

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        NotificationService.init(this)
        if (!foregroundStarted) startForegroundForState(CallStateHolder.state.value)
        observeState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foregroundStarted) startForegroundForState(CallStateHolder.state.value)
        observeState()
        return START_NOT_STICKY
    }

    private fun observeState() {
        if (stateJob?.isActive == true) return
        stateJob = scope.launch {
            CallStateHolder.state.collect { state -> applyState(state) }
        }
    }

    private fun startForegroundForState(state: CallState) {
        val notification = when (state) {
            is CallState.Incoming -> NotificationService.buildIncomingCall(this, state.callerName.ifBlank { state.callerId })
            is CallState.Outgoing -> NotificationService.buildOngoingCall(this, state.calleeName.ifBlank { state.calleeId }, "正在呼叫…")
            is CallState.InCall -> NotificationService.buildOngoingCall(this, state.peerId.ifBlank { "语音通话" }, "通话中")
            else -> NotificationService.buildOngoingCall(this, "语音通话", "正在连接…")
        }
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NotificationService.CALL_NOTIFICATION_ID, notification, type)
        foregroundStarted = true
    }

    private fun applyState(state: CallState) {
        when (state) {
            is CallState.Incoming -> {
                val caller = state.callerName.ifBlank { state.callerId }
                NotificationService.init(this)
                val notification = NotificationService.buildIncomingCall(this, caller)
                if (foregroundStarted) {
                    android.app.NotificationManagerCompat.from(this).notify(
                        NotificationService.CALL_NOTIFICATION_ID, notification,
                    )
                } else {
                    val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
                    ServiceCompat.startForeground(this, NotificationService.CALL_NOTIFICATION_ID, notification, type)
                    foregroundStarted = true
                }
                wakeScreen()
                showOverlayIfAllowed(caller)
            }
            is CallState.Outgoing -> {
                releaseWakeLock()
                removeOverlay()
                val notification = NotificationService.buildOngoingCall(this, state.calleeName.ifBlank { state.calleeId }, "正在呼叫…")
                if (foregroundStarted) {
                    android.app.NotificationManagerCompat.from(this).notify(
                        NotificationService.CALL_NOTIFICATION_ID, notification,
                    )
                } else startForegroundForState(state)
            }
            is CallState.InCall -> {
                releaseWakeLock()
                removeOverlay()
                val notification = NotificationService.buildOngoingCall(this, state.peerId.ifBlank { "语音通话" }, "通话中")
                if (foregroundStarted) {
                    android.app.NotificationManagerCompat.from(this).notify(
                        NotificationService.CALL_NOTIFICATION_ID, notification,
                    )
                } else startForegroundForState(state)
            }
            is CallState.Ended, is CallState.Idle -> {
                releaseWakeLock()
                removeOverlay()
                NotificationService.cancelCall(this)
                if (foregroundStarted) {
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    foregroundStarted = false
                }
                stopSelf()
            }
        }
    }

    private fun wakeScreen() {
        runCatching {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            @Suppress("DEPRECATION")
            val lock = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
                WAKE_TAG,
            )
            lock.acquire(10_000L)
            wakeLock = lock
        }
    }

    private fun releaseWakeLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
    }

    private fun removeOverlay() {
        val view = overlayView ?: return
        runCatching { wm.removeView(view) }
        overlayView = null
        overlayCaller = ""
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun showOverlayIfAllowed(caller: String) {
        if (!Settings.canDrawOverlays(this)) return
        if (overlayView != null && overlayCaller == caller) return
        removeOverlay()
        runCatching {
            val root = FrameLayout(this).apply {
                setPadding(dp(14), dp(14), dp(14), 0)
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(Color.parseColor("#F7F8FA"), 24)
                elevation = dp(12).toFloat()
                setPadding(dp(16), dp(14), dp(16), dp(14))
            }
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val avatar = TextView(this).apply {
                text = caller.trim().firstOrNull()?.toString()?.uppercase() ?: "来"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                gravity = Gravity.CENTER
                background = rounded(Color.parseColor("#2F7CF6"), 22)
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            }
            val titles = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val title = TextView(this).apply {
                text = "语音来电 · $caller"
                setTextColor(Color.parseColor("#101828"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            }
            val sub = TextView(this).apply {
                text = "邀请你进行语音通话"
                setTextColor(Color.parseColor("#667085"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            }
            titles.addView(title)
            titles.addView(sub)
            top.addView(avatar)
            top.addView(titles)
            card.addView(top)

            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, 0)
            }
            val reject = TextView(this).apply {
                text = "拒绝"
                setTextColor(Color.parseColor("#D92D20"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                gravity = Gravity.CENTER
                background = rounded(Color.parseColor("#FEE4E2"), 16)
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
                setOnClickListener {
                    if (CallManager.isAttached()) CallManager.reject() else NotificationService.cancelCall(context)
                    dismiss(context)
                }
            }
            val accept = TextView(this).apply {
                text = "接听"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                gravity = Gravity.CENTER
                background = rounded(Color.parseColor("#12B76A"), 16)
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(10) }
                setOnClickListener {
                    if (CallManager.isAttached()) CallManager.accept()
                    runCatching {
                        startActivity(Intent(context, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        })
                    }
                }
            }
            actions.addView(reject)
            actions.addView(accept)
            card.addView(actions)
            root.addView(card)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = statusBarHeight()
            }
            wm.addView(root, params)
            overlayView = root
            overlayCaller = caller
        }
    }

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(28)
    }

    override fun onDestroy() {
        releaseWakeLock()
        removeOverlay()
        stateJob?.cancel()
        scope.cancel()
        NotificationService.cancelCall(this)
        super.onDestroy()
    }
}