package cn.stickykee.nativeapp.ui.map

import cn.stickykee.nativeapp.common.model.DisplayEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 地图标记解析：与 Web 端 usePersonMarkers / useZones 口径一致。 */
class MapEntitiesTest {

    private fun entity(
        id: String,
        domain: String = id.substringBefore('.'),
        state: String = "unknown",
        name: String = "",
        attrs: String? = null,
    ) = DisplayEntity(
        entityId = id,
        domain = domain,
        state = state,
        friendlyName = name,
        attributes = attrs?.let { Json.parseToJsonElement(it) as JsonElement },
        lastUpdated = "",
    )

    @Test
    fun personState_matchesWeb() {
        assertEquals(true to "在家", MapEntities.personStateInfo("home"))
        assertEquals(true to "在家", MapEntities.personStateInfo("HOME"))
        assertEquals(false to "离家", MapEntities.personStateInfo("not_home"))
        assertEquals(false to "离家", MapEntities.personStateInfo("away"))
        assertEquals(false to "未知", MapEntities.personStateInfo(""))
        assertEquals(false to "custom", MapEntities.personStateInfo("custom"))
    }

    @Test
    fun parsePersons_filtersByDomainAndCoordinates() {
        val list = listOf(
            entity("person.a", state = "home", name = "阿米", attrs = """{"latitude":31.2,"longitude":121.5}"""),
            entity("device_tracker.b", state = "not_home", name = "小K", attrs = """{"latitude":31.3,"longitude":121.6,"gps_accuracy":12.5}"""),
            entity("light.c", attrs = """{"latitude":31.2,"longitude":121.5}"""),
            entity("person.d", attrs = """{"latitude":null,"longitude":121.5}"""),
            entity("person.e", attrs = null),
            entity("person.f", attrs = """{"latitude":0,"longitude":0}"""),
        )
        val persons = MapEntities.parsePersons(list)
        assertEquals(2, persons.size)
        val byId = persons.associateBy { it.entityId }
        val a = byId["person.a"]!!
        val b = byId["device_tracker.b"]!!
        assertEquals("阿米", a.name)
        assertTrue(a.home)
        assertEquals("在家", a.stateLabel)
        assertEquals("小K", b.name)
        assertFalse(b.home)
        assertEquals(12.5, b.accuracy!!, 0.0001)
    }

    @Test
    fun parsePersons_avatarHasPriorityAndLocationFallback() {
        val list = listOf(
            entity(
                "person.a", state = "home", name = "阿米",
                attrs = """{"latitude":31.2,"longitude":121.5,"entity_picture":"/api/image/1","location_name":"客厅"}""",
            ),
            entity("device_tracker.b", attrs = """{"latitude":31.2,"longitude":121.5,"source":"gps"}"""),
        )
        val persons = MapEntities.parsePersons(list) { id ->
            if (id == "person.a") "data:image/jpeg;base64,AAA" else ""
        }
        val byId = persons.associateBy { it.entityId }
        val a = byId["person.a"]!!
        val b = byId["device_tracker.b"]!!
        assertEquals("data:image/jpeg;base64,AAA", a.avatar)
        assertEquals("/api/image/1", a.picture)
        assertEquals("客厅", a.location)
        assertEquals("", b.avatar)
        assertEquals("gps", b.location)
    }

    @Test
    fun parseZones_homeFirstAndRadiusDefault() {
        val zones = MapEntities.parseZones(
            listOf(
                entity("zone.office", name = "公司", attrs = """{"latitude":31.2,"longitude":121.5}"""),
                entity("zone.home", name = "家", attrs = """{"latitude":31.3,"longitude":121.6,"radius":250}"""),
                entity("zone.bad", attrs = """{"latitude":"xx","longitude":121.6}"""),
            ),
        )
        assertEquals(2, zones.size)
        assertTrue(zones[0].isHome)
        assertEquals("家", zones[0].name)
        assertEquals(250.0, zones[0].radius, 0.0001)
        assertEquals(100.0, zones[1].radius, 0.0001)
        assertEquals("家", MapEntities.homeZone(zones)?.name)
        assertNull(MapEntities.homeZone(emptyList()))
        assertEquals("公司", MapEntities.homeZone(listOf(zones[1]))?.name)
    }

    @Test
    fun homeCount_countsOnlyHomeState() {
        val persons = MapEntities.parsePersons(
            listOf(
                entity("person.a", state = "home", attrs = """{"latitude":31.2,"longitude":121.5}"""),
                entity("person.b", state = "not_home", attrs = """{"latitude":31.2,"longitude":121.5}"""),
            ),
        )
        assertEquals(1, MapEntities.homeCount(persons))
    }
}
