package cn.stickykee.nativeapp.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Motion
import cn.stickykee.nativeapp.ui.theme.Palette
import cn.stickykee.nativeapp.ui.theme.motionMs
import kotlinx.coroutines.delay
import kotlin.math.ceil

/**
 * 操作提示的唯一视觉出口：状态栏下方的悬浮抽屉，替换 Material3 默认的深色黑条 Snackbar。
 *
 * 两个硬口径：
 * 1. **绝不挤压现有信息窗口** —— 抽屉是纯浮层（Box overlay），不参与 Scaffold / 内容层布局，
 *    页面既不会上移也不会收缩，Dock、卡片、标题栏、有效内容全部保持原位；卡片只短暂覆盖
 *    状态栏下方的一条窄带，滑出后自动收回，覆盖区随之完全释放。
 * 2. **保持触发 / 消失 / 交互逻辑不变** —— 仍以 [SnackbarHostState] 为唯一数据源，排队、
 *    Short/Long 计时、dismiss、action 全部沿用原语义；只是把「常驻底部条」换成「顶部滑出后自动收回」。
 *
 * 视觉口径与全 app 一致 —— HyperOS 平滑圆角（24dp）+ 纯白/纯深卡片 + 发丝描边 + 4dp 轻阴影 +
 * 圆形状态图标 + 语义状态色 + 克制的状态色过渡；不叠加渐变、不用水波反馈。
 */

/** 提示语义：只决定图标 / 状态色 / 无障碍描述，不改变文案与触发逻辑。 */
enum class SnackbarTone { Info, Success, Warn, Error }

/**
 * 文案 → 语义（纯函数，便于回归测试）。
 * 顺序：错误 > 提醒 > 成功 > 普通；例如「同步状态异常…可重试」判为错误，
 * 「网络已恢复：本地改动尚未上传…」因含「尚未」判为提醒。
 */
fun snackbarTone(message: String): SnackbarTone = when {
    message.contains("失败") || message.contains("异常") || message.contains("错误") ||
        message.contains("无法") || message.contains("未回滚") || message.contains("不可用") ||
        message.contains("不允许") -> SnackbarTone.Error

    message.contains("尚未") || message.contains("离线") || message.contains("重试") ||
        message.contains("检查") || message.contains("没有可用") || message.contains("等待") ||
        message.contains("请先") -> SnackbarTone.Warn

    message.contains("已恢复") || message.contains("成功") || message.contains("已保存") ||
        message.contains("已应用") || message.contains("已导入") || message.contains("已触发") ||
        message.contains("已复制") || message.contains("已导出") || message.contains("已添加") ||
        message.contains("已切换") -> SnackbarTone.Success

    else -> SnackbarTone.Info
}

fun snackbarToneLabel(tone: SnackbarTone): String = when (tone) {
    SnackbarTone.Info -> "提示"
    SnackbarTone.Success -> "已完成"
    SnackbarTone.Warn -> "请留意"
    SnackbarTone.Error -> "操作未完成"
}

fun snackbarToneColor(tone: SnackbarTone, p: Palette): Color = when (tone) {
    SnackbarTone.Info -> p.info
    SnackbarTone.Success -> p.ok
    SnackbarTone.Warn -> p.warn
    SnackbarTone.Error -> p.err
}

fun snackbarToneIcon(tone: SnackbarTone): ImageVector = when (tone) {
    SnackbarTone.Info -> Icons.Rounded.Info
    SnackbarTone.Success -> Icons.Rounded.CheckCircle
    SnackbarTone.Warn -> Icons.Rounded.Warning
    SnackbarTone.Error -> Icons.Rounded.Error
}

/** 顶部抽屉的唯一尺寸 / 动效 / 计时口径（纯函数，可单测）。 */
object AppSnackbarSpec {
    /** 圆角：HyperOS 浮层 24dp 平滑圆角（连续曲率），消除尖锐棱角 */
    val radius: Dp get() = DesignTokens.radiusCard
    val iconSize: Dp = 36.dp
    val iconGlyph: Dp = 20.dp
    val sideInset: Dp = DesignTokens.space3        // 16dp 左右外边距
    /** 抽屉与状态栏的间距：落在状态栏下方，不侵入系统状态栏 */
    val topInset: Dp = DesignTokens.space1          // 8dp
    val innerPaddingH: Dp = DesignTokens.space3     // 16dp 卡内水平
    val innerPaddingV: Dp = DesignTokens.space2     // 12dp 卡内垂直
    val iconGap: Dp = DesignTokens.space2           // 12dp 图标与文字间距
    val maxLines = 3

    /** 滑出 / 收回时长经主题缩放（reduced-motion 下归零），与全局动效同源 */
    val enterMs: Int get() = Motion.ms(240)
    val exitMs: Int get() = Motion.ms(200)

    /**
     * 抽屉停留时长沿用 Material3 Snackbar 口径：Short 4s / Long 10s；
     * Indefinite 返回 null（不自动收回，仍可由 dismiss / action 关闭）。
     * 到点调用 [SnackbarData.dismiss]，触发退出动画「自动收回」，与改动前消失时机一致。
     */
    fun holdMs(duration: SnackbarDuration): Long? = when (duration) {
        SnackbarDuration.Short -> 4000L
        SnackbarDuration.Long -> 10000L
        SnackbarDuration.Indefinite -> null
    }

    /**
     * 抽屉隐藏位移（像素，负数 = 向上收回）：整张卡片连状态栏安全区余量一起退出屏幕上方。
     * 以卡片自身高度的两倍作为行程，保证刘海屏 / 大状态栏下也不会在收回路径上露出残影。
     * 滑入起点与滑出终点共用它，进出方向严格对称。
     */
    fun hiddenOffsetPx(contentHeightPx: Int): Int = -(contentHeightPx * 2)

    /** 宽屏（平板 / 横屏）限制卡片最大宽度，避免横贯整屏 */
    val maxCardWidth: Dp = 520.dp
    /** 单行卡片高度 / 每多一行增量 / 中文字符估算宽度 */
    val singleLineHeight: Dp = 48.dp
    val lineStep: Dp = 20.dp
    val charWidth: Dp = 14.dp

    /** 卡片在给定屏宽下的宽度：窄屏两侧各留 16dp，宽屏封顶 520dp（由外层居中）。 */
    fun cardWidth(screenWidthDp: Int): Dp =
        minOf(screenWidthDp.dp - sideInset * 2, maxCardWidth).coerceAtLeast(0.dp)

    /**
     * 抽屉卡片自身高度估算（不含状态栏间距）：按文案在当前屏宽下可能占用的行数估算
     * （最多 [maxLines] 行）。用于滑出行程校验与「窄带覆盖」边界回归，不参与任何内容布局。
     */
    fun drawerHeightFor(message: String, screenWidthDp: Int): Dp {
        val usable = cardWidth(screenWidthDp).value -
            innerPaddingH.value * 2 - iconSize.value - iconGap.value
        val perLine = maxOf(1f, usable / charWidth.value)
        val lines = ceil(message.length / perLine).toInt().coerceIn(1, maxLines)
        return singleLineHeight + lineStep * (lines - 1)
    }

    /** 抽屉整体占位（卡片 + 顶部间距）：仅用于校验浮层覆盖始终是一条窄带。 */
    fun drawerFootprint(message: String, screenWidthDp: Int): Dp =
        drawerHeightFor(message, screenWidthDp) + topInset
}

/**
 * 统一提示卡片（纯视觉，不绑定 SnackbarData，便于任意页面复用）。
 * 卡片自身不带进出动画：进出由 [AppSnackbarHost] 的 AnimatedVisibility 承担，避免双重动画造成闪烁。
 */
@Composable
fun AppSnackbarVisual(
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val t = DesignTokens
    val p = LocalPalette.current
    val tone = snackbarTone(message)
    val color by animateColorAsState(
        targetValue = snackbarToneColor(tone, p),
        animationSpec = tween(motionMs(AppSnackbarSpec.enterMs), easing = Motion.emphasized),
        label = "snackbarToneColor",
    )
    val shape = HyperStyle.shape(AppSnackbarSpec.radius)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = AppSnackbarSpec.sideInset)
            // 阴影必须先于底色：写在 background 之后会被画进卡片内部形成灰雾
            .shadow(HyperStyle.elevFloating, shape)
            .background(p.cardBg, shape)
            .border(t.strokeWidth, p.hairlineHi, shape)
            .padding(
                horizontal = AppSnackbarSpec.innerPaddingH,
                vertical = AppSnackbarSpec.innerPaddingV,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 圆形柔和状态图标：无尖锐棱角，与「实时连接」状态主卡同一视觉语言
        Box(
            modifier = Modifier
                .size(AppSnackbarSpec.iconSize)
                .background(color.copy(alpha = 0.14f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = snackbarToneIcon(tone),
                contentDescription = snackbarToneLabel(tone),
                tint = color,
                modifier = Modifier.size(AppSnackbarSpec.iconGlyph),
            )
        }
        Spacer(Modifier.width(AppSnackbarSpec.iconGap))
        Text(
            text = message,
            style = t.fontSM.copy(color = p.textHi, fontWeight = FontWeight.Medium),
            maxLines = AppSnackbarSpec.maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        val action = actionLabel?.takeIf { it.isNotBlank() }
        if (action != null && onAction != null) {
            Spacer(Modifier.width(t.space1))
            val pill = HyperStyle.shape(t.radiusPill)
            Box(
                modifier = Modifier
                    .heightIn(min = 32.dp)
                    .background(color.copy(alpha = 0.12f), pill)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onAction,
                    )
                    .padding(horizontal = t.space2, vertical = t.space1),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = action,
                    style = t.fontSM.copy(color = color, fontWeight = FontWeight.SemiBold),
                )
            }
        }
    }
}

/**
 * 状态栏下方抽屉 Host：把黑条 Snackbar 换成「滑出 → 停留 → 自动收回」的悬浮卡片。
 *
 * 位置由默认 modifier 统一给定：铺满父层 → 扣除状态栏安全区 → 再留 8dp，
 * 内容顶部居中；因此调用方只要把本 Host 放在页面根 Box 内即可，无需各自算 insets。
 * Host 自身是透明浮层，不给内容层加任何 padding / offset，页面布局尺寸完全不变。
 *
 * 计时与队列：[SnackbarHostState.showSnackbar] 仍负责排队，[current] 变化即重新计时；
 * 到点 [SnackbarData.dismiss] → visible=false → 向上滑出收回。手动 dismiss 与
 * [SnackbarData.performAction] 同样会让 current 置空并触发收回，交互语义不变。
 */
@Composable
fun AppSnackbarHost(
    state: SnackbarHostState,
    modifier: Modifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
        .padding(top = AppSnackbarSpec.topInset),
) {
    val current = state.currentSnackbarData

    // 退出动画期间 current 已为 null，缓存最近一条 data 让卡片完整滑出，不会中途变空。
    var lastData by remember { mutableStateOf<SnackbarData?>(null) }
    if (current != null) lastData = current
    val displayData = current ?: lastData

    LaunchedEffect(current) {
        val hold = current?.let { AppSnackbarSpec.holdMs(it.visuals.duration) }
        if (current != null && hold != null) {
            delay(hold)
            current.dismiss()
        }
    }

    val enterMs = motionMs(AppSnackbarSpec.enterMs)
    val exitMs = motionMs(AppSnackbarSpec.exitMs)
    val enterEasing = Motion.decelerate
    val exitEasing = Motion.accelerate

    Box(modifier, contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(
            visible = current != null,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = AppSnackbarSpec.maxCardWidth),
            enter = slideInVertically(
                animationSpec = tween(enterMs, easing = enterEasing),
                initialOffsetY = { AppSnackbarSpec.hiddenOffsetPx(it) },
            ) + fadeIn(tween(enterMs, easing = enterEasing)),
            exit = slideOutVertically(
                animationSpec = tween(exitMs, easing = exitEasing),
                targetOffsetY = { AppSnackbarSpec.hiddenOffsetPx(it) },
            ) + fadeOut(tween(exitMs, easing = exitEasing)),
        ) {
            val data = displayData
            if (data != null) {
                AppSnackbarVisual(
                    message = data.visuals.message,
                    actionLabel = data.visuals.actionLabel,
                    onAction = { data.performAction() },
                )
            }
        }
    }
}
