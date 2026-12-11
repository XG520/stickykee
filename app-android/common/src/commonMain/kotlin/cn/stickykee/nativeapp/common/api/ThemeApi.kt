package cn.stickykee.nativeapp.common.api

import cn.stickykee.nativeapp.common.theme.ThemeSpec
import kotlinx.serialization.Serializable

/**
 * 在线主题资源端点（要求③）：与服务端 `/api/v1/themes/` 下的目录/包/资源端点对齐。
 *
 * 设计取舍：在线主题包用 **JSON 文本清单**（而非二进制 zip）下发，
 * 资源（壁纸/图标/预览图）走独立 URL，由 app 层资源缓存下载到本地。
 * 好处：commonMain 无需二进制/文件系统依赖、可纯函数单测、天然防 zip-slip。
 * 本地离线导入仍支持 `.theme.json` / `.theme.zip`（见 ThemePackageParser）。
 *
 * 所有调用都要求登录（服务端置于 auth 组内）；失败由上层 OnlineThemeRepository 捕获并降级。
 */
class ThemeApi(private val api: ApiClient) {

    /** GET /api/v1/themes/catalog —— 在线主题目录（含推荐排序所需的统计字段） */
    suspend fun catalog(): ThemeCatalogDto = api.get("themes/catalog")

    /** GET /api/v1/themes/{id}/package —— 单个主题的完整清单文本（供解析/校验/入库） */
    suspend fun themePackage(id: String): String = api.getText("themes/$id/package")

    /** 下载主题资源（壁纸/预览图）：包内相对路径自动映射到服务端资源端点 */
    suspend fun asset(pathOrUrl: String): ByteArray =
        if (pathOrUrl.startsWith("http://") || pathOrUrl.startsWith("https://")) {
            // 绝对 URL：仍走统一客户端（带 token / 超时 / 错误归一），路径已含 /api/ 前缀原样使用
            api.getBytes(pathOrUrl.removePrefix(api.baseUrl.trimEnd('/')).ifEmpty { "/" })
        } else {
            api.getBytes("themes/asset", mapOf("path" to pathOrUrl))
        }
}

/** 服务端目录响应 DTO（envelope.data）。 */
@Serializable
data class ThemeCatalogDto(
    val themes: List<ThemeSpec> = emptyList(),
    /** 目录版本：单调递增，客户端据此判断是否需刷新缓存 */
    val catalogVersion: Int = 1,
    /** 目录生成时间（ISO），商店展示「更新时间」 */
    val updatedAt: String = "",
)
