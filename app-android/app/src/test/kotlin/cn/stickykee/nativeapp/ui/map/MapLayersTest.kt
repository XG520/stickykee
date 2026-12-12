package cn.stickykee.nativeapp.ui.map

import cn.stickykee.nativeapp.common.api.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 图层/3D 视角状态与轨迹统计的纯逻辑校验。 */
class MapLayersTest {

    @Test
    fun with3D_togglesBuildingsAndTilt() {
        val flat = MapViewStyle()
        assertFalse(flat.is3D)
        val d3 = MapLayers.with3D(flat, true)
        assertTrue(d3.is3D)
        assertTrue(d3.buildings3D)
        assertEquals(MAP_TILT_3D, d3.tilt)
        val back = MapLayers.with3D(d3, false)
        assertFalse(back.is3D)
        assertEquals(0f, back.tilt)
    }

    @Test
    fun clampTilt_andWithTilt() {
        assertEquals(0f, MapLayers.clampTilt(-10f))
        assertEquals(MAP_TILT_MAX, MapLayers.clampTilt(999f))
        val s = MapLayers.withTilt(MapViewStyle(), 30f)
        assertEquals(30f, s.tilt)
        assertTrue(s.is3D)
        assertTrue(s.buildings3D)
        assertEquals(0f, MapLayers.withTilt(s, 0f).tilt)
    }

    @Test
    fun layerAndBearing() {
        val s = MapLayers.withLayer(MapViewStyle(), MapLayer.Satellite)
        assertEquals(MapLayer.Satellite, s.layer)
        assertEquals(10f, MapLayers.normalizeBearing(370f), 0.001f)
        assertEquals(350f, MapLayers.normalizeBearing(-10f), 0.001f)
    }

    @Test
    fun trackStats_distanceAndDuration() {
        val pts = listOf(
            TrackPoint(1000L, 31.2, 121.5),
            TrackPoint(61000L, 31.201, 121.5),
            TrackPoint(121000L, 31.202, 121.5),
        )
        val st = TrackEngine.stats(pts)
        assertEquals(3, st.points)
        assertEquals(120000L, st.durationMs)
        assertTrue(st.meters > 200 && st.meters < 240)
        assertEquals("2 分钟", st.durationText)
        assertEquals("${st.meters.toInt()} 米", st.distanceText)
        assertEquals("0 分钟", TrackEngine.stats(emptyList()).durationText)
    }
}
