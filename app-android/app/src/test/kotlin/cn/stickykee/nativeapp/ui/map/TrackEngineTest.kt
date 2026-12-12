package cn.stickykee.nativeapp.ui.map

import cn.stickykee.nativeapp.common.api.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 轨迹回放纯逻辑：时间插值、速率、进度与「已走过路径」渐进绘制的点数。 */
class TrackEngineTest {

    private val pts = listOf(
        TrackPoint(1_000L, 30.0, 104.0),
        TrackPoint(2_000L, 30.001, 104.001),
        TrackPoint(4_000L, 30.003, 104.003),
        TrackPoint(8_000L, 30.007, 104.007),
    )

    @Test
    fun walkedCount_clampsBeforeFirstAndAfterLast() {
        assertEquals(0, TrackEngine.walkedCount(emptyList(), 1_500L))
        assertEquals(0, TrackEngine.walkedCount(pts, 999L))
        assertEquals(1, TrackEngine.walkedCount(pts, 1_000L))
        assertEquals(pts.size, TrackEngine.walkedCount(pts, 8_000L))
        assertEquals(pts.size, TrackEngine.walkedCount(pts, 99_999L))
    }

    @Test
    fun walkedCount_countsOnlyPointsAtOrBeforeVirtualTime() {
        assertEquals(1, TrackEngine.walkedCount(pts, 1_500L))
        assertEquals(2, TrackEngine.walkedCount(pts, 2_000L))
        assertEquals(2, TrackEngine.walkedCount(pts, 3_999L))
        assertEquals(3, TrackEngine.walkedCount(pts, 4_000L))
        assertEquals(3, TrackEngine.walkedCount(pts, 7_999L))
    }

    @Test
    fun samplePositionAt_interpolatesBetweenWalkedAndNextPoint() {
        val p = TrackEngine.samplePositionAt(pts, 3_000L)!!
        assertEquals(30.002, p.first, 1e-9)
        assertEquals(104.002, p.second, 1e-9)
        assertEquals(30.0 to 104.0, TrackEngine.samplePositionAt(pts, 0L))
        assertEquals(30.007 to 104.007, TrackEngine.samplePositionAt(pts, 99_999L))
    }

    @Test
    fun rate_andProgress_matchSixtySecondBaseline() {
        assertEquals(0.0, TrackEngine.calculateRate(1_000L, 1_000L, 1.0), 1e-9)
        assertEquals(1.0, TrackEngine.calculateRate(1_000L, 61_000L, 1.0), 1e-9)
        assertEquals(2.0, TrackEngine.calculateRate(1_000L, 61_000L, 2.0), 1e-9)
        assertEquals(0.5f, TrackEngine.progressAt(31_000L, 1_000L, 61_000L), 1e-6f)
        assertEquals(31_000L, TrackEngine.timeAtProgress(0.5f, 1_000L, 61_000L))
    }

    @Test
    fun stats_formatsDistanceDurationAndAverageSpeed() {
        val s = TrackEngine.stats(pts)
        assertEquals(4, s.points)
        assertEquals(7_000L, s.durationMs)
        assertTrue(s.meters > 0.0)
        assertTrue(s.distanceText.isNotBlank())
        assertEquals("0 分钟", s.durationText)
        // 3600 米 / 60 秒 = 60 m/s = 216 km/h
        assertEquals("216.0 km/h", TrackEngine.Stats(2, 3600.0, 60_000L).avgSpeedText)
        assertEquals("—", TrackEngine.Stats(0, 0.0, 0L).avgSpeedText)
    }
}
