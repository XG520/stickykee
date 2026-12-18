package cn.stickykee.nativeapp.common.api

import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import cn.stickykee.nativeapp.common.model.stickyJson
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * 小米表盘商店目录项。
 *
 * 参考 `get-mi-watchface`：详情接口返回 `recommend_list`，`config_file` 为旧版 BIN，
 * `config_file_v2` 为新版 MWZ；当前直连协议优先 BIN，MWZ 作为兜底。
 */
data class WatchfaceCatalogItem(
    val id: String,
    val name: String,
    val iconUrl: String,
    val description: String,
    val binUrl: String,
    val mwzUrl: String,
    val binSize: Long,
    val mwzSize: Long,
    val binHash: String,
    val mwzHash: String,
    val downloads: Long,
) {
    /** 现有直连协议按 Gadgetbridge 方式安装 5A/A5 头的 BIN；MWZ 作为兜底。 */
    val installUrl: String get() = binUrl.ifBlank { mwzUrl }
    val installSize: Long get() = if (binUrl.isNotBlank()) binSize else mwzSize
    val installHash: String get() = if (binUrl.isNotBlank()) binHash else mwzHash
    val installFormat: String get() = if (binUrl.isNotBlank()) "BIN" else "MWZ"
    val hasFile: Boolean get() = installUrl.isNotBlank()
}

/** 在线表盘分页结果；这里的“页”是一组推荐锚点，而不是小米接口原生页码。 */
data class WatchfaceCatalogPage(
    val items: List<WatchfaceCatalogItem>,
    val page: Int,
    val hasMore: Boolean,
)

/** 小米表盘详情/推荐目录接口；不依赖本 App 服务端登录态。 */
class MiWatchfaceApi(
    private val client: ApiClient = ApiClient(DEFAULT_BASE_URL),
) {
    /**
     * 拉取指定机型的在线表盘。
     *
     * 小米详情接口本身没有全量商店分页；每个锚点详情只返回约 4 条推荐，因此并行遍历多个锚点并按 ID 去重。
     */
    suspend fun catalog(model: String): List<WatchfaceCatalogItem> =
        catalogPage(model = model, page = 0, pageSize = ANCHOR_IDS.size).items

    /** 按锚点批次拉取目录，供横滑到尾部时增量追加。 */
    suspend fun catalogPage(
        model: String,
        page: Int,
        pageSize: Int = DEFAULT_PAGE_SIZE,
    ): WatchfaceCatalogPage {
        if (page < 0 || pageSize <= 0) {
            throw ApiException.Data("表盘分页参数错误")
        }
        val start = page * pageSize
        if (start >= ANCHOR_IDS.size) {
            return WatchfaceCatalogPage(emptyList(), page, false)
        }
        val anchors = ANCHOR_IDS.drop(start).take(pageSize)
        val responses = coroutineScope {
            anchors.map { anchor ->
                async { runCatching { detail(model, anchor) } }
            }.awaitAll()
        }
        val failures = responses.mapNotNull { it.exceptionOrNull() }
        val merged = LinkedHashMap<String, WatchfaceCatalogItem>()
        responses.forEach { result ->
            result.getOrNull().orEmpty().forEach { item ->
                val key = item.id.ifBlank { "${item.iconUrl}|${item.name}" }
                if (!merged.containsKey(key)) merged[key] = item
            }
        }
        val items = merged.values.filter { it.hasFile || it.iconUrl.isNotBlank() }
        if (items.isEmpty() && failures.isNotEmpty()) {
            throw failures.first()
        }
        val hasMore = start + anchors.size < ANCHOR_IDS.size
        return WatchfaceCatalogPage(items = items, page = page, hasMore = hasMore)
    }

    private suspend fun detail(model: String, anchorId: String): List<WatchfaceCatalogItem> {
        val text = client.exec(
            HttpMethod.Get,
            "/api/watchface/prize/detail",
            mapOf("model" to model, "id" to anchorId),
        ).bodyAsText()
        val root = try {
            stickyJson.decodeFromString(JsonObject.serializer(), text)
        } catch (e: SerializationException) {
            throw ApiException.Data("表盘目录解析失败", e)
        }

        val code = root["code"]?.jsonPrimitive?.longOrNull ?: 200L
        if (code != 200L) {
            val message = root["message"]?.jsonPrimitive?.contentOrNull ?: "表盘目录不可用"
            throw ApiException.Server("watchface_$code", message, 200)
        }
        val data = root["data"]?.jsonObject ?: throw ApiException.Data("表盘详情缺少 data 字段")
        return data["recommend_list"]?.jsonArray.orEmpty()
            .mapNotNull { it as? JsonObject }
            .map(::itemFrom)
            .ifEmpty { listOfNotNull(itemFrom(data)) }
    }

    /** 下载表盘文件字节。 */
    suspend fun download(url: String): ByteArray = client.fetchAbsolute(url)

    private fun itemFrom(el: JsonObject): WatchfaceCatalogItem {
        fun text(key: String): String = el[key]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        fun number(key: String): Long = el[key]?.jsonPrimitive?.longOrNull ?: 0L
        return WatchfaceCatalogItem(
            id = text("id"),
            name = text("display_name"),
            iconUrl = text("icon"),
            description = text("introduction").replace(Regex("\\s+"), " ").trim(),
            binUrl = text("config_file"),
            mwzUrl = text("config_file_v2"),
            binSize = number("file_size"),
            mwzSize = number("file_size_v2"),
            binHash = text("file_hash"),
            mwzHash = text("file_hash_v2"),
            downloads = number("download_count"),
        )
    }

    private companion object {
        const val DEFAULT_BASE_URL = "https://watch-appstore.iot.mi.com"
        const val DEFAULT_PAGE_SIZE = 6

        /** 参考 get-mi-watchface 的编号分段；每个分段起点作为推荐接口锚点。 */
        val ANCHOR_IDS = buildList {
            for (range in 366260..366270) add("${range}000")
            add("120917300000")
            for (range in 120917340..120917355) add("${range}000")
        }
    }
}
