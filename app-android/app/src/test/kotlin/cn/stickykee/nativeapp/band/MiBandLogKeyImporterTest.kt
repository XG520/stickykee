package cn.stickykee.nativeapp.band

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MiBandLogKeyImporterTest {

    private val sample = """
        {
          "device": {
            "detail": {
              "macAddress": null,
              "authKey": null,
              "beaconKey": "b9b532f6c941ec9e060a5e9de6a05854",
              "irqKey": "8b087cf3b68d105797cc54fc559e26cd",
              "encryptKey": "a07319d4de720b355ed4751f849cae58",
              "token": "a07319d4de720b355ed4751f849cae58",
              "mac": "77:44"
            },
            "identifier": "2030603932",
            "name": "小米手环9 Pro   ",
            "model": "miwear.watch.n67cn",
            "did": "2030603932"
          }
        }
    """.trimIndent()

    @Test
    fun parsePrefersEncryptKeyForNinePro() {
        val imported = MiBandLogKeyImporter.parse(sample)
        assertEquals("a07319d4de720b355ed4751f849cae58", imported?.authKeyHex)
        assertEquals("encryptKey", imported?.sourceField)
        assertEquals("miwear.watch.n67cn", imported?.model)
        assertEquals("2030603932", imported?.deviceId)
        assertEquals("小米手环9 Pro", imported?.name)
    }

    @Test
    fun parseFallsBackToTokenWhenEncryptKeyMissing() {
        val text = sample.replace("\"encryptKey\": \"a07319d4de720b355ed4751f849cae58\",", "")
        val imported = MiBandLogKeyImporter.parse(text)
        assertEquals("token", imported?.sourceField)
        assertEquals("a07319d4de720b355ed4751f849cae58", imported?.authKeyHex)
    }

    @Test
    fun parsePlainTokenAssignment() {
        val text = "name='Xiaomi Smart Band 9 Pro', model='miwear.watch.n67cn', token='a07319d4de720b355ed4751f849cae58'"
        val imported = MiBandLogKeyImporter.parse(text)
        assertEquals("token", imported?.sourceField)
        assertEquals("a07319d4de720b355ed4751f849cae58", imported?.authKeyHex)
    }

    @Test
    fun parseRejectsUnknownModelWithoutThirtyTwoHexKey() {
        assertNull(MiBandLogKeyImporter.parse("""{"model":"lchz.watch.m67","encryptKey":"${"a".repeat(32)}"}"""))
    }
}
