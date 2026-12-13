package cn.stickykee.nativeapp.common.api

import io.ktor.client.HttpClient

/**
 * 平台侧 HttpClient 构造：JSON 序列化 + 超时 + 是否忽略 SSL 证书。
 *
 * 只有平台层能配到引擎（Android = OkHttp 的 sslSocketFactory / hostnameVerifier），
 * 所以这里做 expect/actual；commonMain 只负责按 [NetTls] 选实例。
 */
internal expect fun platformHttpClient(insecureTls: Boolean): HttpClient

/**
 * 平台侧 WebSocket 客户端：装好 WebSockets 插件 + 同一套 TLS 策略。
 * wss 与 https 共用引擎的证书校验，忽略证书必须一起生效，否则 REST 能通、实时通道一直掉线。
 */
internal expect fun platformWsClient(insecureTls: Boolean): HttpClient
