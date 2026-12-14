package cn.stickykee.nativeapp.common.api

import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.ServiceCallResult
import cn.stickykee.nativeapp.common.model.ServicePayload
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** 实例实体相关接口（/api/v1/instances/{id}/...）。 */
class EntityApi(
    private val api: ApiClient,
    val instanceId: Long,
) {

    private val base = "instances/$instanceId"

    /** 列出实体，支持房间/域/类型/关键词过滤（对齐 handler/entities.go List）。 */
    suspend fun listEntities(
        room: String? = null,
        domain: String? = null,
        type: String? = null,
        q: String? = null,
    ): List<DisplayEntity> = api.get(
        "$base/entities",
        mapOf("room" to room, "domain" to domain, "type" to type, "q" to q),
    )

    /** 获取单个实体。 */
    suspend fun getEntity(entityId: String): DisplayEntity =
        api.get("$base/entities/$entityId")

    /** 切换实体开关（light/switch 等）。失败抛 [ApiException]，由 UI 提示。 */
    suspend fun toggle(entityId: String) {
        api.postUnit("$base/entities/$entityId/toggle")
    }

    /** 调用 HA 服务（任意域）。 */
    suspend fun callService(
        domain: String,
        service: String,
        entityId: String,
        serviceData: Map<String, JsonElement> = emptyMap(),
    ): ServiceCallResult =
        api.post("$base/services", ServicePayload(domain, service, entityId, serviceData))

    /** 设备注册表（S4 设备分组用）：对齐 handler registry.List。 */
    suspend fun listDevices(): JsonObject =
        api.getJson("$base/registry/devices").jsonObject

    /** 实体历史（折线图用）：返回 HA /api/history/period 的原始分组结构。 */
    suspend fun history(entityId: String, startIso: String, endIso: String): JsonElement =
        api.getJson(
            "$base/history",
            mapOf("entity" to entityId, "start" to startIso, "end" to endIso),
        )
}
