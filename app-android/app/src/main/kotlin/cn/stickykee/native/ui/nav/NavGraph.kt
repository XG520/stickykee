package cn.stickykee.native.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import cn.stickykee.native.common.api.ApiClient
import cn.stickykee.native.common.api.AuthApi
import cn.stickykee.native.common.api.EntityApi
import cn.stickykee.native.common.model.ServerConfig
import cn.stickykee.native.common.model.UserSession
import cn.stickykee.native.common.realtime.EntityStateStore
import cn.stickykee.native.common.server.ServerConfigRepository
import cn.stickykee.native.ui.device.DevicesScreen
import cn.stickykee.native.ui.login.LoginScreen
import cn.stickykee.native.ui.server.ServerConfigScreen

/**
 * 根导航：根据当前状态在三个页面间切换。
 * S1 不引入 Navigation Compose 库，用简单状态驱动（后续页面多了再换 NavHost）。
 */
@Composable
fun NavGraph(
    repo: ServerConfigRepository,
    store: EntityStateStore,
    modifier: Modifier = Modifier,
) {
    // 状态机：SERVER_CONFIG → LOGIN → DEVICES
    var route by remember { mutableStateOf(Dest.ServerConfig.route) }
    var config by remember { mutableStateOf<ServerConfig?>(null) }
    var session by remember { mutableStateOf<UserSession?>(null) }

    when (route) {
        Dest.ServerConfig.route -> ServerConfigScreen(
            repo = repo,
            onConfigSaved = { cfg ->
                config = cfg
                route = Dest.Login.route
            },
        )

        Dest.Login.route -> {
            val baseUrl = config?.activeAddr()?.url ?: ""
            val apiClient = remember(baseUrl) { ApiClient(baseUrl = baseUrl) }
            val authApi = remember(apiClient) { AuthApi(apiClient) }
            LoginScreen(
                authApi = authApi,
                onLoginSuccess = { s ->
                    session = s
                    apiClient.configureAuth(s.token)
                    route = Dest.Devices.route
                },
            )
        }

        Dest.Devices.route -> {
            val baseUrl = config?.activeAddr()?.url ?: ""
            val apiClient = remember(baseUrl) { ApiClient(baseUrl = baseUrl) }
            session?.let { apiClient.configureAuth(it.token) }
            val entityApi = remember(apiClient) { EntityApi(apiClient, instanceId = 1L) }
            DevicesScreen(entityApi = entityApi, store = store)
        }
    }
}
