package cn.stickykee.nativeapp.common.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 传感器闸门回归：距离、新鲜度、精度、车速滞回、网络点跳飞、里程累计、device_tracker 去抖。
 * 注意 assertEquals(double, double) 必须带 delta。
 */
class SensorGatesTest {

    @Test
    fun distanceMatchesExpectedMeters() {
        assertEquals(111194.9, SensorGates.distanceMeters(0.0, 0.0, 1.0, 0.0), 1.0)
        assertEquals(0.0, SensorGates.distanceMeters(31.2304, 121.4737, 31.2304, 121.4737), 1e-6)
        // 约 100m 纬度差（0.0009°）
        assertEquals(100.07, SensorGates.distanceMeters(31.2304, 121.4737, 31.2313, 121.4737), 1.5)
    }

    @Test
    fun freshnessClosesAtBoundaryAndRejectsFutureClockJump() {
        assertTrue(SensorGates.isFresh(SensorGates.FRESH_MAX_MS))
        assertFalse(SensorGates.isFresh(SensorGates.FRESH_MAX_MS + 1))
        assertFalse(SensorGates.isFresh(-1L))
        // 30s 前的缓存 fix（注册监听瞬间投递）必须判为过期
        assertFalse(SensorGates.isFresh(30_000L))
    }

    @Test
    fun accuracyGateAllowsUnreportedAccuracy() {
        assertTrue(SensorGates.accuracyOk(-1.0))
        assertTrue(SensorGates.accuracyOk(100.0))
        assertFalse(SensorGates.accuracyOk(100.1))
        assertFalse(SensorGates.accuracyOk(150.0, 100.0))
    }

    @Test
    fun drivingHysteresisKeepsStateInsideBand() {
        assertFalse(SensorGates.drivingState(prevOn = false, speedKmh = 4.9))
        assertTrue(SensorGates.drivingState(prevOn = false, speedKmh = 5.0))
        assertTrue(SensorGates.drivingState(prevOn = true, speedKmh = 4.9))
        assertFalse(SensorGates.drivingState(prevOn = true, speedKmh = 1.9))
        assertFalse(SensorGates.drivingState(prevOn = false, speedKmh = 2.0))
    }

    @Test
    fun networkPointIsRejectedWhenJumpingFromTrustedAnchor() {
        // 距锚点 480m：可信
        assertTrue(SensorGates.networkTrusted(anchorAgeMs = 60_000L, distanceToAnchorM = 480.0, distanceToPrevNetM = -1.0))
        // 距锚点 900m 且无上一个网络点：跳飞，不采信
        assertFalse(SensorGates.networkTrusted(anchorAgeMs = 60_000L, distanceToAnchorM = 900.0, distanceToPrevNetM = -1.0))
        // 距锚点 900m 但连续两次网络点相近（90m）：自洽，采信
        assertTrue(SensorGates.networkTrusted(anchorAgeMs = 60_000L, distanceToAnchorM = 900.0, distanceToPrevNetM = 90.0))
        // 锚点过期（11 分钟）：不再用锚点校验
        assertTrue(SensorGates.networkTrusted(anchorAgeMs = 660_000L, distanceToAnchorM = 3000.0, distanceToPrevNetM = -1.0))
    }

    @Test
    fun tripAccumulationOnlyCountsGatedSteps() {
        assertEquals(1.25, SensorGates.accumulateTripKm(1.0, 250.0, 30.0, 15_000L), 1e-9)
        // 精度 60m 超过 50m：不计
        assertEquals(1.0, SensorGates.accumulateTripKm(1.0, 250.0, 60.0, 15_000L), 1e-9)
        // 间隔 31s：不计
        assertEquals(1.0, SensorGates.accumulateTripKm(1.0, 250.0, 30.0, 31_000L), 1e-9)
        // 位移 1.5m 抖动、以及 2.5km 漂移跳变：都不计入
        assertEquals(1.0, SensorGates.accumulateTripKm(1.0, 1.5, 30.0, 5_000L), 1e-9)
        assertEquals(1.0, SensorGates.accumulateTripKm(1.0, 2500.0, 30.0, 15_000L), 1e-9)
    }

    @Test
    fun geocodeCacheOnlyReusedNearSamePoint() {
        assertTrue(SensorGates.geocodeCacheReusable(hasCache = true, hasCachePoint = true, movedMeters = 20.0))
        // 位移超过 100m 必须重新解析，不能沿用旧家地址
        assertFalse(SensorGates.geocodeCacheReusable(hasCache = true, hasCachePoint = true, movedMeters = 11_460.0))
        assertFalse(SensorGates.geocodeCacheReusable(hasCache = true, hasCachePoint = true, movedMeters = 100.0))
        // 没有缓存坐标时无法判断距离，不能复用
        assertFalse(SensorGates.geocodeCacheReusable(hasCache = true, hasCachePoint = false, movedMeters = 0.0))
        // 无缓存文本或非法位移不能复用
        assertFalse(SensorGates.geocodeCacheReusable(hasCache = false, hasCachePoint = true, movedMeters = 0.0))
        assertFalse(SensorGates.geocodeCacheReusable(hasCache = true, hasCachePoint = true, movedMeters = -1.0))
    }

    @Test
    fun trackerPushDebouncesMovementButReconcilesWhenIdle() {
        assertTrue(SensorGates.trackerPushDecision(hasBase = false, movedM = 0.0, sinceLastPushMs = 0L, fixAgeMs = 5_000L))
        assertTrue(SensorGates.trackerPushDecision(hasBase = true, movedM = 60.0, sinceLastPushMs = 1_000L, fixAgeMs = 5_000L))
        // 移动了但点不新鲜：压住等下一个新鲜点
        assertFalse(SensorGates.trackerPushDecision(hasBase = true, movedM = 60.0, sinceLastPushMs = 1_000L, fixAgeMs = 30_000L))
        // 静止 <50m：满 10 分钟才重推对齐
        assertFalse(SensorGates.trackerPushDecision(hasBase = true, movedM = 10.0, sinceLastPushMs = 60_000L, fixAgeMs = 5_000L))
        assertTrue(SensorGates.trackerPushDecision(hasBase = true, movedM = 10.0, sinceLastPushMs = 600_000L, fixAgeMs = 5_000L))
    }
}
