package cn.stickykee.weathertheme.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshPolicyTest {

    @Test
    fun missingTimestampIsAlwaysStale() {
        assertTrue(RefreshPolicy.isStale(0L, 1_000L))
        assertTrue(RefreshPolicy.isStale(-1L, 1_000L))
    }

    @Test
    fun refreshIntervalIsThirtyMinutes() {
        assertEquals(30L * 60L * 1000L, RefreshPolicy.INTERVAL_MS)
        val base = 1_700_000_000_000L
        assertFalse(RefreshPolicy.isStale(base, base + RefreshPolicy.INTERVAL_MS - 1))
        assertTrue(RefreshPolicy.isStale(base, base + RefreshPolicy.INTERVAL_MS))
        assertTrue(RefreshPolicy.isStale(base, base + RefreshPolicy.INTERVAL_MS * 3))
    }

    @Test
    fun nextRefreshAtAddsInterval() {
        assertEquals(0L, RefreshPolicy.nextRefreshAt(0L))
        val base = 1_700_000_000_000L
        assertEquals(base + RefreshPolicy.INTERVAL_MS, RefreshPolicy.nextRefreshAt(base))
    }
}
