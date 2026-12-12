package cn.stickykee.nativeapp.ui.shopping

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.ShoppingCart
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
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.InventoryApi
import cn.stickykee.nativeapp.common.model.InventoryLocation
import cn.stickykee.nativeapp.common.model.ShoppingItem
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.GlassConfirm
import cn.stickykee.nativeapp.ui.components.GlassField
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkCategoryField
import cn.stickykee.nativeapp.ui.design.SkDateField
import cn.stickykee.nativeapp.ui.design.SkEmpty
import cn.stickykee.nativeapp.ui.design.SkIconButton
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkSwitch
import cn.stickykee.nativeapp.ui.design.SkTopBar
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch
import java.time.Instant

@Composable
fun ShoppingScreen(
    api: InventoryApi,
    onBack: () -> Unit,
    openAddOnStart: Boolean = false,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val scope = rememberCoroutineScope() // 协程作用域
    val items = remember { mutableStateOf<List<ShoppingItem>>(emptyList()) } // 购物清单数据
    val isLoading = remember { mutableStateOf(true) } // 加载状态
    val showAddSheet = remember { mutableStateOf(false) } // 新增弹窗开关
    val deleteTarget = remember { mutableStateOf<ShoppingItem?>(null) } // 待删除项
    val newName = remember { mutableStateOf("") } // 新增物品名
    val newQuantity = remember { mutableStateOf("1.0") } // 新增数量
    val newUnit = remember { mutableStateOf("个") } // 新增单位
    val newCategory = remember { mutableStateOf("") } // 新增分类（从已定义分类中选择）
    val categoryOptions = remember { mutableStateOf<List<String>>(emptyList()) } // 可选分类
    val newNote = remember { mutableStateOf("") } // 新增备注
    val saving = remember { mutableStateOf(false) } // 保存中状态

    // 购买入库弹层（对齐 Web：服务端要求 location_id > 0，需选库位）
    val locations = remember { mutableStateOf<List<InventoryLocation>>(emptyList()) }
    val purchaseItem = remember { mutableStateOf<ShoppingItem?>(null) }
    val purchaseLocationId = remember { mutableStateOf(0L) }
    val purchaseQuantity = remember { mutableStateOf("1.0") }
    val purchasePrice = remember { mutableStateOf("") }
    val purchaseExpiry = remember { mutableStateOf("") }
    val purchaseError = remember { mutableStateOf("") }
    val purchasing = remember { mutableStateOf(false) }

    fun openPurchase(item: ShoppingItem) {
        purchaseError.value = ""
        purchaseItem.value = item
        purchaseQuantity.value =
            if (item.quantity == item.quantity.toLong().toDouble()) item.quantity.toLong().toString() else item.quantity.toString()
        purchasePrice.value = ""
        purchaseExpiry.value = ""
        purchaseLocationId.value = locations.value.firstOrNull()?.id ?: 0L
    }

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

    fun submitPurchase() {
        val target = purchaseItem.value ?: return
        val locationId = purchaseLocationId.value
        if (locationId <= 0L) {
            purchaseError.value = "请选择入库位置"
            return
        }
        purchasing.value = true
        scope.launch {
            runCatching {
                api.purchaseShoppingItem(
                    id = target.id,
                    locationId = locationId,
                    quantity = purchaseQuantity.value.trim().toDoubleOrNull() ?: 1.0,
                    entryPrice = purchasePrice.value.trim().toDoubleOrNull() ?: 0.0,
                    expiryDate = purchaseExpiry.value.trim(),
                )
            }.onSuccess {
                purchaseItem.value = null
                refresh()
            }.onFailure { purchaseError.value = it.message ?: "入库失败" }
            purchasing.value = false
        }
    }

    LaunchedEffect(Unit) {
        isLoading.value = true // 首次进入开始加载
        try {
            items.value = api.getShoppingList() // 首次拉取清单
        } finally {
            isLoading.value = false // 首次加载结束
        }
        // 入库需要选库位，先取一份位置列表
        runCatching { locations.value = api.getLocations() }
        // 分类只能从已定义的库存分类里选（不再手打字符串）
        runCatching {
            categoryOptions.value = api.getCategories()
                .filter { it.moduleInventory && it.type != "income" && it.parentId == 0L }
                .map { it.name }
                .distinct()
        }
        purchaseLocationId.value = locations.value.firstOrNull()?.id ?: 0L
        // 生活概览「加购物项」直达：进入页面即打开新增弹层
        if (openAddOnStart) showAddSheet.value = true
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            SkTopBar(
                title = "购物清单",
                onBack = onBack,
                actions = {
                    SkIconButton(
                        icon = Icons.Rounded.Add,
                        contentDescription = "新增",
                        onClick = { showAddSheet.value = true },
                        tint = p.onAccent,
                        filled = true,
                    )
                },
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (isLoading.value) {
                SkEmpty(
                    title = "正在同步清单",
                    hint = "稍等，正在读取购物项",
                    icon = Icons.Rounded.ShoppingCart,
                )
            } else if (items.value.isEmpty()) {
                SkEmpty(
                    title = "清单还是空的",
                    hint = "点右上角 + 添加第一件要买的东西",
                    icon = Icons.Rounded.ShoppingCart,
                    actionLabel = "添加购物项",
                    onAction = { showAddSheet.value = true },
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = Sk.pageH, vertical = Sk.gap),
                    verticalArrangement = Arrangement.spacedBy(Sk.gap),
                ) {
                    items(items.value) { item ->
                        val qty = buildString {
                            append(
                                if (item.quantity == item.quantity.toLong().toDouble()) item.quantity.toLong().toString()
                                else item.quantity.toString()
                            )
                            if (item.unit.isNotBlank()) append(" ").append(item.unit)
                        }
                        SkSurface(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SkSwitch(
                                    checked = item.checked,
                                    onCheckedChange = {
                                        scope.launch {
                                            api.checkShoppingItem(item.id, !item.checked)
                                            refresh()
                                        }
                                    },
                                )
                                Spacer(Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Text(
                                            text = item.name,
                                            modifier = Modifier.weight(1f),
                                            style = SkType.rowTitle,
                                            color = if (item.checked) p.textLow else p.textHi,
                                        )
                                        Text(
                                            text = qty,
                                            style = SkType.body.copy(fontFamily = t.moneyFont),
                                            color = p.textMid,
                                        )
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = "${item.category.ifEmpty { "未分类" }} · ${item.note.ifEmpty { "无备注" }}",
                                        style = SkType.sub,
                                        color = p.textLow,
                                    )
                                    if (item.purchased) {
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            "已购买",
                                            style = SkType.label,
                                            color = p.ok,
                                            modifier = Modifier
                                                .background(p.ok.copy(alpha = 0.14f), CircleShape)
                                                .padding(horizontal = 10.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                                if (!item.checked) {
                                    SkIconButton(
                                        icon = Icons.Rounded.Inventory2,
                                        contentDescription = "入库",
                                        onClick = { openPurchase(item) },
                                        tint = p.ok,
                                    )
                                }
                                SkIconButton(
                                    icon = Icons.Rounded.DeleteOutline,
                                    contentDescription = "删除",
                                    onClick = { deleteTarget.value = item },
                                    tint = p.err,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddSheet.value) {
        GlassSheet(
            title = "新增购物项",
            onDismissRequest = { showAddSheet.value = false } // 关闭新增弹窗
        ) {
            Column {
                GlassField(
                    value = newName.value,
                    onValueChange = { newName.value = it },
                    placeholder = "物品名"
                )
                Spacer(modifier = Modifier.height(t.space1))
                GlassField(
                    value = newQuantity.value,
                    onValueChange = { newQuantity.value = it },
                    placeholder = "数量",
                    keyboardType = KeyboardType.Decimal
                )
                Spacer(modifier = Modifier.height(t.space1))
                GlassField(
                    value = newUnit.value,
                    onValueChange = { newUnit.value = it },
                    placeholder = "单位"
                )
                Spacer(modifier = Modifier.height(t.space1))
                SkCategoryField(
                    value = newCategory.value,
                    categories = categoryOptions.value,
                    onSelect = { newCategory.value = it },
                )
                Spacer(modifier = Modifier.height(t.space1))
                GlassField(
                    value = newNote.value,
                    onValueChange = { newNote.value = it },
                    placeholder = "备注"
                )
                Spacer(modifier = Modifier.height(t.space3))
                PrimaryButton(
                    text = if (saving.value) "保存中..." else "保存",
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
                                    createdAt = Instant.now().toString()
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
                    enabled = !saving.value,
                    loading = saving.value,
                    fullWidth = true
                )
            }
        }
    }

    purchaseItem.value?.let { target ->
        GlassSheet(
            title = "入库 · ${target.name}",
            onDismissRequest = { purchaseItem.value = null }
        ) {
            Column(
                modifier = Modifier.padding(t.space3),
                verticalArrangement = Arrangement.spacedBy(t.space2)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(t.space1)
                ) {
                    if (locations.value.isEmpty()) {
                        Text(text = "还没有库位，请先在库存页添加", style = t.fontXS, color = p.warn)
                    } else {
                        locations.value.forEach { location ->
                            Chip(
                                text = location.name,
                                selected = purchaseLocationId.value == location.id,
                                onClick = { purchaseLocationId.value = location.id },
                                tone = if (purchaseLocationId.value == location.id) ChipTone.Accent else ChipTone.Neutral
                            )
                        }
                    }
                }
                GlassField(
                    value = purchaseQuantity.value,
                    onValueChange = { purchaseQuantity.value = it },
                    placeholder = "数量",
                    keyboardType = KeyboardType.Decimal
                )
                Spacer(modifier = Modifier.height(t.space1))
                GlassField(
                    value = purchasePrice.value,
                    onValueChange = { purchasePrice.value = it },
                    placeholder = "单价（可选，记账用）",
                    keyboardType = KeyboardType.Decimal
                )
                Spacer(modifier = Modifier.height(t.space1))
                SkDateField(
                    value = purchaseExpiry.value,
                    onValueChange = { purchaseExpiry.value = it },
                    placeholder = "过期日（可选）",
                    optional = true,
                )
                if (purchaseError.value.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(t.space1))
                    Text(text = purchaseError.value, style = t.fontXS, color = p.err)
                }
                Spacer(modifier = Modifier.height(t.space3))
                PrimaryButton(
                    text = if (purchasing.value) "入库中..." else "确认入库",
                    onClick = { if (!purchasing.value) submitPurchase() },
                    enabled = !purchasing.value,
                    fullWidth = true
                )
            }
        }
    }

    deleteTarget.value?.let { target ->
        GlassConfirm(
            title = "确认删除",
            text = "删除购物项 ${target.name}？",
            confirmText = "删除",
            dismissText = "取消",
            onConfirm = {
                deleteTarget.value = null // 关闭确认框
                scope.launch {
                    api.deleteShoppingItem(target.id) // 删除购物项
                    refresh() // 刷新列表
                }
            },
            onDismiss = { deleteTarget.value = null }
        )
    }
}