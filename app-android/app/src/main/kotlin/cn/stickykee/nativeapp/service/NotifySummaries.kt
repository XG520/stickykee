package cn.stickykee.nativeapp.service

import cn.stickykee.nativeapp.common.model.FinBudgetProgress
import cn.stickykee.nativeapp.common.model.FinRecurring
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/**
 * 后台提醒用的摘要生成。
 *
 * 通知正文必须在有网络与登录态的页面里算好写进 prefs，后台 Receiver 只负责照读照弹；
 * 这里就是「算」的那一半，页面刷新时调用一次。
 */
object NotifySummaries {

    /**
     * 账单到期摘要：只统计启用中的支出类周期账单，取「今天 / 明天 / 3 天内」的部分。
     * 没有近期到期项返回空串，Receiver 据此跳过通知（不打扰）。
     */
    fun billSummary(items: List<FinRecurring>, today: LocalDate = LocalDate.now()): String {
        if (items.isEmpty()) return ""
        val month = YearMonth.from(today)
        val due = items.asSequence()
            .filter { it.enabled && it.type == "expense" }
            .mapNotNull { item ->
                val day = item.dayOfMonth.coerceIn(1, month.lengthOfMonth())
                val date = month.atDay(day)
                val diff = date.toEpochDay() - today.toEpochDay()
                if (diff in 0..3) Triple(item, date, diff) else null
            }
            .sortedBy { it.third }
            .toList()
        if (due.isEmpty()) return ""

        val head = due.take(3).joinToString("、") { (item, _, diff) ->
            val whenText = when (diff) {
                0L -> "今天"
                1L -> "明天"
                else -> "${diff}天后"
            }
            "${item.name}$whenText"
        }
        val more = if (due.size > 3) " 等 ${due.size} 笔" else ""
        val total = due.sumOf { it.first.amount }
        return "$head$more，合计约 ¥${yuan(total)}"
    }

    /**
     * 预算摘要：只挑已用 ≥80% 的分类，按超支程度排序；没有任何接近上限的返回空串。
     */
    fun budgetSummary(budgets: List<FinBudgetProgress>): String {
        val hot = budgets.filter { it.budget > 0 && it.pct >= 80 }
            .sortedByDescending { it.pct }
            .take(3)
        if (hot.isEmpty()) return ""
        val parts = hot.joinToString("、") { b ->
            if (b.pct >= 100) "「${b.name}」已超支 ¥${yuan(-b.left)}"
            else "「${b.name}」已用 ${b.pct}%"
        }
        return "本月预算：$parts"
    }

    private fun yuan(fen: Long): String {
        val s = String.format(Locale.US, "%.2f", fen / 100.0).replace(Regex("\\.?0+$"), "")
        return s.ifEmpty { "0" }
    }
}
