package cn.stickykee.nativeapp.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.ThemeRuntime

/**
 * 设计语言 v2「柔光层（Soft Light）」的度量口径。
 *
 * 与旧口径的差别（这是整套页面换新的原因）：
 *  - 旧：处处发丝描边 + 行分割线 + 小圆角，视觉上像线框稿，信息层级只能靠字重区分；
 *  - 新：不画框，用「表面色差 + 柔光强调 + 彩色图标徽章」分层；圆角更大（卡片 26dp），
 *    间距成为唯一的分组手段，线只留给输入框和需要浮起的浮层。
 *
 * 所有颜色仍然只从主题调色板派生（LocalPalette），字号从主题字号派生（ThemeRuntime.type），
 * 因此换主题 / 改字号 / 改图标包时本套组件与设置、记账等旧页面一样实时跟随。
 */
object Sk {

    // ---- 间距与尺寸 ----
    val pageH: Dp = 20.dp
    val pageTop: Dp = 10.dp
    val listBottom: Dp = 32.dp
    val gap: Dp = 12.dp
    val gapLg: Dp = 18.dp
    val cardPad: Dp = 16.dp
    val rowH: Dp = 64.dp
    val controlH: Dp = 54.dp
    val topBarH: Dp = 56.dp

    // ---- 圆角 ----
    val radiusCard: Dp = 26.dp
    val radiusInner: Dp = 20.dp
    val radiusBadge: Dp = 15.dp
    val radiusField: Dp = 18.dp

    // ---- 图标徽章 ----
    val badge: Dp = 44.dp
    val badgeSm: Dp = 38.dp
    val glyph: Dp = 22.dp
    val glyphSm: Dp = 19.dp

    /** 主题曲率的平滑圆角；radius 留默认时就是卡片圆角 */
    fun shape(radius: Dp = radiusCard): Shape = HyperStyle.shape(radius)

    /** 线性混色（主题色之间的中间值），t 夹在 0..1 */
    fun mix(a: Color, b: Color, t: Float): Color {
        val k = t.coerceIn(0f, 1f)
        return Color(
            red = a.red + (b.red - a.red) * k,
            green = a.green + (b.green - a.green) * k,
            blue = a.blue + (b.blue - a.blue) * k,
            alpha = a.alpha + (b.alpha - a.alpha) * k,
        )
    }

    /** 卡片表面：主题卡片色向强调色偏一点点，避免大片纯色显得死板 */
    @Composable
    fun surface(): Color {
        val p = LocalPalette.current
        return mix(p.cardBg, p.accent, 0.035f)
    }

    /** 次级表面（行内控件的底、分段槽）：比卡片底再亮/暗一档 */
    @Composable
    fun surfaceHigh(): Color {
        val p = LocalPalette.current
        // 再叠一点文字色：保证在弹层/卡片内部也能看出控件轮廓，而不是糊成一片
        return mix(mix(p.bgGlass2, p.accent, 0.03f), p.textHi, 0.07f)
    }

    /** 输入框底：比次级表面再抬一档，保证嵌在卡片/弹层行里也能看出边界 */
    @Composable
    fun fieldSurface(): Color {
        val p = LocalPalette.current
        return mix(surfaceHigh(), p.textHi, 0.05f)
    }

    /** 强调柔光底：用于徽章与选中态 */    @Composable
    fun tintOf(color: Color, alpha: Float = 0.16f): Color = color.copy(alpha = alpha)

    /** 页面顶部的柔光（径向渐隐），让每页第一眼不是一块纯色 */
    @Composable
    fun glowColor(alpha: Float = 0.18f): Color = LocalPalette.current.accent.copy(alpha = alpha)
}

/**
 * 排版层级：显示级数字 / 页面标题 / 区块标题 / 行标题 / 正文 / 说明 / 微标签。
 * 字号一律从主题字号派生（主题改了字号缩放，这里跟着缩放），字重只用 400/500/600/700 四档。
 */
object SkType {

    private fun TextStyle.x(f: Float): TextStyle = copy(fontSize = fontSize * f)

    val display: TextStyle
        @Composable get() = ThemeRuntime.view.type.fontXL.x(1.5f).copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp,
        )

    val heroTitle: TextStyle
        @Composable get() = ThemeRuntime.view.type.fontXL.x(1.22f).copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.2).sp,
        )

    val title: TextStyle
        @Composable get() = ThemeRuntime.view.type.fontLG.x(1.12f).copy(fontWeight = FontWeight.SemiBold)

    val rowTitle: TextStyle
        @Composable get() = ThemeRuntime.view.type.fontMD.copy(fontWeight = FontWeight.Medium)

    val body: TextStyle
        @Composable get() = ThemeRuntime.view.type.fontMD

    val sub: TextStyle
        @Composable get() = ThemeRuntime.view.type.fontXS.copy(letterSpacing = 0.1.sp)

    val label: TextStyle
        @Composable get() = ThemeRuntime.view.type.fontXS.x(0.95f).copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.9.sp,
        )

    val number: TextStyle
        @Composable get() = ThemeRuntime.view.type.fontXL.x(1.42f).copy(
            fontWeight = FontWeight.Bold,
            fontFamily = ThemeRuntime.view.type.moneyFamily,
            letterSpacing = (-0.3).sp,
        )

    val button: TextStyle
        @Composable get() = ThemeRuntime.view.type.fontMD.x(1.05f).copy(fontWeight = FontWeight.SemiBold)
}

/** 行内文字统一一行截断，避免长实体名把开关挤出屏幕 */
internal val SkOneLine = TextOverflow.Ellipsis
