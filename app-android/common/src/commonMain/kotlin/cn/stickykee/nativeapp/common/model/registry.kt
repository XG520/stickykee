package cn.stickykee.nativeapp.common.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * HA 设备注册表中的一台设备（config/device_registry/list 的一项）。
 * 对齐服务端 server/internal/ha/model.RegistryDevice。
 */
@Serializable
data class RegistryDevice(
    val id: String, // 设备 id
    val name: String, // 设备名（非用户昵称）
    @SerialName("name_by_user") val nameByUser: String, // 用户自定义昵称
    val manufacturer: String, // 厂商
    val model: String, // 型号
    @SerialName("area_id") val areaId: String, // 所属区域 id
    @SerialName("entry_type") val entryType: String, // 入口类型
    @SerialName("disabled_by") val disabledBy: String, // 被谁禁用（空串=未禁用）
    @SerialName("via_device_id") val viaDeviceId: String, // 上级设备 id
    @SerialName("is_new") val isNew: Boolean, // 是否为新增未配置设备
    val identifiers: List<List<String>> = emptyList(), // 设备标识符
    @SerialName("config_entries") val configEntries: List<String> = emptyList(), // 配置入口
    val connections: List<List<String>> = emptyList(), // 物理连接
)

/** HA 实体注册表中的一项（config/entity_registry/list）。对齐 RegistryEntity。 */
@Serializable
data class RegistryEntity(
    @SerialName("entity_id") val entityId: String, // 实体唯一 id
    @SerialName("device_id") val deviceId: String, // 所属设备 id
    val platform: String, // 集成平台
    @SerialName("disabled_by") val disabledBy: String, // 被谁禁用
    @SerialName("hidden_by") val hiddenBy: String, // 被谁隐藏
    @SerialName("area_id") val areaId: String, // 所属区域 id
    @SerialName("original_name") val originalName: String, // 原始名称
    val name: String, // 自定义名称
    val icon: String, // 自定义图标
    @SerialName("device_class") val deviceClass: String, // 设备类别
)

/** HA 区域注册表中的一项（config/area_registry/list）。对齐 RegistryArea。 */
@Serializable
data class RegistryArea(
    @SerialName("area_id") val areaId: String, // 区域 id
    val name: String, // 区域名
    val icon: String, // 图标
    @SerialName("floor_id") val floorId: String, // 所属楼层 id
)

/** 设备详情抽屉里的实体行：实体注册信息 + 实时状态。对齐 GraphEntity。 */
@Serializable
data class GraphEntity(
    @SerialName("entity_id") val entityId: String, // 实体 id
    val domain: String, // 域（entity_id 点号前部分）
    @SerialName("friendly_name") val friendlyName: String, // 友好名称
    val icon: String, // 图标
    @SerialName("device_class") val deviceClass: String, // 设备类别
    val unit: String, // 单位
    val state: String, // 实时状态
    val attributes: JsonElement? = null, // 附加属性（自由 JSON 对象）
    val disabled: Boolean, // 是否禁用
    val platform: String, // 集成平台
)

/** 以一台物理设备为单位的聚合结构（设备管理页展示）。对齐 DeviceGraph。 */
@Serializable
data class DeviceGraph(
    val device: RegistryDevice, // 设备注册表项
    @SerialName("display_name") val displayName: String, // 展示名（昵称>名称>厂商+型号）
    @SerialName("area_id") val areaId: String, // 所属区域 id
    @SerialName("area_name") val areaName: String, // 区域名
    val domain: String, // 主实体所属域
    val entities: List<GraphEntity>, // 设备下所有实体
    val disabled: Boolean, // 是否禁用
    @SerialName("entity_count") val entityCount: Int, // 实体总数
    @SerialName("active_count") val activeCount: Int, // 当前「开启」的实体数
    @SerialName("main_friendly") val mainFriendly: String, // 主实体友好名
    @SerialName("main_icon") val mainIcon: String, // 主实体图标
    @SerialName("main_state") val mainState: String, // 主实体状态
)
