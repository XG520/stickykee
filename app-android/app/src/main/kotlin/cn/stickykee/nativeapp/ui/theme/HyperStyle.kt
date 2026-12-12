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
import cn.stickykee.nativeapp.common.theme.MetricKeys
import kotlin.math.min

private val metrics: MetricView get() = ThemeRuntime.view.metrics

/**
 * 设计语言里可以落成代码的四个维度：形状、阴影层级、状态层、曲线。
 *
 * 全部走主题统一变量表（[MetricView]）：圆角档位、阴影层级、状态层 alpha、曲率手柄比例
 * 均由主题包声明（系统默认主题 = 飞牛 fnOS 规范）；阴影色取 scrim、状态层颜色取 pressOverlay，
 * 换主题后自动跟随。这样「组件尺寸比例、内边距、间距、阴影层级」与其它维度同步可替换。
 */
object HyperStyle {

    /** 圆角档位（统一变量 RADIUS_*；飞牛默认 8/12/16/20/24） */
    val shapeXs: Dp get() = metrics.dp(MetricKeys.RADIUS_XS)
    val shapeSm: Dp get() = metrics.dp(MetricKeys.RADIUS_SM)
    val shapeMd: Dp get() = metrics.dp(MetricKeys.RADIUS_MD)
    val shapeLg: Dp get() = metrics.dp(MetricKeys.RADIUS_LG)
    val shapeXl: Dp get() = metrics.dp(MetricKeys.RADIUS_XL)

    /** 阴影层级（统一变量 ELEV_*；飞牛以平面为主，卡片 1dp、弹层 6dp） */
    val elevFlat: Dp = 0.dp
    val elevCard: Dp get() = metrics.dp(MetricKeys.ELEV_CARD)
    val elevList: Dp get() = metrics.dp(MetricKeys.ELEV_LIST)
    val elevFloating: Dp get() = metrics.dp(MetricKeys.ELEV_FLOATING)
    val elevSheet: Dp get() = metrics.dp(MetricKeys.ELEV_SHEET)

    /** 状态层 alpha（统一变量 STATE_*；飞牛 悬停 6% / 按压 10% / 聚焦 12%） */
    val stateHover: Float get() = metrics.unit(MetricKeys.STATE_HOVER)
    val statePressed: Float get() = metrics.unit(MetricKeys.STATE_PRESSED)
    val stateFocus: Float get() = metrics.unit(MetricKeys.STATE_FOCUS)

    /**
     * 平滑圆角（连续曲率）的切线手柄比例：手柄长度 = k · r，从切点沿直边朝角内量。
     * 0.5523 是纯圆弧的三次贝塞尔近似系数，大于它就是 HyperOS/HyperCeiler 那种「比圆弧更饱满」
     * 的连续曲率。
     *
     * 注意：手柄必须从切点开始量。若从角点量（手柄 = (1-k)·r），k 越大手柄越短，曲线中间会被
     * 压平成斜切、两端曲率突变 —— 视觉上就是「生硬切角」而不是圆角。
     */
    val cornerSmoothness: Float get() = metrics.unit(MetricKeys.CORNER_SMOOTHNESS)

    /** 手柄比例上限：再大曲线会退化成斜切角，圆角失去圆润感（对应半径 r 时手柄不超过 0.72r） */
    const val cornerSmoothnessMax = 0.72f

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
        // 手柄长度 h 从切点量起（k = ARC_CONTROL 时正好退化成圆弧）；控制点到角点的距离是 r - h
        val h = r * cornerHandleRatio(radiusPx, size.width, size.height, smoothness)
        val path = Path()
        if (r <= 0.5f) {
            path.addRect(Rect(0f, 0f, size.width, size.height))
            return path
        }
        val w = size.width
        val ht = size.height
        path.moveTo(0f, r)
        path.cubicTo(0f, r - h, r - h, 0f, r, 0f)                                              // 左上
        path.lineTo(w - r, 0f)
        path.cubicTo(w - r + h, 0f, w, r - h, w, r)                                            // 右上
        path.lineTo(w, ht - r)
        path.cubicTo(w, ht - r + h, w - r + h, ht, w - r, ht)                                  // 右下
        path.lineTo(r, ht)
        path.cubicTo(r - h, ht, 0f, ht - r + h, 0f, ht - r)                                    // 左下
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
 * 圆角手柄比例 k（手柄长度 = k · r）：常规圆角走 [smoothness]，并夹取在
 * [SmoothCornerShape.ARC_CONTROL, HyperStyle.cornerSmoothnessMax] 之间；
 * 半径被夹到半边时（胶囊 / 圆形）固定为标准半圆 —— 端头再外扩会让胶囊看起来被压扁。
 */
fun cornerHandleRatio(radiusPx: Float, width: Float, height: Float, smoothness: Float): Float {
    val half = min(width, height) / 2f
    if (cornerRadiusPx(radiusPx, width, height) >= half - 0.5f) return SmoothCornerShape.ARC_CONTROL
    return smoothness.coerceIn(SmoothCornerShape.ARC_CONTROL, HyperStyle.cornerSmoothnessMax)
}

/**
 * 单个角的曲线中点（从切点 A 到切点 B 的贝塞尔，半径 r、手柄比例 k；手柄长度 = k · r）。
 * 用于验证「平滑圆角确实比圆弧更饱满」：k = ARC_CONTROL 时就是圆弧近似，
 * k 越大曲线越贴近角点（中点离角点更近），也就是更饱满的连续曲率。
 */
fun cornerMidpoint(smoothness: Float, r: Float): Offset {
    val k = smoothness
    val h = k * r
    // P0 = (0, r)，P1 = (0, r - h)，P2 = (r - h, 0)，P3 = (r, 0)；t = 0.5 的伯恩斯坦权重
    val w0 = 0.125f
    val w1 = 0.375f
    val w2 = 0.375f
    val w3 = 0.125f
    return Offset(w2 * (r - h) + w3 * r, w0 * r + w1 * (r - h))
}
