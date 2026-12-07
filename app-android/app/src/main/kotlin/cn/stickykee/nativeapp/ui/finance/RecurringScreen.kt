package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.foundation.text.KeyboardOptions
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.api.RecurringApi
import cn.stickykee.nativeapp.common.model.FinAccount
import cn.stickykee.nativeapp.common.model.FinCategory
import cn.stickykee.nativeapp.common.model.FinRecurring
import cn.stickykee.nativeapp.common.model.FinRecurringInput
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

/**
 * 周期账单管理页：每月固定日期自动生成流水的模板 CRUD。
 * 结构与 CategoriesScreen / AccountsScreen 同构（列表 + ModalBottomSheet 新增/编辑）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecurringScreen(
    recurringApi: RecurringApi,
    financeApi: FinanceApi, // 拉账户/分类下拉选项
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope() // 事件里调 suspend 用
    val items = remember { mutableStateOf<List<FinRecurring>>(emptyList()) } // 周期账单列表
    val accounts = remember { mutableStateOf<List<FinAccount>>(emptyList()) } // 账户（下拉用）
    val categories = remember { mutableStateOf<List<FinCategory>>(emptyList()) } // 分类（下拉用）
    val loading = remember { mutableStateOf(true) }
    val error = remember { mutableStateOf<String?>(null) }
    val showSheet = remember { mutableStateOf(false) }
    val editingItem = remember { mutableStateOf<FinRecurring?>(null) }
    val deleteTarget = remember { mutableStateOf<FinRecurring?>(null) }
    val sheetState = rememberModalBottomSheetState()

    // 表单状态
    val name = remember { mutableStateOf("") }
    val type = remember { mutableStateOf("expense") }
    val amountYuan = remember { mutableStateOf("") }
    val accountId = remember { mutableStateOf<Long?>(null) }
    val categoryId = remember { mutableStateOf<Long?>(null) }
    val dayOfMonth = remember { mutableStateOf("1") }
    val enabled = remember { mutableStateOf(true) }
    val showAccountMenu = remember { mutableStateOf(false) }
    val showCategoryMenu = remember { mutableStateOf(false) }

    // 拉周期账单列表
    suspend fun load() {
        loading.value = true
        error.value = null
        try {
            items.value = recurringApi.listRecurring()
        } catch (e: Exception) {
            error.value = e.message ?: "加载周期账单失败"
        } finally {
            loading.value = false
        }
    }

    LaunchedEffect(Unit) {
        load()
        // 同时拉账户/分类供弹窗下拉
        try {
            accounts.value = financeApi.listAccounts()
            categories.value = financeApi.listCategories()
        } catch (_: Exception) {
            // 账户/分类拉取失败不阻塞主列表
        }
    }

    // 打开弹窗时初始化表单
    LaunchedEffect(showSheet.value) {
        if (showSheet.value) {
            val item = editingItem.value
            name.value = item?.name ?: ""
            type.value = item?.type ?: "expense"
            amountYuan.value = formatFenToYuan(item?.amount ?: 0L)
            accountId.value = item?.accountId?.takeIf { it != 0L }
            categoryId.value = item?.categoryId?.takeIf { it != 0L }
            dayOfMonth.value = item?.dayOfMonth?.toString() ?: "1"
            enabled.value = item?.enabled ?: true
            showAccountMenu.value = false
            showCategoryMenu.value = false
        }
    }

    val accountName = accountId.value?.let { id -> accounts.value.find { it.id == id }?.name } ?: "选择账户"
    val categoryName = categoryId.value?.let { id -> categories.value.find { it.id == id }?.name } ?: "选择分类"

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("周期账单") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        editingItem.value = null
                        showSheet.value = true
                    }) {
                        Icon(Icons.Filled.Add, contentDescription = "新增周期账单")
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
            items.value.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding)) {
                Text("暂无周期账单，点右上角新增", modifier = Modifier.align(Alignment.Center))
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(items.value, key = { it.id }) { item ->
                    RecurringCard(
                        item = item,
                        onEdit = {
                            editingItem.value = item
                            showSheet.value = true
                        },
                        onToggle = {
                            scope.launch {
                                recurringApi.updateRecurring(
                                    item.id,
                                    FinRecurringInput(
                                        name = item.name,
                                        type = item.type,
                                        amount = item.amount,
                                        accountId = item.accountId,
                                        categoryId = item.categoryId,
                                        dayOfMonth = item.dayOfMonth,
                                        enabled = !item.enabled,
                                    ),
                                )
                                load()
                            }
                        },
                        onDelete = { deleteTarget.value = item },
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
                    label = { Text("名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))

                // 类型 Tab
                TabRow(
                    selectedTabIndex = when (type.value) {
                        "expense" -> 0
                        "income" -> 1
                        else -> 2
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Tab(selected = type.value == "expense", onClick = { type.value = "expense" }) { Text("支出") }
                    Tab(selected = type.value == "income", onClick = { type.value = "income" }) { Text("收入") }
                    Tab(selected = type.value == "transfer", onClick = { type.value = "transfer" }) { Text("转账") }
                }
                Spacer(Modifier.height(12.dp))

                // 金额
                OutlinedTextField(
                    value = amountYuan.value,
                    onValueChange = { amountYuan.value = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text("金额（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))

                // 账户选择
                Box(Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = accountName,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("账户") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        trailingIcon = {
                            IconButton(onClick = { showAccountMenu.value = true }) {
                                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "选择账户")
                            }
                        },
                    )
                    DropdownMenu(
                        expanded = showAccountMenu.value,
                        onDismissRequest = { showAccountMenu.value = false },
                    ) {
                        accounts.value.forEach { acc ->
                            DropdownMenuItem(
                                text = { Text(acc.name) },
                                onClick = {
                                    accountId.value = acc.id
                                    showAccountMenu.value = false
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))

                // 分类选择（按 type 过滤）
                if (type.value != "transfer") {
                    Box(Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = categoryName,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("分类") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            trailingIcon = {
                                IconButton(onClick = { showCategoryMenu.value = true }) {
                                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "选择分类")
                                }
                            },
                        )
                        DropdownMenu(
                            expanded = showCategoryMenu.value,
                            onDismissRequest = { showCategoryMenu.value = false },
                        ) {
                            categories.value
                                .filter { it.type == type.value }
                                .forEach { cat ->
                                    DropdownMenuItem(
                                        text = { Text(cat.name) },
                                        onClick = {
                                            categoryId.value = cat.id
                                            showCategoryMenu.value = false
                                        },
                                    )
                                }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                // 每月几号
                OutlinedTextField(
                    value = dayOfMonth.value,
                    onValueChange = { input ->
                        dayOfMonth.value = input.filter { it.isDigit() }.take(2)
                    },
                    label = { Text("每月几号（1-31）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))

                // 启用开关
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Switch(checked = enabled.value, onCheckedChange = { enabled.value = it })
                    Spacer(Modifier.width(12.dp))
                    Text(if (enabled.value) "已启用" else "已停用")
                }
                Spacer(Modifier.height(16.dp))

                // 保存按钮
                Button(
                    onClick = {
                        scope.launch {
                            if (name.value.isBlank() || accountId.value == null) return@launch
                            val input = FinRecurringInput(
                                name = name.value.trim(),
                                type = type.value,
                                amount = yuanToFen(amountYuan.value),
                                accountId = accountId.value!!,
                                categoryId = categoryId.value ?: 0L,
                                dayOfMonth = dayOfMonth.value.toIntOrNull() ?: 1,
                                enabled = enabled.value,
                            )
                            val item = editingItem.value
                            if (item == null) {
                                recurringApi.createRecurring(input)
                            } else {
                                recurringApi.updateRecurring(item.id, input)
                            }
                            showSheet.value = false
                            load()
                        }
                    },
                    enabled = name.value.isNotBlank() && accountId.value != null,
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
            title = { Text("删除周期账单") },
            text = { Text("删除周期账单 ${target.name}？") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget.value = null
                    scope.launch {
                        recurringApi.deleteRecurring(target.id)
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

/** 单个周期账单卡片。 */
@Composable
private fun RecurringCard(
    item: FinRecurring,
    onEdit: () -> Unit,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                // 名称 + 启用状态
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        item.name,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (!item.enabled) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "已停用",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                // 每月 X 号 · 账户 · 分类
                Text(
                    text = "每月 ${item.dayOfMonth} 号 · ${item.accountName} · ${item.categoryName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // 上次执行月份
                if (item.lastRunMonth.isNotBlank()) {
                    Text(
                        "上次执行：${item.lastRunMonth}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray,
                    )
                }
            }
            // 金额（右对齐）
            Text(
                text = formatFen(item.amount),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = when (item.type) {
                    "expense" -> Color.Red
                    "income" -> Color(0xFF4CAF50)
                    else -> Color.Gray
                },
            )
            Spacer(Modifier.width(8.dp))
            // 操作按钮
            IconButton(onClick = onEdit) {
                Icon(Icons.Filled.Edit, contentDescription = "编辑")
            }
            IconButton(onClick = onToggle) {
                Icon(
                    if (item.enabled) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (item.enabled) "停用" else "启用",
                )
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.Delete, contentDescription = "删除")
            }
        }
    }
}

/** 分转元显示。 */
private fun formatFen(fen: Long): String = "¥" + "%.2f".format(fen / 100.0)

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
