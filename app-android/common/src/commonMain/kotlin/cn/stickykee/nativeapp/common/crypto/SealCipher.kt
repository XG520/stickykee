package cn.stickykee.nativeapp.common.crypto

import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.api.ApiException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * 会话密钥不一致：服务端用另一把密钥密封了响应。
 *
 * 常见触发：服务端重启 / 会话密钥轮换、或同一登录 token 被另一个客户端
 * （Web 端、第二台设备）重新握手覆盖。这类情况服务端返回的是
 * **200 + 密文**，不是 `no_session_key`，[SealCipher.withCrypto] 感知不到，
 * 只能在解密时通过 AES-GCM 认证标签失败暴露出来。
 * 由 [SealCipher.withKeyRecovery] 捕获后强制重握手并重试整段「请求 + 解密」。
 */
class SessionKeyMismatch(message: String, cause: Throwable? = null) :
    IllegalStateException(message, cause)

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
    /**
     * 会话密钥按 (server, token) 全进程共享。
     *
     * 服务端每个 token 只保存一把当前密钥；若 UI、后台服务、设置页各自 new ImApi(api)
     * 并各自握手，后握手者会覆盖前者的服务端密钥，另一实例随后发送/解密就会失败
     * （典型表现：智家助手第一条能发，收到 WS 通知后后台刷新会话列表导致第二条报错）。
     * 因此所有 SealCipher 实例必须共享同一把派生密钥，握手也串行化。
     */
    private val scope: String get() = sessionScope(api.baseUrl, api.token)

    /** 是否已具备可用会话密钥（未握手时先握手）。 */
    suspend fun ready(): Boolean {
        if (currentKeyOrNull() == null) handshake()
        return currentKeyOrNull() != null
    }

    /** 执行密钥协商；[force] = true 强制轮换（服务重启 / 改密后）。 */
    suspend fun handshake(force: Boolean = false) {
        val myScope = scope
        handshakeMutex.withLock {
            if (!force && sessionKeys[myScope] != null) return
            if (force) sessionKeys.remove(myScope)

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

            // 服务端密钥轮换后丢弃旧条目，避免旧 token 密钥无限堆积
            if (sessionKeys.size >= 8 && !sessionKeys.containsKey(myScope)) {
                sessionKeys.keys.firstOrNull()?.let { sessionKeys.remove(it) }
            }
            sessionKeys[myScope] = derived
        }
    }

    internal suspend fun currentKeyOrNull(): ByteArray? = handshakeMutex.withLock { sessionKeys[scope] }

    /** 把任意 JSON 密封成线包 {"enc":1,"d":"..."}。 */
    suspend fun sealJsonElement(obj: JsonElement): JsonElement {
        val myScope = scope
        var k = handshakeMutex.withLock { sessionKeys[myScope] }
        if (k == null) {
            handshake()
            k = handshakeMutex.withLock { sessionKeys[myScope] }
        }
        val key = k ?: throw IllegalStateException("会话密钥缺失")
        val nonce = PlatformCrypto.randomBytes(12)
        val ct = PlatformCrypto.aesGcmSeal(key, nonce, obj.toString().encodeToByteArray())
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

        val myScope = scope
        var k = handshakeMutex.withLock { sessionKeys[myScope] }
        if (k == null) {
            handshake()
            k = handshakeMutex.withLock { sessionKeys[myScope] }
        }
        val key = k ?: throw IllegalStateException("会话密钥缺失")

        val raw = try {
            Base64.decode(dStr)
        } catch (e: IllegalArgumentException) {
            throw IllegalStateException("密文 Base64 解码失败", e)
        }
        if (raw.size < 12 + 16) throw IllegalStateException("密文长度非法")
        val nonce = raw.copyOfRange(0, 12)
        val ct = raw.copyOfRange(12, raw.size)
        // 认证标签校验失败 = 本地密钥与服务端当前密钥不一致，转成可自愈的异常；
        // 绝不让 IllegalStateException 直接冒泡到 Compose 主线程协程造成闪退。
        val plain = try {
            PlatformCrypto.aesGcmOpen(key, nonce, ct)
        } catch (e: Exception) {
            throw SessionKeyMismatch("AES-GCM 解密失败，会话密钥可能已失效", e)
        }
        return json.parseToJsonElement(plain.decodeToString())
    }

    /**
     * 密钥自愈包装：解密抛 [SessionKeyMismatch] 时强制重握手并重试一次整段流程。
     *
     * 只适用于**幂等读**（会话列表、历史消息）——重试会重新发请求，
     * 服务端此时已换成新密钥，重新密封的响应即可正常解开。
     * 写操作（发消息）不套这个包装，避免重试导致消息重复发送。
     */
    suspend fun <T> withKeyRecovery(block: suspend () -> T): T =
        recoverOnce(onMismatch = { handshake(force = true) }, block = block)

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

        /** 全进程串行握手并缓存每个 (server, token) 的派生密钥，避免多实例互相覆盖。 */
        internal val handshakeMutex = Mutex()
        internal val sessionKeys = LinkedHashMap<String, ByteArray>()

        internal fun sessionScope(baseUrl: String, token: String?): String =
            baseUrl.trimEnd('/') + "\u0000" + token.orEmpty()
    }
}

/**
 * HKDF-SHA256（RFC 5869）：salt 为空时等价 32 个 0 字节。
 * internal 便于 commonTest 用 RFC 5869 官方向量做本地校验。
 */
internal fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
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

/**
 * 「失败一次 → 执行一次修复动作 → 重试一次」的通用包装。
 * 只捕获 [SessionKeyMismatch]：其它异常（网络、解析、协程取消）原样透传，
 * 保证重试恰好一次且不会误吞取消信号。抽成顶层函数便于纯 JVM 单测。
 */
internal suspend fun <T> recoverOnce(
    onMismatch: suspend () -> Unit,
    block: suspend () -> T,
): T = try {
    block()
} catch (e: SessionKeyMismatch) {
    onMismatch()
    block()
}
