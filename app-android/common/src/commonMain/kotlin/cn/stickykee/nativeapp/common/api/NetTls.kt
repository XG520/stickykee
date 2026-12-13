package cn.stickykee.nativeapp.common.api

/**
 * 全局 TLS 策略开关。
 *
 * 家用 Home Assistant 常见「https + 自签证书 / IP 直连」：证书 CN 与 IP 不匹配、链也验不过，
 * 于是明明地址填对了也只会抛 SSLHandshakeException（用户看到的是"无法连接服务器"）。
 * 这里提供一个显式开关，由「服务器实例」表单里的「忽略 SSL 证书」控制，持久化在 KeyValueStore，
 * 进程启动时读回；关闭时走系统默认校验，不做任何降级。
 */
object NetTls {

    /** 持久化键：'true' 时跳过证书链与主机名校验。 */
    const val KEY_INSECURE_TLS: String = "net_insecure_tls"

    /** 当前是否忽略 SSL 证书（进程内唯一真值，切换后新建的 ApiClient 立即生效）。 */
    @Volatile
    var insecure: Boolean = false

    /** 从持久化值恢复（"true"/"1" 视为开启）。 */
    fun restore(raw: String?) {
        insecure = raw == "true" || raw == "1"
    }

    fun encode(enabled: Boolean): String = if (enabled) "true" else "false"
}
