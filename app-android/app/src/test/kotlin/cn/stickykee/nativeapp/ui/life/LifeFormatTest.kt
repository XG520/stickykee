package cn.stickykee.nativeapp.ui.life

import cn.stickykee.nativeapp.common.model.FinDayStat
import cn.stickykee.nativeapp.common.model.FinTransaction
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 生活概览展示口径：与 Web 端 utils/finance.js 与 InventoryHomeView 的计算保持一致。 */
class LifeFormatTest {

    private fun tx(
        type: String = "expense",
        amount: Long = 1234L,
        category: String = "餐饮",
        note: String = "",
        account: String = "现金",
        toAccount: String = "",
        tags: String = "",
        source: String = "manual",
        payMethod: String = "",
        createdBy: String = "",
        occurredAt: String = "2026-12-10T19:00:00+08:00",
    ) = FinTransaction(
        id = 1L,
        type = type,
        amount = amount,
        accountId = 1L,
        accountName = account,
        toAccountId = 0L,
        toAccountName = toAccount,
        categoryId = 1L,
        categoryName = category,
        categoryParent = "",
        currency = "CNY",
        origAmount = 0L,
        fxRate = 0.0,
        note = note,
        tags = tags,
        source = source,
        payMethod = payMethod,
        refType = "",
        refId = 0L,
        occurredAt = occurredAt,
        createdBy = createdBy,
        createdAt = "",
        updatedAt = "",
    )

    @Test
    fun money_usesTwoDecimalsAndThousandsSeparator() {
        assertEquals("¥0.00", formatMoney(0L))
        assertEquals("¥1,234.56", formatMoney(123456L))
        assertEquals("¥-123.45", formatMoney(-12345L))
        assertEquals("¥1,000,000.00", formatMoney(100_000_000L))
    }

    @Test
    fun shortMoney_matchesWebThresholds() {
        assertEquals("", formatShortMoney(0L))
        assertEquals("100", formatShortMoney(10_000L))
        assertEquals("15.5", formatShortMoney(1550L))
        assertEquals("123.5万", formatShortMoney(123_456_789L))
    }

    @Test
    fun monthTextAndShift_crossYear() {
        assertEquals("2026年12月", monthText("2026-12"))
        assertEquals("2027-01", shiftMonth("2026-12", 1))
        assertEquals("2025-12", shiftMonth("2026-01", -1))
        assertEquals("非法", shiftMonth("非法", 1))
        assertEquals("2026-12", currentMonth(LocalDate.of(2026, 12, 10)))
    }

    @Test
    fun todayLabel_usesChineseWeekday() {
        assertEquals("12月10日 周四", todayLabel(LocalDate.of(2026, 12, 10)))
        assertEquals("12月13日 周日", todayLabel(LocalDate.of(2026, 12, 13)))
    }

    @Test
    fun calendarCells_startsOnMondayAndMarksToday() {
        val cells = calendarCells(
            month = "2024-01",
            byDay = listOf(FinDayStat("2024-01-03", 12345L, 0L), FinDayStat("2024-01-20", 0L, 8800L)),
            today = "2024-01-15",
        )
        assertEquals(31, cells.size) // 2024-01-01 是周一，无前置空格
        assertEquals(1, cells.first()!!.day)
        assertEquals(12345L, cells[2]!!.expense)
        assertTrue(cells[14]!!.isToday)
        assertFalse(cells[13]!!.isToday)
        assertEquals(8800L, cells[19]!!.income)
    }

    @Test
    fun calendarCells_leadsBlankCellsBeforeFirstWeekday() {
        val cells = calendarCells("2024-02", emptyList(), "2024-02-10")
        assertEquals(3, cells.takeWhile { it == null }.size) // 2024-02-01 周四
        assertEquals(29, cells.size - 3) // 闰年 2 月
    }

    @Test
    fun sparkValues_padsMissingDaysAndRatiosNormalize() {
        val today = LocalDate.of(2026, 12, 10)
        val values = sparkValues(
            listOf(FinDayStat(today.minusDays(2).toString(), 500L, 0L)),
            today,
        )
        assertEquals(7, values.size)
        assertEquals(500L, values[4])
        assertEquals(0L, values[0])
        val ratios = sparkRatios(values)
        assertEquals(1f, ratios[4])
        assertEquals(0f, ratios[0])
        assertEquals(listOf(0f, 0f), sparkRatios(listOf(0L, 0L)))
    }

    @Test
    fun recentRows_followLedgerHelpers() {
        assertEquals("餐饮", recentTitle(tx()))
        assertEquals("备注", recentTitle(tx(category = "", note = "备注")))
        assertEquals("未分类", recentTitle(tx(category = "", note = "")))
        assertEquals("-¥12.34", amountText(tx()))
        assertEquals("+¥12.34", amountText(tx(type = "income")))
        assertEquals("¥12.34", amountText(tx(type = "transfer")))
        assertEquals("今天 19:00", formatWhen("2026-12-10T19:00:00+08:00", "2026-12-10", "2026-12-09"))
        assertEquals("昨天 08:05", formatWhen("2026-12-09T08:05:00Z", "2026-12-10", "2026-12-09"))
        assertEquals("12月1日 08:05", formatWhen("2026-12-01T08:05:00Z", "2026-12-10", "2026-12-09"))
        assertNull(formatWhen("", "2026-12-10", "2026-12-09"))
        assertEquals("今天 19:00 · 现金", recentSub(tx(), "2026-12-10", "2026-12-09"))
        assertEquals(
            "今天 19:00 · 现金 → 银行卡",
            recentSub(tx(type = "transfer", toAccount = "银行卡"), "2026-12-10", "2026-12-09"),
        )
    }

    @Test
    fun sourceLabel_matchesWebTxSource() {
        assertEquals("自动记账", sourceLabel("notification"))
        assertEquals("账单导入", sourceLabel("import"))
        assertEquals("库存记账", sourceLabel("inventory"))
        assertEquals("购物记账", sourceLabel("shopping"))
        assertNull(sourceLabel("manual"))
        assertNull(sourceLabel(""))
    }

    @Test
    fun payMethodLabel_matchesWebLabels() {
        assertEquals("现金", payMethodLabel("cash"))
        assertEquals("电子钱包", payMethodLabel("ewallet"))
        assertEquals("银行卡", payMethodLabel("card"))
        assertEquals("自动", payMethodLabel("auto"))
        assertNull(payMethodLabel(""))
    }

    @Test
    fun ledgerRows_showCreatorAndSource() {
        assertEquals("小明", creatorOf(tx(createdBy = "小明")))
        assertEquals("", creatorOf(tx()))
        assertEquals("现金 · 备注 · #工作 #聚餐 · 电子钱包", ledgerSub(tx(note = "备注", tags = "工作,聚餐", payMethod = "ewallet")))
        assertEquals("未填写备注", ledgerSub(tx(account = "")))
        assertEquals("转账", ledgerTitle(tx(type = "transfer")))
        assertEquals("现金 → 银行卡", ledgerSub(tx(type = "transfer", toAccount = "银行卡")))
    }

    @Test
    fun dayGroups_keepsOrderAndSumsExpenseOnly() {
        val today = "2026-12-10"
        val yesterday = "2026-12-09"
        val groups = dayGroups(
            listOf(
                tx(occurredAt = "2026-12-10T19:00:00+08:00", amount = 1000L),
                tx(occurredAt = "2026-12-10T09:00:00+08:00", type = "income", amount = 500L),
                tx(occurredAt = "2026-12-09T08:00:00+08:00", amount = 200L),
            ),
            today,
            yesterday,
        )
        assertEquals(2, groups.size)
        assertEquals("今天", groups[0].label)
        assertEquals(1000L, groups[0].expense) // 当日只统计支出，与 Web dayExpense 一致
        assertEquals(2, groups[0].items.size)
        assertEquals("昨天", groups[1].label)
        assertEquals(200L, groups[1].expense)
        assertEquals("12月1日 周二", dayLabel("2026-12-01", today, yesterday))
    }

    @Test
    fun inventoryStats_parsesLoosePayloads() {
        val json = Json.parseToJsonElement("""{"total":12.5,"expiring":2,"low_stock":1}""")
        val inv = parseInventoryStats(json)
        assertEquals(12.5, inv.total, 0.0)
        assertEquals(2, inv.expiring)
        assertEquals(1, inv.lowStock)
        assertTrue(inv.hasAlert)
        assertEquals("12.5", inv.totalText)

        val empty = parseInventoryStats(Json.parseToJsonElement("null"))
        assertEquals(0.0, empty.total, 0.0)
        assertFalse(empty.hasAlert)
        assertEquals("0", empty.totalText)

        val strings = parseInventoryStats(Json.parseToJsonElement("""{"total":"8","expiring":"3"}"""))
        assertEquals(8.0, strings.total, 0.0)
        assertEquals(3, strings.expiring)
        assertEquals("8", strings.totalText)
    }
}
