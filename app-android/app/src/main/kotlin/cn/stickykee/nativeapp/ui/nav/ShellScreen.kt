package cn.stickykee.nativeapp.ui.nav

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import cn.stickykee.nativeapp.common.api.ApiException
import cn.stickykee.nativeapp.common.api.CardApi
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.api.LauncherApi
import cn.stickykee.nativeapp.common.api.ImApi
import cn.stickykee.nativeapp.common.api.InstanceApi
import cn.stickykee.nativeapp.common.api.InstanceInfo
import cn.stickykee.nativeapp.common.api.InventoryApi
import cn.stickykee.nativeapp.common.api.RecurringApi
import cn.stickykee.nativeapp.common.api.SceneApi
import cn.stickykee.nativeapp.common.api.TrackApi
import cn.stickykee.nativeapp.common.model.CardLayout
import cn.stickykee.nativeapp.common.model.NativeCard
import cn.stickykee.nativeapp.common.model.ServerConfig
import cn.stickykee.nativeapp.common.model.UserSession
import cn.stickykee.nativeapp.common.model.activeAddr
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.common.realtime.WsClient
import cn.stickykee.nativeapp.common.realtime.WsStatus
import cn.stickykee.nativeapp.common.server.ServerConfigRepository
import cn.stickykee.nativeapp.service.NotificationService
import cn.stickykee.nativeapp.ui.device.DevicesScreen
import cn.stickykee.nativeapp.ui.card.CardLayoutStore
import cn.stickykee.nativeapp.ui.cardeditor.CardEditorScreen
import cn.stickykee.nativeapp.ui.finance.AccountsScreen
import cn.stickykee.nativeapp.ui.finance.AddTransactionScreen
import cn.stickykee.nativeapp.ui.finance.AutoFinanceScreen
import cn.stickykee.nativeapp.ui.finance.BudgetScreen
import cn.stickykee.nativeapp.ui.finance.CategoriesScreen
import cn.stickykee.nativeapp.ui.finance.FinanceHomeScreen
import cn.stickykee.nativeapp.ui.finance.RecurringScreen
import cn.stickykee.nativeapp.ui.finance.ReportsScreen
import cn.stickykee.nativeapp.ui.finance.TransactionsScreen
import cn.stickykee.nativeapp.ui.launcher.LauncherLayoutStore
import cn.stickykee.nativeapp.ui.launcher.LauncherScreen
import cn.stickykee.nativeapp.ui.im.ChatScreen
import cn.stickykee.nativeapp.ui.im.ConversationsScreen
import cn.stickykee.nativeapp.ui.life.LifeHomeScreen
import cn.stickykee.nativeapp.ui.map.MapScreen
import cn.stickykee.nativeapp.ui.settings.SettingsScreen
import cn.stickykee.nativeapp.ui.shopping.ShoppingScreen
import cn.stickykee.nativeapp.ui.stock.StockScreen
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.ThemeState
import cn.stickykee.nativeapp.ui.theme.appBackground
import cn.stickykee.nativeapp.ui.web.WebEditorHost
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import cn.stickykee.nativeapp.call.CallManager
import cn.stickykee.nativeapp.common.api.CallApi
import cn.stickykee.nativeapp.ui.im.CallOverlay

/**
 * 已登录主外壳：底部 6 Tab（首页/空间/设备·场景/消息/生活/设置）+ 详情页栈。
 * 依赖装配全部集中在这里，子页面只接收具体 API/状态。
 */
@Composable
fun ShellScreen(
    repo: ServerConfigRepository,
    store: EntityStateStore,
    config: ServerConfig,
    session: UserSession,
    theme: ThemeState,
    kv: KeyValueStore,
    onLogout: () -> Unit,
    onChangeServer: () -> Unit,
) {
    val context = LocalContext.current
    val baseUrl = config.activeAddr()?.url.orEmpty()

    val apiClient = remember(baseUrl) {
        ApiClient(baseUrl).also { it.configureAuth(session.token) }
    }
    val instanceApi = remember(apiClient) { InstanceApi(apiClient) }
    val financeApi = remember(apiClient) { FinanceApi(apiClient) }
    val recurringApi = remember(apiClient) { RecurringApi(apiClient) }
    val inventoryApi = remember(apiClient) { InventoryApi(apiClient) }
    val imApi = remember(apiClient) { ImApi(apiClient) }

    var instances by remember { mutableStateOf<List<InstanceInfo>>(emptyList()) }
    var instanceId by remember { mutableLongStateOf(0L) }
    var loadingInstance by remember { mutableStateOf(true) }

    LaunchedEffect(apiClient) {
        runCatching { instanceApi.list() }
            .onSuccess {
                instances = it
                instanceId = it.firstOrNull { i -> i.active }?.id ?: it.firstOrNull()?.id ?: 0L
            }
        if (instanceId == 0L) instanceId = 1L
        loadingInstance = false
    }

    val entityApi = remember(apiClient, instanceId) { EntityApi(apiClient, instanceId) }
    val sceneApi = remember(apiClient, instanceId) { SceneApi(apiClient, instanceId) }
    val trackApi = remember(apiClient, instanceId) { TrackApi(apiClient, instanceId) }

    val wsClient = remember { WsClient(store) }
    val wsStatus by wsClient.status.collectAsState()
    val scope = rememberCoroutineScope()

    val deviceId = remember {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "native"
    }

    // 桌面布局走通用 /prefs，账号级共享键（同账号跨设备共用，换手机不丢失）
    val launcherApi = remember(apiClient) { LauncherApi(apiClient) }
    // 原生卡片布局（账号级共享键，走通用 /prefs）
    val cardApi = remember(apiClient) { CardApi(apiClient) }
    val cardLayout = remember(cardApi, kv) { CardLayoutStore(cardApi, kv) }
    val launcherLayout = remember(launcherApi, kv) { LauncherLayoutStore(launcherApi, kv) }

    // ---- 语音通话：装配 CallApi + 绑定 CallManager 生命周期 ----
    val callApi = remember(apiClient) { CallApi(apiClient) }
    DisposableEffect(wsClient, callApi, session, deviceId) {
        CallManager.attach(context, wsClient, callApi, session.username, deviceId, scope)
        onDispose { CallManager.detach() }
    }

    // 麦克风权限：通话前请求，授权后执行挂起的通话动作（拨打/接听）
    var pendingCallAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) pendingCallAction?.invoke()
        pendingCallAction = null
    }
    fun withMicPermission(action: () -> Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            action()
        } else {
            pendingCallAction = action
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // WS 连接 + 10s 无快照 REST 兜底（设计文档 §4）
    LaunchedEffect(instanceId, baseUrl) {
        if (instanceId == 0L) return@LaunchedEffect
        store.clear()
        wsClient.connect(
            apiClient.wsUrl(
                "ws",
                mapOf(
                    "instance" to instanceId.toString(),
                    "token" to session.token,
                    "device" to deviceId,
                ),
            ),
        )
        delay(10_000)
        if (!store.hasSnapshot()) {
            runCatching { entityApi.listEntities() }
                .onSuccess { store.applyReplace(it) }
                .onFailure { if (it is ApiException.Unauthorized) onLogout() }
        }
    }

    // IM 推送：WS 帧只告知「有新消息」，拉会话（自动解密）后弹通知
    LaunchedEffect(wsClient, imApi) {
        wsClient.events.collect { type ->
            if (type != "im") return@collect
            runCatching { imApi.conversations() }
                .onSuccess { list ->
                    val latest = list.filter { it.unread > 0 }
                        .maxByOrNull { it.last.createdAt } ?: return@onSuccess
                    val preview = when (latest.last.type) {
                        "text" -> latest.last.content
                        "image" -> "[图片]"
                        "audio" -> "[语音]"
                        "device" -> "[设备]"
                        "share" -> "[共享卡片]"
                        else -> ""
                    }
                    NotificationService.showMessage(context, latest.user, preview)
                }
        }
    }

    // seq 跳号（丢帧）/ 服务端标记 stale：立即 REST 权威全量纠偏，避免增量流长期错位
    LaunchedEffect(wsClient, entityApi) {
        wsClient.resync.collect {
            runCatching { entityApi.listEntities() }
                .onSuccess { store.applyReplace(it) }
                .onFailure { if (it is ApiException.Unauthorized) onLogout() }
        }
    }

    // 布局热刷新：prefs 帧按受影响键前缀过滤（账号级共享键），本端受影响才重载；
    // 本端保存后窗口内跳过量回显，避免拖拽/编辑中被自触发请求打断
    LaunchedEffect(wsClient, cardLayout, launcherLayout) {
        wsClient.prefsKeys.collect { keys ->
            if (keys.any { it.startsWith("launcher_apk") } && !launcherLayout.recentSelfSave()) {
                launcherLayout.reload()
            }
            if (keys.any { (it.startsWith("dashboard_apk") && !it.startsWith("dashboard_apk_cols")) || it == "dashboard" } && !cardLayout.recentSelfSave()) {
                cardLayout.reload()
            }
        }
    }

    // 回到前台：无条件 REST 全量兜底（教训：后台冻结后 WS 半开无法自愈）
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, entityApi) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    runCatching { entityApi.listEntities() }
                        .onSuccess { store.applyReplace(it) }
                        .onFailure { if (it is ApiException.Unauthorized) onLogout() }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            wsClient.stop()
        }
    }

    var tab by remember { mutableStateOf(Tab.Home) }
    val stack = remember { mutableStateListOf<Detail>() }
    val snackbar = remember { SnackbarHostState() }

    fun push(detail: Detail) = stack.add(detail)
    fun pop() {
        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
    }

    BackHandler(enabled = stack.isNotEmpty()) { pop() }

    // 首次进入时加载布局（主页与编辑器共用同一份状态，避免重复请求）
    // 先读本地缓存立刻渲染，再后台同步服务端；已有缓存则不闪 spinner
    LaunchedEffect(cardLayout, launcherLayout, stack.size) {
        if (cardLayout.layout == null) {
            cardLayout.loadFromCache()
            cardLayout.reload()
        }
        if (launcherLayout.layout == null) {
            launcherLayout.loadFromCache()
            launcherLayout.reload()
        }
    }

    val canViewFinance = session.isAdmin || session.financeView == true
    val canOperateFinance = session.isAdmin || session.financeOperate == true

    fun cardOf(layout: CardLayout?, pageId: String, cardId: String): NativeCard {
        val page = layout?.pages?.firstOrNull { it.id == pageId } ?: layout?.pages?.firstOrNull()
        return page?.cards?.firstOrNull { it.id == cardId } ?: NativeCard()
    }

    fun persistCard(pageId: String, card: NativeCard) {
        // 新建卡片时 id 为空：在这里补一个稳定 id，后续保存走替换分支
        val target = card.copy(id = card.id.ifBlank { "c" + System.currentTimeMillis().toString(36) })
        scope.launch {
            cardLayout.saveCard(pageId, target)?.let { snackbar.showSnackbar("卡片保存失败：$it") }
        }
    }

    Box(Modifier.fillMaxSize().appBackground(LocalPalette.current)) {
        when (val detail = stack.lastOrNull()) {
        null -> Scaffold(
            containerColor = Color.Transparent,
            bottomBar = {
                GlassBottomBar(current = tab, onSelect = { tab = it })
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when {
                    loadingInstance -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }

                    else -> when (tab) {
                        Tab.Home -> LauncherScreen(
                            launcher = launcherLayout,
                            cardLayout = cardLayout,
                            entityApi = entityApi,
                            store = store,
                            theme = theme.config,
                            snackbar = snackbar,
                            onEditCard = { pageId, cardId ->
                                push(Detail.CardEditor(pageId, cardId))
                            },
                        )

                        Tab.Space -> MapScreen(onBack = {}, entityStore = store, trackApi = trackApi)

                        Tab.Devices -> DevicesScreen(
                            entityApi = entityApi,
                            sceneApi = sceneApi,
                            store = store,
                        )

                        Tab.Messages -> ConversationsScreen(
                            api = imApi,
                            onOpenChat = { push(Detail.Chat(it)) },
                            onBack = {},
                        )

                        Tab.Life -> LifeHomeScreen(
                            financeVisible = canViewFinance,
                            onFinanceClick = { push(Detail.FinanceHome) },
                            onStockClick = { push(Detail.Stock) },
                            onShoppingClick = { push(Detail.Shopping) },
                            onMapClick = { tab = Tab.Space },
                            onHomeCanvasClick = { tab = Tab.Home },
                            onFloorplanClick = { push(Detail.Floorplan) },
                            onAutomationClick = { push(Detail.AutomationEditor) },
                            onSettingsClick = { tab = Tab.Settings },
                        )

                        Tab.Settings -> SettingsScreen(
                            session = session,
                            serverUrl = baseUrl,
                            instances = instances,
                            activeInstanceId = instanceId,
                            wsStatus = wsStatus,
                            theme = theme,
                            onSwitchInstance = { id ->
                                scope.launch {
                                    runCatching { instanceApi.switch(id) }
                                        .onSuccess {
                                            instanceId = id
                                            tab = Tab.Devices
                                        }
                                        .onFailure { snackbar.showSnackbar("切换失败：${it.message}") }
                                }
                            },
                            onChangeServer = onChangeServer,
                            onLogout = onLogout,
                        )
                    }
                }
            }
        }

        else -> when (detail) {
            Detail.FinanceHome -> FinanceHomeScreen(
                canOperate = canOperateFinance,
                onTransactions = { push(Detail.Transactions) },
                onAdd = { push(Detail.AddTransaction) },
                onReports = { push(Detail.FinanceReports) },
                onBudget = { push(Detail.FinanceBudget) },
                onAccounts = { push(Detail.FinanceAccounts) },
                onCategories = { push(Detail.FinanceCategories) },
                onRecurring = { push(Detail.FinanceRecurring) },
                onAuto = { push(Detail.FinanceAuto) },
                onBack = ::pop,
            )

            Detail.Transactions -> TransactionsScreen(
                api = financeApi,
                onAddClick = { push(Detail.AddTransaction) },
                onBack = ::pop,
            )

            Detail.AddTransaction -> AddTransactionScreen(
                api = financeApi,
                onSaved = ::pop,
            )

            Detail.FinanceReports -> ReportsScreen(api = financeApi, onBack = ::pop)
            Detail.FinanceBudget -> BudgetScreen(api = financeApi, onBack = ::pop)
            Detail.FinanceAccounts -> AccountsScreen(api = financeApi, onBack = ::pop)
            Detail.FinanceCategories -> CategoriesScreen(api = financeApi, onBack = ::pop)
            Detail.FinanceRecurring -> RecurringScreen(
                recurringApi = recurringApi,
                financeApi = financeApi,
                onBack = ::pop,
            )

            Detail.FinanceAuto -> AutoFinanceScreen(onBack = ::pop)

            Detail.Stock -> StockScreen(api = inventoryApi, onBack = ::pop)
            Detail.Shopping -> ShoppingScreen(api = inventoryApi, onBack = ::pop)

            Detail.Floorplan -> WebEditorHost(
                url = "$baseUrl/apk/floorplan",
                token = session.token,
                serverUrl = baseUrl,
                onBack = ::pop,
            )

            Detail.AutomationEditor -> WebEditorHost(
                url = "$baseUrl/apk/devices",
                token = session.token,
                serverUrl = baseUrl,
                onBack = ::pop,
            )

            is Detail.CardEditor -> CardEditorScreen(
                cardApi = cardApi,
                entityApi = entityApi,
                store = store,
                card = cardOf(cardLayout.layout, detail.pageId, detail.cardId),
                onSave = { card -> persistCard(detail.pageId, card) },
                onBack = ::pop,
            )

            is Detail.Chat -> ChatScreen(
                api = imApi,
                currentUser = session.username,
                otherUser = detail.user,
                onBack = ::pop,
                onStartCall = { user -> withMicPermission { CallManager.startCall(user, user) } },
            )
        } // 关闭内层 when (detail)
        } // 关闭外层 when (stack.lastOrNull())
        CallOverlay(
            onAccept = { withMicPermission { CallManager.accept() } },
            onReject = { CallManager.reject() },
            onHangup = { CallManager.hangup() },
        )
    }
}

