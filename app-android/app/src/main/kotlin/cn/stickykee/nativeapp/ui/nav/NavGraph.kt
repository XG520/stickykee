package cn.stickykee.nativeapp.ui.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import cn.stickykee.nativeapp.ui.weather.WeatherThemeRuntime
import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.api.AuthApi
import cn.stickykee.nativeapp.common.model.ServerConfig
import cn.stickykee.nativeapp.common.model.UserSession
import cn.stickykee.nativeapp.common.model.activeAddr
import cn.stickykee.nativeapp.common.model.normalizedServerUrl
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.common.server.ServerConfigRepository
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import cn.stickykee.nativeapp.security.CredentialVault
import cn.stickykee.nativeapp.common.api.NetTls
import cn.stickykee.nativeapp.ui.design.ProvideWindowLayout
import cn.stickykee.nativeapp.ui.login.LoginScreen
import cn.stickykee.nativeapp.ui.server.ServerConfigScreen
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.StickyKeeTheme
import cn.stickykee.nativeapp.ui.theme.appBackground
import cn.stickykee.nativeapp.ui.theme.rememberThemeState
import kotlinx.coroutines.launch

/**
 * 路由分发：无第三方导航库，route 字符串 + when 分发（原生客户端保持简单）。
 * 主题在导航根注入，登录页与主外壳共用同一份主题状态与对角渐变背景。
 */
@Composable
fun NavGraph(
    repo: ServerConfigRepository,
    store: EntityStateStore,
    vault: CredentialVault,
    kv: KeyValueStore,
    modifier: Modifier = Modifier,
) {
    val theme = rememberThemeState(kv)
    val appContext = LocalContext.current
    // 天气主题运行时：读取本地开关/手动主题/天气缓存，并排程 30 分钟后台刷新
    LaunchedEffect(Unit) { WeatherThemeRuntime.load(appContext) }

    StickyKeeTheme(config = theme.config) {
        var route by remember { mutableStateOf(Dest.ServerConfig.route) }
        var config by remember { mutableStateOf(ServerConfig()) }
        var session by remember { mutableStateOf<UserSession?>(null) }
        var loading by remember { mutableStateOf(true) }

        val scope = rememberCoroutineScope()

        LaunchedEffect(repo) {
            // TLS 策略要在第一个请求之前恢复：自签 https 实例若丢了这个开关，
            // 冷启动后所有请求都会以 SSLHandshakeException 收场
            NetTls.restore(runCatching { kv.getString(NetTls.KEY_INSECURE_TLS) }.getOrNull())
            val rawConfig = repo.loadConfig()
            // 规范化地址（缺协议补 http://）：与 LoginScreen 加载时的自愈逻辑一致，
            // 避免冷启动跳过登录页时，历史地址簿里无协议的 URL 被 Ktor 当作相对路径
            // 落到 localhost:80，导致全部请求失败、仪表盘显示为空
            val normalized = rawConfig.copy(
                addresses = rawConfig.addresses.map { it.copy(url = it.url.normalizedServerUrl()) },
            )
            config = normalized
            if (normalized != rawConfig) repo.saveConfig(normalized)
            session = runCatching { repo.loadSession() }.getOrNull()
            route = when {
                // 有登录态但没有可用地址（地址簿为空或 active 指向缺失）：回退登录/选实例页，
                // 避免进外壳后 baseUrl 为空 → Ktor 落到 localhost:80 → 全部请求失败
                session == null || config.activeAddr() == null -> Dest.Login.route
                else -> Dest.Shell.route
            }
            loading = false
        }

        // 窗口尺寸只在根部分档一次，登录页/外壳/弹层共用同一份横竖屏判断
        ProvideWindowLayout {
        Box(modifier = modifier.fillMaxSize().appBackground(LocalPalette.current)) {
            // 状态栏图标明暗跟随当前背景亮度（深色动态壁纸上用白色图标）
            cn.stickykee.nativeapp.ui.theme.SystemBarsForCurrentTheme(LocalPalette.current)
            if (loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                when (route) {
                    Dest.ServerConfig.route -> ServerConfigScreen(
                        onConfigSaved = { cfg ->
                            config = cfg
                            route = Dest.Login.route
                        },
                        repo = repo,
                    )

                    Dest.Login.route -> LoginScreen(
                        repo = repo,
                        kv = kv,
                        vault = vault,
                        apiFor = { root -> AuthApi(ApiClient(root)) },
                        onLoginSuccess = { user, root ->
                            session = user
                            scope.launch {
                                // 登录页新增/切换实例只写进仓库，内存 config 还停留在启动时（首次安装为空），
                                // 必须重读最新地址簿并设为 active，否则外壳 baseUrl 为空 → 请求打到 localhost:80
                                val latest = repo.loadConfig()
                                val addr = latest.addresses.firstOrNull { it.url == root }
                                    ?: latest.activeAddr()
                                val resolved = if (addr != null) {
                                    latest.copy(activeId = addr.id, lastConnectedId = addr.id)
                                } else {
                                    latest
                                }
                                if (resolved != latest) repo.saveConfig(resolved)
                                repo.saveSession(user)
                                config = resolved
                                route = Dest.Shell.route
                            }
                        },
                    )

                    Dest.Shell.route -> ShellScreen(
                        repo = repo,
                        store = store,
                        config = config,
                        session = session!!,
                        theme = theme,
                        kv = kv,
                        onLogout = {
                            scope.launch { repo.clearSession() }
                            session = null
                            route = Dest.Login.route
                        },
                        onChangeServer = { route = Dest.ServerConfig.route },
                        onSessionRefresh = { user ->
                            // 修改密码后服务端重发会话：刷新全局登录态并持久化新 token
                            session = user
                            scope.launch { repo.saveSession(user) }
                        },
                    )
                }
            }
        }
        }
    }
}
