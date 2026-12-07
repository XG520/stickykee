package cn.stickykee.native.ui.nav

/**
 * 根导航路由（对应 Web 端 LifeLayout 的全局底栏结构）。
 * S1 仅实现骨架页：登录 / 服务器配置 / 设备列表。
 */
sealed class Dest(val route: String) {
    data object ServerConfig : Dest("server_config") // 首启：配置服务器地址
    data object Login : Dest("login")               // 未登录：登录/注册
    data object Devices : Dest("devices")            // 主页：设备列表（S1 最小页）
}
