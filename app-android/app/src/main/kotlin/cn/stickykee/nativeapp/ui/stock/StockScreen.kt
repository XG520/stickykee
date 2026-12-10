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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.InventoryApi
import cn.stickykee.nativeapp.common.api.StocktakeLine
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant

@Composable
fun StockScreen(
    api: InventoryApi,
    onBack: () -> Unit,
    initialAction: String = "",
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

    // 生活概览快捷动作：扫码入库 / 盘点
    val showScanSheet = remember { mutableStateOf(false) }
    val scanCode = remember { mutableStateOf("") }
    val scanName = remember { mutableStateOf("") }
    val scanCategory = remember { mutableStateOf("") }
    val scanUnit = remember { mutableStateOf("件") }
    val scanMessage = remember { mutableStateOf("") }
    val scanBusy = remember { mutableStateOf(false) }
    val showStocktakeSheet = remember { mutableStateOf(false) }
    val stocktakeQty = remember { mutableStateMapOf<Long, String>() }
    val stocktakeLocationId = remember { mutableStateOf<Long?>(null) }
    val stocktakeLocationMenu = remember { mutableStateOf(false) }
    val stocktakeError = remember { mutableStateOf("") }
    val stocktakeBusy = remember { mutableStateOf(false) }
    val notice = remember { mutableStateOf("") }

    // 刷新物品和库位
    val refresh: suspend () -> Unit = {
        items.value = api.getItems()
        locations.value = api.getLocations()
    }

    fun qtyText(value: Double): String =
        if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

    fun openStocktake() {
        stocktakeError.value = ""
        stocktakeQty.clear()
        items.value.forEach { stocktakeQty[it.id] = qtyText(it.totalQuantity) }
        stocktakeLocationId.value = locations.value.firstOrNull()?.id
        stocktakeLocationMenu.value = false
        showStocktakeSheet.value = true
    }

    /** 条码识别：先查本地绑定，未命中再查在线商品库预填（对齐 Web handleScanned）。 */
    fun lookupBarcode() {
        val code = scanCode.value.trim()
        if (code.isBlank()) {
            scanMessage.value = "请输入条码"
            return
        }
        scanBusy.value = true
        scanMessage.value = "正在识别…"
        scope.launch {
            val local = runCatching { api.getBarcode(code) }.getOrNull()
            val boundId = (local as? JsonObject)?.get("item_id")
                ?.let { element ->
                    (element as? JsonPrimitive)?.longOrNull
                        ?: (element as? JsonPrimitive)?.content?.toLongOrNull()
                } ?: 0L
            if (boundId > 0L) {
                scanMessage.value = "该条码已绑定库存物品，请到库存列表中入库"
            } else {
                val product = runCatching { api.getBarcodeProduct(code) }.getOrNull()
                val obj = (product as? JsonObject)?.let { raw ->
                    (raw["data"] as? JsonObject) ?: raw
                }
                fun field(key: String): String =
                    (obj?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
                val name = field("name")
                if (name.isNotBlank()) {
                    scanName.value = name
                    scanCategory.value = field("category")
                    scanUnit.value = "件"
                    scanMessage.value = "已匹配商品库，可编辑后保存入库"
                } else {
                    scanMessage.value = "商品库未收录该条码，请手动填写物品信息"
                }
            }
            scanBusy.value = false
        }
    }

    /** 保存扫码结果：创建物品并绑定条码，之后可在库存里继续入库批次。 */
    fun saveScannedItem() {
        val name = scanName.value.trim()
        if (name.isEmpty()) {
            scanMessage.value = "请填写物品名"
            return
        }
        val code = scanCode.value.trim()
        scope.launch {
            scanBusy.value = true
            val result = runCatching {
                val created = api.createItem(
                    InventoryItem(
                        id = 0L,
                        name = name,
                        barcode = code,
                        category = scanCategory.value.trim(),
                        unit = scanUnit.value.trim().ifEmpty { "件" },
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
                        batches = emptyList(),
                    ),
                )
                if (code.isNotBlank()) runCatching { api.bindBarcode(code, created.id) }
            }
            result.onSuccess {
                showScanSheet.value = false
                scanCode.value = ""
                scanName.value = ""
                scanCategory.value = ""
                scanUnit.value = "件"
                scanMessage.value = ""
                notice.value = "已添加「$name」，可在列表中继续入库"
                refresh()
            }.onFailure { scanMessage.value = it.message ?: "入库失败" }
            scanBusy.value = false
        }
    }

    /** 提交盘点：把各物品在选定库位下的数量调整为目标值。 */
    fun submitStocktake() {
        val locationId = stocktakeLocationId.value
        if (locationId == null || locationId <= 0L) {
            stocktakeError.value = "请先在库存页添加库位"
            return
        }
        stocktakeBusy.value = true
        stocktakeError.value = ""
        scope.launch {
            val result = runCatching {
                val lines = items.value.map { item ->
                    StocktakeLine(
                        itemId = item.id,
                        locationId = locationId,
                        quantity = stocktakeQty[item.id]?.toDoubleOrNull() ?: item.totalQuantity,
                    )
                }
                api.stocktake(lines)
            }
            result.onSuccess {
                showStocktakeSheet.value = false
                notice.value = "盘点已提交"
                refresh()
            }.onFailure { stocktakeError.value = it.message ?: "盘点提交失败" }
            stocktakeBusy.value = false
        }
    }

    // 页面初始化：先拉数据，再响应生活概览的快捷动作（数据失败也不挡弹层）
    LaunchedEffect(Unit) {
        runCatching { refresh() }
        when (initialAction) {
            "scan" -> showScanSheet.value = true
            "stocktake" -> if (locations.value.isEmpty()) {
                notice.value = "请先添加库位后再盘点"
            } else {
                openStocktake()
            }
        }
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
            if (notice.value.isNotEmpty()) {
                item {
                    Text(
                        text = notice.value,
                        style = t.fontXS,
                        color = p.textMid,
                        modifier = Modifier.padding(t.space2),
                    )
                }
            }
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

    // 生活概览「扫码入库」：手动输入条码 → 商品库预填 → 创建物品并绑定条码
    if (showScanSheet.value) {
        GlassSheet(
            title = "扫码入库",
            onDismissRequest = { showScanSheet.value = false },
        ) {
            Column(
                modifier = Modifier
                    .padding(t.space3)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(t.space2),
            ) {
                Text(
                    text = "输入商品条码，识别后可自动填写物品信息",
                    style = t.fontXS,
                    color = p.textMid,
                )
                GlassField(
                    value = scanCode.value,
                    onValueChange = { scanCode.value = it },
                    placeholder = "条码 8-14 位数字",
                    keyboardType = KeyboardType.Number,
                )
                PrimaryButton(
                    text = if (scanBusy.value) "识别中…" else "识别并预填",
                    onClick = { if (!scanBusy.value) lookupBarcode() },
                    fullWidth = true,
                    enabled = !scanBusy.value,
                )
                if (scanMessage.value.isNotEmpty()) {
                    Text(text = scanMessage.value, style = t.fontXS, color = p.warn)
                }
                GlassField(
                    value = scanName.value,
                    onValueChange = { scanName.value = it },
                    placeholder = "物品名",
                )
                GlassField(
                    value = scanCategory.value,
                    onValueChange = { scanCategory.value = it },
                    placeholder = "分类",
                )
                GlassField(
                    value = scanUnit.value,
                    onValueChange = { scanUnit.value = it },
                    placeholder = "单位",
                )
                PrimaryButton(
                    text = "保存并入库",
                    onClick = { if (!scanBusy.value) saveScannedItem() },
                    fullWidth = true,
                    enabled = !scanBusy.value,
                )
            }
        }
    }

    // 生活概览「盘点」：逐项调整目标数量，一次批量提交
    if (showStocktakeSheet.value) {
        GlassSheet(
            title = "盘点",
            onDismissRequest = { showStocktakeSheet.value = false },
        ) {
            Column(
                modifier = Modifier
                    .padding(t.space3)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(t.space2),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlassField(
                        value = locations.value.find { it.id == stocktakeLocationId.value }?.name ?: "选择库位",
                        onValueChange = {},
                        placeholder = "库位",
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(t.space1))
                    IconButtonSlot(
                        icon = Icons.Outlined.ArrowDropDown,
                        contentDescription = "选择库位",
                        onClick = { stocktakeLocationMenu.value = !stocktakeLocationMenu.value },
                    )
                }
                if (stocktakeLocationMenu.value) {
                    Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
                        locations.value.forEach { location ->
                            Chip(
                                text = location.name,
                                selected = stocktakeLocationId.value == location.id,
                                onClick = {
                                    stocktakeLocationId.value = location.id
                                    stocktakeLocationMenu.value = false
                                },
                                tone = if (stocktakeLocationId.value == location.id) ChipTone.Accent else ChipTone.Neutral,
                            )
                        }
                    }
                }

                if (items.value.isEmpty()) {
                    Text(text = "没有可盘点的物品", style = t.fontXS, color = p.textMid)
                } else {
                    items.value.forEach { item ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = item.name, style = t.fontSM, color = p.textHi)
                                Text(
                                    text = "当前 ${qtyText(item.totalQuantity)} ${item.unit}",
                                    style = t.fontXS,
                                    color = p.textLow,
                                )
                            }
                            Spacer(Modifier.width(t.space2))
                            GlassField(
                                value = stocktakeQty[item.id] ?: qtyText(item.totalQuantity),
                                onValueChange = { stocktakeQty[item.id] = it },
                                placeholder = "数量",
                                keyboardType = KeyboardType.Decimal,
                                modifier = Modifier.width(92.dp),
                            )
                        }
                    }
                }

                if (stocktakeError.value.isNotEmpty()) {
                    Text(text = stocktakeError.value, style = t.fontXS, color = p.err)
                }
                PrimaryButton(
                    text = if (stocktakeBusy.value) "提交中…" else "提交盘点",
                    onClick = { if (!stocktakeBusy.value) submitStocktake() },
                    fullWidth = true,
                    enabled = !stocktakeBusy.value,
                )
            }
        }
    }
}