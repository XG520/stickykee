package cn.stickykee.nativeapp.ui.launcher

import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.LauncherItem
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherNumberControlTest {

    private fun entity(
        id: String,
        state: String,
        attrs: Map<String, String> = emptyMap(),
        unit: String? = null,
    ): DisplayEntity = DisplayEntity(
        entityId = id,
        domain = id.substringBefore('.'),
        state = state,
        friendlyName = "风速",
        unit = unit,
        attributes = JsonObject(attrs.mapValues { (_, v) -> JsonPrimitive(v) }),
        lastUpdated = "2026-12-20T12:00:00Z",
    )

    @Test
    fun numberEntitySpecParsesRangeStepAndUnit() {
        val e = entity(
            "number.fan_speed", "3.0",
            mapOf("min" to "1", "max" to "5", "step" to "1", "unit_of_measurement" to "档"),
        )
        val spec = numberControlSpec(e.entityId, e)
        assertEquals("number", spec.domain)
        assertEquals(1.0, spec.min, 1e-9)
        assertEquals(5.0, spec.max, 1e-9)
        assertEquals(1.0, spec.step, 1e-9)
        assertEquals("档", spec.unit)
        assertEquals(0, spec.decimals)
        assertEquals(3.0, spec.current, 1e-9)
        assertTrue(spec.available)
        assertEquals("3档", numberDisplayText(spec.current, spec))
        assertEquals("3档", iconStateLine(LauncherItem(kind = "icon", entityId = e.entityId), e))
    }

    @Test
    fun inputNumberFloatStepSnapsAndFormatsByStepPrecision() {
        val e = entity(
            "input_number.wind", "2.5",
            mapOf("min" to "0", "max" to "10", "step" to "0.5", "unit_of_measurement" to "m/s"),
        )
        val spec = numberControlSpec(e.entityId, e)
        assertEquals("input_number", spec.domain)
        assertEquals(1, spec.decimals)
        assertEquals(2.5, snapNumber(2.6, spec), 1e-9)
        assertEquals(3.0, snapNumber(2.8, spec), 1e-9)
        assertEquals("2.5m/s", numberDisplayText(2.5, spec))
        assertEquals("3.0", numberRawState(3.0, spec))
        assertEquals(10.0, snapNumber(20.0, spec), 1e-9)
        assertEquals(0.0, snapNumber(-5.0, spec), 1e-9)
    }

    @Test
    fun missingAttributesFallbackWithoutCrash() {
        val e = entity("number.unknown_meta", "42")
        val spec = numberControlSpec(e.entityId, e)
        assertEquals(0.0, spec.min, 1e-9)
        assertEquals(100.0, spec.max, 1e-9)
        assertEquals(1.0, spec.step, 1e-9)
        assertEquals(0, spec.decimals)
        assertEquals(42.0, spec.current, 1e-9)
        assertTrue(spec.available)
    }

    @Test
    fun unavailableOrMissingEntityIsNotControllable() {
        val off = entity("number.fan_speed", "unavailable", mapOf("min" to "0", "max" to "100"))
        val offSpec = numberControlSpec(off.entityId, off)
        assertFalse(offSpec.available)

        val missing = numberControlSpec("number.not_found", null)
        assertFalse(missing.available)
        assertEquals("number", missing.domain)
    }

    @Test
    fun sliderMapsDiscreteIndexesToValuesAndBack() {
        val spec = numberControlSpec(
            "number.fan_speed",
            entity("number.fan_speed", "2", mapOf("min" to "1", "max" to "5", "step" to "1")),
        )
        assertEquals(4, numberSliderMax(spec))
        assertEquals(1.0, numberIndexToValue(0.0, spec), 1e-9)
        assertEquals(5.0, numberIndexToValue(4.0, spec), 1e-9)
        assertEquals(3.0, numberIndexToValue(2.0, spec), 1e-9)
        assertEquals(2f, numberValueToIndex(3.0, spec), 1e-4f)
        assertEquals(4f, numberValueToIndex(99.0, spec), 1e-4f)
    }

    @Test
    fun serviceDataUsesSetValuePayloadWithSnappedNumber() {
        val intSpec = numberControlSpec(
            "number.fan_speed",
            entity("number.fan_speed", "3", mapOf("min" to "1", "max" to "5", "step" to "1")),
        )
        val intData = numberServiceData(4.2, intSpec)
        assertEquals(JsonPrimitive(4L), intData["value"])
        assertEquals("4", numberRawState(4.0, intSpec))

        val decSpec = numberControlSpec(
            "input_number.speed",
            entity("input_number.speed", "0.3", mapOf("min" to "0", "max" to "1", "step" to "0.1")),
        )
        val decData = numberServiceData(0.34, decSpec)
        assertEquals("value", decData.keys.single())
        assertEquals("0.3", (decData["value"] as JsonPrimitive).content)
    }

    @Test
    fun numberDomainsAvailableInAddSheetAndOnlyIconUsesNumberControl() {
        assertTrue(LAUNCHER_DOMAINS.contains("number"))
        assertTrue(LAUNCHER_DOMAINS.contains("input_number"))
        assertEquals("数值", domainLabel("number"))
        assertEquals("数值", domainLabel("input_number"))

        val icon = LauncherItem(kind = "icon", entityId = "number.fan_speed")
        assertTrue(isNumberControlItem(icon, "number"))
        assertTrue(isNumberControlItem(LauncherItem(kind = "icon", entityId = "input_number.speed"), "input_number"))
        assertFalse(isNumberControlItem(icon, "sensor"))
        assertFalse(isNumberControlItem(icon, "counter"))
        // 预设卡片仍走原有图表逻辑，不被数值面板抢走
        assertFalse(isNumberControlItem(LauncherItem(kind = "preset", presetId = "line_chart", entityId = "number.fan_speed"), "number"))
    }
}