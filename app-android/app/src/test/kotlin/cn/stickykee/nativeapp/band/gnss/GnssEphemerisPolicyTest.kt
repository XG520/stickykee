package cn.stickykee.nativeapp.band.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 星历缓存/刷新策略测试：TTL 分级、冷却节流、退避重试、有效数据门槛。
 */
class GnssEphemerisPolicyTest {

    private val hour = 60L * 60 * 1000
    private val day = 24 * hour

    @Test
    fun freshnessBands() {
        assertEquals(GnssEphemerisPolicy.Freshness.EMPTY, GnssEphemerisPolicy.freshness(null))
        assertEquals(GnssEphemerisPolicy.Freshness.EMPTY, GnssEphemerisPolicy.freshness(-1))
        assertEquals(GnssEphemerisPolicy.Freshness.FRESH, GnssEphemerisPolicy.freshness(hour))
        assertEquals(GnssEphemerisPolicy.Freshness.REFRESH_DUE, GnssEphemerisPolicy.freshness(12 * hour))
        assertEquals(GnssEphemerisPolicy.Freshness.STALE, GnssEphemerisPolicy.freshness(8 * day))
    }

    @Test
    fun refreshDecisionRespectsTtlAndCooldown() {
        val now = 1_000_000_000_000L
        // 无数据 → 必须刷新
        assertTrue(GnssEphemerisPolicy.shouldRefresh(0L, 0L, now, force = false))
        // 刚拉过 → 不刷新
        assertFalse(GnssEphemerisPolicy.shouldRefresh(now - hour, now - hour, now, force = false))
        // 超过软 TTL 但仍在冷却期 → 不刷新（防止弱网打点）
        assertFalse(
            GnssEphemerisPolicy.shouldRefresh(
                now - GnssEphemerisPolicy.MIN_REFRESH_INTERVAL_MS / 2,
                now - 7 * hour,
                now,
                force = false,
            ),
        )
        // 超过软 TTL 且冷却结束 → 刷新
        assertTrue(
            GnssEphemerisPolicy.shouldRefresh(
                now - 2 * GnssEphemerisPolicy.MIN_REFRESH_INTERVAL_MS,
                now - 7 * hour,
                now,
                force = false,
            ),
        )
        // 手动刷新始终放行
        assertTrue(GnssEphemerisPolicy.shouldRefresh(now, now, now, force = true))
    }

    @Test
    fun failedAttemptWithoutCacheKeepsRetryingAfterCooldown() {
        val now = 5_000_000L
        assertFalse(GnssEphemerisPolicy.shouldRefresh(now - 1_000L, 0L, now, force = false))
        assertTrue(
            GnssEphemerisPolicy.shouldRefresh(
                now - GnssEphemerisPolicy.MIN_REFRESH_INTERVAL_MS - 1,
                0L,
                now,
                force = false,
            ),
        )
    }

    @Test
    fun backoffIsMonotonicAndBounded() {
        assertEquals(1_000L, GnssEphemerisPolicy.backoffMs(1))
        assertEquals(2_500L, GnssEphemerisPolicy.backoffMs(2))
        assertTrue(GnssEphemerisPolicy.backoffMs(3) >= GnssEphemerisPolicy.backoffMs(2))
        assertEquals(GnssEphemerisPolicy.MAX_RETRIES, 2)
    }

    @Test
    fun validResultNeedsEnoughHealthySatellites() {
        assertFalse(GnssEphemerisPolicy.isValidResult(3, 3))
        assertFalse(GnssEphemerisPolicy.isValidResult(10, 2))
        assertTrue(GnssEphemerisPolicy.isValidResult(12, 8))
    }

    @Test
    fun ageLabelsAreReadable() {
        assertEquals("无数据", GnssEphemerisPolicy.ageLabel(null))
        assertEquals("刚刚", GnssEphemerisPolicy.ageLabel(30_000L))
        assertEquals("5 分钟前", GnssEphemerisPolicy.ageLabel(5 * 60_000L))
        assertEquals("3 小时前", GnssEphemerisPolicy.ageLabel(3 * hour))
        assertEquals("2 天前", GnssEphemerisPolicy.ageLabel(2 * day))
    }
}
