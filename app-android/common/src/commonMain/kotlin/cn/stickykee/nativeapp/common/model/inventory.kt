package cn.stickykee.nativeapp.common.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 库位（对齐 server/internal/store/inventory_repo.go InventoryLocation）。
 * 如冰箱/冷冻/橱柜等，可关联 HA 门传感器。
 */
@Serializable
data class InventoryLocation(
    val id: Long, // 库位 id
    val name: String, // 库位名
    val kind: String, // 类型：fridge/freezer/pantry/...
    val icon: String, // 图标
    @SerialName("ha_entity_id") val haEntityId: String, // 关联的 HA 实体（如冰箱门传感器）
    @SerialName("parent_id") val parentId: Long, // 0 = 顶级
    val sort: Int, // 排序
)

/**
 * 库存批次（同一物品可有多个过期日）。
 */
@Serializable
data class InventoryBatch(
    val id: Long, // 批次 id
    @SerialName("item_id") val itemId: Long, // 物品 id
    @SerialName("location_id") val locationId: Long, // 库位 id
    @SerialName("location_name") val locationName: String, // 库位名
    val quantity: Double, // 当前数量
    @SerialName("production_date") val productionDate: String, // 生产日期 yyyy-MM-dd
    @SerialName("expiry_date") val expiryDate: String, // 过期日 yyyy-MM-dd
    val opened: Boolean, // 是否已开封
    @SerialName("opened_at") val openedAt: String, // 开封时间
    @SerialName("entry_date") val entryDate: String, // 入库日
    @SerialName("entry_price") val entryPrice: Double, // 入库单价
    val status: String, // 状态：ok/expired/low
    @SerialName("created_at") val createdAt: String, // 创建时间
)

/**
 * 物品主数据（聚合批次后的视图）。
 */
@Serializable
data class InventoryItem(
    val id: Long, // 物品 id
    val name: String, // 物品名
    val barcode: String, // 条码
    val category: String, // 分类名（展示用）
    @SerialName("category_id") val categoryId: Long, // 分类 id
    val unit: String, // 单位（个/瓶/袋）
    @SerialName("image_path") val imagePath: String, // 图片路径
    @SerialName("default_shelf_life_days") val defaultShelfLifeDays: Int, // 默认保质期天数
    @SerialName("after_open_days") val afterOpenDays: Int, // 开封后保质天数
    @SerialName("min_quantity") val minQuantity: Double, // 预警阈值
    @SerialName("pack_size") val packSize: Double, // 包装规格
    @SerialName("pack_unit") val packUnit: String, // 包装单位
    val tags: String, // 逗号分隔标签
    val notes: String, // 备注
    @SerialName("created_by") val createdBy: String, // 创建人
    @SerialName("created_at") val createdAt: String, // 创建时间
    @SerialName("updated_at") val updatedAt: String, // 更新时间
    @SerialName("total_quantity") val totalQuantity: Double, // 聚合批次后的总数量
    @SerialName("nearest_expiry") val nearestExpiry: String, // 最近过期日
    @SerialName("low_stock") val lowStock: Boolean, // 是否低于预警线
    val batches: List<InventoryBatch> = emptyList(), // 批次列表
)

/**
 * 进出库流水。
 */
@Serializable
data class InventoryLog(
    val id: Long, // 流水 id
    @SerialName("item_id") val itemId: Long, // 物品 id
    @SerialName("item_name") val itemName: String, // 物品名
    @SerialName("batch_id") val batchId: Long, // 批次 id
    val action: String, // 动作：add/consume/discard/move/open
    val quantity: Double, // 数量
    val note: String, // 备注
    @SerialName("created_by") val createdBy: String, // 操作人
    @SerialName("created_at") val createdAt: String, // 操作时间
)

/**
 * 购物清单条目（对齐服务端 store.ShoppingItem）。
 * done=true 同时表示「已买」或「已入库」完成态；入库后服务端也会把 done 置为 true。
 * item_id>0 时关联库存物品，可用于展示库存余量与分类。
 */
@Serializable
data class ShoppingItem(
    val id: Long = 0L, // 清单项 id
    @SerialName("item_id") val itemId: Long = 0L, // 关联库存物品 id，0 = 手动添加
    val name: String = "", // 物品名
    val quantity: Double = 1.0, // 数量
    val unit: String = "件", // 单位
    val note: String = "", // 备注
    val done: Boolean = false, // 是否已完成（已买/已入库）
    @SerialName("created_by") val createdBy: String = "", // 创建人
    @SerialName("created_at") val createdAt: String = "", // 创建时间
    @SerialName("done_at") val doneAt: String = "", // 完成时间
)

/**
 * CSV 导出结果（GET /inventory/export）：服务端已带 BOM，文件名含日期。
 */
@Serializable
data class StockExportFile(
    val filename: String = "",
    val content: String = "",
)
