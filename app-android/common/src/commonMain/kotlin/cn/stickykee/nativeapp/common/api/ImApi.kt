package cn.stickykee.nativeapp.common.api

import cn.stickykee.nativeapp.common.crypto.SealCipher
import cn.stickykee.nativeapp.common.model.Conversation
import cn.stickykee.nativeapp.common.model.Message
import cn.stickykee.nativeapp.common.model.stickyJson
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.encodeURLParameter
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * IM 消息 API（对齐 messages 路由）。
 *
 * 加密契约（与 Web @noble seal、服务端 secure 包一致）：
 *  - 会话列表 / 历史消息：响应 data 本身是密文信封，需 [SealCipher.openEnvelope] 解密；
 *  - 发文本：请求体是 {"content":...} 的密文信封，响应也是密文信封（内含 {"id":N}）；
 *  - 图片 / 语音：multipart 上传，响应为明文 {"id":N}。
 *  - 服务端密钥丢失（no_session_key）由 [SealCipher.withCrypto] 自动重握手重试。
 */
class ImApi(
    private val api: ApiClient,
    val cipher: SealCipher = SealCipher(api),
) {
    private val json: Json = stickyJson

    suspend fun conversations(): List<Conversation> = cipher.withKeyRecovery {
        val env = cipher.withCrypto { api.getJson("messages/conversations") }
        openList(env, Conversation.serializer())
    }

    suspend fun contacts(): List<String> =
        api.get("messages/contacts")

    suspend fun history(user: String, limit: Int = 50, before: Long = 0): List<Message> =
        cipher.withKeyRecovery {
            val env = cipher.withCrypto {
                api.getJson(
                    "messages/${user.encodeURLParameter()}",
                    mapOf("limit" to limit.toString(), "before" to before.toString()),
                )
            }
            openList(env, Message.serializer())
        }

    /** 发送文本消息，返回服务端消息 id。 */
    suspend fun sendText(user: String, content: String): Long = cipher.withCrypto {
        val env = cipher.sealJsonElement(buildJsonObject { put("content", content) })
        val resp = api.postJson("messages/${user.encodeURLParameter()}", env)
        val plain = cipher.openEnvelope(resp).jsonObject
        plain["id"]?.jsonPrimitive?.longOrNull
            ?: throw ApiException.Network("发送响应缺少消息 id")
    }

    /** 发送图片（multipart），返回消息 id。 */
    suspend fun sendImage(user: String, bytes: ByteArray, filename: String): Long {
        val resp = api.postMultipart("messages/${user.encodeURLParameter()}") {
            append(
                "file",
                bytes,
                Headers.build {
                    append(HttpHeaders.ContentType, mimeFor(filename))
                    append(HttpHeaders.ContentDisposition, "filename=\"$filename\"")
                },
            )
        }
        return resp.jsonObject["id"]?.jsonPrimitive?.longOrNull
            ?: throw ApiException.Network("图片上传响应缺少消息 id")
    }

    /** 发送语音（multipart），返回消息 id。 */
    suspend fun sendAudio(user: String, bytes: ByteArray, filename: String, duration: Int): Long {
        val resp = api.postMultipart("messages/${user.encodeURLParameter()}") {
            append(
                "file",
                bytes,
                Headers.build {
                    append(HttpHeaders.ContentType, mimeFor(filename))
                    append(HttpHeaders.ContentDisposition, "filename=\"$filename\"")
                },
            )
            append("duration", duration.toString())
        }
        return resp.jsonObject["id"]?.jsonPrimitive?.longOrNull
            ?: throw ApiException.Network("语音上传响应缺少消息 id")
    }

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

    /** 语音通话信令（POST call 路由）；通话阶段使用。 */
    suspend fun callSignal(action: String, body: JsonElement): JsonElement =
        api.postJson("call/$action", body)

    // ---------- 内部 ----------

    private suspend fun <T> openList(env: JsonElement, serializer: KSerializer<T>): List<T> {
        val plain = cipher.openEnvelope(env)
        // 服务端 Go nil slice 会序列化为 JSON null（无会话 / 无历史消息），
        // 以及任何非数组响应统一按空列表处理，避免解包异常击穿页面。
        if (plain !is JsonArray) return emptyList()
        val out = ArrayList<T>(plain.size)
        for (item in plain) {
            // 单条坏数据（字段缺失 / 类型不符）跳过，不让整页加载失败
            runCatching { json.decodeFromJsonElement(serializer, item) }
                .onSuccess { out.add(it) }
        }
        return out
    }

    private fun mimeFor(filename: String): String = when (filename.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "jpg", "jpeg" -> "image/jpeg"
        "webm" -> "audio/webm"
        "m4a", "mp4" -> "audio/mp4"
        "aac" -> "audio/aac"
        "ogg" -> "audio/ogg"
        "wav" -> "audio/wav"
        else -> "application/octet-stream"
    }
}
