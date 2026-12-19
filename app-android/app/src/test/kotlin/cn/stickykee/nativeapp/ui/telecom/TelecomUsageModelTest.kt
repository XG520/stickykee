package cn.stickykee.nativeapp.ui.telecom

import cn.stickykee.nativeapp.common.model.DisplayEntity
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TelecomUsageModelTest {
    private val phone = "18584898856"

    private fun sensor(
        metric: TelecomMetric,
        state: String = "1",
        idSuffix: String = metric.sensorKey,
        name: String = "$phone ${metric.label}",
    ) = DisplayEntity(
        entityId = "sensor.unicom_${phone}_$idSuffix",
        domain = "sensor",
        state = state,
        friendlyName = name,
        unit = null,
        attributes = buildJsonObject { },
        lastUpdated = "2026-12-19T10:00:00+08:00",
    )

    private fun fixture(): Map<String, DisplayEntity> {
        val states = mapOf(
            TelecomMetric.MONTH_FEE to "109",
            TelecomMetric.DATA_RATIO to "18.86",
            TelecomMetric.DATA_USED to "45.27",
            TelecomMetric.DATA_TOTAL to "240",
            TelecomMetric.DATA_AVAILABLE to "194.73",
            TelecomMetric.DATA_TOTAL_GENERAL to "40",
            TelecomMetric.DATA_TOTAL_OTHER to "200",
            TelecomMetric.DATA_TOTAL_EXCLUSIVE to "0",
            TelecomMetric.VOICE_RATIO to "16.0",
            TelecomMetric.VOICE_USED to "95",
            TelecomMetric.VOICE_TOTAL to "600",
            TelecomMetric.VOICE_AVAILABLE to "505",
            TelecomMetric.SMS_RATIO to "0.0",
            TelecomMetric.SMS_USED to "0",
            TelecomMetric.SMS_TOTAL to "0",
            TelecomMetric.SMS_AVAILABLE to "0",
            TelecomMetric.BALANCE to "6.64",
            TelecomMetric.OWED to "0",
            TelecomMetric.LAST_MONTH_BALANCE to "115.64",
            TelecomMetric.DATA_CARRIED_OVER to "120",
            TelecomMetric.DATA_EXCEED to "0",
        )
        return TelecomMetric.values().associate { metric ->
            val e = sensor(metric, states[metric] ?: "0")
            e.entityId to e
        }
    }

    @Test
    fun allUserVisibleLabelsAreSupported() {
        val labels = listOf(
            "本月话费", "超支流量", "短信使用比例", "短信总量", "流量使用比例",
            "流量总量(合计)", "流量总量(其他)", "流量总量(通用)", "流量总量(专属)",
            "上月结余话费", "上月转接流量", "剩余短信", "剩余流量(合计)", "剩余流量(其他)",
            "剩余流量(通用)", "剩余流量(专属)", "剩余语音", "已用短信", "已用流量(合计)",
            "已用流量(其他)", "已用流量(通用)", "已用流量(专属)", "已用语音", "语音使用比例",
            "语音总量", "账户欠费", "账户余额",
        )
        assertEquals(27, TelecomMetric.values().size)
        labels.forEach { label ->
            assertNotNull("缺少指标：$label", TelecomMetric.values().firstOrNull { it.label == label })
        }
    }

    @Test
    fun groupsAllSensorsForOnePhoneAccount() {
        val entities = fixture()
        val accounts = telecomAccounts(entities)
        assertEquals(1, accounts.size)
        val account = accounts.first()
        assertEquals("中国联通 · 185****8856", account.title)
        assertEquals("8856", account.accountSuffix)
        assertEquals(27, account.sensorCount)
        assertEquals("¥109.00", account.monthFeeDisplay)
        assertEquals("¥6.64", account.balanceDisplay)
        assertEquals("194.73 GB", account.display(TelecomMetric.DATA_AVAILABLE))
        assertEquals("505 分钟", account.display(TelecomMetric.VOICE_AVAILABLE))
        assertEquals("0 条", account.display(TelecomMetric.SMS_TOTAL))
        assertEquals("18.86%", account.display(TelecomMetric.DATA_RATIO))

        val child = entities.values.first { it.entityId.endsWith("_data_total_general") }
        val resolved = resolveTelecomAccount(child.entityId, entities)
        assertNotNull(resolved)
        assertEquals(account.key, resolved!!.key)
        assertEquals("40.00 GB", resolved.display(TelecomMetric.DATA_TOTAL_GENERAL))
    }

    @Test
    fun childMetricSuffixDoesNotMatchParentTotal() {
        val general = sensor(TelecomMetric.DATA_TOTAL_GENERAL, "40")
        val other = sensor(TelecomMetric.DATA_USED_OTHER, "45.27")
        assertEquals(TelecomMetric.DATA_TOTAL_GENERAL, TelecomMetric.fromEntity(general))
        assertEquals(TelecomMetric.DATA_USED_OTHER, TelecomMetric.fromEntity(other))
    }

    @Test
    fun usageFractionPrefersHaRatioAndFallsBackToDivision() {
        val account = telecomAccounts(fixture()).single()
        assertEquals(0.1886f, account.usageFraction(
            TelecomMetric.DATA_RATIO, TelecomMetric.DATA_USED, TelecomMetric.DATA_TOTAL,
        )!!, 0.0001f)
        assertEquals(0.16f, account.usageFraction(
            TelecomMetric.VOICE_RATIO, TelecomMetric.VOICE_USED, TelecomMetric.VOICE_TOTAL,
        )!!, 0.0001f)

        val noRatio = mapOf(
            TelecomMetric.DATA_USED to sensor(TelecomMetric.DATA_USED, "30"),
            TelecomMetric.DATA_TOTAL to sensor(TelecomMetric.DATA_TOTAL, "120"),
        )
        val fallback = buildAccountForTest(noRatio)
        assertEquals(0.25f, fallback.usageFraction(
            TelecomMetric.DATA_RATIO, TelecomMetric.DATA_USED, TelecomMetric.DATA_TOTAL,
        )!!, 0.0001f)
    }

    @Test
    fun unrelatedBalanceSensorsAreNotTreatedAsTelecom() {
        val generic = DisplayEntity(
            entityId = "sensor.generic_balance",
            domain = "sensor",
            state = "80",
            friendlyName = "账户余额",
            unit = "CNY",
            attributes = buildJsonObject { },
            lastUpdated = "",
        )
        assertFalse(isTelecomSensor(generic))
        assertTrue(telecomAccounts(mapOf(generic.entityId to generic)).isEmpty())
        assertNull(resolveTelecomAccount("sensor.missing", emptyMap()))
    }

    @Test
    fun unknownAndUnavailableStatesAreStable() {
        assertEquals("未知", formatTelecomState("unknown", TelecomMetric.MONTH_FEE))
        assertEquals("—", formatTelecomState("unavailable", TelecomMetric.DATA_AVAILABLE))
        assertEquals("—", formatTelecomState(null, TelecomMetric.SMS_TOTAL))
    }

    private fun buildAccountForTest(
        readings: Map<TelecomMetric, DisplayEntity>,
    ): TelecomAccount {
        val entities = readings.map { (metric, e) ->
            e.copy(entityId = "sensor.unicom_${phone}_${metric.sensorKey}")
        }.associateBy { it.entityId }
        return telecomAccounts(entities).single()
    }
}
