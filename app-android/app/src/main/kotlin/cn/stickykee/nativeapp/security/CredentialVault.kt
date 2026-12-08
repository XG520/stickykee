package cn.stickykee.nativeapp.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.InvalidKeyException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.util.Base64

/** 单个实例的凭据（解密后的明文，只在内存中短暂存在）。 */
data class StoredCredential(val username: String, val password: String)

/**
 * 按实例的凭据加密存储：密钥由 AndroidKeyStore 托管（不可导出），
 * 落盘只存 base64(nonce) + "." + base64(ciphertext||tag)，不存明文密码。
 */
class CredentialVault(private val store: KeyValueStore) {

    companion object {
        private const val ALIAS = "stickykee_credential"
        private const val KEY_PREFIX = "cred:"
        private const val REMEMBER_KEY = "remember_enabled"
        private const val NONCE_LEN = 12
        private const val TAG_BITS = 128
    }

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Payload(val u: String, val p: String)

    /** 读取某实例的凭据；无记录或解密失败返回 null（不抛异常）。 */
    suspend fun get(addrId: String): StoredCredential? = withContext(Dispatchers.IO) {
        val key = KEY_PREFIX + addrId
        runCatching {
            val raw = store.getString(key) ?: return@runCatching null
            val dotIdx = raw.indexOf('.')
            if (dotIdx <= 0 || dotIdx == raw.length - 1) throw IllegalArgumentException("bad format")
            val nonce = Base64.getDecoder().decode(raw.substring(0, dotIdx))
            if (nonce.size != NONCE_LEN) throw IllegalArgumentException("bad nonce len")
            val ct = Base64.getDecoder().decode(raw.substring(dotIdx + 1))
            val cipher = cipherFor(Cipher.DECRYPT_MODE, nonce)
            val payload = json.decodeFromString(Payload.serializer(), cipher.doFinal(ct).decodeToString())
            StoredCredential(payload.u, payload.p)
        }.onFailure {
            // 损坏数据不残留：删掉该实例的密文
            runCatching { store.remove(key) }
        }.getOrNull()
    }

    /**
     * 加密写入某实例的凭据（记住密码）。
     * AndroidKeyStore 密钥禁止调用方自带 IV（Caller-provided IV not permitted），
     * 因此加密时让 Cipher 自行生成 IV，把 cipher.iv 落盘；解密时用回这个 IV。
     */
    suspend fun put(addrId: String, username: String, password: String) {
        withContext(Dispatchers.IO) {
            val cipher = cipherFor(Cipher.ENCRYPT_MODE)
            val plain = json.encodeToString(Payload.serializer(), Payload(username, password)).toByteArray()
            val ct = cipher.doFinal(plain)
            val value = Base64.getEncoder().encodeToString(cipher.iv) + "." + Base64.getEncoder().encodeToString(ct)
            store.putString(KEY_PREFIX + addrId, value)
        }
    }

    /** 删除某实例的凭据（取消记住密码 / 删除实例）。 */
    suspend fun remove(addrId: String) {
        withContext(Dispatchers.IO) { store.remove(KEY_PREFIX + addrId) }
    }

    /** 清空全部凭据（重置本地数据）：只删凭据键，不动地址簿与登录态。 */
    suspend fun clear() {
        withContext(Dispatchers.IO) {
            val keys = store.observe().first().keys.filter { it.startsWith(KEY_PREFIX) }
            keys.forEach { store.remove(it) }
        }
    }

    /** 记住密码全局开关（非敏感，明文存标志位）。 */
    suspend fun rememberEnabled(): Boolean = withContext(Dispatchers.IO) {
        store.getString(REMEMBER_KEY)?.toBoolean() ?: false
    }

    /** 设置记住密码全局开关。 */
    suspend fun setRemember(enabled: Boolean) {
        withContext(Dispatchers.IO) { store.putString(REMEMBER_KEY, enabled.toString()) }
    }

    /** 取得（或首次生成）AndroidKeyStore 中的 AES-256 密钥；密钥不可导出、不要求用户认证。 */
    private fun getKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = ks.getKey(ALIAS, null) as? SecretKey
        if (existing != null) return existing
        return generateKey()
    }

    /**
     * 生成密钥时必须声明 GCM 与 NoPadding：AndroidKeyStore 只允许用「授权过的
     * 分块模式/填充方式」初始化 Cipher，缺省会导致 Cipher.init 抛
     * InvalidKeyException，表现为保存凭据永远失败（记住密码失效）。
     */
    private fun generateKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        // KeyGenerator.generateKey(spec) 无此重载：必须先 init(spec) 再生成
        generator.init(spec)
        return generator.generateKey()
    }

    /**
     * 按指定模式初始化 Cipher。[iv] 为空时由 Cipher 自行生成 IV（加密用）。
     * 旧版本生成的密钥缺少 GCM 授权，首次使用会抛 InvalidKeyException：
     * 此时删除该别名并重建密钥重试一次，避免升级后「记住密码」永久失效。
     */
    private fun cipherFor(mode: Int, iv: ByteArray? = null): Cipher {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        try {
            initCipher(cipher, mode, getKey(), iv)
        } catch (e: InvalidKeyException) {
            resetKey()
            initCipher(cipher, mode, getKey(), iv)
        }
        return cipher
    }

    private fun initCipher(cipher: Cipher, mode: Int, key: SecretKey, iv: ByteArray?) {
        if (iv == null) cipher.init(mode, key)
        else cipher.init(mode, key, GCMParameterSpec(TAG_BITS, iv))
    }

    /** 删除 KeyStore 中当前别名的密钥（旧规格密钥不可用时重建）。 */
    private fun resetKey() {
        runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS)
        }
    }
}
