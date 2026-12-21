package cn.stickykee.nativeapp.band

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BandTelephonyNotifierTest {

    @Test
    fun normalizeNumber_removesFormattingButKeepsPlus() {
        assertEquals("+8613800138000", BandTelephonyNotifier.normalizeNumber(" +86 138-0013-(8000) "))
        assertEquals("", BandTelephonyNotifier.normalizeNumber(null))
    }

    @Test
    fun duplicateCall_onlyWithinWindowAndSameNumber() {
        assertTrue(BandTelephonyNotifier.isDuplicateCall("13800138000", 1_000L, "13800138000", 0L, 8_000L))
        assertFalse(BandTelephonyNotifier.isDuplicateCall("13800138000", 8_001L, "13800138000", 0L, 8_000L))
        assertFalse(BandTelephonyNotifier.isDuplicateCall("13900139000", 1_000L, "13800138000", 0L, 8_000L))
        assertFalse(BandTelephonyNotifier.isDuplicateCall("13800138000", 1_000L, "", 0L, 8_000L))
    }

    @Test
    fun duplicateSms_matchesSameSenderAndBodyWithinWindow() {
        val fp = "10086|验证码 1234"
        assertTrue(BandTelephonyNotifier.isDuplicateSms(fp, 2_000L, fp, 0L, 8_000L))
        assertFalse(BandTelephonyNotifier.isDuplicateSms(fp, 8_000L, fp, 0L, 8_000L))
        assertFalse(BandTelephonyNotifier.isDuplicateSms("10086|验证码 5678", 2_000L, fp, 0L, 8_000L))
    }

    @Test
    fun genericNotification_skippedWhenDedicatedPushRecent() {
        assertTrue(
            BandTelephonyNotifier.shouldSkipGenericNotification(
                packageName = "com.android.contacts",
                nowMs = 3_000L,
                lastDedicatedCallAt = 1_000L,
                lastDedicatedSmsAt = 0L,
                windowMs = 8_000L,
            ),
        )
        assertFalse(
            BandTelephonyNotifier.shouldSkipGenericNotification(
                packageName = "com.android.contacts",
                nowMs = 9_000L,
                lastDedicatedCallAt = 1_000L,
                lastDedicatedSmsAt = 0L,
                windowMs = 8_000L,
            ),
        )
        assertFalse(
            BandTelephonyNotifier.shouldSkipGenericNotification(
                packageName = "com.tencent.mm",
                nowMs = 3_000L,
                lastDedicatedCallAt = 1_000L,
                lastDedicatedSmsAt = 1_000L,
                windowMs = 8_000L,
            ),
        )
    }

    @Test
    fun genericSmsPackage_skippedAfterDedicatedSmsPush() {
        assertTrue(
            BandTelephonyNotifier.shouldSkipGenericNotification(
                packageName = "com.android.mms",
                nowMs = 4_000L,
                lastDedicatedCallAt = 0L,
                lastDedicatedSmsAt = 2_000L,
                windowMs = 8_000L,
            ),
        )
        assertTrue(
            BandTelephonyNotifier.shouldSkipGenericNotification(
                packageName = "com.google.android.apps.messaging",
                nowMs = 4_000L,
                lastDedicatedCallAt = 0L,
                lastDedicatedSmsAt = 2_000L,
                windowMs = 8_000L,
            ),
        )
    }

    @Test
    fun dedicatedNotification_skippedWhenGenericPushRecent() {
        assertTrue(BandTelephonyNotifier.shouldSkipDedicatedNotification(3_000L, 1_000L, 5_000L))
        assertFalse(BandTelephonyNotifier.shouldSkipDedicatedNotification(6_000L, 1_000L, 5_000L))
        assertFalse(BandTelephonyNotifier.shouldSkipDedicatedNotification(3_000L, 0L, 5_000L))
    }
}