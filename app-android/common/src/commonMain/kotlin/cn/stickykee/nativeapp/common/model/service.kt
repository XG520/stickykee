package cn.stickykee.nativeapp.common.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** 服务调用请求体（POST /services）。对齐 handler.servicePayload。 */
@Serializable
data class ServicePayload(
    val domain: String, // 域（如 light / switch / climate）
    val service: String, // 服务名（如 turn_on / set_temperature）
    @SerialName("entity_id") val entityId: String, // 目标实体 id
    @SerialName("service_data") val serviceData: Map<String, JsonElement> = emptyMap(), // 服务参数
)

/** 服务调用成功返回。对齐 handler 成功体。 */
@Serializable
data class ServiceCallResult(
    val domain: String, // 域
    val service: String, // 服务名
    @SerialName("entity_id") val entityId: String, // 目标实体 id
)
