package cn.stickykee.nativeapp.ui.finance

/**
 * 「记一笔」金额键盘的纯逻辑，逐条对齐 Web 端 `FinanceAddView.vue` 的
 * `press()` / `evalExpr()` / `displayText` 语义。屏幕按键与物理键盘共用同一状态机，
 * 保证原生端与套壳端的输入行为完全一致。
 */
data class AmountKeypadState(
    val amount: String = "",
    val showResult: Boolean = false,
    val resultWarned: Boolean = false,
    val error: String? = null,
)

object AmountKeypad {
    const val RESULT_WARNING =
        "已得出结果：按 + / − 可继续计算，按 ⌫ 可修改；再按一次数字将清空并重新输入"

    /** 处理一次按键，返回新状态；不产生副作用，便于单测。 */
    fun press(state: AmountKeypadState, key: String): AmountKeypadState {
        val a = state.amount
        return when (key) {
            "clear" -> AmountKeypadState()

            "del" -> {
                val next = if (state.showResult) resultText(a).dropLast(1) else a.dropLast(1)
                state.copy(amount = next, showResult = false, resultWarned = false, error = null)
            }

            "=" -> if (!isExpression(a)) state
            else state.copy(showResult = true, resultWarned = false, error = null)

            else -> {
                // 结果态：第一次按数字仅提示；再次按数字清空并从该数字重新输入
                if (state.showResult && key != "+" && key != "-") {
                    if (!state.resultWarned) {
                        state.copy(resultWarned = true, error = RESULT_WARNING)
                    } else {
                        AmountKeypadState(amount = if (key == ".") "0." else key)
                    }
                } else {
                    when (key) {
                        "+", "-" -> {
                            var base = if (state.showResult) resultText(a) else a
                            if (base.isEmpty()) base = "0"
                            if (base.last() == '+' || base.last() == '-') {
                                state.copy(amount = base, showResult = false, error = null)
                            } else {
                                state.copy(
                                    amount = base + key,
                                    showResult = false,
                                    resultWarned = false,
                                    error = null,
                                )
                            }
                        }

                        "." -> {
                            val seg = a.substring(segmentStart(a))
                            if (seg.contains('.')) {
                                state.copy(error = null)
                            } else {
                                val base = if (seg.isEmpty()) a + "0" else a
                                state.copy(amount = base + ".", error = null)
                            }
                        }

                        else -> {
                            // 数字：运算符后直接输入；当前段已有两位小数则忽略；"0" 被首位替换
                            val last = a.lastOrNull()
                            when {
                                last == '+' || last == '-' -> state.copy(amount = a + key, error = null)
                                else -> {
                                    val seg = a.substring(segmentStart(a))
                                    val dot = seg.indexOf('.')
                                    if (dot >= 0 && seg.length - dot - 1 >= 2) {
                                        state.copy(error = null)
                                    } else {
                                        state.copy(
                                            amount = (if (a == "0") "" else a) + key,
                                            error = null,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** 金额是否被 + / − 拆成多段（排除开头的负号）。 */
    fun isExpression(s: String): Boolean = s.length > 1 && s.substring(1).any { it == '+' || it == '-' }

    /**
     * 只接受数字、小数点与 + − 的加法表达式求值；悬空的末尾运算符/小数点跳过。
     * 返回值四舍五入到分。
     */
    fun evalExpr(s: String): Double? {
        if (s.isBlank()) return null
        val parts = mutableListOf<String>()
        var start = 0
        for (i in s.indices) {
            if (i > start && (s[i] == '+' || s[i] == '-')) {
                parts += s.substring(start, i)
                start = i
            }
        }
        parts += s.substring(start)

        var sum = 0.0
        for (part in parts) {
            if (part.isEmpty()) continue
            val negative = part.startsWith('-')
            val body = if (part[0] == '+' || part[0] == '-') part.substring(1) else part
            if (body.isEmpty() || body == ".") continue
            val n = body.toDoubleOrNull() ?: return null
            sum += if (negative) -n else n
        }
        return Math.round(sum * 100) / 100.0
    }

    fun resultText(s: String): String {
        val v = evalExpr(s) ?: return "0"
        return formatNumber(v)
    }

    fun displayText(state: AmountKeypadState): String =
        if (state.showResult) resultText(state.amount) else state.amount.ifEmpty { "0" }

    /** 表达式对应的分值（保存时的 amount / orig_amount）。 */
    fun cents(s: String): Long? = evalExpr(s)?.let { Math.round(it * 100) }

    private fun segmentStart(s: String): Int = maxOf(s.lastIndexOf('+'), s.lastIndexOf('-')) + 1

    private fun formatNumber(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString() else v.toString()
}
