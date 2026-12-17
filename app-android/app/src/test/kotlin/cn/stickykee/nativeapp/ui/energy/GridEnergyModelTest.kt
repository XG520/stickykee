package cn.stickykee.nativeapp.ui.energy

import cn.stickykee.nativeapp.common.model.DisplayEntity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GridEnergyModelTest {
    private val address = "99:8ebafc0513774cbca17df3316f7b3996:02:osg-uc:2612171630:003"

    private fun sensor(
        id: String,
        state: String,
        name: String,
        suffix: String = "6649",
        withAccount: Boolean = true,
    ) = DisplayEntity(
        entityId = id,
        domain = "sensor",
        state = state,
        friendlyName = name,
        unit = "CNY",
        attributes = buildJsonObject {
            if (withAccount) {
                put("address", address)
                put("account_suffix", suffix)
            }
        },
        lastUpdated = "2026-12-17T16:30:29+08:00",
    )

    private fun clean(metric: String, state: String, name: String) =
        sensor("sensor.ke_ting_99_8ebafc_6649_$metric", state, name)

    private fun dirty(metric: String, state: String, name: String) =
        sensor("sensor.99_8ebafc_6649_$metric", state, name)

    private fun fixture(): Map<String, DisplayEntity> {
        val list = listOf(
            clean("account_balance", "80.82", "资阳 账户余额"),
            dirty("account_balance", "80.82", "99:8ebafc 6649 账户余额"),
            clean("current_year_charge", "194.5", "资阳 本年累计电费"),
            dirty("current_year_charge", "194.5", "99:8ebafc 6649 本年累计电费"),
            clean("current_year_usage", "441", "资阳 本年累计电量"),
            clean("last_month_meter_reading", "unknown", "资阳 上月抄表读数"),
            clean("data_staleness_days", "1", "资阳 数据滞后天数"),
            // 非国家电网传感器，不应被纳入
            sensor("sensor.random_power", "12", "随便一个功率", suffix = "", withAccount = false),
        )
        return list.associateBy { it.entityId }
    }

    @Test
    fun accountsGroupDuplicatesAndPreferCleanNames() {
        val entities = fixture()
        val accounts = gridEnergyAccounts(entities)
        assertEquals(1, accounts.size)
        val acc = accounts.first()
        assertEquals("国家电网 · 资阳", acc.title)
        assertEquals("资阳", acc.region)
        assertEquals("6649", acc.accountSuffix)
        assertEquals("sensor.ke_ting_99_8ebafc_6649_account_balance", acc.anchorEntityId)
        assertEquals(5, acc.sensorCount)
        assertEquals("¥80.82", acc.balanceDisplay)
        assertEquals(80.82, acc.value(GridMetric.ACCOUNT_BALANCE)!!, 0.001)
        assertEquals("¥194.50", acc.display(GridMetric.YEAR_CHARGE))
        assertEquals("441.00 kWh", acc.display(GridMetric.YEAR_USAGE))
        assertEquals("未知", acc.display(GridMetric.LAST_METER_READING))
        assertEquals("1 天", acc.display(GridMetric.STALE_DAYS))
        assertEquals("—", acc.display(GridMetric.MONTH_USAGE))
        assertEquals(1L, acc.staleDays)
        assertEquals("16:30", acc.updatedTime)
        // 选中重复的脏实体也能解析回同一个账户
        val resolved = resolveGridEnergy("sensor.99_8ebafc_6649_account_balance", entities)
        assertNotNull(resolved)
        assertEquals(acc.key, resolved!!.key)
        // 任意同账户传感器都能解析
        assertEquals(acc.key, resolveGridEnergy("sensor.ke_ting_99_8ebafc_6649_current_year_usage", entities)!!.key)
    }

    @Test
    fun formattingHandlesUnitsAndUnknownStates() {
        assertEquals("¥0.00", formatGridState("0", GridMetric.MONTH_COST))
        assertEquals("2.00 kWh", formatGridState("2.0", GridMetric.LAST_SETTLED_USAGE))
        assertEquals("未知", formatGridState("unknown", GridMetric.AMOUNT_DUE))
        assertEquals("—", formatGridState("unavailable", GridMetric.AMOUNT_DUE))
        assertEquals("—", formatGridState(null, GridMetric.AMOUNT_DUE))
        assertEquals("1 天", formatGridState("1.0", GridMetric.STALE_DAYS))
        assertEquals("未知", formatGridState("unknown", GridMetric.LAST_METER_READING))
    }

    @Test
    fun stateGridSensorDetectionRejectsUnrelatedEntities() {
        val entities = fixture()
        assertTrue(isStateGridSensor(entities["sensor.ke_ting_99_8ebafc_6649_account_balance"]!!))
        assertFalse(isStateGridSensor(entities["sensor.random_power"]!!))
        val update = sensor("update.guo_jia_dian_wang_dian_li_sgcc_power", "off", "国家电网 更新", withAccount = false)
        assertFalse(isStateGridSensor(update))
        assertNull(resolveGridEnergy("", entities))
        assertNull(resolveGridEnergy("sensor.missing", emptyMap()))
        assertTrue(gridEnergyAccounts(emptyMap()).isEmpty())
    }

    @Test
    fun breakdownMetricsStayAlignedWithLabels() {
        assertEquals(4, MONTH_BREAKDOWN_METRICS.size)
        assertEquals(4, DAILY_BREAKDOWN_METRICS.size)
        assertEquals(4, GRID_BREAKDOWN_LABELS.size)
        assertTrue(MONTH_BREAKDOWN_METRICS.all { it.section == "本月" })
        assertTrue(DAILY_BREAKDOWN_METRICS.all { it.section == "昨日" })
    }
}