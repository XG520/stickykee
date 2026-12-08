package cn.stickykee.nativeapp.ui.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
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
import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.api.ApiException
import cn.stickykee.nativeapp.common.api.AuthApi
import cn.stickykee.nativeapp.common.model.ServerConfig
import cn.stickykee.nativeapp.common.model.UserSession
import cn.stickykee.nativeapp.common.model.activeAddr
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.common.server.ServerConfigRepository
import cn.stickykee.nativeapp.service.FinanceAutoPrefs
import cn.stickykee.nativeapp.service.FinanceAutoUploader
import cn.stickykee.nativeapp.service.WsForegroundService
import cn.stickykee.nativeapp.security.CredentialVault
import cn.stickykee.nativeapp.ui.login.LoginScreen
import cn.stickykee.nativeapp.ui.server.ServerConfigScreen
import kotlinx.coroutines.launch

/**
 * 根导航（对齐 Web 端 LifeLayout 的全局外壳）：
 * 启动 → 读配置/登录态 → 服务器配置 / 登录 / 已登录外壳。
 *
 * 登录成功后校正记账权限（/auth/me），并启动 WS 前台保活服务。
 */
@Composable
fun NavGraph(
    repo: ServerConfigRepository,
    store: EntityStateStore,
    vault: CredentialVault,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var route by remember { mutableStateOf<String?>(null) } // null = 启动加载中
    var config by remember { mutableStateOf<ServerConfig?>(null) }
    var session by remember { mutableStateOf<UserSession?>(null) }

    LaunchedEffect(Unit) {
        val cfg = repo.loadConfig()
        val sess = repo.loadSession()
        config = cfg
        session = sess
        route = when {
            // 登录页含实例管理（单页），空地址簿也直接进登录页
            sess == null -> Dest.Login.route
            else -> {
                val addr = cfg.activeAddr()
                if (addr == null) {
                    Dest.Login.route
                } else {
                    FinanceAutoPrefs.configure(context, addr.url, sess.token)
                    WsForegroundService.start(context)
                    Dest.Shell.route
                }
            }
        }
    }

    when (route) {
        null -> Box(modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }

        Dest.ServerConfig.route -> ServerConfigScreen(
            repo = repo,
            onConfigSaved = { cfg ->
                config = cfg
                session = null
                route = Dest.Login.route
            },
        )

        Dest.Login.route -> {
            val apiFor: (String) -> AuthApi = { base -> AuthApi(ApiClient(base)) }

            LoginScreen(
                repo = repo,
                vault = vault,
                apiFor = apiFor,
                onLoginSuccess = { raw, baseUrl ->
                    scope.launch {
                        // AuthApi 的 ApiClient 是私有的，token 必须在构造前配好
                        val client = ApiClient(baseUrl)
                        client.configureAuth(raw.token)
                        val api = AuthApi(client)
                        // 登录响应可能不带记账权限字段，用 /auth/me 做权威校正（历史教训）
                        val me = runCatching { api.me() }.getOrNull()
                        val merged = raw.copy(
                            isAdmin = me?.isAdmin ?: raw.isAdmin,
                            financeView = me?.financeView ?: raw.financeView,
                            financeOperate = me?.financeOperate ?: raw.financeOperate,
                            avatar = me?.avatar ?: raw.avatar,
                            avatarEntities = me?.avatarEntities ?: raw.avatarEntities,
                        )
                        repo.saveSession(merged)
                        // 登录页内可能已切换/新增实例，刷新地址簿
                        config = repo.loadConfig()
                        FinanceAutoPrefs.configure(context, baseUrl, merged.token)
                        WsForegroundService.start(context)
                        session = merged
                        route = Dest.Shell.route
                    }
                },
            )
        }

        Dest.Shell.route -> {
            val cfg = config
            val sess = session
            if (cfg != null && sess != null) {
                ShellScreen(
                    repo = repo,
                    store = store,
                    config = cfg,
                    session = sess,
                    onChangeServer = {
                        scope.launch {
                            repo.clearSession()
                            session = null
                            route = Dest.ServerConfig.route
                        }
                    },
                    onLogout = {
                        scope.launch {
                            val baseUrl = cfg.activeAddr()?.url
                            if (baseUrl != null) {
                                runCatching {
                                    AuthApi(ApiClient(baseUrl).also { it.configureAuth(sess.token) }).logout()
                                }
                            }
                            repo.clearSession()
                            store.clear()
                            FinanceAutoPrefs.reset(context)
                            FinanceAutoUploader.clear(context)
                            WsForegroundService.stop(context)
                            session = null
                            route = Dest.Login.route
                        }
                    },
                )
            }
        }
    }
}
