package cn.stickykee.nativeapp.ui.life

import cn.stickykee.nativeapp.common.model.FinDayStat
import cn.stickykee.nativeapp.common.model.FinTransaction
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import kotlin.math.abs

/** 固定用 US 数字格式：避免系统语言把小数点写成逗号，导致金额/万单位显示错误。 */
private fun fixed1(v: Double): String = String.format(Locale.US, "%.1f", v)
private fun fixed2(v: Double): String = String.format(Locale.US, "%.2f", v)

/**
 * 生活概览页的展示口径：与 Web 端 `app/src/utils/finance.js`、
 * `app/src/views/inventory/InventoryHomeView.vue` 保持一致（金额分、周一开头日历、近 7 天折线）。
 * 全部为纯函数，便于 JVM 单测覆盖。
 */

/** 分 → `¥1,234.56`（负数跟随 Web 口径写成 `¥-123.00`）。 */
fun formatMoney(cents: Long): String {
    val sign = if (cents < 0) "-" else ""
    val abs = abs(cents)
    val yuan = abs / 100
    val fen = abs % 100
    val digits = yuan.toString()
    val grouped = buildString {
        digits.forEachIndexed { i, c ->
            if (i > 0 && (digits.length - i) % 3 == 0) append(',')
            append(c)
        }
    }
    return "¥$sign$grouped.${fen.toString().padStart(2, '0')}"
}

/** 日历/迷你金额：>=1万显示「x.y万」，>=100 取整，其余最多 1 位小数。 */
fun formatShortMoney(cents: Long): String {
    val v = cents / 100.0
    if (v == 0.0) return ""
    if (v >= 10_000) {
        val w = v / 10_000
        val text = if (w % 1.0 == 0.0) w.toLong().toString() else fixed1(w)
        return "${text}万"
    }
    if (v >= 100) return v.toLong().toString()
    return if (v % 1.0 == 0.0) v.toLong().toString() else fixed1(v)
}

/** `2026-12` → `2026年12月`。 */
fun monthText(month: String): String {
    val parts = month.split("-")
    if (parts.size != 2) return month
    val y = parts[0].toIntOrNull() ?: return month
    val m = parts[1].toIntOrNull() ?: return month
    return "${y}年${m}月"
}

/** 月份平移（跨年自动归一），非法输入原样返回。 */
fun shiftMonth(month: String, delta: Int): String =
    runCatching { YearMonth.parse(month).plusMonths(delta.toLong()).toString() }
        .getOrDefault(month)

/** 当前月份 `yyyy-MM`（参数化便于单测）。 */
fun currentMonth(now: LocalDate = LocalDate.now()): String = YearMonth.from(now).toString()

/** `12月10日 周四`（周一为一周起点）。 */
fun todayLabel(now: LocalDate = LocalDate.now()): String {
    val week = "一二三四五六日"[now.dayOfWeek.value - 1]
    return "${now.monthValue}月${now.dayOfMonth}日 周$week"
}

/** 收支日历的一个日期格；null 表示月首补齐的空格。 */
data class CalendarCell(
    val day: Int,
    val key: String,
    val expense: Long,
    val income: Long,
    val isToday: Boolean,
)

/**
 * 周一作为一周起点的日历格：月首补 lead 个空位，随后每天一格。
 * 与 Web `calendarCells` 完全一致（`(getDay()+6)%7`）。
 */
fun calendarCells(
    month: String,
    byDay: List<FinDayStat>,
    today: String,
): List<CalendarCell?> {
    val ym = runCatching { YearMonth.parse(month) }.getOrNull() ?: return emptyList()
    val lead = (ym.atDay(1).dayOfWeek.value + 6) % 7
    val dayMap = byDay.associateBy { it.day }
    val cells = MutableList<CalendarCell?>(lead) { null }
    for (d in 1..ym.lengthOfMonth()) {
        val key = "$month-${d.toString().padStart(2, '0')}"
        val stat = dayMap[key]
        cells += CalendarCell(
            day = d,
            key = key,
            expense = stat?.expense ?: 0L,
            income = stat?.income ?: 0L,
            isToday = key == today,
        )
    }
    return cells
}

/** 近 7 天（含今天）支出序列，无数据的日子补 0。 */
fun sparkValues(days: List<FinDayStat>, today: LocalDate = LocalDate.now()): List<Long> {
    val byDay = days.associateBy { it.day }
    return (6 downTo 0).map { offset ->
        byDay[today.minusDays(offset.toLong()).toString()]?.expense ?: 0L
    }
}

/** 折线归一化：返回 0..1 的高度比例（值越大越靠上），全 0 时画平线。 */
fun sparkRatios(values: List<Long>): List<Float> {
    if (values.isEmpty()) return emptyList()
    val max = maxOf(1L, values.maxOrNull() ?: 0L).toFloat()
    return values.map { it / max }
}

/** 最近账目标题：分类名 → 备注 → 「未分类」，与账本明细一致。 */
fun recentTitle(tx: FinTransaction): String =
    tx.categoryName.trim().ifEmpty { tx.note.trim().ifEmpty { "未分类" } }

/** 最近账目副信息：时间 · 账户（转账追加目标账户）。 */
fun recentSub(tx: FinTransaction, today: String, yesterday: String): String {
    val parts = mutableListOf<String>()
    formatWhen(tx.occurredAt, today, yesterday)?.let(parts::add)
    if (tx.type == "transfer") {
        val from = tx.accountName.takeIf { it.isNotBlank() }
        val to = tx.toAccountName.takeIf { it.isNotBlank() }
        when {
            from != null && to != null -> parts.add("$from → $to")
            from != null -> parts.add(from)
            to != null -> parts.add("→ $to")
        }
    } else {
        tx.accountName.takeIf { it.isNotBlank() }?.let(parts::add)
    }
    return parts.joinToString(" · ")
}

/** RFC3339 时间 → 「今天 19:00」/「昨天 08:05」/「12月9日 08:05」。 */
fun formatWhen(iso: String, today: String, yesterday: String): String? {
    if (iso.length < 16) return null
    val date = iso.substring(0, 10)
    val hhmm = iso.substring(11, 16)
    return when (date) {
        today -> "今天 $hhmm"
        yesterday -> "昨天 $hhmm"
        else -> {
            val m = date.substring(5, 7).toIntOrNull() ?: return null
            val d = date.substring(8, 10).toIntOrNull() ?: return null
            "${m}月${d}日 $hhmm"
        }
    }
}

/** 最近账目金额：支出 `-`、收入 `+`、转账无符号。 */
fun amountText(tx: FinTransaction): String {
    val prefix = when (tx.type) {
        "expense" -> "-"
        "income" -> "+"
        else -> ""
    }
    return prefix + formatMoney(tx.amount)
}

/** 账本明细标题（与 Web `titleOf` 一致）：转账固定显示「转账」。 */
fun ledgerTitle(tx: FinTransaction): String = if (tx.type == "transfer") "转账" else recentTitle(tx)

/**
 * 账本明细来源标识（与 Web `utils/txSource.js` 一致）：
 * 自动记账相关来源在明细里单独标注，手动录入返回 null（不显示标识）。
 */
fun sourceLabel(source: String): String? = when (source) {
    "notification" -> "自动记账"
    "import" -> "账单导入"
    "inventory" -> "库存记账"
    "shopping" -> "购物记账"
    else -> null
}

/** 支付方式标签（与 Web `payMethodLabel` 一致）：空值返回 null。 */
fun payMethodLabel(payMethod: String): String? = when (payMethod) {
    "cash" -> "现金"
    "ewallet" -> "电子钱包"
    "card" -> "银行卡"
    "auto" -> "自动"
    else -> null
}

/** 记录创建者（与 Web `creatorOf` 一致）：历史流水 / 自动记账没有创建者时返回空串。 */
fun creatorOf(tx: FinTransaction): String = tx.createdBy.trim()

/** 账本明细副信息（与 Web `subtitleOf` 一致）：账户 · 备注 · #标签 · 支付方式。 */
fun ledgerSub(tx: FinTransaction): String {
    if (tx.type == "transfer") return "${tx.accountName} → ${tx.toAccountName}"
    val parts = mutableListOf<String>()
    if (tx.accountName.isNotBlank()) parts.add(tx.accountName)
    if (tx.note.isNotBlank()) parts.add(tx.note)
    val tags = tx.tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    if (tags.isNotEmpty()) parts.add(tags.joinToString(" ") { "#$it" })
    payMethodLabel(tx.payMethod)?.let(parts::add)
    return parts.joinToString(" · ").ifEmpty { "未填写备注" }
}

/** 日头标签（与 Web `dateLabel` 一致）：今天 / 昨天 / `12月10日 周四`。 */
fun dayLabel(date: String, today: String, yesterday: String): String = when (date) {
    today -> "今天"
    yesterday -> "昨天"
    else -> runCatching { todayLabel(LocalDate.parse(date)) }.getOrDefault(date)
}

/** 明细按天分组的一组；`expense` 只统计支出（与 Web `dayExpense` 一致）。 */
data class DayGroup(
    val date: String,
    val label: String,
    val expense: Long,
    val items: List<FinTransaction>,
)

/** 按天分组，保持服务端返回顺序（已按发生日期倒序）。 */
fun dayGroups(items: List<FinTransaction>, today: String, yesterday: String): List<DayGroup> {
    val groups = LinkedHashMap<String, MutableList<FinTransaction>>()
    for (tx in items) {
        val date = tx.occurredAt.take(10)
        groups.getOrPut(date) { mutableListOf() }.add(tx)
    }
    return groups.map { (date, list) ->
        DayGroup(
            date = date,
            label = dayLabel(date, today, yesterday),
            expense = list.filter { it.type == "expense" }.sumOf { it.amount },
            items = list,
        )
    }
}

/** 库存统计（对齐服务端 InventoryStats：total/total_value/expiring/expired/low_stock）。 */
data class InventoryOverview(
    val total: Double = 0.0,
    val totalValue: Double = 0.0,
    val expiring: Int = 0,
    val expired: Int = 0,
    val lowStock: Int = 0,
) {
    val hasAlert: Boolean get() = expiring > 0 || lowStock > 0
    val totalText: String
        get() = if (total % 1.0 == 0.0) total.toLong().toString()
        else fixed2(total).trimEnd('0').trimEnd('.')
}

/** 宽松解析库存统计：字段缺失、null、字符串数字都不抛异常。 */
fun parseInventoryStats(json: JsonElement): InventoryOverview {
    val obj = json as? JsonObject ?: return InventoryOverview()
    fun number(key: String): Double = when (val e = obj[key]) {
        is JsonPrimitive -> e.doubleOrNull ?: e.content.toDoubleOrNull() ?: 0.0
        else -> 0.0
    }
    return InventoryOverview(
        total = number("total"),
        totalValue = number("total_value"),
        expiring = number("expiring").toInt(),
        expired = number("expired").toInt(),
        lowStock = number("low_stock").toInt(),
    )
}
