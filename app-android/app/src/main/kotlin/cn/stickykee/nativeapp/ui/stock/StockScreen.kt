package cn.stickykee.nativeapp.ui.stock

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddBox
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.InventoryApi
import cn.stickykee.nativeapp.common.model.InventoryBatch
import cn.stickykee.nativeapp.common.model.InventoryItem
import cn.stickykee.nativeapp.common.model.InventoryLocation
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StockScreen(
    api: InventoryApi,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()

    // 物品列表状态
    val items = remember { mutableStateOf<List<InventoryItem>>(emptyList()) }
    // 库位列表状态
    val locations = remember { mutableStateOf<List<InventoryLocation>>(emptyList()) }

    // 新增物品弹窗状态
    val showAddSheet = remember { mutableStateOf(false) }
    // 入库弹窗状态
    val batchItem = remember { mutableStateOf<InventoryItem?>(null) }
    // 消耗弹窗状态
    val consumeItem = remember { mutableStateOf<InventoryItem?>(null) }
    // 删除确认状态
    val deleteItem = remember { mutableStateOf<InventoryItem?>(null) }

    // 入库表单状态
    val batchQuantityText = remember { mutableStateOf("1.0") }
    val batchExpiryText = remember { mutableStateOf("") }
    val batchLocationId = remember { mutableStateOf<Long?>(null) }
    val showLocationMenu = remember { mutableStateOf(false) }

    // 消耗表单状态
    val consumeBatchId = remember { mutableStateOf<Long?>(null) }
    val consumeQuantityText = remember { mutableStateOf("1.0") }

    // 新增物品表单状态
    val newName = remember { mutableStateOf("") }
    val newCategory = remember { mutableStateOf("") }
    val newUnit = remember { mutableStateOf("个") }

    // 刷新物品和库位
    val refresh: suspend () -> Unit = {
        items.value = api.getItems()
        locations.value = api.getLocations()
    }

    // 页面初始化拉取数据
    LaunchedEffect(Unit) {
        refresh()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text("库存")
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        // 打开新增物品弹窗
                        newName.value = ""
                        newCategory.value = ""
                        newUnit.value = "个"
                        showAddSheet.value = true
                    }) {
                        Icon(Icons.Filled.Add, contentDescription = "新增物品")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(items.value, key = { it.id }) { item ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = item.name,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                if (item.lowStock) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "低库存",
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }

                            // 数量显示，整数不带小数点
                            val qtyText = if (item.totalQuantity % 1.0 == 0.0) {
                                item.totalQuantity.toLong().toString()
                            } else {
                                item.totalQuantity.toString()
                            }
                            Text(
                                text = "$qtyText ${item.unit}",
                                style = MaterialTheme.typography.bodyMedium
                            )

                            // 分类、单位、最近过期日
                            val meta = buildString {
                                append(item.category)
                                append(" · ")
                                append(item.unit)
                                if (item.nearestExpiry.isNotEmpty()) {
                                    append(" · ")
                                    append(item.nearestExpiry)
                                }
                            }
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        IconButton(onClick = {
                            // 打开入库弹窗
                            batchItem.value = item
                            batchQuantityText.value = "1.0"
                            batchExpiryText.value = ""
                            batchLocationId.value = locations.value.firstOrNull()?.id
                            showLocationMenu.value = false
                        }) {
                            Icon(Icons.Filled.AddBox, contentDescription = "入库")
                        }

                        IconButton(onClick = {
                            // 打开消耗弹窗，默认选择最近过期批次
                            consumeItem.value = item
                            consumeBatchId.value = item.batches.minByOrNull { it.expiryDate }?.id
                            consumeQuantityText.value = "1.0"
                        }) {
                            Icon(Icons.Filled.Remove, contentDescription = "消耗")
                        }

                        IconButton(onClick = {
                            // 打开删除确认弹窗
                            deleteItem.value = item
                        }) {
                            Icon(Icons.Filled.Delete, contentDescription = "删除")
                        }
                    }
                }
            }
        }
    }

    // 新增物品弹窗
    if (showAddSheet.value) {
        ModalBottomSheet(onDismissRequest = {
            showAddSheet.value = false
        }) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "新增物品",
                    style = MaterialTheme.typography.titleMedium
                )

                OutlinedTextField(
                    value = newName.value,
                    onValueChange = { newName.value = it },
                    label = { Text("物品名") },
                    singleLine = true
                )

                OutlinedTextField(
                    value = newCategory.value,
                    onValueChange = { newCategory.value = it },
                    label = { Text("分类") },
                    singleLine = true
                )

                OutlinedTextField(
                    value = newUnit.value,
                    onValueChange = { newUnit.value = it },
                    label = { Text("单位") },
                    singleLine = true
                )

                Button(onClick = {
                    // 保存新增物品
                    val name = newName.value.trim()
                    if (name.isEmpty()) return@Button

                    scope.launch {
                        val item = InventoryItem(
                            id = 0L,
                            name = name,
                            barcode = "",
                            category = newCategory.value.trim(),
                            unit = newUnit.value.trim().ifEmpty { "个" },
                            categoryId = 0L,
                            imagePath = "",
                            defaultShelfLifeDays = 0,
                            afterOpenDays = 0,
                            minQuantity = 0.0,
                            packSize = 1.0,
                            packUnit = "",
                            tags = "",
                            notes = "",
                            createdBy = "",
                            createdAt = java.time.Instant.now().toString(),
                            updatedAt = java.time.Instant.now().toString(),
                            totalQuantity = 0.0,
                            nearestExpiry = "",
                            lowStock = false,
                            batches = emptyList()
                        )
                        api.createItem(item)
                        showAddSheet.value = false
                        refresh()
                    }
                }) {
                    Text("保存")
                }
            }
        }
    }

    // 入库弹窗
    batchItem.value?.let { item ->
        ModalBottomSheet(onDismissRequest = {
            batchItem.value = null
        }) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium
                )

                OutlinedTextField(
                    value = batchQuantityText.value,
                    onValueChange = { batchQuantityText.value = it },
                    label = { Text("数量") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )

                OutlinedTextField(
                    value = batchExpiryText.value,
                    onValueChange = { batchExpiryText.value = it },
                    label = { Text("过期日 yyyy-MM-dd") },
                    singleLine = true
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = locations.value.find { it.id == batchLocationId.value }?.name ?: "选择库位",
                        onValueChange = {},
                        label = { Text("库位") },
                        singleLine = true,
                        readOnly = true,
                        modifier = Modifier.weight(1f)
                    )

                    Spacer(Modifier.width(8.dp))

                    Box {
                        IconButton(onClick = {
                            showLocationMenu.value = true
                        }) {
                            Icon(Icons.Filled.ArrowDropDown, contentDescription = "选择库位")
                        }

                        DropdownMenu(
                            expanded = showLocationMenu.value,
                            onDismissRequest = {
                                showLocationMenu.value = false
                            }
                        ) {
                            locations.value.forEach { location ->
                                DropdownMenuItem(
                                    text = {
                                        Text(location.name)
                                    },
                                    onClick = {
                                        batchLocationId.value = location.id
                                        showLocationMenu.value = false
                                    }
                                )
                            }
                        }
                    }
                }

                Button(onClick = {
                    // 保存入库批次
                    val quantity = batchQuantityText.value.toDoubleOrNull() ?: 1.0

                    scope.launch {
                        val batch = InventoryBatch(
                            id = 0L,
                            itemId = item.id,
                            quantity = quantity,
                            expiryDate = batchExpiryText.value.trim(),
                            locationId = batchLocationId.value ?: 0L,
                            locationName = "",
                            productionDate = "",
                            opened = false,
                            openedAt = "",
                            entryDate = java.time.Instant.now().toString(),
                            entryPrice = 0.0,
                            status = "ok",
                            createdAt = java.time.Instant.now().toString()
                        )
                        api.addBatch(item.id, batch)
                        batchItem.value = null
                        refresh()
                    }
                }) {
                    Text("保存")
                }
            }
        }
    }

    // 消耗弹窗
    consumeItem.value?.let { item ->
        ModalBottomSheet(onDismissRequest = {
            consumeItem.value = null
        }) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium
                )

                if (item.batches.isEmpty()) {
                    Text(
                        text = "暂无批次",
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    item.batches.forEach { batch ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    consumeBatchId.value = batch.id
                                },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = consumeBatchId.value == batch.id,
                                onClick = {
                                    consumeBatchId.value = batch.id
                                }
                            )

                            Spacer(Modifier.width(8.dp))

                            Text(
                                text = "${batch.expiryDate} · ${batch.quantity}",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = consumeQuantityText.value,
                    onValueChange = { consumeQuantityText.value = it },
                    label = { Text("消耗数量") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )

                Button(onClick = {
                    // 保存消耗
                    val batchId = consumeBatchId.value
                    if (batchId == null) return@Button

                    val quantity = consumeQuantityText.value.toDoubleOrNull() ?: 1.0

                    scope.launch {
                        api.consumeBatch(batchId, quantity)
                        consumeItem.value = null
                        refresh()
                    }
                }) {
                    Text("保存")
                }
            }
        }
    }

    // 删除确认弹窗
    deleteItem.value?.let { item ->
        AlertDialog(
            onDismissRequest = {
                deleteItem.value = null
            },
            title = {
                Text("删除物品")
            },
            text = {
                Text("删除物品 ${item.name}？其批次记录将一并删除。")
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        api.deleteItem(item.id)
                        deleteItem.value = null
                        refresh()
                    }
                }) {
                    Text("删除")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    deleteItem.value = null
                }) {
                    Text("取消")
                }
            }
        )
    }
}