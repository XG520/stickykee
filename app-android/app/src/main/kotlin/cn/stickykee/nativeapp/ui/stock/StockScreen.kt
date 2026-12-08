package cn.stickykee.nativeapp.ui.stock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import cn.stickykee.nativeapp.common.api.InventoryApi
import cn.stickykee.nativeapp.common.model.InventoryBatch
import cn.stickykee.nativeapp.common.model.InventoryItem
import cn.stickykee.nativeapp.common.model.InventoryLocation
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.EmptyState
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.GlassConfirm
import cn.stickykee.nativeapp.ui.components.GlassField
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch
import java.time.Instant

@Composable
fun StockScreen(
    api: InventoryApi,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val p = LocalPalette.current
    val t = DesignTokens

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
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = "库存",
                navigationContent = {
                    IconButtonSlot(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回",
                        onClick = onBack
                    )
                },
                actionsContent = {
                    IconButtonSlot(
                        icon = Icons.Outlined.Add,
                        contentDescription = "新增物品",
                        onClick = {
                            // 打开新增物品弹窗
                            newName.value = ""
                            newCategory.value = ""
                            newUnit.value = "个"
                            showAddSheet.value = true
                        }
                    )
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(t.space2),
            verticalArrangement = Arrangement.spacedBy(t.space1)
        ) {
            if (items.value.isEmpty()) {
                item {
                    EmptyState(
                        title = "暂无库存",
                        hint = "点击右上角 + 添加第一个物品",
                        actionLabel = null,
                        onAction = null
                    )
                }
            } else {
                items(items.value, key = { it.id }) { item ->
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        content = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(t.space2)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(t.space1)
                                    ) {
                                        Text(
                                            text = item.name,
                                            modifier = Modifier.weight(1f),
                                            style = t.fontMD.copy(color = p.textHi)
                                        )
                                        if (item.lowStock) {
                                            Chip(
                                                text = "低库存",
                                                selected = false,
                                                onClick = {},
                                                tone = ChipTone.Err
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(t.space0))
                                    val qtyText = if (item.totalQuantity % 1.0 == 0.0) {
                                        item.totalQuantity.toLong().toString()
                                    } else {
                                        item.totalQuantity.toString()
                                    }
                                    Text(
                                        text = "$qtyText ${item.unit}",
                                        style = t.fontMD.copy(color = p.textMid, fontFamily = t.moneyFont)
                                    )
                                    Text(
                                        text = buildString {
                                            append(item.category)
                                    append(" · ")
                                    append(item.unit)
                                    if (item.nearestExpiry.isNotEmpty()) {
                                        append(" · ")
                                        append(item.nearestExpiry)
                                    }
                                },
                                        style = t.fontXS.copy(color = p.textLow)
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                                        IconButtonSlot(
                                            icon = Icons.Outlined.AddBox,
                                            contentDescription = "入库",
                                            onClick = {
                                                // 打开入库弹窗
                                                batchItem.value = item
                                                batchQuantityText.value = "1.0"
                                                batchExpiryText.value = ""
                                                batchLocationId.value = locations.value.firstOrNull()?.id
                                                showLocationMenu.value = false
                                            }
                                        )
                                        IconButtonSlot(
                                            icon = Icons.Outlined.Remove,
                                            contentDescription = "消耗",
                                            onClick = {
                                                // 打开消耗弹窗，默认选择最近过期批次
                                                consumeItem.value = item
                                                consumeBatchId.value = item.batches.minByOrNull { it.expiryDate }?.id
                                                consumeQuantityText.value = "1.0"
                                            }
                                        )
                                        IconButtonSlot(
                                            icon = Icons.Outlined.Delete,
                                            contentDescription = "删除",
                                            onClick = {
                                                // 打开删除确认弹窗
                                                deleteItem.value = item
                                            },
                                            tint = p.err
                                        )
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }

    // 新增物品弹窗
    if (showAddSheet.value) {
        GlassSheet(
            title = "新增物品",
            onDismissRequest = {
                showAddSheet.value = false
            }
        ) {
            Column(
                modifier = Modifier.padding(t.space3),
                verticalArrangement = Arrangement.spacedBy(t.space2)
            ) {
                GlassField(
                    value = newName.value,
                    onValueChange = { newName.value = it },
                    placeholder = "物品名"
                )
                GlassField(
                    value = newCategory.value,
                    onValueChange = { newCategory.value = it },
                    placeholder = "分类"
                )
                GlassField(
                    value = newUnit.value,
                    onValueChange = { newUnit.value = it },
                    placeholder = "单位"
                )
                PrimaryButton(
                    text = "保存",
                    onClick = {
                        // 保存新增物品
                        val name = newName.value.trim()
                        if (name.isEmpty()) return@PrimaryButton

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
                                createdAt = Instant.now().toString(),
                                updatedAt = Instant.now().toString(),
                                totalQuantity = 0.0,
                                nearestExpiry = "",
                                lowStock = false,
                                batches = emptyList()
                            )
                            api.createItem(item)
                            showAddSheet.value = false
                            refresh()
                        }
                    },
                    fullWidth = true
                )
            }
        }
    }

    // 入库弹窗
    batchItem.value?.let { item ->
        GlassSheet(
            title = item.name,
            onDismissRequest = {
                batchItem.value = null
            }
        ) {
            Column(
                modifier = Modifier.padding(t.space3),
                verticalArrangement = Arrangement.spacedBy(t.space2)
            ) {
                GlassField(
                    value = batchQuantityText.value,
                    onValueChange = { batchQuantityText.value = it },
                    placeholder = "数量",
                    keyboardType = KeyboardType.Number
                )
                GlassField(
                    value = batchExpiryText.value,
                    onValueChange = { batchExpiryText.value = it },
                    placeholder = "过期日 yyyy-MM-dd"
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlassField(
                        value = locations.value.find { it.id == batchLocationId.value }?.name ?: "选择库位",
                        onValueChange = {},
                        placeholder = "库位",
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(t.space1))
                    IconButtonSlot(
                        icon = Icons.Outlined.ArrowDropDown,
                        contentDescription = "选择库位",
                        onClick = {
                            showLocationMenu.value = !showLocationMenu.value
                        }
                    )
                }

                if (showLocationMenu.value) {
                    Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
                        locations.value.forEach { location ->
                            Chip(
                                text = location.name,
                                selected = batchLocationId.value == location.id,
                                onClick = {
                                    batchLocationId.value = location.id
                                    showLocationMenu.value = false
                                },
                                tone = if (batchLocationId.value == location.id) ChipTone.Accent else ChipTone.Neutral
                            )
                        }
                    }
                }

                PrimaryButton(
                    text = "保存",
                    onClick = {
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
                                entryDate = Instant.now().toString(),
                                entryPrice = 0.0,
                                status = "ok",
                                createdAt = Instant.now().toString()
                            )
                            api.addBatch(item.id, batch)
                            batchItem.value = null
                            refresh()
                        }
                    },
                    fullWidth = true
                )
            }
        }
    }

    // 消耗弹窗
    consumeItem.value?.let { item ->
        GlassSheet(
            title = item.name,
            onDismissRequest = {
                consumeItem.value = null
            }
        ) {
            Column(
                modifier = Modifier.padding(t.space3),
                verticalArrangement = Arrangement.spacedBy(t.space2)
            ) {
                if (item.batches.isEmpty()) {
                    EmptyState(
                        title = "暂无批次",
                        hint = "请先入库",
                        actionLabel = null,
                        onAction = null
                    )
                } else {
                    item.batches.forEach { batch ->
                        Chip(
                            text = "${batch.expiryDate} · ${batch.quantity}",
                            selected = consumeBatchId.value == batch.id,
                            onClick = {
                                consumeBatchId.value = batch.id
                            },
                            tone = if (consumeBatchId.value == batch.id) ChipTone.Accent else ChipTone.Neutral
                        )
                    }
                }

                GlassField(
                    value = consumeQuantityText.value,
                    onValueChange = { consumeQuantityText.value = it },
                    placeholder = "消耗数量",
                    keyboardType = KeyboardType.Number
                )

                PrimaryButton(
                    text = "保存",
                    onClick = {
                        // 保存消耗
                        val batchId = consumeBatchId.value
                        if (batchId == null) return@PrimaryButton

                        val quantity = consumeQuantityText.value.toDoubleOrNull() ?: 1.0

                        scope.launch {
                            api.consumeBatch(batchId, quantity)
                            consumeItem.value = null
                            refresh()
                        }
                    },
                    fullWidth = true
                )
            }
        }
    }

    // 删除确认弹窗
    deleteItem.value?.let { item ->
        GlassConfirm(
            title = "删除物品",
            text = "删除物品 ${item.name}？其批次记录将一并删除。",
            confirmText = "删除",
            dismissText = "取消",
            onConfirm = {
                scope.launch {
                    api.deleteItem(item.id)
                    deleteItem.value = null
                    refresh()
                }
            },
            onDismiss = {
                deleteItem.value = null
            }
        )
    }
}