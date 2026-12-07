package cn.stickykee.nativeapp.ui.shopping

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.InventoryApi
import cn.stickykee.nativeapp.common.model.ShoppingItem
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShoppingScreen(
    api: InventoryApi,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope() // 协程作用域
    val items = remember { mutableStateOf<List<ShoppingItem>>(emptyList()) } // 购物清单数据
    val isLoading = remember { mutableStateOf(true) } // 加载状态
    val showAddSheet = remember { mutableStateOf(false) } // 新增弹窗开关
    val deleteTarget = remember { mutableStateOf<ShoppingItem?>(null) } // 待删除项
    val newName = remember { mutableStateOf("") } // 新增物品名
    val newQuantity = remember { mutableStateOf("1.0") } // 新增数量
    val newUnit = remember { mutableStateOf("个") } // 新增单位
    val newCategory = remember { mutableStateOf("") } // 新增分类
    val newNote = remember { mutableStateOf("") } // 新增备注
    val saving = remember { mutableStateOf(false) } // 保存中状态

    // 刷新列表
    fun refresh() {
        scope.launch {
            isLoading.value = true // 开始加载
            try {
                items.value = api.getShoppingList() // 拉取最新清单
            } finally {
                isLoading.value = false // 结束加载
            }
        }
    }

    LaunchedEffect(Unit) {
        isLoading.value = true // 首次进入开始加载
        try {
            items.value = api.getShoppingList() // 首次拉取清单
        } finally {
            isLoading.value = false // 首次加载结束
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("购物清单") }, // 页面标题
                navigationIcon = {
                    IconButton(onClick = onBack) { // 返回按钮
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { showAddSheet.value = true }) { // 打开新增弹窗
                        Icon(Icons.Filled.Add, contentDescription = "新增")
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (isLoading.value) {
                CircularProgressIndicator() // 加载中
            } else if (items.value.isEmpty()) {
                Text("暂无购物项", modifier = Modifier.align(Alignment.Center)) // 空态提示
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(items.value) { item ->
                        Card(
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = item.checked,
                                    onCheckedChange = {
                                        scope.launch {
                                            api.checkShoppingItem(item.id, !item.checked) // 勾选/取消
                                            refresh() // 刷新列表
                                        }
                                    }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = item.name,
                                            modifier = Modifier.weight(1f),
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                        val quantityText = buildString {
                                            append(
                                                if (item.quantity == item.quantity.toLong().toDouble()) {
                                                    item.quantity.toLong().toString() // 整数数量
                                                } else {
                                                    item.quantity.toString() // 小数数量
                                                }
                                            )
                                            if (item.unit.isNotBlank()) append(" ").append(item.unit) // 追加单位
                                        }
                                        Text(
                                            text = quantityText,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                    }
                                    Text(
                                        text = "${item.category.ifEmpty { "未分类" }} · ${item.note.ifEmpty { "无备注" }}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (item.purchased) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Surface(
                                            shape = RoundedCornerShape(4.dp),
                                            color = Color(0xFF4CAF50)
                                        ) {
                                            Text(
                                                text = "已购买",
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                color = Color.White,
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            api.purchaseShoppingItem(item.id) // 入库
                                            refresh() // 刷新列表
                                        }
                                    }
                                ) {
                                    Icon(Icons.Filled.Check, contentDescription = "入库")
                                }
                                IconButton(
                                    onClick = { deleteTarget.value = item } // 打开删除确认
                                ) {
                                    Icon(Icons.Filled.Delete, contentDescription = "删除")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddSheet.value) {
        ModalBottomSheet(
            onDismissRequest = { showAddSheet.value = false } // 关闭新增弹窗
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("新增购物项", style = MaterialTheme.typography.titleLarge)
                Spacer(modifier = Modifier.height(16.dp))
                OutlinedTextField(
                    value = newName.value,
                    onValueChange = { newName.value = it },
                    label = { Text("物品名") },
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = newQuantity.value,
                    onValueChange = { newQuantity.value = it },
                    label = { Text("数量") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = newUnit.value,
                    onValueChange = { newUnit.value = it },
                    label = { Text("单位") },
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = newCategory.value,
                    onValueChange = { newCategory.value = it },
                    label = { Text("分类") },
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = newNote.value,
                    onValueChange = { newNote.value = it },
                    label = { Text("备注") },
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = {
                        scope.launch {
                            saving.value = true // 开始保存
                            try {
                                val quantity = newQuantity.value.toDoubleOrNull() ?: 1.0 // 数量兜底
                                val item = ShoppingItem(
                                    id = 0L,
                                    name = newName.value.trim(),
                                    category = newCategory.value.trim(),
                                    quantity = quantity,
                                    unit = newUnit.value.trim().ifEmpty { "个" },
                                    note = newNote.value.trim(),
                                    checked = false,
                                    purchased = false,
                                    createdBy = "",
                                    createdAt = java.time.Instant.now().toString()
                                )
                                api.createShoppingItem(item) // 创建购物项
                                showAddSheet.value = false // 关闭弹窗
                                newName.value = "" // 重置物品名
                                newQuantity.value = "1.0" // 重置数量
                                newUnit.value = "个" // 重置单位
                                newCategory.value = "" // 重置分类
                                newNote.value = "" // 重置备注
                                refresh() // 刷新列表
                            } finally {
                                saving.value = false // 结束保存
                            }
                        }
                    },
                    enabled = !saving.value
                ) {
                    Text(if (saving.value) "保存中..." else "保存")
                }
            }
        }
    }

    deleteTarget.value?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget.value = null }, // 取消删除
            title = { Text("确认删除") },
            text = { Text("删除购物项 ${target.name}？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTarget.value = null // 关闭确认框
                        scope.launch {
                            api.deleteShoppingItem(target.id) // 删除购物项
                            refresh() // 刷新列表
                        }
                    }
                ) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget.value = null }) { Text("取消") }
            }
        )
    }
}