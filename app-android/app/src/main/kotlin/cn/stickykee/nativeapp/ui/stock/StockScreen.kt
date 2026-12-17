package cn.stickykee.nativeapp.ui.stock

import android.content.Intent
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import cn.stickykee.nativeapp.ui.components.GlassConfirm
import cn.stickykee.nativeapp.ui.life.InventoryOverview
import cn.stickykee.nativeapp.ui.life.parseInventoryStats
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkTimeDialog
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkButtonStyle
import cn.stickykee.nativeapp.ui.design.SkChip
import cn.stickykee.nativeapp.ui.design.SkDateField
import cn.stickykee.nativeapp.ui.design.SkEmpty
import cn.stickykee.nativeapp.ui.design.SkField
import cn.stickykee.nativeapp.ui.design.SkIconBadge
import cn.stickykee.nativeapp.ui.design.SkSectionLabel
import cn.stickykee.nativeapp.ui.design.SkSearchField
import cn.stickykee.nativeapp.ui.design.SkSheet
import cn.stickykee.nativeapp.ui.design.SkSwitch
import cn.stickykee.nativeapp.ui.design.SkTopBar
import cn.stickykee.nativeapp.ui.design.SkType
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
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StockScreen(
    api: InventoryApi,
    onBack: () -> Unit,
    initialAction: String = "",
    onOpenShopping: () -> Unit = {},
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
    val restockBusy = remember { mutableStateOf(false) }

    // 位置管理
    val showLocationSheet = remember { mutableStateOf(false) }
    val newLocName = remember { mutableStateOf("") }
    val newLocKind = remember { mutableStateOf("fridge") }
    val deleteLocation = remember { mutableStateOf<InventoryLocation?>(null) }

    // 每日提醒（正文来自最近一次刷新保存的摘要，Receiver 不依赖网络）
    val reminderOn = remember { mutableStateOf(NativePrefs.isStockReminderEnabled(context)) }
    val reminderTime = remember { mutableStateOf(NativePrefs.stockReminderTime(context)) }
    val showReminderTime = remember { mutableStateOf(false) }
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

    /** 补货建议量：低于预警线时补到预警线，至少 1 件。 */
    fun restockQty(item: InventoryItem): Double {
        val gap = item.minQuantity - item.totalQuantity
        return if (item.minQuantity > 0.0 && gap > 0.0) gap.coerceAtLeast(1.0) else 1.0
    }

    fun doToShopping(item: InventoryItem) {
        val quantity = restockQty(item)
        scope.launch {
            runCatching { api.itemToShopping(item.id, quantity) }
                .onSuccess { notice.value = "已加入购物清单：${item.name} × ${qtyText(quantity)} ${item.unit}" }
                .onFailure { notice.value = it.message ?: "加入购物清单失败" }
        }
    }

    /** 需补货列表一键带入购物清单；服务端会对同一物品的待购项自动合并数量。 */
    fun addLowStockToShopping() {
        if (restockBusy.value) return
        val targets = items.value.filter { it.lowStock }
        if (targets.isEmpty()) {
            notice.value = "当前没有需补货的物品"
            return
        }
        restockBusy.value = true
        scope.launch {
            var ok = 0
            var failed = 0
            targets.forEach { item ->
                runCatching { api.itemToShopping(item.id, restockQty(item)) }
                    .onSuccess { ok++ }
                    .onFailure { failed++ }
            }
            notice.value = if (failed == 0) {
                "已将 $ok 件需补货物品加入购物清单"
            } else {
                "已加入 $ok 件，$failed 件失败，请重试"
            }
            restockBusy.value = false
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
            SkTopBar(
                title = "库存",
                onBack = onBack,
                actions = {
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
                        tint = p.onAccent,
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
            contentPadding = PaddingValues(start = Sk.pageH, end = Sk.pageH, top = 6.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (searchOpen.value) {
                item {
                    SkSearchField(
                        value = query.value,
                        onValueChange = { query.value = it },
                        placeholder = "搜索名称 / 条码",
                    )
                }
            }

            // 库位胶囊（点击切换筛选），右侧固定一枚位置管理入口。
            // 库位可能有二三十个：横向滚动会把末尾胶囊裁成半截字（像像素坏了），
            // 全量换行又会吃掉整屏，所以只展示前几个 + 当前选中项 + 一枚「更多」，
            // 其余库位在「位置管理」面板里选。
            item {
                val quickLocations = remember(locations.value, selectedLocation.value) {
                    val head = locations.value.take(3)
                    val selected = locations.value.firstOrNull { it.id == selectedLocation.value }
                    val list = if (selected != null && head.none { it.id == selected.id }) head + selected else head
                    list to (locations.value.size - list.size)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                ) {
                    FlowRow(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SkChip(
                            text = "全部",
                            selected = selectedLocation.value == 0L,
                            onClick = { selectedLocation.value = 0L },
                        )
                        quickLocations.first.forEach { location ->
                            SkChip(
                                text = location.name,
                                selected = selectedLocation.value == location.id,
                                onClick = { selectedLocation.value = location.id },
                            )
                        }
                        if (quickLocations.second > 0) {
                            SkChip(
                                text = "更多 ${quickLocations.second}",
                                selected = false,
                                onClick = { showLocationSheet.value = true },
                                tone = p.textMid,
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    SkIconButton(
                        icon = Icons.Outlined.Tune,
                        contentDescription = "位置管理",
                        onClick = { showLocationSheet.value = true },
                    )
                }
            }

            // 概览：一张柔光卡里排三栏大数字（在库 / 价值 / 临期）
            item {
                StockHeroStats(
                    total = numText(stats.value.total),
                    value = numText(stats.value.totalValue),
                    expiring = numText(stats.value.expiring.toDouble() + stats.value.expired.toDouble()),
                    expired = stats.value.expired,
                    onTotalClick = { selectedLocation.value = 0L },
                    onExpiringClick = { toggleExpiring(true) },
                )
            }

            // 过滤胶囊：需补货 / 仅看临期（互斥）+ 条数
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SkChip(
                        text = "需补货 ${stats.value.lowStock}",
                        selected = lowStockOnly.value,
                        onClick = { toggleLowStock(!lowStockOnly.value) },
                        tone = p.warn,
                    )
                    SkChip(
                        text = "仅看临期",
                        selected = expiringOnly.value,
                        onClick = { toggleExpiring(!expiringOnly.value) },
                        tone = p.err,
                    )
                    Text(
                        text = "${items.value.size} 件",
                        style = SkType.label,
                        color = p.textLow,
                    )
                }
            }

            // 快捷操作（自动换行，避免第五个入口被底部边缘裁掉）
            item {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    maxItemsInEachRow = 3,
                ) {
                    PillAction(text = "购物清单", icon = Icons.Outlined.AddShoppingCart, onClick = onOpenShopping)
                    PillAction(text = "盘点", icon = Icons.Outlined.FactCheck, onClick = { openStocktake() })
                    PillAction(text = "扫码", icon = Icons.Outlined.QrCodeScanner, onClick = { launchScan() })
                    PillAction(text = "拍照", icon = Icons.Outlined.PhotoCamera, onClick = { launchCamera() })
                    PillAction(
                        text = if (exportBusy.value) "导出中…" else "导出",
                        icon = Icons.Outlined.Download,
                        enabled = !exportBusy.value,
                        onClick = { if (!exportBusy.value) exportCsv() },
                    )
                }
            }

            // 补货闭环：需补货筛选下可一键把全部低库存物品带入购物清单
            if (lowStockOnly.value && items.value.isNotEmpty()) {
                item {
                    SkSurface(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${items.value.size} 件物品需要补货", style = SkType.rowTitle, color = p.textHi)
                                Spacer(Modifier.height(2.dp))
                                Text("按预警线自动计算补货量，加入购物清单后买到即可入库", style = SkType.sub, color = p.textLow)
                            }
                            SkButton(
                                text = if (restockBusy.value) "加入中…" else "全部加入",
                                onClick = { addLowStockToShopping() },
                                enabled = !restockBusy.value,
                                loading = restockBusy.value,
                                icon = Icons.Outlined.AddShoppingCart,
                                style = SkButtonStyle.Secondary,
                                fillWidth = false,
                            )
                        }
                    }
                }
            }

            // 每日提醒
            item {
                SkSurface(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SkIconBadge(
                            icon = Icons.Rounded.Notifications,
                            tone = p.accentInk,
                            size = 38.dp,
                            glyphSize = 19.dp,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("每日提醒", style = SkType.rowTitle, color = p.textHi)
                            Text(reminderSummary(), style = SkType.sub, color = p.textLow, maxLines = 2)
                        }
                        SkSwitch(checked = reminderOn.value, onCheckedChange = { setReminder(it) })
                    }
                    if (reminderOn.value) {
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("提醒时间", style = SkType.sub, color = p.textMid, modifier = Modifier.weight(1f))
                            // 时间点选，不手输
                            Box(
                                modifier = Modifier
                                    .clip(Sk.shape(14.dp))
                                    .background(Sk.surfaceHigh())
                                    .clickable { showReminderTime.value = true }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    text = reminderTime.value,
                                    style = SkType.rowTitle.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                                    color = p.accentInk,
                                )
                            }
                        }
                        if (showReminderTime.value) {
                            SkTimeDialog(
                                initial = reminderTime.value,
                                onDismiss = { showReminderTime.value = false },
                                onConfirm = { picked ->
                                    setReminderTime(picked)
                                    showReminderTime.value = false
                                },
                                title = "库存提醒时间",
                            )
                        }
                        if (!exactAlarm.value) {
                            Spacer(Modifier.height(6.dp))
                            Text("精确闹钟未授权，提醒可能延迟", style = SkType.label, color = p.warn)
                        }
                        if (!canNotify) {
                            Spacer(Modifier.height(4.dp))
                            Text("通知权限未开启，收不到提醒", style = SkType.label, color = p.err)
                        }
                    }
                }
            }

            if (notice.value.isNotEmpty()) {
                item {
                    Text(
                        text = notice.value,
                        style = SkType.sub,
                        color = p.textMid,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }

            if (items.value.isEmpty()) {
                item {
                    SkEmpty(
                        title = if (listBusy.value) "加载中…" else "暂无库存",
                        hint = if (listBusy.value) null else "点右上角 + 添加第一个物品",
                        icon = Icons.Outlined.Inventory2,
                    )
                }
            } else {
                items(items.value, key = { it.id }) { item ->
                    val days = StockExpiry.daysUntil(item.nearestExpiry, todayDay)
                    val level = StockExpiry.level(days)
                    SkSurface(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { openDetail(item) },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        content = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                StockThumbnail(api, item.imagePath, 48.dp)
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = item.name,
                                            modifier = Modifier.weight(1f),
                                            style = SkType.rowTitle,
                                            color = p.textHi,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (item.lowStock) {
                                            Text(
                                                text = "需补货",
                                                style = SkType.label.copy(fontWeight = FontWeight.SemiBold),
                                                color = p.warn,
                                                maxLines = 1,
                                                modifier = Modifier
                                                    .background(p.warn.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                                                    .padding(horizontal = 7.dp, vertical = 1.dp),
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = "${item.category} · ${locationText(item)}",
                                        style = SkType.sub,
                                        color = p.textLow,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = "${qtyText(item.totalQuantity)} ${item.unit}",
                                        style = SkType.number.copy(fontSize = SkType.rowTitle.fontSize),
                                        color = p.textHi,
                                        maxLines = 1,
                                    )
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = StockExpiry.shortText(days),
                                        style = SkType.label,
                                        color = levelColor(level),
                                        maxLines = 1,
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }

        // ── 物品详情：柔光主卡 + 批次逐条操作，底部固定「入库」──
        detailItem.value?.let { item ->
            val itemDays = StockExpiry.daysUntil(item.nearestExpiry, todayDay)
            val itemLevel = StockExpiry.level(itemDays)
            SkSheet(
                title = item.name,
                subtitle = "${item.category} · ${locationText(item)}",
                onDismiss = { detailItem.value = null },
                footer = {
                    SkButton(
                        text = "入库",
                        onClick = { openBatchSheet(item) },
                        icon = Icons.Outlined.Add,
                        fillWidth = true,
                    )
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StockThumbnail(api, item.imagePath, 72.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = qtyText(item.totalQuantity),
                                style = SkType.display,
                                color = p.textHi,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = item.unit,
                                style = SkType.sub,
                                color = p.textLow,
                                modifier = Modifier.padding(bottom = 6.dp),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = StockExpiry.fullText(item.nearestExpiry, itemDays),
                            style = SkType.label.copy(fontWeight = FontWeight.SemiBold),
                            color = levelColor(itemLevel),
                            maxLines = 1,
                            modifier = Modifier
                                .background(levelColor(itemLevel).copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = if (item.barcode.isBlank()) "无条码" else "条码 " + item.barcode,
                    style = SkType.sub.copy(fontFamily = t.moneyFont),
                    color = p.textLow,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillAction(
                        text = "编辑",
                        icon = Icons.Outlined.Edit,
                        onClick = { openEditor(item) },
                    )
                    PillAction(
                        text = "加入清单",
                        icon = Icons.Outlined.AddShoppingCart,
                        onClick = { doToShopping(item) },
                    )
                    PillAction(
                        text = "删除",
                        icon = Icons.Outlined.Delete,
                        tint = p.err,
                        onClick = { deleteItem.value = item },
                    )
                }

                Spacer(Modifier.height(18.dp))
                SkSectionLabel(text = "批次", count = if (item.batches.isEmpty()) null else "${item.batches.size}")

                if (item.batches.isEmpty()) {
                    SkEmpty(
                        title = "还没有批次",
                        hint = "点底部「入库」记录第一份",
                        icon = Icons.Outlined.Inventory2,
                    )
                } else {
                    item.batches.forEach { batch ->
                        val bDays = StockExpiry.daysUntil(batch.expiryDate, todayDay)
                        val bLevel = StockExpiry.level(bDays)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp)
                                .background(Sk.surfaceHigh(), RoundedCornerShape(20.dp))
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "${qtyText(batch.quantity)} · ${batch.locationName.ifBlank { "未入库" }}",
                                    style = SkType.rowTitle,
                                    color = p.textHi,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = if (batch.opened) "已开封" else "未开封",
                                    style = SkType.label,
                                    color = if (batch.opened) p.warn else p.textLow,
                                    maxLines = 1,
                                )
                            }
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = StockExpiry.fullText(batch.expiryDate, bDays),
                                style = SkType.sub,
                                color = levelColor(bLevel),
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PillAction(
                                    text = "消耗 1",
                                    enabled = batch.quantity > 0.0,
                                    onClick = { doConsume(batch, 1.0) },
                                )
                                PillAction(
                                    text = "全消耗",
                                    enabled = batch.quantity > 0.0,
                                    onClick = { doConsume(batch, batch.quantity) },
                                )
                                PillAction(
                                    text = "开封",
                                    enabled = !batch.opened,
                                    onClick = { doOpenBatch(batch) },
                                )
                                PillAction(
                                    text = "丢弃",
                                    tint = p.err,
                                    enabled = batch.quantity > 0.0,
                                    onClick = { doDiscard(batch) },
                                )
                            }
                            if (locations.value.size > 1) {
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("移库", style = SkType.label, color = p.textLow)
                                    locations.value.filter { it.id != batch.locationId }.forEach { location ->
                                        SkChip(
                                            text = location.name,
                                            selected = false,
                                            onClick = { doMove(batch, location.id) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }

        // ── 物品表单（新增 / 编辑，含图片）──────────────────────
        if (showItemSheet.value) {
            var categoryExpanded by remember { mutableStateOf(false) }
            SkSheet(
                title = if (editingItemId.value > 0L) "编辑物品" else "新增物品",
                subtitle = "条码、保质期与包装规格",
                onDismiss = { showItemSheet.value = false },
                footer = {
                    SkButton(
                        text = if (scanBusy.value) "保存中…" else "保存",
                        onClick = { if (!scanBusy.value) saveItem() },
                        enabled = !scanBusy.value,
                        fillWidth = true,
                    )
                },
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SkField(
                            value = itemBarcode.value,
                            onValueChange = { itemBarcode.value = it },
                            placeholder = "条码 8-14 位数字",
                            keyboardType = KeyboardType.Number,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(t.space1))
                        SkIconButton(
                            icon = Icons.Outlined.QrCodeScanner,
                            contentDescription = "唤起相机扫码",
                            onClick = { launchScan() },
                        )
                    }
                    SkButton(
                        text = if (scanBusy.value) "识别中…" else "识别并预填",
                        onClick = { if (!scanBusy.value) lookupBarcode() },
                        enabled = !scanBusy.value,
                        style = SkButtonStyle.Secondary,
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
                        PillAction(text = "选择", onClick = { pickImage.launch("image/*") })
                        if (itemImagePath.value.isNotBlank()) {
                            PillAction(
                                text = "移除",
                                onClick = {
                                    pendingImage.value = null
                                    removeImage.value = true
                                    itemImagePath.value = ""
                                },
                            )
                        }
                    }

                    SkSectionLabel(text = "基础信息")
                    FormField(
                        label = "物品名",
                        value = itemName.value,
                        onValueChange = { itemName.value = it },
                        placeholder = "如：纯牛奶",
                    )

                    if (inventoryCategories.isNotEmpty()) {
                        // 分类多时只铺两行，其余收进「更多」，避免表单被标签淹没
                        val shown = if (categoryExpanded) {
                            inventoryCategories
                        } else {
                            inventoryCategories.take(6)
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            shown.forEach { category ->
                                SkChip(
                                    text = category.name,
                                    selected = itemCategoryId.value == category.id,
                                    onClick = {
                                        itemCategoryId.value = category.id
                                        itemCategory.value = category.name
                                    },
                                    tone = p.accentInk,
                                )
                            }
                            if (inventoryCategories.size > 6) {
                                SkChip(
                                    text = if (categoryExpanded) "收起" else "更多 ${inventoryCategories.size - 6}",
                                    selected = false,
                                    onClick = { categoryExpanded = !categoryExpanded },
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        // 分类只从上面的已定义分类胶囊里选，这里不再给手输入口（原来两处并存会打架）
                        FormField(
                            label = "单位",
                            value = itemUnit.value,
                            onValueChange = { itemUnit.value = it },
                            placeholder = "件 / 盒 / 瓶 / g",
                            modifier = Modifier.weight(1f),
                        )
                    }
                    SkSectionLabel(text = "保质与补货")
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
                    SkSectionLabel(text = "规格与标签")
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
                        SkSectionLabel(text = "首次入库（可选）")

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SkField(
                                value = locations.value.find { it.id == firstBatchLocationId.value }?.name ?: "选择库位",
                                onValueChange = {},
                                placeholder = "库位",
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(t.space1))
                            SkIconButton(
                                icon = Icons.Outlined.ArrowDropDown,
                                contentDescription = "选择库位",
                                onClick = { showLocationMenu.value = !showLocationMenu.value },
                            )
                        }
                        if (showLocationMenu.value) {
                            Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
                                locations.value.forEach { location ->
                                    SkChip(
                                        text = location.name,
                                        selected = firstBatchLocationId.value == location.id,
                                        onClick = {
                                            firstBatchLocationId.value = location.id
                                            showLocationMenu.value = false
                                        },
                                        tone = if (firstBatchLocationId.value == location.id) p.accentInk else p.textLow,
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
                            SkDateField(
                                value = firstBatchProduction.value,
                                onValueChange = { firstBatchProduction.value = it },
                                label = "生产日期",
                                placeholder = "选择",
                                optional = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        SkDateField(
                            value = firstBatchExpiry.value,
                            onValueChange = { firstBatchExpiry.value = it },
                            label = "过期日",
                            placeholder = "选择",
                            optional = true,
                        )
                    }
                }
            }
        }

        // ── 入库弹层（追加快照批次）──────────────────────────────
        batchItem.value?.let { item ->
            SkSheet(
                title = "入库",
                subtitle = "给「${item.name}」记一份批次",
                onDismiss = { batchItem.value = null },
                footer = {
                    SkButton(
                        text = "保存入库",
                        onClick = { saveBatch(item) },
                        enabled = batchLocationId.value != null && batchLocationId.value!! > 0L,
                        fillWidth = true,
                    )
                },
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FormField(
                        label = "数量",
                        value = batchQuantityText.value,
                        onValueChange = { batchQuantityText.value = it },
                        placeholder = "入库数量",
                        keyboardType = KeyboardType.Decimal,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        SkDateField(
                            value = batchProductionText.value,
                            onValueChange = { batchProductionText.value = it },
                            label = "生产日期",
                            placeholder = "选择",
                            optional = true,
                            modifier = Modifier.weight(1f),
                        )
                        SkDateField(
                            value = batchExpiryText.value,
                            onValueChange = { batchExpiryText.value = it },
                            label = "过期日",
                            placeholder = "选择",
                            optional = true,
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

                    SkSectionLabel(text = "放到哪个库位")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        locations.value.forEach { location ->
                            SkChip(
                                text = location.name,
                                selected = batchLocationId.value == location.id,
                                onClick = { batchLocationId.value = location.id },
                                tone = p.accentInk,
                            )
                        }
                    }

                }
            }
        }

        // ── 位置管理（新增 + 删除）───────────────────────────────
        if (showLocationSheet.value) {
            SkSheet(
                title = "位置管理",
                subtitle = "按冰箱 / 冷冻 / 药箱等分区，库存按库位筛选",
                onDismiss = { showLocationSheet.value = false },
                footer = {
                    SkButton(
                        text = "添加位置",
                        onClick = { addLocation() },
                        enabled = newLocName.value.trim().isNotEmpty(),
                        fillWidth = true,
                    )
                },
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SkField(
                        value = newLocName.value,
                        onValueChange = { newLocName.value = it },
                        placeholder = "位置名（如 冰箱 / 药箱）",
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("fridge", "freezer", "pantry", "medicine", "other").forEach { kind ->
                            SkChip(
                                text = kindLabel(kind),
                                selected = newLocKind.value == kind,
                                onClick = { newLocKind.value = kind },
                                tone = p.accentInk,
                            )
                        }
                    }

                    SkSectionLabel(text = "已有位置")

                    if (locations.value.isEmpty()) {
                        SkEmpty(title = "还没有位置", hint = "上面填写名称并选择类型即可添加", icon = Icons.Outlined.Tune)
                    } else {
                        locations.value.forEach { location ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Sk.surfaceHigh(), RoundedCornerShape(18.dp))
                                    .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(text = location.name, style = SkType.rowTitle, color = p.textHi)
                                    Text(
                                        text = kindLabel(location.kind),
                                        style = SkType.sub,
                                        color = p.textLow,
                                    )
                                }
                                SkIconButton(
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
            SkSheet(
                title = "盘点",
                subtitle = "逐项改成实际数量，一次提交",
                onDismiss = { showStocktakeSheet.value = false },
                footer = {
                    SkButton(
                        text = if (stocktakeBusy.value) "提交中…" else "提交盘点",
                        onClick = { if (!stocktakeBusy.value) submitStocktake() },
                        enabled = !stocktakeBusy.value,
                        fillWidth = true,
                    )
                },
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SkSectionLabel(text = "库位")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        locations.value.forEach { location ->
                            SkChip(
                                text = location.name,
                                selected = stocktakeLocationId.value == location.id,
                                onClick = { stocktakeLocationId.value = location.id },
                                tone = p.accentInk,
                            )
                        }
                    }

                    if (items.value.isEmpty()) {
                        SkEmpty(
                            title = "没有可盘点的物品",
                            hint = "先添加物品或切换库位",
                            icon = Icons.Outlined.Inventory2,
                        )
                    } else {
                        SkSectionLabel(text = "实际数量", count = "${items.value.size}")
                        items.value.forEach { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Sk.surfaceHigh(), RoundedCornerShape(18.dp))
                                    .padding(start = 14.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = SkType.rowTitle,
                                        color = p.textHi,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "当前 ${qtyText(item.totalQuantity)} ${item.unit}",
                                        style = SkType.sub,
                                        color = p.textLow,
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                SkField(
                                    value = stocktakeQty[item.id] ?: qtyText(item.totalQuantity),
                                    onValueChange = { stocktakeQty[item.id] = it },
                                    placeholder = "数量",
                                    keyboardType = KeyboardType.Decimal,
                                    modifier = Modifier.width(96.dp),
                                )
                            }
                        }
                    }

                    if (stocktakeError.value.isNotEmpty()) {
                        Text(text = stocktakeError.value, style = SkType.label, color = p.err)
                    }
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

/** 带标签的表单域：标签随输入上移，控件本身走 SkField 的统一外观。 */
@Composable
private fun FormField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    SkField(
        value = value,
        onValueChange = onValueChange,
        placeholder = placeholder,
        label = label,
        keyboardType = keyboardType,
        modifier = modifier,
    )
}

/** 行内小胶囊操作：34dp 高，可带图标；用于批次操作与详情页动作。 */
@Composable
private fun PillAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    tint: Color? = null,
) {
    val p = LocalPalette.current
    val ink = tint ?: p.textHi
    Row(
        modifier = modifier
            .height(34.dp)
            .clip(CircleShape)
            .background(if (tint != null) tint.copy(alpha = 0.14f) else Sk.mix(p.cardBg, p.textHi, 0.10f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = if (icon != null) 12.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) ink else ink.copy(alpha = 0.4f),
                modifier = Modifier.size(15.dp),
            )
        }
        Text(
            text = text,
            style = SkType.label.copy(fontWeight = FontWeight.SemiBold),
            color = if (enabled) ink else ink.copy(alpha = 0.4f),
            maxLines = 1,
        )
    }
}

/** 库存概览：一张强调色柔光卡内并排三栏大数字（在库 / 价值 / 临期）。 */
@Composable
private fun StockHeroStats(
    total: String,
    value: String,
    expiring: String,
    expired: Int,
    onTotalClick: () -> Unit,
    onExpiringClick: () -> Unit,
) {
    val p = LocalPalette.current
    val hasExpiring = (expiring.toDoubleOrNull() ?: 0.0) > 0.0
    SkSurface(
        modifier = Modifier.fillMaxWidth(),
        tint = p.accent,
        tintAlpha = 0.12f,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HeroStat(
                label = "在库",
                value = total,
                modifier = Modifier.weight(1f),
                onClick = onTotalClick,
            )
            HeroStat(label = "价值", value = value, modifier = Modifier.weight(1f))
            HeroStat(
                label = if (expired > 0) "临期 · 过期 $expired" else "临期",
                value = expiring,
                modifier = Modifier.weight(1f),
                valueColor = if (hasExpiring) p.err else p.textHi,
                onClick = if (hasExpiring) onExpiringClick else null,
            )
        }
    }
}

@Composable
private fun HeroStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = LocalPalette.current.textHi,
    onClick: (() -> Unit)? = null,
) {
    val p = LocalPalette.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            style = SkType.number,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            style = SkType.label,
            color = p.textLow,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
