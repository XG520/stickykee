package cn.stickykee.nativeapp.ui.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputBooleanDomainTest {
    @Test
    fun inputBooleanCanBeAddedAsToggleControl() {
        assertTrue(LAUNCHER_DOMAINS.contains("input_boolean"))
        assertTrue(CONTROL_DOMAINS.contains("input_boolean"))
        assertFalse(EXECUTE_DOMAINS.contains("input_boolean"))
    }

    @Test
    fun inputBooleanExposesToggleActions() {
        val actions = actionsFor("input_boolean")
        assertTrue(actions.contains("toggle"))
        assertTrue(actions.contains("turn_on"))
        assertTrue(actions.contains("turn_off"))
        assertEquals("布尔开关", domainLabel("input_boolean"))
    }
}
