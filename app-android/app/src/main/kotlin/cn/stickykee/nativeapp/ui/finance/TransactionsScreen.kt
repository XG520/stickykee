package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.model.FinTransaction

/**
 * 流水明细页：拉取并展示全部流水，右上角/FAB 进入记一笔。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionsScreen(
    api: FinanceApi,
    onAddClick: () -> Unit,
    onBack: () -> Unit = {},
) {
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("明细") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = onAddClick) {
                        Icon(Icons.Filled.Add, contentDescription = "记一笔")
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onAddClick) {
                Text("记一笔")
            }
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
                transactions.value.isEmpty() -> Text(
                    "暂无流水，点右上角记一笔",
                    modifier = Modifier.align(Alignment.Center),
                )
                else -> LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(transactions.value, key = { it.id }) { t ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        // 属性名 camelCase（对齐 Kotlin 数据类）
                                        Text(t.categoryName.ifBlank { "未分类" })
                                        if (t.note.isNotBlank()) {
                                            Text(t.note, color = Color.Gray)
                                        }
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        val amountColor = when (t.type) {
                                            "expense" -> Color.Red
                                            "income" -> Color.Green
                                            else -> Color.Gray
                                        }
                                        Text(formatFen(t.amount), color = amountColor)
                                        Text(
                                            listOfNotNull(
                                                t.accountName.takeIf { it.isNotBlank() },
                                                t.occurredAt.takeIf { it.isNotBlank() }?.take(10),
                                            ).joinToString(" "),
                                            color = Color.Gray,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 分转元显示：¥xx.xx。 */
internal fun formatFen(fen: Long): String = "¥" + "%.2f".format(fen / 100.0)
