package cn.stickykee.nativeapp.common.api

import cn.stickykee.nativeapp.common.model.InventoryBatch
import cn.stickykee.nativeapp.common.model.InventoryItem
import cn.stickykee.nativeapp.common.model.InventoryLocation
import cn.stickykee.nativeapp.common.model.InventoryLog
import cn.stickykee.nativeapp.common.model.ShoppingItem
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 库存域 API（对齐 /inventory/* 路由，路径均已按服务端 router.go 核对）。
 */
class InventoryApi(private val api: ApiClient) {

    // ==================== 库位 ====================

    suspend fun getLocations(): List<InventoryLocation> =
        api.get("inventory/locations")

    suspend fun createLocation(input: InventoryLocation): InventoryLocation =
        api.post("inventory/locations", input)

    suspend fun updateLocation(id: Long, input: InventoryLocation): InventoryLocation =
        api.put("inventory/locations/$id", input)

    suspend fun deleteLocation(id: Long) {
        api.delete<JsonElement>("inventory/locations/$id")
    }

    // ==================== 物品 ====================

    suspend fun getItems(
        locationId: Long? = null,
        category: String? = null,
        keyword: String? = null,
    ): List<InventoryItem> = api.get(
        "inventory/items",
        mapOf(
            "location" to locationId?.toString(),
            "category" to category,
            "q" to keyword,
        ),
    )

    suspend fun createItem(input: InventoryItem): InventoryItem =
        api.post("inventory/items", input)

    suspend fun getItem(id: Long): InventoryItem =
        api.get("inventory/items/$id")

    suspend fun updateItem(id: Long, input: InventoryItem): InventoryItem =
        api.put("inventory/items/$id", input)

    suspend fun deleteItem(id: Long) {
        api.delete<JsonElement>("inventory/items/$id")
    }

    /** 按 FEFO 消耗物品（服务端自动拆分批次）。 */
    suspend fun consumeItem(id: Long, qty: Double): JsonElement =
        api.postJson("inventory/items/$id/consume", buildJsonObject { put("qty", qty) })

    /** 物品加入购物清单。 */
    suspend fun itemToShopping(id: Long, quantity: Double = 1.0): JsonElement =
        api.postJson("inventory/items/$id/to-shopping", buildJsonObject { put("quantity", quantity) })

    // ==================== 批次 ====================

    suspend fun addBatch(itemId: Long, input: InventoryBatch): InventoryBatch =
        api.post("inventory/items/$itemId/batches", input)

    suspend fun consumeBatch(id: Long, quantity: Double): JsonElement =
        api.postJson("inventory/batches/$id/consume", buildJsonObject { put("quantity", quantity) })

    suspend fun discardBatch(id: Long, quantity: Double): JsonElement =
        api.postJson("inventory/batches/$id/discard", buildJsonObject { put("quantity", quantity) })

    suspend fun moveBatch(id: Long, locationId: Long): JsonElement =
        api.postJson("inventory/batches/$id/move", buildJsonObject { put("location_id", locationId) })

    suspend fun openBatch(id: Long): JsonElement =
        api.postJson("inventory/batches/$id/open")

    // ==================== 流水 / 统计 ====================

    suspend fun getLogs(limit: Int = 100): List<InventoryLog> =
        api.get("inventory/logs", mapOf("limit" to limit.toString()))

    suspend fun stats(expiringDays: Int = 3): JsonElement =
        api.getJson("inventory/stats", mapOf("expiring_days" to expiringDays.toString()))

    // ==================== 购物清单 ====================

    suspend fun getShoppingList(all: Boolean = false): List<ShoppingItem> =
        api.get("inventory/shopping-list", if (all) mapOf("all" to "1") else emptyMap())

    suspend fun createShoppingItem(input: ShoppingItem): ShoppingItem =
        api.post("inventory/shopping-list", input)

    suspend fun updateShoppingItem(id: Long, input: ShoppingItem): ShoppingItem =
        api.put("inventory/shopping-list/$id", input)

    /** 勾选/取消勾选购物项（服务端要求显式 done）。 */
    suspend fun checkShoppingItem(id: Long, done: Boolean) {
        api.postUnit("inventory/shopping-list/$id/check", buildJsonObject { put("done", done) })
    }

    /** 标记已购买并入库。 */
    suspend fun purchaseShoppingItem(id: Long): JsonElement =
        api.postJson("inventory/shopping-list/$id/purchase")

    suspend fun deleteShoppingItem(id: Long) {
        api.delete<JsonElement>("inventory/shopping-list/$id")
    }

    // ==================== 条码 / 识别 ====================

    suspend fun getBarcode(code: String): JsonElement =
        api.getJson("inventory/barcodes/$code")

    suspend fun getBarcodeProduct(code: String): JsonElement =
        api.getJson("inventory/barcodes/$code/product")

    suspend fun bindBarcode(code: String, itemId: Long): JsonElement =
        api.postJson(
            "inventory/barcodes",
            buildJsonObject {
                put("code", code)
                put("item_id", itemId)
            },
        )

    suspend fun recognize(image: String): JsonElement =
        api.postJson("inventory/recognize", buildJsonObject { put("image", image) })

    @Serializable
    private data class MoveInput(
        @SerialName("location_id") val locationId: Long,
    )
}
