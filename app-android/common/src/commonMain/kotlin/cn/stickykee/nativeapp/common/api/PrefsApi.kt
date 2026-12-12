package cn.stickykee.nativeapp.common.api

import cn.stickykee.nativeapp.common.model.stickyJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * 用户偏好端点（GET/PUT /prefs）。服务端按用户隔离：ha_token / ai_config 等为用户级，
 * barcode_config 为系统级（仅管理员可写）。
 *
 * 与 Web 端 getPrefs/putPrefs 对齐：
 *  - GET 返回全量偏好对象（明文 token / api_key 不回传，只有 *_configured / has_key 布尔）。
 *  - PUT 只写提交的键，未提交的键不动。
 */
class PrefsApi(private val api: ApiClient) {

    /** 全量偏好（结构固定子集见 [Keys]；其余键透传不解析）。 */
    suspend fun all(): JsonObject = api.getJson("prefs").jsonObject

    /** 局部写入：只提交 [pairs] 中的键。 */
    suspend fun put(vararg pairs: Pair<String, String>) {
        api.putJson("prefs", buildJsonObject {
            pairs.forEach { (k, v) -> put(k, v) }
        })
    }

    /** 局部写入任意 JSON 值（对象/数组）。 */
    suspend fun putJson(vararg pairs: Pair<String, kotlinx.serialization.json.JsonElement>) {
        api.putJson("prefs", JsonObject(pairs.toMap()))
    }

    /** PUT 前自由组装（多个键一次提交）。 */
    suspend fun putRaw(body: JsonObjectBuilder.() -> Unit) {
        api.putJson("prefs", buildJsonObject(body))
    }

    /** 服务端约定键名：与 Go health_prefs.go 保持一致，避免散落魔法字符串。 */
    object Keys {
        const val HA_TOKEN = "ha_token"
        const val HA_TOKEN_CONFIGURED = "ha_token_configured"
        const val AI_CONFIG = "ai_config"
        const val BARCODE_CONFIG = "barcode_config"
        const val SENSOR_CONFIG = "sensor_config"
        // 智能体 / 聊天 TTS（服务端 user_prefs 通用键值，无需改表）
        const val HA_ASSIST_AGENT = "ha_assist_agent"
        // 原生端 TTS 引擎用 *_apk 键：Web 端的 tts_engine 取值（browser/edge…）与
        // 原生可用引擎不同，共用会互相污染。tts_engine_apk 已在服务端 userScoped 白名单内。
        const val TTS_ENGINE_APK = "tts_engine_apk"
        const val EDGE_VOICE = "edge_voice"
        const val CHAT_TTS_AUTO = "chat_tts_auto"
        const val TTS_RATE = "tts_rate"
        const val ASSISTANT_AVATAR = "assistant_avatar"
        const val ASSISTANT_NAME = "assistant_name"
    }

    companion object {
        /** AI 配置序列化：与 Web 端 ai_config JSON 结构一致（scope/base_url/model/api_key/clear_key）。 */
        fun aiConfig(
            scope: String,
            baseUrl: String,
            model: String,
            apiKey: String = "",
            clearKey: Boolean = false,
        ): String = stickyJson.encodeToString(
            JsonObject.serializer(),
            buildJsonObject {
                put("scope", scope)
                put("base_url", baseUrl.trim())
                put("model", model.trim())
                put("api_key", apiKey)
                put("clear_key", clearKey)
            },
        )

        /** 条码库凭据序列化：与 Web 端 barcode_config JSON 结构一致。 */
        fun barcodeConfig(
            taobaoAppKey: String,
            taobaoAppSecret: String,
            apizeroKey: String,
        ): String = stickyJson.encodeToString(
            JsonObject.serializer(),
            buildJsonObject {
                put("taobao_app_key", taobaoAppKey.trim())
                put("taobao_app_secret", taobaoAppSecret.trim())
                put("apizero_key", apizeroKey.trim())
            },
        )
    }
}
