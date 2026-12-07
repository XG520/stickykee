package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.model.FinStats

/**
 * 图表/报表页：月度统计汇总。
 * 数据来源：api.stats(month) 返回强类型 FinStats（已归一化，UI 只消费，不做二次解析）。
 *
 * 布局：
 *  1. 顶部汇总卡：总支出 / 总收入 / 净额 / 预算进度条
 *  2. 分类支出占比：按 percent 排序，每行横向进度条
 *  3. 最近每日收支（简化列表，不做完整日历）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportsScreen(
    api: FinanceApi,
    month: String? = null, // 形如 "2026-12"，null=当月
    onBack: () -> Unit,
) {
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("报表") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                loading.value -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                error.value != null -> Text(
                    error.value!!,
                    color = Color.Red,
                    modifier = Modifier.align(Alignment.Center),
                )
                stats.value == null -> Text(
                    "暂无数据",
                    modifier = Modifier.align(Alignment.Center),
                )
                else -> StatsBody(stats = stats.value!!)
            }
        }
    }
}

/** 报表主体：汇总卡 + 分类占比 + 每日收支。 */
@Composable
private fun StatsBody(stats: FinStats) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. 顶部汇总卡
        item { SummaryCard(stats) }

        // 2. 预算进度（若启用）
        if (stats.budgetOverall) {
            item { BudgetCard(stats) }
        }

        // 3. 分类支出占比标题
        item {
            Text(
                "支出分类占比",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }

        // 4. 分类占比列表（每行进度条）
        items(stats.byCategory, key = { it.categoryId }) { cat ->
            CategoryBarRow(
                name = cat.name,
                amountFen = cat.amount,
                percent = cat.percent,
            )
        }

        // 5. 每日收支标题
        if (stats.byDay.isNotEmpty()) {
            item {
                Text(
                    "每日收支",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(stats.byDay, key = { it.day }) { day ->
                DayRow(day = day.day, expenseFen = day.expense, incomeFen = day.income)
            }
        }
    }
}

/** 汇总卡：支出/收入/净额。 */
@Composable
private fun SummaryCard(stats: FinStats) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(
                stats.month.ifBlank { "当月" },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                SummaryItem("支出", formatFen(stats.expense), Color.Red)
                SummaryItem("收入", formatFen(stats.income), Color(0xFF4CAF50))
                SummaryItem(
                    "净额",
                    formatFen(stats.balance),
                    if (stats.balance >= 0) Color(0xFF4CAF50) else Color.Red,
                )
            }
        }
    }
}

@Composable
private fun SummaryItem(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        Text(value, color = color, fontWeight = FontWeight.Bold)
    }
}

/** 预算进度卡：进度条 + 已用/剩余。 */
@Composable
private fun BudgetCard(stats: FinStats) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("预算", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            // 进度条：pct 已用百分比
            LinearProgressIndicator(
                progress = { (stats.budgetPct.coerceIn(0, 100)) / 100f },
                modifier = Modifier.fillMaxWidth().height(8.dp),
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("已用 ${stats.budgetPct}%", style = MaterialTheme.typography.bodySmall)
                Text(
                    "剩余 ${formatFen(stats.budgetLeft)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 分类占比行：名称 + 金额 + 横向进度条。 */
@Composable
private fun CategoryBarRow(name: String, amountFen: Long, percent: Double) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(name, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "${formatFen(amountFen)}  (${percent}%)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(6.dp))
            // 横向进度条：percent/100
            LinearProgressIndicator(
                progress = { (percent.coerceIn(0.0, 100.0) / 100.0).toFloat() },
                modifier = Modifier.fillMaxWidth().height(6.dp),
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** 每日收支行。 */
@Composable
private fun DayRow(day: String, expenseFen: Long, incomeFen: Long) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(day, style = MaterialTheme.typography.bodySmall)
        Row {
            if (incomeFen > 0) {
                Text("收 ${formatFen(incomeFen)}", color = Color(0xFF4CAF50), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.width(12.dp))
            }
            if (expenseFen > 0) {
                Text("支 ${formatFen(expenseFen)}", color = Color.Red, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
