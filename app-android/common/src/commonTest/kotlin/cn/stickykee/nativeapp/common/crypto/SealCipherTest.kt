package cn.stickykee.nativeapp.common.crypto

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * 本地 JVM 可执行校验（design §11）：
 *  - HKDF-SHA256 对齐 RFC 5869 官方 Test Case 1；
 *  - ECDH P-256 双向共享密钥一致（服务端 Go 取共享点 x 坐标）；
 *  - HKDF + AES-256-GCM 信封往返与篡改检测。
 */
class SealCipherTest {

    @Test
    fun hkdfMatchesRfc5869Case1() {
        val ikm = ByteArray(22) { 0x0b.toByte() }
        val salt = hex("000102030405060708090a0b0c")
        val info = hex("f0f1f2f3f4f5f6f7f8f9")
        val okm = hkdfSha256(ikm, salt, info, 42)
        assertContentEquals(
            hex("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"),
            okm,
        )
    }

    @Test
    fun ecdhHkdfAesRoundTrip() {
        val a = PlatformCrypto.ecdhP256GenerateKeyPair()
        val b = PlatformCrypto.ecdhP256GenerateKeyPair()
        assertEquals(65, a.publicKey.size)
        assertEquals(0x04, a.publicKey[0].toInt() and 0xFF)

        val sharedA = PlatformCrypto.ecdhP256SharedSecret(a.privateKey, b.publicKey)
        val sharedB = PlatformCrypto.ecdhP256SharedSecret(b.privateKey, a.publicKey)
        assertEquals(32, sharedA.size)
        assertContentEquals(sharedA, sharedB)

        val info = "stickykee-im-v1".encodeToByteArray()
        val keyA = hkdfSha256(sharedA, ByteArray(32), info, 32)
        val keyB = hkdfSha256(sharedB, ByteArray(32), info, 32)
        assertContentEquals(keyA, keyB)

        val nonce = PlatformCrypto.randomBytes(12)
        val plain = """{"content":"你好 StickyKee"}""".encodeToByteArray()
        val sealed = PlatformCrypto.aesGcmSeal(keyA, nonce, plain)
        // Java doFinal 返回 密文||tag，与服务端 Go secure.Seal 的 blob[12:] 布局一致
        assertContentEquals(plain, PlatformCrypto.aesGcmOpen(keyB, nonce, sealed))

        val tampered = sealed.copyOf()
        tampered[0] = (tampered[0].toInt() xor 0x01).toByte()
        assertFailsWith<IllegalStateException> {
            PlatformCrypto.aesGcmOpen(keyB, nonce, tampered)
        }
    }

    @Test
    fun sharedSessionKeyAcrossImApiInstances() {
        val a = cn.stickykee.nativeapp.common.api.ApiClient("https://example.com/").apply { configureAuth("tok-1") }
        val b = cn.stickykee.nativeapp.common.api.ApiClient("https://example.com").apply { configureAuth("tok-1") }
        val other = cn.stickykee.nativeapp.common.api.ApiClient("https://example.com").apply { configureAuth("tok-2") }
        val c1 = SealCipher(a)
        val c2 = SealCipher(b)
        val c3 = SealCipher(other)
        val scope = SealCipher.sessionScope(a.baseUrl, a.token)
        val expected = ByteArray(32) { (it + 1).toByte() }
        SealCipher.sessionKeys[scope] = expected
        try {
            // 同 server+token 的不同 ImApi/SealCipher 实例必须读取同一把密钥；
            // 旧实现每个实例各自持 key，后台刷新握手后会覆盖服务端密钥导致第二条消息失败。
            kotlinx.coroutines.runBlocking {
                assertContentEquals(expected, c1.currentKeyOrNull())
                assertContentEquals(expected, c2.currentKeyOrNull())
                assertEquals(null, c3.currentKeyOrNull())
            }
        } finally {
            SealCipher.sessionKeys.remove(scope)
        }
    }

    private fun hex(s: String): ByteArray {
        val table = "0123456789abcdef"
        val out = ByteArray(s.length / 2)
        for (i in out.indices) {
            out[i] = ((table.indexOf(s[i * 2]) shl 4) or table.indexOf(s[i * 2 + 1])).toByte()
        }
        return out
    }
}
