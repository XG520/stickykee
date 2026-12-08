package cn.stickykee.nativeapp.ui.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import cn.stickykee.nativeapp.common.model.ServerConfig
import cn.stickykee.nativeapp.common.model.UserSession
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.common.server.ServerConfigRepository
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import cn.stickykee.nativeapp.common.storage.SessionVault
import cn.stickykee.nativeapp.ui.login.LoginScreen
import cn.stickykee.nativeapp.ui.server.ServerConfigScreen
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.StickyKeeTheme
import cn.stickykee.nativeapp.ui.theme.appBackground
import cn.stickykee.nativeapp.ui.theme.rememberThemeState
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
import kotlinx.coroutines.launch

/**
 * 路由分发：无第三方导航库，route 字符串 + when 分发（原生客户端保持简单）。
 * 主题在导航根注入，登录页与主外壳共用同一份主题状态与对角渐变背景。
 */
@Composable
fun NavGraph(
    repo: ServerConfigRepository,
    store: EntityStateStore,
    vault: SessionVault,
    kv: KeyValueStore,
    modifier: Modifier = Modifier,
) {
    val theme = rememberThemeState(kv)

    StickyKeeTheme(config = theme.config) {
        var route by remember { mutableStateOf(Dest.ServerConfig.route) }
        var config by remember { mutableStateOf(ServerConfig()) }
        var session by remember { mutableStateOf<UserSession?>(null) }
        var loading by remember { mutableStateOf(true) }

        val scope = rememberCoroutineScope()

        LaunchedEffect(repo) {
            config = repo.loadConfig()
            val token = vault.getToken()
            val saved = runCatching { repo.loadSession() }.getOrNull()
            session = if (token.isNotEmpty() && saved != null) saved else null
            route = when {
                config.addresses.isEmpty() -> Dest.ServerConfig.route
                session == null -> Dest.Login.route
                else -> Dest.Shell.route
            }
            loading = false
        }

        Box(modifier = modifier.fillMaxSize().appBackground(LocalPalette.current)) {
            if (loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                when (route) {
                    Dest.ServerConfig.route -> ServerConfigScreen(
                        repo = repo,
                        onDone = { cfg ->
                            config = cfg
                            route = Dest.Login.route
                        },
                    )

                    Dest.Login.route -> LoginScreen(
                        repo = repo,
                        config = config,
                        vault = vault,
                        onLoggedIn = { user ->
                            session = user
                            route = Dest.Shell.route
                        },
                        onBack = { route = Dest.ServerConfig.route },
                    )

                    Dest.Shell.route -> ShellScreen(
                        repo = repo,
                        store = store,
                        config = config,
                        session = session!!,
                        theme = theme,
                        onLogout = {
                            scope.launch { vault.clear() }
                            session = null
                            route = Dest.Login.route
                        },
                        onChangeServer = { route = Dest.ServerConfig.route },
                    )
                }
            }
        }
    }
}
