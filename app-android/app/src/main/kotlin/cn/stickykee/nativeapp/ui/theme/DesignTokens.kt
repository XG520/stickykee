package cn.stickykee.nativeapp.ui.theme

import androidx.compose.animation.core.Easing
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// 调色板：视觉颜色的唯一来源（明暗两套字段完全对齐）
//
// 视觉语言（HyperOS 系统设置 + HyperCeiler 质感口径）：
//   平面背景 + 纯白/纯深卡片（发丝描边 + 1dp 层级阴影 + 平滑圆角）+ 行内分割线（左 inset 16dp、右 0），
//   强调色只做「小面积」：分段选中段 14% 底 + 强调色文字、开关轨道。
//   交互反馈走 MD3 状态层（按压 10% / 悬停 8% / 聚焦 12%），无 ripple。
// 因此保留两种「强调色」：
//   accent   —— 填充/轨道色
//   accentInk —— 白底/深底上的强调文字，保证可读
//
// 主题包的配色覆盖由 [ThemeRuntime.palette] 逐字段叠加，组件仍只读 LocalPalette。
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
    // 页面背景：HyperOS 为平面背景，两套 wash 取同一值即等效于无渐变
    val washTop: Color,
    val washBottom: Color,
    // HyperOS 口径专用
    val cardBg: Color,        // 卡片填充（无描边无阴影）
    val divider: Color,       // 行分割线
    val pressOverlay: Color,  // 行按压覆盖层
    val rowIcon: Color,       // 行首图标 / chevron 色
    val flatBackground: Color,
    val segmentTrack: Color,  // 分段控件底槽
    val toggleKnob: Color,    // 开关滑块（HyperOS：明=白，暗=近白）
)

object DesignTokens {

    val dark = Palette(
        bgBase = Color(0xFF101012),
        bgGlass1 = Color(0xFF1C1D1F),
        bgGlass2 = Color(0xFF1C1D1F),
        hairline = Color(0xFF323438),
        hairlineHi = Color(0xFF3B3E43),
        accent = Color(0xFFFFD84D),
        accentSoft = Color(0x24FFD84D),
        accentInk = Color(0xFFFFD84D),
        accentPale = Color(0xFF3A331E),
        onAccent = Color(0xFF1A1A1A),
        textHi = Color(0xFFF2F3F4),
        textMid = Color(0xFFA6ABB1),
        textLow = Color(0xFF71767C),
        ok = Color(0xFF4FB477),
        warn = Color(0xFFE6B33E),
        err = Color(0xFFE85D4C),
        info = Color(0xFF5B8DEF),
        scrim = Color(0x99000000),
        washTop = Color(0xFF101012),
        washBottom = Color(0xFF101012),
        cardBg = Color(0xFF1C1D1F),
        divider = Color(0xFF323438),
        pressOverlay = Color(0xFF242528),
        rowIcon = Color(0xFFA6ABB1),
        flatBackground = Color(0xFF101012),
        segmentTrack = Color(0xFF242528),
        toggleKnob = Color(0xFFF2F3F4),
    )

    val light = Palette(
        bgBase = Color(0xFFF4F5F7),
        bgGlass1 = Color(0xFFFFFFFF),
        bgGlass2 = Color(0xFFFFFFFF),
        hairline = Color(0xFFE4E6E9),
        hairlineHi = Color(0xFFDADCE0),
        accent = Color(0xFFFFD84D),
        accentSoft = Color(0x24FFD84D),
        accentInk = Color(0xFFB07C00),
        accentPale = Color(0xFFFFF6DC),
        onAccent = Color(0xFF1A1A1A),
        textHi = Color(0xFF191A1C),
        textMid = Color(0xFF5A6066),
        textLow = Color(0xFF868C93),
        ok = Color(0xFF3D9A5C),
        warn = Color(0xFFE0A33A),
        err = Color(0xFFE0544B),
        info = Color(0xFF4B82E0),
        scrim = Color(0x66000000),
        washTop = Color(0xFFF4F5F7),
        washBottom = Color(0xFFF4F5F7),
        cardBg = Color(0xFFFFFFFF),
        divider = Color(0xFFE4E6E9),
        pressOverlay = Color(0xFFEDEEF0),
        rowIcon = Color(0xFF5A6066),
        flatBackground = Color(0xFFF4F5F7),
        segmentTrack = Color(0xFFF0F1F3),
        toggleKnob = Color(0xFFFFFFFF),
    )

    // 圆角（4 档，禁止其它值）—— MD3 shape scale + HyperCeiler 平滑圆角：卡片 20、弹层 24、控件 12、胶囊 999
    // 图标圆角属主题维度，走 [ThemeRuntime.view.icon]，不在此列
    // 圆角按 MD3 shape scale（HyperCeiler / HyperOS 口径：卡片 20、弹层 24、控件 12、胶囊 999）
    // 图标圆角属主题维度，走 [ThemeRuntime.view.icon]，不在此列
    val radiusCard: Dp get() = HyperStyle.shapeLg
    val radiusSheet: Dp get() = HyperStyle.shapeXl
    val radiusChip: Dp get() = HyperStyle.shapeSm
    val radiusPill: Dp = 999.dp

    // 间距（HyperOS：页 padding 16，卡片间 12，卡内 16）—— 结构口径，不参与主题替换
    val space0: Dp = 4.dp
    val space1: Dp = 8.dp
    val space2: Dp = 12.dp
    val space3: Dp = 16.dp
    val space4: Dp = 20.dp
    val space5: Dp = 24.dp

    // 字号 —— HyperOS 只用 400 / 500 / 700 三档字重
    // getter：读主题视图，主题切换后组件读到新值即立即重组（实时生效，不需要重启）
    val fontXL: TextStyle get() = ThemeRuntime.view.type.fontXL
    val fontLG: TextStyle get() = ThemeRuntime.view.type.fontLG
    val fontMD: TextStyle get() = ThemeRuntime.view.type.fontMD
    val fontSM: TextStyle get() = ThemeRuntime.view.type.fontSM
    val fontXS: TextStyle get() = ThemeRuntime.view.type.fontXS

    // 材质与尺寸（结构口径，不参与主题替换）
    // 阴影层级按 MD3 elevation levels（HyperOS 平面口径：卡片 1、列表容器 2、弹层 6）
    val cardElevation: Dp get() = HyperStyle.elevCard
    val listElevation: Dp get() = HyperStyle.elevList
    val sheetElevation: Dp get() = HyperStyle.elevSheet
    val accentElevation: Dp = 0.dp
    /** 状态层（MD3）：按压 10% / 悬停 8% / 聚焦 12%，取色走 pressOverlay（见 HyperStyle.stateLayer） */
    val statePressed: Float get() = HyperStyle.statePressed
    val stateHover: Float get() = HyperStyle.stateHover
    val stateFocus: Float get() = HyperStyle.stateFocus
    /** 形状统一出口：HyperCeiler 的圆角是连续曲率（平滑圆角），不是普通圆弧角 */
    fun shape(radius: Dp, d: Density): Shape = HyperStyle.shape(radius, d)
    val strokeWidth: Dp = 1.dp
    val hairlineHighlight: Dp = 1.dp
    val progressThickness: Dp = 4.dp
    val leadingSlotSize: Dp = 24.dp
    val trailingSlotSize: Dp = 24.dp
    val minTouch: Dp = 44.dp
    val barHeight: Dp = 60.dp
    val topBarHeight: Dp = 48.dp
    val buttonHeight: Dp = 48.dp
    val buttonHeightSm: Dp = 34.dp
    val iconButtonSize: Dp = 40.dp
    val rowHeight: Dp = 54.dp           // 单行；双行见 RowSpec.double
    val iconSize: Dp = 22.dp
    val iconSizeSm: Dp = 18.dp
    val glyphSize: Dp = 44.dp
    val spinnerSize: Dp = 20.dp
    val toggleW: Dp = 44.dp             // HyperOS 开关轨道（见 ToggleSpec）
    val toggleH: Dp = 24.dp
    val toggleKnob: Dp = 18.dp
    // 金额 / 数字字族：跟随主题字体风格（默认主题下仍为等宽，保证数字对齐）
    val moneyFont: FontFamily get() = ThemeRuntime.view.type.moneyFamily
    /** 主题字族：不走 font* 的自定义字号文本（如桌面标签）也用它，保证字体风格整体一致 */
    val fontFamily: FontFamily get() = ThemeRuntime.view.type.family
    val bubbleMaxWidth: Float = 0.8f
}

// HyperOS 行/开关/分段的几何与动效口径（集中定义，组件只引用）
// 动效时长走主题视图（getter），几何仍为系统布局口径
object RowSpec {
    val single = DesignTokens.rowHeight              // 54dp
    val double = 68.dp
    val subLineGap = 3.dp
    val dividerInsetStart = DesignTokens.space3      // 16dp
    val dividerInsetEnd = 0.dp
    val pressIn: Int get() = Motion.pressIn
    val pressOut: Int get() = Motion.pressOut
}

object ToggleSpec {
    val touch = DesignTokens.minTouch                // 44dp 触控区
    val trackW = DesignTokens.toggleW                // 44dp
    val trackH = DesignTokens.toggleH                // 24dp
    val knob = DesignTokens.toggleKnob               // 18dp
    val knobInset = 3.dp
    val trackMs: Int get() = Motion.toggleTrack
    val knobMs: Int get() = Motion.toggleKnob
}

object SegmentSpec {
    val height = 40.dp
    val radius = DesignTokens.radiusChip             // 12dp
    val inset = 4.dp
    val gap = 4.dp
    val fillAlpha = 0.14f
    val ms: Int get() = Motion.segment
}

object IconSpec {
    val chevron = 20.dp
}

object PagePadding {
    val horizontal = DesignTokens.space3             // 16dp
    val cardGap = DesignTokens.space2                // 12dp
    val titleHeight = 44.dp                          // 组标题行
    val titleFont: TextStyle get() = DesignTokens.fontLG
}

// HyperOS 动效时长（短、干脆，无 spring、无 overshoot）；主题可整体缩放（缩放为 0 即关闭动效）
object Motion {
    val pressIn: Int get() = ThemeRuntime.view.motion.pressIn
    val pressOut: Int get() = ThemeRuntime.view.motion.pressOut
    val toggleTrack: Int get() = ThemeRuntime.view.motion.toggleTrack
    val toggleKnob: Int get() = ThemeRuntime.view.motion.toggleKnob
    val segment: Int get() = ThemeRuntime.view.motion.segment
    val pageEnter: Int get() = ThemeRuntime.view.motion.pageEnter
    val pageExit: Int get() = ThemeRuntime.view.motion.pageExit
    val standard: Easing get() = ThemeRuntime.view.motion.standard
    val decelerate: Easing get() = ThemeRuntime.view.motion.decelerate
    val accelerate: Easing get() = ThemeRuntime.view.motion.accelerate
    /** MD3 emphasized（HyperCeiler 的强调曲线）：状态层与转场用它，主题指定曲线时仍走 easing */
    val emphasized: Easing get() = ThemeRuntime.view.motion.emphasized

    /** 主题指定的缓动曲线：需要「跟随主题」时用它，而不是硬编某条曲线 */
    val easing: Easing get() = ThemeRuntime.view.motion.easing

    /** 组件自定义基准时长（如桌面 pop 220ms）也走同一条主题缩放规则 */
    fun ms(baseMs: Int): Int = ThemeRuntime.view.motion.ms(baseMs)
}

// 动效时长缩放：reduced-motion（系统动画缩放为 0）时置 0
val LocalMotionScale = compositionLocalOf<Float> { 1f }

// 当前调色板（由 StickyKeeTheme 注入，组件通过 LocalPalette.current 取值）
val LocalPalette = compositionLocalOf<Palette> { DesignTokens.dark }