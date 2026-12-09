package cn.stickykee.nativeapp.common.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 地址簿项（与 Web 端 / 旧 APK ServerConfigStore 共用契约）。 */
@Serializable
data class Addr(
    val id: String, // 地址 id
    val name: String, // 显示名
    val url: String, // 服务器根地址
    val type: String, // "lan"（局域网） | "wan"（外网）
)

/** 整份地址簿（列表 + 当前指针 + 最近连接指针）。 */
@Serializable
data class ServerConfig(
    val addresses: List<Addr> = emptyList(), // 地址列表
    val activeId: String? = null, // 当前使用的地址 id
    val lastConnectedId: String? = null, // 最近成功连接的地址 id
)

/** 当前使用中的地址：activeId 优先匹配，匹配不到退回第一项；无则 null。 */
fun ServerConfig.activeAddr(): Addr? {
    if (addresses.isEmpty()) return null
    return addresses.firstOrNull { it.id == activeId } ?: addresses.first()
}

/** 补全协议（缺省 http://）并去掉尾部斜杠；空值返回空串。 */
fun String.normalizedServerUrl(): String {
    val u = trim()
    if (u.isEmpty()) return ""
    val withScheme = if (u.startsWith("http://") || u.startsWith("https://")) u else "http://$u"
    return withScheme.trimEnd('/')
}

/** 规范化为根地址：补协议 + 末尾补斜杠（保证后续拼路径用）。 */
fun String.rootUrl(): String {
    val base = normalizedServerUrl()
    return if (base.isEmpty()) "" else base + "/"
}
