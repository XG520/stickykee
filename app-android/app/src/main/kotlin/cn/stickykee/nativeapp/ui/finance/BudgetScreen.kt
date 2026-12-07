package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.model.FinBudgetInput
import cn.stickykee.nativeapp.common.model.FinBudgetProgress
import cn.stickykee.nativeapp.common.model.FinStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 预算设置页：按分类编辑月度预算金额，批量保存。
 * 数据来源：api.stats(month).budgets（含已用进度）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BudgetScreen(
    api: FinanceApi,
    month: String? = null, // "2026-12"，null=当月
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope() // 事件里调 suspend 用
    val loading = remember { mutableStateOf(true) }
    val error = remember { mutableStateOf<String?>(null) }
    val stats = remember { mutableStateOf<FinStats?>(null) }
    val budgets = remember { mutableStateOf<List<FinBudgetProgress>>(emptyList()) }
    val editing = remember { mutableStateMapOf<Long, String>() } // key=categoryId, value=编辑中文本（元）
    val saving = remember { mutableStateOf(false) }
    val saveError = remember { mutableStateOf<String?>(null) }

    // 拉统计 + 初始化编辑文本
    LaunchedEffect(month) {
        loading.value = true
        error.value = null
        try {
            val s = api.stats(month)
            stats.value = s
            budgets.value = s.budgets
            editing.clear()
            budgets.value.forEach { editing[it.categoryId] = formatFenToYuan(it.budget) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error.value = e.message ?: "加载失败"
        } finally {
            loading.value = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("预算") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(
                        enabled = !saving.value,
                        onClick = {
                            scope.launch {
                                saving.value = true
                                saveError.value = null
                                try {
                                    // 只保存非空输入，元转分
                                    val inputs = editing.entries
                                        .filter { it.value.isNotBlank() }
                                        .map { FinBudgetInput(it.key, yuanToFen(it.value)) }
                                    if (inputs.isNotEmpty()) {
                                        api.setBudget(inputs)
                                    }
                                    onBack()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    saveError.value = e.message ?: "保存失败"
                                    saving.value = false
                                }
                            }
                        },
                    ) { Text(if (saving.value) "保存中…" else "保存") }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
        ) {
            // 未启用总预算时提示
            if (stats.value?.budgetOverall == false) {
                Text(
                    text = "未设置总预算，可在此为各分类设置月度预算",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // 保存错误提示
            if (saveError.value != null) {
                Text(
                    text = saveError.value!!,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            when {
                loading.value -> Box(Modifier.fillMaxSize()) {
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                }
                error.value != null -> Box(Modifier.fillMaxSize()) {
                    Text(error.value!!, modifier = Modifier.align(Alignment.Center))
                }
                budgets.value.isEmpty() -> Box(Modifier.fillMaxSize()) {
                    Text("暂无预算数据", modifier = Modifier.align(Alignment.Center))
                }
                else -> LazyColumn(contentPadding = PaddingValues(12.dp)) {
                    items(budgets.value, key = { it.categoryId }) { budget ->
                        BudgetRow(
                            budget = budget,
                            editingValue = editing[budget.categoryId] ?: "",
                            onValueChange = { editing[budget.categoryId] = it },
                        )
                    }
                }
            }
        }
    }
}

/** 单个分类预算行：分类名 + 进度条 + 金额明细 + 编辑输入框。 */
@Composable
private fun BudgetRow(
    budget: FinBudgetProgress,
    editingValue: String,
    onValueChange: (String) -> Unit,
) {
    Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(budget.name, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                // 已用进度条
                LinearProgressIndicator(
                    progress = { (budget.pct.coerceIn(0, 100)) / 100f },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "已用 ${formatFen(budget.spent)} / 预算 ${formatFen(budget.budget)} / 剩余 ${formatFen(budget.left)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            // 右侧预算编辑框（元）
            OutlinedTextField(
                value = editingValue,
                onValueChange = { onValueChange(it.filter { c -> c.isDigit() || c == '.' }) },
                label = { Text("预算") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.width(120.dp),
            )
        }
    }
}

/** 分转元显示。 */
private fun formatFen(fen: Long): String = "¥" + "%.2f".format(fen / 100.0)

/** 元转分："12.34" → 1234L。 */
private fun yuanToFen(yuan: String): Long {
    val raw = yuan.trim().replace(",", "")
    if (raw.isEmpty()) return 0L
    val sign = if (raw.startsWith("-")) -1L else 1L
    val abs = raw.removePrefix("-").filter { it.isDigit() || it == '.' }
    if (abs.isEmpty()) return 0L
    val parts = abs.split(".")
    val intPart = parts[0].toLongOrNull() ?: 0L
    val fracPart = (parts.getOrNull(1) ?: "").take(2).padEnd(2, '0')
    val frac = fracPart.toLongOrNull() ?: 0L
    return sign * (intPart * 100L + frac)
}

/** 分转元字符串：1234L → "12.34"；0L → ""。 */
private fun formatFenToYuan(fen: Long): String {
    if (fen == 0L) return ""
    return "%.2f".format(fen / 100.0)
}
