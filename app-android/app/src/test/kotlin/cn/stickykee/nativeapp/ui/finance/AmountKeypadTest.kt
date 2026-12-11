package cn.stickykee.nativeapp.ui.finance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 对齐 Web FinanceAddView 键盘语义的纯逻辑测试。 */
class AmountKeypadTest {

    private fun type(input: String, start: AmountKeypadState = AmountKeypadState()): AmountKeypadState =
        input.fold(start) { st, c -> AmountKeypad.press(st, c.toString()) }

    @Test
    fun `digits replace leading zero and cap two decimals`() {
        var s = AmountKeypadState()
        s = AmountKeypad.press(s, "0")
        s = AmountKeypad.press(s, "1")
        assertEquals("1", s.amount)
        s = type("2.345", s)
        assertEquals("12.34", s.amount)
    }

    @Test
    fun `decimal point is scoped to current operand segment`() {
        val s = type("12.34+5.6")
        assertEquals("12.34+5.6", s.amount)
        val again = AmountKeypad.press(s, ".")
        assertEquals(s.amount, again.amount) // 当前段已有小数点，忽略
        val nextOperand = AmountKeypad.press(type("12+"), ".")
        assertEquals("12+0.", nextOperand.amount)
    }

    @Test
    fun `operators append once and continue after result`() {
        val s = type("12+")
        val repeated = AmountKeypad.press(s, "+")
        assertEquals("12+", repeated.amount)
        val withMinus = AmountKeypad.press(repeated, "-")
        assertEquals("12+", withMinus.amount) // 末尾已是运算符，忽略新的运算符
        val continued = AmountKeypad.press(AmountKeypad.press(type("12+3"), "="), "+")
        assertEquals("15+", continued.amount)
        assertFalse(continued.showResult)
    }

    @Test
    fun `equals only evaluates expressions`() {
        val none = AmountKeypad.press(type("123"), "=")
        assertFalse(none.showResult)
        val expr = AmountKeypad.press(type("123+45"), "=")
        assertTrue(expr.showResult)
        assertEquals("168", AmountKeypad.displayText(expr))
    }

    @Test
    fun `result state warns then restarts on next digit`() {
        val result = AmountKeypad.press(type("7+8"), "=")
        val warned = AmountKeypad.press(result, "2")
        assertTrue(warned.resultWarned)
        assertEquals(AmountKeypad.RESULT_WARNING, warned.error)
        assertEquals("15", AmountKeypad.displayText(warned))
        val restarted = AmountKeypad.press(warned, "2")
        assertEquals("2", restarted.amount)
        assertFalse(restarted.showResult)
        assertNull(restarted.error)
    }

    @Test
    fun `delete edits displayed result and clear resets all`() {
        val result = AmountKeypad.press(type("7+8"), "=")
        val deleted = AmountKeypad.press(result, "del")
        assertEquals("1", deleted.amount)
        assertFalse(deleted.showResult)
        val cleared = AmountKeypad.press(deleted, "clear")
        assertEquals(AmountKeypadState(), cleared)
    }

    @Test
    fun `expression evaluation follows Web semantics`() {
        assertEquals(0.0, AmountKeypad.evalExpr("1+2-3")!!, 0.0)
        assertEquals(-5.0, AmountKeypad.evalExpr("-5")!!, 0.0)
        assertEquals(17.34, AmountKeypad.evalExpr("12.34+5")!!, 0.0)
        assertEquals(789.0, AmountKeypad.evalExpr("789+")!!, 0.0)
        assertEquals(2.0, AmountKeypad.evalExpr("5+-3")!!, 0.0)
        assertNull(AmountKeypad.evalExpr(""))
        assertNull(AmountKeypad.evalExpr("abc"))
    }

    @Test
    fun `cents conversion rounds to fen`() {
        assertEquals(1999L, AmountKeypad.cents("19.99")!!)
        assertEquals(1234L, AmountKeypad.cents("12.34")!!)
        assertNull(AmountKeypad.cents("bad"))
    }

    @Test
    fun `isExpression ignores leading negative sign`() {
        assertFalse(AmountKeypad.isExpression("-5"))
        assertTrue(AmountKeypad.isExpression("5+3"))
        assertTrue(AmountKeypad.isExpression("5-3"))
    }
}
