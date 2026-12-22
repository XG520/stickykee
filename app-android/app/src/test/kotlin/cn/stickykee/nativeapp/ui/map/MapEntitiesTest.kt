package cn.stickykee.nativeapp.ui.map

import cn.stickykee.nativeapp.common.model.DisplayEntity
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 地图位置状态口径：只透传 HA 原生 person / device_tracker state，
 * 所在位置传感器只用于轨迹来源，不参与在家/离家判定。
 */
class MapEntitiesTest {

    private fun entity(
        id: String,
        state: String,
        name: String = id,
        attrs: String = "{}",
    ): DisplayEntity {
        val domain = id.substringBefore('.')
        return DisplayEntity(
            entityId = id,
            domain = domain,
            state = state,
            friendlyName = name,
            lastUpdated = "2026-12-22T10:00:00Z",
            attributes = Json.parseToJsonElement(attrs),
        )
    }

    @Test
    fun deviceTrackerUsesNativeHaState() {
        val home = entity(
            "device_tracker.phone", "home", "手机",
            """{"latitude":30.67,"longitude":104.06,"gps_accuracy":12}""",
        )
        val away = entity(
            "device_tracker.phone_away", "not_home", "备用机",
            """{"latitude":30.70,"longitude":104.10,"gps_accuracy":20}""",
        )
        val zone = entity(
            "device_tracker.phone_zone", "公司", "工作机",
            """{"latitude":30.72,"longitude":104.12,"gps_accuracy":20}""",
        )
        val marks = MapEntities.parsePersons(listOf(home, away, zone)).associateBy { it.entityId }

        assertEquals(true, marks.getValue("device_tracker.phone").home)
        assertEquals("在家", marks.getValue("device_tracker.phone").stateLabel)
        assertEquals(false, marks.getValue("device_tracker.phone_away").home)
        assertEquals("离家", marks.getValue("device_tracker.phone_away").stateLabel)
        assertEquals(false, marks.getValue("device_tracker.phone_zone").home)
        assertEquals("公司", marks.getValue("device_tracker.phone_zone").stateLabel)
        assertEquals(1, MapEntities.homeCount(marks.values.toList()))
    }

    @Test
    fun locationSensorDoesNotParticipateInHomeCountOrMarkers() {
        val tracker = entity(
            "device_tracker.phone", "not_home", "手机",
            """{"latitude":30.67,"longitude":104.06}""",
        )
        val sensor = entity(
            "sensor.phone_suo_zai_wei_zhi", "四川省成都市金牛区", "手机 所在位置",
            """{"latitude":30.67,"longitude":104.06,"lat":30.67,"lng":104.06}""",
        )
        val marks = MapEntities.parsePersons(listOf(tracker, sensor))

        assertEquals(listOf("device_tracker.phone"), marks.map { it.entityId })
        assertFalse(marks.any { it.home })
        assertEquals(0, MapEntities.homeCount(marks))
    }

    @Test
    fun personUsesHaNativeStateAndKeepsSource() {
        val person = entity(
            "person.alice", "home", "Alice",
            """{"latitude":30.67,"longitude":104.06,"source":"device_tracker.alice_phone"}""",
        )
        val mark = MapEntities.parsePersons(listOf(person)).single()

        assertTrue(mark.home)
        assertEquals("在家", mark.stateLabel)
        assertEquals("device_tracker.alice_phone", mark.source)
    }

    @Test
    fun zoneIsOnlyRenderedFromHaZoneEntity() {
        val home = entity(
            "zone.home", "2", "家",
            """{"latitude":30.67,"longitude":104.06,"radius":120}""",
        )
        val work = entity(
            "zone.work", "1", "公司",
            """{"latitude":30.70,"longitude":104.10,"radius":80}""",
        )
        val zones = MapEntities.parseZones(listOf(home, work))

        assertEquals("zone.home", MapEntities.homeZone(zones)?.entityId)
        assertEquals(120.0, zones.first { it.isHome }.radius, 0.0)
        assertEquals("zone.work", zones.first { !it.isHome }.entityId)
    }

    @Test
    fun trackSourcesStillPrefersLocationSensor() {
        val sensor = entity(
            "sensor.phone_suo_zai_wei_zhi", "四川省成都市金牛区", "手机 所在位置",
            """{"latitude":30.67,"longitude":104.06}""",
        )
        val tracker = entity(
            "device_tracker.phone", "home", "手机",
            """{"latitude":30.67,"longitude":104.06}""",
        )
        val sources = MapEntities.trackSources(listOf(tracker, sensor))

        assertEquals("sensor.phone_suo_zai_wei_zhi", sources.first().entityId)
        assertTrue(sources.first().isLocationSensor)
        assertTrue(sources.any { it.entityId == "device_tracker.phone" })
    }
}