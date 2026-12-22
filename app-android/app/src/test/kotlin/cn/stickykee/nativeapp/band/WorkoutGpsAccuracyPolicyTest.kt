package cn.stickykee.nativeapp.band

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 手环运动定位辅助的首点/稳态精度与静止去重策略测试。
 * 这些规则直接决定「手环能否在超时前收到首点」，是星历链路修复的关键回归点。
 */
class WorkoutGpsAccuracyPolicyTest {

    @Test
    fun firstFixAcceptsCoarseAccuracy() {
        assertTrue(WorkoutGpsAccuracyPolicy.acceptAccuracy(150f, hasFix = false))
        assertTrue(WorkoutGpsAccuracyPolicy.acceptAccuracy(300f, hasFix = false))
        assertFalse(WorkoutGpsAccuracyPolicy.acceptAccuracy(301f, hasFix = false))
    }

    @Test
    fun steadyFixKeepsStrictAccuracy() {
        assertTrue(WorkoutGpsAccuracyPolicy.acceptAccuracy(20f, hasFix = true))
        assertTrue(WorkoutGpsAccuracyPolicy.acceptAccuracy(100f, hasFix = true))
        assertFalse(WorkoutGpsAccuracyPolicy.acceptAccuracy(150f, hasFix = true))
    }

    @Test
    fun invalidAccuracyIsRejected() {
        assertFalse(WorkoutGpsAccuracyPolicy.acceptAccuracy(Float.NaN, hasFix = false))
        assertFalse(WorkoutGpsAccuracyPolicy.acceptAccuracy(-1f, hasFix = false))
        assertFalse(WorkoutGpsAccuracyPolicy.acceptAccuracy(Float.POSITIVE_INFINITY, hasFix = true))
    }

    @Test
    fun firstPointAlwaysDelivered() {
        assertTrue(
            WorkoutGpsAccuracyPolicy.shouldDeliver(
                hasFix = false,
                prevTimeMs = 0L,
                prevLatitude = 0.0,
                prevLongitude = 0.0,
                timeMs = 1000L,
                latitude = 30.0,
                longitude = 104.0,
            ),
        )
    }

    @Test
    fun stationaryJitterIsThinnedButMovementPasses() {
        val baseLat = 30.658
        val baseLon = 104.064
        val t0 = 10_000L
        // 1 秒内移动 0.5m（静止抖动）→ 丢弃
        assertFalse(
            WorkoutGpsAccuracyPolicy.shouldDeliver(
                hasFix = true,
                prevTimeMs = t0,
                prevLatitude = baseLat,
                prevLongitude = baseLon,
                timeMs = t0 + 1_000L,
                latitude = baseLat + 0.0000045,
                longitude = baseLon,
            ),
        )
        // 1 秒内移动约 5.5m（步行/骑行）→ 放行
        assertTrue(
            WorkoutGpsAccuracyPolicy.shouldDeliver(
                hasFix = true,
                prevTimeMs = t0,
                prevLatitude = baseLat,
                prevLongitude = baseLon,
                timeMs = t0 + 1_000L,
                latitude = baseLat + 0.00005,
                longitude = baseLon,
            ),
        )
        // 完全静止但已超过心跳间隔 → 放行，保证运动流不断流
        assertTrue(
            WorkoutGpsAccuracyPolicy.shouldDeliver(
                hasFix = true,
                prevTimeMs = t0,
                prevLatitude = baseLat,
                prevLongitude = baseLon,
                timeMs = t0 + WorkoutGpsAccuracyPolicy.MIN_DELIVER_INTERVAL_MS * 5,
                latitude = baseLat,
                longitude = baseLon,
            ),
        )
    }

    @Test
    fun distanceHelperMatchesKnownScale() {
        // 纬度 1° ≈ 111.2 km
        val oneDegreeLat = WorkoutGpsAccuracyPolicy.distanceMeters(30.0, 104.0, 31.0, 104.0)
        assertTrue("1° 纬度应约 111km，实际 $oneDegreeLat", oneDegreeLat in 110_000.0..112_500.0)
        // 同一点距离为 0
        assertEquals(0.0, WorkoutGpsAccuracyPolicy.distanceMeters(30.0, 104.0, 30.0, 104.0), 1e-6)
    }
}
