package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import cn.stickykee.nativeapp.ui.life.formatMoney
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.api.RecurringApi
import cn.stickykee.nativeapp.common.model.FinAccount
import cn.stickykee.nativeapp.common.model.FinCategory
import cn.stickykee.nativeapp.common.model.FinRecurring
import cn.stickykee.nativeapp.common.model.FinRecurringInput
import cn.stickykee.nativeapp.service.DailyNotifyScheduler
import cn.stickykee.nativeapp.service.NativePrefs
import cn.stickykee.nativeapp.service.NotifySummaries
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.EmptyState
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.GlassField
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.ListItemRow
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.components.SecondaryButton
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch





@Composable
fun RecurringScreen(
    recurringApi: RecurringApi,
    financeApi: FinanceApi, // 拉账户/分类下拉选项
    onBack: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val context = LocalContext.current
    val scope = rememberCoroutineScope() // 事件里调 suspend 用
    val items = remember { mutableStateOf<List<FinRecurring>>(emptyList()) } // 周期账单列表
    val accounts = remember { mutableStateOf<List<FinAccount>>(emptyList()) } // 账户（下拉用）
    val categories = remember { mutableStateOf<List<FinCategory>>(emptyList()) } // 分类（下拉用）
    val loading = remember { mutableStateOf(true) }
    val error = remember { mutableStateOf<String?>(null) }
    val showSheet = remember { mutableStateOf(false) }
    val editingItem = remember { mutableStateOf<FinRecurring?>(null) }
    val deleteTarget = remember { mutableStateOf<FinRecurring?>(null) }

    // 表单状态
    val name = remember { mutableStateOf("") }
    val type = remember { mutableStateOf("expense") }
    val amountYuan = remember { mutableStateOf("") }
    val accountId = remember { mutableStateOf<Long?>(null) }
    val categoryId = remember { mutableStateOf<Long?>(null) }
    val dayOfMonth = remember { mutableStateOf("1") }
    val enabled = remember { mutableStateOf(true) }
    val showAccountMenu = remember { mutableStateOf(false) }
    val showCategoryMenu = remember { mutableStateOf(false) }

    // 拉周期账单列表
    suspend fun load() {
        loading.value = true
        error.value = null
        try {
            items.value = recurringApi.listRecurring()
            // 顺手把「3 天内到期」摘要写进本地：后台账单提醒 Receiver 直接读这份正文
            NativePrefs.setBillReminderSummary(
                context,
                NotifySummaries.billSummary(items.value),
            )
            DailyNotifyScheduler.apply(context)
        } catch (e: Exception) {
            error.value = e.message ?: "加载周期账单失败"
        } finally {
            loading.value = false
        }
    }

    LaunchedEffect(Unit) {
        load()
        // 同时拉账户/分类供弹窗下拉
        try {
            accounts.value = financeApi.listAccounts()
            categories.value = financeApi.listCategories()
        } catch (_: Exception) {
            // 账户/分类拉取失败不阻塞主列表
        }
    }

    // 打开弹窗时初始化表单
    LaunchedEffect(showSheet.value) {
        if (showSheet.value) {
            val item = editingItem.value
            name.value = item?.name ?: ""
            type.value = item?.type ?: "expense"
            amountYuan.value = formatFenToYuan(item?.amount ?: 0L)
            accountId.value = item?.accountId?.takeIf { it != 0L }
            categoryId.value = item?.categoryId?.takeIf { it != 0L }
            dayOfMonth.value = item?.dayOfMonth?.toString() ?: "1"
            enabled.value = item?.enabled ?: true
            showAccountMenu.value = false
            showCategoryMenu.value = false
        }
    }

    val accountName = accountId.value?.let { id -> accounts.value.find { it.id == id }?.name } ?: "选择账户"
    val categoryName = categoryId.value?.let { id -> categories.value.find { it.id == id }?.name } ?: "选择分类"

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = "周期账单",
                navigationContent = {
                    IconButtonSlot(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回",
                        onClick = onBack,
                    )
                },
                actionsContent = {
                    IconButtonSlot(
                        icon = Icons.Outlined.Add,
                        contentDescription = "新增周期账单",
                        onClick = {
                            editingItem.value = null
                            showSheet.value = true
                        },
                    )
                },
            )
        },
    ) { padding ->
        when {
            loading.value -> Box(Modifier.fillMaxSize().padding(padding)) {
                Text(
                    text = "加载中…",
                    style = t.fontMD.copy(color = p.textMid),
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            error.value != null -> Box(Modifier.fillMaxSize().padding(padding)) {
                EmptyState(
                    title = "加载失败",
                    hint = error.value!!,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            items.value.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding)) {
                EmptyState(
                    title = "暂无周期账单",
                    hint = "点右上角新增",
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(t.space3),
                verticalArrangement = Arrangement.spacedBy(t.space1),
            ) {
                items(items.value, key = { it.id }) { item ->
                    RecurringCard(
                        item = item,
                        onEdit = {
                            editingItem.value = item
                            showSheet.value = true
                        },
                        onToggle = {
                            scope.launch {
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
                            }
                        },
                        onDelete = { deleteTarget.value = item },
                    )
                }
            }
        }
    }

    // 新增/编辑弹窗
    if (showSheet.value) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(t.space3),
        ) {
            GlassField(
                value = name.value,
                onValueChange = { name.value = it },
                placeholder = "名称",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(t.space2))

            // 类型 Tab
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(t.space1),
            ) {
                Chip(
                    text = "支出",
                    selected = type.value == "expense",
                    onClick = { type.value = "expense" },
                    tone = if (type.value == "expense") ChipTone.Accent else ChipTone.Neutral,
                    modifier = Modifier.weight(1f),
                )
                Chip(
                    text = "收入",
                    selected = type.value == "income",
                    onClick = { type.value = "income" },
                    tone = if (type.value == "income") ChipTone.Ok else ChipTone.Neutral,
                    modifier = Modifier.weight(1f),
                )
                Chip(
                    text = "转账",
                    selected = type.value == "transfer",
                    onClick = { type.value = "transfer" },
                    tone = if (type.value == "transfer") ChipTone.Warn else ChipTone.Neutral,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(t.space2))

            // 金额
            GlassField(
                value = amountYuan.value,
                onValueChange = { amountYuan.value = it.filter { c -> c.isDigit() || c == '.' } },
                placeholder = "金额（元）",
                keyboardType = KeyboardType.Decimal,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(t.space2))

            // 账户选择
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = accountName,
                        style = t.fontMD.copy(color = p.textHi),
                        modifier = Modifier.weight(1f),
                    )
                    IconButtonSlot(
                        icon = Icons.Outlined.KeyboardArrowDown,
                        contentDescription = "选择账户",
                        onClick = { showAccountMenu.value = true },
                    )
                }
            }
            if (showAccountMenu.value) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    accounts.value.forEach { acc ->
                        ListItemRow(
                            title = acc.name,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                accountId.value = acc.id
                                showAccountMenu.value = false
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.height(t.space2))

            // 分类选择（按 type 过滤）
            if (type.value != "transfer") {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = categoryName,
                            style = t.fontMD.copy(color = p.textHi),
                            modifier = Modifier.weight(1f),
                        )
                        IconButtonSlot(
                            icon = Icons.Outlined.KeyboardArrowDown,
                            contentDescription = "选择分类",
                            onClick = { showCategoryMenu.value = true },
                        )
                    }
                }
                if (showCategoryMenu.value) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        categories.value
                            .filter { it.type == type.value }
                            .forEach { cat ->
                                ListItemRow(
                                    title = cat.name,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        categoryId.value = cat.id
                                        showCategoryMenu.value = false
                                    },
                                )
                            }
                    }
                }
                Spacer(Modifier.height(t.space2))
            }

            // 每月几号：滑动选，不打字
            Text("每月几号", style = t.fontXS.copy(color = p.textMid))
            Spacer(Modifier.height(t.space1))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(t.space1),
            ) {
                (1..31).forEach { day ->
                    val selected = dayOfMonth.value.toIntOrNull() == day
                    Chip(
                        text = day.toString(),
                        selected = selected,
                        onClick = { dayOfMonth.value = day.toString() },
                        tone = if (selected) ChipTone.Accent else ChipTone.Neutral,
                        modifier = Modifier.width(44.dp),
                    )
                }
            }
            Spacer(Modifier.height(t.space2))

            // 启用开关
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Chip(
                    text = if (enabled.value) "已启用" else "已停用",
                    selected = enabled.value,
                    onClick = { enabled.value = !enabled.value },
                    tone = if (enabled.value) ChipTone.Ok else ChipTone.Err,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(t.space3))

            // 保存按钮
            PrimaryButton(
                text = "保存",
                onClick = {
                    scope.launch {
                        if (name.value.isBlank() || accountId.value == null) return@launch
                        val input = FinRecurringInput(
                            name = name.value.trim(),
                            type = type.value,
                            amount = yuanToFen(amountYuan.value),
                            accountId = accountId.value!!,
                            categoryId = categoryId.value ?: 0L,
                            dayOfMonth = dayOfMonth.value.toIntOrNull() ?: 1,
                            enabled = enabled.value,
                        )
                        val item = editingItem.value
                        if (item == null) {
                            recurringApi.createRecurring(input)
                        } else {
                            recurringApi.updateRecurring(item.id, input)
                        }
                        showSheet.value = false
                        load()
                    }
                },
                enabled = name.value.isNotBlank() && accountId.value != null,
                loading = false,
                fullWidth = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    // 删除确认弹窗
    deleteTarget.value?.let { target ->
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "删除周期账单",
                    style = t.fontLG.copy(color = p.textHi),
                )
                Spacer(Modifier.height(t.space1))
                Text(
                    text = "删除周期账单 ${target.name}？",
                    style = t.fontMD.copy(color = p.textMid),
                )
                Spacer(Modifier.height(t.space2))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    SecondaryButton(
                        text = "取消",
                        onClick = { deleteTarget.value = null },
                        enabled = true,
                        loading = false,
                        fullWidth = false,
                    )
                    Spacer(Modifier.width(t.space1))
                    PrimaryButton(
                        text = "删除",
                        onClick = {
                            deleteTarget.value = null
                            scope.launch {
                                recurringApi.deleteRecurring(target.id)
                                load()
                            }
                        },
                        enabled = true,
                        loading = false,
                        fullWidth = false,
                    )
                }
            }
        }
    }
}

/** 单个周期账单卡片。 */
@Composable
private fun RecurringCard(
    item: FinRecurring,
    onEdit: () -> Unit,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        // 两行布局：名称与金额同一行（名称可省略号），操作按钮独占第二行右侧，
        // 避免「文本列 + 金额 + 3 个按钮」挤在一行把副标题压到折行。
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = item.name,
                        style = t.fontLG.copy(color = p.textHi),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (!item.enabled) {
                        Spacer(Modifier.width(t.space1))
                        Text(
                            text = "已停用",
                            style = t.fontXS.copy(color = p.textLow),
                        )
                    }
                }
                Spacer(Modifier.width(t.space2))
                Text(
                    text = formatMoney(item.amount),
                    style = t.fontLG.copy(
                        color = when (item.type) {
                            "expense" -> p.err
                            "income" -> p.ok
                            else -> p.textMid
                        },
                        fontFamily = t.moneyFont,
                    ),
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(t.space1))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "每月 ${item.dayOfMonth} 号 · ${item.accountName} · ${item.categoryName}",
                        style = t.fontSM.copy(color = p.textMid),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.lastRunMonth.isNotBlank()) {
                        Text(
                            text = "上次执行：${item.lastRunMonth}",
                            style = t.fontXS.copy(color = p.textLow),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButtonSlot(
                    icon = Icons.Outlined.Edit,
                    contentDescription = "编辑",
                    onClick = onEdit,
                )
                IconButtonSlot(
                    icon = if (item.enabled) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    contentDescription = if (item.enabled) "停用" else "启用",
                    onClick = onToggle,
                )
                IconButtonSlot(
                    icon = Icons.Outlined.Delete,
                    contentDescription = "删除",
                    onClick = onDelete,
                )
            }
        }
    }
}

/** 分转元字符串：1234L → "12.34"；0L → ""。 */
private fun formatFenToYuan(fen: Long): String {
    if (fen == 0L) return ""
    val yuan = fen / 100
    val cent = fen % 100
    return if (cent == 0L) yuan.toString() else "$yuan.${cent.toString().padStart(2, '0')}"
}