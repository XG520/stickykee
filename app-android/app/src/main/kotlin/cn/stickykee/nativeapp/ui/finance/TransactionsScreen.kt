package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.model.FinCategory
import cn.stickykee.nativeapp.common.model.FinReportFilter
import cn.stickykee.nativeapp.common.model.FinTransaction
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.EmptyState
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.GlassConfirm
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.components.SearchField
import cn.stickykee.nativeapp.ui.components.SecondaryButton
import cn.stickykee.nativeapp.ui.design.SkDateField
import cn.stickykee.nativeapp.ui.life.amountText
import cn.stickykee.nativeapp.ui.life.creatorOf
import cn.stickykee.nativeapp.ui.life.currentMonth
import cn.stickykee.nativeapp.ui.life.dayGroups
import cn.stickykee.nativeapp.ui.life.formatMoney
import cn.stickykee.nativeapp.ui.life.ledgerSub
import cn.stickykee.nativeapp.ui.life.ledgerTitle
import cn.stickykee.nativeapp.ui.life.monthText
import cn.stickykee.nativeapp.ui.life.payMethodLabel
import cn.stickykee.nativeapp.ui.life.shiftMonth
import cn.stickykee.nativeapp.ui.life.sourceLabel
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.IconSpec
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.PagePadding
import cn.stickykee.nativeapp.ui.theme.RowSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

/** 明细页分页大小与搜索防抖：与 Web 端 FinanceLedgerView 一致。 */
private const val PAGE_SIZE = 50
private const val SEARCH_DEBOUNCE_MS = 300L

/** 时间范围筛选预设（`month` 跟随顶部月份条）。 */
private val RANGE_PRESETS = listOf(
    "month" to "本月",
    "7d" to "近7天",
    "30d" to "近30天",
    "custom" to "自定义",
)

/**
 * 流水明细页（对齐 Web FinanceLedgerView）：按天分组，每条显示记录人与来源标识，
 * 支持关键词搜索（跨全部月份）、分类筛选与时间范围筛选，结果实时刷新、分页加载更多。
 *
 * 每行可点开操作弹层（编辑 / 删除），与 Web 端 `menuTx` 弹层一致；
 * 无账本操作权限时整行不可点（入口完全隐藏），[onEdit] 由上层负责跳转编辑页。
 */
@Composable
fun TransactionsScreen(
    api: FinanceApi,
    onAddClick: () -> Unit,
    onBack: () -> Unit = {},
    showBack: Boolean = true,
    canOperate: Boolean = true,
    onEdit: (FinTransaction) -> Unit = {},
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val scope = rememberCoroutineScope()
    val today = remember { LocalDate.now() }
    val todayStr = today.toString()
    val yesterdayStr = today.minusDays(1).toString()

    var month by remember { mutableStateOf(currentMonth(today)) }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var filterOpen by remember { mutableStateOf(false) }
    var category by remember { mutableStateOf(0L) } // 0 = 全部
    var rangeMode by remember { mutableStateOf("month") }
    var rangeStart by remember { mutableStateOf(today.withDayOfMonth(1).toString()) }
    var rangeEnd by remember { mutableStateOf(today.toString()) }

    var categories by remember { mutableStateOf<List<FinCategory>>(emptyList()) }
    var items by remember { mutableStateOf<List<FinTransaction>>(emptyList()) }
    var total by remember { mutableStateOf(0) }
    var page by remember { mutableStateOf(1) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var menuTx by remember { mutableStateOf<FinTransaction?>(null) }
    var confirmDelete by remember { mutableStateOf<FinTransaction?>(null) }

    // 生效的时间范围：预设基于今天，自定义基于输入（顺序颠倒时自动对调）
    val range = remember(rangeMode, month, rangeStart, rangeEnd, today) {
        when (rangeMode) {
            "7d" -> today.minusDays(6).toString() to today.toString()
            "30d" -> today.minusDays(29).toString() to today.toString()
            "custom" -> {
                val a = normalizeDate(rangeStart)
                val b = normalizeDate(rangeEnd)
                if (a > b) b to a else a to b
            }
            else -> {
                val first = runCatching { LocalDate.parse("$month-01") }.getOrNull()
                if (first == null) todayStr to todayStr else first.toString() to first.withDayOfMonth(first.lengthOfMonth()).toString()
            }
        }
    }

    suspend fun load(reset: Boolean = true) {
        if (reset) page = 1
        val current = page
        loading = true
        error = null
        try {
            val keyword = query.trim()
            val result = if (keyword.isNotEmpty()) {
                // 搜索覆盖全部月份（与 Web 端一致）
                api.listTransactionsPage(q = keyword, page = current, pageSize = PAGE_SIZE)
            } else if (rangeMode != "month") {
                api.reportTransactions(
                    FinReportFilter(
                        start = range.first,
                        end = range.second,
                        categories = if (category != 0L) listOf(category) else emptyList(),
                    ),
                    page = current,
                    pageSize = PAGE_SIZE,
                )
            } else {
                api.listTransactionsPage(
                    month = month,
                    categoryId = if (category != 0L) category else null,
                    page = current,
                    pageSize = PAGE_SIZE,
                )
            }
            items = if (current == 1) result.items else items + result.items
            total = result.total
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        } finally {
            loading = false
        }
    }

    fun clearFilters() {
        category = 0L
        rangeMode = "month"
    }

    fun remove(tx: FinTransaction) {
        scope.launch {
            runCatching { api.deleteTransaction(tx.id) }
                .onSuccess {
                    confirmDelete = null
                    load(true)
                }
                .onFailure { error = it.message ?: "删除失败" }
        }
    }

    LaunchedEffect(Unit) {
        runCatching { api.listCategories() }
            .onSuccess { cats -> categories = cats.flatMap { listOf(it) + (it.children ?: emptyList()) } }
    }

    val keyword = query.trim()
    LaunchedEffect(month, category, range, keyword) {
        if (keyword.isNotEmpty()) delay(SEARCH_DEBOUNCE_MS)
        load(true)
    }

    val groups = remember(items) { dayGroups(items, todayStr, yesterdayStr) }
    val hasMore = items.size < total
    val filterActive = category != 0L || rangeMode != "month"
    val rangeLabel = RANGE_PRESETS.toMap()[rangeMode] ?: rangeMode
    val categoryName = categories.find { it.id == category }?.name.orEmpty()

    Box(Modifier.fillMaxSize()) {
        Column {
            GlassTopBar(
                title = "明细",
                topAligned = !showBack,
                statusBarPadding = showBack, // 嵌入账本外壳时 inset 由 Scaffold 提供，避免重复让位把标题推下去
                navigationContent = {
                    if (showBack) {
                        IconButtonSlot(
                            icon = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "返回",
                            onClick = onBack,
                        )
                    }
                },
                actionsContent = {
                    Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                        IconButtonSlot(
                            icon = Icons.Outlined.Search,
                            contentDescription = "搜索",
                            onClick = { searchOpen = !searchOpen },
                            filled = searchOpen,
                        )
                        IconButtonSlot(
                            icon = Icons.Outlined.Tune,
                            contentDescription = "筛选",
                            onClick = { filterOpen = !filterOpen },
                            filled = filterActive,
                        )
                        IconButtonSlot(
                            icon = Icons.Outlined.Add,
                            contentDescription = "记一笔",
                            onClick = onAddClick,
                        )
                    }
                },
            )

            if (searchOpen) {
                SearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "搜索分类 / 备注 / 标签",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = t.space3),
                )
            }

            // 月份 / 时间范围条 + 笔数
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = t.space3, vertical = t.space1),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(t.space1),
            ) {
                if (rangeMode == "month") {
                    IconButtonSlot(
                        icon = Icons.Rounded.ChevronLeft,
                        contentDescription = "上一月",
                        onClick = { month = shiftMonth(month, -1) },
                    )
                    IconButtonSlot(
                        icon = Icons.Rounded.ChevronRight,
                        contentDescription = "下一月",
                        onClick = { month = shiftMonth(month, 1) },
                    )
                }
                Text(
                    text = if (keyword.isNotEmpty()) "搜索：全部月份" else if (rangeMode == "month") monthText(month) else rangeLabel,
                    style = t.fontMD,
                    color = p.textHi,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${items.size} / ${total} 笔",
                    style = t.fontXS,
                    color = p.textMid,
                )
            }

            if (filterActive) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = t.space3),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(t.space1),
                ) {
                    Chip(
                        text = if (category != 0L) "分类：$categoryName" else "分类",
                        selected = category != 0L,
                        tone = ChipTone.Accent,
                        onClick = { filterOpen = true },
                    )
                    Chip(
                        text = "时间：$rangeLabel",
                        selected = rangeMode != "month",
                        tone = ChipTone.Accent,
                        onClick = { filterOpen = true },
                    )
                    Chip(text = "清除", selected = false, onClick = { clearFilters() })
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = t.space1, bottom = t.space3),
                verticalArrangement = Arrangement.spacedBy(t.space2),
            ) {
                if (error != null) {
                    item(key = "error") {
                        Text(
                            text = "加载失败：${error}",
                            style = t.fontXS.copy(color = p.err),
                            modifier = Modifier.padding(horizontal = t.space3),
                        )
                    }
                }
                if (loading && items.isEmpty()) {
                    item(key = "loading") {
                        Text(
                            text = "加载中…",
                            style = t.fontXS.copy(color = p.textMid),
                            modifier = Modifier.padding(horizontal = t.space3),
                        )
                    }
                }

                groups.forEach { group ->
                    item(key = "day-${group.date}") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(PagePadding.titleHeight)
                                .padding(horizontal = t.space3),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = group.label,
                                style = t.fontSM,
                                color = p.textHi,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "支出 ${formatMoney(group.expense)}",
                                style = t.fontXS,
                                color = p.textMid,
                            )
                        }
                    }
                    item(key = "card-${group.date}") {
                        GlassCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = t.space3),
                            contentPadding = 0.dp,
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                group.items.forEach { tx ->
                                    LedgerRow(tx, canOperate) { menuTx = tx }
                                }
                            }
                        }
                    }
                }

                if (groups.isEmpty() && !loading && error == null) {
                    item(key = "empty") {
                        EmptyState(
                            title = "没有匹配的账目",
                            hint = if (keyword.isNotEmpty() || filterActive) "换个关键词，或清除筛选" else "点右上角记一笔",
                            actionLabel = if (keyword.isNotEmpty() || filterActive) "清除筛选" else "记一笔",
                            onAction = {
                                if (keyword.isNotEmpty() || filterActive) clearFilters() else onAddClick()
                            },
                            modifier = Modifier.fillMaxWidth().padding(t.space3),
                        )
                    }
                }

                if (hasMore) {
                    item(key = "more") {
                        SecondaryButton(
                            text = if (loading) "加载中…" else "加载更多",
                            onClick = {
                                if (!loading) {
                                    page += 1
                                    scope.launch { load(false) }
                                }
                            },
                            loading = loading,
                            fullWidth = false,
                            modifier = Modifier.padding(horizontal = t.space3),
                        )
                    }
                }
            }
        }

        if (filterOpen) {
            GlassSheet(title = "筛选", onDismissRequest = { filterOpen = false }, scrollableContent = true) {
                Spacer(Modifier.height(t.space1))
                Text("账目类别", style = t.fontXS.copy(color = p.textMid))
                Spacer(Modifier.height(t.space1))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(t.space1),
                ) {
                    Chip(text = "全部", selected = category == 0L, onClick = { category = 0L })
                    categories.forEach { c ->
                        Chip(text = c.name, selected = category == c.id, onClick = { category = c.id })
                    }
                }

                Spacer(Modifier.height(t.space2))
                Text("记录时间范围", style = t.fontXS.copy(color = p.textMid))
                Spacer(Modifier.height(t.space1))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(t.space1),
                ) {
                    RANGE_PRESETS.forEach { (key, label) ->
                        Chip(text = label, selected = rangeMode == key, onClick = { rangeMode = key })
                    }
                }
                if (rangeMode == "custom") {
                    Spacer(Modifier.height(t.space1))
                    Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                        SkDateField(
                            value = rangeStart,
                            onValueChange = { rangeStart = it },
                            placeholder = "开始日期",
                            modifier = Modifier.weight(1f),
                        )
                        SkDateField(
                            value = rangeEnd,
                            onValueChange = { rangeEnd = it },
                            placeholder = "结束日期",
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                Spacer(Modifier.height(t.space2))
                Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                    SecondaryButton(
                        text = "重置",
                        onClick = { clearFilters() },
                        fullWidth = false,
                        modifier = Modifier.weight(1f),
                    )
                    PrimaryButton(
                        text = "完成",
                        onClick = { filterOpen = false },
                        fullWidth = false,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // ---------- 单笔详情弹层：基本信息 + 编辑 / 删除（对齐 Web 端 menuTx 弹层） ----------
        menuTx?.let { tx ->
            val amountColor = when (tx.type) {
                "expense" -> p.err
                "income" -> p.ok
                else -> p.textMid
            }
            val tags = tx.tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            GlassSheet(title = "这一笔", scrollableContent = true, onDismissRequest = { menuTx = null }) {
                Spacer(Modifier.height(t.space1))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(t.space1),
                ) {
                    Text(
                        text = ledgerTitle(tx),
                        style = t.fontMD,
                        color = p.textHi,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    sourceLabel(tx.source)?.let { label -> SourceBadge(label, tx.source) }
                }
                Spacer(Modifier.height(t.space1))
                InfoLine("类型", typeLabel(tx.type))
                InfoLine("金额", amountText(tx), amountColor)
                InfoLine("时间", fullTime(tx.occurredAt))
                if (tx.currency != "CNY") {
                    InfoLine(
                        "原币",
                        "${tx.currency} ${"%.2f".format(tx.origAmount / 100.0)} · 汇率 ${tx.fxRate}",
                    )
                }
                val category = tx.categoryName.trim().ifEmpty { tx.categoryParent.trim() }
                if (category.isNotEmpty()) InfoLine("分类", category)
                val account = if (tx.type == "transfer") {
                    listOf(tx.accountName, tx.toAccountName)
                        .filter { it.isNotBlank() }
                        .joinToString(" → ")
                } else {
                    tx.accountName
                }
                if (account.isNotBlank()) InfoLine("账户", account)
                payMethodLabel(tx.payMethod)?.let { InfoLine("支付方式", it) }
                if (tags.isNotEmpty()) InfoLine("标签", tags.joinToString(" "))
                if (tx.note.isNotBlank()) InfoLine("备注", tx.note)
                InfoLine("记录人", creatorOf(tx))
                Spacer(Modifier.height(t.space2))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(t.hairlineHighlight)
                        .background(p.divider),
                )
                Spacer(Modifier.height(t.space1))
                // 转账只能删除：编辑页没有「转入账户」这一列，改类型会丢数据
                if (tx.type != "transfer") {
                    SheetAction(Icons.Outlined.Edit, "编辑这笔", p.textHi, drawDivider = true) {
                        menuTx = null
                        onEdit(tx)
                    }
                }
                SheetAction(Icons.Outlined.Delete, "删除这笔", p.err, drawDivider = false) {
                    menuTx = null
                    confirmDelete = tx
                }
            }
        }

        confirmDelete?.let { tx ->
            GlassConfirm(
                title = "删除账目",
                text = "删除这笔「${ledgerTitle(tx)}」账目？",
                confirmText = "删除",
                dismissText = "取消",
                onConfirm = { remove(tx) },
                onDismiss = { confirmDelete = null },
            )
        }
    }
}

/** 弹层里的操作行：图标 + 文案，行间用同一条 inset 分割线（与设置行同一口径）。 */
@Composable
private fun SheetAction(
    icon: ImageVector,
    label: String,
    color: Color,
    drawDivider: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(RowSpec.single)
            .clip(RoundedCornerShape(t.radiusCard))
            .drawBehind {
                if (drawDivider) {
                    val linePx = t.hairlineHighlight.toPx()
                    val y = size.height - linePx / 2f
                    drawLine(
                        color = p.divider,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = linePx,
                    )
                }
            }
            .clickable(onClick = onClick)
            .padding(vertical = t.space1),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.space2),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(t.iconSizeSm),
        )
        Text(text = label, style = t.fontMD, color = color, modifier = Modifier.weight(1f))
    }
}

/** 弹层里的信息行：左标签右值，金额行的颜色由调用方按收支语义传入。 */
@Composable
private fun InfoLine(
    label: String,
    value: String,
    valueColor: Color? = null,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = t.space1),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(t.space2),
    ) {
        Text(
            text = label,
            style = t.fontXS,
            color = p.textLow,
            modifier = Modifier.width(64.dp),
        )
        Text(
            text = value,
            style = t.fontSM,
            color = valueColor ?: p.textHi,
            modifier = Modifier.weight(1f),
            maxLines = 2,
        )
    }
}

/** 明细行：标题 + 来源标识 + 记录人，副信息，右侧金额（与 Web 明细行一致）。 */
@Composable
private fun LedgerRow(
    tx: FinTransaction,
    operable: Boolean,
    onTap: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val amountColor = when (tx.type) {
        "expense" -> p.err
        "income" -> p.ok
        else -> p.textMid
    }
    val creator = creatorOf(tx)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(RowSpec.double)
            .drawBehind {
                val linePx = t.hairlineHighlight.toPx()
                val y = size.height - linePx / 2f
                drawLine(
                    color = p.divider,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = linePx,
                )
            }
            .then(if (operable) Modifier.clickable(onClick = onTap) else Modifier)
            .padding(horizontal = PagePadding.horizontal),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                Text(
                    text = ledgerTitle(tx),
                    style = t.fontMD,
                    color = p.textHi,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                sourceLabel(tx.source)?.let { label -> SourceBadge(label, tx.source) }
                if (creator.isNotEmpty()) {
                    Text(
                        text = creator,
                        style = t.fontXS,
                        color = p.textLow,
                        maxLines = 1,
                    )
                }
            }
            Spacer(modifier = Modifier.height(RowSpec.subLineGap))
            Text(
                text = ledgerSub(tx),
                style = t.fontXS,
                color = p.textMid,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(modifier = Modifier.width(t.space2))
        Text(
            text = amountText(tx),
            style = t.fontMD.copy(fontFamily = t.moneyFont),
            color = amountColor,
        )
        if (operable) {
            Spacer(modifier = Modifier.width(t.space1))
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = "这一笔的操作",
                tint = p.rowIcon,
                modifier = Modifier.size(IconSpec.chevron),
            )
        }
    }
}

/** 来源标识胶囊：只在非手动录入的账目上出现（自动记账 / 账单导入 / 库存记账 / 购物记账）。 */
@Composable
private fun SourceBadge(label: String, source: String) {
    val p = LocalPalette.current
    val t = DesignTokens
    val tone = when (source) {
        "notification" -> p.accent
        "import" -> p.info
        "inventory" -> p.ok
        else -> p.textMid
    }
    val icon = when (source) {
        "notification" -> Icons.Outlined.NotificationsActive
        "import" -> Icons.Outlined.UploadFile
        "inventory" -> Icons.Outlined.Inventory2
        else -> Icons.Outlined.ShoppingCart
    }
    val shape = RoundedCornerShape(t.radiusPill)

    Row(
        modifier = Modifier
            .background(p.bgGlass1, shape)
            .border(BorderStroke(t.strokeWidth, tone), shape)
            .padding(horizontal = t.space2, vertical = t.space0),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.space0),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tone,
            modifier = Modifier.size(t.iconSizeSm),
        )
        Text(text = label, style = t.fontXS, color = tone, maxLines = 1)
    }
}

/** 归一化自定义日期输入，非法输入原样保留（服务端会校验）。 */
private fun normalizeDate(value: String): String {
    val v = value.trim().take(10)
    return runCatching { LocalDate.parse(v).toString() }.getOrDefault(v)
}

/** 分转元显示：¥xx.xx。 */
internal fun formatFen(fen: Long): String = "¥" + "%.2f".format(fen / 100.0)

private fun typeLabel(type: String): String = when (type) {
    "expense" -> "支出"
    "income" -> "收入"
    "transfer" -> "转账"
    else -> type
}

/** 弹层里给完整日期 + 时刻；列表行只显示「今天 13:21」这类相对时间。 */
private fun fullTime(occurredAt: String): String =
    if (occurredAt.length >= 16) "${occurredAt.take(10)} ${occurredAt.substring(11, 16)}" else occurredAt