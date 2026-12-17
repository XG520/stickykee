// 协议逻辑参考自 https://github.com/cobanov/freeband (MIT License, Copyright (c) 2026 Mert Cobanov)，按其许可使用
package cn.stickykee.nativeapp.band.protocol

import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Xiaomi wearable 协议所需的密码学原语（纯 JVM，javax.crypto）。
 * 参考 freeband MiProtocol.swift 的 MiCrypto / MiFrame.crc16arc。
 */
object MiBandCrypto {

    /** HMAC-SHA256。空 key 按 HMAC 规范等价于全零块。 */
    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        val k = if (key.isEmpty()) ByteArray(64) else key
        mac.init(SecretKeySpec(k, "HmacSHA256"))
        return mac.doFinal(data)
    }

    /** HKDF-SHA256（RFC 5869）：extract + expand。 */
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..(255 * 32)) { "invalid HKDF output length: $length" }
        val prk = hmacSha256(salt, ikm)
        val out = ByteArray(length)
        var t = ByteArray(0)
        var pos = 0
        var counter = 1
        while (pos < length) {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val n = minOf(t.size, length - pos)
            System.arraycopy(t, 0, out, pos, n)
            pos += n
            counter++
        }
        return out
    }

    /**
     * Xiaomi protobuf 认证第三步派生：
     * 先用 phone+watch nonce 作为 key 对 secretKey 做 HMAC，再用该结果作为 key，
     * 按 `miwear-auth` 标签做 64 字节嵌套 HMAC 扩展（与 Gadgetbridge `computeAuthStep3Hmac` 对齐）。
     */
    fun authStep3Hmac(secretKey: ByteArray, phoneNonce: ByteArray, watchNonce: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(phoneNonce + watchNonce, "HmacSHA256"))
        val hmacKey = mac.doFinal(secretKey)
        mac.init(SecretKeySpec(hmacKey, "HmacSHA256"))

        val label = "miwear-auth".toByteArray(Charsets.UTF_8)
        val output = ByteArray(64)
        var tmp = ByteArray(0)
        var counter = 1
        var pos = 0
        while (pos < output.size) {
            mac.update(tmp)
            mac.update(label)
            mac.update(counter.toByte())
            tmp = mac.doFinal()
            val n = minOf(tmp.size, output.size - pos)
            System.arraycopy(tmp, 0, output, pos, n)
            pos += n
            counter++
        }
        return output
    }

    /**
     * AES-CCM（RFC 3610），返回 ciphertext || tag。
     * 参考实现固定 12 字节 nonce、4 字节 tag、无 AAD；这里额外支持其他合法 tagLen 与可选 AAD。
     */
    fun aesCcmEncrypt(
        key: ByteArray,
        nonce12: ByteArray,
        plaintext: ByteArray,
        tagLen: Int = 4,
        aad: ByteArray = ByteArray(0),
    ): ByteArray {
        validateCcm(nonce12, tagLen)
        val l = 15 - nonce12.size
        require(plaintext.size.toLong() < (1L shl (8 * l))) { "plaintext too long for nonce length" }
        val tag = ccmTag(key, nonce12, aad, plaintext, tagLen)
        val out = ByteArray(plaintext.size + tagLen)
        val crypted = ccmKeystream(key, nonce12, plaintext)
        System.arraycopy(crypted, 0, out, 0, plaintext.size)
        System.arraycopy(tag, 0, out, plaintext.size, tagLen)
        return out
    }

    /**
     * AES-CCM 解密：输入 ciphertext || tag。
     * 输入过短或 tag 校验失败返回 null。
     */
    fun aesCcmDecrypt(
        key: ByteArray,
        nonce12: ByteArray,
        ciphertextWithTag: ByteArray,
        tagLen: Int = 4,
        aad: ByteArray = ByteArray(0),
    ): ByteArray? {
        validateCcm(nonce12, tagLen)
        if (ciphertextWithTag.size < tagLen) return null
        val bodyLen = ciphertextWithTag.size - tagLen
        val body = ciphertextWithTag.copyOfRange(0, bodyLen)
        val plain = ccmKeystream(key, nonce12, body)
        val tag = ccmTag(key, nonce12, aad, plain, tagLen)
        var diff = 0
        for (j in 0 until tagLen) {
            diff = diff or (tag[j].toInt() xor ciphertextWithTag[bodyLen + j].toInt())
        }
        return if (diff == 0) plain else null
    }

    /**
     * AES-128-CTR，IV 即初始计数器块（16 字节，big-endian 递增，与 CommonCrypto kCCModeOptionCTR_BE 一致）。
     * 参考实现中 V2 通道每条消息都从同一 IV 重新开始。
     */
    fun aesCtrCrypt(key: ByteArray, iv16: ByteArray, data: ByteArray): ByteArray {
        require(iv16.size == 16) { "AES-CTR IV must be 16 bytes" }
        if (data.isEmpty()) return ByteArray(0)
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv16))
        return cipher.doFinal(data)
    }

    /** CRC-16/ARC（反射多项式 0xA001，初值 0）。返回值在 0..0xFFFF。 */
    fun crc16Arc(data: ByteArray): Int {
        var crc = 0
        for (b in data) {
            crc = crc xor (b.toInt() and 0xFF)
            repeat(8) {
                crc = if ((crc and 1) != 0) (crc ushr 1) xor 0xA001 else crc ushr 1
            }
        }
        return crc and 0xFFFF
    }

    /** 标准 CRC-32（ISO-HDLC / zlib），返回无符号 32 位值（0..0xFFFFFFFF）。 */
    fun crc32(data: ByteArray): Long {
        val c = CRC32()
        c.update(data)
        return c.value
    }

    private fun validateCcm(nonce: ByteArray, tagLen: Int) {
        require(nonce.size in 7..13) { "AES-CCM nonce must be 7..13 bytes" }
        require(tagLen in 4..16 && tagLen % 2 == 0) { "AES-CCM tag length must be 4..16 and even" }
    }

    private fun aesBlock(key: ByteArray, block: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        return cipher.doFinal(block)
    }

    private fun ccmCounterBlock(nonce: ByteArray, l: Int, counter: Int): ByteArray {
        val out = ByteArray(16)
        out[0] = (l - 1).toByte()
        System.arraycopy(nonce, 0, out, 1, nonce.size)
        var c = counter
        for (i in 0 until l) {
            out[15 - i] = (c and 0xFF).toByte()
            c = c ushr 8
        }
        return out
    }

    private fun ccmTag(
        key: ByteArray,
        nonce: ByteArray,
        aad: ByteArray,
        plaintext: ByteArray,
        tagLen: Int,
    ): ByteArray {
        val l = 15 - nonce.size
        val b0 = ByteArray(16)
        var flags = ((tagLen - 2) / 2) shl 3 or (l - 1)
        if (aad.isNotEmpty()) flags = flags or 0x40
        b0[0] = flags.toByte()
        System.arraycopy(nonce, 0, b0, 1, nonce.size)
        var len = plaintext.size.toLong()
        for (i in 0 until l) {
            b0[15 - i] = (len and 0xFF).toByte()
            len = len ushr 8
        }
        var mac = aesBlock(key, b0)

        fun macPart(part: ByteArray) {
            var start = 0
            while (start < part.size) {
                val x = mac.copyOf()
                val n = minOf(16, part.size - start)
                for (j in 0 until n) {
                    x[j] = (x[j].toInt() xor part[start + j].toInt()).toByte()
                }
                mac = aesBlock(key, x)
                start += 16
            }
        }

        if (aad.isNotEmpty()) {
            val header = if (aad.size < 0xFF00) {
                byteArrayOf(((aad.size ushr 8) and 0xFF).toByte(), (aad.size and 0xFF).toByte())
            } else {
                byteArrayOf(
                    0xFF.toByte(), 0xFE.toByte(),
                    ((aad.size ushr 24) and 0xFF).toByte(),
                    ((aad.size ushr 16) and 0xFF).toByte(),
                    ((aad.size ushr 8) and 0xFF).toByte(),
                    (aad.size and 0xFF).toByte(),
                )
            }
            val combined = ByteArray(header.size + aad.size)
            System.arraycopy(header, 0, combined, 0, header.size)
            System.arraycopy(aad, 0, combined, header.size, aad.size)
            macPart(combined)
        }
        macPart(plaintext)

        val s0 = aesBlock(key, ccmCounterBlock(nonce, l, 0))
        return ByteArray(tagLen) { i -> (mac[i].toInt() xor s0[i].toInt()).toByte() }
    }

    private fun ccmKeystream(key: ByteArray, nonce: ByteArray, input: ByteArray): ByteArray {
        val l = 15 - nonce.size
        val out = ByteArray(input.size)
        var start = 0
        var blockIndex = 0
        while (start < input.size) {
            blockIndex++
            val s = aesBlock(key, ccmCounterBlock(nonce, l, blockIndex))
            val n = minOf(16, input.size - start)
            for (j in 0 until n) {
                out[start + j] = (input[start + j].toInt() xor s[j].toInt()).toByte()
            }
            start += 16
        }
        return out
    }
}
