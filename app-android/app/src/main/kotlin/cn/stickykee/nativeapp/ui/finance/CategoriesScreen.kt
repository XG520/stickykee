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
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.model.FinCategory
import cn.stickykee.nativeapp.common.model.FinCategoryInput
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

/**
 * 分类管理页：树形分类 CRUD（支出/收入/转账 三组），ModalBottomSheet 新增/编辑。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoriesScreen(
    api: FinanceApi,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope() // 事件里调 suspend 用
    val tree = remember { mutableStateOf<List<FinCategory>>(emptyList()) } // 分类树
    val loading = remember { mutableStateOf(true) }
    val error = remember { mutableStateOf<String?>(null) }
    val showSheet = remember { mutableStateOf(false) } // 新增/编辑弹窗
    val editingCategory = remember { mutableStateOf<FinCategory?>(null) } // 正在编辑的分类
    val deleteTarget = remember { mutableStateOf<FinCategory?>(null) } // 删除确认目标
    val sheetState = rememberModalBottomSheetState()

    // 分类表单状态
    val name = remember { mutableStateOf("") }
    val type = remember { mutableStateOf("expense") }
    val parentId = remember { mutableStateOf(0L) }
    val budgetYuan = remember { mutableStateOf("") }
    val showParentMenu = remember { mutableStateOf(false) }

    // 拉取分类树并覆盖 state（suspend 局部函数）
    suspend fun load() {
        loading.value = true
        error.value = null
        try {
            tree.value = api.listCategories()
        } catch (e: Exception) {
            error.value = e.message ?: "加载分类失败"
        } finally {
            loading.value = false
        }
    }

    // 首次进入加载
    LaunchedEffect(Unit) { load() }

    // 打开弹窗时初始化表单
    LaunchedEffect(showSheet.value) {
        if (showSheet.value) {
            val cat = editingCategory.value
            name.value = cat?.name ?: ""
            type.value = cat?.type ?: "expense"
            parentId.value = cat?.parentId ?: 0L
            // formatFenToYuan 已处理 fen==0 返回 ""，所以直接用猫可空调用即可
            budgetYuan.value = formatFenToYuan(cat?.monthlyBudget ?: 0L)
            showParentMenu.value = false
        }
    }

    // 父分类候选：仅顶级分类，且排除自身
    val parentOptions = tree.value.filter { it.parentId == 0L && it.id != editingCategory.value?.id }
    val isChildEdit = editingCategory.value?.parentId != 0L
    val parentName = if (parentId.value == 0L) "顶级" else tree.value.firstOrNull { it.id == parentId.value }?.name ?: "顶级"

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("分类管理") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        editingCategory.value = null
                        showSheet.value = true
                    }) {
                        Icon(Icons.Filled.Add, contentDescription = "新增顶级分类")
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
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
            ) {
                // 按支出/收入/转账分组渲染
                listOf("expense", "income", "transfer").forEach { groupType ->
                    val group = tree.value.filter { it.type == groupType }
                    if (group.isNotEmpty()) {
                        item {
                            Text(
                                text = typeLabel(groupType),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                            )
                        }
                        group.forEach { category ->
                            item {
                                CategoryCard(
                                    category = category,
                                    onEdit = { cat ->
                                        editingCategory.value = cat
                                        showSheet.value = true
                                    },
                                    onDelete = { cat -> deleteTarget.value = cat },
                                )
                            }
                        }
                    }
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
                    label = { Text("分类名") },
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

                // 父分类选择（编辑子分类时锁定）
                Box {
                    OutlinedTextField(
                        value = parentName,
                        onValueChange = {},
                        readOnly = true,
                        enabled = !isChildEdit,
                        label = { Text("父分类") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        trailingIcon = {
                            if (!isChildEdit) {
                                IconButton(onClick = { showParentMenu.value = true }) {
                                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "选择父分类")
                                }
                            }
                        },
                    )
                    DropdownMenu(
                        expanded = showParentMenu.value,
                        onDismissRequest = { showParentMenu.value = false },
                        offset = DpOffset(0.dp, 4.dp),
                    ) {
                        DropdownMenuItem(
                            text = { Text("顶级") },
                            onClick = {
                                parentId.value = 0L
                                showParentMenu.value = false
                            },
                        )
                        parentOptions.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.name) },
                                onClick = {
                                    parentId.value = option.id
                                    showParentMenu.value = false
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))

                // 月度预算
                OutlinedTextField(
                    value = budgetYuan.value,
                    onValueChange = { budgetYuan.value = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text("月度预算（元）") },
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
                            val cat = editingCategory.value
                            val input = FinCategoryInput(
                                name = name.value.trim(),
                                type = type.value,
                                parentId = parentId.value,
                                icon = cat?.icon ?: "",
                                sort = cat?.sort ?: 0,
                                monthlyBudget = yuanToFen(budgetYuan.value),
                                moduleFinance = cat?.moduleFinance,
                                moduleInventory = cat?.moduleInventory,
                                modulePlan = cat?.modulePlan,
                            )
                            if (cat == null) {
                                api.createCategory(input)
                            } else {
                                api.updateCategory(cat.id, input)
                            }
                            showSheet.value = false
                            load() // 刷新列表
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
            title = { Text("删除分类") },
            text = { Text("删除后不可恢复，确认删除分类 ${target.name}？") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget.value = null
                    scope.launch {
                        api.deleteCategory(target.id)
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

/** 单个分类卡片：名称 + 类型 + 编辑/删除按钮，子分类缩进展示。 */
@Composable
private fun CategoryCard(
    category: FinCategory,
    onEdit: (FinCategory) -> Unit,
    onDelete: (FinCategory) -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Column {
            // 顶级分类行
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = category.name, style = MaterialTheme.typography.bodyLarge)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = typeIcon(category.type),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = typeLabel(category.type),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                IconButton(onClick = { onEdit(category) }) {
                    Icon(Icons.Filled.Edit, contentDescription = "编辑")
                }
                IconButton(onClick = { onDelete(category) }) {
                    Icon(Icons.Filled.Delete, contentDescription = "删除")
                }
            }

            // 子分类缩进展示
            category.children?.forEach { child ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 28.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = child.name, style = MaterialTheme.typography.bodyMedium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = typeIcon(child.type),
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = typeLabel(child.type),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    IconButton(onClick = { onEdit(child) }) {
                        Icon(Icons.Filled.Edit, contentDescription = "编辑")
                    }
                    IconButton(onClick = { onDelete(child) }) {
                        Icon(Icons.Filled.Delete, contentDescription = "删除")
                    }
                }
            }
        }
    }
}

/** 类型中文标签。 */
private fun typeLabel(type: String): String = when (type) {
    "expense" -> "支出"
    "income" -> "收入"
    "transfer" -> "转账"
    else -> type
}

/** 类型图标（S1 统一用 Star，后续可按类型换图标）。 */
private fun typeIcon(type: String): ImageVector = Icons.Filled.Star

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
