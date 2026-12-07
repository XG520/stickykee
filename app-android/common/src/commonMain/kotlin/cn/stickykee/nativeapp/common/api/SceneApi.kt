package cn.stickykee.nativeapp.common.api

import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.ServiceCallResult
import cn.stickykee.nativeapp.common.model.ServicePayload

/**
 * 场景 + 自动化 API（对齐 server/internal/api/router.go 的实例级路由）：
 *  - GET  /instances/{id}/scenes       场景列表（返回 DisplayEntity 富结构）
 *  - GET  /instances/{id}/automations  自动化列表
 *  - POST /instances/{id}/services     触发场景（domain=scene, service=turn_on）
 *  - POST /instances/{id}/automations/{entityID}/turn_on|turn_off
 */
class SceneApi(
    private val api: ApiClient,
    private val instanceId: Long,
) {

    private val base = "instances/$instanceId"

    /** 场景列表（HA scene 域实体）。 */
    suspend fun listScenes(): List<DisplayEntity> =
        api.get("$base/scenes")

    /** 自动化列表（HA automation 域实体）。 */
    suspend fun listAutomations(): List<DisplayEntity> =
        api.get("$base/automations")

    /** 触发场景。 */
    suspend fun triggerScene(entityId: String): ServiceCallResult =
        api.post(
            "$base/services",
            ServicePayload(domain = "scene", service = "turn_on", entityId = entityId),
        )

    /** 开启/关闭自动化（action 只能是 turn_on / turn_off）。 */
    suspend fun toggleAutomation(entityId: String, on: Boolean) {
        val action = if (on) "turn_on" else "turn_off"
        api.postUnit("$base/automations/$entityId/$action")
    }
}
