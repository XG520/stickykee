package cn.stickykee.nativeapp.band.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MiBandWatchfaceFileTest {

    private fun watchface(id: String, name: String, localizable: Boolean = false): ByteArray {
        val bytes = ByteArray(128)
        bytes[0] = 0x5A
        bytes[1] = 0xA5.toByte()
        id.toByteArray().copyInto(bytes, 0x28)
        if (localizable) {
            for (i in 0x68 until 0x6C) bytes[i] = 0xFF.toByte()
        } else {
            name.toByteArray().copyInto(bytes, 0x68)
        }
        return bytes
    }

    @Test
    fun parsesIdAndNameFromHeader() {
        val meta = MiBandWatchfaceFile.parse(watchface("120917345", "极简黑白"), "fallback.bin")
        assertEquals("120917345", meta?.id)
        assertEquals("极简黑白", meta?.name)
    }

    @Test
    fun fallsBackToFileNameWhenNameLocalizable() {
        val meta = MiBandWatchfaceFile.parse(watchface("10086", "", localizable = true), "米坛表盘.bin")
        assertEquals("10086", meta?.id)
        assertEquals("米坛表盘.bin", meta?.name)
    }

    @Test
    fun rejectsNonWatchfaceFiles() {
        val badHeader = watchface("10086", "x")
        badHeader[0] = 0x50
        assertNull(MiBandWatchfaceFile.parse(badHeader, "x.bin"))
        assertNull(MiBandWatchfaceFile.parse(ByteArray(10), "x.bin"))
        val nonNumericId = watchface("abc", "x")
        assertNull(MiBandWatchfaceFile.parse(nonNumericId, "x.bin"))
    }
}
