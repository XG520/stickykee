package cn.stickykee.nativeapp.service

import cn.stickykee.nativeapp.common.util.SensorGates
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 耗电优化相关纯逻辑：定位按需注册、配置刷新节流。 */
class BatteryOptimizationPolicyTest {

    @Test
    fun batteryOnlyKeysDoNotNeedLocation() {
        assertFalse(SensorGates.needsLocation(setOf("battery_level", "battery_state", "connection_type"), false))
        assertFalse(SensorGates.needsLocation(setOf("light_sensor", "proximity"), false))
    }

    @Test
    fun locationSensorKeysNeedLocation() {
        assertTrue(SensorGates.needsLocation(setOf("geocoded_location"), false))
        assertTrue(SensorGates.needsLocation(setOf("battery_level", "gps_accuracy"), false))
        assertTrue(SensorGates.needsLocation(setOf("altitude"), false))
    }

    @Test
    fun trackEnabledNeedsLocationEvenWithoutLocationSensors() {
        assertTrue(SensorGates.needsLocation(setOf("battery_level"), true))
    }

    @Test
    fun configRefreshIsThrottledButFirstCallRunsImmediately() {
        val gap = 5 * 60_000L
        assertTrue(SensorGates.configRefreshDue(nowElapsedMs = 1_000L, lastRefreshElapsedMs = 0L, gapMs = gap))
        assertFalse(SensorGates.configRefreshDue(nowElapsedMs = 10_000L, lastRefreshElapsedMs = 1_000L, gapMs = gap))
        assertTrue(SensorGates.configRefreshDue(nowElapsedMs = 301_000L, lastRefreshElapsedMs = 1_000L, gapMs = gap))
    }
}