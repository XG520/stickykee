package cn.stickykee.nativeapp.band.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MiBandQuickAppFileTest {

    private fun rpk(manifest: String?): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("app.js"))
            zip.write("console.log('ok')".toByteArray())
            zip.closeEntry()
            if (manifest != null) {
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(manifest.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun parsesWatchQuickAppManifest() {
        val meta = MiBandQuickAppFile.parse(
            rpk(
                """
                {
                  "package": "com.vela.match3",
                  "name": "动物消消乐",
                  "versionName": "1.67.5",
                  "versionCode": 34,
                  "deviceTypeList": ["watch"]
                }
                """.trimIndent(),
            ),
        )
        assertEquals("com.vela.match3", meta?.packageName)
        assertEquals("动物消消乐", meta?.name)
        assertEquals("1.67.5", meta?.versionName)
        assertEquals(34, meta?.versionCode)
    }

    @Test
    fun rejectsInvalidOrNonWatchPackages() {
        assertNull(MiBandQuickAppFile.parse(ByteArray(10)))
        assertNull(MiBandQuickAppFile.parse(rpk(null)))
        assertNull(
            MiBandQuickAppFile.parse(
                rpk("""{"package":"com.x.y","name":"y","versionName":"1.0","versionCode":1,"deviceTypeList":["phone"]}"""),
            ),
        )
    }
}
