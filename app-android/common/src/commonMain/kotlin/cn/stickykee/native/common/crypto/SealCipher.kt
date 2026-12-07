package cn.stickykee.native.common.crypto

import cn.stickykee.native.common.api.ApiClient
import cn.stickykee.native.common.api.ApiException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.parseToJsonElement
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * 平台无关的加密原语（Android 实现见 androidMain/PlatformCrypto.android.kt）。
 *
 * 与 Web 端 @noble / 服务端 Go `secure` 包保持同一套算法：
 * ECDH P-256 → HKDF-SHA256 → AES-256-GCM。
 */
data class P256KeyPair(
    val privateKey: ByteArray, // 平台私钥编码（Android 为 PKCS8）
    val publicKey: ByteArray, // 65 字节未压缩点 04||X||Y
)

expect object PlatformCrypto {
    fun randomBytes(size: Int): ByteArray
    fun ecdhP256GenerateKeyPair(): P256KeyPair

    /** ECDH 共享点的 x 坐标（32 字节）。 */
    fun ecdhP256SharedSecret(privateKey: ByteArray, peerPublicKey: ByteArray): ByteArray

    /** AES-256-GCM 加密，返回 密文||16 字节 tag。 */
    fun aesGcmSeal(key: ByteArray, nonce: ByteArray, plain: ByteArray): ByteArray

    /** AES-256-GCM 解密（入参为 密文||tag）。 */
    fun aesGcmOpen(key: ByteArray, nonce: ByteArray, cipher: ByteArray): ByteArray
    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray
}

/**
 * IM 应用层加密（对齐 app/src/utils/crypto.js 与 server/internal/secure）：
 *
 * 1. GET crypto/pubkey 取服务端 P-256 公钥；
 * 2. 客户端临时密钥对做 ECDH，取共享点 x 坐标，HKDF-SHA256(info="stickykee-im-v1") 派生 32B 会话密钥；
 * 3. POST crypto/handshake 上报客户端公钥（服务端按 token 存密钥）；
 * 4. 消息体用 AES-256-GCM 密封为 {"enc":1,"d":base64(nonce||ciphertext)}。
 *
 * 服务端重启后密钥丢失会返回 code=no_session_key，[withCrypto] 自动重新握手并重试一次。
 */
@OptIn(ExperimentalEncodingApi::class)
class SealCipher(private val api: ApiClient) {
    private var key: ByteArray? = null
    private val mutex = Mutex()

    /** 是否已具备可用会话密钥（未握手时先握手）。 */
    suspend fun ready(): Boolean {
        if (key == null) handshake()
        return key != null
    }

    /** 执行密钥协商；[force] = true 强制轮换（服务重启 / 改密后）。 */
    suspend fun handshake(force: Boolean = false) {
        mutex.withLock {
            if (!force && key != null) return
            if (force) key = null

            val pubResp = api.getJson("crypto/pubkey")
            val serverPubHex = (pubResp as? JsonObject)
                ?.get("pub")?.jsonPrimitive?.contentOrNull
                ?: throw IllegalStateException("服务端公钥缺失")
            val serverPub = hexDecode(serverPubHex)

            val keyPair = PlatformCrypto.ecdhP256GenerateKeyPair()
            val shared = PlatformCrypto.ecdhP256SharedSecret(keyPair.privateKey, serverPub)
            val derived = hkdfSha256(shared, ByteArray(32), INFO, 32)

            api.postUnit(
                "crypto/handshake",
                buildJsonObject { put("pub", hexEncode(keyPair.publicKey)) },
            )

            key = derived
        }
    }

    /** 把任意 JSON 密封成线包 {"enc":1,"d":"..."}。 */
    suspend fun sealJsonElement(obj: JsonElement): JsonElement {
        if (key == null) handshake()
        val k = key ?: throw IllegalStateException("会话密钥缺失")
        val nonce = PlatformCrypto.randomBytes(12)
        val ct = PlatformCrypto.aesGcmSeal(k, nonce, obj.toString().encodeToByteArray())
        return buildJsonObject {
            put("enc", 1)
            put("d", Base64.encode(nonce + ct))
        }
    }

    /** 解密封；非密文（明文 / 已解包）原样返回。 */
    suspend fun openEnvelope(env: JsonElement): JsonElement {
        if (env !is JsonObject) return env
        val encVal = runCatching { env["enc"]?.jsonPrimitive?.intOrNull }.getOrNull()
        if (encVal != 1) return env
        val dStr = runCatching { env["d"]?.jsonPrimitive?.contentOrNull }.getOrNull() ?: return env

        if (key == null) handshake()
        val k = key ?: throw IllegalStateException("会话密钥缺失")

        val raw = try {
            Base64.decode(dStr)
        } catch (e: IllegalArgumentException) {
            throw IllegalStateException("密文 Base64 解码失败", e)
        }
        if (raw.size < 12 + 16) throw IllegalStateException("密文长度非法")
        val nonce = raw.copyOfRange(0, 12)
        val ct = raw.copyOfRange(12, raw.size)
        val plain = PlatformCrypto.aesGcmOpen(k, nonce, ct)
        return json.parseToJsonElement(plain.decodeToString())
    }

    /** 服务端会话密钥丢失时自动重握手并重试一次。 */
    suspend fun <T> withCrypto(block: suspend () -> T): T {
        try {
            return block()
        } catch (e: ApiException.Server) {
            if (e.code == "no_session_key") {
                handshake(true)
                return block()
            }
            throw e
        }
    }

    // ---------- 内部 ----------

    /** HKDF-SHA256（RFC 5869）：salt 为空时等价 32 个 0 字节。 */
    private fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val prk = PlatformCrypto.hmacSha256(salt, ikm)
        val out = ByteArray(length)
        var prev = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            prev = PlatformCrypto.hmacSha256(prk, prev + info + byteArrayOf(counter.toByte()))
            val take = minOf(prev.size, length - offset)
            prev.copyInto(out, offset, 0, take)
            offset += take
            counter++
        }
        return out
    }

    private fun hexEncode(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v shr 4])
            sb.append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    private fun hexDecode(hex: String): ByteArray {
        if (hex.length % 2 != 0) throw IllegalStateException("十六进制字符串长度必须为偶数")
        val out = ByteArray(hex.length / 2)
        for (i in 0 until hex.length step 2) {
            val hi = HEX.indexOf(hex[i])
            val lo = HEX.indexOf(hex[i + 1])
            if (hi < 0 || lo < 0) throw IllegalStateException("非法的十六进制字符")
            out[i / 2] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    companion object {
        private const val HEX = "0123456789abcdef"
        private val INFO = "stickykee-im-v1".encodeToByteArray()
        private val json = Json { ignoreUnknownKeys = true }
    }
}
