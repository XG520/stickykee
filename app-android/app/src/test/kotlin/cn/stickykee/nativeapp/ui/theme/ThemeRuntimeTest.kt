package cn.stickykee.nativeapp.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.model.ThemeConfig
import cn.stickykee.nativeapp.common.theme.MetricKeys
import cn.stickykee.nativeapp.common.theme.ThemeCatalog
import cn.stickykee.nativeapp.common.theme.ThemeStore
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
    fun invalidMotionScaleIsNormalizedBeforeDurationCalculation() {
        val nan = resolveTheme(ThemeConfig(motionScale = Double.NaN))
        assertEquals(1.0, nan.motion.scale, 0.0001)
        assertEquals(120, nan.motion.ms(120))

        val negative = resolveTheme(ThemeConfig(motionScale = -2.0))
        assertEquals(0.0, negative.motion.scale, 0.0001)
        assertEquals(0, negative.motion.ms(220))

        val huge = resolveTheme(ThemeConfig(motionScale = 999.0))
        assertEquals(1.5, huge.motion.scale, 0.0001)
        assertEquals((120 * 1.5).toInt(), huge.motion.ms(120))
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

    // ---- 全局主题系统：背景图 / 小组件 / 图标包三个新维度必须同样「读取即订阅」 ----

    @Test
    fun resourceDimensionsReachRuntimeView() {
        val config = ThemeConfig(
            wallpaperMode = "preset", wallpaperPreset = "aurora", wallpaperOverlay = 35,
            widgetBg = "#101821", widgetText = "#DCE8FA", widgetAccent = "#5B8DEF",
            widgetRadiusScale = 1.4, widgetDensity = "compact", widgetLayout = "stack",
            iconPackId = "grid-pack", iconGlyphStyle = "filled", iconTint = "#5EC4B0",
            iconOverrides = mapOf("light" to "#5B8DEF"),
        )
        val view = resolveTheme(config)
        assertEquals("preset", view.resources.wallpaper.mode)
        assertEquals("aurora", view.resources.wallpaper.preset)
        assertEquals(0.35f, view.resources.wallpaper.overlay)
        assertTrue(view.resources.wallpaper.active)
        assertFalse(view.resources.wallpaper.isImage)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF101821L), view.resources.widget.bg)
        assertEquals(1.4, view.resources.widget.radiusScale, 0.0001)
        assertEquals("compact", view.resources.widget.density)
        assertEquals("filled", view.resources.iconPack.glyphStyle)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF5EC4B0L), view.resources.iconPack.tint)
        assertEquals("#5B8DEF", view.resources.iconPack.overrides["light"])

        // facade 链路：应用后 DesignTokens/Motion 之外，资源视图也必须即时刷新
        ThemeRuntime.apply(config)
        assertEquals(view.resources, ThemeRuntime.view.resources)
    }

    @Test
    fun legacyConfigKeepsDefaultResources() {
        val view = resolveTheme(ThemeConfig(mode = "light", accent = "amber"))
        assertEquals(ResourceView.DEFAULT, view.resources)
        assertFalse(view.resources.wallpaper.active)
        assertEquals(null, view.resources.widget.bg)
        assertEquals(null, view.resources.iconPack.tint)
    }

    @Test
    fun invalidHexResourceColorsAreIgnored() {
        val view = resolveTheme(ThemeConfig(widgetBg = "not-a-hex", iconTint = "#GGGGGG"))
        assertEquals(null, view.resources.widget.bg)
        assertEquals(null, view.resources.iconPack.tint)
    }

    @Test
    fun wallpaperBitmapCacheIsResettable() {
        // ImageBitmap 构造依赖 android.graphics.Bitmap（单测环境未 mock），
        // 这里验证「无位图时 reset 清空且资源视图回到默认」这条无需平台资源的链路。
        ThemeRuntime.reset()
        assertEquals(null, ThemeRuntime.wallpaperBitmap)
        ThemeRuntime.apply(ThemeConfig(wallpaperMode = "preset", wallpaperPreset = "grid"))
        assertTrue(ThemeRuntime.view.resources.wallpaper.active)
        ThemeRuntime.reset()
        assertEquals(null, ThemeRuntime.wallpaperBitmap)
        assertEquals(ResourceView.DEFAULT, ThemeRuntime.view.resources)
        assertEquals(ThemeView.DEFAULT, ThemeRuntime.view)
    }

    // ---- 飞牛默认主题：度量/形状统一变量表与组件覆盖规则 ----

    @Test
    fun fnosMetricsReachRuntimeAndComponentOverridesWin() {
        val cfg = ThemeStore.configFromSpec(ThemeCatalog.FNOS_DEFAULT, ThemeConfig())
        val view = resolveTheme(cfg)
        // 全局变量（飞牛规范）
        assertEquals(20.dp, view.metrics.dp(MetricKeys.RADIUS_LG))
        assertEquals(56.dp, view.metrics.dp(MetricKeys.ROW_HEIGHT))
        assertEquals(8.dp, view.metrics.dp(MetricKeys.PROGRESS_THICKNESS))
        assertEquals(0.5523f, view.metrics.unit(MetricKeys.CORNER_SMOOTHNESS))
        // 组件级覆盖
        assertEquals(16.dp, view.metrics.dp(MetricKeys.BUTTON_RADIUS, "Button"))
        assertEquals(48.dp, view.metrics.dp(MetricKeys.BUTTON_HEIGHT, "Button"))
        assertEquals(16.dp, view.metrics.dp(MetricKeys.SPACE_3, "GlassCard"))

        // 覆盖优先级：组件 > 全局变量表
        val overridden = cfg.copy(
            componentOverrides = mapOf("Button" to mapOf(MetricKeys.BUTTON_RADIUS to 8f)),
        )
        assertEquals(8.dp, resolveTheme(overridden).metrics.dp(MetricKeys.BUTTON_RADIUS, "Button"))
        assertEquals(16.dp, resolveTheme(overridden).metrics.dp(MetricKeys.BUTTON_RADIUS))
    }

    @Test
    fun legacyConfigKeepsFnosDefaultMetrics() {
        // 旧 ThemeConfig 没有 metrics 字段 → 完整回退飞牛规范，视觉不劣化
        val view = resolveTheme(ThemeConfig())
        assertEquals(MetricView.DEFAULT, view.metrics)
        assertEquals(MetricKeys.DEFAULTS[MetricKeys.ROW_HEIGHT]!!.dp, view.metrics.dp(MetricKeys.ROW_HEIGHT))
        // 非法变量无法破坏布局：未知 key 丢弃、越界值夹到区间上限
        val bad = ThemeConfig(metrics = mapOf(MetricKeys.RADIUS_LG to 999f, "unknown" to 1f))
        assertEquals(
            MetricKeys.RANGES.getValue(MetricKeys.RADIUS_LG).endInclusive.dp,
            resolveTheme(bad).metrics.dp(MetricKeys.RADIUS_LG),
        )
        assertEquals(MetricKeys.DEFAULTS.size, resolveTheme(bad).metrics.vars.size)
    }
}