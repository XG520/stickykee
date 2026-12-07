package cn.stickykee.nativeapp.common.api

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 语音通话信令 REST（对齐 server/internal/api/handler/call.go）。
 * 媒体（Opus）走 WsClient 的二进制帧；这里只做房间生命周期信令。
 */
class CallApi(private val api: ApiClient) {
    /** 发起通话：返回 {id, owner, members, offline}。 */
    suspend fun start(members: List<String>, device: String): JsonElement =
        api.postJson("call/start", buildJsonObject {
            put("members", JsonArray(members.map { JsonPrimitive(it) }))
            put("device", device)
        })

    /** 接听：加入房间。返回 {id, owner, members}。 */
    suspend fun join(room: String, device: String): JsonElement =
        api.postJson("call/join", buildJsonObject {
            put("room", room)
            put("device", device)
        })

    /** 挂断：离开房间。 */
    suspend fun leave(room: String, device: String) {
        api.postUnit("call/leave", buildJsonObject {
            put("room", room)
            put("device", device)
        })
    }

    /** 拒接。 */
    suspend fun reject(room: String, device: String) {
        api.postUnit("call/reject", buildJsonObject {
            put("room", room)
            put("device", device)
        })
    }
}
