package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.model.FinAccount
import cn.stickykee.nativeapp.common.model.FinCategory
import cn.stickykee.nativeapp.common.model.FinTransactionInput
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock

/**
 * 记一笔页：支出/收入/转账 三类型，选账户/分类，输入金额（元），保存（转分提交）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddTransactionScreen(
    api: FinanceApi,
    onSaved: () -> Unit,
) {
    val scope = rememberCoroutineScope() // 协程作用域（onClick 里调 suspend）
    val type = remember { mutableStateOf("expense") } // 交易类型
    val amountText = remember { mutableStateOf("") } // 金额输入（元）
    val note = remember { mutableStateOf("") } // 备注
    val accounts = remember { mutableStateOf<List<FinAccount>>(emptyList()) } // 账户列表
    val categories = remember { mutableStateOf<List<FinCategory>>(emptyList()) } // 分类列表
    val accountId = remember { mutableStateOf<Long?>(null) } // 源账户
    val toAccountId = remember { mutableStateOf<Long?>(null) } // 目标账户
    val categoryId = remember { mutableStateOf<Long?>(null) } // 分类
    val showAccountMenu = remember { mutableStateOf(false) } // 账户菜单
    val showCategoryMenu = remember { mutableStateOf(false) } // 分类菜单
    val showToAccountMenu = remember { mutableStateOf(false) } // 目标账户菜单
    val saving = remember { mutableStateOf(false) } // 保存中
    val error = remember { mutableStateOf<String?>(null) } // 错误信息

    val typeOptions = remember {
        listOf("expense" to "支出", "income" to "收入", "transfer" to "转账")
    }
    val selectedTabIndex = typeOptions.indexOfFirst { it.first == type.value }.coerceAtLeast(0)

    // 拉账户 + 分类
    LaunchedEffect(Unit) {
        runCatching {
            accounts.value = api.listAccounts()
            categories.value = api.listCategories()
        }.onFailure { error.value = it.message }
    }

    // 切换类型时清掉不适用的选择
    LaunchedEffect(type.value) {
        if (type.value == "transfer") categoryId.value = null
        else toAccountId.value = null
    }

    val amountFen = yuanToFen(amountText.value) // 元转分
    val canSave = !saving.value &&
        amountFen > 0 &&
        accountId.value != null &&
        (type.value == "transfer" || categoryId.value != null) &&
        (type.value != "transfer" || toAccountId.value != null)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("记一笔") },
                navigationIcon = {
                    IconButton(onClick = onSaved) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            // 类型 Tab
            TabRow(selectedTabIndex = selectedTabIndex) {
                typeOptions.forEach { (value, label) ->
                    Tab(
                        selected = type.value == value,
                        onClick = { type.value = value },
                    ) { Text(label) }
                }
            }

            Spacer(Modifier.height(12.dp))

            // 金额输入（大字号数字键盘）
            OutlinedTextField(
                value = amountText.value,
                onValueChange = { amountText.value = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                label = { Text("金额（元）") },
                singleLine = true,
                textStyle = TextStyle(fontSize = 24.sp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )

            Spacer(Modifier.height(8.dp))

            // 账户选择
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                OutlinedTextField(
                    value = accounts.value.find { it.id == accountId.value }?.name ?: "选择账户",
                    onValueChange = {},
                    readOnly = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("账户") },
                    trailingIcon = {
                        IconButton(onClick = { showAccountMenu.value = true }) {
                            Icon(Icons.Filled.ArrowDropDown, contentDescription = "选择账户")
                        }
                    },
                )
                DropdownMenu(
                    expanded = showAccountMenu.value,
                    onDismissRequest = { showAccountMenu.value = false },
                ) {
                    accounts.value.forEach { account ->
                        DropdownMenuItem(
                            text = { Text(account.name) },
                            onClick = {
                                accountId.value = account.id
                                showAccountMenu.value = false
                            },
                        )
                    }
                }
            }

            // 分类选择（非转账才显示）
            if (type.value != "transfer") {
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    OutlinedTextField(
                        value = categories.value.find { it.id == categoryId.value }?.name ?: "选择分类",
                        onValueChange = {},
                        readOnly = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("分类") },
                        trailingIcon = {
                            IconButton(onClick = { showCategoryMenu.value = true }) {
                                Icon(Icons.Filled.ArrowDropDown, contentDescription = "选择分类")
                            }
                        },
                    )
                    DropdownMenu(
                        expanded = showCategoryMenu.value,
                        onDismissRequest = { showCategoryMenu.value = false },
                    ) {
                        categories.value
                            .filter { it.type == type.value } // 按类型过滤
                            .forEach { category ->
                                DropdownMenuItem(
                                    text = { Text(category.name) },
                                    onClick = {
                                        categoryId.value = category.id
                                        showCategoryMenu.value = false
                                    },
                                )
                            }
                    }
                }
            }

            // 目标账户（转账才显示）
            if (type.value == "transfer") {
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    OutlinedTextField(
                        value = accounts.value.find { it.id == toAccountId.value }?.name ?: "目标账户",
                        onValueChange = {},
                        readOnly = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("目标账户") },
                        trailingIcon = {
                            IconButton(onClick = { showToAccountMenu.value = true }) {
                                Icon(Icons.Filled.ArrowDropDown, contentDescription = "选择目标账户")
                            }
                        },
                    )
                    DropdownMenu(
                        expanded = showToAccountMenu.value,
                        onDismissRequest = { showToAccountMenu.value = false },
                    ) {
                        accounts.value.forEach { account ->
                            DropdownMenuItem(
                                text = { Text(account.name) },
                                onClick = {
                                    toAccountId.value = account.id
                                    showToAccountMenu.value = false
                                },
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // 备注
            OutlinedTextField(
                value = note.value,
                onValueChange = { note.value = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                label = { Text("备注") },
                singleLine = true,
            )

            if (error.value != null) {
                Text(
                    error.value!!,
                    color = Color.Red,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            // 保存按钮
            Button(
                onClick = {
                    scope.launch {
                        saving.value = true
                        error.value = null
                        runCatching {
                            val input = FinTransactionInput(
                                type = type.value,
                                amount = amountFen,
                                accountId = accountId.value!!,
                                toAccountId = toAccountId.value ?: 0, // 非转账传 0
                                categoryId = categoryId.value ?: 0, // 转账传 0
                                currency = "CNY",
                                note = note.value.trim(),
                                occurredAt = Clock.System.now().toString(),
                            )
                            api.createTransaction(input)
                        }.onSuccess {
                            saving.value = false
                            onSaved()
                        }.onFailure {
                            error.value = it.message
                            saving.value = false
                        }
                    }
                },
                enabled = canSave,
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (saving.value) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text("保存")
                }
            }
        }
    }
}

/** 元转分："12.34" → 1234L。支持负号。 */
internal fun yuanToFen(yuan: String): Long {
    val trimmed = yuan.trim()
    if (trimmed.isEmpty()) return 0L
    val sign = if (trimmed.startsWith("-")) -1L else 1L
    val abs = trimmed.removePrefix("-").removePrefix("+")
    val parts = abs.split(".")
    val integerPart = parts[0].toLongOrNull() ?: 0L
    val fractionPart = (parts.getOrNull(1) ?: "0").padEnd(2, '0').take(2)
    val fractionValue = fractionPart.toLongOrNull() ?: 0L
    return sign * (integerPart * 100 + fractionValue)
}
