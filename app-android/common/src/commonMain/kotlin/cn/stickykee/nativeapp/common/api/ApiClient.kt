package cn.stickykee.nativeapp.common.api

import cn.stickykee.nativeapp.common.model.ApiEnvelope
import cn.stickykee.nativeapp.common.model.ApiError
import cn.stickykee.nativeapp.common.model.stickyJson
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.timeout
import io.ktor.client.request.forms.FormBuilder
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import io.ktor.http.content.TextContent
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

/**
 * 统一 API 错误。code/message 来自服务端 envelope.error；网络/解析错误归入 [Network]。
 */
sealed class ApiException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** 服务端业务错误（HTTP 非 2xx 且 envelope.error 可解包）。 */
    class Server(val code: String, val msg: String, val httpStatus: Int) :
        ApiException("[$httpStatus][$code] $msg")

    /** 未授权：token 缺失/过期，需重新登录。 */
    class Unauthorized(msg: String) : ApiException(msg)

    /** 网络/超时等本地连接错误。 */
    class Network(msg: String, cause: Throwable? = null) : ApiException(msg, cause)

    /** 响应/请求体序列化失败：服务可达，但数据格式与客户端预期不一致。 */
    class Data(msg: String, cause: Throwable? = null) : ApiException(msg, cause)

    /**
     * 面向用户的文案：隐去接口地址、超时阈值等技术细节（原始信息仍在 [message] 里，供日志输出）。
     * 业务类保留服务端 message（已是可读文案）；网络类给通用引导。
     */
    fun friendly(): String {
        val raw = message.orEmpty()
        if (this !is Network) return raw
        val m = raw.lowercase()
        return when {
            m.contains("timeout") || m.contains("timed out") ->
                "连接服务器超时，请检查网络后点击重试"
            m.contains("connect") || m.contains("refuse") || m.contains("resolve") ||
                m.contains("unreachable") || m.contains("network") ->
                "无法连接到服务器，请检查网络连接或确认服务已启动"
            else -> "网络请求失败，请检查网络后点击重试"
        }
    }
}

/**
 * 故障提示去重：同一故障只提示一次（断网时每次操作都弹会刷屏）。
 * 故障恢复后 [reset]，下一次新故障可再提示一次；常驻引导条负责持续说明状态。
 */
interface NoticeGate {
    fun next(msg: String?): String?
    fun reset()
}

class MessageGate : NoticeGate {
    private var shown: String? = null

    override fun next(msg: String?): String? {
        if (msg == null) return null
        if (msg == shown) return null
        shown = msg
        return msg
    }

    override fun reset() { shown = null }
}

/**
 * 统一 REST 客户端（Ktor，commonMain，未来 iOS 直接复用）。
 *
 * 约定：
 *  - [baseUrl] 是服务器根地址（如 `http://192.168.0.66:18480`），REST 路径自动补 `/api/v1`。
 *    因此各域 API 只写业务路径（`finance/accounts`），已带 `/api/` 的完整路径原样使用。
 *  - 服务端成功响应统一是 `{ data, meta }`，[get]/[post]/[put]/[delete] 自动解包 `data`。
 *  - 错误统一归一为 [ApiException]；401 单列，便于 UI 触发重登。
 *  - [getText] 给 CSV 导出这类非 envelope 响应使用；[getJson]/[postJson] 给结构不固定的端点使用。
 */
class ApiClient(
    val baseUrl: String,
    private val httpOverride: HttpClient? = null,
) {
    /**
     * 实际使用的客户端：没显式注入时按 [NetTls.insecure] 现取 —— 用 getter 而不是构造期默认值，
     * 用户在外观/服务器设置里切换「忽略 SSL 证书」后，新建的 ApiClient 立即走新策略。
     */
    private val http: HttpClient
        get() = httpOverride ?: clientFor(NetTls.insecure)
    /** 当前登录 token（登录成功后 configureAuth，登出传 null）。 */
    var token: String? = null
        private set

    fun configureAuth(token: String?) {
        this.token = token
    }

    // ---------- URL ----------

    /** 把业务路径拼成完整 REST URL（自动补 `/api/v1`，保留服务器子路径部署）。 */
    fun httpUrl(path: String, params: Map<String, String?> = emptyMap()): String {
        val p = if (path.startsWith("/api/")) path else "/api/v1/" + path.trimStart('/')
        // 值与键都要转义：聊天文本里出现 & / # / + / = / 空格时，不转义会被服务端
        // r.URL.Query() 截断或误解（例如 + 变空格），TTS 文本就会丢内容。
        val query = params.entries
            .filter { it.value != null }
            .joinToString("&") { "${it.key.encodeURLParameter()}=${it.value!!.encodeURLParameter()}" }
        val base = baseUrl.trimEnd('/') + p
        return if (query.isEmpty()) base else "$base?$query"
    }

    /** 把服务器根地址转成 WebSocket 地址（http→ws，https→wss）。 */
    fun wsUrl(path: String, params: Map<String, String?> = emptyMap()): String {
        val prefix = when {
            baseUrl.startsWith("https://") -> "wss://"
            baseUrl.startsWith("http://") -> "ws://"
            else -> ""
        }
        val host = baseUrl.substringAfter("://").trimEnd('/')
        return httpUrl(path, params).replaceFirst(baseUrl, prefix + host)
    }

    // ---------- 底层 ----------

    /** 发起请求并做错误归一；调用方拿到的一定是 2xx 响应。 */
    suspend fun exec(
        method: HttpMethod,
        path: String,
        params: Map<String, String?> = emptyMap(),
        body: Any? = null,
        timeoutMs: Long? = null,
    ): HttpResponse {
        val resp = try {
            http.request(httpUrl(path, params)) {
                this.method = method
                token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                if (timeoutMs != null && timeoutMs > 0) {
                    timeout {
                        requestTimeoutMillis = timeoutMs
                        socketTimeoutMillis = timeoutMs
                    }
                }
                if (body != null) {
                    contentType(ContentType.Application.Json)
                    // JsonElement 没有运行时序列化器（Ktor 会按 JsonLiteral 查找）：
                    // 显式序列化后以原文发送，避免卡片/桌面布局保存失败
                    val payload = if (body is JsonElement) TextContent(
                        stickyJson.encodeToString(JsonElement.serializer(), body),
                        ContentType.Application.Json,
                    ) else body
                    setBody(payload)
                }
            }
        } catch (e: SerializationException) {
            throw ApiException.Data("响应数据解析失败: ${e.message}", e)
        } catch (e: Exception) {
            throw ApiException.Network(e.message ?: "网络错误", e)
        }

        if (!resp.status.isSuccess()) throw normalizeError(resp)
        return resp
    }

    private suspend fun normalizeError(resp: HttpResponse): ApiException {
        val raw = runCatching { resp.bodyAsText() }.getOrDefault("")
        val parsed = runCatching { stickyJson.decodeFromString(ApiError.serializer(), raw) }.getOrNull()
        val code = parsed?.error?.code ?: "http_${resp.status.value}"
        val msg = parsed?.error?.message ?: "HTTP ${resp.status.value}"
        return if (resp.status.value == 401) ApiException.Unauthorized(msg)
        else ApiException.Server(code, msg, resp.status.value)
    }

    // ---------- 便捷方法（自动解包 envelope.data） ----------

    suspend inline fun <reified T> get(
        path: String,
        params: Map<String, String?> = emptyMap(),
    ): T = unwrap(exec(HttpMethod.Get, path, params).body<ApiEnvelope<T>>())

    /** POST 空 body（logout/toggle 等），返回 envelope.data。 */
    suspend inline fun <reified T> post(
        path: String,
        params: Map<String, String?> = emptyMap(),
    ): T = unwrap(exec(HttpMethod.Post, path, params).body<ApiEnvelope<T>>())

    suspend inline fun <reified Req, reified Resp> post(
        path: String,
        body: Req,
        params: Map<String, String?> = emptyMap(),
    ): Resp = unwrap(exec(HttpMethod.Post, path, params, body).body<ApiEnvelope<Resp>>())

    suspend inline fun <reified Req, reified Resp> put(
        path: String,
        body: Req,
        params: Map<String, String?> = emptyMap(),
    ): Resp = unwrap(exec(HttpMethod.Put, path, params, body).body<ApiEnvelope<Resp>>())

    suspend inline fun <reified T> delete(
        path: String,
        params: Map<String, String?> = emptyMap(),
    ): T = unwrap(exec(HttpMethod.Delete, path, params).body<ApiEnvelope<T>>())

    suspend inline fun <reified T> unwrap(env: ApiEnvelope<T>): T =
        env.data ?: throw ApiException.Data("响应 data 字段缺失")

    /** 结构不固定的 JSON 端点（如 /finance/recognize）：返回 data 的 JsonElement。 */
    suspend fun getJson(
        path: String,
        params: Map<String, String?> = emptyMap(),
    ): JsonElement = exec(HttpMethod.Get, path, params)
        .body<ApiEnvelope<JsonElement>>().data ?: JsonNull

    /** 结构不固定的 JSON 端点（POST）。timeoutMs 用于 AI 生成等长耗时请求覆盖默认 30s 超时。 */
    suspend fun postJson(
        path: String,
        body: JsonElement? = null,
        params: Map<String, String?> = emptyMap(),
        timeoutMs: Long? = null,
    ): JsonElement = exec(HttpMethod.Post, path, params, body, timeoutMs)
        .body<ApiEnvelope<JsonElement>>().data ?: JsonNull

    /** 结构不固定的 JSON 端点（PUT）：/prefs 等只注册了 PUT，POST 会返回 405。 */
    suspend fun putJson(
        path: String,
        body: JsonElement? = null,
        params: Map<String, String?> = emptyMap(),
    ): JsonElement = exec(HttpMethod.Put, path, params, body)
        .body<ApiEnvelope<JsonElement>>().data ?: JsonNull

    /** multipart/form-data 上传（聊天图片/语音、创作中心视频），返回 envelope.data。 */
    suspend fun postMultipart(
        path: String,
        params: Map<String, String?> = emptyMap(),
        timeoutMs: Long? = null,
        block: FormBuilder.() -> Unit,
    ): JsonElement {
        val parts = formData { block() }
        val resp = try {
            http.request(httpUrl(path, params)) {
                method = HttpMethod.Post
                token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                if (timeoutMs != null && timeoutMs > 0) {
                    timeout {
                        requestTimeoutMillis = timeoutMs
                        socketTimeoutMillis = timeoutMs
                    }
                }
                setBody(MultiPartFormDataContent(parts))
            }
        } catch (e: Exception) {
            throw ApiException.Network(e.message ?: "网络错误", e)
        }
        if (!resp.status.isSuccess()) throw normalizeError(resp)
        return resp.body<ApiEnvelope<JsonElement>>().data ?: JsonNull
    }

    /** 无返回体的操作（toggle/read/check 等），失败照常抛 [ApiException]。 */
    suspend fun postUnit(
        path: String,
        body: JsonElement? = null,
        params: Map<String, String?> = emptyMap(),
    ) {
        exec(HttpMethod.Post, path, params, body)
    }

    /** 纯文本响应（CSV 导出等），不解包 envelope。 */
    suspend fun getText(
        path: String,
        params: Map<String, String?> = emptyMap(),
    ): String = exec(HttpMethod.Get, path, params).bodyAsText()

    /** 二进制响应（主题壁纸/图标/预览图下载），不解包 envelope；带登录 token。 */
    suspend fun getBytes(
        path: String,
        params: Map<String, String?> = emptyMap(),
    ): ByteArray = exec(HttpMethod.Get, path, params).body<ByteArray>()

    /** 读取外部绝对 URL 的二进制资源（小米表盘 CDN 等），不带业务登录 token。 */
    suspend fun fetchAbsolute(url: String): ByteArray {
        val resp = try {
            http.request(url) { method = HttpMethod.Get }
        } catch (e: Exception) {
            throw ApiException.Network(e.message ?: "下载失败", e)
        }
        if (!resp.status.isSuccess()) throw ApiException.Server("http_${resp.status.value}", "HTTP ${resp.status.value}", resp.status.value)
        return resp.body<ByteArray>()
    }

    companion object {
        /** 严格校验（系统默认）的客户端。 */
        val defaultClient: HttpClient by lazy { platformHttpClient(insecureTls = false) }

        /** 忽略证书链与主机名校验的客户端（家用自签 https 用），按需惰性创建。 */
        val insecureClient: HttpClient by lazy { platformHttpClient(insecureTls = true) }

        /** 按开关取客户端；两个实例各自复用连接池，切换开关不会反复重建。 */
        fun clientFor(insecureTls: Boolean): HttpClient =
            if (insecureTls) insecureClient else defaultClient
    }
}
