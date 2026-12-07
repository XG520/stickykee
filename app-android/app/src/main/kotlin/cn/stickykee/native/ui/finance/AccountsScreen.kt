package cn.stickykee.native.ui.finance

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.KeyboardOptions
import cn.stickykee.native.common.api.FinanceApi
import cn.stickykee.native.common.model.FinAccount
import cn.stickykee.native.common.model.FinAccountInput
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

/**
 * 账户管理页：账户 CRUD + 归档切换。
 * 结构与 CategoriesScreen 同构，但多了「归档/取消归档」操作。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(
    api: FinanceApi,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope() // 事件里调 suspend 用
    val accounts = remember { mutableStateOf<List<FinAccount>>(emptyList()) } // 账户列表
    val loading = remember { mutableStateOf(true) }
    val error = remember { mutableStateOf<String?>(null) }
    val showSheet = remember { mutableStateOf(false) } // 新增/编辑弹窗
    val editingAccount = remember { mutableStateOf<FinAccount?>(null) } // 正在编辑的账户
    val deleteTarget = remember { mutableStateOf<FinAccount?>(null) } // 删除确认目标
    val sheetState = rememberModalBottomSheetState()

    // 账户表单状态
    val name = remember { mutableStateOf("") }
    val kind = remember { mutableStateOf("cash") }
    val currency = remember { mutableStateOf("CNY") }
    val openingYuan = remember { mutableStateOf("") }

    // 拉取账户列表并覆盖 state
    suspend fun load() {
        loading.value = true
        error.value = null
        try {
            accounts.value = api.listAccounts()
        } catch (e: Exception) {
            error.value = e.message ?: "加载账户失败"
        } finally {
            loading.value = false
        }
    }

    LaunchedEffect(Unit) { load() }

    // 打开弹窗时初始化表单
    LaunchedEffect(showSheet.value) {
        if (showSheet.value) {
            val acc = editingAccount.value
            name.value = acc?.name ?: ""
            kind.value = acc?.kind ?: "cash"
            currency.value = acc?.currency ?: "CNY"
            openingYuan.value = formatFenToYuan(acc?.openingBalance ?: 0L)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("账户管理") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        editingAccount.value = null
                        showSheet.value = true
                    }) {
                        Icon(Icons.Filled.Add, contentDescription = "新增账户")
                    }
                },
            )
        },
    ) { padding ->
        when {
            loading.value -> Box(Modifier.fillMaxSize().padding(padding)) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
            error.value != null -> Box(Modifier.fillMaxSize().padding(padding)) {
                Text(error.value!!, modifier = Modifier.align(Alignment.Center))
            }
            accounts.value.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding)) {
                Text("暂无账户，点右上角新增", modifier = Modifier.align(Alignment.Center))
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(accounts.value, key = { it.id }) { acc ->
                    AccountCard(
                        account = acc,
                        onEdit = {
                            editingAccount.value = acc
                            showSheet.value = true
                        },
                        onArchive = {
                            scope.launch {
                                api.archiveAccount(acc.id)
                                load()
                            }
                        },
                        onDelete = { deleteTarget.value = acc },
                    )
                }
            }
        }
    }

    // 新增/编辑弹窗
    if (showSheet.value) {
        ModalBottomSheet(
            sheetState = sheetState,
            onDismissRequest = { showSheet.value = false },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            ) {
                OutlinedTextField(
                    value = name.value,
                    onValueChange = { name.value = it },
                    label = { Text("账户名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))

                // 类型 Tab（5 种）
                val kindOptions = listOf(
                    "cash" to "现金",
                    "credit" to "信用卡",
                    "debit" to "储蓄卡",
                    "ewallet" to "电子钱包",
                    "savings" to "储蓄",
                )
                TabRow(
                    selectedTabIndex = kindOptions.indexOfFirst { it.first == kind.value }.coerceAtLeast(0),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    kindOptions.forEach { (value, label) ->
                        Tab(selected = kind.value == value, onClick = { kind.value = value }) { Text(label) }
                    }
                }
                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = currency.value,
                    onValueChange = { currency.value = it },
                    label = { Text("币种") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = openingYuan.value,
                    onValueChange = { openingYuan.value = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text("初始余额（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))

                // 保存按钮
                Button(
                    onClick = {
                        scope.launch {
                            if (name.value.isBlank()) return@launch
                            val acc = editingAccount.value
                            val input = FinAccountInput(
                                name = name.value.trim(),
                                kind = kind.value,
                                currency = currency.value.ifBlank { "CNY" },
                                openingBalance = yuanToFen(openingYuan.value),
                                icon = acc?.icon ?: "",
                                sort = acc?.sort ?: 0,
                            )
                            if (acc == null) {
                                api.createAccount(input)
                            } else {
                                api.updateAccount(acc.id, input)
                            }
                            showSheet.value = false
                            load()
                        }
                    },
                    enabled = name.value.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("保存")
                }
            }
        }
    }

    // 删除确认弹窗
    deleteTarget.value?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget.value = null },
            title = { Text("删除账户") },
            text = { Text("删除账户 ${target.name}？该账户的流水记录将无法关联。") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget.value = null
                    scope.launch {
                        api.deleteAccount(target.id)
                        load()
                    }
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget.value = null }) { Text("取消") }
            },
        )
    }
}

/** 单个账户卡片：名称 + 余额 + 类型 + 操作按钮。 */
@Composable
private fun AccountCard(
    account: FinAccount,
    onEdit: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                // 账户名 + 已归档标签
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = account.name,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (account.archived) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "已归档",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                // 类型 + 币种
                Text(
                    text = "${kindLabel(account.kind)} · ${account.currency}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // 当前余额（右对齐）
            Text(
                text = formatFen(account.balance),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (account.balance >= 0) Color(0xFF4CAF50) else Color.Red,
            )
            Spacer(Modifier.width(8.dp))
            // 操作按钮
            IconButton(onClick = onEdit) {
                Icon(Icons.Filled.Edit, contentDescription = "编辑")
            }
            IconButton(onClick = onArchive) {
                Icon(
                    if (account.archived) Icons.Filled.Unarchive else Icons.Filled.Archive,
                    contentDescription = if (account.archived) "取消归档" else "归档",
                )
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.Delete, contentDescription = "删除")
            }
        }
    }
}

/** 类型中文标签。 */
private fun kindLabel(kind: String): String = when (kind) {
    "cash" -> "现金"
    "credit" -> "信用卡"
    "debit" -> "储蓄卡"
    "ewallet" -> "电子钱包"
    "savings" -> "储蓄"
    else -> kind
}

/** 分转元显示。 */
internal fun formatFen(fen: Long): String = "¥" + "%.2f".format(fen / 100.0)

/** 元转分："12.34" → 1234L。 */
private fun yuanToFen(yuan: String): Long {
    val s = yuan.trim()
    if (s.isEmpty()) return 0L
    return try {
        (s.toDouble() * 100).roundToLong()
    } catch (e: Exception) {
        0L
    }
}

/** 分转元字符串：1234L → "12.34"；0L → ""。 */
private fun formatFenToYuan(fen: Long): String {
    if (fen == 0L) return ""
    val yuan = fen / 100
    val cent = fen % 100
    return if (cent == 0L) yuan.toString() else "$yuan.${cent.toString().padStart(2, '0')}"
}
