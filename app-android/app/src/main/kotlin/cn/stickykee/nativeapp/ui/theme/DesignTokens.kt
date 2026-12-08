package cn.stickykee.nativeapp.ui.theme

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// 调色板：视觉颜色的唯一来源（明暗两套字段完全对齐）
//
// 视觉语言（对齐参考 App「鲨鱼记账」）：
//   暖黄主色铺顶部渐变 + 纯白圆角卡片 + 1dp 淡描边 + 极轻阴影，
//   按钮一律胶囊/圆角矩形，图标一律线性（Material Outlined）。
// 因此这里区分两种「强调色」：
//   accent   —— 填充色（黄底），几乎只做背景
//   accentInk —— 前景色（深金），用于白底上的强调文字/图标，保证可读
data class Palette(
    val bgBase: Color,
    val bgGlass1: Color,
    val bgGlass2: Color,
    val hairline: Color,
    val hairlineHi: Color,
    val accent: Color,
    val accentSoft: Color,
    val accentInk: Color,
    val accentPale: Color,
    val onAccent: Color,
    val textHi: Color,
    val textMid: Color,
    val textLow: Color,
    val ok: Color,
    val warn: Color,
    val err: Color,
    val info: Color,
    val scrim: Color,
    // 页面渐变背景：washTop（顶部暖黄）→ washMid（过渡）→ washBottom（页面底色）
    val washTop: Color,
    val washMid: Color,
    val washBottom: Color,
)

object DesignTokens {

    val dark = Palette(
        bgBase = Color(0xFF101112),
        bgGlass1 = Color(0xFF1B1C1E),
        bgGlass2 = Color(0xFF232427),
        hairline = Color(0xFF2C2E31),
        hairlineHi = Color(0xFF3A3D41),
        accent = Color(0xFFFFD84D),
        accentSoft = Color(0x33FFD84D),
        accentInk = Color(0xFFFFD84D),
        accentPale = Color(0xFF3A331E),
        onAccent = Color(0xFF1A1A1A),
        textHi = Color(0xFFF2F2F2),
        textMid = Color(0xFFA6A6A6),
        textLow = Color(0xFF6E6E6E),
        ok = Color(0xFF3FC17A),
        warn = Color(0xFFE6B33E),
        err = Color(0xFFF0524B),
        info = Color(0xFF5B8DEF),
        scrim = Color(0x99000000),
        washTop = Color(0xFF2B2510),
        washMid = Color(0xFF1A1712),
        washBottom = Color(0xFF101112),
    )

    val light = Palette(
        bgBase = Color(0xFFF5F5F5),
        bgGlass1 = Color(0xFFFFFFFF),
        bgGlass2 = Color(0xFFFFFFFF),
        hairline = Color(0xFFEFEFEF),
        hairlineHi = Color(0xFFE6E6E6),
        accent = Color(0xFFFFD84D),
        accentSoft = Color(0x1FFFD84D),
        accentInk = Color(0xFFB07C00),
        accentPale = Color(0xFFFFF6DC),
        onAccent = Color(0xFF1A1A1A),
        textHi = Color(0xFF1A1A1A),
        textMid = Color(0xFF6B6B6B),
        textLow = Color(0xFF9E9E9E),
        ok = Color(0xFF2FB344),
        warn = Color(0xFFF5A623),
        err = Color(0xFFF0524B),
        info = Color(0xFF4A90E2),
        scrim = Color(0x66000000),
        washTop = Color(0xFFFFDE5A),
        washMid = Color(0xFFFFF3CF),
        washBottom = Color(0xFFF5F5F5),
    )

    // 圆角（4 档，禁止其它值）
    val radiusCard: Dp = 16.dp
    val radiusSheet: Dp = 24.dp
    val radiusChip: Dp = 12.dp
    val radiusPill: Dp = 999.dp

    // 间距（8pt 基准，6 档）
    val space0: Dp = 4.dp
    val space1: Dp = 8.dp
    val space2: Dp = 12.dp
    val space3: Dp = 16.dp
    val space4: Dp = 20.dp
    val space5: Dp = 24.dp

    // 字号（5 档）
    val fontXL = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold)
    val fontLG = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    val fontMD = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal)
    val fontSM = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp)
    val fontXS = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp)

    // 材质与尺寸：参考 App 的卡片是「白底 + 发丝描边 + 几乎无阴影」，故阴影取 0
    val cardElevation: Dp = 0.dp
    val accentElevation: Dp = 0.dp
    val strokeWidth: Dp = 1.dp
    val hairlineHighlight: Dp = 1.dp
    val progressThickness: Dp = 6.dp
    val leadingSlotSize: Dp = 24.dp
    val trailingSlotSize: Dp = 24.dp
    val minTouch: Dp = 44.dp
    val barHeight: Dp = 60.dp
    val buttonHeight: Dp = 48.dp
    val buttonHeightSm: Dp = 34.dp
    val iconButtonSize: Dp = 40.dp
    val rowHeight: Dp = 56.dp
    val iconSize: Dp = 22.dp
    val iconSizeSm: Dp = 18.dp
    val glyphSize: Dp = 44.dp
    val spinnerSize: Dp = 20.dp
    val toggleW: Dp = 52.dp
    val toggleH: Dp = 28.dp
    val toggleKnob: Dp = 22.dp
    val moneyFont: FontFamily = FontFamily.Monospace
    val bubbleMaxWidth: Float = 0.8f
}

// 当前调色板（由 StickyKeeTheme 注入，组件通过 LocalPalette.current 取值）
val LocalPalette = compositionLocalOf<Palette> { DesignTokens.dark }
