package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import import androidx.compose.material.icons.automirrored.filled.ArrowBack
import import androidx.compose.material.icons.filled.Add
import import androidx.compose.material.icons.filled.Delete
import import androidx.compose.material.icons.filled.Edit
import import cn.stickykee.nativeapp.common.api.FinanceApi
import import cn.stickykee.nativeapp.common.model.FinAccount
import import cn.stickykee.nativeapp.common.model.FinAccountInput
import import cn.stickykee.nativeapp.ui.components.Chip
import import cn.stickykee.nativeapp.ui.components.ChipTone
import import cn.stickykee.nativeapp.ui.components.EmptyState
import import cn.stickykee.nativeapp.ui.components.GlassCard
import import cn.stickykee.nativeapp.ui.components.GlassField
import import cn.stickykee.nativeapp.ui.components.GlassTopBar
import import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import import cn.stickykee.nativeapp.ui.components.PrimaryButton
import import cn.stickykee.nativeapp.ui.components.SecondaryButton
import import cn.stickykee.nativeapp.ui.components.SegmentedControl
import import cn.stickykee.nativeapp.ui.theme.DesignTokens
import import cn.stickykee.nativeapp.ui.theme.LocalPalette
import import kotlinx.coroutines.launch



@Composable
fun AccountsScreen(
    api: FinanceApi,
    onBack: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val scope = rememberCoroutineScope()
    val accounts = remember { mutableStateOf<List<FinAccount>>(emptyList()) }
    val loading = remember { mutableStateOf(true) }
    val error = remember { mutableStateOf<String?>(null) }
    val showSheet = remember { mutableStateOf(false) }
    val editingAccount = remember { mutableStateOf<FinAccount?>(null) }
    val deleteTarget = remember { mutableStateOf<FinAccount?>(null) }

    val name = remember { mutableStateOf("") }
    val kind = remember { mutableStateOf("cash") }
    val currency = remember { mutableStateOf("CNY") }
    val openingYuan = remember { mutableStateOf("") }

    suspend fun load() {
        loading.value = true
        error.value = null
        try {
            accounts.value = api.listAccounts()
        } catch (e: Exception) {
            error.value = e.message ?: "加载账户失败"
        } finally {
            loading.value = false
        }
    }

    LaunchedEffect(Unit) { load() }

    LaunchedEffect(showSheet.value) {
        if (showSheet.value) {
            val acc = editingAccount.value
            name.value = acc?.name ?: ""
            kind.value = acc?.kind ?: "cash"
            currency.value = acc?.currency ?: "CNY"
            openingYuan.value = formatFenToYuan(acc?.openingBalance ?: 0L)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(p.bgBase)) {
        ScaffoldLike(
            topBar = {
                GlassTopBar(
                    title = "账户管理",
                    navigationContent = {
                        IconButtonSlot(
                            icon = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            onClick = onBack,
                        )
                    },
                    actionsContent = {
                        IconButtonSlot(
                            icon = Icons.Filled.Add,
                            contentDescription = "新增账户",
                            onClick = {
                                editingAccount.value = null
                                showSheet.value = true
                            },
                        )
                    },
                )
            },
            content = { innerPadding ->
                when {
                    loading.value -> Box(Modifier.fillMaxSize().padding(innerPadding)) {
                        TextCentered("加载中…")
                    }
                    error.value != null -> Box(Modifier.fillMaxSize().padding(innerPadding)) {
                        EmptyState(
                            title = "加载失败",
                            hint = error.value!!,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                    accounts.value.isEmpty() -> Box(Modifier.fillMaxSize().padding(innerPadding)) {
                        EmptyState(
                            title = "暂无账户",
                            hint = "点右上角新增",
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(innerPadding),
                        contentPadding = PaddingValues(t.space3),
                        verticalArrangement = Arrangement.spacedBy(t.space1),
                    ) {
                        items(accounts.value, key = { it.id }) { acc ->
                            AccountCard(
                                account = acc,
                                onEdit = {
                                    editingAccount.value = acc
                                    showSheet.value = true
                                },
                                onDelete = { deleteTarget.value = acc },
                            )
                        }
                    }
                }
            },
        )
    }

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
                placeholder = "账户名",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(t.space2))

            val kindOptions = listOf(
                "现金",
                "信用卡",
                "储蓄卡",
                "电子钱包",
                "储蓄",
            )
            SegmentedControl(
                options = kindOptions,
                selectedIndex = kindOptions.indexOfFirst { kindLabel(kind.value) == it }.coerceAtLeast(0),
                onSelect = { idx ->
                    val values = listOf("cash", "credit", "debit", "ewallet", "savings")
                    kind.value = values[idx]
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(t.space2))

            GlassField(
                value = currency.value,
                onValueChange = { currency.value = it },
                placeholder = "币种",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(t.space2))

            GlassField(
                value = openingYuan.value,
                onValueChange = { openingYuan.value = it.filter { c -> c.isDigit() || c == '.' } },
                placeholder = "初始余额（元）",
                modifier = Modifier.fillMaxWidth(),
                keyboardType = KeyboardType.Decimal,
            )
            Spacer(Modifier.height(t.space3))

            PrimaryButton(
                text = "保存",
                onClick = {
                    scope.launch {
                        if (name.value.isBlank()) return@launch
                        val acc = editingAccount.value
                        val input = FinAccountInput(
                            name = name.value.trim(),
                            kind = kind.value,
                            currency = currency.value.ifBlank { "CNY" },
                            openingBalance = yuanToFen(openingYuan.value),
                            icon = acc?.icon ?: "",
                            sort = acc?.sort ?: 0,
                        )
                        if (acc == null) {
                            api.createAccount(input)
                        } else {
                            api.updateAccount(acc.id, input)
                        }
                        showSheet.value = false
                        load()
                    }
                },
                enabled = name.value.isNotBlank(),
                fullWidth = true,
            )
        }
    }

    deleteTarget.value?.let { target ->
        AlertDialogLike(
            title = "删除账户",
            text = "删除账户 ${target.name}？该账户的流水记录将无法关联。",
            confirmText = "删除",
            dismissText = "取消",
            onConfirm = {
                deleteTarget.value = null
                scope.launch {
                    api.deleteAccount(target.id)
                    load()
                }
            },
            onDismiss = { deleteTarget.value = null },
        )
    }
}

@Composable
private fun ScaffoldLike(
    topBar: @Composable () -> Unit,
    content: @Composable (PaddingValues) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        topBar()
        content(PaddingValues())
    }
}

@Composable
private fun TextCentered(text: String) {
    val p = LocalPalette.current
    val t = DesignTokens
    Text(
        text = text,
        style = t.fontMD.copy(color = p.textMid),
        modifier = Modifier.align(Alignment.Center),
    )
}

@Composable
private fun AlertDialogLike(
    title: String,
    text: String,
    confirmText: String,
    dismissText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            Text(title, style = t.fontLG.copy(color = p.textHi))
            Spacer(Modifier.height(t.space1))
            Text(text, style = t.fontMD.copy(color = p.textMid))
            Spacer(Modifier.height(t.space2))
            Row(horizontalArrangement = Arrangement.End) {
                SecondaryButton(text = dismissText, onClick = onDismiss, fullWidth = false)
                Spacer(Modifier.width(t.space1))
                PrimaryButton(text = confirmText, onClick = onConfirm, fullWidth = false)
            }
        }
    }
}

@Composable
private fun AccountCard(
    account: FinAccount,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = account.name,
                        style = t.fontLG.copy(color = p.textHi),
                    )
                    if (account.archived) {
                        Spacer(Modifier.width(t.space1))
                        Chip(
                            text = "已归档",
                            selected = true,
                            onClick = {},
                            tone = ChipTone.Neutral,
                        )
                    }
                }
                Text(
                    text = "${kindLabel(account.kind)} · ${account.currency}",
                    style = t.fontSM.copy(color = p.textLow),
                )
            }
            Text(
                text = formatFen(account.balance),
                style = t.fontMD.copy(
                    color = if (account.balance >= 0) p.ok else p.err,
                    fontFamily = t.moneyFont,
                ),
            )
            Spacer(Modifier.width(t.space1))
            IconButtonSlot(icon = Icons.Filled.Edit, contentDescription = "编辑", onClick = onEdit)
            IconButtonSlot(icon = Icons.Filled.Delete, contentDescription = "删除", onClick = onDelete)
        }
    }
}

private fun kindLabel(kind: String): String = when (kind) {
    "cash" -> "现金"
    "credit" -> "信用卡"
    "debit" -> "储蓄卡"
    "ewallet" -> "电子钱包"
    "savings" -> "储蓄"
    else -> kind
}

private fun formatFen(fen: Long): String {
    val sign = if (fen < 0) "-" else ""
    val abs = kotlin.math.abs(fen)
    val yuan = abs / 100
    val cent = abs % 100
    return if (cent == 0L) "$sign$yuan" else "$sign$yuan.${cent.toString().padStart(2, '0')}"
}

private fun formatFenToYuan(fen: Long): String {
    if (fen == 0L) return ""
    val yuan = fen / 100
    val cent = fen % 100
    return if (cent == 0L) yuan.toString() else "$yuan.${cent.toString().padStart(2, '0')}"
}

private fun yuanToFen(yuan: String): Long {
    val clean = yuan.replace(".", "")
    return clean.toLongOrNull()?.times(100) ?: 0L
}