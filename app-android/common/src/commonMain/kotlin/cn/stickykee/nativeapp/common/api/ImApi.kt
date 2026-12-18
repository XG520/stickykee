package cn.stickykee.nativeapp.common.api

import cn.stickykee.nativeapp.common.crypto.SealCipher
import cn.stickykee.nativeapp.common.crypto.SessionKeyMismatch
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Home Assistant 语音助手在聊天系统中的保留虚拟用户名（与服务端 im.go 对齐）。 */
const val AssistantUser = "ha-assistant"

/** 助手默认显示名（用户未自定义时使用）。 */
const val AssistantName = "智家助手"

/**
 * IM 消息 API（对齐 messages 路由）。
 *
 * 加密契约（与 Web @noble seal、服务端 secure 包一致）：
 *  - 会话列表 / 历史消息：响应 data 本身是密文信封，需 [SealCipher.openEnvelope] 解密；
 *  - 发文本：请求体是 {"content":...} 的密文信封，响应也是密文信封（内含 {"id":N}）；
 *  - 图片 / 语音：multipart 上传；普通语音响应为明文 {"id":N}，HA 助手语音响应为密文信封。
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

    /** 一个 HA 对话智能体（与服务端 ha/client.Agent 字段对齐）。 */
    data class AgentInfo(val id: String, val name: String, val builtin: Boolean)

    /** 智能体列表 + 当前选中项。 */
    data class AgentsResult(val agents: List<AgentInfo>, val selected: String)

    /** 可用智能体列表与当前选中（GET messages/assistant/agents）。 */
    suspend fun agents(): AgentsResult {
        val o = api.getJson("messages/assistant/agents").jsonObject
        val list = o["agents"]?.jsonArray?.mapNotNull { el ->
            val a = el as? JsonObject ?: return@mapNotNull null
            AgentInfo(
                id = a["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                name = a["name"]?.jsonPrimitive?.contentOrNull ?: "",
                builtin = a["builtin"]?.jsonPrimitive?.booleanOrNull ?: false,
            )
        }.orEmpty()
        return AgentsResult(list, o["selected"]?.jsonPrimitive?.contentOrNull ?: "")
    }

    /** 一个 HA TTS 引擎实体（与服务端 ha/client.TTSService 对齐）。 */
    data class TtsServiceInfo(val id: String, val name: String)

    /** TTS 引擎列表 + 当前选中（GET messages/tts/services，响应为对象而非裸数组）。 */
    data class TtsServicesResult(val services: List<TtsServiceInfo>, val selected: String)

    suspend fun ttsServices(): TtsServicesResult {
        val o = api.getJson("messages/tts/services").jsonObject
        val list = o["services"]?.jsonArray?.mapNotNull { el ->
            val s = el as? JsonObject ?: return@mapNotNull null
            TtsServiceInfo(
                id = s["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                name = s["name"]?.jsonPrimitive?.contentOrNull ?: "",
            )
        }.orEmpty()
        return TtsServicesResult(list, o["selected"]?.jsonPrimitive?.contentOrNull ?: "")
    }

    /** 拉取助手回复的 TTS 音频字节（GET messages/assistant/tts）；失败抛 [ApiException]。 */
    suspend fun assistantTts(text: String, engine: String): ByteArray =
        api.getBytes(
            "messages/assistant/tts",
            mapOf("text" to text, "engine" to engine),
        )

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

    /** 语音上传结果：本人音频消息 id；发给 HA 助手时附带助手回复消息 id 和 STT 文本。 */
    data class AudioUploadResult(val id: Long, val replyId: Long? = null, val transcript: String? = null)

    /**
     * 发送语音（multipart），返回消息 id；HA 助手响应为密文信封，需要解密。
     * 密钥失配时只强制重握手并改读最新助手回复，不重发语音，避免重复落库音频消息。
     */
    suspend fun sendAudio(user: String, bytes: ByteArray, filename: String, duration: Int): AudioUploadResult {
        suspend fun upload() = api.postMultipart("messages/${user.encodeURLParameter()}/audio") {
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

        val resp = try {
            upload()
        } catch (e: ApiException.Server) {
            if (e.code == "no_session_key") {
                cipher.handshake(force = true)
                upload()
            } else {
                throw e
            }
        }

        if (user == AssistantUser) {
            val plain = try {
                cipher.openEnvelope(resp).jsonObject
            } catch (_: SessionKeyMismatch) {
                cipher.handshake(force = true)
                val latest = history(AssistantUser, limit = 20)
                    .filter { it.from == AssistantUser && it.type == "text" && it.status != "recalled" && it.content.isNotBlank() }
                    .maxByOrNull { it.id }
                return AudioUploadResult(latest?.id ?: 0, latest?.id, null)
            }
            val id = plain["id"]?.jsonPrimitive?.longOrNull
                ?: throw ApiException.Network("语音上传响应缺少消息 id")
            val transcript = plain["transcript"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            return AudioUploadResult(id, plain["reply_id"]?.jsonPrimitive?.longOrNull, transcript.ifBlank { null })
        }

        val plain = resp.jsonObject
        val id = plain["id"]?.jsonPrimitive?.longOrNull
            ?: throw ApiException.Network("语音上传响应缺少消息 id")
        return AudioUploadResult(id, plain["reply_id"]?.jsonPrimitive?.longOrNull, null)
    }

    /** 读取聊天图片/语音字节：服务端 payload 存 `/api/v1/im-files/...` 相对路径。 */
    suspend fun mediaBytes(path: String): ByteArray {
        val normalized = when {
            path.startsWith("/api/v1/") -> path.removePrefix("/api/v1/")
            path.startsWith("/im-files/") -> path.trimStart('/')
            else -> path.trimStart('/')
        }
        return api.getBytes(normalized)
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

    /**
     * 共享原生 APK 仪表盘布局（桌面 + 原生卡片）给联系人。
     * 返回服务端消息信息：{id, card_count, targets}。
     */
    suspend fun sendNativeShare(user: String, payload: String): JsonObject =
        api.postJson(
            "messages/${user.encodeURLParameter()}/share",
            buildJsonObject {
                put("dashboard", payload)
                put("targets", JsonArray(listOf(JsonPrimitive(cn.stickykee.nativeapp.common.model.NativeLayoutShare.TARGET))))
            },
        ).jsonObject

    /** 接受共享并返回服务端结果（含 skipped_entities 等字段）。 */
    suspend fun acceptResult(id: Long): JsonObject =
        api.postJson("messages/$id/accept").jsonObject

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
