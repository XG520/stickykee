package cn.stickykee.nativeapp.service

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.PowerManager
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationManagerCompat
import cn.stickykee.nativeapp.MainActivity
import cn.stickykee.nativeapp.call.CallManager
import cn.stickykee.nativeapp.common.realtime.CallState

/**
 * 通话系统级 UI 控制器（进程内单例，由常驻的 WsForegroundService 驱动状态流调用）：
 *  - 来电：发全屏唤醒通知（超级岛 call 样式 + 锁屏来电页），有悬浮窗权限时额外展示顶部悬浮来电卡片；
 *  - 去电 / 通话中：切换为常驻通话通知（带挂断动作）；
 *  - 结束 / 空闲：移除悬浮卡、撤销通知、释放唤醒锁。
 *
 * 不单独起前台服务：复用已常驻的 WsForegroundService，避免后台启动 FGS 的系统限制。
 */
object CallUiController {

    private const val WAKE_TAG = "stickykee:incoming-call"

    private var overlayView: View? = null
    private var overlayCaller: String = ""
    private var wakeLock: PowerManager.WakeLock? = null

    fun apply(context: Context, state: CallState) {
        val app = context.applicationContext
        when (state) {
            is CallState.Incoming -> {
                val caller = state.callerName.ifBlank { state.callerId }
                val notification = NotificationService.buildIncomingCall(app, caller)
                NotificationManagerCompat.from(app).notify(
                    NotificationService.CALL_NOTIFICATION_ID,
                    notification,
                )
                wakeScreen(app)
                showOverlayIfAllowed(app, caller)
            }
            is CallState.Outgoing -> {
                releaseWakeLock()
                removeOverlay(app)
                val notification = NotificationService.buildOngoingCall(
                    app,
                    state.calleeName.ifBlank { state.calleeId },
                    "正在呼叫…",
                )
                NotificationManagerCompat.from(app).notify(
                    NotificationService.CALL_NOTIFICATION_ID,
                    notification,
                )
            }
            is CallState.InCall -> {
                releaseWakeLock()
                removeOverlay(app)
                val notification = NotificationService.buildOngoingCall(
                    app,
                    state.peerId.ifBlank { "语音通话" },
                    "通话中",
                )
                NotificationManagerCompat.from(app).notify(
                    NotificationService.CALL_NOTIFICATION_ID,
                    notification,
                )
            }
            is CallState.Ended, is CallState.Idle -> dismiss(app)
        }
    }

    /** 立即清理来电/通话的系统 UI（结束通话、登出、服务销毁时调用）。 */
    fun dismiss(context: Context) {
        val app = context.applicationContext
        releaseWakeLock()
        removeOverlay(app)
        NotificationService.cancelCall(app)
    }

    private fun wakeScreen(context: Context) {
        runCatching {
            if (wakeLock?.isHeld == true) return
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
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

    private fun removeOverlay(context: Context) {
        val view = overlayView ?: return
        runCatching {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            wm?.removeView(view)
        }
        overlayView = null
        overlayCaller = ""
    }

    private fun dp(context: Context, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()

    private fun rounded(context: Context, color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
            cornerRadius = dp(context, radiusDp).toFloat()
        }

    private fun showOverlayIfAllowed(context: Context, caller: String) {
        if (!Settings.canDrawOverlays(context)) return
        if (overlayView != null && overlayCaller == caller) return
        removeOverlay(context)
        runCatching {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
            val root = FrameLayout(context).apply {
                setPadding(dp(context, 14), dp(context, 14), dp(context, 14), 0)
            }
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(context, Color.parseColor("#F7F8FA"), 24)
                elevation = dp(context, 12).toFloat()
                setPadding(dp(context, 16), dp(context, 14), dp(context, 16), dp(context, 14))
            }
            val top = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val avatar = TextView(context).apply {
                text = caller.trim().firstOrNull()?.toString()?.uppercase() ?: "来"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                gravity = Gravity.CENTER
                background = rounded(context, Color.parseColor("#2F7CF6"), 22)
                layoutParams = LinearLayout.LayoutParams(dp(context, 44), dp(context, 44))
            }
            val titles = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(context, 12), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val title = TextView(context).apply {
                text = "语音来电 · $caller"
                setTextColor(Color.parseColor("#101828"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            }
            val sub = TextView(context).apply {
                text = "邀请你进行语音通话"
                setTextColor(Color.parseColor("#667085"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            }
            titles.addView(title)
            titles.addView(sub)
            top.addView(avatar)
            top.addView(titles)
            card.addView(top)

            val actions = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(context, 12), 0, 0)
            }
            val reject = TextView(context).apply {
                text = "拒绝"
                setTextColor(Color.parseColor("#D92D20"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                gravity = Gravity.CENTER
                background = rounded(context, Color.parseColor("#FEE4E2"), 16)
                layoutParams = LinearLayout.LayoutParams(0, dp(context, 42), 1f)
                setOnClickListener {
                    if (CallManager.isAttached()) CallManager.reject() else dismiss(context)
                }
            }
            val accept = TextView(context).apply {
                text = "接听"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                gravity = Gravity.CENTER
                background = rounded(context, Color.parseColor("#12B76A"), 16)
                layoutParams = LinearLayout.LayoutParams(0, dp(context, 42), 1f).apply {
                    marginStart = dp(context, 10)
                }
                setOnClickListener {
                    if (CallManager.isAttached()) CallManager.accept()
                    runCatching {
                        context.startActivity(Intent(context, MainActivity::class.java).apply {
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
                y = statusBarHeight(context)
            }
            wm.addView(root, params)
            overlayView = root
            overlayCaller = caller
        }
    }

    private fun statusBarHeight(context: Context): Int {
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else dp(context, 28)
    }
}