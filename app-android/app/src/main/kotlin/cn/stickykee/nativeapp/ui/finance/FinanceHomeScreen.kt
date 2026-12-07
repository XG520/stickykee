package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/**
 * 财务模块入口页（生活 → 财务）。对齐 Web 端账本二级导航：
 * 明细 / 记一笔 / 报表 / 预算 / 账户 / 分类 / 周期账单 / 自动记账。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinanceHomeScreen(
    canOperate: Boolean,
    onTransactions: () -> Unit,
    onAdd: () -> Unit,
    onReports: () -> Unit,
    onBudget: () -> Unit,
    onAccounts: () -> Unit,
    onCategories: () -> Unit,
    onRecurring: () -> Unit,
    onAuto: () -> Unit,
    onBack: () -> Unit,
) {
    val entries = buildList {
        add(Entry(Icons.Filled.ReceiptLong, "明细", onTransactions))
        if (canOperate) add(Entry(Icons.Filled.AddCircle, "记一笔", onAdd))
        add(Entry(Icons.Filled.DonutSmall, "报表", onReports))
        add(Entry(Icons.Filled.Savings, "预算", onBudget))
        add(Entry(Icons.Filled.AccountBalanceWallet, "账户", onAccounts))
        add(Entry(Icons.Filled.Category, "分类", onCategories))
        add(Entry(Icons.Filled.EventRepeat, "周期账单", onRecurring))
        if (canOperate) add(Entry(Icons.Filled.NotificationAdd, "自动记账", onAuto))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("账本") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(entries) { entry ->
                Card(onClick = entry.onClick, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(entry.icon, contentDescription = entry.title, modifier = Modifier.size(40.dp))
                        Text(entry.title, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

private data class Entry(val icon: ImageVector, val title: String, val onClick: () -> Unit)
