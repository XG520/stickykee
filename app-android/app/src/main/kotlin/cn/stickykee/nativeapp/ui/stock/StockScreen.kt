package cn.stickykee.nativeapp.ui.stock

import android.content.Intent
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddShoppingCart
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import cn.stickykee.nativeapp.common.api.InventoryApi
import cn.stickykee.nativeapp.common.api.StocktakeLine
import cn.stickykee.nativeapp.common.model.FinCategory
import cn.stickykee.nativeapp.common.model.InventoryBatch
import cn.stickykee.nativeapp.common.model.InventoryItem
import cn.stickykee.nativeapp.common.model.InventoryLocation
import cn.stickykee.nativeapp.common.util.StockExpiry
import cn.stickykee.nativeapp.common.util.StockReminderSchedule
import cn.stickykee.nativeapp.scan.BarcodeScannerActivity
import cn.stickykee.nativeapp.scan.ScanBus
import cn.stickykee.nativeapp.service.NativePrefs
import cn.stickykee.nativeapp.service.NotificationService
import cn.stickykee.nativeapp.service.StockReminderScheduler
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.EmptyState
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.GlassConfirm
import cn.stickykee.nativeapp.ui.components.GlassField
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.GlassToggle
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.PillButton
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.components.SearchField
import cn.stickykee.nativeapp.ui.components.SectionHeader
import cn.stickykee.nativeapp.ui.components.StatTile
import cn.stickykee.nativeapp.ui.life.InventoryOverview
import cn.stickykee.nativeapp.ui.life.parseInventoryStats
import cn.stickykee.nativeapp.ui.design.SkIconButton
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.util.Locale

/**
 * 库存页（原生实现，功能对齐 Web 端 StockView.vue）：
 * 搜索 / 库位筛选与位置管理 / 概览统计 / 临期与补货互斥过滤 / 每日提醒 /
 * 物品卡片 → 详情（批次逐条 消耗·开封·丢弃·移库）/ 图片 / CSV 导出 / 拍照识别 / 盘点。
 */
@Composable
fun StockScreen(
    api: InventoryApi,
    onBack: () -> Unit,
    initialAction: String = "",
) {
    val scope = rememberCoroutineScope()
    val p = LocalPalette.current
    val t = DesignTokens
    val context = LocalContext.current
    val todayDay = remember { LocalDate.now().toEpochDay() }

    // ── 列表与筛选（对齐 Web：搜索框 + 位置 chips + 概览 + 互斥过滤）──
    val items = remember { mutableStateOf<List<InventoryItem>>(emptyList()) }
    val locations = remember { mutableStateOf<List<InventoryLocation>>(emptyList()) }
    val categories = remember { mutableStateOf<List<FinCategory>>(emptyList()) }
    val stats = remember { mutableStateOf(InventoryOverview()) }
    val selectedLocation = remember { mutableStateOf(0L) }
    val query = remember { mutableStateOf("") }
    val searchOpen = remember { mutableStateOf(false) }
    val expiringOnly = remember { mutableStateOf(false) }
    val lowStockOnly = remember { mutableStateOf(false) }

    val detailItem = remember { mutableStateOf<InventoryItem?>(null) }
    val notice = remember { mutableStateOf("") }
    val listBusy = remember { mutableStateOf(false) }
    val exportBusy = remember { mutableStateOf(false) }

    // 位置管理
    val showLocationSheet = remember { mutableStateOf(false) }
    val newLocName = remember { mutableStateOf("") }
    val newLocKind = remember { mutableStateOf("fridge") }
    val deleteLocation = remember { mutableStateOf<InventoryLocation?>(null) }

    // 每日提醒（正文来自最近一次刷新保存的摘要，Receiver 不依赖网络）
    val reminderOn = remember { mutableStateOf(NativePrefs.isStockReminderEnabled(context)) }
    val reminderTime = remember { mutableStateOf(NativePrefs.stockReminderTime(context)) }
    val exactAlarm = remember { mutableStateOf(StockReminderScheduler.exactAllowed(context)) }

    // 物品表单（新增 / 编辑共用，字段对齐 Web ItemEditorDialog）
    val showItemSheet = remember { mutableStateOf(false) }
    val editingItemId = remember { mutableStateOf(0L) }
    val itemName = remember { mutableStateOf("") }
    val itemCategory = remember { mutableStateOf("") }
    val itemCategoryId = remember { mutableStateOf(0L) }
    val itemUnit = remember { mutableStateOf("件") }
    val itemBarcode = remember { mutableStateOf("") }
    val itemShelfLifeDays = remember { mutableStateOf("") }
    val itemAfterOpenDays = remember { mutableStateOf("") }
    val itemMinQuantity = remember { mutableStateOf("") }
    val itemPackSize = remember { mutableStateOf("") }
    val itemPackUnit = remember { mutableStateOf("") }
    val itemTags = remember { mutableStateOf("") }
    val itemNotes = remember { mutableStateOf("") }
    val itemImagePath = remember { mutableStateOf("") }
    val pendingImage = remember { mutableStateOf<ByteArray?>(null) }
    val removeImage = remember { mutableStateOf(false) }
    // 首次入库（可选，Web 的 first_batch）
    val firstBatchLocationId = remember { mutableStateOf<Long?>(null) }
    val firstBatchQuantity = remember { mutableStateOf("") }
    val firstBatchProduction = remember { mutableStateOf("") }
    val firstBatchExpiry = remember { mutableStateOf("") }
    val scanMessage = remember { mutableStateOf("") }
    val scanBusy = remember { mutableStateOf(false) }

    // 入库弹层（服务端支持给已有物品追加快照批次）
    val batchItem = remember { mutableStateOf<InventoryItem?>(null) }
    val batchQuantityText = remember { mutableStateOf("1.0") }
    val batchProductionText = remember { mutableStateOf("") }
    val batchExpiryText = remember { mutableStateOf("") }
    val batchPriceText = remember { mutableStateOf("") }
    val batchLocationId = remember { mutableStateOf<Long?>(null) }
    val showLocationMenu = remember { mutableStateOf(false) }

    val deleteItem = remember { mutableStateOf<InventoryItem?>(null) }

    // 盘点
    val showStocktakeSheet = remember { mutableStateOf(false) }
    val stocktakeQty = remember { mutableStateMapOf<Long, String>() }
    val stocktakeLocationId = remember { mutableStateOf<Long?>(null) }
    val stocktakeLocationMenu = remember { mutableStateOf(false) }
    val stocktakeError = remember { mutableStateOf("") }
    val stocktakeBusy = remember { mutableStateOf(false) }

    fun qtyText(value: Double): String =
        if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

    fun numOrZero(text: String): Double = text.trim().toDoubleOrNull() ?: 0.0

    fun intOrZero(text: String): Int = text.trim().toIntOrNull() ?: 0

    /** 数字格式化（对齐 Web fmt：千分位 + 最多 2 位小数）。 */
    fun numText(value: Double): String {
        val text = String.format(Locale.US, "%.2f", value)
        val neg = text.startsWith("-")
        val body = if (neg) text.substring(1) else text
        val dot = body.indexOf('.')
        val intPart = body.substring(0, dot)
        val frac = body.substring(dot + 1).trimEnd('0')
        val grouped = buildString {
            intPart.forEachIndexed { i, c ->
                if (i > 0 && (intPart.length - i) % 3 == 0) append(',')
                append(c)
            }
        }
        val out = if (frac.isEmpty()) grouped else "$grouped.$frac"
        return if (neg) "-$out" else out
    }

    fun kindLabel(kind: String): String = when (kind) {
        "fridge" -> "冷藏"
        "freezer" -> "冷冻"
        "pantry" -> "常温"
        "medicine" -> "药箱"
        else -> "其他"
    }

    /** 物品所在库位：批次去重后拼接（对齐 Web locationText）。 */
    fun locationText(item: InventoryItem): String {
        val names = item.batches.map { it.locationName }.filter { it.isNotBlank() }.distinct()
        return if (names.isEmpty()) "未入库" else names.joinToString(" / ")
    }

    fun levelColor(level: StockExpiry.Level): Color = when (level) {
        StockExpiry.Level.Error -> p.err
        StockExpiry.Level.Accent -> p.accentInk
        StockExpiry.Level.None, StockExpiry.Level.Muted -> p.textLow
    }

    /** 临期与补货互斥（对齐 Web toggleExpiring / toggleLowStock）。 */
    fun toggleExpiring(enabled: Boolean) {
        expiringOnly.value = enabled
        if (enabled) lowStockOnly.value = false
    }

    fun toggleLowStock(enabled: Boolean) {
        lowStockOnly.value = enabled
        if (enabled) expiringOnly.value = false
    }

    /** 提醒正文：临期 / 过期 / 需补货（对齐 Web reminderSummary）。 */
    fun reminderSummary(): String =
        "临期 ${stats.value.expiring} · 过期 ${stats.value.expired} · 需补货 ${stats.value.lowStock}"

    // ── 数据加载 ────────────────────────────────────────────────
    val loadLocations: suspend () -> Unit = { locations.value = api.getLocations() }
    val loadCategories: suspend () -> Unit = { categories.value = api.getCategories() }

    val loadStats: suspend () -> Unit = {
        stats.value = parseInventoryStats(api.stats(3))
        if (reminderOn.value) {
            NativePrefs.setStockReminderSummary(context, reminderSummary())
            exactAlarm.value = StockReminderScheduler.apply(context)
        }
    }

    val loadItems: suspend () -> Unit = {
        val keyword = query.value.trim()
        items.value = api.getItems(
            locationId = selectedLocation.value.takeIf { it > 0L },
            keyword = if (keyword.isEmpty()) null else keyword,
            expiringDays = if (expiringOnly.value) 3 else null,
            lowStock = lowStockOnly.value,
        )
    }

    /** 批次操作后刷新列表、统计与当前详情（对齐 Web afterBatch）。 */
    fun afterBatch() {
        listBusy.value = true
        scope.launch {
            runCatching {
                loadItems()
                loadStats()
                val id = detailItem.value?.id ?: 0L
                if (id > 0L) detailItem.value = api.getItem(id)
            }.onFailure { notice.value = it.message ?: "刷新失败" }
            listBusy.value = false
        }
    }

    fun openDetail(item: InventoryItem) {
        detailItem.value = item
        scope.launch {
            runCatching { detailItem.value = api.getItem(item.id) }.onFailure { notice.value = it.message ?: "加载详情失败" }
        }
    }

    /** 表单字段 → 请求体（新增与编辑共用同一份字段，对齐 Web ItemEditorDialog）。 */
    fun formInput(id: Long, imagePathValue: String): InventoryItem = InventoryItem(
        id = id,
        name = itemName.value.trim(),
        barcode = itemBarcode.value.trim(),
        category = itemCategory.value.trim(),
        categoryId = itemCategoryId.value,
        unit = itemUnit.value.trim().ifEmpty { "件" },
        imagePath = imagePathValue,
        defaultShelfLifeDays = intOrZero(itemShelfLifeDays.value),
        afterOpenDays = intOrZero(itemAfterOpenDays.value),
        minQuantity = numOrZero(itemMinQuantity.value),
        packSize = numOrZero(itemPackSize.value),
        packUnit = itemPackUnit.value.trim(),
        tags = itemTags.value.trim(),
        notes = itemNotes.value.trim(),
        createdBy = "",
        createdAt = Instant.now().toString(),
        updatedAt = Instant.now().toString(),
        totalQuantity = 0.0,
        nearestExpiry = "",
        lowStock = false,
        batches = emptyList(),
    )

    /** 批次入参：日期与价格留空时由服务端按默认值处理。 */
    fun newBatch(
        itemId: Long,
        locationId: Long,
        quantity: Double,
        production: String,
        expiry: String,
        price: Double,
    ): InventoryBatch = InventoryBatch(
        id = 0L,
        itemId = itemId,
        locationId = locationId,
        locationName = "",
        quantity = quantity,
        productionDate = production,
        expiryDate = expiry,
        opened = false,
        openedAt = "",
        entryDate = Instant.now().toString(),
        entryPrice = price,
        status = "ok",
        createdAt = Instant.now().toString(),
    )

    fun resetItemForm() {
        editingItemId.value = 0L
        itemName.value = ""
        itemCategory.value = ""
        itemCategoryId.value = 0L
        itemUnit.value = "件"
        itemBarcode.value = ""
        itemShelfLifeDays.value = ""
        itemAfterOpenDays.value = ""
        itemMinQuantity.value = ""
        itemPackSize.value = ""
        itemPackUnit.value = ""
        itemTags.value = ""
        itemNotes.value = ""
        itemImagePath.value = ""
        pendingImage.value = null
        removeImage.value = false
        firstBatchLocationId.value = locations.value.firstOrNull()?.id
        firstBatchQuantity.value = ""
        firstBatchProduction.value = ""
        firstBatchExpiry.value = ""
        scanMessage.value = ""
    }

    fun openBatchSheet(item: InventoryItem) {
        batchItem.value = item
        batchQuantityText.value = "1.0"
        batchProductionText.value = ""
        batchExpiryText.value = ""
        batchPriceText.value = ""
        batchLocationId.value = item.batches.firstOrNull()?.locationId ?: locations.value.firstOrNull()?.id
        showLocationMenu.value = false
    }

    /** 追加快照批次：服务端写入流水后会自动记一笔采购支出。 */
    fun saveBatch(item: InventoryItem) {
        val locationId = batchLocationId.value ?: 0L
        val quantity = numOrZero(batchQuantityText.value)
        if (locationId <= 0L) {
            notice.value = "请选择库位"
            return
        }
        if (quantity <= 0.0) {
            notice.value = "请输入入库数量"
            return
        }
        scope.launch {
            runCatching { api.addBatch(item.id, newBatch(item.id, locationId, quantity, batchProductionText.value.trim(), batchExpiryText.value.trim(), numOrZero(batchPriceText.value))) }
                .onSuccess {
                    batchItem.value = null
                    notice.value = "已入库 $quantity"
                    afterBatch()
                }
                .onFailure { notice.value = it.message ?: "入库失败" }
        }
    }

    /** 保存物品：创建或更新主数据、绑定条码，可选首次入库与压缩后的图片上传。 */
    fun saveItem() {
        val name = itemName.value.trim()
        if (name.isEmpty()) {
            scanMessage.value = "请填写物品名"
            return
        }
        val editingId = editingItemId.value
        val code = itemBarcode.value.trim()
        val quantity = numOrZero(firstBatchQuantity.value)
        val locationId = firstBatchLocationId.value ?: 0L
        val image = pendingImage.value
        scanBusy.value = true
        scope.launch {
            val result = runCatching {
                val saved = if (editingId > 0L) {
                    api.updateItem(editingId, formInput(editingId, if (removeImage.value) "" else itemImagePath.value))
                } else {
                    api.createItem(formInput(0L, ""))
                }
                if (code.isNotBlank()) runCatching { api.bindBarcode(code, saved.id) }
                if (editingId == 0L && quantity > 0.0 && locationId > 0L) {
                    api.addBatch(saved.id, newBatch(saved.id, locationId, quantity, firstBatchProduction.value.trim(), firstBatchExpiry.value.trim(), 0.0))
                }
                if (image != null && image.isNotEmpty()) runCatching { api.uploadItemImage(saved.id, image) }
                saved.name
            }
            result.onSuccess { savedName ->
                showItemSheet.value = false
                resetItemForm()
                notice.value = if (editingId > 0L) {
                    "已更新「$savedName」"
                } else if (quantity > 0.0 && locationId > 0L) {
                    "已添加「$savedName」并入库 $quantity"
                } else {
                    "已添加「$savedName」，可在列表中继续入库"
                }
                runCatching { loadItems(); loadStats() }
            }.onFailure { scanMessage.value = it.message ?: "保存失败" }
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
                runCatching { loadItems(); loadStats() }
            }.onFailure { stocktakeError.value = it.message ?: "盘点提交失败" }
            stocktakeBusy.value = false
        }
    }

    // ── 批次动作（对齐 Web：消耗 / 全消耗 / 开封 / 丢弃 / 移库）──
    fun doConsume(batch: InventoryBatch, qty: Double) {
        scope.launch {
            runCatching { api.consumeBatch(batch.id, qty) }
                .onSuccess { afterBatch() }
                .onFailure { notice.value = it.message ?: "消耗失败" }
        }
    }

    fun doOpenBatch(batch: InventoryBatch) {
        scope.launch {
            runCatching { api.openBatch(batch.id) }
                .onSuccess { afterBatch() }
                .onFailure { notice.value = it.message ?: "开封失败" }
        }
    }

    fun doDiscard(batch: InventoryBatch) {
        scope.launch {
            runCatching { api.discardBatch(batch.id) }
                .onSuccess { afterBatch() }
                .onFailure { notice.value = it.message ?: "丢弃失败" }
        }
    }

    fun doMove(batch: InventoryBatch, locationId: Long) {
        scope.launch {
            runCatching { api.moveBatch(batch.id, locationId) }
                .onSuccess { afterBatch() }
                .onFailure { notice.value = it.message ?: "移库失败" }
        }
    }

    fun doToShopping(item: InventoryItem) {
        scope.launch {
            runCatching { api.itemToShopping(item.id, 1.0) }
                .onSuccess { notice.value = "已加入购物清单" }
                .onFailure { notice.value = it.message ?: "加入购物清单失败" }
        }
    }

    /** CSV 导出：写入应用外部私有目录并提示文件名（Web 是浏览器下载）。 */
    fun exportCsv() {
        exportBusy.value = true
        scope.launch {
            runCatching { api.exportCsv() }.onSuccess { file ->
                val dir = context.getExternalFilesDir(null) ?: context.filesDir
                val name = file.filename.ifBlank { "inventory.csv" }
                val out = File(dir, name)
                runCatching { out.writeText(file.content) }
                    .onSuccess { notice.value = "已导出 $name（${out.absolutePath}）" }
                    .onFailure { notice.value = "导出成功但写入文件失败：${it.message}" }
            }.onFailure { notice.value = "导出失败：${it.message}" }
            exportBusy.value = false
        }
    }

    // ── 每日提醒 ────────────────────────────────────────────────
    fun setReminder(enabled: Boolean) {
        reminderOn.value = enabled
        NativePrefs.setStockReminderEnabled(context, enabled)
        if (enabled) {
            NativePrefs.setStockReminderSummary(context, reminderSummary())
            exactAlarm.value = StockReminderScheduler.apply(context)
        } else {
            StockReminderScheduler.apply(context)
        }
    }

    fun setReminderTime(time: String) {
        reminderTime.value = time
        NativePrefs.setStockReminderTime(context, time)
        if (reminderOn.value && StockReminderSchedule.parseTimeMinutes(time) != null) {
            exactAlarm.value = StockReminderScheduler.apply(context)
        }
    }

    // ── 位置管理 ────────────────────────────────────────────────
    fun addLocation() {
        val name = newLocName.value.trim()
        if (name.isEmpty()) return
        scope.launch {
            runCatching {
                val created = api.createLocation(
                    InventoryLocation(
                        id = 0L,
                        name = name,
                        kind = newLocKind.value,
                        icon = "",
                        haEntityId = "",
                        parentId = 0L,
                        sort = 0,
                    ),
                )
                locations.value = locations.value + created
                if (selectedLocation.value == 0L) selectedLocation.value = created.id
                newLocName.value = ""
                notice.value = "已添加位置「${created.name}」"
            }.onFailure { notice.value = it.message ?: "添加位置失败" }
        }
    }

    fun removeLocation(location: InventoryLocation) {
        deleteLocation.value = null
        scope.launch {
            runCatching { api.deleteLocation(location.id) }
                .onSuccess {
                    locations.value = locations.value.filter { it.id != location.id }
                    if (selectedLocation.value == location.id) selectedLocation.value = 0L
                    notice.value = "已删除位置「${location.name}」"
                }
                .onFailure { notice.value = it.message ?: "删除位置失败" }
        }
    }

    // ── 表单与条码 ──────────────────────────────────────────────
    /** 用编辑中的物品预填表单（对齐 Web openEditor(item)）。 */
    fun openEditor(item: InventoryItem) {
        resetItemForm()
        detailItem.value = null
        editingItemId.value = item.id
        itemName.value = item.name
        itemCategory.value = item.category
        itemCategoryId.value = item.categoryId
        itemUnit.value = item.unit
        itemBarcode.value = item.barcode
        itemShelfLifeDays.value = item.defaultShelfLifeDays.toString()
        itemAfterOpenDays.value = item.afterOpenDays.toString()
        itemMinQuantity.value = qtyText(item.minQuantity)
        itemPackSize.value = qtyText(item.packSize)
        itemPackUnit.value = item.packUnit
        itemTags.value = item.tags
        itemNotes.value = item.notes
        itemImagePath.value = item.imagePath
        showItemSheet.value = true
    }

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
        val code = itemBarcode.value.trim()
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
                // 已绑定物品：直接打开详情，与 Web 行为一致
                val target = items.value.firstOrNull { it.id == boundId }
                if (target != null) {
                    openDetail(target)
                    showItemSheet.value = false
                    scanMessage.value = ""
                } else {
                    scanMessage.value = "该条码已绑定库存物品，请到列表中查看"
                }
            } else {
                val product = runCatching { api.getBarcodeProduct(code) }.getOrNull()
                val obj = (product as? JsonObject)?.let { raw ->
                    (raw["data"] as? JsonObject) ?: raw
                }
                fun field(key: String): String =
                    (obj?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
                val name = field("name")
                if (name.isNotBlank()) {
                    itemName.value = name
                    itemCategory.value = field("category")
                    itemCategoryId.value =
                        (obj?.get("category_id") as? JsonPrimitive)?.longOrNull ?: 0L
                    itemUnit.value = field("unit").ifEmpty { "件" }
                    scanMessage.value = "已匹配商品库，可编辑后保存入库"
                } else {
                    scanMessage.value = "商品库未收录该条码，请手动填写物品信息"
                }
            }
            scanBusy.value = false
        }
    }

    /** 拉起原生相机扫码（复用 ScanBus 契约），识别到的条码回填后走商品库预填。 */
    fun launchScan() {
        val intent = Intent(context, BarcodeScannerActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            scanMessage.value = "无法启动扫码"
        }
    }

    /** 拍照 → 本地压缩 → AI 识别，用候选结果预填表单（对齐 Web handleRecognize）。 */
    fun recognizePhoto(bytes: ByteArray) {
        scanBusy.value = true
        scanMessage.value = "正在识别…"
        scope.launch {
            val dataUrl = "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
            val result = runCatching { api.recognize(dataUrl) }
            result.onSuccess { raw ->
                val obj = (raw as? JsonObject)
                val candidate = (obj?.get("candidate") as? JsonObject) ?: obj
                fun field(key: String): String =
                    (candidate?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
                val name = field("name")
                if (name.isBlank()) {
                    scanMessage.value = "未能识别图片内容"
                } else {
                    if (editingItemId.value == 0L) resetItemForm()
                    itemName.value = name
                    itemCategory.value = field("category")
                    itemUnit.value = field("unit").ifEmpty { "件" }
                    if (itemBarcode.value.isBlank()) {
                        itemBarcode.value = field("barcode")
                    }
                    scanMessage.value = "AI 识别已预填${field("confidence").let { if (it.isNotBlank()) "（置信 $it）" else "" }}，可编辑后保存"
                }
                scanBusy.value = false
            }
            result.onFailure {
                scanMessage.value = "识别失败：${it.message}"
                scanBusy.value = false
            }
        }
    }

    fun readImageBytes(uri: Uri): ByteArray? =
        runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val bytes = readImageBytes(uri)
        if (bytes == null) {
            scanMessage.value = "图片读取失败"
            return@rememberLauncherForActivityResult
        }
        pendingImage.value = compressStockImage(bytes)
        removeImage.value = false
        scanMessage.value = "已选择图片，保存时上传"
    }

    val pendingPhotoUri = remember { mutableStateOf<Uri?>(null) }

    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val uri = pendingPhotoUri.value
        pendingPhotoUri.value = null
        if (!saved || uri == null) return@rememberLauncherForActivityResult
        val bytes = readImageBytes(uri)
        if (bytes == null) {
            scanMessage.value = "拍照读取失败"
            return@rememberLauncherForActivityResult
        }
        recognizePhoto(compressStockImage(bytes))
    }

    /** Web 用 capture=environment 直接唤起相机；原生用 TakePicture + FileProvider。 */
    fun launchCamera() {
        if (!showItemSheet.value) {
            resetItemForm()
            showItemSheet.value = true
        }
        val dir = File(context.cacheDir, "stock_images").apply { mkdirs() }
        val file = File(dir, "capture_${System.currentTimeMillis()}.jpg")
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull()
        if (uri == null) {
            scanMessage.value = "无法创建拍照临时文件"
            return
        }
        pendingPhotoUri.value = uri
        runCatching { takePhoto.launch(uri) }.onFailure { scanMessage.value = "无法启动相机" }
    }

    DisposableEffect(Unit) {
        ScanBus.callback = { _, ok, value, _, message ->
            if (ok && value.isNotBlank()) {
                itemBarcode.value = value
                lookupBarcode()
            } else {
                scanMessage.value = message.ifEmpty { "未识别到条码" }
            }
        }
        onDispose { ScanBus.callback = null }
    }

    // 初始化：位置与分类；筛选变化后防抖拉取物品 + 统计（对齐 Web debounce + loadStats）
    LaunchedEffect(Unit) {
        runCatching { loadLocations() }
        runCatching { loadCategories() }
        when (initialAction) {
            // 对齐 Web：从生活概览进入扫码时直接唤起相机
            "scan" -> {
                resetItemForm()
                showItemSheet.value = true
                launchScan()
            }
            "stocktake" -> if (locations.value.isEmpty()) {
                notice.value = "请先添加库位后再盘点"
            } else {
                openStocktake()
            }
        }
    }

    LaunchedEffect(query, selectedLocation, expiringOnly, lowStockOnly) {
        delay(250)
        listBusy.value = true
        runCatching {
            loadItems()
            loadStats()
        }.onFailure { notice.value = it.message ?: "加载失败" }
        listBusy.value = false
    }

    val canNotify = NotificationService.hasPostNotificationPermission(context)
    val inventoryCategories = categories.value.filter { it.moduleInventory }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = "库存",
                navigationContent = {
                    SkIconButton(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        onClick = onBack,
                    )
                },
                actionsContent = {
                    SkIconButton(
                        icon = Icons.Rounded.Search,
                        contentDescription = "搜索",
                        onClick = {
                            searchOpen.value = !searchOpen.value
                            if (!searchOpen.value) query.value = ""
                        },
                    )
                    SkIconButton(
                        icon = Icons.Rounded.Add,
                        contentDescription = "新增物品",
                        onClick = {
                            resetItemForm()
                            showItemSheet.value = true
                        },
                        tint = LocalPalette.current.onAccent,
                        filled = true,
                    )
                },
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(t.space2),
            verticalArrangement = Arrangement.spacedBy(t.space1),
        ) {
            if (searchOpen.value) {
                item {
                    SearchField(
                        value = query.value,
                        onValueChange = { query.value = it },
                        placeholder = "搜索名称 / 条码",
                    )
                }
            }

            // 位置 chips（点击切换筛选，末位是位置管理入口）
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(t.space1),
                ) {
                    Chip(text = "全部", selected = selectedLocation.value == 0L, onClick = { selectedLocation.value = 0L })
                    locations.value.forEach { location ->
                        Chip(
                            text = location.name,
                            selected = selectedLocation.value == location.id,
                            onClick = { selectedLocation.value = location.id },
                        )
                    }
                    IconButtonSlot(
                        icon = Icons.Outlined.Tune,
                        contentDescription = "位置管理",
                        onClick = { showLocationSheet.value = true },
                    )
                }
            }

            // 概览：在库 / 价值 / 临期（临期含过期，与 Web 卡片一致）
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(t.space1),
                ) {
                    StatTile(
                        label = "在库",
                        value = numText(stats.value.total),
                        modifier = Modifier.weight(1f),
                        onClick = { selectedLocation.value = 0L },
                    )
                    StatTile(
                        label = "价值",
                        value = numText(stats.value.totalValue),
                        modifier = Modifier.weight(1f),
                    )
                    StatTile(
                        label = "临期",
                        value = numText(stats.value.expiring.toDouble() + stats.value.expired.toDouble()),
                        modifier = Modifier.weight(1f),
                        valueColor = p.err,
                        sub = if (stats.value.expired > 0) "含过期 ${stats.value.expired}" else null,
                        onClick = { toggleExpiring(true) },
                    )
                }
            }

            // 过滤 chips：需补货 / 仅看临期（互斥）+ 件数
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(t.space1),
                ) {
                    Chip(
                        text = "需补货 ${stats.value.lowStock}",
                        selected = lowStockOnly.value,
                        onClick = { toggleLowStock(!lowStockOnly.value) },
                        tone = ChipTone.Warn,
                    )
                    Chip(
                        text = "仅看临期",
                        selected = expiringOnly.value,
                        onClick = { toggleExpiring(!expiringOnly.value) },
                        tone = ChipTone.Err,
                    )
                    Text(
                        text = "${items.value.size} 件",
                        style = t.fontXS,
                        color = p.textLow,
                    )
                }
            }

            // 快捷操作
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(t.space1),
                ) {
                    PillButton(text = "盘点", onClick = { openStocktake() }, icon = Icons.Outlined.FactCheck)
                    PillButton(
                        text = "扫码",
                        onClick = { launchScan() },
                        icon = Icons.Outlined.QrCodeScanner,
                    )
                    PillButton(text = "拍照", onClick = { launchCamera() }, icon = Icons.Outlined.PhotoCamera)
                    PillButton(
                        text = if (exportBusy.value) "导出中…" else "导出",
                        onClick = { if (!exportBusy.value) exportCsv() },
                        icon = Icons.Outlined.Download,
                        enabled = !exportBusy.value,
                    )
                }
            }

            // 每日提醒
            item {
                SkSurface(modifier = Modifier.fillMaxWidth(), content = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "每日提醒",
                            style = t.fontSM,
                            color = p.textHi,
                            modifier = Modifier.weight(1f),
                        )
                        GlassField(
                            value = reminderTime.value,
                            onValueChange = { setReminderTime(it) },
                            placeholder = "HH:mm",
                            modifier = Modifier.width(84.dp),
                        )
                        Spacer(Modifier.width(t.space1))
                        GlassToggle(checked = reminderOn.value, onCheckedChange = { setReminder(it) })
                    }
                    Spacer(modifier = Modifier.height(t.space0))
                    Text(
                        text = reminderSummary(),
                        style = t.fontXS,
                        color = p.textLow,
                    )
                    if (reminderOn.value && !exactAlarm.value) {
                        Text(
                            text = "精确闹钟未授权，提醒可能延迟",
                            style = t.fontXS,
                            color = p.warn,
                        )
                    }
                    if (reminderOn.value && !canNotify) {
                        Text(
                            text = "通知权限未开启，收不到提醒",
                            style = t.fontXS,
                            color = p.err,
                        )
                    }
                })
            }

            if (notice.value.isNotEmpty()) {
                item {
                    Text(
                        text = notice.value,
                        style = t.fontXS,
                        color = p.textMid,
                        modifier = Modifier.padding(t.space1),
                    )
                }
            }

            if (items.value.isEmpty()) {
                item {
                    EmptyState(
                        title = if (listBusy.value) "加载中…" else "暂无库存",
                        hint = if (listBusy.value) null else "点击右上角 + 添加第一个物品",
                        actionLabel = null,
                        onAction = null,
                    )
                }
            } else {
                items(items.value, key = { it.id }) { item ->
                    val days = StockExpiry.daysUntil(item.nearestExpiry, todayDay)
                    val level = StockExpiry.level(days)
                    SkSurface(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { openDetail(item) },
                        content = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(t.space2),
                            ) {
                                StockThumbnail(api, item.imagePath, 44.dp)
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(t.space1),
                                    ) {
                                        Text(
                                            text = item.name,
                                            modifier = Modifier.weight(1f),
                                            style = t.fontMD.copy(color = p.textHi),
                                        )
                                        if (item.lowStock) {
                                            Chip(
                                                text = "需补货",
                                                selected = false,
                                                onClick = {},
                                                tone = ChipTone.Warn,
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(t.space0))
                                    Text(
                                        text = "${item.category} · ${locationText(item)}",
                                        style = t.fontXS,
                                        color = p.textLow,
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = "${qtyText(item.totalQuantity)} ${item.unit}",
                                        style = t.fontMD.copy(color = p.textMid, fontFamily = t.moneyFont),
                                    )
                                    Text(
                                        text = StockExpiry.shortText(days),
                                        style = t.fontXS,
                                        color = levelColor(level),
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }

        // ── 物品详情：批次逐条操作 + 编辑 / 加入购物清单 / 删除 ──
        detailItem.value?.let { item ->
            GlassSheet(
                title = item.name,
                onDismissRequest = { detailItem.value = null },
                scrollableContent = true,
            ) {
                Column(
                    modifier = Modifier.padding(t.space3),
                    verticalArrangement = Arrangement.spacedBy(t.space2),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(t.space2),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${qtyText(item.totalQuantity)} ${item.unit}",
                                style = t.fontMD.copy(color = p.textHi, fontFamily = t.moneyFont),
                            )
                            Text(
                                text = "${item.category} · ${locationText(item)}",
                                style = t.fontXS,
                                color = p.textLow,
                            )
                        }
                        IconButtonSlot(
                            icon = Icons.Outlined.Edit,
                            contentDescription = "编辑",
                            onClick = { openEditor(item) },
                        )
                        IconButtonSlot(
                            icon = Icons.Outlined.AddShoppingCart,
                            contentDescription = "加入购物清单",
                            onClick = { doToShopping(item) },
                        )
                        IconButtonSlot(
                            icon = Icons.Outlined.Delete,
                            contentDescription = "删除",
                            onClick = { deleteItem.value = item },
                            tint = p.err,
                        )
                    }

                    StockThumbnail(api, item.imagePath, 120.dp, 256, Modifier.fillMaxWidth())

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(t.space1),
                    ) {
                        Text(
                            text = if (item.barcode.isBlank()) "无条码" else "条码 ${item.barcode}",
                            style = t.fontXS,
                            color = p.textLow,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = StockExpiry.fullText(item.nearestExpiry, StockExpiry.daysUntil(item.nearestExpiry, todayDay)),
                            style = t.fontXS,
                            color = levelColor(StockExpiry.level(StockExpiry.daysUntil(item.nearestExpiry, todayDay))),
                        )
                    }

                    SectionHeader(title = "批次")

                    if (item.batches.isEmpty()) {
                        Text(text = "暂无批次，可通过「入库」添加", style = t.fontXS, color = p.textMid)
                    } else {
                        item.batches.forEach { batch ->
                            SkSurface(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(t.space2),
                                elevation = 0.dp,
                                content = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = "${batch.quantity} · ${batch.locationName.ifBlank { "未入库" }}",
                                            style = t.fontSM,
                                            color = p.textHi,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = if (batch.opened) "已开封" else "未开封",
                                            style = t.fontXS,
                                            color = p.textLow,
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(t.space0))
                                    Text(
                                        text = StockExpiry.fullText(batch.expiryDate, StockExpiry.daysUntil(batch.expiryDate, todayDay)),
                                        style = t.fontXS,
                                        color = levelColor(StockExpiry.level(StockExpiry.daysUntil(batch.expiryDate, todayDay))),
                                    )
                                    Spacer(modifier = Modifier.height(t.space1))
                                    Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                                        PillButton(
                                            text = "消耗 1",
                                            onClick = { doConsume(batch, 1.0) },
                                            enabled = batch.quantity > 0.0,
                                        )
                                        PillButton(
                                            text = "全消耗",
                                            onClick = { doConsume(batch, batch.quantity) },
                                            enabled = batch.quantity > 0.0,
                                        )
                                        PillButton(text = "开封", onClick = { doOpenBatch(batch) }, enabled = !batch.opened)
                                        PillButton(text = "丢弃", onClick = { doDiscard(batch) }, enabled = batch.quantity > 0.0)
                                    }
                                    if (locations.value.size > 1) {
                                        Spacer(modifier = Modifier.height(t.space1))
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(t.space1),
                                        ) {
                                            locations.value.filter { it.id != batch.locationId }.forEach { location ->
                                                Chip(
                                                    text = location.name,
                                                    selected = false,
                                                    onClick = { doMove(batch, location.id) },
                                                )
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    }

                    PrimaryButton(
                        text = "入库",
                        onClick = {
                            openBatchSheet(item)
                        },
                        fullWidth = true,
                    )
                }
            }
        }

        // ── 物品表单（新增 / 编辑，含图片）──────────────────────
        if (showItemSheet.value) {
            GlassSheet(
                title = if (editingItemId.value > 0L) "编辑物品" else "新增物品",
                onDismissRequest = { showItemSheet.value = false },
                scrollableContent = true,
            ) {
                Column(
                    modifier = Modifier.padding(t.space3),
                    verticalArrangement = Arrangement.spacedBy(t.space2),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GlassField(
                            value = itemBarcode.value,
                            onValueChange = { itemBarcode.value = it },
                            placeholder = "条码 8-14 位数字",
                            keyboardType = KeyboardType.Number,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(t.space1))
                        IconButtonSlot(
                            icon = Icons.Outlined.QrCodeScanner,
                            contentDescription = "唤起相机扫码",
                            onClick = { launchScan() },
                        )
                    }
                    PrimaryButton(
                        text = if (scanBusy.value) "识别中…" else "识别并预填",
                        onClick = { if (!scanBusy.value) lookupBarcode() },
                        enabled = !scanBusy.value,
                    )
                    if (scanMessage.value.isNotEmpty()) {
                        Text(text = scanMessage.value, style = t.fontXS, color = p.warn)
                    }

                    // 图片：选择后本地压缩（最长边 1024 / JPEG 0.85），保存时上传
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        val pendingBitmap = pendingImage.value?.let { decodeScaled(it, 128) }
                        if (pendingBitmap != null) {
                            Image(
                                bitmap = pendingBitmap,
                                contentDescription = "待上传图片",
                                modifier = Modifier.size(64.dp),
                            )
                        } else if (itemImagePath.value.isNotBlank() && !removeImage.value) {
                            StockThumbnail(api, itemImagePath.value, 64.dp)
                        } else {
                            StockImagePlaceholder(64.dp)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "图片", style = t.fontXS, color = p.textLow)
                            Text(
                                text = if (pendingImage.value != null) "已压缩待上传" else "可选，保存时上传",
                                style = t.fontXS,
                                color = p.textMid,
                            )
                        }
                        PillButton(text = "选择", onClick = { pickImage.launch("image/*") })
                        if (itemImagePath.value.isNotBlank()) {
                            PillButton(
                                text = "移除",
                                onClick = {
                                    pendingImage.value = null
                                    removeImage.value = true
                                    itemImagePath.value = ""
                                },
                            )
                        }
                    }

                    FormField(
                        label = "物品名",
                        value = itemName.value,
                        onValueChange = { itemName.value = it },
                        placeholder = "如：纯牛奶",
                    )

                    if (inventoryCategories.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(t.space1),
                        ) {
                            inventoryCategories.forEach { category ->
                                Chip(
                                    text = category.name,
                                    selected = itemCategoryId.value == category.id,
                                    onClick = {
                                        itemCategoryId.value = category.id
                                        itemCategory.value = category.name
                                    },
                                    tone = if (itemCategoryId.value == category.id) ChipTone.Accent else ChipTone.Neutral,
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        FormField(
                            label = "分类",
                            value = itemCategory.value,
                            onValueChange = { itemCategory.value = it },
                            placeholder = "分类",
                            modifier = Modifier.weight(1f),
                        )
                        FormField(
                            label = "单位",
                            value = itemUnit.value,
                            onValueChange = { itemUnit.value = it },
                            placeholder = "件 / 盒 / 瓶 / g",
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        FormField(
                            label = "补货点",
                            value = itemMinQuantity.value,
                            onValueChange = { itemMinQuantity.value = it },
                            placeholder = "低于则提醒",
                            keyboardType = KeyboardType.Decimal,
                            modifier = Modifier.weight(1f),
                        )
                        FormField(
                            label = "默认保质期（天）",
                            value = itemShelfLifeDays.value,
                            onValueChange = { itemShelfLifeDays.value = it },
                            placeholder = "0",
                            keyboardType = KeyboardType.Number,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        FormField(
                            label = "开封后保质（天）",
                            value = itemAfterOpenDays.value,
                            onValueChange = { itemAfterOpenDays.value = it },
                            placeholder = "0",
                            keyboardType = KeyboardType.Number,
                            modifier = Modifier.weight(1f),
                        )
                        FormField(
                            label = "包装规格",
                            value = itemPackSize.value,
                            onValueChange = { itemPackSize.value = it },
                            placeholder = "1",
                            keyboardType = KeyboardType.Decimal,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        FormField(
                            label = "包装单位",
                            value = itemPackUnit.value,
                            onValueChange = { itemPackUnit.value = it },
                            placeholder = "箱 / 袋",
                            modifier = Modifier.weight(1f),
                        )
                        FormField(
                            label = "标签",
                            value = itemTags.value,
                            onValueChange = { itemTags.value = it },
                            placeholder = "逗号分隔",
                            modifier = Modifier.weight(1f),
                        )
                    }
                    FormField(
                        label = "备注",
                        value = itemNotes.value,
                        onValueChange = { itemNotes.value = it },
                        placeholder = "可选",
                    )

                    if (editingItemId.value == 0L) {
                        Text(text = "首次入库（可选）", style = t.fontXS, color = p.textMid)

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            GlassField(
                                value = locations.value.find { it.id == firstBatchLocationId.value }?.name ?: "选择库位",
                                onValueChange = {},
                                placeholder = "库位",
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(t.space1))
                            IconButtonSlot(
                                icon = Icons.Outlined.ArrowDropDown,
                                contentDescription = "选择库位",
                                onClick = { showLocationMenu.value = !showLocationMenu.value },
                            )
                        }
                        if (showLocationMenu.value) {
                            Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
                                locations.value.forEach { location ->
                                    Chip(
                                        text = location.name,
                                        selected = firstBatchLocationId.value == location.id,
                                        onClick = {
                                            firstBatchLocationId.value = location.id
                                            showLocationMenu.value = false
                                        },
                                        tone = if (firstBatchLocationId.value == location.id) ChipTone.Accent else ChipTone.Neutral,
                                    )
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                            FormField(
                                label = "数量",
                                value = firstBatchQuantity.value,
                                onValueChange = { firstBatchQuantity.value = it },
                                placeholder = "0",
                                keyboardType = KeyboardType.Decimal,
                                modifier = Modifier.weight(1f),
                            )
                            FormField(
                                label = "生产日期",
                                value = firstBatchProduction.value,
                                onValueChange = { firstBatchProduction.value = it },
                                placeholder = "yyyy-MM-dd",
                                modifier = Modifier.weight(1f),
                            )
                        }
                        FormField(
                            label = "过期日",
                            value = firstBatchExpiry.value,
                            onValueChange = { firstBatchExpiry.value = it },
                            placeholder = "yyyy-MM-dd",
                        )
                    }

                    PrimaryButton(
                        text = if (scanBusy.value) "保存中…" else "保存",
                        onClick = { if (!scanBusy.value) saveItem() },
                        enabled = !scanBusy.value,
                    )
                }
            }
        }

        // ── 入库弹层（追加快照批次）──────────────────────────────
        batchItem.value?.let { item ->
            GlassSheet(
                title = "入库 · ${item.name}",
                onDismissRequest = { batchItem.value = null },
            ) {
                Column(
                    modifier = Modifier.padding(t.space3),
                    verticalArrangement = Arrangement.spacedBy(t.space2),
                ) {
                    FormField(
                        label = "数量",
                        value = batchQuantityText.value,
                        onValueChange = { batchQuantityText.value = it },
                        placeholder = "入库数量",
                        keyboardType = KeyboardType.Decimal,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        FormField(
                            label = "生产日期",
                            value = batchProductionText.value,
                            onValueChange = { batchProductionText.value = it },
                            placeholder = "yyyy-MM-dd",
                            modifier = Modifier.weight(1f),
                        )
                        FormField(
                            label = "过期日",
                            value = batchExpiryText.value,
                            onValueChange = { batchExpiryText.value = it },
                            placeholder = "yyyy-MM-dd",
                            modifier = Modifier.weight(1f),
                        )
                    }
                    FormField(
                        label = "入库单价",
                        value = batchPriceText.value,
                        onValueChange = { batchPriceText.value = it },
                        placeholder = "可选",
                        keyboardType = KeyboardType.Decimal,
                    )

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GlassField(
                            value = locations.value.find { it.id == batchLocationId.value }?.name ?: "选择库位",
                            onValueChange = {},
                            placeholder = "库位",
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(t.space1))
                        IconButtonSlot(
                            icon = Icons.Outlined.ArrowDropDown,
                            contentDescription = "选择库位",
                            onClick = { showLocationMenu.value = !showLocationMenu.value },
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
                                    tone = if (batchLocationId.value == location.id) ChipTone.Accent else ChipTone.Neutral,
                                )
                            }
                        }
                    }

                    PrimaryButton(
                        text = "保存入库",
                        onClick = { saveBatch(item) },
                        enabled = batchLocationId.value != null && batchLocationId.value!! > 0L,
                    )
                }
            }
        }

        // ── 位置管理（新增 + 删除）───────────────────────────────
        if (showLocationSheet.value) {
            GlassSheet(
                title = "位置管理",
                onDismissRequest = { showLocationSheet.value = false },
                scrollableContent = true,
            ) {
                Column(
                    modifier = Modifier.padding(t.space3),
                    verticalArrangement = Arrangement.spacedBy(t.space2),
                ) {
                    GlassField(
                        value = newLocName.value,
                        onValueChange = { newLocName.value = it },
                        placeholder = "位置名（如 冰箱 / 药箱）",
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(t.space1),
                    ) {
                        listOf("fridge", "freezer", "pantry", "medicine", "other").forEach { kind ->
                            Chip(
                                text = kindLabel(kind),
                                selected = newLocKind.value == kind,
                                onClick = { newLocKind.value = kind },
                                tone = if (newLocKind.value == kind) ChipTone.Accent else ChipTone.Neutral,
                            )
                        }
                    }
                    PrimaryButton(
                        text = "添加位置",
                        onClick = { addLocation() },
                        enabled = newLocName.value.trim().isNotEmpty(),
                    )

                    SectionHeader(title = "已有位置")

                    if (locations.value.isEmpty()) {
                        Text(text = "还没有位置", style = t.fontXS, color = p.textMid)
                    } else {
                        locations.value.forEach { location ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(text = location.name, style = t.fontSM, color = p.textHi)
                                    Text(
                                        text = kindLabel(location.kind),
                                        style = t.fontXS,
                                        color = p.textLow,
                                    )
                                }
                                IconButtonSlot(
                                    icon = Icons.Outlined.Delete,
                                    contentDescription = "删除位置",
                                    onClick = { deleteLocation.value = location },
                                    tint = p.err,
                                )
                            }
                        }
                    }
                }
            }
        }

        // ── 生活概览「盘点」：逐项调整目标数量，一次批量提交 ─────
        if (showStocktakeSheet.value) {
            GlassSheet(
                title = "盘点",
                onDismissRequest = { showStocktakeSheet.value = false },
                scrollableContent = true,
            ) {
                Column(
                    modifier = Modifier.padding(t.space3),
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
                        enabled = !stocktakeBusy.value,
                    )
                }
            }
        }

        // ── 确认删除 ─────────────────────────────────────────────
        deleteItem.value?.let { item ->
            GlassConfirm(
                title = "删除物品",
                text = "删除物品 ${item.name}？其批次记录将一并删除。",
                confirmText = "删除",
                dismissText = "取消",
                onConfirm = {
                    deleteItem.value = null
                    detailItem.value = null
                    scope.launch {
                        runCatching { api.deleteItem(item.id) }
                            .onSuccess {
                                notice.value = "已删除「${item.name}」"
                                runCatching { loadItems(); loadStats() }
                            }
                            .onFailure { notice.value = it.message ?: "删除失败" }
                    }
                },
                onDismiss = { deleteItem.value = null },
            )
        }

        deleteLocation.value?.let { location ->
            GlassConfirm(
                title = "删除位置",
                text = "删除位置「${location.name}」？该位置下的批次将一并处理。",
                confirmText = "删除",
                dismissText = "取消",
                onConfirm = { removeLocation(location) },
                onDismiss = { deleteLocation.value = null },
            )
        }
    }
}

/** 带标签的表单域：字段较多时仅靠 placeholder 无法区分字段含义。 */
@Composable
private fun FormField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val p = LocalPalette.current
    val t = DesignTokens

    Column(modifier = modifier) {
        Text(text = label, style = t.fontXS, color = p.textLow)
        Spacer(modifier = Modifier.height(t.space0))
        GlassField(
            value = value,
            onValueChange = onValueChange,
            placeholder = placeholder,
            keyboardType = keyboardType,
        )
    }
}
