package cn.stickykee.nativeapp.ui.theme

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HyperCeiler 设计语言的可验证部分：形状层级、阴影层级、状态层强度、连续曲率几何。
 * 这几条是结构性口径 —— 不随主题变；但取色（scrim / pressOverlay）必须走主题，所以这里同时验证「换主题仍然生效」。
 */
class HyperStyleTest {

    /** 圆角层级按统一变量表，且严格递增（卡片 20、弹层 24；飞牛系统默认主题口径） */
    @Test
    fun shapeTiersFollowMd3ScaleAndAreOrdered() {
        assertEquals(8.dp, HyperStyle.shapeXs)
        assertEquals(12.dp, HyperStyle.shapeSm)
        assertEquals(16.dp, HyperStyle.shapeMd)
        assertEquals(20.dp, HyperStyle.shapeLg)
        assertEquals(24.dp, HyperStyle.shapeXl)
        assertTrue(HyperStyle.shapeXs < HyperStyle.shapeSm)
        assertTrue(HyperStyle.shapeSm < HyperStyle.shapeMd)
        assertTrue(HyperStyle.shapeMd < HyperStyle.shapeLg)
        assertTrue(HyperStyle.shapeLg < HyperStyle.shapeXl)
        assertEquals(HyperStyle.shapeLg, DesignTokens.radiusCard)
        assertEquals(HyperStyle.shapeXl, DesignTokens.radiusSheet)
        assertEquals(HyperStyle.shapeSm, DesignTokens.radiusChip)
    }

    /** 阴影层级递增，且 HyperOS 口径下卡片很轻（1dp）；阴影色走主题 scrim（可被主题覆盖） */
    @Test
    fun elevationLevelsAreOrderedAndShadowColorFollowsTheme() {
        assertTrue(HyperStyle.elevFlat < HyperStyle.elevCard)
        assertTrue(HyperStyle.elevCard < HyperStyle.elevList)
        assertTrue(HyperStyle.elevList < HyperStyle.elevFloating)
        assertTrue(HyperStyle.elevFloating < HyperStyle.elevSheet)
        assertEquals(HyperStyle.elevCard, DesignTokens.cardElevation)

        val scrim = Color(0x33000000)
        assertEquals(0f, HyperStyle.shadow(HyperStyle.elevFlat, scrim).alpha, 0.001f)
        val a1 = HyperStyle.shadow(HyperStyle.elevCard, scrim).alpha
        val a2 = HyperStyle.shadow(HyperStyle.elevList, scrim).alpha
        val a3 = HyperStyle.shadow(HyperStyle.elevFloating, scrim).alpha
        val a4 = HyperStyle.shadow(HyperStyle.elevSheet, scrim).alpha
        assertTrue(a1 < a2 && a2 < a3 && a3 < a4)
        // 主题覆盖 scrim 后阴影色跟着走（不是硬编黑色）
        assertEquals(Color(0x33FF0000).copy(alpha = a1), HyperStyle.shadow(HyperStyle.elevCard, Color(0x33FF0000)))
    }

    /** 飞牛状态层：按压 10% / 悬停 6% / 聚焦 12%；强度倍率以按压为基准 */
    @Test
    fun stateLayerMatchesMd3Alphas() {
        assertEquals(0.10f, HyperStyle.statePressed, 0.001f)
        assertEquals(0.06f, HyperStyle.stateHover, 0.001f)
        assertEquals(0.12f, HyperStyle.stateFocus, 0.001f)
        assertEquals(0f, HyperStyle.intensity(false, false, false), 0.001f)
        assertEquals(1f, HyperStyle.intensity(true, false, false), 0.001f)
        assertEquals(HyperStyle.stateHover / HyperStyle.statePressed, HyperStyle.intensity(false, true, false), 0.001f)
        assertEquals(HyperStyle.stateFocus / HyperStyle.statePressed, HyperStyle.intensity(false, false, true), 0.001f)
        // 按压优先于悬停（同一元素两个状态时不会被悬停盖掉）
        assertTrue(HyperStyle.intensity(true, true, false) > HyperStyle.intensity(false, true, false))
    }

    /**
     * 状态层取色：pressOverlay 已带透明度（深色盘）时按自身透明度 × 强度，
     * 纯色时按 MD3 的绝对 alpha —— 主题覆盖 pressOverlay 后状态层仍然生效。
     */
    @Test
    fun stateLayerColorStillFollowsThemeOverride() {
        val translucent = Color(0x12FFFFFF)          // 深色盘：按底色自带 7% 透明度，强度倍率作用其上
        assertEquals(0.0706f, HyperStyle.stateLayerColor(translucent, 1f).alpha, 0.001f)
        // Color 的 alpha 按 8-bit 存储（1/255 量化），所以这里用 1/255 的容差；
        // 悬浮倍率取主题变量（飞牛 0.06/0.10 = 0.6），不能硬编 0.8
        val hover = HyperStyle.intensity(false, true, false)
        assertEquals(0.0706f * hover, HyperStyle.stateLayerColor(translucent, hover).alpha, 0.004f)
        val opaque = Color(0xFFEDEEF0)               // 浅色盘：纯色 → 按主题 statePressed
        assertEquals(HyperStyle.statePressed, HyperStyle.stateLayerColor(opaque, 1f).alpha, 0.004f)
        assertEquals(HyperStyle.stateHover, HyperStyle.stateLayerColor(opaque, hover).alpha, 0.004f)
    }

    /**
     * 连续曲率：同样切点下比圆弧更饱满（更贴近角点），但必须紧邻圆弧 —— 一旦手柄量错方向，
     * 曲线会被压平成斜切（中点远离角点、肉眼就是生硬切角），这里两个方向都卡住。
     * Path 在 JVM 单测里是 android.graphics.Path（未 mock），所以这里只验证几何口径：
     * 曲线中点 + 半径夹取规则。
     */
    @Test
    fun smoothCornerIsFullerThanCircularArcAndClampsRadius() {
        val r = 40f
        val arc = cornerMidpoint(SmoothCornerShape.ARC_CONTROL, r)
        // 飞牛默认主题用标准圆弧（0.5523）；HyperOS 连续曲率 0.62 时应比圆弧更饱满
        assertEquals(SmoothCornerShape.ARC_CONTROL, HyperStyle.cornerSmoothness, 0.001f)
        val smooth = cornerMidpoint(0.62f, r)
        // 圆弧的中点在 45° 对角线上，距离角点 0.2929r；更饱满 → 中点更靠近角点
        assertTrue(smooth.x < arc.x && smooth.y < arc.y)
        // 但必须还在圆弧附近（手柄不超过上限时不会退化成斜切角）
        assertTrue(arc.x - smooth.x < 0.08f * r)

        // 元素比圆角还小的时候半径被夹到半边，路径不会越界
        assertEquals(10f, cornerRadiusPx(r, 30f, 20f), 0.01f)
        // 元素足够大时保持请求的半径
        assertEquals(40f, cornerRadiusPx(r, 120f, 80f), 0.01f)
        // 圆角为 0 时就是直角（HyperOS 平面口径里仍可用）
        assertEquals(0f, cornerRadiusPx(0f, 120f, 80f), 0.01f)
    }

    /**
     * 手柄比例：常规圆角取连续曲率，但要夹在 [圆弧系数, 上限] 之间；
     * 胶囊 / 圆形（半径夹到半边）必须用标准半圆手柄，否则端头会被压扁。
     */
    @Test
    fun cornerHandleRatioKeepsArcForPillsAndClampsRange() {
        // 28dp 图标方块 + 10dp 圆角：走连续曲率
        assertEquals(HyperStyle.cornerSmoothness, cornerHandleRatio(30f, 84f, 84f, HyperStyle.cornerSmoothness), 0.001f)
        // 胶囊 / 圆形（半径 >= 半边）：标准半圆
        assertEquals(SmoothCornerShape.ARC_CONTROL, cornerHandleRatio(999f, 600f, 108f, HyperStyle.cornerSmoothness), 0.001f)
        assertEquals(SmoothCornerShape.ARC_CONTROL, cornerHandleRatio(54f, 600f, 108f, HyperStyle.cornerSmoothness), 0.001f)
        // 越界值被夹取：过小回到圆弧，过大不超过上限（不会退化成斜切角）
        assertEquals(SmoothCornerShape.ARC_CONTROL, cornerHandleRatio(30f, 84f, 84f, 0.1f), 0.001f)
        assertEquals(HyperStyle.cornerSmoothnessMax, cornerHandleRatio(30f, 84f, 84f, 0.99f), 0.001f)
    }

    /** 强调曲线是纯减速（无 spring、无 overshoot），与「无弹性回弹」口径一致 */
    @Test
    fun emphasizedCurveIsDeceleratingNotSpring() {
        val start = MotionView.EMPHASIZED.transform(0f)
        val mid = MotionView.EMPHASIZED.transform(0.5f)
        val end = MotionView.EMPHASIZED.transform(1f)
        assertEquals(0f, start, 0.001f)
        assertEquals(1f, end, 0.001f)
        // 减速曲线：前半段比线性快，且全程不超过 1（没有 overshoot）
        assertTrue(mid > 0.5f)
        assertTrue(mid <= 1f)
    }

    /** 主题可以显式指定 emphasized；未识别的 key 仍回落到 standard（口径不变） */
    @Test
    fun motionResolvesEmphasizedAndKeepsFallback() {
        assertEquals(MotionView.EMPHASIZED, MotionView.easingOf("emphasized"))
        assertEquals(MotionView.STANDARD, MotionView.easingOf("unknown"))
        assertEquals("emphasized", cn.stickykee.nativeapp.common.theme.MotionStyleSpec.EASINGS.last())
    }
}
