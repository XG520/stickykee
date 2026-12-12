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
import cn.stickykee.nativeapp.common.theme.MetricKeys

// 度量/形状规范的统一入口：所有结构参数都从主题变量表读，不再散落硬编码常量。
// 读取即订阅 ThemeRuntime.view（snapshot state），主题切换时尺寸/圆角/阴影与配色同步生效。
private val metrics: MetricView get() = ThemeRuntime.view.metrics
private fun dp(key: String, component: String? = null): Dp = metrics.dp(key, component)
private fun unit(key: String, component: String? = null): Float = metrics.unit(key, component)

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

    // 圆角档位（统一变量：RADIUS_*/HyperStyle.shape*）；胶囊语义固定 999，图标圆角走 ThemeRuntime.view.icon
    val radiusCard: Dp get() = dp(MetricKeys.RADIUS_LG)
    val radiusSheet: Dp get() = dp(MetricKeys.RADIUS_XL)
    val radiusChip: Dp get() = dp(MetricKeys.RADIUS_SM)
    val radiusPill: Dp = 999.dp

    // 间距档位（统一变量：SPACE_*）
    val space0: Dp get() = dp(MetricKeys.SPACE_0)
    val space1: Dp get() = dp(MetricKeys.SPACE_1)
    val space2: Dp get() = dp(MetricKeys.SPACE_2)
    val space3: Dp get() = dp(MetricKeys.SPACE_3)
    val space4: Dp get() = dp(MetricKeys.SPACE_4)
    val space5: Dp get() = dp(MetricKeys.SPACE_5)

    // 字号 —— HyperOS 只用 400 / 500 / 700 三档字重
    // getter：读主题视图，主题切换后组件读到新值即立即重组（实时生效，不需要重启）
    val fontXL: TextStyle get() = ThemeRuntime.view.type.fontXL
    val fontLG: TextStyle get() = ThemeRuntime.view.type.fontLG
    val fontMD: TextStyle get() = ThemeRuntime.view.type.fontMD
    val fontSM: TextStyle get() = ThemeRuntime.view.type.fontSM
    val fontXS: TextStyle get() = ThemeRuntime.view.type.fontXS

    // 材质与尺寸（统一变量：ELEV_*/STATE_*/各尺寸 key）
    val cardElevation: Dp get() = dp(MetricKeys.ELEV_CARD)
    val listElevation: Dp get() = dp(MetricKeys.ELEV_LIST)
    val sheetElevation: Dp get() = dp(MetricKeys.ELEV_SHEET)
    val accentElevation: Dp = 0.dp
    /** 状态层（MD3 口径）：按压 / 悬停 / 聚焦，取值由主题变量表声明 */
    val statePressed: Float get() = unit(MetricKeys.STATE_PRESSED)
    val stateHover: Float get() = unit(MetricKeys.STATE_HOVER)
    val stateFocus: Float get() = unit(MetricKeys.STATE_FOCUS)
    /** 形状统一出口：曲率手柄比例也走主题变量（飞牛默认 = 标准圆弧 0.5523） */
    fun shape(radius: Dp, d: Density): Shape =
        HyperStyle.shape(radius, d, unit(MetricKeys.CORNER_SMOOTHNESS))
    val strokeWidth: Dp get() = dp(MetricKeys.STROKE_WIDTH)
    val hairlineHighlight: Dp get() = dp(MetricKeys.STROKE_WIDTH)
    val progressThickness: Dp get() = dp(MetricKeys.PROGRESS_THICKNESS)
    val leadingSlotSize: Dp get() = dp(MetricKeys.LEADING_SLOT)
    val trailingSlotSize: Dp get() = dp(MetricKeys.TRAILING_SLOT)
    val minTouch: Dp get() = dp(MetricKeys.MIN_TOUCH)
    val barHeight: Dp get() = dp(MetricKeys.BAR_HEIGHT)
    val topBarHeight: Dp get() = dp(MetricKeys.TOP_BAR_HEIGHT)
    /** 顶栏背景全局透明：页面背景自然透出，标题与功能按钮仍由各自组件着色。 */
    val topBarBackground: Color = Color.Transparent
    val buttonHeight: Dp get() = dp(MetricKeys.BUTTON_HEIGHT)
    val buttonHeightSm: Dp get() = dp(MetricKeys.BUTTON_HEIGHT_SM)
    val iconButtonSize: Dp = 40.dp
    val rowHeight: Dp get() = dp(MetricKeys.ROW_HEIGHT)
    val iconSize: Dp get() = dp(MetricKeys.ICON_SIZE)
    val iconSizeSm: Dp get() = dp(MetricKeys.ICON_SIZE_SM)
    val glyphSize: Dp get() = dp(MetricKeys.GLYPH_SIZE)
    val spinnerSize: Dp get() = dp(MetricKeys.SPINNER_SIZE)
    val toggleW: Dp get() = dp(MetricKeys.TOGGLE_W)
    val toggleH: Dp get() = dp(MetricKeys.TOGGLE_H)
    val toggleKnob: Dp get() = dp(MetricKeys.TOGGLE_KNOB)
    // 金额 / 数字字族：跟随主题字体风格（默认主题下仍为等宽，保证数字对齐）
    val moneyFont: FontFamily get() = ThemeRuntime.view.type.moneyFamily
    /** 主题字族：不走 font* 的自定义字号文本（如桌面标签）也用它，保证字体风格整体一致 */
    val fontFamily: FontFamily get() = ThemeRuntime.view.type.family
    val bubbleMaxWidth: Float = 0.8f
}

// HyperOS 行/开关/分段的几何与动效口径（集中定义，组件只引用）
// 动效时长走主题视图（getter），几何仍为系统布局口径
object RowSpec {
    val single: Dp get() = dp(MetricKeys.ROW_HEIGHT)
    val double: Dp get() = dp(MetricKeys.ROW_DOUBLE)
    val subLineGap: Dp = 3.dp
    val dividerInsetStart: Dp get() = dp(MetricKeys.SPACE_3)     // 菜单行分割线左缩进
    val dividerInsetEnd: Dp = 0.dp
    val pressIn: Int get() = Motion.pressIn
    val pressOut: Int get() = Motion.pressOut
}

object ToggleSpec {
    val touch: Dp get() = dp(MetricKeys.MIN_TOUCH)
    val trackW: Dp get() = dp(MetricKeys.TOGGLE_W)
    val trackH: Dp get() = dp(MetricKeys.TOGGLE_H)
    val knob: Dp get() = dp(MetricKeys.TOGGLE_KNOB)
    val knobInset: Dp get() = dp(MetricKeys.TOGGLE_INSET)
    val trackMs: Int get() = Motion.toggleTrack
    val knobMs: Int get() = Motion.toggleKnob
}

object SegmentSpec {
    val height: Dp get() = dp(MetricKeys.SEGMENT_HEIGHT)
    val radius: Dp get() = dp(MetricKeys.RADIUS_SM)
    val inset: Dp get() = dp(MetricKeys.SEGMENT_INSET)
    val gap: Dp get() = dp(MetricKeys.SEGMENT_GAP)
    val fillAlpha: Float get() = unit(MetricKeys.SEGMENT_FILL_ALPHA)
    val ms: Int get() = Motion.segment
}

object IconSpec {
    val chevron: Dp get() = dp(MetricKeys.CHEVRON_SIZE)
}

object PagePadding {
    val horizontal: Dp get() = dp(MetricKeys.SPACE_3)   // 飞牛页 padding 16dp
    val cardGap: Dp get() = dp(MetricKeys.SPACE_2)      // 卡片间 12dp
    val titleHeight: Dp get() = dp(MetricKeys.TITLE_HEIGHT)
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