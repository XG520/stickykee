package cn.stickykee.nativeapp.common.theme

import kotlinx.serialization.Serializable

/**
 * 度量/形状规范变量表（要求 4「组件尺寸比例、内边距、间距参数匹配」+ 要求 8「统一变量定义」）。
 *
 * 设计口径：所有样式参数集中为一张 **key → 数值** 的变量表，而不是散落在 DesignTokens /
 * HyperStyle / 各组件里的硬编码常量。主题包只声明需要覆盖的变量，未声明的取 [MetricKeys.DEFAULTS]；
 * 渲染层一律通过 `ThemeRuntime.view.metrics` 读取，因此主题切换时尺寸/圆角/阴影同步生效，
 * 且后续新增变量只需在 [MetricKeys] 登记一次，无需改动数据类（可扩展）。
 *
 * 单位约定（全部为 Float，避免 Int 存不下 alpha / 曲率）：
 *  - 距离/尺寸类：dp
 *  - `state*`：状态层 alpha 0..1
 *  - `cornerSmoothness`：连续曲率手柄比例 0.5..0.72（0.5523 = 标准圆弧，飞牛风格）
 *  - `segmentFillAlpha`：分段控件选中段填充 alpha 0..1
 */
@Serializable
data class MetricStyleSpec(
    /** 只放需要覆盖的变量；未列出的 key 由 [MetricKeys.DEFAULTS] 补齐 */
    val vars: Map<String, Float> = emptyMap(),
) {
    /** 归一化：丢弃未知 key 与非法数值，其余夹到该变量的合法区间 */
    fun normalized(): MetricStyleSpec = MetricStyleSpec(
        vars = vars.mapNotNull { (k, v) ->
            val range = MetricKeys.RANGES[k] ?: return@mapNotNull null
            if (!v.isFinite()) return@mapNotNull null
            k to v.coerceIn(range.start, range.endInclusive)
        }.toMap(),
    )

    /** 全量变量表（默认值 + 合法覆盖），写入 ThemeConfig 时用，保证切回默认主题能完整恢复 */
    fun all(): Map<String, Float> = MetricKeys.DEFAULTS + normalized().vars

    /** 读单个变量，缺省回退默认值 */
    fun get(key: String): Float = normalized().vars[key] ?: MetricKeys.DEFAULTS[key] ?: 0f
}

/**
 * 变量清单的单一事实来源：默认值 = **飞牛 fnOS 系统默认主题**口径，
 * 由官方 App 截图（1200×2670 @ 436dpi，1dp ≈ 2.725px）采样与换算得到。
 * 详见《飞牛主题设计规范》§3 变量全表。
 */
object MetricKeys {
    // ---- 圆角（dp）：飞牛为标准圆弧圆角矩形，不是连续曲率超椭圆 ----
    const val RADIUS_XS = "radiusXs"       // 徽章 / 小标签
    const val RADIUS_SM = "radiusSm"       // chip / 控件
    const val RADIUS_MD = "radiusMd"       // 按钮 / 输入框
    const val RADIUS_LG = "radiusLg"       // 卡片
    const val RADIUS_XL = "radiusXl"       // 弹层 / 底部表单
    const val BUTTON_RADIUS = "buttonRadius" // 按钮圆角（飞牛默认 16dp 圆角矩形，非胶囊）

    // ---- 间距档（dp）：飞牛 4 / 8 / 12 / 16 / 20 / 24 ----
    const val SPACE_0 = "space0"
    const val SPACE_1 = "space1"
    const val SPACE_2 = "space2"
    const val SPACE_3 = "space3"
    const val SPACE_4 = "space4"
    const val SPACE_5 = "space5"

    // ---- 布局 / 控件尺寸（dp）----
    const val ROW_HEIGHT = "rowHeight"
    const val ROW_DOUBLE = "rowDouble"
    const val BUTTON_HEIGHT = "buttonHeight"
    const val BUTTON_HEIGHT_SM = "buttonHeightSm"
    const val MIN_TOUCH = "minTouch"
    const val BAR_HEIGHT = "barHeight"
    const val TOP_BAR_HEIGHT = "topBarHeight"
    const val SEGMENT_HEIGHT = "segmentHeight"
    const val SEGMENT_INSET = "segmentInset"
    const val SEGMENT_GAP = "segmentGap"
    const val TITLE_HEIGHT = "titleHeight"

    // ---- 图标 / 图形（dp）----
    const val ICON_SIZE = "iconSize"
    const val ICON_SIZE_SM = "iconSizeSm"
    const val ICON_RADIUS = "iconRadius"
    const val ICON_STROKE_WIDTH = "iconStrokeWidth"
    const val GLYPH_SIZE = "glyphSize"
    const val ROW_GLYPH_BOX = "rowGlyphBox"       // 设置行首彩色图标方块
    const val ROW_GLYPH_RADIUS = "rowGlyphRadius" // 方块圆角
    const val CHEVRON_SIZE = "chevronSize"
    const val SPINNER_SIZE = "spinnerSize"
    const val LEADING_SLOT = "leadingSlot"
    const val TRAILING_SLOT = "trailingSlot"
    const val PROGRESS_THICKNESS = "progressThickness"
    const val STROKE_WIDTH = "strokeWidth"

    // ---- 开关（dp）----
    const val TOGGLE_W = "toggleW"
    const val TOGGLE_H = "toggleH"
    const val TOGGLE_KNOB = "toggleKnob"
    const val TOGGLE_INSET = "toggleInset"

    // ---- 阴影层级（dp，MD3 elevation levels；飞牛以平面为主）----
    const val ELEV_CARD = "elevCard"
    const val ELEV_LIST = "elevList"
    const val ELEV_FLOATING = "elevFloating"
    const val ELEV_SHEET = "elevSheet"

    // ---- 状态层 / 曲率 / 分段填充（无单位）----
    const val STATE_HOVER = "stateHover"
    const val STATE_PRESSED = "statePressed"
    const val STATE_FOCUS = "stateFocus"
    const val CORNER_SMOOTHNESS = "cornerSmoothness"
    const val SEGMENT_FILL_ALPHA = "segmentFillAlpha"

    /** 默认值 = 飞牛系统默认主题规范；未应用任何主题包时也按此渲染 */
    val DEFAULTS: Map<String, Float> = mapOf(
        RADIUS_XS to 8f, RADIUS_SM to 12f, RADIUS_MD to 16f, RADIUS_LG to 20f, RADIUS_XL to 24f,
        BUTTON_RADIUS to 16f,
        SPACE_0 to 4f, SPACE_1 to 8f, SPACE_2 to 12f, SPACE_3 to 16f, SPACE_4 to 20f, SPACE_5 to 24f,
        ROW_HEIGHT to 56f, ROW_DOUBLE to 72f,
        BUTTON_HEIGHT to 48f, BUTTON_HEIGHT_SM to 34f, MIN_TOUCH to 48f,
        BAR_HEIGHT to 56f, TOP_BAR_HEIGHT to 48f,
        SEGMENT_HEIGHT to 40f, SEGMENT_INSET to 4f, SEGMENT_GAP to 4f, TITLE_HEIGHT to 44f,
        ICON_SIZE to 22f, ICON_SIZE_SM to 18f, ICON_RADIUS to 14f, ICON_STROKE_WIDTH to 2f,
        GLYPH_SIZE to 44f, ROW_GLYPH_BOX to 28f, ROW_GLYPH_RADIUS to 10f,
        CHEVRON_SIZE to 20f, SPINNER_SIZE to 20f,
        LEADING_SLOT to 24f, TRAILING_SLOT to 24f,
        PROGRESS_THICKNESS to 8f, STROKE_WIDTH to 1f,
        TOGGLE_W to 44f, TOGGLE_H to 24f, TOGGLE_KNOB to 18f, TOGGLE_INSET to 3f,
        ELEV_CARD to 1f, ELEV_LIST to 2f, ELEV_FLOATING to 3f, ELEV_SHEET to 6f,
        STATE_HOVER to 0.06f, STATE_PRESSED to 0.10f, STATE_FOCUS to 0.12f,
        // 0.5523 = 三次贝塞尔标准圆弧；飞牛用普通圆角矩形，HyperOS 才用 0.62 连续曲率
        CORNER_SMOOTHNESS to 0.5523f, SEGMENT_FILL_ALPHA to 0.14f,
    )

    /** 合法区间：归一化时夹取，防止主题包写入极端值破坏布局 */
    val RANGES: Map<String, ClosedFloatingPointRange<Float>> = run {
        val dpSmall = 0f..16f
        val dpMid = 0f..48f
        val dpLarge = 0f..120f
        val alpha = 0f..1f
        buildMap {
            listOf(RADIUS_XS).forEach { put(it, dpSmall) }
            listOf(RADIUS_SM, RADIUS_MD, RADIUS_LG, RADIUS_XL, BUTTON_RADIUS, ICON_RADIUS,
                ROW_GLYPH_RADIUS, SEGMENT_INSET,
                SEGMENT_GAP, TOGGLE_INSET, STROKE_WIDTH, ICON_STROKE_WIDTH).forEach { put(it, dpMid) }
            listOf(SPACE_0, SPACE_1, SPACE_2, SPACE_3, SPACE_4, SPACE_5,
                ROW_HEIGHT, ROW_DOUBLE, BUTTON_HEIGHT, BUTTON_HEIGHT_SM, MIN_TOUCH,
                BAR_HEIGHT, TOP_BAR_HEIGHT, SEGMENT_HEIGHT, TITLE_HEIGHT,
                ICON_SIZE, ICON_SIZE_SM, GLYPH_SIZE, ROW_GLYPH_BOX, CHEVRON_SIZE, SPINNER_SIZE,
                LEADING_SLOT, TRAILING_SLOT, PROGRESS_THICKNESS,
                TOGGLE_W, TOGGLE_H, TOGGLE_KNOB,
                ELEV_CARD, ELEV_LIST, ELEV_FLOATING, ELEV_SHEET).forEach { put(it, dpLarge) }
            listOf(STATE_HOVER, STATE_PRESSED, STATE_FOCUS, SEGMENT_FILL_ALPHA).forEach { put(it, alpha) }
            put(CORNER_SMOOTHNESS, 0.5f..0.72f)
        }
    }

    /** 供规范文档/测试使用的分组顺序 */
    val ORDERED: List<String> = DEFAULTS.keys.toList()
}
