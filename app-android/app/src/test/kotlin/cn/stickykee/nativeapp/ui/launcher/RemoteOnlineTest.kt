package cn.stickykee.nativeapp.ui.launcher

import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.RemoteKey
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class RemoteOnlineTest {
    private fun e(id: String, state: String, name: String = id, dc: String? = null) =
        DisplayEntity(
            entityId = id,
            domain = id.substringBefore('.'),
            state = state,
            friendlyName = name,
            deviceClass = dc,
            lastUpdated = "",
        )

    private val tvKeys = listOf(
        RemoteKey(key = "power", entity = "button.ke_ting_dian_shi_dlnatou_ping_power"),
        RemoteKey(key = "up", entity = "button.ke_ting_dian_shi_dlnatou_ping_up"),
        RemoteKey(key = "volume_down", entity = "button.ke_ting_dian_shi_dlnatou_ping_volume_down"),
    )

    private fun tvEntities(sensorState: String) = mapOf(
        "button.ke_ting_dian_shi_dlnatou_ping_power" to e("button.ke_ting_dian_shi_dlnatou_ping_power", "2026-12-17"),
        "media_player.ke_ting_dian_shi_dlnatou_ping" to e("media_player.ke_ting_dian_shi_dlnatou_ping", "off", "客厅电视 DLNA投屏"),
        "sensor.ke_ting_dian_shi_dlnatou_ping_zhuang_tai" to e(
            "sensor.ke_ting_dian_shi_dlnatou_ping_zhuang_tai", sensorState, "客厅电视 DLNA投屏 状态",
        ),
    )

    @Test
    fun infersStatusSensorFromBoundButtons() {
        val id = inferRemoteOnlineSensor(tvKeys, tvEntities("关机"))
        assertEquals("sensor.ke_ting_dian_shi_dlnatou_ping_zhuang_tai", id)
    }

    @Test
    fun powerOnIsOnlineAndPowerOffOrUnavailableIsOffline() {
        val on = resolveRemoteOnline("", tvKeys, tvEntities("开机"))
        assertEquals("sensor.ke_ting_dian_shi_dlnatou_ping_zhuang_tai", on.sensorId)
        assertEquals(true, on.online)

        assertFalse(resolveRemoteOnline("", tvKeys, tvEntities("关机")).online!!)
        assertFalse(resolveRemoteOnline("", tvKeys, tvEntities("离线")).online!!)
        assertFalse(resolveRemoteOnline("", tvKeys, tvEntities("unavailable")).online!!)
        assertFalse(resolveRemoteOnline("", tvKeys, tvEntities("unknown")).online!!)
    }

    @Test
    fun explicitSensorOverridesInference() {
        val entities = tvEntities("关机") + mapOf(
            "binary_sensor.tv_online" to e("binary_sensor.tv_online", "off", "电视 在线", dc = "connectivity"),
        )
        val info = resolveRemoteOnline("binary_sensor.tv_online", tvKeys, entities)
        assertEquals("binary_sensor.tv_online", info.sensorId)
        assertEquals(false, info.online)
    }

    @Test
    fun missingConfiguredSensorIsOfflineButNoSensorIsUnknown() {
        val missing = resolveRemoteOnline("sensor.not_found", tvKeys, emptyMap())
        assertEquals(false, missing.online)
        val unknown = resolveRemoteOnline("", emptyList(), emptyMap())
        assertNull(unknown.online)
        assertTrue(unknown.sensorId.isBlank())
    }
}