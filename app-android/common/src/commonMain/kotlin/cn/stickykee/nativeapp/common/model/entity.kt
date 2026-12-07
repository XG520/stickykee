package cn.stickykee.nativeapp.common.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * 前端消费的 HA 实体「富结构」：把 entity_state 与 registry
 * （friendly_name / area / floor / icon / device_class）合并后的展示结构。
 * 对齐服务端 `server/internal/ha/model.DisplayEntity` 的 JSON。
 */
@Serializable
data class DisplayEntity(
    @SerialName("entity_id") val entityId: String, // 实体唯一标识
    @SerialName("domain") val domain: String, // 实体域（entity_id 点号前部分）
    @SerialName("state") val state: String, // 当前状态
    @SerialName("friendly_name") val friendlyName: String, // 友好名称
    @SerialName("icon") val icon: String? = null, // 图标
    @SerialName("device_class") val deviceClass: String? = null, // 设备类别
    @SerialName("unit") val unit: String? = null, // 单位（源自 unit_of_measurement）
    @SerialName("area") val area: String? = null, // 区域
    @SerialName("floor") val floor: String? = null, // 楼层
    @SerialName("attributes") val attributes: JsonElement? = null, // 附加属性（自由 JSON 对象）
    @SerialName("last_updated") val lastUpdated: String, // 最后更新时间（RFC3339Nano 字符串）
)

/** 返回 entity_id 中点号之前的部分；无点号时返回原串。 */
fun DomainOf(entityId: String): String = entityId.substringBefore('.')
