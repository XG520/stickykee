package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.AddCircle
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.DonutSmall
import androidx.compose.material.icons.outlined.EventRepeat
import androidx.compose.material.icons.outlined.NotificationAdd
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.GridTile
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 财务模块入口页（生活 → 财务）。对齐 Web 端账本二级导航：
 * 明细 / 记一笔 / 报表 / 预算 / 账户 / 分类 / 周期账单 / 自动记账。
 */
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
    val p = LocalPalette.current
    val t = DesignTokens

    val entries = buildList {
        add(Entry(Icons.AutoMirrored.Outlined.ReceiptLong, "明细", onTransactions))
        if (canOperate) add(Entry(Icons.Outlined.AddCircle, "记一笔", onAdd))
        add(Entry(Icons.Outlined.DonutSmall, "报表", onReports))
        add(Entry(Icons.Outlined.Savings, "预算", onBudget))
        add(Entry(Icons.Outlined.AccountBalanceWallet, "账户", onAccounts))
        add(Entry(Icons.Outlined.Category, "分类", onCategories))
        add(Entry(Icons.Outlined.EventRepeat, "周期账单", onRecurring))
        if (canOperate) add(Entry(Icons.Outlined.NotificationAdd, "自动记账", onAuto))
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = "账本",
                navigationContent = {
                    IconButtonSlot(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回",
                        onClick = onBack,
                    )
                },
            )
        },
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(t.space2),
            horizontalArrangement = Arrangement.spacedBy(t.space2),
            verticalArrangement = Arrangement.spacedBy(t.space2),
        ) {
            items(entries) { entry ->
                GridTile(
                    icon = entry.icon,
                    title = entry.title,
                    onClick = entry.onClick,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private data class Entry(val icon: ImageVector, val title: String, val onClick: () -> Unit)
