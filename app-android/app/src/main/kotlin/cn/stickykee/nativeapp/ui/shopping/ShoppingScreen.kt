package cn.stickykee.nativeapp.ui.shopping

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.InventoryApi
import cn.stickykee.nativeapp.common.model.InventoryItem
import cn.stickykee.nativeapp.common.model.InventoryLocation
import cn.stickykee.nativeapp.common.model.ShoppingItem
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.GlassConfirm
import cn.stickykee.nativeapp.ui.components.GlassField
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkDateField
import cn.stickykee.nativeapp.ui.design.SkEmpty
import cn.stickykee.nativeapp.ui.design.SkIconButton
import cn.stickykee.nativeapp.ui.design.SkSegmented
import cn.stickykee.nativeapp.ui.design.SkStat
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkTopBar
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * 购物清单（原生）：
 * - 待购买 / 已完成分栏，顶部统计与进度一眼可见；
 * - 条目行内「入库 / 编辑 / 删除」，关联库存物品时显示分类与在库余量；
 * - 入库可填数量、库位、单价（自动记一笔采购支出）、过期日；
 * - 已完成支持恢复待购、单条删除与「清空已完成」。
 */
@Composable
fun ShoppingScreen(
    api: InventoryApi,
    onBack: () -> Unit,
    openAddOnStart: Boolean = false,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val scope = rememberCoroutineScope()

    val items = remember { mutableStateOf<List<ShoppingItem>>(emptyList()) }
    val inventory = remember { mutableStateOf<Map<Long, InventoryItem>>(emptyMap()) }
    val locations = remember { mutableStateOf<List<InventoryLocation>>(emptyList()) }
    val isLoading = remember { mutableStateOf(true) }
    val error = remember { mutableStateOf("") }
    var tab by remember { mutableStateOf(0) }

    // 新增 / 编辑共用表单
    var showForm by remember { mutableStateOf(false) }
    var editingItem by remember { mutableStateOf<ShoppingItem?>(null) }
    var formName by remember { mutableStateOf("") }
    var formQuantity by remember { mutableStateOf("1") }
    var formUnit by remember { mutableStateOf("件") }
    var formNote by remember { mutableStateOf("") }
    var formError by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    // 入库表单
    var purchaseItem by remember { mutableStateOf<ShoppingItem?>(null) }
    var purchaseLocationId by remember { mutableStateOf(0L) }
    var purchaseQuantity by remember { mutableStateOf("1") }
    var purchasePrice by remember { mutableStateOf("") }
    var purchaseExpiry by remember { mutableStateOf("") }
    var purchaseError by remember { mutableStateOf("") }
    var purchasing by remember { mutableStateOf(false) }

    var deleteTarget by remember { mutableStateOf<ShoppingItem?>(null) }
    var clearDoneTarget by remember { mutableStateOf(false) }

    fun qtyText(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

    fun refresh(loading: Boolean = false) {
        scope.launch {
            if (loading) isLoading.value = true
            runCatching { api.getShoppingList(all = true) }
                .onSuccess {
                    items.value = it
                    error.value = ""
                }
                .onFailure { error.value = it.message ?: "加载失败" }
            isLoading.value = false
        }
    }

    fun openForm(item: ShoppingItem? = null) {
        editingItem = item
        formName = item?.name.orEmpty()
        formQuantity = item?.quantity?.let(::qtyText) ?: "1"
        formUnit = item?.unit?.ifBlank { "件" } ?: "件"
        formNote = item?.note.orEmpty()
        formError = ""
        showForm = true
    }

    fun saveForm() {
        val name = formName.trim()
        val quantity = formQuantity.trim().toDoubleOrNull()
        if (name.isBlank()) {
            formError = "请填写物品名"
            return
        }
        if (quantity == null || quantity <= 0.0) {
            formError = "数量需大于 0"
            return
        }
        val target = editingItem
        saving = true
        formError = ""
        scope.launch {
            runCatching {
                val unit = formUnit.trim().ifEmpty { "件" }
                val note = formNote.trim()
                if (target == null) {
                    api.createShoppingItem(
                        ShoppingItem(
                            name = name,
                            quantity = quantity,
                            unit = unit,
                            note = note,
                        )
                    )
                } else {
                    api.updateShoppingItem(
                        target.id,
                        target.copy(name = name, quantity = quantity, unit = unit, note = note),
                    )
                }
            }.onSuccess {
                showForm = false
                refresh()
            }.onFailure { formError = it.message ?: "保存失败" }
            saving = false
        }
    }

    fun openPurchase(item: ShoppingItem) {
        purchaseError = ""
        purchaseItem = item
        purchaseQuantity = qtyText(item.quantity)
        purchasePrice = ""
        purchaseExpiry = ""
        purchaseLocationId = locations.value.firstOrNull()?.id ?: 0L
    }

    fun submitPurchase() {
        val target = purchaseItem ?: return
        if (purchaseLocationId <= 0L) {
            purchaseError = "请选择入库位置"
            return
        }
        val qty = purchaseQuantity.trim().toDoubleOrNull()
        if (qty == null || qty <= 0.0) {
            purchaseError = "入库数量需大于 0"
            return
        }
        purchasing = true
        purchaseError = ""
        scope.launch {
            runCatching {
                api.purchaseShoppingItem(
                    id = target.id,
                    locationId = purchaseLocationId,
                    quantity = qty,
                    entryPrice = purchasePrice.trim().toDoubleOrNull() ?: 0.0,
                    expiryDate = purchaseExpiry.trim(),
                )
            }.onSuccess {
                purchaseItem = null
                tab = 1
                refresh(loading = true)
                // 入库后刷新在库余量
                runCatching { api.getItems() }.onSuccess { list ->
                    inventory.value = list.associateBy { it.id }
                }
            }.onFailure { purchaseError = it.message ?: "入库失败" }
            purchasing = false
        }
    }

    fun toggleDone(item: ShoppingItem, done: Boolean) {
        scope.launch {
            runCatching { api.checkShoppingItem(item.id, done) }
                .onFailure { error.value = it.message ?: "操作失败" }
            refresh()
        }
    }

    LaunchedEffect(Unit) {
        isLoading.value = true
        // 分类/库位/库存是辅助信息，失败不阻塞清单展示
        runCatching { api.getLocations() }.onSuccess { locations.value = it }
        runCatching { api.getItems() }.onSuccess { list -> inventory.value = list.associateBy { it.id } }
        runCatching { api.getShoppingList(all = true) }
            .onSuccess { items.value = it }
            .onFailure { error.value = it.message ?: "加载失败" }
        isLoading.value = false
        if (openAddOnStart) openForm()
    }

    val todo = items.value.filter { !it.done }
    val done = items.value.filter { it.done }.sortedByDescending { it.doneAt }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            SkTopBar(
                title = "购物清单",
                onBack = onBack,
                actions = {
                    SkIconButton(
                        icon = Icons.Rounded.Add,
                        contentDescription = "新增购物项",
                        onClick = { openForm() },
                        tint = p.onAccent,
                        filled = true,
                    )
                },
            )
        },
    ) { padding ->
        if (isLoading.value) {
            SkEmpty(
                modifier = Modifier.padding(padding),
                title = "正在同步清单",
                hint = "稍等，正在读取购物项",
                icon = Icons.Rounded.ShoppingCart,
            )
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = Sk.pageH, vertical = Sk.gap),
            verticalArrangement = Arrangement.spacedBy(Sk.gap),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(t.space2),
                ) {
                    SkStat(
                        modifier = Modifier.weight(1f),
                        label = "待购买",
                        value = todo.size.toString(),
                        unit = "项",
                        sub = if (todo.isEmpty()) "清单已清空" else "买到就勾选",
                        icon = Icons.Rounded.ShoppingCart,
                    )
                    SkStat(
                        modifier = Modifier.weight(1f),
                        label = "已完成",
                        value = done.size.toString(),
                        unit = "项",
                        sub = "已买 / 已入库",
                        icon = Icons.Outlined.Check,
                    )
                }
            }

            item {
                SkSegmented(
                    options = listOf("待购买 ${todo.size}", "已完成 ${done.size}"),
                    selectedIndex = tab,
                    onSelect = { tab = it },
                )
            }

            if (error.value.isNotEmpty()) {
                item {
                    Text(
                        text = error.value,
                        style = SkType.sub,
                        color = p.err,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }

            if (tab == 0) {
                if (todo.isEmpty()) {
                    item {
                        SkEmpty(
                            title = "没有要买的东西",
                            hint = "缺什么就加什么，也可以从库存「需补货」一键带入",
                            icon = Icons.Rounded.ShoppingCart,
                            actionLabel = "添加购物项",
                            onAction = { openForm() },
                        )
                    }
                } else {
                    items(todo, key = { "todo_${it.id}" }) { item ->
                        ShoppingRow(
                            item = item,
                            inv = inventory.value[item.itemId],
                            done = false,
                            onToggle = { toggleDone(item, true) },
                            onPurchase = { openPurchase(item) },
                            onEdit = { openForm(item) },
                            onDelete = { deleteTarget = item },
                        )
                    }
                }
            } else {
                if (done.isEmpty()) {
                    item {
                        SkEmpty(
                            title = "还没有已完成项",
                            hint = "买到东西后勾选，或从待购买里直接入库",
                            icon = Icons.Outlined.Check,
                        )
                    }
                } else {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "已完成记录",
                                style = SkType.sub,
                                color = p.textLow,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "清空已完成",
                                style = SkType.sub.copy(fontWeight = FontWeight.Medium),
                                color = p.err,
                                modifier = Modifier
                                    .clickable { clearDoneTarget = true }
                                    .padding(horizontal = 6.dp, vertical = 6.dp),
                            )
                        }
                    }
                    items(done, key = { "done_${it.id}" }) { item ->
                        ShoppingRow(
                            item = item,
                            inv = inventory.value[item.itemId],
                            done = true,
                            onToggle = { toggleDone(item, false) },
                            onPurchase = null,
                            onEdit = { openForm(item) },
                            onDelete = { deleteTarget = item },
                        )
                    }
                }
            }
        }
    }

    if (showForm) {
        GlassSheet(
            title = if (editingItem == null) "新增购物项" else "编辑购物项",
            onDismissRequest = { if (!saving) showForm = false },
        ) {
            Column(modifier = Modifier.padding(t.space3), verticalArrangement = Arrangement.spacedBy(t.space2)) {
                Text(
                    text = if (editingItem == null) "记下要买的东西，买到后可勾选，也可直接入库" else "修改后会同步到所有设备",
                    style = SkType.sub,
                    color = p.textLow,
                )
                GlassField(
                    value = formName,
                    onValueChange = { formName = it },
                    placeholder = "物品名（必填）",
                )
                Row(horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                    GlassField(
                        modifier = Modifier.weight(1f),
                        value = formQuantity,
                        onValueChange = { formQuantity = it },
                        placeholder = "数量",
                        keyboardType = KeyboardType.Decimal,
                    )
                    GlassField(
                        modifier = Modifier.weight(1f),
                        value = formUnit,
                        onValueChange = { formUnit = it },
                        placeholder = "单位（件/斤/瓶）",
                    )
                }
                GlassField(
                    value = formNote,
                    onValueChange = { formNote = it },
                    placeholder = "备注（可选，如：买大瓶）",
                )
                if (formError.isNotEmpty()) {
                    Text(text = formError, style = SkType.label, color = p.err)
                }
                PrimaryButton(
                    text = when {
                        saving -> "保存中…"
                        editingItem == null -> "添加"
                        else -> "保存修改"
                    },
                    onClick = { if (!saving) saveForm() },
                    enabled = !saving,
                    loading = saving,
                    fullWidth = true,
                )
            }
        }
    }

    purchaseItem?.let { target ->
        GlassSheet(
            title = "入库 · ${target.name}",
            onDismissRequest = { if (!purchasing) purchaseItem = null },
        ) {
            Column(
                modifier = Modifier.padding(t.space3),
                verticalArrangement = Arrangement.spacedBy(t.space2),
            ) {
                Text(
                    text = "待购 ${qtyText(target.quantity)} ${target.unit.ifBlank { "件" }} · 入库后自动移到「已完成」",
                    style = SkType.sub,
                    color = p.textLow,
                )
                Text("存放位置", style = SkType.label, color = p.textMid)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(t.space1),
                ) {
                    if (locations.value.isEmpty()) {
                        Text(text = "还没有库位，请先在库存页添加", style = t.fontXS, color = p.warn)
                    } else {
                        locations.value.forEach { location ->
                            Chip(
                                text = location.name,
                                selected = purchaseLocationId == location.id,
                                onClick = { purchaseLocationId = location.id },
                                tone = if (purchaseLocationId == location.id) ChipTone.Accent else ChipTone.Neutral,
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                    GlassField(
                        modifier = Modifier.weight(1f),
                        value = purchaseQuantity,
                        onValueChange = { purchaseQuantity = it },
                        placeholder = "数量",
                        keyboardType = KeyboardType.Decimal,
                    )
                    GlassField(
                        modifier = Modifier.weight(1f),
                        value = purchasePrice,
                        onValueChange = { purchasePrice = it },
                        placeholder = "单价（可选）",
                        keyboardType = KeyboardType.Decimal,
                    )
                }
                SkDateField(
                    value = purchaseExpiry,
                    onValueChange = { purchaseExpiry = it },
                    placeholder = "过期日（可选）",
                    optional = true,
                )
                Text(
                    text = "填写单价后会自动记一笔采购支出，数量与过期日会写入新批次。",
                    style = SkType.label,
                    color = p.textLow,
                )
                if (purchaseError.isNotEmpty()) {
                    Text(text = purchaseError, style = SkType.label, color = p.err)
                }
                PrimaryButton(
                    text = if (purchasing) "入库中…" else "确认入库",
                    onClick = { if (!purchasing) submitPurchase() },
                    enabled = !purchasing && locations.value.isNotEmpty(),
                    loading = purchasing,
                    fullWidth = true,
                )
            }
        }
    }

    deleteTarget?.let { target ->
        GlassConfirm(
            title = "确认删除",
            text = "删除购物项「${target.name}」？",
            confirmText = "删除",
            dismissText = "取消",
            onConfirm = {
                deleteTarget = null
                scope.launch {
                    runCatching { api.deleteShoppingItem(target.id) }
                        .onFailure { error.value = it.message ?: "删除失败" }
                    refresh()
                }
            },
            onDismiss = { deleteTarget = null },
        )
    }

    if (clearDoneTarget) {
        GlassConfirm(
            title = "清空已完成",
            text = "确定删除全部 ${done.size} 条已完成记录？删除后不可恢复。",
            confirmText = "清空",
            dismissText = "取消",
            onConfirm = {
                clearDoneTarget = false
                scope.launch {
                    done.forEach { runCatching { api.deleteShoppingItem(it.id) } }
                    refresh(loading = true)
                }
            },
            onDismiss = { clearDoneTarget = false },
        )
    }
}

@Composable
private fun ShoppingRow(
    item: ShoppingItem,
    inv: InventoryItem?,
    done: Boolean,
    onToggle: () -> Unit,
    onPurchase: (() -> Unit)?,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val summary = buildString {
        val parts = mutableListOf<String>()
        if (inv != null) {
            if (inv.category.isNotBlank()) parts += inv.category
            val stockQty = if (inv.totalQuantity == inv.totalQuantity.toLong().toDouble()) {
                inv.totalQuantity.toLong().toString()
            } else {
                String.format(Locale.US, "%.2f", inv.totalQuantity).trimEnd('0').trimEnd('.')
            }
            parts += "在库 $stockQty ${inv.unit.ifBlank { item.unit }}"
            if (inv.lowStock) parts += "库存偏低"
        }
        if (item.note.isNotBlank()) parts += item.note
        append(parts.joinToString(" · "))
    }
    val doneTime = item.doneAt.take(16)

    SkSurface(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            // 圆形完成按钮：待购点一下标记买到；已完成点一下恢复待购
            Box(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(if (done) p.ok.copy(alpha = 0.18f) else Color.Transparent, CircleShape)
                    .border(1.5.dp, if (done) p.ok else p.textLow.copy(alpha = 0.55f), CircleShape)
                    .clickable(onClick = onToggle),
                contentAlignment = Alignment.Center,
            ) {
                if (done) {
                    Icon(Icons.Outlined.Check, contentDescription = "恢复待购", tint = p.ok, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = item.name,
                        modifier = Modifier.weight(1f),
                        style = SkType.rowTitle,
                        color = if (done) p.textMid else p.textHi,
                        textDecoration = if (done) TextDecoration.LineThrough else null,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${qtyTextOf(item.quantity)} ${item.unit.ifBlank { "件" }}",
                        style = SkType.body.copy(fontFamily = t.moneyFont),
                        color = if (done) p.textLow else p.textMid,
                        maxLines = 1,
                    )
                }
                if (summary.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = summary,
                        style = SkType.sub,
                        color = if (done) p.textLow.copy(alpha = 0.8f) else p.textLow,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (done && doneTime.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "完成于 $doneTime",
                        style = SkType.label,
                        color = p.textLow,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (!done && onPurchase != null) {
                        RowAction(
                            text = "入库",
                            icon = Icons.Outlined.Inventory2,
                            color = p.ok,
                            onClick = onPurchase,
                        )
                    }
                    if (!done) {
                        RowAction(
                            text = "编辑",
                            icon = Icons.Outlined.Edit,
                            color = p.textMid,
                            onClick = onEdit,
                        )
                    }
                    if (done) {
                        RowAction(
                            text = "恢复待购",
                            icon = Icons.Outlined.Restore,
                            color = p.accentInk,
                            onClick = onToggle,
                        )
                        RowAction(
                            text = "编辑",
                            icon = Icons.Outlined.Edit,
                            color = p.textMid,
                            onClick = onEdit,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    RowAction(
                        text = "删除",
                        icon = Icons.Outlined.Delete,
                        color = p.err,
                        onClick = onDelete,
                    )
                }
            }
        }
    }
}

private fun qtyTextOf(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

@Composable
private fun RowAction(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    color: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = text, tint = color, modifier = Modifier.size(16.dp))
        Text(text = text, style = SkType.label.copy(fontWeight = FontWeight.Medium), color = color)
    }
}