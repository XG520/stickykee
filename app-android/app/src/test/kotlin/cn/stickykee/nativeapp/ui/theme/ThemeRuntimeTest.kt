package cn.stickykee.nativeapp.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.model.ThemeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 主题运行时解析与实时生效契约：
 * DesignTokens / Motion 是读 ThemeRuntime.view 的 facade，组件调用点（`t.fontXL`、`Motion.pressIn`）
 * 不变也能拿到主题值 —— 这是「切换后无需重启」的实现前提，所以这条链路必须被测试锁住。
 */
class ThemeRuntimeTest {

    @Test
    fun fontScaleAndFamilyReachCallSites() {
        val view = resolveTheme(ThemeConfig(fontFamily = "serif", fontScale = 1.25))
        assertEquals(27.5.sp, view.type.fontXL.fontSize)
        assertEquals(15.sp * 1.25f, view.type.fontMD.fontSize)
        assertEquals(12.sp * 1.25f, view.type.fontXS.fontSize)

        ThemeRuntime.apply(ThemeConfig(fontFamily = "serif", fontScale = 1.25))
        // facade 读取即订阅：调用点不变，值已换成主题值
        assertEquals(view.type.fontXL, DesignTokens.fontXL)
        assertEquals(view.type.family, DesignTokens.moneyFont)
    }

    @Test
    fun systemFontKeepsMonospaceForNumbers() {
        val config = ThemeConfig(fontFamily = "system", fontScale = 1.0)
        ThemeRuntime.apply(config)
        val view = resolveTheme(config)
        assertEquals(22.sp, view.type.fontXL.fontSize)
        assertEquals(DesignTokens.moneyFont, view.type.moneyFamily)
        assertSame(androidx.compose.ui.text.font.FontFamily.Monospace, view.type.moneyFamily)
    }

    @Test
    fun motionScaleZeroMeansNoAnimation() {
        val off = resolveTheme(ThemeConfig(motionScale = 0.0))
        assertEquals(0, off.motion.pressIn)
        assertEquals(0, off.motion.pageEnter)
        assertEquals(0, off.motion.ms(220))   // 桌面 pop 等自定义基准也走同一规则
        assertEquals(160, MotionView.DEFAULT.ms(160))
    }

    @Test
    fun motionEasingFollowsTheme() {
        val view = resolveTheme(ThemeConfig(motionEasing = "decelerate"))
        assertSame(MotionView.DECELERATE, view.motion.easing)
        assertSame(MotionView.STANDARD, resolveTheme(ThemeConfig(motionEasing = "unknown")).motion.easing)
    }

    @Test
    fun iconShapeAndLabelAreVisualOnly() {
        val circle = resolveTheme(ThemeConfig(iconShape = "circle", iconLabel = "none", iconScale = 1.3))
        assertSame(CircleShape, circle.icon.shape)
        assertFalse(circle.icon.showLabel)
        assertEquals(1.3, circle.icon.scale, 0.0001)
        assertEquals(RoundedCornerShape(14.dp), resolveTheme(ThemeConfig()).icon.shape)
    }

    @Test
    fun paletteExplicitColorsBeatAccentDerivation() {
        val config = ThemeConfig(accent = "blue", mode = "dark", colors = mapOf("cardBg" to "#101113", "bogus" to "#FFFFFF"))
        val p = ThemeRuntime.palette(config, DesignTokens.dark, dark = true)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF101113L), p.cardBg)
        // 强调色推导仍生效（非法 key 被丢弃，不会污染其余字段）
        assertNotEquals(DesignTokens.dark.cardBg, p.cardBg)
        assertEquals(DesignTokens.dark.info, p.info)
    }

    @Test
    fun applyingSameThemeDoesNotRebuildTheView() {
        ThemeRuntime.reset()
        // 强调色属 palette（不进入 view），这里用会进入 view 的维度验证「同值不重复赋值」
        val config = ThemeConfig(fontFamily = "mono", fontScale = 1.1)
        ThemeRuntime.apply(config)
        val first = ThemeRuntime.view
        ThemeRuntime.apply(config)
        assertSame(first, ThemeRuntime.view)
        ThemeRuntime.apply(config.copy(fontScale = 1.2))
        assertNotEquals(first, ThemeRuntime.view)
    }
}