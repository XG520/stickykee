package cn.stickykee.nativeapp.ui.launcher

import cn.stickykee.nativeapp.common.model.RemoteKey
import cn.stickykee.nativeapp.ui.card.defaultHeaterKeys
import cn.stickykee.nativeapp.ui.card.heaterKeysWithDefaults
import cn.stickykee.nativeapp.ui.card.remoteKeyDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeaterStatusKeyTest {
    @Test
    fun defaultHeaterExposesStatusLamp() {
        val keys = defaultHeaterKeys()
        val status = keys.firstOrNull { it.key == "status" }
        assertTrue(status != null)
        assertEquals("状态灯", remoteKeyDef("status").label)
        assertEquals("toggle", status?.service)
    }

    @Test
    fun savedHeaterKeysKeepStatusBindingAndRestoreMissingDefaults() {
        val saved = listOf(
            RemoteKey(key = "status", entity = "switch.heater_status", service = "toggle"),
            RemoteKey(key = "fan", entity = "button.heater_fan", service = "press"),
        )
        val keys = heaterKeysWithDefaults(saved)
        assertEquals("switch.heater_status", keys.first { it.key == "status" }.entity)
        assertEquals("button.heater_fan", keys.first { it.key == "fan" }.entity)
        assertTrue(keys.any { it.key == "warm_high" })
        assertTrue(keys.any { it.key == "warm_low" })
    }
}
