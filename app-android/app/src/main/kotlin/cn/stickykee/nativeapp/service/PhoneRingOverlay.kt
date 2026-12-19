package cn.stickykee.nativeapp.service

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 查找手机响铃期间的悬浮停止卡片。
 *
 * 有悬浮窗权限时由 WindowManager 直接叠加在其他应用上层；无权限时不强行创建，
 * 通知栏兜底动作和全屏 Activity 仍可停止响铃。
 */
object PhoneRingOverlay {

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null

    fun show(context: Context, onStop: () -> Unit) {
        if (overlayView != null) return
        if (!Settings.canDrawOverlays(context)) return

        val appContext = context.applicationContext
        val wm = runCatching {
            appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        }.getOrNull() ?: return

        val view = buildView(appContext, onStop)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER
            x = 0
            y = 0
        }

        runCatching {
            wm.addView(view, params)
            windowManager = wm
            overlayView = view
        }.onFailure {
            overlayView = null
            windowManager = null
        }
    }

    fun hide() {
        val view = overlayView ?: return
        val wm = windowManager
        runCatching { wm?.removeView(view) }
        overlayView = null
        windowManager = null
    }

    private fun buildView(context: Context, onStop: () -> Unit): View {
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val card = GradientDrawable().apply {
            setColor(Color.parseColor("#162033"))
            cornerRadius = dp(20).toFloat()
            setStroke(dp(1), Color.parseColor("#33FFFFFF"))
        }
        val button = GradientDrawable().apply {
            setColor(Color.parseColor("#E5484D"))
            cornerRadius = dp(14).toFloat()
        }

        val title = TextView(context).apply {
            text = "正在查找手机"
            setTextColor(Color.WHITE)
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        val body = TextView(context).apply {
            text = "手机正在响铃，点击下方按钮停止"
            setTextColor(Color.argb(184, 255, 255, 255))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(16))
        }
        val stop = Button(context).apply {
            text = "停止响铃"
            setTextColor(Color.WHITE)
            textSize = 16f
            background = button
            elevation = dp(2).toFloat()
            setOnClickListener { it.post { onStop() } }
        }

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(22), dp(24), dp(22))
            background = card
            addView(title)
            addView(body)
            addView(stop)
        }
    }
}
