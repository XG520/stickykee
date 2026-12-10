package cn.stickykee.nativeapp.common.realtime

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 服务端 Go nil slice 会序列化为 JSON null，解析器必须将其视为「无变更」而不是崩溃。 */
class WsFrameParserTest {

    @Test
    fun nullDataAndRemovedAreTreatedAsNoChange() {
        val raw = """{"type":"state","seq":7,"stale":false,"data":null,"removed":null}"""
        val frame = assertNotNull(WsFrameParser.state(raw))
        assertEquals(emptyList(), frame.entities)
        assertEquals(emptyList(), frame.removed)
        assertEquals(7L, frame.seq)
        assertEquals(false, frame.stale)
        assertFalse(frame.hasDataArray)
        assertFalse(frame.hasRemovedArray)
    }

    @Test
    fun validStateArrayAndNullRemovedAreParsed() {
        val raw = """{"type":"state","seq":1,"data":[{"entity_id":"light.a","domain":"light","state":"on","friendly_name":"客厅灯","last_updated":"2026-12-10T10:00:00Z"}],"removed":null}"""
        val frame = assertNotNull(WsFrameParser.state(raw))
        assertEquals(1, frame.entities.size)
        assertEquals("light.a", frame.entities[0].entityId)
        assertTrue(frame.hasDataArray)
        assertFalse(frame.hasRemovedArray)
        assertEquals(emptyList(), frame.removed)
    }

    @Test
    fun prefsKeysAndMalformedFramesFailSoft() {
        assertEquals(
            listOf("launcher_apk"),
            WsFrameParser.keys("""{"type":"prefs","keys":["launcher_apk"],"key":null}"""),
        )
        assertEquals(emptyList(), WsFrameParser.keys("""{"type":"prefs","keys":null}"""))
        assertEquals(listOf("dashboard"), WsFrameParser.keys("""{"type":"prefs","key":"dashboard"}"""))
        assertNull(WsFrameParser.frameType("""[1,2,3]"""))
        assertNull(WsFrameParser.state("""{"type":"pong"}"""))
    }
}
