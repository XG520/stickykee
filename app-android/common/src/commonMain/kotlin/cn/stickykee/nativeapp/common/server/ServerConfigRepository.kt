package cn.stickykee.nativeapp.common.server

import cn.stickykee.nativeapp.common.model.ServerConfig
import cn.stickykee.nativeapp.common.model.UserSession
import cn.stickykee.nativeapp.common.model.stickykee
import cn.stickykee.nativeapp.common.model.activeAddr
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

/**
 * 服务器配置仓库：在 KeyValueStore 之上做地址簿 JSON 序列化 + 登录态存取。
 * 所有逻辑在 commonMain，不依赖平台类型。
 *
 * 键约定（与旧 APK 的 SharedPreferences 物理隔离，独立命名空间）：
 *  - server_config  地址簿 JSON（ServerConfig 序列化）
 *  - session        登录态 JSON（UserSession 序列化）
 */
class ServerConfigRepository(
    private val store: KeyValueStore,
    private val json: Json = Json.stickykee,
) {
    companion object {
        private const val KEY_SERVER_CONFIG = "server_config"
        private const val KEY_SESSION = "session"
    }

    // ---------- 地址簿 ----------

    /** 读取地址簿；无数据返回空配置（与 Web/旧 APK 一致）。 */
    suspend fun loadConfig(): ServerConfig {
        val raw = store.getString(KEY_SERVER_CONFIG) ?: return ServerConfig()
        return runCatching { json.decodeFromString(ServerConfig.serializer(), raw) }
            .getOrDefault(ServerConfig())
    }

    /** 写回地址簿。 */
    suspend fun saveConfig(config: ServerConfig) {
        store.putString(KEY_SERVER_CONFIG, json.encodeToString(ServerConfig.serializer(), config))
    }

    /** 当前使用中的地址（activeId 优先，退回第一项）；无则 null。 */
    suspend fun activeAddr() = loadConfig().activeAddr()

    // ---------- 登录态 ----------

    /** 读取本地登录态；未登录/token 缺失返回 null。 */
    suspend fun loadSession(): UserSession? {
        val raw = store.getString(KEY_SESSION) ?: return null
        return runCatching { json.decodeFromString(UserSession.serializer(), raw) }
            .getOrNull()?.takeIf { it.token.isNotBlank() }
    }

    /** 持久化登录态。 */
    suspend fun saveSession(session: UserSession) {
        store.putString(KEY_SESSION, json.encodeToString(UserSession.serializer(), session))
    }

    /** 清除登录态（登出/过期重登）。 */
    suspend fun clearSession() {
        store.remove(KEY_SESSION)
    }

    /** 登录态变化流：UI 据此在已登录/未登录间切换。 */
    fun observeSession(): Flow<UserSession?> =
        store.observe().map { map ->
            map[KEY_SESSION]?.let { raw ->
                runCatching { json.decodeFromString(UserSession.serializer(), raw) }.getOrNull()
            }
        }
}
