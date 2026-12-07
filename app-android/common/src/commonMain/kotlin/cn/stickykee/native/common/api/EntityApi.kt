package cn.stickykee.native.common.api

import cn.stickykee.native.common.model.DisplayEntity
import cn.stickykee.native.common.model.ServiceCallResult
import cn.stickykee.native.common.model.ServicePayload
import kotlinx.serialization.json.JsonElement

/** 实例实体相关接口（/api/v1/instances/{id}/...）。 */
class EntityApi(
    private val api: ApiClient,
    private val instanceId: Long,
) {

    private val basePath = "/api/v1/instances/$instanceId"

    /** 列出实体，支持房间/域/关键词过滤。 */
    suspend fun listEntities(
        room: String? = null,
        domain: String? = null,
        q: String? = null,
    ): List<DisplayEntity> {
        // S1 手工拼 query，不编码；后续接入 Ktor UrlBuilder 统一处理中文/特殊字符。
        val path = buildString {
            append("$basePath/entities")
            if (room != null || domain != null || q != null) {
                append('?')
                var first = true
                fun sep() { if (!first) append('&'); first = false }
                if (room != null) { sep(); append("room=").append(room) }
                if (domain != null) { sep(); append("domain=").append(domain) }
                if (q != null) { sep(); append("q=").append(q) }
            }
        }
        return api.get(path)
    }

    /** 获取单个实体。 */
    suspend fun getEntity(entityId: String): DisplayEntity =
        api.get("$basePath/entities/$entityId")

    /** 切换实体开关（light/switch 等）。 */
    suspend fun toggle(entityId: String) {
        runCatching { api.post<Map<String, String>>("$basePath/entities/$entityId/toggle") }
    }

    /** 调用 HA 服务（任意域）。 */
    suspend fun callService(
        domain: String,
        service: String,
        entityId: String,
        serviceData: Map<String, JsonElement>,
    ): ServiceCallResult =
        api.post("$basePath/services", ServicePayload(domain, service, entityId, serviceData))
}
