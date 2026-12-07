package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 记账金额计算器（纯 UI 组件，被 AddTransactionScreen 调用）。
 * 支持 + − × ÷ 四则运算，结果回调为元字符串。
 */
@Composable
fun AmountCalculator(
    initial: String = "",
    onDone: (String) -> Unit,
) {
    // 当前显示值（默认 "0"）
    val display = remember { mutableStateOf(initial.ifBlank { "0" }) }
    // 待执行的运算符（null = 刚输入数字）
    val pendingOp = remember { mutableStateOf<String?>(null) }
    // 已输入的第一个操作数
    val firstOperand = remember { mutableStateOf<Double?>(null) }
    // 是否刚按了运算符（下一次输入数字会清空当前显示）
    val justEvaluated = remember { mutableStateOf(false) }

    // 计算器按钮布局（4 列）
    val buttons = listOf(
        "C", "±", "%", "÷",
        "7", "8", "9", "×",
        "4", "5", "6", "−",
        "1", "2", "3", "+",
        "0", ".", "⌫", "=",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 顶部显示当前值
        Text(
            text = display.value,
            fontSize = 32.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
        )

        // 计算器键盘（4 列网格）
        LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            items(buttons) { label ->
                CalculatorButton(
                    label = label,
                    onClick = {
                        handleButton(
                            label = label,
                            display = display,
                            pendingOp = pendingOp,
                            firstOperand = firstOperand,
                            justEvaluated = justEvaluated,
                            onDone = onDone,
                        )
                    },
                )
            }
        }
    }
}

/** 单个计算器按钮。 */
@Composable
private fun CalculatorButton(label: String, onClick: () -> Unit) {
    val isOperator = label in listOf("÷", "×", "−", "+", "=")
    val isUtility = label in listOf("C", "±", "%", "⌫")

    Button(
        onClick = onClick,
        modifier = Modifier
            .aspectRatio(1f)
            .fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(
            containerColor = when {
                isOperator -> MaterialTheme.colorScheme.primary
                isUtility -> MaterialTheme.colorScheme.surfaceVariant
                else -> MaterialTheme.colorScheme.surface
            },
        ),
    ) {
        Text(
            text = label,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = when {
                isOperator -> MaterialTheme.colorScheme.onPrimary
                isUtility -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> MaterialTheme.colorScheme.onSurface
            },
        )
    }
}

/** 按钮点击处理（四则运算状态机）。 */
private fun handleButton(
    label: String,
    display: androidx.compose.runtime.MutableState<String>,
    pendingOp: androidx.compose.runtime.MutableState<String?>,
    firstOperand: androidx.compose.runtime.MutableState<Double?>,
    justEvaluated: androidx.compose.runtime.MutableState<Boolean>,
    onDone: (String) -> Unit,
) {
    when (label) {
        // ---------- 数字 ----------
        in "0".."9", "." -> {
            if (justEvaluated.value) {
                // 刚按了运算符，开始输入新数字
                display.value = if (label == ".") "0." else label
                justEvaluated.value = false
            } else {
                // 追加数字（限制小数点）
                val current = display.value
                if (label == "." && current.contains(".")) return
                if (current == "0" && label != ".") {
                    display.value = label
                } else {
                    display.value = current + label
                }
            }
        }

        // ---------- 运算符 ----------
        "÷", "×", "−", "+" -> {
            val current = display.value.toDoubleOrNull() ?: 0.0
            // 如果已有第一个操作数且已有运算符，先计算前一步
            if (firstOperand.value != null && pendingOp.value != null) {
                val result = calculate(firstOperand.value!!, pendingOp.value!!, current)
                display.value = formatResult(result)
                firstOperand.value = result
            } else {
                firstOperand.value = current
            }
            pendingOp.value = label
            justEvaluated.value = true // 下次输入数字会清空显示
        }

        // ---------- 等号 ----------
        "=" -> {
            val current = display.value.toDoubleOrNull() ?: 0.0
            val op = pendingOp.value
            val first = firstOperand.value
            if (op != null && first != null) {
                val result = calculate(first, op, current)
                display.value = formatResult(result)
                onDone(formatResult(result)) // 回调结果
                pendingOp.value = null
                firstOperand.value = null
                justEvaluated.value = true
            }
        }

        // ---------- 工具键 ----------
        "C" -> { // 清空
            display.value = "0"
            pendingOp.value = null
            firstOperand.value = null
            justEvaluated.value = false
        }
        "±" -> { // 正负号切换
            val current = display.value.toDoubleOrNull() ?: 0.0
            display.value = formatResult(-current)
        }
        "%" -> { // 除以 100
            val current = display.value.toDoubleOrNull() ?: 0.0
            display.value = formatResult(current / 100.0)
        }
        "⌫" -> { // 退格
            val current = display.value
            if (current.length > 1) {
                display.value = current.dropLast(1)
            } else {
                display.value = "0"
            }
        }
    }
}

/** 四则运算。 */
private fun calculate(a: Double, op: String, b: Double): Double = when (op) {
    "+" -> a + b
    "−" -> a - b
    "×" -> a * b
    "÷" -> if (b != 0.0) a / b else 0.0
    else -> b
}

/** 格式化结果：保留 2 位小数，去掉多余的 .0。 */
private fun formatResult(value: Double): String {
    // 四舍五入到 2 位小数
    val rounded = Math.round(value * 100) / 100.0
    // 如果是整数，去掉小数部分
    return if (rounded % 1.0 == 0.0) {
        rounded.toLong().toString()
    } else {
        String.format("%.2f", rounded)
    }
}
