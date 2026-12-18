package cn.stickykee.nativeapp.common.api

import io.ktor.client.call.body
import io.ktor.http.HttpMethod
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
 * `config_file_v2` 为新版 MWZ；新版优先用于 8 Pro / 9 Pro。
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

/** 小米表盘详情/推荐目录接口；不依赖本 App 服务端登录态。 */
class MiWatchfaceApi(
    private val client: ApiClient = ApiClient(DEFAULT_BASE_URL),
) {
    /** 拉取指定机型的推荐表盘。[anchorId] 仅作为详情锚点，接口会返回推荐列表。 */
    suspend fun catalog(model: String, anchorId: String = "366260000"): List<WatchfaceCatalogItem> {
        val root = client.exec(
            HttpMethod.Get,
            "/api/watchface/prize/detail",
            mapOf("model" to model, "id" to anchorId),
        ).body<JsonObject>()

        val code = root["code"]?.jsonPrimitive?.longOrNull ?: 200L
        if (code != 200L) {
            val message = root["message"]?.jsonPrimitive?.contentOrNull ?: "表盘目录不可用"
            throw ApiException.Server("watchface_$code", message, 200)
        }
        val data = root["data"]?.jsonObject ?: throw ApiException.Data("表盘详情缺少 data 字段")
        val list = data["recommend_list"]?.jsonArray.orEmpty()
            .mapNotNull { it as? JsonObject }
            .map(::itemFrom)
        return list.ifEmpty { listOfNotNull(itemFrom(data)) }.filter { it.hasFile || it.iconUrl.isNotBlank() }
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
    }
}
