package cn.stickykee.native.common.api

import cn.stickykee.native.common.model.ApiEnvelope
import cn.stickykee.native.common.model.ApiError
import cn.stickykee.native.common.model.stickykee
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * 统一 API 错误。code/message 来自服务端 envelope.error；网络/解析错误归入 [Network]。
 */
sealed class ApiException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** 服务端业务错误（HTTP 非 2xx 且 envelope.error 可解包）。 */
    class Server(val code: String, val msg: String, val httpStatus: Int) :
        ApiException("[$httpStatus][$code] $msg")

    /** 未授权：token 缺失/过期，需重新登录。 */
    class Unauthorized(msg: String) : ApiException(msg)

    /** 网络/序列化/超时等本地错误。 */
    class Network(msg: String, cause: Throwable? = null) : ApiException(msg, cause)
}

/**
 * S1 阶段 REST 客户端骨架。
 *
 * 职责：
 *  - Bearer token 注入（[configureAuth] 切换）
 *  - baseUrl 由调用方在请求路径里拼（地址簿切换时不重建 Client）
 *  - 统一解包 { data, meta } envelope，业务错误转 [ApiException]
 *  - 本阶段只含 S1 用到的端点（auth/instances/entities）；S2~S6 按域扩展
 */
class ApiClient(
    private val baseUrl: String,
    private val http: HttpClient = defaultClient,
) {
    /** 切换登录 token（登录成功后调用，登出时传 null）。 */
    fun configureAuth(token: String?) {
        currentToken = token
    }

    private var currentToken: String? = null

    // ---------- 底层请求封装 ----------

    /** GET 请求，解包 envelope.data。T 必须 @Serializable。 */
    suspend inline fun <reified T> get(path: String): T =
        request("GET", path, body = null)

    /** POST 请求（空 body），解包 envelope.data。 */
    suspend inline fun <reified T> post(path: String): T =
        request("POST", path, body = null)

    /** POST JSON body，解包 envelope.data。 */
    suspend inline fun <reified Req, reified Resp> post(path: String, body: Req): Resp =
        request("POST", path, body = body)

    /** PUT JSON body，解包 envelope.data。 */
    suspend inline fun <reified Req, reified Resp> put(path: String, body: Req): Resp =
        request("PUT", path, body = body)

    /** DELETE，解包 envelope.data。 */
    suspend inline fun <reified T> delete(path: String): T =
        request("DELETE", path, body = null)

    private suspend inline fun <reified Resp> request(
        method: String,
        path: String,
        body: Any?,
    ): Resp {
        val url = baseUrl.trimEnd('/') + "/" + path.trimStart('/')
        val resp = try {
            http.request(url, method, body)
        } catch (e: ResponseException) {
            // 尝试解包服务端 envelope.error；解不出转 Network
            val err = runCatching {
                e.response.body<ApiError>()
            }.getOrNull()
            val code = err?.error?.code ?: "http_${e.response.status.value}"
            val msg = err?.error?.message ?: e.message ?: "HTTP ${e.response.status.value}"
            throw if (e.response.status.value == 401) ApiException.Unauthorized(msg)
            else ApiException.Server(code, msg, e.response.status.value)
        } catch (e: SerializationException) {
            throw ApiException.Network("响应解析失败: ${e.message}", e)
        } catch (e: Exception) {
            // 连接失败/超时/SSL 等
            throw ApiException.Network(e.message ?: "网络错误", e)
        }

        // 成功路径：解包 envelope
        val envelope = try {
            resp.body<ApiEnvelope<Resp>>()
        } catch (e: SerializationException) {
            throw ApiException.Network("envelope 解析失败: ${e.message}", e)
        }
        return envelope.data
            ?: throw ApiException.Network("响应 data 字段缺失")
    }

    private suspend fun io.ktor.client.HttpClient.request(
        url: String,
        method: String,
        body: Any?,
    ): io.ktor.client.statement.HttpResponse {
        val client = this
        return io.ktor.client.request.request(url) {
            this.method = io.ktor.http.HttpMethod.parse(method)
            currentToken?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            if (body != null) {
                contentType(ContentType.Application.Json)
                this.body = body
            }
        }
    }

    companion object {
        /** 全局共享 HttpClient：ContentNegotiation + 统一 401 校验由 HttpResponseValidator 兜底。 */
        val defaultClient: HttpClient by lazy {
            HttpClient {
                install(ContentNegotiation) {
                    json(Json.stickykee)
                }
                // 让非 2xx 抛 ResponseException，由上层 request() 统一解包
                HttpResponseValidator {
                    validateResponse { resp ->
                        if (resp.status.value !in 200..299) {
                            throw ClientRequestException(resp, "HTTP ${resp.status.value}: ${resp.bodyAsText().take(200)}")
                        }
                    }
                }
                // 合理超时
                engine {
                    requestTimeoutMillis = 30_000
                }
            }
        }
    }
}
