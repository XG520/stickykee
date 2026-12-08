package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 小米（HyperOS）桌面规格：4 列网格、52dp 图标格、14dp 圆角、12dp 横向 / 10dp 纵向间距，
 * 标签 11sp。单元格高度取 112dp（与卡片单元格系统对齐），保证小组件跨格尺寸与主页卡片一致。
 */
object LauncherMetrics {

    val columns: Int = 4

    val tile: Dp = 52.dp
    val radius: Dp = 14.dp

    val gapH: Dp = 12.dp
    val gapV: Dp = 10.dp
    val edge: Dp = 14.dp

    val cellHeight: Dp = 112.dp

    val labelGap: Dp = 5.dp
    val labelSize: Int = 11
    val stateSize: Int = 10

    val panelWidth: Dp = 300.dp
    val panelPad: Dp = 12.dp

    val pressScale: Float = 0.90f
    val entryScale: Float = 0.62f

    val pressMs: Int = 120
    val popMs: Int = 220
    val dismissMs: Int = 180

    // 抽屉打开时桌面内容的磨玻璃半径
    val blurMax: Dp = 20.dp

    val pageDot: Dp = 5.dp

    val wobbleDeg: Float = 2.2f
    val wobbleMs: Int = 900
}
