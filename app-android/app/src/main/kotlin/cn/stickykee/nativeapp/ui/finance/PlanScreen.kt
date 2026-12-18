package cn.stickykee.nativeapp.ui.finance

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EventRepeat
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Savings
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.api.RecurringApi
import cn.stickykee.nativeapp.common.model.FinCategory
import cn.stickykee.nativeapp.common.model.FinRecurring
import cn.stickykee.nativeapp.common.model.FinRecurringInput
import cn.stickykee.nativeapp.common.model.FinStats
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.GlassConfirm
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.PillButton
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.components.ProgressBar
import cn.stickykee.nativeapp.ui.life.currentMonth
import cn.stickykee.nativeapp.ui.life.formatMoney
import cn.stickykee.nativeapp.ui.life.monthText
import cn.stickykee.nativeapp.ui.life.shiftMonth
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * 计划页（对齐 Web FinancePlanView）：月份切换 → 本月预算进度 → 分类预算进度 → 周期账单
 * （分类筛选 / 暂停启用 / 删除）。预算设置走「调整」进预算页，新增周期账单进周期账单页。
 */
@Composable
fun PlanScreen(
    api: FinanceApi,
    recurringApi: RecurringApi,
    onBudget: () -> Unit,
    onRecurring: () -> Unit,
    onBack: () -> Unit,
    showBack: Boolean = true,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val scope = rememberCoroutineScope()
    val today = remember { LocalDate.now() }

    var month by remember { mutableStateOf(currentMonth(today)) }
    var stats by remember { mutableStateOf<FinStats?>(null) }
    var categories by remember { mutableStateOf<List<FinCategory>>(emptyList()) }
    var recurring by remember { mutableStateOf<List<FinRecurring>>(emptyList()) }
    var filter by remember { mutableStateOf(0L) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<FinRecurring?>(null) }

    suspend fun load() {
        error = ""
        try {
            stats = api.stats(month)
            categories = runCatching { api.listCategories() }.getOrDefault(emptyList())
            recurring = recurringApi.listRecurring()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        } finally {
            loading = false
        }
    }

    LaunchedEffect(month) { load() }

    val flatCategories = remember(categories) {
        categories.flatMap { cat -> listOf(cat) + cat.children.orEmpty() }
    }
    val budgets = stats?.budgets?.filter { it.budget > 0L } ?: emptyList()
    val usedCategories = remember(recurring, flatCategories) {
        val used = recurring.mapNotNull { it.categoryId.takeIf { id -> id != 0L } }.toSet()
        flatCategories.filter { it.id in used }
    }
    val filteredRecurring = if (filter == 0L) recurring else recurring.filter { it.categoryId == filter }

    fun toggle(item: FinRecurring) {
        scope.launch {
            try {
                recurringApi.updateRecurring(
                    item.id,
                    FinRecurringInput(
                        name = item.name,
                        type = item.type,
                        amount = item.amount,
                        accountId = item.accountId,
                        categoryId = item.categoryId,
                        dayOfMonth = item.dayOfMonth,
                        enabled = !item.enabled,
                    ),
                )
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "操作失败"
            }
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = if (showBack) ScaffoldDefaults.contentWindowInsets else WindowInsets(0, 0, 0, 0),
        topBar = {
            GlassTopBar(
                title = "计划",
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
                actionsContent = {
                    IconButtonSlot(
                        icon = Icons.Outlined.Savings,
                        contentDescription = "预算设置",
                        onClick = onBudget,
                    )
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(t.space3),
            verticalArrangement = Arrangement.spacedBy(t.space2),
        ) {
            // 月份切换
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButtonSlot(
                        icon = Icons.Rounded.ChevronLeft,
                        contentDescription = "上个月",
                        onClick = { month = shiftMonth(month, -1) },
                    )
                    Text(
                        text = monthText(month),
                        style = t.fontSM.copy(color = p.textHi),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(120.dp),
                    )
                    IconButtonSlot(
                        icon = Icons.Rounded.ChevronRight,
                        contentDescription = "下个月",
                        onClick = { month = shiftMonth(month, 1) },
                    )
                    if (month != currentMonth(today)) {
                        Spacer(Modifier.width(t.space1))
                        Chip(
                            text = "本月",
                            selected = false,
                            tone = ChipTone.Accent,
                            onClick = { month = currentMonth(today) },
                        )
                    }
                }
            }

            if (error.isNotEmpty()) {
                item { Text(text = error, style = t.fontXS.copy(color = p.err)) }
            }

            // 本月预算
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "${monthText(month)}预算",
                            style = t.fontMD.copy(color = p.textHi),
                            modifier = Modifier.weight(1f),
                        )
                        Chip(text = "调整", selected = false, tone = ChipTone.Accent, onClick = onBudget)
                    }
                    Spacer(Modifier.height(t.space2))
                    val s = stats
                    if (s != null && s.budgetTotal > 0L) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = formatMoney(s.expense),
                                    style = t.fontXL.copy(
                                        fontSize = 26.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = t.moneyFont,
                                    ),
                                    color = p.textHi,
                                )
                                Spacer(Modifier.height(t.space0))
                                Text(
                                    text = "已用 / 预算 ${formatMoney(s.budgetTotal)}",
                                    style = t.fontXS.copy(color = p.textMid),
                                )
                            }
                            Text(
                                text = if (s.budgetLeft < 0L) "已超支 ${formatMoney(-s.budgetLeft)}"
                                else "剩余 ${formatMoney(s.budgetLeft)}",
                                style = t.fontXS.copy(color = if (s.budgetLeft < 0L) p.err else p.textMid),
                            )
                        }
                        Spacer(Modifier.height(t.space2))
                        ProgressBar(
                            progress = (s.budgetPct.coerceIn(0, 100)) / 100f,
                            modifier = Modifier.fillMaxWidth(),
                            color = if (s.budgetLeft < 0L) p.err else p.accent,
                            thickness = 8.dp,
                        )
                        Spacer(Modifier.height(t.space1))
                        Text(
                            text = "已用 ${s.budgetPct}%",
                            style = t.fontXS.copy(color = p.textMid),
                        )
                    } else {
                        Text(
                            text = if (loading) "加载中…" else "还没有设置本月预算，设置后可随时查看使用进度。",
                            style = t.fontXS.copy(color = p.textMid),
                        )
                        Spacer(Modifier.height(t.space2))
                        PrimaryButton(text = "设置预算", onClick = onBudget, fullWidth = false)
                    }
                }
            }

            // 分类预算进度
            if (budgets.isNotEmpty()) {
                item {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Text("分类预算进度", style = t.fontMD.copy(color = p.textHi))
                        Spacer(Modifier.height(t.space1))
                        budgets.forEach { b ->
                            Column(modifier = Modifier.fillMaxWidth().padding(vertical = t.space1)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = b.name,
                                        style = t.fontSM.copy(color = p.textHi),
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${formatMoney(b.spent)} / ${formatMoney(b.budget)}",
                                        style = t.fontXS.copy(
                                            color = if (b.left < 0L) p.err else p.textMid,
                                            fontFamily = t.moneyFont,
                                        ),
                                    )
                                }
                                Spacer(Modifier.height(t.space0))
                                ProgressBar(
                                    progress = (b.pct.coerceIn(0, 100)) / 100f,
                                    modifier = Modifier.fillMaxWidth(),
                                    color = if (b.left < 0L) p.err else p.accent,
                                    thickness = 6.dp,
                                )
                                Spacer(Modifier.height(t.space0))
                                Text(
                                    text = if (b.left < 0L) "超支 ${formatMoney(-b.left)}" else "剩余 ${formatMoney(b.left)}",
                                    style = t.fontXS.copy(fontSize = 10.sp, color = if (b.left < 0L) p.err else p.textMid),
                                )
                            }
                        }
                    }
                }
            }

            // 周期账单
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("周期账单", style = t.fontMD.copy(color = p.textHi), modifier = Modifier.weight(1f))
                        Chip(text = "新增", selected = false, tone = ChipTone.Accent, onClick = onRecurring)
                    }
                    if (recurring.isNotEmpty()) {
                        Spacer(Modifier.height(t.space1))
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(t.space1),
                        ) {
                            Chip(
                                text = "全部",
                                selected = filter == 0L,
                                tone = if (filter == 0L) ChipTone.Accent else ChipTone.Neutral,
                                onClick = { filter = 0L },
                            )
                            usedCategories.forEach { c ->
                                Chip(
                                    text = c.name,
                                    selected = filter == c.id,
                                    tone = if (filter == c.id) ChipTone.Accent else ChipTone.Neutral,
                                    onClick = { filter = if (filter == c.id) 0L else c.id },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(t.space1))
                    if (filteredRecurring.isEmpty()) {
                        Text(
                            text = if (recurring.isEmpty()) "暂无周期账单" else "该分类下暂无周期账单",
                            style = t.fontXS.copy(color = p.textMid),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = t.space2),
                        )
                    } else {
                        filteredRecurring.forEach { item ->
                            RecurringRow(
                                item = item,
                                categoryName = flatCategories.firstOrNull { it.id == item.categoryId }?.name.orEmpty(),
                                onToggle = { toggle(item) },
                                onDelete = { deleteTarget = item },
                            )
                        }
                    }
                }
            }
        }
    }

    deleteTarget?.let { target ->
        GlassConfirm(
            title = "删除周期账单",
            text = "删除周期账单「${target.name}」？",
            confirmText = "删除",
            dismissText = "取消",
            onConfirm = {
                deleteTarget = null
                scope.launch {
                    try {
                        recurringApi.deleteRecurring(target.id)
                        load()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e.message ?: "删除失败"
                    }
                }
            },
            onDismiss = { deleteTarget = null },
        )
    }
}

/** 周期账单行：图标 + 名称/金额信息 + 暂停启用 + 删除。 */
@Composable
private fun RecurringRow(
    item: FinRecurring,
    categoryName: String,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val meta = buildString {
        append(formatMoney(item.amount))
        append(" · 每月 ${item.dayOfMonth} 日")
        append(" · ")
        append(item.accountName.ifBlank { "账户已删除" })
        if (categoryName.isNotBlank()) append(" · $categoryName")
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = t.space1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(36.dp).background(p.bgGlass2, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (item.type == "income") Icons.Outlined.Payments else Icons.Outlined.EventRepeat,
                contentDescription = null,
                tint = p.textMid,
                modifier = Modifier.size(t.iconSizeSm),
            )
        }
        Spacer(Modifier.width(t.space2))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = item.name,
                    style = t.fontSM.copy(color = p.textHi),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (!item.enabled) {
                    Spacer(Modifier.width(t.space0))
                    Text(
                        text = "已暂停",
                        style = t.fontXS.copy(fontSize = 10.sp, color = p.textLow),
                    )
                }
            }
            Text(
                text = meta,
                style = t.fontXS.copy(fontSize = 10.sp, color = p.textMid),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(t.space1))
        PillButton(
            text = if (item.enabled) "暂停" else "启用",
            onClick = onToggle,
            selected = !item.enabled,
        )
        Spacer(Modifier.width(t.space1))
        IconButtonSlot(
            icon = Icons.Outlined.Delete,
            contentDescription = "删除",
            onClick = onDelete,
        )
    }
}
