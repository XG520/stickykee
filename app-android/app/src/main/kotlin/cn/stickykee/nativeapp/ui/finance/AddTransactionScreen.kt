package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.model.FinAccount
import cn.stickykee.nativeapp.common.model.FinCategory
import cn.stickykee.nativeapp.common.model.FinTransactionInput
import cn.stickykee.nativeapp.ui.components.GlassField
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.components.SegmentedControl
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch





@Composable
fun AddTransactionScreen(
    api: FinanceApi,
    onSaved: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val scope = rememberCoroutineScope()
    var type by remember { mutableStateOf("expense") }
    var amountText by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var accounts by remember { mutableStateOf<List<FinAccount>>(emptyList()) }
    var categories by remember { mutableStateOf<List<FinCategory>>(emptyList()) }
    var accountId by remember { mutableStateOf<Long?>(null) }
    var toAccountId by remember { mutableStateOf<Long?>(null) }
    var categoryId by remember { mutableStateOf<Long?>(null) }
    var showAccountMenu by remember { mutableStateOf(false) }
    var showCategoryMenu by remember { mutableStateOf(false) }
    var showToAccountMenu by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val typeOptions = remember {
        listOf("expense" to "支出", "income" to "收入", "transfer" to "转账")
    }
    val selectedTabIndex = typeOptions.indexOfFirst { it.first == type }.coerceAtLeast(0)

    LaunchedEffect(Unit) {
        runCatching {
            accounts = api.listAccounts()
            categories = api.listCategories()
        }.onFailure { error = it.message }
    }

    LaunchedEffect(type) {
        if (type == "transfer") categoryId = null
        else toAccountId = null
    }

    val amountFen = yuanToFen(amountText)
    val canSave = !saving &&
        amountFen > 0 &&
        accountId != null &&
        (type == "transfer" || categoryId != null) &&
        (type != "transfer" || toAccountId != null)

    Scaffold(containerColor = Color.Transparent, topBar = { GlassTopBar(title = "记一笔", navigationContent = { IconButtonSlot(icon = Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回", onClick = onSaved) }) }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            SegmentedControl(options = typeOptions.map { it.second }, selectedIndex = selectedTabIndex, onSelect = { idx -> type = typeOptions[idx].first }, modifier = Modifier.fillMaxWidth().padding(horizontal = t.space3))
            Spacer(Modifier.height(t.space2))
            GlassField(value = amountText, onValueChange = { amountText = it }, placeholder = "金额（元）", modifier = Modifier.fillMaxWidth().padding(horizontal = t.space3), keyboardType = KeyboardType.Number)
            Spacer(Modifier.height(t.space1))
            GlassField(value = accounts.find { it.id == accountId }?.name ?: "选择账户", onValueChange = {}, placeholder = "账户", modifier = Modifier.fillMaxWidth().padding(horizontal = t.space3))
            if (showAccountMenu) {
                Row(Modifier.fillMaxWidth().padding(horizontal = t.space3), horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                    accounts.forEach { account ->
                        PrimaryButton(text = account.name, onClick = { accountId = account.id; showAccountMenu = false }, modifier = Modifier.weight(1f), enabled = true, loading = false, fullWidth = false)
                    }
                }
            }
            if (type != "transfer") {
                Spacer(Modifier.height(t.space1))
                GlassField(value = categories.find { it.id == categoryId }?.name ?: "选择分类", onValueChange = {}, placeholder = "分类", modifier = Modifier.fillMaxWidth().padding(horizontal = t.space3))
                if (showCategoryMenu) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = t.space3), horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                        categories.filter { it.type == type }.forEach { category ->
                            PrimaryButton(text = category.name, onClick = { categoryId = category.id; showCategoryMenu = false }, modifier = Modifier.weight(1f), enabled = true, loading = false, fullWidth = false)
                        }
                    }
                }
            }
            if (type == "transfer") {
                Spacer(Modifier.height(t.space1))
                GlassField(value = accounts.find { it.id == toAccountId }?.name ?: "目标账户", onValueChange = {}, placeholder = "目标账户", modifier = Modifier.fillMaxWidth().padding(horizontal = t.space3))
                if (showToAccountMenu) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = t.space3), horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                        accounts.forEach { account ->
                            PrimaryButton(text = account.name, onClick = { toAccountId = account.id; showToAccountMenu = false }, modifier = Modifier.weight(1f), enabled = true, loading = false, fullWidth = false)
                        }
                    }
                }
            }
            Spacer(Modifier.height(t.space1))
            GlassField(value = note, onValueChange = { note = it }, placeholder = "备注", modifier = Modifier.fillMaxWidth().padding(horizontal = t.space3))
            if (error != null) {
                Text(error!!, style = t.fontMD.copy(color = p.err), modifier = Modifier.padding(horizontal = t.space3, vertical = t.space1))
            }
            PrimaryButton(text = "保存", onClick = {
                scope.launch {
                    saving = true
                    error = null
                    runCatching {
                        val input = FinTransactionInput(
                            type = type,
                            amount = amountFen,
                            accountId = accountId!!,
                            toAccountId = toAccountId ?: 0,
                            categoryId = categoryId ?: 0,
                            currency = "CNY",
                            note = note.trim(),
                            occurredAt = java.time.Instant.now().toString(),
                        )
                        api.createTransaction(input)
                    }.onSuccess {
                        saving = false
                        onSaved()
                    }.onFailure {
                        error = it.message
                        saving = false
                    }
                }
            }, modifier = Modifier.fillMaxWidth().padding(t.space3), enabled = canSave, loading = saving, fullWidth = true)
        }
    }
}

internal fun yuanToFen(yuan: String): Long {
    val trimmed = yuan.trim()
    if (trimmed.isEmpty()) return 0L
    val sign = if (trimmed.startsWith("-")) -1L else 1L
    val abs = trimmed.removePrefix("-").removePrefix("+")
    val parts = abs.split(".")
    val integerPart = parts[0].toLongOrNull() ?: 0L
    val fractionPart = (parts.getOrNull(1) ?: "0").padEnd(2, '0').take(2)
    val fractionValue = fractionPart.toLongOrNull() ?: 0L
    return sign * (integerPart * 100 + fractionValue)
}