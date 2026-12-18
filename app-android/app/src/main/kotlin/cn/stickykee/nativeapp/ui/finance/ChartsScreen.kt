package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.model.FinCatStat
import cn.stickykee.nativeapp.common.model.FinReportData
import cn.stickykee.nativeapp.common.model.FinReportFilter
import cn.stickykee.nativeapp.common.model.FinStats
import cn.stickykee.nativeapp.common.model.FinTransaction
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.ProgressBar
import cn.stickykee.nativeapp.ui.components.SecondaryButton
import cn.stickykee.nativeapp.ui.components.SegmentedControl
import cn.stickykee.nativeapp.ui.design.SkDateField
import cn.stickykee.nativeapp.ui.life.currentMonth
import cn.stickykee.nativeapp.ui.life.formatMoney
import cn.stickykee.nativeapp.ui.life.monthText
import cn.stickykee.nativeapp.ui.life.shiftMonth
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil

/**
 * 图表页（对齐 Web FinanceChartsView）：区间（周/月/年/自定义）× 收支 × 分类筛选，
 * 总额卡 + 收入/支出双线趋势 + 分类占比环图 + 分类列表 + 月度预算 + 已保存报表入口。
 * 点击趋势点 / 分类行弹出该时段流水明细。
 */
@Composable
fun ChartsScreen(
    api: FinanceApi,
    onOpenReports: () -> Unit,
    onBack: () -> Unit,
    showBack: Boolean = true,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val scope = rememberCoroutineScope()
    val today = remember { LocalDate.now() }

    var dim by remember { mutableStateOf("month") }
    var type by remember { mutableStateOf("expense") }
    var month by remember { mutableStateOf(currentMonth(today)) }
    var anchor by remember { mutableStateOf(today) }
    var customStart by remember { mutableStateOf(today.withDayOfMonth(1).toString()) }
    var customEnd by remember { mutableStateOf(today.toString()) }
    var selected by remember { mutableStateOf<CatSel?>(null) }
    var report by remember { mutableStateOf<FinReportData?>(null) }
    var filtered by remember { mutableStateOf<FinReportData?>(null) }
    var budgetStats by remember { mutableStateOf<FinStats?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf<DetailState?>(null) }

    val range = remember(dim, month, anchor, customStart, customEnd) {
        rangeOf(dim, month, anchor, customStart, customEnd)
    }

    // ===== 明细弹层 =====
    fun loadDetailPage() {
        val d = detail ?: return
        detail = d.copy(loading = true, error = "")
        scope.launch {
            try {
                val res = api.reportTransactions(d.filters, d.page, DETAIL_PAGE_SIZE)
                detail = detail?.copy(
                    items = res.items,
                    total = res.total,
                    totalPages = maxOf(1, ceil(res.total / DETAIL_PAGE_SIZE.toDouble()).toInt()),
                    loading = false,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                detail = detail?.copy(loading = false, error = e.message ?: "加载失败")
            }
        }
    }

    fun openDetail(title: String, subtitle: String, filters: FinReportFilter) {
        detail = DetailState(title = title, subtitle = subtitle, filters = filters)
        loadDetailPage()
    }

    fun categoryFilter(): FinReportFilter = FinReportFilter(
        categories = selected?.let { if (it.id != 0L) listOf(it.id) else emptyList() } ?: emptyList(),
        noCategory = selected?.id == 0L,
    )

    // ===== 数据加载 =====
    LaunchedEffect(dim, month, anchor, customStart, customEnd, type, selected) {
        val r = range ?: run {
            error = "日期格式应为 yyyy-MM-dd"
            return@LaunchedEffect
        }
        loading = true
        error = ""
        try {
            val base = FinReportFilter(start = r.start.toString(), end = r.end.toString(), types = listOf(type))
            val full = api.reportData(base)
            val cat = selected?.let {
                api.reportData(
                    base.copy(categories = if (it.id != 0L) listOf(it.id) else emptyList(), noCategory = it.id == 0L),
                )
            }
            report = full
            filtered = cat
            budgetStats = if (dim == "month") runCatching { api.stats(month) }.getOrNull() else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        } finally {
            loading = false
        }
    }

    val view = if (selected != null) filtered ?: FinReportData() else report ?: FinReportData()
    val total = if (type == "income") view.summary.income else view.summary.expense
    val count = view.summary.count
    val allCats = report?.byCategory ?: emptyList()
    val trendUnit = if (dim == "year" || (dim == "custom" && (range?.days ?: 0) > 62)) "month" else "day"
    val expenseSeries = remember(view, range, trendUnit, dim) {
        range?.let { buildSeries(view, it, trendUnit, anchor.year, dim, income = false) } ?: emptyList()
    }
    val incomeSeries = remember(view, range, trendUnit, dim) {
        range?.let { buildSeries(view, it, trendUnit, anchor.year, dim, income = true) } ?: emptyList()
    }
    val effDays = remember(range, today) {
        if (range == null) 1 else {
            val start = range.start
            when {
                start.isAfter(today) -> 1
                else -> {
                    val end = if (range.end.isBefore(today)) range.end else today
                    (ChronoUnit.DAYS.between(start, end).toInt() + 1).coerceAtLeast(1)
                }
            }
        }
    }
    val dailyAvg = total / effDays

    val dims = listOf("周", "月", "年", "自定义")
    val isCurrentPeriod = when (dim) {
        "week" -> mondayOf(today) == mondayOf(anchor)
        "year" -> anchor.year == today.year
        "custom" -> false
        else -> month == currentMonth(today)
    }

    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = if (showBack) ScaffoldDefaults.contentWindowInsets else WindowInsets(0, 0, 0, 0),
        topBar = {
            GlassTopBar(
                title = "图表",
                topAligned = !showBack,
                statusBarPadding = showBack, // 嵌在账本外壳时外层已让位；作为独立二级页时顶栏自己让位
                navigationContent = {
                    if (showBack) {
                        IconButtonSlot(
                            icon = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "返回",
                            onClick = onBack,
                        )
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(t.space3),
            verticalArrangement = Arrangement.spacedBy(t.space2),
        ) {
            item {
                SegmentedControl(
                    options = dims,
                    selectedIndex = dims.indexOf(
                        when (dim) {
                            "week" -> "周"
                            "year" -> "年"
                            "custom" -> "自定义"
                            else -> "月"
                        }
                    ),
                    onSelect = { idx ->
                        dim = when (idx) {
                            0 -> "week"
                            1 -> "month"
                            2 -> "year"
                            else -> "custom"
                        }
                        if (dim == "week") anchor = today
                        if (dim == "year") anchor = LocalDate.of(month.take(4).toIntOrNull() ?: today.year, 1, 1)
                        if (dim == "custom") {
                            val r = rangeOf("month", month, anchor, customStart, customEnd)
                            if (r != null) {
                                customStart = r.start.toString()
                                customEnd = r.end.toString()
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // 周期切换 / 自定义区间
            if (dim == "custom") {
                item {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                            SkDateField(
                                value = customStart,
                                onValueChange = { customStart = it },
                                placeholder = "开始日期",
                                modifier = Modifier.weight(1f),
                            )
                            SkDateField(
                                value = customEnd,
                                onValueChange = { customEnd = it },
                                placeholder = "结束日期",
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if ((range?.days ?: 0) > 62) {
                            Spacer(Modifier.height(t.space1))
                            Text("区间较长，趋势按「月」展示", style = t.fontXS.copy(color = p.textLow))
                        }
                    }
                }
            } else {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButtonSlot(
                            icon = Icons.Rounded.ChevronLeft,
                            contentDescription = "上一周期",
                            onClick = {
                                when (dim) {
                                    "week" -> anchor = anchor.minusDays(7)
                                    "year" -> anchor = anchor.minusYears(1)
                                    else -> month = shiftMonth(month, -1)
                                }
                            },
                        )
                        Text(
                            text = periodLabel(dim, month, anchor, range),
                            style = t.fontSM.copy(color = p.textHi),
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.width(150.dp),
                        )
                        IconButtonSlot(
                            icon = Icons.Rounded.ChevronRight,
                            contentDescription = "下一周期",
                            onClick = {
                                when (dim) {
                                    "week" -> anchor = anchor.plusDays(7)
                                    "year" -> anchor = anchor.plusYears(1)
                                    else -> month = shiftMonth(month, 1)
                                }
                            },
                        )
                        if (!isCurrentPeriod) {
                            Spacer(Modifier.width(t.space1))
                            Chip(
                                text = "本期",
                                selected = false,
                                tone = ChipTone.Accent,
                                onClick = {
                                    when (dim) {
                                        "week" -> anchor = today
                                        "year" -> anchor = LocalDate.of(today.year, 1, 1)
                                        else -> month = currentMonth(today)
                                    }
                                },
                            )
                        }
                    }
                }
            }

            item {
                SegmentedControl(
                    options = listOf("支出", "收入"),
                    selectedIndex = if (type == "income") 1 else 0,
                    onSelect = { idx ->
                        type = if (idx == 1) "income" else "expense"
                        selected = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // 分类筛选
            if (allCats.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(t.space1),
                    ) {
                        Chip(
                            text = "全部分类",
                            selected = selected == null,
                            tone = if (selected == null) ChipTone.Accent else ChipTone.Neutral,
                            onClick = { selected = null },
                        )
                        allCats.forEach { c ->
                            val on = selected?.id == c.categoryId
                            Chip(
                                text = c.name.ifBlank { "未分类" },
                                selected = on,
                                tone = if (on) ChipTone.Accent else ChipTone.Neutral,
                                onClick = { selected = if (on) null else CatSel(c.categoryId, c.name.ifBlank { "未分类" }) },
                            )
                        }
                    }
                }
            }

            // 总额
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = (selected?.let { "${it.name} · " } ?: "") + if (type == "income") "总收入" else "总支出",
                            style = t.fontXS.copy(color = p.textMid),
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (selected != null) {
                            Chip(
                                text = "明细",
                                selected = false,
                                onClick = {
                                    val sel = selected ?: return@Chip
                                    val row = allCats.firstOrNull { it.categoryId == sel.id }
                                        ?: FinCatStat(categoryId = sel.id, name = sel.name, amount = total)
                                    openCategoryDetail(
                                        row = row,
                                        range = range ?: return@Chip,
                                        type = type,
                                        onOpen = ::openDetail,
                                    )
                                },
                            )
                            Spacer(Modifier.width(t.space1))
                            Chip(
                                text = "清除",
                                selected = false,
                                onClick = { selected = null },
                            )
                        }
                    }
                    Spacer(Modifier.height(t.space1))
                    Text(
                        text = formatMoney(total),
                        style = t.fontXL.copy(
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = t.moneyFont,
                        ),
                        color = if (type == "income") p.ok else p.textHi,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(t.space1))
                    Text(
                        text = "日均 ${formatMoney(dailyAvg)} · 共 $count 笔 · $effDays 天",
                        style = t.fontXS.copy(color = p.textMid),
                    )
                }
            }

            if (error.isNotEmpty()) {
                item { Text(text = error, style = t.fontXS.copy(color = p.err)) }
            }
            if (loading && report == null) {
                item {
                    Text(
                        text = "加载中…",
                        style = t.fontXS.copy(color = p.textMid),
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )
                }
            }

            // 趋势
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = (selected?.let { "${it.name} · " } ?: "") +
                                (if (trendUnit == "month") "月度趋势" else "每日趋势"),
                            style = t.fontMD.copy(color = p.textHi),
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        LegendDot(color = p.accent, label = "支出")
                        Spacer(Modifier.width(t.space1))
                        LegendDot(color = p.ok, label = "收入")
                    }
                    Spacer(Modifier.height(t.space1))
                    if (expenseSeries.isEmpty() && incomeSeries.isEmpty()) {
                        Text(
                            text = "暂无趋势数据",
                            style = t.fontXS.copy(color = p.textMid),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = t.space3),
                        )
                    } else {
                        TrendChart(
                            expense = expenseSeries,
                            income = incomeSeries,
                            onPoint = { index, kind ->
                                val pts = if (kind == "income") incomeSeries else expenseSeries
                                val pt = pts.getOrNull(index) ?: return@TrendChart
                                val cf = categoryFilter()
                                val title = pt.title + (selected?.let { " · ${it.name}" } ?: "")
                                openDetail(
                                    title = title,
                                    subtitle = "${pt.start} ~ ${pt.end} · ${if (kind == "income") "收入" else "支出"}",
                                    filters = FinReportFilter(
                                        start = pt.start,
                                        end = pt.end,
                                        types = listOf(kind),
                                        categories = cf.categories,
                                        noCategory = cf.noCategory,
                                    ),
                                )
                            },
                        )
                        Spacer(Modifier.height(t.space0))
                        Text("点击图形查看明细", style = t.fontXS.copy(fontSize = 10.sp, color = p.textLow))
                    }
                }
            }

            // 分类占比
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "分类" + if (type == "income") "收入" else "支出",
                        style = t.fontMD.copy(color = p.textHi),
                    )
                    Spacer(Modifier.height(t.space1))
                    if (allCats.isEmpty()) {
                        Text(
                            text = "当前区间暂无" + if (type == "income") "收入" else "支出",
                            style = t.fontXS.copy(color = p.textMid),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = t.space3),
                        )
                    } else {
                        val rows = allCats.take(8)
                        val colors = segmentColors()
                        DonutChart(
                            rows = rows,
                            colors = colors,
                            selectedId = selected?.id,
                            centerTitle = selected?.name ?: "分类",
                            centerValue = selected?.let { sel ->
                                allCats.firstOrNull { it.categoryId == sel.id }?.percent?.toInt()?.toString()?.plus("%")
                                    ?: ""
                            } ?: "${allCats.size} 类",
                            onSelect = { row ->
                                val id = row.categoryId
                                selected = if (selected?.id == id) null else CatSel(id, row.name.ifBlank { "未分类" })
                            },
                            modifier = Modifier.fillMaxWidth().padding(vertical = t.space2),
                        )
                        Spacer(Modifier.height(t.space1))
                        rows.forEachIndexed { i, row ->
                            CategoryRow(
                                row = row,
                                color = colors[i % colors.size],
                                selected = selected?.id == row.categoryId,
                                onClick = {
                                    selected = CatSel(row.categoryId, row.name.ifBlank { "未分类" })
                                    range?.let {
                                        openCategoryDetail(row = row, range = it, type = type, onOpen = ::openDetail)
                                    }
                                },
                            )
                        }
                    }
                }
            }

            // 月度预算
            val budget = budgetStats
            if (dim == "month" && budget != null && budget.budgetTotal > 0L) {
                item {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("本月预算", style = t.fontXS.copy(color = p.textMid), modifier = Modifier.weight(1f))
                            Text(
                                text = "已用 ${formatMoney(budget.expense)} / ${formatMoney(budget.budgetTotal)}",
                                style = t.fontXS.copy(color = p.textMid),
                            )
                        }
                        Spacer(Modifier.height(t.space1))
                        ProgressBar(
                            progress = (budget.budgetPct.coerceIn(0, 100)) / 100f,
                            modifier = Modifier.fillMaxWidth(),
                            color = if (budget.budgetLeft < 0L) p.err else p.accent,
                            thickness = 8.dp,
                        )
                        Spacer(Modifier.height(t.space1))
                        Text(
                            text = if (budget.budgetLeft < 0L) "已超支 ${formatMoney(-budget.budgetLeft)}"
                            else "剩余 ${formatMoney(budget.budgetLeft)}",
                            style = t.fontXS.copy(color = if (budget.budgetLeft < 0L) p.err else p.textMid),
                        )
                    }
                }
            }

            // 已保存报表入口
            item {
                GlassCard(modifier = Modifier.fillMaxWidth(), onClick = onOpenReports) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.Bookmarks,
                            contentDescription = null,
                            tint = p.textMid,
                            modifier = Modifier.size(t.iconSize),
                        )
                        Spacer(Modifier.width(t.space2))
                        Text("已保存报表", style = t.fontMD.copy(color = p.textHi), modifier = Modifier.weight(1f))
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = p.textLow,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }

    // 明细弹层
    detail?.let { d ->
        GlassSheet(
            title = d.title,
            onDismissRequest = { detail = null },
            scrollableContent = true,
        ) {
            Text(text = d.subtitle, style = DesignTokens.fontXS.copy(color = p.textMid))
            Spacer(Modifier.height(DesignTokens.space2))
            Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.space2)) {
                StatBox(label = "合计", value = formatMoney(d.items.sumOf { it.amount }), modifier = Modifier.weight(1f))
                StatBox(label = "笔数", value = "${d.total} 笔", modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(DesignTokens.space2))
            when {
                d.loading -> Text("加载中…", style = DesignTokens.fontXS.copy(color = LocalPalette.current.textMid))
                d.error.isNotEmpty() -> Text(d.error, style = DesignTokens.fontXS.copy(color = LocalPalette.current.err))
                d.items.isEmpty() -> Text(
                    "该时间段内暂无记录",
                    style = DesignTokens.fontXS.copy(color = LocalPalette.current.textMid),
                )
                else -> d.items.forEach { tx -> DetailTxRow(tx = tx, isIncome = d.filters.types.firstOrNull() == "income") }
            }
            if (!d.loading && d.totalPages > 1) {
                Spacer(Modifier.height(DesignTokens.space2))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(DesignTokens.space2)) {
                    SecondaryButton(
                        text = "上一页",
                        onClick = {
                            if (d.page > 1) {
                                detail = d.copy(page = d.page - 1)
                                loadDetailPage()
                            }
                        },
                        enabled = d.page > 1,
                        fullWidth = false,
                        modifier = Modifier.weight(1f),
                    )
                    Text("${d.page} / ${d.totalPages}", style = DesignTokens.fontXS.copy(color = LocalPalette.current.textMid))
                    SecondaryButton(
                        text = "下一页",
                        onClick = {
                            if (d.page < d.totalPages) {
                                detail = d.copy(page = d.page + 1)
                                loadDetailPage()
                            }
                        },
                        enabled = d.page < d.totalPages,
                        fullWidth = false,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

// ==================== 内部类型与纯函数 ====================

private const val DETAIL_PAGE_SIZE = 20

/** 选中的分类（id=0 表示未分类）。 */
private data class CatSel(val id: Long, val name: String)

/** 统计区间（含首尾）。 */
private data class Range(val start: LocalDate, val end: LocalDate) {
    val days: Int get() = (ChronoUnit.DAYS.between(start, end).toInt() + 1).coerceAtLeast(1)
}

/** 趋势上的一个点：短标签 + 完整标题 + 该点覆盖的日期区间。 */
private data class TrendPoint(
    val label: String,
    val title: String,
    val value: Long,
    val start: String,
    val end: String,
)

private data class DetailState(
    val title: String,
    val subtitle: String,
    val filters: FinReportFilter,
    val page: Int = 1,
    val totalPages: Int = 1,
    val total: Int = 0,
    val items: List<FinTransaction> = emptyList(),
    val loading: Boolean = true,
    val error: String = "",
)

private fun mondayOf(d: LocalDate): LocalDate = d.minusDays((d.dayOfWeek.value - 1).toLong())

/** 维度 → 统计区间；自定义日期非法时返回 null。 */
private fun rangeOf(dim: String, month: String, anchor: LocalDate, customStart: String, customEnd: String): Range? =
    when (dim) {
        "week" -> {
            val s = mondayOf(anchor)
            Range(s, s.plusDays(6))
        }
        "year" -> Range(LocalDate.of(anchor.year, 1, 1), LocalDate.of(anchor.year, 12, 31))
        "custom" -> {
            val s = runCatching { LocalDate.parse(customStart) }.getOrNull()
            val e = runCatching { LocalDate.parse(customEnd) }.getOrNull()
            when {
                s == null || e == null -> null
                e.isBefore(s) -> Range(s, s)
                else -> Range(s, e)
            }
        }
        else -> {
            val ym = runCatching { YearMonth.parse(month) }.getOrNull() ?: YearMonth.now()
            Range(ym.atDay(1), ym.atEndOfMonth())
        }
    }

/** 周期标签：月=2026年12月 / 年=2026年 / 周与自定义=区间文字。 */
private fun periodLabel(dim: String, month: String, anchor: LocalDate, range: Range?): String = when (dim) {
    "year" -> "${anchor.year}年"
    "week", "custom" -> range?.let { r ->
        val sameYear = r.start.year == r.end.year
        val left = "${if (sameYear) "" else r.start.year.toString() + "年"}${r.start.monthValue}月${r.start.dayOfMonth}日"
        "$left - ${r.end.monthValue}月${r.end.dayOfMonth}日"
    } ?: "自定义区间"
    else -> monthText(month)
}

/** 组装趋势序列：年/长区间按月，其余按日；服务端已补零值。 */
private fun buildSeries(
    data: FinReportData,
    range: Range,
    unit: String,
    year: Int,
    dim: String,
    income: Boolean,
): List<TrendPoint> {
    if (unit == "month") {
        if (dim == "year") {
            val map = data.byMonth.associateBy { it.month }
            return (1..12).map { m ->
                val key = "$year-${m.toString().padStart(2, '0')}"
                val row = map[key]
                TrendPoint(
                    label = "${m}月",
                    title = "${year}年${m}月",
                    value = if (income) row?.income ?: 0L else row?.expense ?: 0L,
                    start = "$key-01",
                    end = runCatching { YearMonth.parse(key).atEndOfMonth().toString() }.getOrDefault("$key-01"),
                )
            }
        }
        return data.byMonth.map { row ->
            val ym = runCatching { YearMonth.parse(row.month) }.getOrNull()
            TrendPoint(
                label = "${ym?.monthValue ?: 0}月",
                title = monthText(row.month),
                value = if (income) row.income else row.expense,
                start = "${row.month}-01",
                end = ym?.atEndOfMonth()?.toString() ?: "${row.month}-01",
            )
        }
    }
    val map = data.byDay.associateBy { it.day }
    val points = mutableListOf<TrendPoint>()
    var d = range.start
    while (!d.isAfter(range.end)) {
        val key = d.toString()
        val row = map[key]
        points += TrendPoint(
            label = "${d.monthValue}/${d.dayOfMonth}",
            title = "${d.year}年${d.monthValue}月${d.dayOfMonth}日",
            value = if (income) row?.income ?: 0L else row?.expense ?: 0L,
            start = key,
            end = key,
        )
        d = d.plusDays(1)
    }
    return points
}

/** 分类行点击：按分类 + 当前区间/类型打开明细。 */
private fun openCategoryDetail(
    row: FinCatStat,
    range: Range,
    type: String,
    onOpen: (String, String, FinReportFilter) -> Unit,
) {
    val id = row.categoryId
    onOpen(
        row.name.ifBlank { "未分类" },
        "${range.start} ~ ${range.end} · ${if (type == "income") "收入" else "支出"}",
        FinReportFilter(
            start = range.start.toString(),
            end = range.end.toString(),
            types = listOf(type),
            categories = if (id != 0L) listOf(id) else emptyList(),
            noCategory = id == 0L,
        ),
    )
}

@Composable
private fun segmentColors(): List<Color> {
    val p = LocalPalette.current
    return remember(p) { listOf(p.accent, p.ok, p.info, p.warn, p.err) }
}

// ==================== 子组件 ====================

@Composable
private fun LegendDot(color: Color, label: String) {
    val p = LocalPalette.current
    val t = DesignTokens
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, androidx.compose.foundation.shape.CircleShape))
        Spacer(Modifier.width(t.space0))
        Text(label, style = t.fontXS.copy(fontSize = 10.sp, color = p.textMid))
    }
}

/** 双线趋势图：支出 / 收入，点击数据点查看该时段明细。 */
@Composable
private fun TrendChart(
    expense: List<TrendPoint>,
    income: List<TrendPoint>,
    onPoint: (Int, String) -> Unit,
) {
    val p = LocalPalette.current
    val n = maxOf(expense.size, income.size)
    val max = maxOf(1L, expense.maxOfOrNull { it.value } ?: 0L, income.maxOfOrNull { it.value } ?: 0L)
    val accent = p.accent
    val okColor = p.ok
    val hairline = p.hairline

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(170.dp)
            .pointerInput(n, max, expense, income) {
                detectTapGestures { off ->
                    if (n <= 0) return@detectTapGestures
                    val padPx = 8.dp.toPx()
                    val usable = size.width - padPx * 2
                    val idx = if (n == 1) 0 else (((off.x - padPx) / (usable / (n - 1))).toInt()).coerceIn(0, n - 1)
                    fun yOf(v: Long): Float =
                        size.height - padPx - (v.toFloat() / max) * (size.height - padPx * 2)
                    val eY = yOf(expense.getOrNull(idx)?.value ?: 0L)
                    val iY = yOf(income.getOrNull(idx)?.value ?: 0L)
                    onPoint(idx, if (abs(off.y - eY) <= abs(off.y - iY)) "expense" else "income")
                }
            },
    ) {
        val pad = 8.dp.toPx()
        val usable = size.width - pad * 2
        fun xOf(i: Int): Float = if (n <= 1) size.width / 2f else pad + i * usable / (n - 1)
        fun yOf(v: Long): Float = size.height - pad - (v.toFloat() / max) * (size.height - pad * 2)

        drawLine(
            color = hairline,
            start = Offset(0f, size.height - pad),
            end = Offset(size.width, size.height - pad),
            strokeWidth = 1.dp.toPx(),
        )

        fun drawLineSeries(series: List<TrendPoint>, color: Color) {
            if (series.isEmpty()) return
            val path = Path()
            series.forEachIndexed { i, pt ->
                val x = xOf(i)
                val y = yOf(pt.value)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(
                path = path,
                color = color,
                style = Stroke(
                    width = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
            if (series.size <= 32) {
                series.forEachIndexed { i, pt ->
                    drawCircle(color = color, radius = 2.6.dp.toPx(), center = Offset(xOf(i), yOf(pt.value)))
                }
            }
        }

        drawLineSeries(expense, accent)
        drawLineSeries(income, okColor)
    }
}

/** 分类占比环图：点击扇区切换筛选。 */
@Composable
private fun DonutChart(
    rows: List<FinCatStat>,
    colors: List<Color>,
    selectedId: Long?,
    centerTitle: String,
    centerValue: String,
    onSelect: (FinCatStat) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val sum = rows.sumOf { it.amount }.coerceAtLeast(1L)
    Box(modifier = modifier.height(180.dp), contentAlignment = Alignment.Center) {
        Canvas(
            modifier = Modifier
                .size(170.dp)
                .pointerInput(rows, selectedId) {
                    detectTapGestures { off ->
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val dx = off.x - cx
                        val dy = off.y - cy
                        val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                        val outer = size.width / 2f
                        if (dist > outer || dist < outer * 0.45f) return@detectTapGestures
                        var deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                        deg = (deg + 90f + 360f) % 360f
                        var acc = 0f
                        rows.forEach { row ->
                            val sweep = row.amount.toFloat() / sum * 360f
                            if (deg >= acc && deg < acc + sweep) {
                                onSelect(row)
                                return@detectTapGestures
                            }
                            acc += sweep
                        }
                    }
                },
        ) {
            val stroke = 16.dp.toPx()
            val inset = stroke / 2f
            drawArc(
                color = p.segmentTrack,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(size.width - stroke, size.height - stroke),
                style = Stroke(width = stroke),
            )
            var start = -90f
            rows.forEachIndexed { i, row ->
                val sweep = row.amount.toFloat() / sum * 360f
                val on = selectedId == row.categoryId
                drawArc(
                    color = colors[i % colors.size].copy(alpha = if (selectedId != null && !on) 0.28f else 1f),
                    startAngle = start,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - stroke, size.height - stroke),
                    style = Stroke(width = if (on) stroke + 3.dp.toPx() else stroke),
                )
                start += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = centerTitle,
                style = t.fontXS.copy(fontSize = 10.sp, color = p.textMid),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(96.dp),
                textAlign = TextAlign.Center,
            )
            Text(
                text = centerValue,
                style = t.fontMD.copy(fontWeight = FontWeight.SemiBold, fontFamily = t.moneyFont),
                color = p.textHi,
            )
        }
    }
}

/** 分类行：色点 + 名称 + 金额/占比 + 进度条。 */
@Composable
private fun CategoryRow(
    row: FinCatStat,
    color: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = t.space1, vertical = t.space1),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(color, androidx.compose.foundation.shape.CircleShape))
            Spacer(Modifier.width(t.space1))
            Text(
                text = row.name.ifBlank { "未分类" },
                style = t.fontSM.copy(color = if (selected) p.accentInk else p.textHi),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${formatMoney(row.amount)} · ${row.percent.toInt()}%",
                style = t.fontXS.copy(color = p.textMid, fontFamily = t.moneyFont),
            )
        }
        Spacer(Modifier.height(t.space0))
        ProgressBar(
            progress = (row.percent.coerceIn(0.0, 100.0) / 100.0).toFloat(),
            modifier = Modifier.fillMaxWidth(),
            color = color,
            thickness = 6.dp,
        )
    }
}

@Composable
private fun StatBox(label: String, value: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(
        modifier = modifier
            .background(p.bgGlass2, cn.stickykee.nativeapp.ui.theme.HyperStyle.shape(t.radiusChip))
            .padding(t.space2),
    ) {
        Text(label, style = t.fontXS.copy(fontSize = 10.sp, color = p.textMid))
        Spacer(Modifier.height(t.space0))
        Text(value, style = t.fontMD.copy(color = p.textHi, fontFamily = t.moneyFont), maxLines = 1)
    }
}

/** 明细行：方向图标 + 备注/分类 + 时间，右侧金额。 */
@Composable
private fun DetailTxRow(tx: FinTransaction, isIncome: Boolean) {
    val p = LocalPalette.current
    val t = DesignTokens
    val whenText = if (tx.occurredAt.length >= 16) tx.occurredAt.substring(5, 16).replace('T', ' ') else tx.occurredAt
    val meta = listOfNotNull(
        whenText.takeIf { it.isNotBlank() },
        tx.categoryName.takeIf { it.isNotBlank() },
        tx.accountName.takeIf { it.isNotBlank() },
    ).joinToString(" · ")
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = t.space1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = tx.note.ifBlank { tx.categoryName.ifBlank { if (isIncome) "收入" else "支出" } },
                style = t.fontSM.copy(color = p.textHi),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = meta,
                style = t.fontXS.copy(fontSize = 10.sp, color = p.textLow),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(t.space2))
        Text(
            text = formatMoney(tx.amount),
            style = t.fontSM.copy(
                color = if (isIncome) p.ok else p.textHi,
                fontFamily = t.moneyFont,
                fontWeight = FontWeight.SemiBold,
            ),
        )
    }
}
