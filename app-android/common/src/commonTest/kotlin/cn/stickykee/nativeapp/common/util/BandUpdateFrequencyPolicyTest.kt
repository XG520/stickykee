package cn.stickykee.nativeapp.common.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BandUpdateFrequencyPolicyTest {

    @Test
    fun presetsAndBounds() {
        assertEquals(listOf(1, 5, 10, 30, 60), BandUpdateFrequencyPolicy.PRESETS)
        assertEquals(1, BandUpdateFrequencyPolicy.normalize(0))
        assertEquals(1, BandUpdateFrequencyPolicy.normalize(-8))
        assertEquals(1, BandUpdateFrequencyPolicy.normalize(1))
        assertEquals(5, BandUpdateFrequencyPolicy.normalize(5))
        assertEquals(300, BandUpdateFrequencyPolicy.normalize(300))
        assertEquals(300, BandUpdateFrequencyPolicy.normalize(301))
        assertTrue(BandUpdateFrequencyPolicy.isPreset(60))
        assertFalse(BandUpdateFrequencyPolicy.isPreset(25))
    }

    @Test
    fun parseCustomAcceptsOnlyIntegersInRange() {
        assertEquals(1, BandUpdateFrequencyPolicy.parseCustom("1"))
        assertEquals(25, BandUpdateFrequencyPolicy.parseCustom(" 25 "))
        assertEquals(300, BandUpdateFrequencyPolicy.parseCustom("300"))
        assertNull(BandUpdateFrequencyPolicy.parseCustom(null))
        assertNull(BandUpdateFrequencyPolicy.parseCustom(""))
        assertNull(BandUpdateFrequencyPolicy.parseCustom("   "))
        assertNull(BandUpdateFrequencyPolicy.parseCustom("0"))
        assertNull(BandUpdateFrequencyPolicy.parseCustom("301"))
        assertNull(BandUpdateFrequencyPolicy.parseCustom("-5"))
        assertNull(BandUpdateFrequencyPolicy.parseCustom("1.5"))
        assertNull(BandUpdateFrequencyPolicy.parseCustom("12秒"))
        assertNull(BandUpdateFrequencyPolicy.parseCustom("99999999999999999999"))
    }

    @Test
    fun customErrorMessagesCoverEmptyInvalidAndBounds() {
        assertNull(BandUpdateFrequencyPolicy.customError("5"))
        assertNull(BandUpdateFrequencyPolicy.customError("300"))
        assertNotNull(BandUpdateFrequencyPolicy.customError(""))
        assertNotNull(BandUpdateFrequencyPolicy.customError("abc"))
        assertNotNull(BandUpdateFrequencyPolicy.customError("0"))
        assertNotNull(BandUpdateFrequencyPolicy.customError("301"))
    }

    @Test
    fun acceptThresholdMatchesConfiguredSecondsWithTolerance() {
        assertEquals(900L, BandUpdateFrequencyPolicy.acceptThresholdMs(1))
        assertEquals(4_750L, BandUpdateFrequencyPolicy.acceptThresholdMs(5))
        assertEquals(9_500L, BandUpdateFrequencyPolicy.acceptThresholdMs(10))
        assertEquals(28_500L, BandUpdateFrequencyPolicy.acceptThresholdMs(30))
        assertEquals(57_000L, BandUpdateFrequencyPolicy.acceptThresholdMs(60))
        assertEquals(285_000L, BandUpdateFrequencyPolicy.acceptThresholdMs(300))
        // 越界输入按合法区间归一化
        assertEquals(900L, BandUpdateFrequencyPolicy.acceptThresholdMs(0))
        assertEquals(285_000L, BandUpdateFrequencyPolicy.acceptThresholdMs(999))
    }

    @Test
    fun liveFrameGateHonorsIntervalAndRecoversFromClockRollback() {
        // 首帧直接放行
        assertTrue(BandUpdateFrequencyPolicy.shouldAcceptLiveStats(5, 0L, 1_000L))
        // 5 秒档：阈值 4.75s，提前到 4.76s 放行，4.5s 丢弃
        assertFalse(BandUpdateFrequencyPolicy.shouldAcceptLiveStats(5, 1_000L, 5_500L))
        assertTrue(BandUpdateFrequencyPolicy.shouldAcceptLiveStats(5, 1_000L, 5_760L))
        // 1 秒档：0.5s 丢弃，0.9s 放行
        assertFalse(BandUpdateFrequencyPolicy.shouldAcceptLiveStats(1, 1_000L, 1_500L))
        assertTrue(BandUpdateFrequencyPolicy.shouldAcceptLiveStats(1, 1_000L, 1_900L))
        // 时钟回拨后放行一次，避免永久卡死
        assertTrue(BandUpdateFrequencyPolicy.shouldAcceptLiveStats(30, 50_000L, 40_000L))
        // 60 秒档：阈值 57s，56s 丢弃，57.1s 放行
        assertFalse(BandUpdateFrequencyPolicy.shouldAcceptLiveStats(60, 100_000L, 156_000L))
        assertTrue(BandUpdateFrequencyPolicy.shouldAcceptLiveStats(60, 100_000L, 157_100L))
    }

    @Test
    fun nextRefreshDelayAlignsToRemainingInterval() {
        assertEquals(0L, BandUpdateFrequencyPolicy.nextRefreshDelayMs(5, 0L, 1_000L))
        assertEquals(3_900L, BandUpdateFrequencyPolicy.nextRefreshDelayMs(5, 1_000L, 1_850L))
        assertEquals(0L, BandUpdateFrequencyPolicy.nextRefreshDelayMs(5, 1_000L, 6_000L))
        assertEquals(0L, BandUpdateFrequencyPolicy.nextRefreshDelayMs(5, 50_000L, 40_000L))
    }

    @Test
    fun powerAndRealtimeLabelsTellDifference() {
        assertEquals("高功耗", BandUpdateFrequencyPolicy.powerLabel(1))
        assertEquals("中等功耗", BandUpdateFrequencyPolicy.powerLabel(5))
        assertEquals("低功耗", BandUpdateFrequencyPolicy.powerLabel(60))
        assertEquals("极低功耗", BandUpdateFrequencyPolicy.powerLabel(300))
        assertTrue(BandUpdateFrequencyPolicy.realtimeLabel(1).contains("实时"))
        assertTrue(BandUpdateFrequencyPolicy.realtimeLabel(5).contains("5 秒"))
        assertTrue(BandUpdateFrequencyPolicy.explanation(1).contains("每秒"))
        assertTrue(BandUpdateFrequencyPolicy.explanation(5).contains("5 秒"))
        assertTrue(BandUpdateFrequencyPolicy.explanation(60).contains("60 秒"))
    }
}