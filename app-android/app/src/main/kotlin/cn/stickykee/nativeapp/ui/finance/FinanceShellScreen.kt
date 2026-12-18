package cn.stickykee.nativeapp.ui.finance

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DonutSmall
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.api.RecurringApi
import cn.stickykee.nativeapp.common.model.FinTransaction
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 账本主外壳：对齐原套壳 APK 的 `/inventory/finance`。
 *
 * 结构 = 各 tab 自有内容（自带顶栏）+ 底部 5 位栏（明细 / 图表 / 记一笔 / 计划 / 我的），
 * 默认落在「明细」；中间「记一笔」为悬浮圆形 FAB（仅 canOperate 时可点）。
 * 系统返回 / 顶栏返回箭头统一走 [onExit]，退栈回到生活页，与原套壳一致。
 */
@Composable
fun FinanceShellScreen(
    api: FinanceApi,
    recurringApi: RecurringApi,
    canOperate: Boolean,
    onAdd: () -> Unit,
    onEdit: (FinTransaction) -> Unit = {},
    onOpenReports: () -> Unit,
    onBudget: () -> Unit,
    onAccounts: () -> Unit,
    onCategories: () -> Unit,
    onRecurring: () -> Unit,
    onAuto: () -> Unit,
    onCalc: () -> Unit,
    onExit: () -> Unit,
    initialTab: String = "ledger",
    onTabChange: (String) -> Unit = {},
) {
    val initial = FinanceTab.entries.firstOrNull { it.name == initialTab } ?: FinanceTab.Ledger
    var tab by rememberSaveable { mutableStateOf(initial) }

    Scaffold(
        containerColor = Color.Transparent,
        bottomBar = {
            FinanceTabBar(
                selected = tab,
                canOperate = canOperate,
                onSelect = { tab = it; onTabChange(it.name) },
                onAdd = onAdd,
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            Crossfade(targetState = tab, label = "finance-tab") { selected ->
                when (selected) {
                    FinanceTab.Ledger -> TransactionsScreen(
                        api = api,
                        onAddClick = onAdd,
                        onBack = onExit,
                        showBack = false,
                        canOperate = canOperate,
                        onEdit = onEdit,
                    )

                    FinanceTab.Charts -> ChartsScreen(
                        api = api,
                        onOpenReports = onOpenReports,
                        onBack = onExit,
                        showBack = false,
                    )

                    FinanceTab.Plan -> PlanScreen(
                        api = api,
                        recurringApi = recurringApi,
                        onBudget = onBudget,
                        onRecurring = onRecurring,
                        onBack = onExit,
                        showBack = false,
                    )

                    FinanceTab.Me -> MeScreen(
                        api = api,
                        onAccounts = onAccounts,
                        onCategories = onCategories,
                        onRecurring = onRecurring,
                        onReports = onOpenReports,
                        onAuto = onAuto,
                        onCalc = onCalc,
                        onBackToLife = onExit,
                        onBack = onExit,
                        showBack = false,
                    )
                }
            }
        }
    }
}

private enum class FinanceTab(val label: String, val icon: ImageVector) {
    Ledger("明细", Icons.AutoMirrored.Outlined.ReceiptLong),
    Charts("图表", Icons.Outlined.DonutSmall),
    Plan("计划", Icons.Outlined.Savings),
    Me("我的", Icons.Outlined.Person),
}

/**
 * 底部 5 位栏：4 个 tab + 中间悬浮「记一笔」FAB。
 * 视觉与 GlassBottomBar 保持一致：玻璃底 + 顶高亮 + 软阴影；
 * 阴影必须先于 background 绘制，避免 Android 17 上阴影渲染到卡片内部出现白块；
 * 且阴影必须传 clip = false：shadow 默认会把内容裁剪到圆角矩形内，
 * 中间抬出栏顶的「记一笔」FAB 会被裁掉上半个圆和 "+" 顶端。
 * FAB 还必须绘制在卡片图层之上：卡片顶边描边 / 内高光线会盖在子元素上，
 * 若 FAB 留在 Row 内，这条 1dp 浅色线会横穿圆钮，把圆切成上下两截，
 * 视觉上像被白线割开、与底栏不是一体；提到外层后圆钮完整覆盖该线。
 */
@Composable
private fun FinanceTabBar(
    selected: FinanceTab,
    canOperate: Boolean,
    onSelect: (FinanceTab) -> Unit,
    onAdd: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = RoundedCornerShape(topStart = t.radiusCard, topEnd = t.radiusCard)

    val fabSize = 52.dp
    val fabLift = 16.dp // FAB 顶部抬出栏顶的量，约一半露出栏外

    // 外层容器承载「卡片」与「悬浮 FAB」两层：FAB 作为最后一个子元素绘制在卡片之上，
    // 卡片顶边描边 / 内高光线在圆钮处被覆盖，圆与栏连成一体。
    Box(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(t.cardElevation, shape, clip = false)
                .background(p.bgGlass1, shape)
                .border(BorderStroke(t.strokeWidth, p.hairline), shape)
                .navigationBarsPadding(),
        ) {
            // 顶部内高光线
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = t.space3)
                    .height(t.hairlineHighlight)
                    .background(p.hairlineHi),
            )
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(t.barHeight),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                Box(Modifier.weight(1f).fillMaxHeight()) { FinanceTabButton(FinanceTab.Ledger, selected, onSelect) }
                Box(Modifier.weight(1f).fillMaxHeight()) { FinanceTabButton(FinanceTab.Charts, selected, onSelect) }

                // 中间「记一笔」槽位：FAB 由外层统一悬浮绘制，此处仅保留与其它 tab 对齐的标签
                Box(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Text(
                        text = "记账",
                        style = t.fontXS,
                        color = p.textLow,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                }

                Box(Modifier.weight(1f).fillMaxHeight()) { FinanceTabButton(FinanceTab.Plan, selected, onSelect) }
                Box(Modifier.weight(1f).fillMaxHeight()) { FinanceTabButton(FinanceTab.Me, selected, onSelect) }
            }
        }

        // 悬浮「记一笔」FAB：位于卡片之上，顶边描边 / 高光线不再横穿圆钮
        if (canOperate) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = -fabLift)
                    .size(fabSize)
                    .shadow(t.sheetElevation, CircleShape)
                    .background(p.accent, CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        onClick = onAdd,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = "记一笔",
                    tint = p.onAccent,
                    modifier = Modifier.size(t.iconSize + 4.dp),
                )
            }
        }
    }
}

@Composable
private fun FinanceTabButton(
    tab: FinanceTab,
    selected: FinanceTab,
    onSelect: (FinanceTab) -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val isSel = tab == selected
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                onClick = { onSelect(tab) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .background(
                    color = if (isSel) p.accentSoft else Color.Transparent,
                    shape = RoundedCornerShape(t.radiusChip),
                )
                .padding(horizontal = t.space1, vertical = t.space0),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = tab.icon,
                contentDescription = tab.label,
                tint = if (isSel) p.accentInk else p.textLow,
                modifier = Modifier.size(t.iconSize),
            )
            Spacer(Modifier.height(t.space0))
            Text(
                text = tab.label,
                style = t.fontXS,
                color = if (isSel) p.accentInk else p.textLow,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
