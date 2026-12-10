package cn.stickykee.nativeapp.ui.theme

import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.min

/**
 * HyperCeiler（HyperOS）设计语言里可以落成代码的四个维度：形状、阴影层级、状态层、曲线。
 *
 * 全部走主题：阴影色取 scrim、状态层颜色取 onSurface（textHi），所以换主题后这两层自动跟随；
 * 形状/阴影层级/状态层 alpha 属结构性度量（HyperOS 布局与质感口径），不参与主题替换，
 * 与「间距、控件尺寸不随主题变」的既有口径一致。
 */
object HyperStyle {

    /** MD3 shape scale；HyperOS 卡片取 lg（20dp），弹层取 xl（24dp） */
    val shapeXs = 8.dp
    val shapeSm = 12.dp
    val shapeMd = 16.dp
    val shapeLg = 24.dp
    val shapeXl = 28.dp

    /** MD3 elevation levels。HyperOS 以平面为主：卡片 1dp、浮层 4dp、弹层 6dp，其余 0 */
    val elevFlat = 0.dp
    val elevCard = 1.dp
    val elevList = 2.dp
    val elevFloating = 4.dp
    val elevSheet = 6.dp

    /** MD3 状态层 alpha：悬停 8%、按压 10%、聚焦 12% */
    val stateHover = 0.08f
    val statePressed = 0.10f
    val stateFocus = 0.12f

    /**
     * 平滑圆角（连续曲率）的控制点比例。0.5523 是纯圆弧的贝塞尔近似，HyperOS/HyperCeiler
     * 的「圆角平滑度」取 0.77 —— 同样的切点、更饱满的曲率，视觉上就是 HyperOS 卡片的那种角。
     */
    val cornerSmoothness = 0.77f

    /**
     * 阴影层级 → 阴影色（按主题 scrim，alpha 随层级递增）。HyperOS 的阴影很轻，质感主要来自
     * 「容器色 + 发丝描边 + 一层淡阴影」，不是投影堆叠。
     * 注：当前 Compose 版本的 Modifier.shadow 不接受颜色参数，这里作为设计口径（可单测）保留。
     */
    fun shadow(level: Dp, scrim: Color): Color {
        val alpha = when {
            level <= elevFlat -> 0f
            level <= elevCard -> 0.12f
            level <= elevList -> 0.18f
            level <= elevFloating -> 0.24f
            else -> 0.30f
        }
        return scrim.copy(alpha = alpha)
    }

    /**
     * Shape 只能按 px 建路径（createPath 拿的是 px），所以这里存一份由根层写入的 density
     * —— 与 LauncherMetrics.applyPreset 同一口径。默认参数里拿不到 LocalDensity，
     * 组件里显式传 d 也行。
     */
    private var density: Density = object : Density {
        override val density: Float = 1f
        override val fontScale: Float = 1f
    }

    fun setDensity(d: Density) {
        density = d
    }

    /** 圆角形状：按 HyperCeiler 口径用连续曲率（平滑圆角），不是普通圆弧角 */
    fun shape(radius: Dp, d: Density, smoothness: Float = cornerSmoothness): Shape =
        SmoothCornerShape(with(d) { radius.toPx() }, smoothness)

    /** 同上，用根层写入的 density（默认参数场景） */
    fun shape(radius: Dp, smoothness: Float = cornerSmoothness): Shape =
        SmoothCornerShape(with(density) { radius.toPx() }, smoothness)

    /**
     * MD3 状态层：叠在容器上的一层半透明覆盖（无 ripple、无 ripple scale）。
     * HyperOS 的按压反馈本来就没有水波，状态层是把「按下」从换底色改成叠透明度。
     * 颜色走主题的 pressOverlay（它就是按底色），强度按 MD3 口径：按压 10% / 悬停 8% / 聚焦 12%。
     */
    fun layer(p: Palette, intensity: Float, shape: Shape, enabled: Boolean = true): Modifier =
        if (!enabled || intensity <= 0f) Modifier
        else Modifier.background(stateLayerColor(p.pressOverlay, intensity), shape)

    /**
     * 状态层取色：pressOverlay 本身已带透明度（深色盘）时按自身透明度 × 强度倍率，
     * 纯色时按 MD3 的绝对 alpha。这样主题覆盖 pressOverlay 后状态层仍然生效。
     */
    fun stateLayerColor(pressOverlay: Color, intensity: Float): Color {
        val base = if (pressOverlay.alpha < 1f) pressOverlay.alpha else statePressed
        return pressOverlay.copy(alpha = (base * intensity).coerceIn(0f, 1f))
    }

    /** 状态层强度倍率（MD3 相对口径）：按压 1.0、聚焦 1.2、悬停 0.8、无状态 0 */
    fun intensity(pressed: Boolean, hovered: Boolean, focused: Boolean): Float = when {
        pressed -> 1f
        focused -> stateFocus / statePressed
        hovered -> stateHover / statePressed
        else -> 0f
    }
}

/** 连续曲率角（纯几何，可单测）：切点不变，曲率比圆弧更饱满 */
class SmoothCornerShape(
    private val radiusPx: Float,
    private val smoothness: Float = HyperStyle.cornerSmoothness,
) : Shape {

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline = Outline.Generic(createPath(size))

    /** Shape 的抽象成员是 createOutline，createPath 这里是普通方法（不是 override） */
    fun createPath(size: Size): Path {
        val r = cornerRadiusPx(radiusPx, size.width, size.height)
        val k = smoothness.coerceIn(ARC_CONTROL, 0.95f)
        val path = Path()
        if (r <= 0.5f) {
            path.addRect(Rect(0f, 0f, size.width, size.height))
            return path
        }
        path.moveTo(0f, r)
        path.cubicTo(0f, r * k, r * k, 0f, r, 0f)                     // 左上
        path.lineTo(size.width - r, 0f)
        path.cubicTo(size.width - r + r * k, 0f, size.width, r * k, size.width, r)   // 右上
        path.lineTo(size.width, size.height - r)
        path.cubicTo(size.width, size.height - r * k, size.width - r * k, size.height, size.width - r, size.height) // 右下
        path.lineTo(r, size.height)
        path.cubicTo(r * k, size.height, 0f, size.height - r * k, 0f, size.height - r) // 左下
        path.close()
        return path
    }

    companion object {
        /** 纯圆弧的三次贝塞尔近似系数 */
        const val ARC_CONTROL = 0.5523f
    }
}

/** 圆角半径夹取：元素比圆角还小时半径不超过半边（纯几何，可单测；Path 在 JVM 单测里不可用） */
fun cornerRadiusPx(radiusPx: Float, width: Float, height: Float): Float =
    min(radiusPx, min(width, height) / 2f)

/**
 * 单个角的曲线中点（从切点 A 到切点 B 的贝塞尔，半径 r、控制点比例 k）。
 * 用于验证「平滑圆角确实比圆弧更饱满」：k = ARC_CONTROL 时就是圆弧近似。
 */
fun cornerMidpoint(smoothness: Float, r: Float): Offset {
    val k = smoothness
    // P0 = (0, r)，C1 = (0, k*r)，C2 = (k*r, 0)，P3 = (r, 0)；t = 0.5 的伯恩斯坦权重
    val w0 = 0.125f
    val w1 = 0.375f
    val w2 = 0.375f
    val w3 = 0.125f
    return Offset(w2 * k * r + w3 * r, w0 * r + w1 * k * r)
}
