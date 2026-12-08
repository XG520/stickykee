package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import import androidx.compose.material.icons.automirrored.filled.ArrowBack
import import cn.stickykee.nativeapp.common.api.FinanceApi
import import cn.stickykee.nativeapp.common.model.FinStats
import import cn.stickykee.nativeapp.ui.components.EmptyState
import import cn.stickykee.nativeapp.ui.components.GlassCard
import import cn.stickykee.nativeapp.ui.components.GlassTopBar
import import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import import cn.stickykee.nativeapp.ui.components.ListItemRow
import import cn.stickykee.nativeapp.ui.components.ProgressBar
import import cn.stickykee.nativeapp.ui.components.SectionHeader
import import cn.stickykee.nativeapp.ui.components.StatTile
import import cn.stickykee.nativeapp.ui.theme.DesignTokens
import import cn.stickykee.nativeapp.ui.theme.LocalPalette



@Composable
fun ReportsScreen(
    api: FinanceApi,
    month: String? = null, // 形如 "2026-12"，null=当月
    onBack: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val loading = remember { mutableStateOf(true) }
    val error = remember { mutableStateOf<String?>(null) }
    val stats = remember { mutableStateOf<FinStats?>(null) }

    LaunchedEffect(month) {
        loading.value = true
        runCatching { api.stats(month) }
            .onSuccess {
                stats.value = it
                loading.value = false
            }
            .onFailure {
                error.value = it.message
                loading.value = false
            }
    }

  FQ-> Scaffold in 
    Scaffold(
        containerColor = p.bgBase,
        topBar = {
            GlassTopBar(
                title = "报表",
                navigationContent = {
                    IconButtonSlot(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        onClick = onBack,
                    )
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                loading.value -> EmptyState(title = "加载中…", hint = "正在获取月度统计")
                error.value != null -> EmptyState(
                    title = "加载失败",
                    hint = error.value!!,
                    actionLabel = "重试",
                    onAction = {
                        loading.value = true
                        error.value = null
                        stats.value = null
                    },
                )
                stats.value == null -> EmptyState(title = "暂无数据", hint = "当前月份没有统计数据")
                else -> StatsBody(stats = stats.value!!)
            }
        }
    }
}

/** 报表主体：汇总卡 + 分类占比 + 每日收支。 */
@Composable
private fun StatsBody(stats: FinStats) {
    val p = LocalPalette.current
    val t = DesignTokens
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(t.space3),
        verticalArrangement = Arrangement.spacedBy(t.space2),
    ) {
        item { SummaryCard(stats) }
        if (stats.budgetOverall) {
            item { BudgetCard(stats) }
        }
        item { SectionHeader(title = "支出分类占比") }
        items(stats.byCategory, key = { it.categoryId }) { cat ->
            CategoryBarRow(
                name = cat.name,
                amountFen = cat.amount,
                percent = cat.percent,
            )
        }
        if (stats.byDay.isNotEmpty()) {
            item { SectionHeader(title = "每日收支") }
            items(stats.byDay, key = { it.day }) { day ->
                DayRow(day = day.day, expenseFen = day.expense, incomeFen = day.income)
            }
        }
    }
}

/** 汇总卡：支出/收入/净额。 */
@Composable
private fun SummaryCard(stats: FinStats) {
    val p = LocalPalette.current
    val t = DesignTokens
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            Text(
                text = stats.month.ifBlank { "当月" },
                style = t.fontLG.copy(color = p.textHi),
            )
            Spacer(Modifier.height(t.space1))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                StatTile(
                    label = "支出",
                    value = formatFen(stats.expense),
                    valueColor = p.err,
                    modifier = Modifier.weight(1f),
                )
                StatTile(
                    label = "收入",
                    value = formatFen(stats.income),
                    valueColor = p.ok,
                    modifier = Modifier.weight(1f),
                )
                StatTile(
                    label = "净额",
                    value = formatFen(stats.balance),
                    valueColor = if (stats.balance >= 0) p.ok else p.err,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 预算进度卡：进度条 + 已用/剩余。 */
@Composable
private fun BudgetCard(stats: FinStats) {
    val p = LocalPalette.current
    val t = DesignTokens
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            Text("预算", style = t.fontLG.copy(color = p.textHi))
            Spacer(Modifier.height(t.space1))
            ProgressBar(
                progress = (stats.budgetPct.coerceIn(0, 100)) / 100f,
                modifier = Modifier.fillMaxWidth(),
                color = p.accent,
            )
            Spacer(Modifier.height(t.space1))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("已用 ${stats.budgetPct}%", style = t.fontMD.copy(color = p.textMid))
                Text(
                    "剩余 ${formatFen(stats.budgetLeft)}",
                    style = t.fontMD.copy(color = p.textLow, fontFamily = t.moneyFont),
                )
            }
        }
    }
}

/** 分类占比行：名称 + 金额 + 横向进度条。 */
@Composable
private fun CategoryBarRow(name: String, amountFen: Long, percent: Double) {
    val p = LocalPalette.current
    val t = DesignTokens
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(name, style = t.fontMD.copy(color = p.textHi))
                Text(
                    "${formatFen(amountFen)}  (${percent}%)",
                    style = t.fontSM.copy(color = p.textMid, fontFamily = t.moneyFont),
                )
            }
            Spacer(Modifier.height(t.space1))
            ProgressBar(
                progress = (percent.coerceIn(0.0, 100.0) / 100.0).toFloat(),
                modifier = Modifier.fillMaxWidth(),
                color = p.accent,
            )
        }
    }
}

/** 每日收支行。 */
@Composable
private fun DayRow(day: String, expenseFen: Long, incomeFen: Long) {
    val p = LocalPalette.current
    val t = DesignTokens
    ListItemRow(
        title = day,
        modifier = Modifier.fillMaxWidth(),
        trailingContent = {
            Row(horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                if (incomeFen > 0) {
                    Text(
                        "收 ${formatFen(incomeFen)}",
                        style = t.fontMD.copy(color = p.ok, fontFamily = t.moneyFont),
                    )
                }
                if (expenseFen > 0) {
                    Text(
                        "支 ${formatFen(expenseFen)}",
                        style = t.fontMD.copy(color = p.err, fontFamily = t.moneyFont),
                    )
                }
            }
        },
    )
}

private fun formatFen(fen: Long): String {
    val yuan = fen / 100
    val cents = fen % 100
    return if (cents == 0L) "$yuan" else "$yuan.${cents.toString().padStart(2, '0')}"
}