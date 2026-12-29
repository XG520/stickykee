package cn.stickykee.nativeapp.common.api

import cn.stickykee.nativeapp.common.model.stickyJson
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put

/**
 * 插件中心接口（`/api/v1/plugins` 下的安装、启停、配置与动作端点）。
 *
 * 安装 / 校验 / 启停 / 卸载 / 写配置在服务端都要求管理员，客户端只做入口门控，
 * 权限判定以服务端 403 为准（[ApiException.Server]）。zip 用 multipart 上传：
 * 文件字节由 app 层用 Android ContentResolver 读出后传入（common 不依赖文件系统）。
 */
class PluginApi(private val api: ApiClient) {

    /** GET /plugins/ —— 已安装插件列表（按类型分组、安装时间倒序，由服务端排好） */
    suspend fun list(): List<PluginRecord> =
        api.get<PluginListData>("plugins/").plugins

    /** GET /plugins/jobs —— 插件定时任务运行状态（最近执行 / 下次执行 / 错误） */
    suspend fun jobs(): List<PluginJobState> =
        api.get<PluginJobsData>("plugins/jobs").jobs

    /** POST /plugins/validate —— 干跑解析，返回清单 / 体积 / 文件数 / 危险权限 / 校验项 */
    suspend fun validate(fileName: String, bytes: ByteArray): PluginValidateResult =
        decode(upload("plugins/validate", fileName, bytes, null), PluginValidateResult.serializer())

    /** POST /plugins/install —— 安装或升级；[permissions] 只传用户在界面上逐项确认过的能力 */
    suspend fun install(fileName: String, bytes: ByteArray, permissions: List<String>): PluginRecord =
        decode(
            upload("plugins/install", fileName, bytes, permissions),
            PluginWrapData.serializer(),
        ).plugin

    /** POST /plugins/{id}/enable */
    suspend fun enable(id: String): PluginRecord =
        api.post<PluginWrapData>("plugins/${id}/enable").plugin

    /** POST /plugins/{id}/disable */
    suspend fun disable(id: String): PluginRecord =
        api.post<PluginWrapData>("plugins/${id}/disable").plugin

    /** DELETE /plugins/{id} —— 卸载（服务端同时清理配置） */
    suspend fun uninstall(id: String) {
        api.delete<PluginDeletedData>("plugins/$id")
    }

    /** GET /plugins/{id}/config —— 敏感项的值恒为空串，用 secretSet 判断「已配置」 */
    suspend fun config(id: String): PluginConfigValues =
        api.get<PluginConfigValues>("plugins/$id/config")

    /** PUT /plugins/{id}/config —— 敏感项传空串表示保持原值（服务端不会覆盖） */
    suspend fun saveConfig(id: String, values: Map<String, String>) {
        api.put<PluginConfigBody, PluginSavedData>("plugins/$id/config", PluginConfigBody(values))
    }

    /** POST /plugins/{id}/action/{name} —— 由服务端代发 HTTPS 请求，返回状态码与解析后的结果 */
    suspend fun action(id: String, name: String, input: Map<String, String>): PluginActionResult {
        val body = buildJsonObject {
            put(
                "input",
                buildJsonObject { input.forEach { (k, v) -> put(k, v) } },
            )
        }
        return decode(api.postJson("plugins/$id/action/$name", body), PluginActionData.serializer()).result
    }

    /** GET /plugins/asset?id=..&path=assets/.. —— 包内素材（卡片背景图等） */
    suspend fun asset(id: String, path: String): ByteArray =
        api.getBytes("plugins/asset", mapOf("id" to id, "path" to path))

    // ---------- 内部 ----------

    private suspend fun upload(
        path: String,
        fileName: String,
        bytes: ByteArray,
        permissions: List<String>?,
    ): JsonElement = api.postMultipart(path) {
        val name = safeFileName(fileName)
        append(
            "file",
            bytes,
            Headers.build {
                append(
                    HttpHeaders.ContentType,
                    if (name.endsWith(".zip", ignoreCase = true)) "application/zip" else "application/json",
                )
                append(HttpHeaders.ContentDisposition, "filename=\"$name\"")
            },
        )
        if (permissions != null) append("permissions", permissions.joinToString(","))
    }

    /** 服务端按文件名后缀区分 zip 与旧版单文件 json，文件名不能为空也不能带引号 */
    private fun safeFileName(raw: String): String {
        val name = raw.trim().replace("\"", "").substringAfterLast('/').substringAfterLast('\\')
        return if (name.isBlank()) "plugin.zip" else name
    }

    private fun <T> decode(el: JsonElement, deserializer: DeserializationStrategy<T>): T = try {
        stickyJson.decodeFromJsonElement(deserializer, el)
    } catch (e: Exception) {
        throw ApiException.Data("插件接口返回格式不符：${e.message?.take(120).orEmpty()}", e)
    }
}
