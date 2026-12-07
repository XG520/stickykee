package cn.stickykee.native.common.api

import cn.stickykee.native.common.model.*
import io.ktor.client.call.*
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/**
 * 库存域 API 封装（对齐 server/internal/api/router.go 中 /inventory/* 路由）。
 */
class InventoryApi(private val client: ApiClient) {

    // ==================== 库位 ====================

    /** 获取库位列表。 */
    suspend fun getLocations(): List<InventoryLocation> =
        client.http.get("/inventory/locations").body()

    /** 创建库位。 */
    suspend fun createLocation(input: InventoryLocation): InventoryLocation =
        client.http.post("/inventory/locations") { setBody(input) }.body()

    /** 更新库位。 */
    suspend fun updateLocation(id: Long, input: InventoryLocation): InventoryLocation =
        client.http.put("/inventory/locations/$id") { setBody(input) }.body()

    /** 删除库位。 */
    suspend fun deleteLocation(id: Long): Map<String, String> =
        runCatching { client.http.delete("/inventory/locations/$id").body<Map<String, String>>() }
            .getOrDefault(emptyMap())

    // ==================== 物品 ====================

    /** 查询物品列表（可按库位/分类/关键词过滤）。 */
    suspend fun getItems(
        locationId: Long? = null,
        category: String? = null,
        keyword: String? = null,
    ): List<InventoryItem> = client.http.get("/inventory/items") {
        if (locationId != null) url.parameters.append("location_id", locationId.toString())
        if (category != null) url.parameters.append("category", category)
        if (keyword != null) url.parameters.append("keyword", keyword)
    }.body()

    /** 创建物品。 */
    suspend fun createItem(input: InventoryItem): InventoryItem =
        client.http.post("/inventory/items") { setBody(input) }.body()

    /** 查询物品详情。 */
    suspend fun getItem(id: Long): InventoryItem =
        client.http.get("/inventory/items/$id").body()

    /** 更新物品。 */
    suspend fun updateItem(id: Long, input: InventoryItem): InventoryItem =
        client.http.put("/inventory/items/$id") { setBody(input) }.body()

    /** 删除物品。 */
    suspend fun deleteItem(id: Long): Map<String, String> =
        runCatching { client.http.delete("/inventory/items/$id").body<Map<String, String>>() }
            .getOrDefault(emptyMap())

    // ==================== 批次 ====================

    /** 入库新增批次。 */
    suspend fun addBatch(itemId: Long, input: InventoryBatch): InventoryBatch =
        client.http.post("/inventory/items/$itemId/batches") { setBody(input) }.body()

    /** 消耗批次。 */
    suspend fun consumeBatch(id: Long, quantity: Double): Map<String, String> =
        runCatching {
            client.http.post("/inventory/batches/$id/consume") {
                setBody(ConsumeInput(quantity))
            }.body<Map<String, String>>()
        }.getOrDefault(emptyMap())

    /** 丢弃批次。 */
    suspend fun discardBatch(id: Long, quantity: Double): Map<String, String> =
        runCatching {
            client.http.post("/inventory/batches/$id/discard") {
                setBody(ConsumeInput(quantity))
            }.body<Map<String, String>>()
        }.getOrDefault(emptyMap())

    /** 移库批次。 */
    suspend fun moveBatch(id: Long, locationId: Long): Map<String, String> =
        runCatching {
            client.http.post("/inventory/batches/$id/move") {
                setBody(MoveInput(locationId))
            }.body<Map<String, String>>()
        }.getOrDefault(emptyMap())

    /** 开封批次。 */
    suspend fun openBatch(id: Long): Map<String, String> =
        runCatching { client.http.post("/inventory/batches/$id/open").body<Map<String, String>>() }
            .getOrDefault(emptyMap())

    // ==================== 流水 ====================

    /** 查询流水列表。 */
    suspend fun getLogs(
        itemId: Long? = null,
        action: String? = null,
        page: Int? = null,
        size: Int? = null,
    ): List<InventoryLog> = client.http.get("/inventory/logs") {
        if (itemId != null) url.parameters.append("item_id", itemId.toString())
        if (action != null) url.parameters.append("action", action)
        if (page != null) url.parameters.append("page", page.toString())
        if (size != null) url.parameters.append("size", size.toString())
    }.body()

    // ==================== 购物清单 ====================

    /** 获取购物清单。 */
    suspend fun getShoppingList(): List<ShoppingItem> =
        client.http.get("/inventory/shopping-list").body()

    /** 创建购物项。 */
    suspend fun createShoppingItem(input: ShoppingItem): ShoppingItem =
        client.http.post("/inventory/shopping-list") { setBody(input) }.body()

    /** 更新购物项。 */
    suspend fun updateShoppingItem(id: Long, input: ShoppingItem): ShoppingItem =
        client.http.put("/inventory/shopping-list/$id") { setBody(input) }.body()

    /** 勾选/取消购物项。 */
    suspend fun checkShoppingItem(id: Long): Map<String, String> =
        runCatching { client.http.post("/inventory/shopping-list/$id/check").body<Map<String, String>>() }
            .getOrDefault(emptyMap())

    /** 标记购物项已购买并入库。 */
    suspend fun purchaseShoppingItem(id: Long): Map<String, String> =
        runCatching { client.http.post("/inventory/shopping-list/$id/purchase").body<Map<String, String>>() }
            .getOrDefault(emptyMap())

    /** 删除购物项。 */
    suspend fun deleteShoppingItem(id: Long): Map<String, String> =
        runCatching { client.http.delete("/inventory/shopping-list/$id").body<Map<String, String>>() }
            .getOrDefault(emptyMap())

    // ==================== 条码 ====================

    /** 查询条码绑定。 */
    suspend fun getBarcode(code: String): Map<String, Any> =
        client.http.get("/inventory/barcodes/$code").body<JsonObject>().toAnyMap()

    /** 在线查询条码商品。 */
    suspend fun getBarcodeProduct(code: String): Map<String, Any> =
        client.http.get("/inventory/barcodes/$code/product").body<JsonObject>().toAnyMap()

    /** 绑定条码到物品。 */
    suspend fun bindBarcode(code: String, itemId: Long): Map<String, String> =
        runCatching {
            client.http.post("/inventory/barcodes") {
                setBody(BarcodeBindInput(code, itemId))
            }.body<Map<String, String>>()
        }.getOrDefault(emptyMap())

    // ==================== 内部请求体 ====================

    @Serializable
    private data class ConsumeInput(val quantity: Double)

    @Serializable
    private data class MoveInput(
        @SerialName("location_id") val locationId: Long,
    )

    @Serializable
    private data class BarcodeBindInput(
        val code: String,
        @SerialName("item_id") val itemId: Long,
    )

    // ==================== JsonObject → Map 转换工具 ====================

    private fun JsonObject.toAnyMap(): Map<String, Any> =
        entries.associate { (key, value) -> key to value.toAny() }

    private fun JsonElement.toAny(): Any = when (this) {
        is JsonNull -> ""
        is JsonPrimitive -> when {
            isString -> content
            else -> longOrNull ?: doubleOrNull ?: booleanOrNull ?: content
        }
        is JsonArray -> map { it.toAny() }
        is JsonObject -> toAnyMap()
    }
}
