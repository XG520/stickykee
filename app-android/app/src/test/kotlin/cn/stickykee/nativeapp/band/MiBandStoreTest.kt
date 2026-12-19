package cn.stickykee.nativeapp.band

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MiBandStoreTest {

    @Test
    fun parseAuthKey_acceptsPlainAndDecoratedHex() {
        val plain = MiBandStore.parseAuthKey("00112233445566778899aabbccddeeff")
        assertEquals(16, plain?.size)
        assertArrayEquals(
            byteArrayOf(0x00, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88.toByte(), 0x99.toByte(), 0xaa.toByte(), 0xbb.toByte(), 0xcc.toByte(), 0xdd.toByte(), 0xee.toByte(), 0xff.toByte()),
            plain,
        )
        val decorated = MiBandStore.parseAuthKey("0x00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF")
        assertArrayEquals(plain, decorated)
        val spaced = MiBandStore.parseAuthKey("00 11 22 33 44 55 66 77 88 99 aa bb cc dd ee ff")
        assertArrayEquals(plain, spaced)
    }

    @Test
    fun parseAuthKey_rejectsMalformed() {
        assertNull(MiBandStore.parseAuthKey(""))
        assertNull(MiBandStore.parseAuthKey("00112233"))
        assertNull(MiBandStore.parseAuthKey("zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"))
        assertNull(MiBandStore.parseAuthKey("00112233445566778899aabbccddeeff00"))
    }

    @Test
    fun maskKey_hidesMiddle() {
        assertEquals("0011…eeff", MiBandStore.maskKey("00112233445566778899aabbccddeeff"))
        assertEquals("", MiBandStore.maskKey("abc"))
    }

    @Test
    fun notificationWhitelist_emptyAllowsAll() {
        assert(MiBandStore.allowedByWhitelist(emptySet(), "com.tencent.mm"))
        assert(MiBandStore.allowedByWhitelist(emptySet(), "com.eg.android.AlipayGphone"))
    }

    @Test
    fun notificationWhitelist_onlyAllowsSelectedApps() {
        val whitelist = setOf("com.tencent.mm", "com.eg.android.AlipayGphone")
        assert(MiBandStore.allowedByWhitelist(whitelist, "com.tencent.mm"))
        assert(MiBandStore.allowedByWhitelist(whitelist, "com.eg.android.AlipayGphone"))
        assert(!MiBandStore.allowedByWhitelist(whitelist, "com.example.other"))
    }
}
