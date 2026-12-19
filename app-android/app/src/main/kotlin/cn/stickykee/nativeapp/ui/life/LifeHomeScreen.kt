package cn.stickykee.nativeapp.ui.life

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddShoppingCart
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.api.CalendarApi
import cn.stickykee.nativeapp.common.api.InventoryApi
import cn.stickykee.nativeapp.common.api.PrefsApi
import cn.stickykee.nativeapp.common.model.FinStats
import cn.stickykee.nativeapp.common.model.FinTransaction
import cn.stickykee.nativeapp.common.model.ScheduleItem
import cn.stickykee.nativeapp.ui.components.ProgressBar
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkIconBadge
import cn.stickykee.nativeapp.ui.design.SkIconButton
import cn.stickykee.nativeapp.ui.design.SkStat
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.design.skPressable
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.supervisorScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.LocalDate

/**
 * 生活概览（对齐 Web 端 `/inventory` 的 InventoryHomeView）：
 * 账本主卡 → 快捷操作 → 库存/购物卡 → 收支日历 → 更多功能。
 *
 * 四个数据源互不阻塞（stale-while-revalidate 思路）：任一失败只影响对应卡片；
 * 账本相关接口按 [financeVisible] 权限跳过，记一笔按 [canOperateFinance] 显隐。
 */
@Composable
fun LifeHomeScreen(
    financeVisible: Boolean,
    canOperateFinance: Boolean,
    financeApi: FinanceApi,
    inventoryApi: InventoryApi,
    calendarApi: CalendarApi? = null,
    prefsApi: PrefsApi,
    onFinanceClick: () -> Unit,
    onLedgerClick: () -> Unit,
    onStockClick: (String) -> Unit,
    onShoppingClick: (Boolean) -> Unit,
    onAddTransactionClick: () -> Unit,
    onMapClick: () -> Unit,
    onHomeCanvasClick: () -> Unit,
    onFloorplanClick: () -> Unit,
    onAutomationClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onBandClick: () -> Unit,
    onScheduleClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val today = remember { LocalDate.now() }
    val todayKey = remember { today.toString() }
    val yesterdayKey = remember { today.minusDays(1).toString() }

    var month by remember { mutableStateOf(currentMonth(today)) }
    var stats by remember { mutableStateOf<FinStats?>(null) }
    var recent by remember { mutableStateOf(emptyList<FinTransaction>()) }
    var inventory by remember { mutableStateOf(InventoryOverview()) }
    var shopCount by remember { mutableStateOf(0) }
    var todaySchedules by remember { mutableStateOf(emptyList<ScheduleItem>()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var refreshTick by remember { mutableStateOf(0) }

    // 重新进入页面 / 切换月份 / 手动重试都会重新拉取；四个请求并行且各自吞掉异常。
    LaunchedEffect(month, financeVisible, refreshTick) {
        loading = true
        error = ""
        val failed = mutableListOf<String>()
        supervisorScope {
            val invJob = async { runCatching { parseInventoryStats(inventoryApi.stats(3)) } }
            val shopJob = async { runCatching { inventoryApi.getShoppingList(false).size } }
            val statsJob = async {
                if (financeVisible) runCatching { financeApi.stats(month) }
                else Result.success(null)
            }
            val recentJob = async {
                if (financeVisible) runCatching { financeApi.listTransactions(page = 1, pageSize = 5) }
                else Result.success(emptyList())
            }
            val prefsJob = async { runCatching { prefsApi.all() } }
            val calendarJob = async {
                runCatching {
                    calendarApi?.events(
                        start = today.minusDays(7).toString(),
                        end = today.plusDays(60).toString(),
                    ).orEmpty()
                }
            }
            invJob.await().onSuccess { inventory = it }.onFailure { failed += "库存" }
            shopJob.await().onSuccess { shopCount = it }.onFailure { failed += "购物清单" }
            statsJob.await().onSuccess { stats = it }.onFailure { failed += "账本" }
            recentJob.await().onSuccess { recent = it }.onFailure { failed += "最近账目" }
            val localSchedules = prefsJob.await().mapCatching { prefs ->
                val raw = when (val element = prefs[PrefsApi.Keys.SCHEDULES]) {
                    is JsonPrimitive -> element.contentOrNull
                    is JsonArray -> element.toString()
                    else -> null
                }
                ScheduleItem.parseToday(raw, todayKey)
            }.getOrDefault(emptyList())
            val haSchedules = calendarJob.await().getOrDefault(emptyList())
                .filterNot { it.category == "holiday" || it.category == "almanac" }
                .filterNot { ev ->
                    localSchedules.any { local ->
                        ScheduleItem.belongsToLocal(
                            local = local,
                            eventId = ev.id,
                            calendarId = ev.calendarId,
                            localRef = ev.localRef,
                        )
                    }
                }
                .mapNotNull { ev ->
                if (!ScheduleItem.isValidDate(ev.startDate) || ev.title.isBlank()) return@mapNotNull null
                ScheduleItem.fromHaEvent(
                    eventId = ev.id.ifBlank { ev.calendarId + "|" + ev.title + "|" + ev.start },
                    calendarId = ev.calendarId,
                    calendar = ev.calendar,
                    title = ev.title,
                    description = ev.description,
                    location = ev.location,
                    startDate = ev.startDate,
                    startTime = ev.startTime,
                    endDate = ev.endDate.ifBlank { ev.startDate },
                    endTime = ev.endTime,
                    allDay = ev.allDay,
                    category = ev.category,
                    haDeletable = ev.canDelete,
                ).takeIf { it.matchesDay(todayKey) }
            }
            todaySchedules = (localSchedules + haSchedules)
                .sortedWith(compareBy({ it.start }, { it.title }))
        }
        error = if (failed.isEmpty()) "" else "${failed.joinToString("、")}加载失败，点击上方刷新或此提示重试"
        loading = false
    }

    // 顶部不再放返回箭头 / 标题栏：页头已有「生活」大标题，返回走系统返回键弹栈。
    // 刷新挪到页头右侧，避免去掉顶栏后丢失手动重试入口。
    // Scaffold 的 innerPadding 自身已含状态栏 inset，不要再加 statusBarsPadding（会双倍留白、
    // 让整页内容下坠）；去掉顶栏后内容直接顶到状态栏下方。
    Scaffold(containerColor = Color.Transparent) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(t.space3),
            verticalArrangement = Arrangement.spacedBy(t.space2),
        ) {
            item {
                LifeHeader(
                    todayText = todayLabel(today),
                    financeVisible = financeVisible,
                    onLedgerClick = onLedgerClick,
                    onRefresh = { refreshTick += 1 },
                )
            }

            if (error.isNotEmpty()) {
                item {
                    Text(
                        text = error,
                        style = t.fontXS,
                        color = p.err,
                        modifier = Modifier.fillMaxWidth().clickable { refreshTick += 1 },
                    )
                }
            }

            if (financeVisible) {
                item {
                    FinanceHeroCard(
                        month = month,
                        stats = stats,
                        recent = recent,
                        today = today,
                        todayKey = todayKey,
                        yesterdayKey = yesterdayKey,
                        onClick = onFinanceClick,
                    )
                }
            }

            item {
                QuickActionsCard(
                    canOperateFinance = canOperateFinance,
                    onScan = { onStockClick("scan") },
                    onAddTransaction = onAddTransactionClick,
                    onStocktake = { onStockClick("stocktake") },
                    onAddShopping = { onShoppingClick(true) },
                )
            }

            item {
                ScheduleCard(todaySchedules, onScheduleClick)
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(t.space2),
                ) {
                    StatCard(
                        modifier = Modifier.weight(1f),
                        label = "库存",
                        icon = Icons.Outlined.Inventory2,
                        value = inventory.totalText,
                        unit = "件",
                        hint = "临期 ${inventory.expiring} · 补货 ${inventory.lowStock}",
                        alert = inventory.hasAlert,
                        onClick = { onStockClick("") },
                    )
                    StatCard(
                        modifier = Modifier.weight(1f),
                        label = "购物清单",
                        icon = Icons.Outlined.ShoppingCart,
                        value = shopCount.toString(),
                        unit = "项待买",
                        hint = if (shopCount > 0) "缺什么就加什么" else "清单是空的",
                        alert = false,
                        onClick = { onShoppingClick(false) },
                    )
                }
            }

            if (financeVisible) {
                item {
                    CalendarCard(
                        month = month,
                        stats = stats,
                        todayKey = todayKey,
                        onShiftMonth = { month = shiftMonth(month, it) },
                    )
                }
            }

            item {
                MoreEntriesCard(
                    onMapClick = onMapClick,
                    onHomeCanvasClick = onHomeCanvasClick,
                    onFloorplanClick = onFloorplanClick,
                    onAutomationClick = onAutomationClick,
                    onSettingsClick = onSettingsClick,
                    onBandClick = onBandClick,
                    onScheduleClick = onScheduleClick,
                )
            }

            if (loading) {
                item {
                    Text(
                        text = "加载中…",
                        style = t.fontXS,
                        color = p.textMid,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

// ---------------- 页头 ----------------

@Composable
private fun LifeHeader(
    todayText: String,
    financeVisible: Boolean,
    onLedgerClick: () -> Unit,
    onRefresh: () -> Unit,
) {
    val p = LocalPalette.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = todayText, style = SkType.label, color = p.accentInk)
            Spacer(Modifier.height(6.dp))
            Text(text = "生活", style = SkType.display, color = p.textHi)
        }
        if (financeVisible) {
            SkIconButton(
                icon = Icons.AutoMirrored.Outlined.ReceiptLong,
                contentDescription = "账本明细",
                onClick = onLedgerClick,
            )
        }
        Spacer(Modifier.width(8.dp))
        SkIconButton(
            icon = Icons.Outlined.Refresh,
            contentDescription = "刷新",
            onClick = onRefresh,
        )
    }
}

// ---------------- 账本主卡 ----------------

@Composable
private fun FinanceHeroCard(
    month: String,
    stats: FinStats?,
    recent: List<FinTransaction>,
    today: LocalDate,
    todayKey: String,
    yesterdayKey: String,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val income = stats?.income ?: 0L
    val expense = stats?.expense ?: 0L
    val balance = income - expense
    val budgetTotal = stats?.budgetTotal ?: 0L
    val budgetLeft = stats?.budgetLeft ?: 0L
    val overBudget = budgetLeft < 0L

    LifeCard(
        modifier = Modifier.fillMaxWidth(),
        pad = t.space4,
        tint = p.accentInk,
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "${monthText(month)}支出", style = SkType.label, color = p.textMid)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = formatMoney(expense),
                    style = SkType.number,
                    color = p.textHi,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = p.textLow,
                modifier = Modifier.size(20.dp),
            )
        }

        Spacer(Modifier.height(t.space2))
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(text = "收入 ", style = t.fontXS, color = p.textMid)
            Text(text = formatMoney(income), style = t.fontXS.copy(fontWeight = FontWeight.Medium), color = p.ok)
            Spacer(Modifier.width(t.space3))
            Text(text = "结余 ", style = t.fontXS, color = p.textMid)
            Text(
                text = formatMoney(balance),
                style = t.fontXS.copy(fontWeight = FontWeight.Medium),
                color = if (balance >= 0) p.ok else p.err,
            )
        }

        // 近 7 天折线 + 最近账目滚动（与 Web 的 104dp 叠加区一致）
        Spacer(Modifier.height(t.space2))
        Box(modifier = Modifier.fillMaxWidth().height(104.dp)) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp)
                    .align(Alignment.BottomCenter),
            ) {
                val ratios = sparkRatios(sparkValues(stats?.byDay ?: emptyList(), today))
                if (ratios.isEmpty()) return@Canvas
                val path = Path()
                val w = size.width
                val h = size.height
                val pad = 4.dp.toPx()
                ratios.forEachIndexed { i, r ->
                    val x = if (ratios.size == 1) 0f else i * w / (ratios.size - 1)
                    val y = h - pad - r * (h - 2 * pad)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path = path,
                    color = p.accent,
                    style = Stroke(
                        width = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
            }
            Text(
                text = "近 7 天",
                style = t.fontXS.copy(fontSize = 9.sp),
                color = p.textLow,
                modifier = Modifier.align(Alignment.TopStart),
            )
            RecentTicker(
                recent = recent,
                todayKey = todayKey,
                yesterdayKey = yesterdayKey,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .fillMaxWidth(0.54f)
                    .height(72.dp),
            )
        }

        if (budgetTotal > 0L) {
            Spacer(Modifier.height(t.space2))
            ProgressBar(
                progress = (stats?.budgetPct ?: 0) / 100f,
                modifier = Modifier.fillMaxWidth(),
                color = if (overBudget) p.err else p.accent,
                thickness = 6.dp,
            )
            Spacer(Modifier.height(t.space0))
            Text(
                text = if (overBudget) "已超支 ${formatMoney(-budgetLeft)}" else "预算剩余 ${formatMoney(budgetLeft)}",
                style = t.fontXS.copy(fontSize = 10.sp),
                color = if (overBudget) p.err else p.textMid,
            )
        }
    }
}

/** 最近账目：透明背景、纵向循环滚动；条目不足时静态显示，不触发滚动。 */
@Composable
private fun RecentTicker(
    recent: List<FinTransaction>,
    todayKey: String,
    yesterdayKey: String,
    modifier: Modifier,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    if (recent.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(text = "还没有账目记录", style = t.fontXS, color = p.textLow)
        }
        return
    }

    val loop = recent + recent
    val listState = rememberLazyListState()
    LaunchedEffect(recent) {
        while (isActive) {
            delay(3_600L)
            val next = listState.firstVisibleItemIndex + 1
            runCatching {
                if (next >= recent.size) listState.scrollToItem(0)
                else listState.animateScrollToItem(next)
            }
        }
    }
    LazyColumn(
        state = listState,
        modifier = modifier,
        userScrollEnabled = false,
    ) {
        items(loop) { tx ->
            Row(
                modifier = Modifier.fillMaxWidth().height(36.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = recentTitle(tx),
                        style = t.fontXS.copy(fontSize = 12.sp),
                        color = p.textHi,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = recentSub(tx, todayKey, yesterdayKey),
                        style = t.fontXS.copy(fontSize = 10.sp),
                        color = p.textLow,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(t.space1))
                Text(
                    text = amountText(tx),
                    style = t.fontXS.copy(fontSize = 11.sp, fontFamily = t.moneyFont),
                    color = p.textMid,
                )
            }
        }
    }
}

// ---------------- 快捷操作 ----------------

@Composable
private fun QuickActionsCard(
    canOperateFinance: Boolean,
    onScan: () -> Unit,
    onAddTransaction: () -> Unit,
    onStocktake: () -> Unit,
    onAddShopping: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    LifeCard(modifier = Modifier.fillMaxWidth(), pad = t.space3) {
        Text(
            text = "快捷操作",
            style = t.fontMD.copy(fontWeight = FontWeight.Medium),
            color = p.textHi,
        )
        Spacer(Modifier.height(t.space3))
        Row(modifier = Modifier.fillMaxWidth()) {
            QuickAction(
                icon = Icons.Outlined.QrCodeScanner,
                label = "扫码入库",
                onClick = onScan,
                modifier = Modifier.weight(1f),
            )
            if (canOperateFinance) {
                QuickAction(
                    icon = Icons.Outlined.Add,
                    label = "记一笔",
                    primary = true,
                    onClick = onAddTransaction,
                    modifier = Modifier.weight(1f),
                )
            }
            QuickAction(
                icon = Icons.AutoMirrored.Outlined.FactCheck,
                label = "盘点",
                onClick = onStocktake,
                modifier = Modifier.weight(1f),
            )
            QuickAction(
                icon = Icons.Outlined.AddShoppingCart,
                label = "加购物项",
                onClick = onAddShopping,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun QuickAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(
        modifier = modifier
            .clip(Sk.shape(Sk.radiusInner))
            .skPressable(scaleTo = 0.96f, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SkIconBadge(
            icon = icon,
            tone = if (primary) p.accentInk else p.textMid,
            size = 52.dp,
            glyphSize = 23.dp,
            solid = false,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = label,
            style = SkType.sub.copy(fontWeight = FontWeight.Medium),
            color = if (primary) p.textHi else p.textMid,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

// ---------------- 库存 / 购物卡 ----------------

@Composable
private fun StatCard(
    modifier: Modifier,
    label: String,
    icon: ImageVector,
    value: String,
    unit: String,
    hint: String,
    alert: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    SkStat(
        modifier = modifier,
        label = label,
        value = value,
        unit = unit,
        sub = hint,
        icon = icon,
        tone = if (alert) p.err else null,
        onClick = onClick,
    )
}

// ---------------- 今日日程 ----------------

@Composable
private fun ScheduleCard(items: List<ScheduleItem>, onClick: () -> Unit) {
    val p = LocalPalette.current
    val t = DesignTokens
    LifeCard(modifier = Modifier.fillMaxWidth(), pad = t.space3, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "今日日程",
                style = SkType.title,
                color = p.textHi,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (items.isEmpty()) "暂无日程" else "${items.size} 项",
                style = t.fontXS,
                color = p.textMid,
            )
        }
        if (items.isEmpty()) {
            Spacer(Modifier.height(t.space2))
            Text(
                text = "无日程时按法定节假日、周末与调休规则显示",
                style = t.fontXS,
                color = p.textLow,
            )
            return@LifeCard
        }
        items.forEachIndexed { index, item ->
            Spacer(Modifier.height(if (index == 0) t.space2 else t.space1))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = t.fontMD.copy(fontWeight = FontWeight.Medium),
                        color = p.textHi,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = buildList {
                        if (item.timeText.isNotBlank()) add(item.timeText)
                        add(item.kindText)
                        if (item.canonicalRepeat == "yearly") add(item.repeatText)
                        if (item.note.isNotBlank()) add(item.note)
                    }.joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = t.fontXS,
                            color = p.textMid,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

// ---------------- 收支日历 ----------------

@Composable
private fun CalendarCard(
    month: String,
    stats: FinStats?,
    todayKey: String,
    onShiftMonth: (Int) -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    LifeCard(modifier = Modifier.fillMaxWidth(), pad = t.space3) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "收支日历",
                style = SkType.title,
                color = p.textHi,
                modifier = Modifier.weight(1f),
            )
            SkIconButton(
                icon = Icons.Rounded.ChevronLeft,
                contentDescription = "上个月",
                onClick = { onShiftMonth(-1) },
            )
            Text(
                text = monthText(month),
                style = SkType.sub,
                color = p.textMid,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(80.dp),
            )
            SkIconButton(
                icon = Icons.Rounded.ChevronRight,
                contentDescription = "下个月",
                onClick = { onShiftMonth(1) },
            )
        }
        Spacer(Modifier.height(t.space2))
        Row(modifier = Modifier.fillMaxWidth()) {
            listOf("一", "二", "三", "四", "五", "六", "日").forEach { w ->
                Text(
                    text = w,
                    style = t.fontXS.copy(fontSize = 10.sp),
                    color = p.textMid,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(t.space1))
        val cells = calendarCells(month, stats?.byDay ?: emptyList(), todayKey)
        cells.chunked(7).forEach { week ->
            Row(modifier = Modifier.fillMaxWidth().height(38.dp)) {
                week.forEach { cell ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(2.dp)
                            .background(
                                when {
                                    cell == null -> Color.Transparent
                                    cell.isToday -> p.accent.copy(alpha = 0.20f)
                                    cell.expense > 0L || cell.income > 0L -> p.bgGlass2.copy(alpha = 0.40f)
                                    else -> Color.Transparent
                                },
                                HyperStyle.shape(HyperStyle.shapeXs),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (cell != null) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = cell.day.toString(),
                                    style = t.fontXS.copy(fontSize = 11.sp, fontWeight = if (cell.isToday) FontWeight.Bold else FontWeight.Normal),
                                    color = if (cell.isToday) p.accentInk else p.textHi,
                                )
                                when {
                                    cell.expense > 0L -> Text(
                                        text = formatShortMoney(cell.expense),
                                        style = t.fontXS.copy(fontSize = 9.sp),
                                        color = p.textMid,
                                    )
                                    cell.income > 0L -> Text(
                                        text = "+${formatShortMoney(cell.income)}",
                                        style = t.fontXS.copy(fontSize = 9.sp),
                                        color = p.ok,
                                    )
                                }
                            }
                        }
                    }
                }
                // 末周不足 7 天补齐，保持列宽一致
                repeat(7 - week.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

// ---------------- 原生端既有入口（保留，不让还原后丢功能） ----------------

@Composable
private fun MoreEntriesCard(
    onMapClick: () -> Unit,
    onHomeCanvasClick: () -> Unit,
    onFloorplanClick: () -> Unit,
    onAutomationClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onBandClick: () -> Unit,
    onScheduleClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    LifeCard(modifier = Modifier.fillMaxWidth(), pad = t.space3) {
        Text(
            text = "更多功能",
            style = t.fontMD.copy(fontWeight = FontWeight.Medium),
            color = p.textHi,
        )
        Spacer(Modifier.height(t.space3))
        Row(modifier = Modifier.fillMaxWidth()) {
            MoreEntry(Icons.Outlined.Map, "地图", onMapClick, Modifier.weight(1f))
            MoreEntry(Icons.Outlined.Dashboard, "仪表盘", onHomeCanvasClick, Modifier.weight(1f))
            MoreEntry(Icons.Outlined.ViewInAr, "户型图", onFloorplanClick, Modifier.weight(1f))
            MoreEntry(Icons.Outlined.SmartToy, "自动化", onAutomationClick, Modifier.weight(1f))
            MoreEntry(Icons.Outlined.Settings, "设置", onSettingsClick, Modifier.weight(1f))
        }
        Spacer(Modifier.height(t.space2))
        Row(modifier = Modifier.fillMaxWidth()) {
            MoreEntry(Icons.Outlined.Event, "日程", onScheduleClick, Modifier.weight(1f))
            MoreEntry(Icons.Outlined.Watch, "手环", onBandClick, Modifier.weight(1f))
        }
    }
}

@Composable
private fun MoreEntry(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    Column(
        modifier = modifier
            .clip(Sk.shape(Sk.radiusInner))
            .skPressable(scaleTo = 0.96f, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SkIconBadge(icon = icon, tone = p.accentInk, size = 44.dp, glyphSize = 21.dp)
        Spacer(Modifier.height(7.dp))
        Text(
            text = label,
            style = SkType.sub,
            color = p.textMid,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

// ---------------- v2 卡片口径 ----------------

/** 生活页统一卡片：26dp 柔光表面 + 16dp 内边距（与消息/设备页同一套 Sk 组件） */
@Composable
private fun LifeCard(
    modifier: Modifier = Modifier,
    pad: androidx.compose.ui.unit.Dp = 16.dp,
    tint: androidx.compose.ui.graphics.Color? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    SkSurface(
        modifier = modifier,
        tint = tint,
        tintAlpha = 0.07f,
        contentPadding = PaddingValues(pad),
        onClick = onClick,
        content = content,
    )
}