package cn.stickykee.nativeapp.scan

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.min

/**
 * 微信「扫一扫」风格的取景框浮层：半透明遮罩 + 中间镂空取景框 + 四角描边 + 上下循环扫描线。
 * 只负责绘制，不拦截触摸；相机预览与识别仍由 BarcodeScannerActivity 管理。
 */
class ScannerOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFE15B") // 微信扫码的暖黄色取景角
        strokeWidth = 9f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var scanProgress = 0f
    private var animator: ValueAnimator? = null
    private val frame = RectF()

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val side = min(w * 0.72f, h * 0.34f)
        val cx = w / 2f
        val cy = h * 0.46f
        frame.set(cx - side / 2f, cy - side / 2f, cx + side / 2f, cy + side / 2f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return

        canvas.saveLayer(RectF(0f, 0f, w, h), null)
        maskPaint.color = Color.parseColor("#B3000000")
        canvas.drawRect(0f, 0f, w, h, maskPaint)
        canvas.drawRoundRect(frame, 20f, 20f, clearPaint)
        canvas.restore()

        // 四角 L 形描边（微信扫码框的视觉特征）
        val arm = min(frame.width() * 0.18f, 46f)
        val l = frame.left
        val t = frame.top
        val r = frame.right
        val b = frame.bottom
        canvas.drawLine(l, t + arm, l, t, cornerPaint)
        canvas.drawLine(l, t, l + arm, t, cornerPaint)
        canvas.drawLine(r - arm, t, r, t, cornerPaint)
        canvas.drawLine(r, t, r, t + arm, cornerPaint)
        canvas.drawLine(l, b - arm, l, b, cornerPaint)
        canvas.drawLine(l, b, l + arm, b, cornerPaint)
        canvas.drawLine(r - arm, b, r, b, cornerPaint)
        canvas.drawLine(r, b, r, b - arm, cornerPaint)

        // 扫描线：带渐隐尾迹，在框内上下往返
        val y = frame.top + frame.height() * scanProgress
        val tail = 42f
        linePaint.shader = LinearGradient(
            0f, y - tail, 0f, y,
            Color.TRANSPARENT, Color.parseColor("#D6FFE15B"),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(frame.left + 6f, y - tail, frame.right - 6f, y, linePaint)
        linePaint.shader = null
        linePaint.color = Color.parseColor("#FFE15B")
        canvas.drawRect(frame.left + 6f, y - 2f, frame.right - 6f, y + 2f, linePaint)
    }

    fun startScanning() {
        stopScanning()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2400L
            interpolator = LinearInterpolator()
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener {
                scanProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stopScanning() {
        animator?.cancel()
        animator = null
    }
}
