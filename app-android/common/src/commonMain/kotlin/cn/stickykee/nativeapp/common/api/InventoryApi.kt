package cn.stickykee.nativeapp.common.api

import cn.stickykee.nativeapp.common.model.FinCategory
import cn.stickykee.nativeapp.common.model.InventoryBatch
import cn.stickykee.nativeapp.common.model.InventoryItem
import cn.stickykee.nativeapp.common.model.InventoryLocation
import cn.stickykee.nativeapp.common.model.InventoryLog
import cn.stickykee.nativeapp.common.model.ShoppingItem
import cn.stickykee.nativeapp.common.model.StockExportFile
import cn.stickykee.nativeapp.common.model.stickyJson
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put

/**
 * 库存域 API（对齐 inventory 路由，路径均已按服务端 router.go 核对）。
 */
class InventoryApi(private val api: ApiClient) {

    /**
     * 列表端点宽松解包：Go 的 nil slice 会序列化成 `data: null`，
     * 强类型 `api.get<List<T>>()` 会直接抛解析异常（购物清单为空时必现）。
     * 这里按 JsonArray 解析，null / 非数组 / 单条坏数据都退化为跳过，不拖垮整页。
     */
    private suspend inline fun <reified T> listOrEmpty(
        path: String,
        params: Map<String, String?> = emptyMap(),
    ): List<T> {
        val element = api.getJson(path, params)
        val array = element as? JsonArray ?: return emptyList()
        return array.mapNotNull { item ->
            runCatching { stickyJson.decodeFromJsonElement<T>(item) }.getOrNull()
        }
    }

    // ==================== 库位 ====================

    suspend fun getLocations(): List<InventoryLocation> =
        listOrEmpty("inventory/locations")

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
        expiringDays: Int? = null,
        lowStock: Boolean = false,
    ): List<InventoryItem> = listOrEmpty(
        "inventory/items",
        mapOf(
            "location" to locationId?.toString(),
            "category" to category,
            "q" to keyword,
            "expiring_days" to expiringDays?.toString(),
            "low_stock" to if (lowStock) "1" else null,
        ),
    )

    /** 统一分类树（与记账、计划共用同一份分类数据）。 */
    suspend fun getCategories(): List<FinCategory> = listOrEmpty("inventory/categories")

    /** CSV 导出：服务端返回 {filename, content}（带 BOM）。 */
    suspend fun exportCsv(): StockExportFile =
        stickyJson.decodeFromJsonElement<StockExportFile>(api.getJson("inventory/export"))

    /** 物品图片：本地压缩后的字节流上传，字段名 `file`（服务端上限 8MB，需要 filename 才能被识别为文件域）。 */
    suspend fun uploadItemImage(itemId: Long, bytes: ByteArray): InventoryItem {
        val element = api.postMultipart("inventory/items/$itemId/image") {
            append(
                "file",
                bytes,
                Headers.build {
                    append(HttpHeaders.ContentType, "image/jpeg")
                    append(HttpHeaders.ContentDisposition, "filename=\"stock_image.jpg\"")
                },
            )
        }
        return stickyJson.decodeFromJsonElement<InventoryItem>(element)
    }

    /** 图片字节：image_path 形如 /api/v1/inventory-files/inventory/xxx.jpg。 */
    suspend fun imageBytes(imagePath: String): ByteArray = api.getBytes(imagePath)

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

    /** 按 FEFO 消耗单个批次（服务端 body 字段为 `qty`）。 */
    suspend fun consumeBatch(id: Long, quantity: Double): JsonElement =
        api.postJson("inventory/batches/$id/consume", buildJsonObject { put("qty", quantity) })

    /** 整批丢弃（服务端不读 body，整批记 discard 流水）。 */
    suspend fun discardBatch(id: Long): JsonElement =
        api.postJson("inventory/batches/$id/discard")

    suspend fun moveBatch(id: Long, locationId: Long): JsonElement =
        api.postJson("inventory/batches/$id/move", buildJsonObject { put("location_id", locationId) })

    suspend fun openBatch(id: Long): JsonElement =
        api.postJson("inventory/batches/$id/open")

    // ==================== 流水 / 统计 ====================

    suspend fun getLogs(limit: Int = 100): List<InventoryLog> =
        listOrEmpty("inventory/logs", mapOf("limit" to limit.toString()))

    suspend fun stats(expiringDays: Int = 3): JsonElement =
        api.getJson("inventory/stats", mapOf("expiring_days" to expiringDays.toString()))

    /**
     * 批量盘点（POST /inventory/stocktake）：把指定位置的库存调整为目标数量。
     * 服务端逐条写 adjust 流水，lines 内 location_id<=0 的行会被忽略。
     */
    suspend fun stocktake(lines: List<StocktakeLine>): JsonElement =
        api.postJson(
            "inventory/stocktake",
            buildJsonObject {
                put("lines", buildJsonArray {
                    lines.forEach { line ->
                        add(buildJsonObject {
                            put("item_id", line.itemId)
                            put("location_id", line.locationId)
                            put("quantity", line.quantity)
                        })
                    }
                })
            },
        )

    // ==================== 购物清单 ====================

    suspend fun getShoppingList(all: Boolean = false): List<ShoppingItem> =
        listOrEmpty("inventory/shopping-list", if (all) mapOf("all" to "1") else emptyMap())

    suspend fun createShoppingItem(input: ShoppingItem): ShoppingItem =
        api.post("inventory/shopping-list", input)

    suspend fun updateShoppingItem(id: Long, input: ShoppingItem): ShoppingItem =
        api.put("inventory/shopping-list/$id", input)

    /** 勾选/取消勾选购物项（服务端要求显式 done）。 */
    suspend fun checkShoppingItem(id: Long, done: Boolean) {
        api.postUnit("inventory/shopping-list/$id/check", buildJsonObject { put("done", done) })
    }

    /**
     * 标记已购买并入库（服务端要求 body，空 body 会 400）。
     * locationId<=0 时服务端用物品默认位置；entryDate 留空由服务端取今天。
     */
    suspend fun purchaseShoppingItem(
        id: Long,
        locationId: Long = 0L,
        quantity: Double = 1.0,
        entryPrice: Double = 0.0,
        expiryDate: String = "",
    ): JsonElement = api.postJson(
        "inventory/shopping-list/$id/purchase",
        buildJsonObject {
            put("location_id", locationId)
            put("quantity", quantity)
            put("entry_price", entryPrice)
            put("expiry_date", expiryDate)
        },
    )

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

/** 盘点单行：某物品在某个位置的应有数量（对齐 server/store.StocktakeLine）。 */
data class StocktakeLine(
    val itemId: Long,
    val locationId: Long,
    val quantity: Double,
)
