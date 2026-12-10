package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.ReceiptLong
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.GlassField
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.components.SecondaryButton
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 消费计算器（对齐 Web FinanceCalcView）：输入形如 `100+58.5-20` 的连续加减表达式，
 * 实时显示合计，点「记入账本」把这一笔存入本地历史（含总消费统计），支持删除/清空。
 */
@Composable
fun CalcScreen(
    kv: KeyValueStore,
    onBack: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    var expr by remember { mutableStateOf("") }
    var showHistory by remember { mutableStateOf(false) }
    var records by remember { mutableStateOf<List<CalcRecord>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }

    // 读本地历史：与 Web 的 localStorage 行为一致，仅存本地
    LaunchedEffect(Unit) {
        records = decodeRecords(runCatching { kv.getString(CALC_KEY) }.getOrNull())
        loaded = true
    }
    LaunchedEffect(records, loaded) {
        if (loaded) runCatching { kv.putString(CALC_KEY, encodeRecords(records)) }
    }

    val result = evalExpr(expr)
    val valid = result != null
    val total = records.sumOf { it.result }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = "消费计算器",
                navigationContent = {
                    IconButtonSlot(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回",
                        onClick = onBack,
                    )
                },
                actionsContent = {
                    IconButtonSlot(
                        icon = Icons.Outlined.History,
                        contentDescription = "历史记录",
                        onClick = { showHistory = !showHistory },
                    )
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(t.space3),
            verticalArrangement = Arrangement.spacedBy(t.space3),
        ) {
            // 实时合计
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("合计", style = t.fontXS.copy(color = p.textMid))
                        Spacer(Modifier.width(t.space2))
                        Text(
                            text = if (valid) fmtAmount(result!!) else "0",
                            style = t.fontXL.copy(
                                fontSize = 40.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = t.moneyFont,
                            ),
                            color = if (valid) p.accentInk else p.textLow,
                            maxLines = 1,
                        )
                        if (valid && result!! < 0) {
                            Spacer(Modifier.width(t.space1))
                            Text("（负值）", style = t.fontXS.copy(color = p.err))
                        }
                    }
                    if (expr.isNotBlank() && !valid) {
                        Spacer(Modifier.height(t.space0))
                        Text("表达式不完整或无效", style = t.fontXS.copy(color = p.err))
                    }
                }
            }

            // 表达式输入
            item {
                Column {
                    Text(
                        text = "输入表达式（支持 + - 连续运算，如 100+58.5-20+35.6）",
                        style = t.fontXS.copy(color = p.textMid),
                    )
                    Spacer(Modifier.height(t.space1))
                    GlassField(
                        value = expr,
                        onValueChange = { input ->
                            expr = input.filter { it.isDigit() || it == '.' || it == '+' || it == '-' }
                        },
                        placeholder = "例如 100+58.5-20+35.6",
                        keyboardType = KeyboardType.Text,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(t.space2))
                    Row(horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        PrimaryButton(
                            text = "记入账本",
                            onClick = {
                                val v = result ?: return@PrimaryButton
                                records = listOf(
                                    CalcRecord(
                                        expr = expr,
                                        result = v,
                                        time = LocalDateTime.now()
                                            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")),
                                    ),
                                ) + records
                                expr = ""
                                showHistory = true
                            },
                            enabled = valid,
                            fullWidth = false,
                            modifier = Modifier.weight(1f),
                        )
                        SecondaryButton(
                            text = "清空",
                            onClick = { expr = "" },
                            fullWidth = false,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            if (showHistory) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "历史记录（${records.size} 笔）",
                            style = t.fontXS.copy(color = p.textMid),
                            modifier = Modifier.weight(1f),
                        )
                        if (records.isNotEmpty()) {
                            Text(
                                text = "清空全部",
                                style = t.fontXS.copy(color = p.err),
                                modifier = Modifier
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = { records = emptyList() },
                                    )
                                    .padding(t.space1),
                            )
                        }
                    }
                }

                if (total > 0) {
                    item {
                        GlassCard(modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("总消费", style = t.fontXS.copy(color = p.textMid), modifier = Modifier.weight(1f))
                                Text(
                                    text = "¥${fmtAmount(total)}",
                                    style = t.fontLG.copy(fontWeight = FontWeight.Bold, fontFamily = t.moneyFont),
                                    color = p.accentInk,
                                )
                            }
                        }
                    }
                }

                if (records.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = t.space5),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ReceiptLong,
                                contentDescription = null,
                                tint = p.textLow,
                                modifier = Modifier.size(t.glyphSize),
                            )
                            Spacer(Modifier.height(t.space1))
                            Text(
                                text = "暂无记录，输入表达式后点击「记入账本」",
                                style = t.fontXS.copy(color = p.textMid),
                            )
                        }
                    }
                } else {
                    itemsIndexed(records) { index, record ->
                        CalcRecordRow(
                            record = record,
                            onDelete = {
                                records = records.filterIndexed { i, _ -> i != index }
                            },
                        )
                    }
                }
            }
        }
    }
}

/** 历史记录行：表达式 + 时间 + 金额 + 删除。 */
@Composable
private fun CalcRecordRow(record: CalcRecord, onDelete: () -> Unit) {
    val p = LocalPalette.current
    val t = DesignTokens
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = record.expr,
                    style = t.fontXS.copy(color = p.textMid),
                    maxLines = 1,
                )
                Text(
                    text = record.time,
                    style = t.fontXS.copy(fontSize = 10.sp, color = p.textLow),
                )
            }
            Text(
                text = "¥${fmtAmount(record.result)}",
                style = t.fontMD.copy(fontWeight = FontWeight.SemiBold, fontFamily = t.moneyFont),
                color = p.textHi,
            )
            Spacer(Modifier.width(t.space1))
            IconButtonSlot(
                icon = Icons.Outlined.Delete,
                contentDescription = "删除",
                onClick = onDelete,
                modifier = Modifier.size(t.iconButtonSize),
            )
        }
    }
}

// ==================== 计算与持久化 ====================
private const val CALC_KEY = "finance_calc_history"
private const val FIELD_SEP = '\u0001'
private const val RECORD_SEP = '\n'

/** 一笔本地计算记录。 */
private data class CalcRecord(val expr: String, val result: Double, val time: String)

/**
 * 安全解析表达式：只保留数字 / 小数点 / +/-，按符号切段求和，保留两位小数。
 * 任一操作数非法（如结尾多一个 +）返回 null，由 UI 提示「表达式无效」。
 */
private fun evalExpr(raw: String): Double? {
    val s = raw.filter { it.isDigit() || it == '.' || it == '+' || it == '-' }
    if (s.isBlank() || s.none { it.isDigit() }) return null
    val parts = s.split(Regex("(?=[+-])")).filter { it.isNotEmpty() }
    if (parts.isEmpty()) return null
    var sum = 0.0
    for (part in parts) {
        val sign = if (part.startsWith("-")) -1 else 1
        val num = part.trimStart('+', '-').toDoubleOrNull() ?: return null
        sum += sign * num
    }
    return Math.round(sum * 100) / 100.0
}

/** 金额显示：整数不带 .00，其余两位小数。 */
private fun fmtAmount(v: Double): String {
    if (v == 0.0) return "0.00"
    return String.format(Locale.US, "%.2f", v).removeSuffix(".00")
}

private fun encodeRecords(records: List<CalcRecord>): String =
    records.joinToString(RECORD_SEP.toString()) { "${it.expr}$FIELD_SEP${it.result}$FIELD_SEP${it.time}" }

private fun decodeRecords(raw: String?): List<CalcRecord> {
    if (raw.isNullOrBlank()) return emptyList()
    return raw.split(RECORD_SEP).mapNotNull { line ->
        val parts = line.split(FIELD_SEP)
        if (parts.size != 3) return@mapNotNull null
        val value = parts[1].toDoubleOrNull() ?: return@mapNotNull null
        CalcRecord(expr = parts[0], result = value, time = parts[2])
    }
}
