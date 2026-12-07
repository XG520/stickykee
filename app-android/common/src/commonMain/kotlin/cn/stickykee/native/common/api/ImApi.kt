package cn.stickykee.native.common.api

import cn.stickykee.native.common.model.Conversation
import cn.stickykee.native.common.model.Message
import io.ktor.http.encodeURLParameter
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * IM 消息 API（对齐 /messages/* 路由）。
 *
 * 注意：Web 端文本消息体是 seal（NaCl Box）加密后的信封，原生端 S5 阶段接入
 * Tink SealCipher 后，[sendText] 需改为发送加密信封；当前先按明文 content 发送，
 * 仅用于打通链路，与 Web 端互解密在 S5 完成。
 */
class ImApi(private val api: ApiClient) {

    suspend fun conversations(): List<Conversation> =
        api.get("messages/conversations")

    suspend fun contacts(): List<String> =
        api.get("messages/contacts")

    suspend fun history(user: String, limit: Int = 50, before: Long = 0): List<Message> =
        api.get(
            "messages/${user.encodeURLParameter()}",
            mapOf("limit" to limit.toString(), "before" to before.toString()),
        )

    suspend fun sendText(user: String, content: String): Message =
        api.post("messages/${user.encodeURLParameter()}", SendTextBody(content))

    suspend fun sendImage(user: String, url: String, name: String): Message =
        api.post("messages/${user.encodeURLParameter()}/image", SendFileBody(url, name))

    suspend fun sendAudio(user: String, url: String, name: String, duration: Int): Message =
        api.post("messages/${user.encodeURLParameter()}/audio", SendAudioBody(url, name, duration))

    suspend fun markRead(user: String) {
        api.postUnit("messages/${user.encodeURLParameter()}/read")
    }

    suspend fun accept(id: Long) {
        api.postUnit("messages/$id/accept")
    }

    suspend fun decline(id: Long) {
        api.postUnit("messages/$id/decline")
    }

    suspend fun recall(id: Long) {
        api.postUnit("messages/$id/recall")
    }

    /** 语音通话信令（POST /call/*）；S5 通话阶段使用。 */
    suspend fun callSignal(action: String, body: JsonElement): JsonElement =
        api.postJson("call/$action", body)

    @Serializable
    private data class SendTextBody(val content: String)

    @Serializable
    private data class SendFileBody(val url: String, val name: String)

    @Serializable
    private data class SendAudioBody(val url: String, val name: String, val duration: Int)
}
