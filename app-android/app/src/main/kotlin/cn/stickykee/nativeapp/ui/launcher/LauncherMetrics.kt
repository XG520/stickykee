package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.ui.theme.Motion
import cn.stickykee.nativeapp.ui.theme.ThemeRuntime

/**
 * 小米（HyperOS）桌面规格：网格尺寸/间距/列数/行数随 [preset] 排版预设自适应
 * （4×6 / 4×7 / 5×9，选择持久化在 ThemeConfig.gridPreset）；圆角/动画/面板等固定值不变。
 */
object LauncherMetrics {

    /** 当前生效的排版预设（由 LauncherScreen 按 ThemeConfig.gridPreset 驱动；snapshot state 触发重组） */
    var preset: GridPreset by mutableStateOf(GridPreset.fromKey("4x6"))
        private set

    /** 按持久化的 gridPreset key 切换预设（同一 key 不重复赋值，避免无谓重组） */
    fun applyPreset(key: String) {
        val next = GridPreset.fromKey(key)
        if (preset.key != next.key) preset = next
    }

    // ---------- 随预设自适应的网格参数 ----------
    val columns: Int get() = preset.columns
    val tile: Dp get() = preset.tile
    val cellHeight: Dp get() = preset.cellHeight
    val gapH: Dp get() = preset.gapH
    val gapV: Dp get() = preset.gapV
    val edge: Dp get() = preset.edge
    val labelSize: Int get() = preset.labelSize
    val ROWS_PER_PAGE: Int get() = preset.rows
    val PAGE_CAPACITY: Int get() = preset.capacity

    // ---------- 固定视觉参数 ----------
    // 图标形状 / 圆角 / 标签显隐跟随主题（网格几何仍按当前排版 tile 计算）
    val radius: Dp get() = ThemeRuntime.view.icon.radius
    val iconShape: Shape get() = ThemeRuntime.view.icon.shape
    val iconShowLabel: Boolean get() = ThemeRuntime.view.icon.showLabel
    /** 图标视觉缩放：只改绘制尺寸，不改网格几何与命中区（拖拽落点仍按整格计算） */
    val iconScale: Double get() = ThemeRuntime.view.icon.scale

    val labelGap: Dp = 5.dp
    val stateSize: Int = 10

    /** 编辑态删除徽标（×）：绘制尺寸与命中半径同一条规则，圆心固定在图标内容区右上角 */
    val badgeSize: Dp = 22.dp
    val badgeHitR: Dp = 14.dp

    val panelWidth: Dp = 300.dp
    val panelPad: Dp = 12.dp

    val pressScale: Float = 0.90f
    val entryScale: Float = 0.62f

    val pressMs: Int get() = Motion.pressIn
    val popMs: Int get() = ThemeRuntime.view.motion.ms(220)
    val dismissMs: Int get() = ThemeRuntime.view.motion.ms(180)
    /**
     * 编辑态进出时长（配对但不等长，符合操作直觉）：进入 260ms 用 emphasized 展开、看清布局让位；
     * 退出 200ms 用 decelerate 快速落位。二者都经主题缩放，reduced-motion 下归零。
     */
    val editEnterMs: Int get() = Motion.ms(260)
    val editExitMs: Int get() = Motion.ms(200)
    /** 回弹时长（落点被拒绝时图标回到原位）：200–300ms 区间内取 240ms（主题缩放后同量级） */
    val snapBackMs: Int get() = Motion.segment
    /** 整组堆叠的重叠步进（块保持原始尺寸，靠步进重叠成一个整体） */
    val stackStep: Float = 0.66f

    /** 聚合动画时长（选中图标收拢成一组 / 整组回弹）：与回弹同一量级 */
    val mergeMs: Int get() = Motion.segment

    // 编辑态上下留白：上胶囊（完成 + 删除）、下部空间给页预览条（拖拽落点）
    val editTopReserve: Dp = 56.dp
    /**
     * 编辑态底部预留 = 页预览条实际高度 + 一个 space1 间距。
     * 预览条高度 = ROWS_PER_PAGE × thumbCell + 24dp（卡内 padding 3dp×2 + 边框 ≈2dp + 上下 space1 16dp）。
     * 按预设行数动态计算：固定值会在多行数预设（4×7 / 5×9）下与预览条高度不符，
     * 让 dock 与预览条之间出现空白或重叠。
     */
    val editStripReserve: Dp get() = thumbCell * ROWS_PER_PAGE + 32.dp

    /** 页预览格：按当前预设的列数/行数等比缩小，所以预览图与真实排布同构 */
    val thumbCell: Dp = 11.dp
    val thumbGap: Dp = 3.dp

    // 抽屉打开时桌面内容的磨玻璃半径
    val blurMax: Dp = 20.dp

    val pageDot: Dp = 5.dp

    // ---------- 底部固定 dock（跨页不动，最多 5 个图标） ----------
    /** dock 槽位数上限 */
    val dockSlots: Int = 5
    /** dock 行高：与网格单元同一套度量（图标块 + 名称行 + 状态行），dock 就是最后一行图标 */
    val dockHeight: Dp
        get() = preset.tile + 26.dp
    /** dock 未满时图标间固定间距 */
    val dockGap: Dp = 12.dp
    /** dock 上拉带：从 dock 行向上多算一段，拖出 dock 时不会立刻掉回网格 */
    val dockBandUp: Dp = 22.dp

    val wobbleDeg: Float = 2.2f
    val wobbleMs: Int get() = ThemeRuntime.view.motion.ms(900)

}

/**
 * 首页排版预设：4×6 / 4×7 / 5×9（列数 × 行数，即每页容量 = 列×行）。
 * 不同预设的图标格尺寸、间距、每页容量不同：屏宽不变时列越多/行越多，格越小、间距越紧。
 * 选择持久化在 ThemeConfig.gridPreset（与主题同一份 user_prefs.theme）。
 */
data class GridPreset(
    val key: String,
    val columns: Int,
    val rows: Int,
    val tile: Dp,          // 图标块尺寸
    val cellHeight: Dp,    // 网格行高
    val gapH: Dp,          // 横向间距
    val gapV: Dp,          // 纵向间距
    val edge: Dp,          // 左右留白
    val labelSize: Int,    // 标签字号
) {
    val capacity: Int get() = columns * rows

    companion object {
        val PRESETS = listOf(
            GridPreset("4x6", 4, 6, 52.dp, 96.dp, 12.dp, 10.dp, 14.dp, 11),
            GridPreset("4x7", 4, 7, 46.dp, 80.dp, 10.dp, 8.dp, 12.dp, 10),
            GridPreset("5x9", 5, 9, 36.dp, 64.dp, 8.dp, 6.dp, 10.dp, 9),
        )

        val LABELS = listOf("4×6", "4×7", "5×9")

        fun fromKey(key: String): GridPreset =
            PRESETS.firstOrNull { it.key == key } ?: PRESETS[0]
    }
}
