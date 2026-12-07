package cn.stickykee.nativeapp.common.crypto

import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Android 加密原语实现（JDK/Android 标准库，无第三方依赖）。
 *
 * 与 commonMain 的 [SealCipher] 配套：ECDH P-256 → HKDF-SHA256 → AES-256-GCM。
 */
actual object PlatformCrypto {

    /** P-256 未压缩点（65B）的 X.509 SPKI 固定前缀（SEQUENCE + AlgorithmIdentifier + BIT STRING 头）。 */
    private val SPKI_PREFIX: ByteArray = byteArrayOf(
        0x30.toByte(), 0x59.toByte(), 0x30.toByte(), 0x13.toByte(), 0x06.toByte(), 0x07.toByte(),
        0x2A.toByte(), 0x86.toByte(), 0x48.toByte(), 0xCE.toByte(), 0x3D.toByte(), 0x02.toByte(),
        0x01.toByte(), 0x06.toByte(), 0x08.toByte(), 0x2A.toByte(), 0x86.toByte(), 0x48.toByte(),
        0xCE.toByte(), 0x3D.toByte(), 0x03.toByte(), 0x01.toByte(), 0x07.toByte(), 0x03.toByte(),
        0x42.toByte(), 0x00.toByte(),
    )

    actual fun randomBytes(size: Int): ByteArray {
        if (size < 0) throw IllegalArgumentException("size 不能为负数")
        return ByteArray(size).also { SecureRandom().nextBytes(it) }
    }

    actual fun ecdhP256GenerateKeyPair(): P256KeyPair {
        try {
            val generator = KeyPairGenerator.getInstance("EC")
            generator.initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
            val keyPair = generator.generateKeyPair()

            // X.509 SPKI 尾部 65 字节即 04||X||Y 未压缩点
            val spki = keyPair.public.encoded
            if (spki.size < 65) throw IllegalStateException("公钥编码长度不足，无法提取未压缩点")
            val point = spki.copyOfRange(spki.size - 65, spki.size)

            return P256KeyPair(privateKey = keyPair.private.encoded, publicKey = point)
        } catch (e: GeneralSecurityException) {
            throw IllegalStateException("生成 EC P-256 密钥对失败", e)
        }
    }

    actual fun ecdhP256SharedSecret(privateKey: ByteArray, peerPublicKey: ByteArray): ByteArray {
        if (peerPublicKey.size != 65) {
            throw IllegalArgumentException("对端公钥必须为 65 字节（未压缩点）")
        }
        try {
            val keyFactory = KeyFactory.getInstance("EC")
            val ecPrivateKey = keyFactory.generatePrivate(PKCS8EncodedKeySpec(privateKey))

            val spki = ByteArray(SPKI_PREFIX.size + peerPublicKey.size)
            System.arraycopy(SPKI_PREFIX, 0, spki, 0, SPKI_PREFIX.size)
            System.arraycopy(peerPublicKey, 0, spki, SPKI_PREFIX.size, peerPublicKey.size)
            val ecPeerPublicKey = keyFactory.generatePublic(X509EncodedKeySpec(spki))

            val agreement = KeyAgreement.getInstance("ECDH")
            agreement.init(ecPrivateKey)
            agreement.doPhase(ecPeerPublicKey, true)
            // JCA 约定 ECDH 共享密钥即共享点 x 坐标（P-256 为 32 字节）
            return agreement.generateSecret()
        } catch (e: GeneralSecurityException) {
            throw IllegalStateException("计算 ECDH 共享密钥失败", e)
        }
    }

    actual fun aesGcmSeal(key: ByteArray, nonce: ByteArray, plain: ByteArray): ByteArray {
        validateAesParams(key, nonce)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            return cipher.doFinal(plain)
        } catch (e: GeneralSecurityException) {
            throw IllegalStateException("AES-GCM 加密失败", e)
        }
    }

    actual fun aesGcmOpen(key: ByteArray, nonce: ByteArray, cipher: ByteArray): ByteArray {
        validateAesParams(key, nonce)
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            return c.doFinal(cipher)
        } catch (e: GeneralSecurityException) {
            throw IllegalStateException("AES-GCM 解密失败", e)
        }
    }

    actual fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        try {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key, "HmacSHA256"))
            return mac.doFinal(data)
        } catch (e: GeneralSecurityException) {
            throw IllegalStateException("计算 HMAC-SHA256 失败", e)
        }
    }

    private fun validateAesParams(key: ByteArray, nonce: ByteArray) {
        if (key.size != 32) throw IllegalArgumentException("AES 密钥必须为 32 字节")
        if (nonce.size != 12) throw IllegalArgumentException("AES-GCM nonce 必须为 12 字节")
    }
}
