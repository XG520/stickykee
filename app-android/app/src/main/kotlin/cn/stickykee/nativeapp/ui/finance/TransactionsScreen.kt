package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.model.FinTransaction
import cn.stickykee.nativeapp.ui.components.EmptyState
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.ListItemRow
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette





/**
 * 流水明细页：拉取并展示全部流水，右上角进入记一笔。
 */
@Composable
fun TransactionsScreen(
    api: FinanceApi,
    onAddClick: () -> Unit,
    onBack: () -> Unit = {},
    showBack: Boolean = true,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val loading = remember { mutableStateOf(true) } // 加载状态
    val error = remember { mutableStateOf<String?>(null) } // 错误信息
    val transactions = remember { mutableStateOf<List<FinTransaction>>(emptyList()) } // 流水列表

    LaunchedEffect(Unit) {
        loading.value = true
        runCatching { api.listTransactions() }
            .onSuccess {
                transactions.value = it
                loading.value = false
            }
            .onFailure {
                error.value = it.message
                loading.value = false
            }
    }

    Box(Modifier.fillMaxSize()) {
        GlassTopBar(
            title = "明细",
            topAligned = !showBack,
            navigationContent = {
                if (showBack) {
                    IconButtonSlot(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回",
                        onClick = onBack,
                    )
                }
            },
            actionsContent = {
                IconButtonSlot(
                    icon = Icons.Outlined.Add,
                    contentDescription = "记一笔",
                    onClick = onAddClick,
                )
            },
        )
        Column(Modifier.padding(top = t.minTouch)) {
            when {
                loading.value -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("加载中…", style = t.fontMD.copy(color = p.textMid))
                }
                error.value != null -> EmptyState(
                    title = "加载失败",
                    hint = error.value ?: "",
                    modifier = Modifier.fillMaxSize().padding(t.space3),
                )
                transactions.value.isEmpty() -> EmptyState(
                    title = "暂无流水",
                    hint = "点右上角记一笔",
                    actionLabel = "记一笔",
                    onAction = onAddClick,
                    modifier = Modifier.fillMaxSize().padding(t.space3),
                )
                else -> LazyColumn(
                    contentPadding = PaddingValues(t.space3),
                    verticalArrangement = Arrangement.spacedBy(t.space1),
                ) {
                    items(transactions.value, key = { it.id }) { tx ->
                        TransactionRow(tx = tx)
                    }
                }
            }
        }
    }
}

@Composable
private fun TransactionRow(tx: FinTransaction) {
    val p = LocalPalette.current
    val t = DesignTokens
    val amountColor = when (tx.type) {
        "expense" -> p.err
        "income" -> p.ok
        else -> p.textMid
    }
    val metaParts = listOfNotNull(
        tx.accountName.takeIf { it.isNotBlank() },
        tx.occurredAt.takeIf { it.isNotBlank() }?.take(10),
    ).joinToString(" ")
    ListItemRow(
        title = tx.categoryName.ifBlank { "未分类" },
        sub = tx.note.takeIf { it.isNotBlank() },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                Text(formatFen(tx.amount), style = t.fontMD.copy(color = amountColor, fontFamily = t.moneyFont))
                if (metaParts.isNotBlank()) {
                    Text(metaParts, style = t.fontXS.copy(color = p.textLow), textAlign = TextAlign.End)
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** 分转元显示：¥xx.xx。 */
internal fun formatFen(fen: Long): String = "¥" + "%.2f".format(fen / 100.0)