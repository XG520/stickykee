package cn.stickykee.native.common.api

import io.ktor.client.call.*
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.serialization.json.*

/**
 * 场景 + 自动化 API 封装（对齐 server/internal/api/router.go 中 /scenes、/automations 路由）。
 * 场景（scene）= HA 自动化的快捷触发入口；自动化（automation）= 带触发条件的规则。
 */
class SceneApi(private val client: ApiClient) {

    // ==================== 场景 ====================

    /** 列出全部场景（GET /scenes）。返回 JsonObject 列表（UI 只读 entity_id/alias/icon）。 */
    suspend fun listScenes(): List<JsonObject> =
        runCatching {
            client.http.get("/scenes").body<JsonArray>().mapNotNull { it as? JsonObject }
        }.getOrDefault(emptyList())

    /** 触发场景（POST /services，domain=scene, service=turn_on, entity_id=xxx）。 */
    suspend fun triggerScene(entityId: String): Map<String, String> =
        runCatching {
            client.http.post("/services") {
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("domain", "scene")
                        put("service", "turn_on")
                        put("entity_id", entityId)
                    },
                )
            }.body<Map<String, String>>()
        }.getOrDefault(emptyMap())

    // ==================== 自动化 ====================

    /** 列出全部自动化（GET /automations）。返回 JsonObject 列表。 */
    suspend fun listAutomations(): List<JsonObject> =
        runCatching {
            client.http.get("/automations").body<JsonArray>().mapNotNull { it as? JsonObject }
        }.getOrDefault(emptyList())

    /** 触发自动化（POST /automations/{entityID}/toggle）。 */
    suspend fun toggleAutomation(entityId: String): Map<String, String> =
        runCatching {
            client.http.post("/automations/$entityId/toggle").body<Map<String, String>>()
        }.getOrDefault(emptyMap())
}
