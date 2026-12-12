package cn.stickykee.nativeapp.common.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * `floorplan_doc` 解析：与 Web 端 `app/src/utils/floorplanDoc.js` 同构。
 * 重点锁住三处容易写错的单位/形状：
 * 1. 墙 `pts` / 房间 `poly` 是 `[x,y]` 数组（不是 `{x,y}` 对象），单位 cm；
 * 2. 洞口 `offset/width/height` 是 cm（门 90 / 窗 130），几何层要米；
 * 3. 家具 `w/d/h` 是 cm，旧文档可能是米（≤5 视为米）。
 */
class FloorplanDocParseTest {

    @Test
    fun `空文档返回 null`() {
        assertNull(FloorplanDocParser.parse(null))
        assertNull(FloorplanDocParser.parse("   "))
        assertNull(FloorplanDocParser.parse("not json"))
        assertNull(FloorplanDocParser.parse("""{"canvas":{"w":1000,"h":800}}"""))
    }

    @Test
    fun `墙点数组与洞口厘米归一化`() {
        val raw = """
            {"version":1,"canvas":{"w":1000,"h":900,"grid":20},
             "floors":[{"id":"f1","name":"一层",
               "walls":[{"id":"w1","pts":[[-50,770],[450,770]],"h":2.8,"t":0.12}],
               "openings":[{"id":"o1","wallId":"w1","offset":20,"width":90,"height":200,"kind":"door"},
                           {"id":"o2","wallId":"w1","offset":300,"width":120,"height":130,"kind":"window"}],
               "furniture":[{"id":"fr1","name":"单人床","x":60,"y":520,"w":180,"d":210,"h":56,
                             "rotation":90,"elev":0}],
               "rooms":[{"id":"r1","name":"客厅","area":18.5,
                         "poly":[[0,0],[400,0],[400,300],[0,300]],"color":"#e6e1d7"}],
               "devices":[{"id":"d1","entityId":"light.ke_ting_deng","x":200,"y":150,"size":26,"roomId":"r1"}]
             }]}
        """.trimIndent()

        val doc = FloorplanDocParser.parse(raw)
        assertNotNull(doc)
        assertEquals(1000f, doc.canvasW)
        assertEquals(900f, doc.canvasH)
        assertEquals(1, doc.floor.walls.size)

        val wall = doc.floor.walls.first()
        assertEquals(2, wall.pts.size)
        assertEquals(-50f, wall.pts[0].x, 0.001f)
        assertEquals(770f, wall.pts[1].y, 0.001f)
        assertEquals(0.12f, wall.thickness, 0.0001f)

        // 洞口：cm → m（20cm / 90cm / 200cm）
        val door = doc.floor.openings.first { it.kind == "door" }
        assertEquals(0.20f, door.offset, 0.0001f)
        assertEquals(0.90f, door.width, 0.0001f)
        assertEquals(2.00f, door.height, 0.0001f)
        val window = doc.floor.openings.first { it.kind == "window" }
        assertEquals(1.20f, window.width, 0.0001f)
        assertEquals(1.30f, window.height, 0.0001f)

        // 家具：cm 保持 cm
        val bed = doc.floor.furniture.first()
        assertEquals(180f, bed.w, 0.001f)
        assertEquals(210f, bed.d, 0.001f)
        assertEquals(56f, bed.h, 0.001f)
        assertEquals(0f, bed.elev, 0.001f)

        // 房间多边形与设备锚点
        assertEquals(4, doc.floor.rooms.first().poly.size)
        assertEquals("r1", doc.floor.devices.first().roomId)
        assertEquals("light.ke_ting_deng", doc.floor.devices.first().entityId)
    }

    @Test
    fun `旧文档的米制家具与墙厚兼容`() {
        val raw = """
            {"canvas":{"w":800,"h":600},
             "floors":[{"walls":[{"id":"w1","pts":[[0,0],[300,0]],"h":2.7,"t":12}],
                        "furniture":[{"id":"f1","name":"沙发","x":100,"y":100,"w":1.8,"d":0.9,"h":0.8,"rotation":0}],
                        "rooms":[]}]}
        """.trimIndent()
        val doc = FloorplanDocParser.parse(raw)
        assertNotNull(doc)
        // 墙厚 12 → 0.12m
        assertEquals(0.12f, doc.floor.walls.first().thickness, 0.0001f)
        // 家具 1.8m → 180cm
        val sofa = doc.floor.furniture.first()
        assertEquals(180f, sofa.w, 0.001f)
        assertEquals(90f, sofa.d, 0.001f)
        assertEquals(80f, sofa.h, 0.001f)
        assertTrue(doc.floor.openings.isEmpty())
    }

    @Test
    fun `域优先级与开关语义`() {
        assertEquals(
            "light.a",
            FloorplanDomains.pickPrimary(listOf("sensor.b", "switch.c", "light.a")),
        )
        assertEquals("cover.c", FloorplanDomains.pickPrimary(listOf("cover.c", "sensor.b")))
        assertTrue(FloorplanDomains.isActive("light", "on"))
        assertTrue(FloorplanDomains.isActive("cover", "open"))
        assertTrue(!FloorplanDomains.isControllable("sensor"))
        assertTrue(FloorplanDomains.isReadOnly("binary_sensor"))
    }
}
