package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.model.FinBudgetInput
import cn.stickykee.nativeapp.common.model.FinBudgetProgress
import cn.stickykee.nativeapp.common.model.FinStats
import cn.stickykee.nativeapp.service.DailyNotifyScheduler
import cn.stickykee.nativeapp.service.NativePrefs
import cn.stickykee.nativeapp.service.NotifySummaries
import cn.stickykee.nativeapp.ui.components.EmptyState
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.GlassField
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.components.ProgressBar
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch




/**
 * 预算设置页：按分类编辑月度预算金额，批量保存。
 * 数据来源：api.stats(month).budgets（含已用进度）。
 */
@Composable
fun BudgetScreen(
    api: FinanceApi,
    month: String? = null, // "2026-12"，null=当月
    onBack: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val context = LocalContext.current
    val scope = rememberCoroutineScope() // 事件里调 suspend 用
    val loading = remember { mutableStateOf(true) }
    val error = remember { mutableStateOf<String?>(null) }
    val stats = remember { mutableStateOf<FinStats?>(null) }
    val budgets = remember { mutableStateOf<List<FinBudgetProgress>>(emptyList()) }
    val editing = remember { mutableStateMapOf<Long, String>() } // key=categoryId, value=编辑中文本（元）
    val saving = remember { mutableStateOf(false) }
    val saveError = remember { mutableStateOf<String?>(null) }

    // 拉统计 + 初始化编辑文本
    LaunchedEffect(month) {
        loading.value = true
        error.value = null
        try {
            val s = api.stats(month)
            stats.value = s
            budgets.value = s.budgets
            editing.clear()
            budgets.value.forEach { editing[it.categoryId] = formatFenToYuan(it.budget) }
            // 预算摘要写进本地：后台预算提醒 Receiver 直接读这份正文（超 80% 才有内容）
            NativePrefs.setBudgetReminderSummary(context, NotifySummaries.budgetSummary(budgets.value))
            DailyNotifyScheduler.apply(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error.value = e.message ?: "加载失败"
        } finally {
            loading.value = false
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        GlassTopBar(
            title = "预算",
            navigationContent = {
                IconButtonSlot(
                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "返回",
                    onClick = onBack,
                )
            },
            actionsContent = {
                PrimaryButton(
                    text = if (saving.value) "保存中…" else "保存",
                    enabled = !saving.value,
                    loading = saving.value,
                    fullWidth = false,
                    onClick = {
                        scope.launch {
                            saving.value = true
                            saveError.value = null
                            try {
                                // 只保存非空输入，元转分
                                val inputs = editing.entries
                                    .filter { it.value.isNotBlank() }
                                    .map { FinBudgetInput(it.key, yuanToFen(it.value)) }
                                if (inputs.isNotEmpty()) {
                                    api.setBudget(inputs)
                                }
                                onBack()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                saveError.value = e.message ?: "保存失败"
                                saving.value = false
                            }
                        }
                    },
                )
            },
        )

        Column(
            modifier = Modifier
                // 顶栏透明后，内容必须从状态栏 + 顶栏下方开始，不能透出到标题区域
                .statusBarsPadding()
                .padding(top = t.topBarHeight)
                .fillMaxSize(),
        ) {
            // 未启用总预算时提示
            if (stats.value?.budgetOverall == false) {
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = t.space3, vertical = t.space1),
                ) {
                    Text(
                        text = "未设置总预算，可在此为各分类设置月度预算",
                        style = t.fontMD.copy(color = p.textMid),
                    )
                }
            }

            // 保存错误提示
            if (saveError.value != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = t.space3, vertical = t.space1),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ErrorOutline,
                        contentDescription = null,
                        tint = p.err,
                        modifier = Modifier.size(t.iconSize),
                    )
                    Spacer(modifier = Modifier.width(t.space1))
                    Text(
                        text = saveError.value!!,
                        style = t.fontSM.copy(color = p.err),
                    )
                }
            }

            when {
                loading.value -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("加载中…", style = t.fontMD.copy(color = p.textMid))
                }
                error.value != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(error.value!!, style = t.fontMD.copy(color = p.err))
                }
                budgets.value.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(
                        title = "暂无预算数据",
                        hint = "请检查网络或稍后重试",
                        actionLabel = null,
                        onAction = null,
                    )
                }
                else -> LazyColumn(
                    contentPadding = PaddingValues(t.space3),
                    verticalArrangement = Arrangement.spacedBy(t.space2),
                ) {
                    items(budgets.value, key = { it.categoryId }) { budget ->
                        BudgetRow(
                            budget = budget,
                            editingValue = editing[budget.categoryId] ?: "",
                            onValueChange = { editing[budget.categoryId] = it },
                        )
                    }
                }
            }
        }
    }
}

/** 单个分类预算行：分类名 + 进度条 + 金额明细 + 编辑输入框。 */
@Composable
private fun BudgetRow(
    budget: FinBudgetProgress,
    editingValue: String,
    onValueChange: (String) -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Text(
                text = budget.name,
                style = t.fontLG.copy(color = p.textHi),
            )
            Spacer(modifier = Modifier.height(t.space1))
            ProgressBar(
                progress = (budget.pct.coerceIn(0, 100)) / 100f,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(t.space1))
            Text(
                text = "已用 ${formatFen(budget.spent)} / 预算 ${formatFen(budget.budget)} / 剩余 ${formatFen(budget.left)}",
                style = t.fontSM.copy(color = p.textMid, fontFamily = t.moneyFont),
            )
            Spacer(modifier = Modifier.height(t.space2))
            GlassField(
                value = editingValue,
                onValueChange = { onValueChange(it.filter { c -> c.isDigit() || c == '.' }) },
                placeholder = "预算",
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Done,
            )
        }
    }
}

/** 分转元字符串：1234L → "12.34"；0L → ""。 */
private fun formatFenToYuan(fen: Long): String {
    if (fen == 0L) return ""
    return "%.2f".format(fen / 100.0)
}