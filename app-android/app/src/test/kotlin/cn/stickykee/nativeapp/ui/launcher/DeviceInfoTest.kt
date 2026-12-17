package cn.stickykee.nativeapp.ui.launcher

import cn.stickykee.nativeapp.common.model.DisplayEntity
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceInfoTest {
    private fun e(
        id: String,
        state: String,
        name: String = id,
        dc: String? = null,
        unit: String? = null,
        attrs: kotlinx.serialization.json.JsonObject? = null,
    ) = DisplayEntity(
        entityId = id,
        domain = id.substringBefore('.'),
        state = state,
        friendlyName = name,
        deviceClass = dc,
        unit = unit,
        attributes = attrs,
        lastUpdated = "2026-12-17T08:16:20.000Z",
    )

    @Test
    fun personInfoResolvesPhoneBatterySignalAndArea() {
        val entities = listOf(
            e(
                "person.xg", "not_home", "先高",
                attrs = buildJsonObject {
                    put("source", "device_tracker.xiao_mi_15_3")
                    putJsonArray("device_trackers") {
                        add("device_tracker.xiao_mi_15_3")
                        add("device_tracker.xiao_mi_15")
                    }
                    putJsonArray("in_zones") {}
                },
            ),
            e("device_tracker.xiao_mi_15_3", "not_home", "小米15-3-原生"),
            e("sensor.xiao_mi_15_3_dian_chi_dian_liang_2", "41", "小米15-3-原生 电池电量", dc = "battery", unit = "%"),
            e("sensor.xiao_mi_15_3_wang_luo_zhi_liang_2", "unavailable", "小米15-3-原生 网络质量"),
            e("sensor.xiao_mi_15_3_wang_luo_lei_xing_2", "unavailable", "小米15-3-原生 网络类型"),
            e("sensor.xiao_mi_15_3_wi_fi_ming_cheng_2", "cekong708", "小米15-3-原生 Wi-Fi 名称"),
            e("sensor.xiao_mi_15_3_suo_zai_wei_zhi_2", "四川省成都市金牛区萃苑公寓网通大厦", "小米15-3-原生 所在位置"),
            e("zone.home", "0", "我的家"),
        ).associateBy { it.entityId }

        val info = deviceInfo(entities.getValue("person.xg"), entities)
        assertEquals("41%", info.battery)
        assertEquals("cekong708", info.signal)
        assertEquals("金牛区", info.area)
        assertEquals("08:16", info.updated)
    }

    @Test
    fun personInZoneUsesZoneNameAndSkipsDeadSensors() {
        val entities = listOf(
            e(
                "person.tu_tu", "home", "涂涂",
                attrs = buildJsonObject {
                    put("source", "device_tracker.0000000000000000")
                    putJsonArray("in_zones") { add("zone.home") }
                },
            ),
            e("device_tracker.0000000000000000", "home", "红米-2"),
            e("sensor.0000000000000000_battery", "unavailable", "红米-2 电池电量", dc = "battery", unit = "%"),
            e("zone.home", "0", "我的家"),
        ).associateBy { it.entityId }

        val info = deviceInfo(entities.getValue("person.tu_tu"), entities)
        assertNull(info.battery)
        assertNull(info.signal)
        assertEquals("我的家", info.area)
    }

    @Test
    fun shortAreaNameExtractsDistrict() {
        assertEquals("金牛区", shortAreaName("四川省成都市金牛区萃苑公寓网通大厦"))
        assertEquals("朝阳区", shortAreaName("北京市朝阳区某小区"))
        assertEquals("天府新区", shortAreaName("四川省成都市天府新区某路"))
        assertEquals("某道路", shortAreaName("某道路"))
    }
}