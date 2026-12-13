package cn.stickykee.nativeapp.common.api

import cn.stickykee.nativeapp.common.model.stickyJson
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.serialization.kotlinx.json.json
import okhttp3.OkHttpClient
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * Android 侧构造 HttpClient。
 *
 * [insecureTls] = true 时换一套"全部信任"的 TrustManager + HostnameVerifier：
 * 家用 HA 的 https 多为自签/自签 CA，且常用 IP 直连（证书里没有该 IP），
 * 系统默认校验必然失败。这里只影响 https/wss 连接，http 走原路径。
 */
internal actual fun platformHttpClient(insecureTls: Boolean): HttpClient = HttpClient(OkHttp) {
    install(ContentNegotiation) {
        json(stickyJson)
    }
    install(HttpTimeout) {
        requestTimeoutMillis = 30_000
        connectTimeoutMillis = 15_000
        socketTimeoutMillis = 30_000
    }
    expectSuccess = false // 非 2xx 由 ApiClient.exec() 统一归一为 ApiException
    if (insecureTls) engine { config { applyInsecureTls() } }
}

internal actual fun platformWsClient(insecureTls: Boolean): HttpClient = HttpClient(OkHttp) {
    install(WebSockets)
    if (insecureTls) engine { config { applyInsecureTls() } }
}

/**
 * 把 OkHttp 客户端降级为「不校验证书链与主机名」。
 * 仅由用户在实例表单里显式开启时调用，默认路径完全走系统校验。
 */
private fun OkHttpClient.Builder.applyInsecureTls() {
    val trustAll = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
    val ctx = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(trustAll), SecureRandom())
    }
    sslSocketFactory(ctx.socketFactory, trustAll)
    hostnameVerifier(HostnameVerifier { _, _ -> true })
}
