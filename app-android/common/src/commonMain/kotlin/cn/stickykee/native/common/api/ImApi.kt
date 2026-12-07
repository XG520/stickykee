package cn.stickykee.native.common.api

import cn.stickykee.native.common.model.Conversation
import cn.stickykee.native.common.model.Message
import io.ktor.client.call.*
import io.ktor.client.request.*
import kotlinx.serialization.Serializable

/**
 * IM 消息 API 封装（对齐 server/internal/api/router.go 中 /messages 路由）。
 */
class ImApi(private val client: ApiClient) {

    /** 会话列表（GET /messages/conversations）。 */
    suspend fun conversations(): List<Conversation> =
        client.http.get("/messages/conversations").body()

    /** 联系人列表（GET /messages/contacts）。 */
    suspend fun contacts(): List<String> =
        client.http.get("/messages/contacts").body()

    /** 与某用户的历史消息（GET /messages/{user}）。 */
    suspend fun history(user: String): List<Message> =
        client.http.get("/messages/$user").body()

    /** 发送文本消息（POST /messages/{user}）。 */
    suspend fun sendText(user: String, content: String): Message =
        client.http.post("/messages/$user") {
            setBody(SendTextBody(content))
        }.body()

    /** 发送图片（POST /messages/{user}/image，简化为 JSON body）。 */
    suspend fun sendImage(user: String, url: String, name: String): Message =
        client.http.post("/messages/$user/image") {
            setBody(SendImageBody(url, name))
        }.body()

    /** 发送语音（POST /messages/{user}/audio）。 */
    suspend fun sendAudio(user: String, url: String, name: String, duration: Int): Message =
        client.http.post("/messages/$user/audio") {
            setBody(SendAudioBody(url, name, duration))
        }.body()

    /** 标记已读（POST /messages/{user}/read）。 */
    suspend fun markRead(user: String): Map<String, String> =
        runCatching { client.http.post("/messages/$user/read").body<Map<String, String>>() }
            .getOrDefault(emptyMap())

    /** 接受 share（POST /messages/{id}/accept）。 */
    suspend fun accept(id: Long): Map<String, String> =
        runCatching { client.http.post("/messages/$id/accept").body<Map<String, String>>() }
            .getOrDefault(emptyMap())

    /** 拒绝 share（POST /messages/{id}/decline）。 */
    suspend fun decline(id: Long): Map<String, String> =
        runCatching { client.http.post("/messages/$id/decline").body<Map<String, String>>() }
            .getOrDefault(emptyMap())

    /** 撤回消息（POST /messages/{id}/recall）。 */
    suspend fun recall(id: Long): Map<String, String> =
        runCatching { client.http.post("/messages/$id/recall").body<Map<String, String>>() }
            .getOrDefault(emptyMap())

    // ==================== 内部请求体 ====================

    @Serializable
    private data class SendTextBody(val content: String)

    @Serializable
    private data class SendImageBody(val url: String, val name: String)

    @Serializable
    private data class SendAudioBody(val url: String, val name: String, val duration: Int)
}
