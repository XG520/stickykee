package cn.stickykee.nativeapp.ui.nav

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import cn.stickykee.nativeapp.band.MiBandRuntime
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import cn.stickykee.nativeapp.common.api.ApiException
import cn.stickykee.nativeapp.common.api.CalendarApi
import cn.stickykee.nativeapp.common.api.CardApi
import cn.stickykee.nativeapp.common.api.DeviceApi
import cn.stickykee.nativeapp.common.api.SensorApi
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.api.LauncherApi
import cn.stickykee.nativeapp.common.api.MarketApi
import cn.stickykee.nativeapp.common.api.MessageGate
import cn.stickykee.nativeapp.common.event.EventBus
import cn.stickykee.nativeapp.common.event.SyncFailed
import cn.stickykee.nativeapp.common.event.SyncRequested
import cn.stickykee.nativeapp.common.sync.PrefsSyncTarget
import cn.stickykee.nativeapp.common.sync.SyncService
import cn.stickykee.nativeapp.common.api.ImApi
import cn.stickykee.nativeapp.common.api.InstanceApi
import cn.stickykee.nativeapp.common.api.InstanceInfo
import cn.stickykee.nativeapp.common.api.InventoryApi
import cn.stickykee.nativeapp.common.api.RecurringApi
import cn.stickykee.nativeapp.common.api.PrefsApi
import cn.stickykee.nativeapp.common.api.PluginApi
import cn.stickykee.nativeapp.common.api.SceneApi
import cn.stickykee.nativeapp.common.api.TrackApi
import cn.stickykee.nativeapp.common.model.ServerConfig
import cn.stickykee.nativeapp.common.model.UserSession
import cn.stickykee.nativeapp.common.model.activeAddr
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.common.realtime.WsClient
import cn.stickykee.nativeapp.common.server.ServerConfigRepository
import cn.stickykee.nativeapp.service.AssistantPrefs
import cn.stickykee.nativeapp.service.AvatarRepository
import cn.stickykee.nativeapp.service.DeviceSensorReporter
import cn.stickykee.nativeapp.service.GpsTracker
import cn.stickykee.nativeapp.service.KeepAlive
import cn.stickykee.nativeapp.service.NativePrefs
import cn.stickykee.nativeapp.service.NotificationService
import cn.stickykee.nativeapp.service.SensorContextStore
import cn.stickykee.nativeapp.service.SensorHeartbeatService
import cn.stickykee.nativeapp.service.UpdateChecker
import android.util.Log
import cn.stickykee.nativeapp.ui.components.AppSnackbarHost
import cn.stickykee.nativeapp.ui.device.DevicesScreen
import cn.stickykee.nativeapp.ui.floorplan.FloorplanScreen
import cn.stickykee.nativeapp.ui.card.CardLayoutStore
import cn.stickykee.nativeapp.ui.finance.AccountsScreen
import cn.stickykee.nativeapp.ui.finance.AddTransactionScreen
import cn.stickykee.nativeapp.ui.finance.AutoFinanceScreen
import cn.stickykee.nativeapp.ui.finance.BudgetScreen
import cn.stickykee.nativeapp.ui.finance.CalcScreen
import cn.stickykee.nativeapp.ui.finance.CategoriesScreen
import cn.stickykee.nativeapp.ui.finance.ChartsScreen
import cn.stickykee.nativeapp.ui.finance.FinanceShellScreen
import cn.stickykee.nativeapp.ui.finance.MeScreen
import cn.stickykee.nativeapp.ui.finance.PlanScreen
import cn.stickykee.nativeapp.ui.finance.RecurringScreen
import cn.stickykee.nativeapp.ui.finance.ReportsScreen
import cn.stickykee.nativeapp.ui.finance.TransactionsScreen
import cn.stickykee.nativeapp.ui.launcher.LauncherLayoutStore
import cn.stickykee.nativeapp.ui.launcher.LauncherScreen
import cn.stickykee.nativeapp.ui.im.ChatScreen
import cn.stickykee.nativeapp.ui.im.ConversationsScreen
import cn.stickykee.nativeapp.ui.life.LifeHomeScreen
import cn.stickykee.nativeapp.ui.map.MapScreen
import cn.stickykee.nativeapp.ui.map.MapViewHolder
import cn.stickykee.nativeapp.ui.map.TrackReplayScreen
import cn.stickykee.nativeapp.ui.mining.DataMiningRuntime
import cn.stickykee.nativeapp.ui.mining.DataMiningScreen
import cn.stickykee.nativeapp.ui.mining.GoldWatchDetailScreen
import cn.stickykee.nativeapp.ui.mining.WatchPane
import cn.stickykee.nativeapp.ui.notification.NotificationsScreen
import cn.stickykee.nativeapp.ui.creator.CreatorCenterScreen
import cn.stickykee.nativeapp.ui.design.LocalWindowLayout
import cn.stickykee.nativeapp.ui.settings.SettingsScreen
import cn.stickykee.nativeapp.ui.settings.SettingsContext
import cn.stickykee.nativeapp.ui.settings.SettingsSectionScreen
import cn.stickykee.nativeapp.ui.settings.SettingIds
import cn.stickykee.nativeapp.ui.settings.ThemeStoreScreen
import cn.stickykee.nativeapp.ui.settings.PluginCenterScreen
import cn.stickykee.nativeapp.ui.weather.WeatherThemeScreen
import cn.stickykee.nativeapp.ui.band.MiBandManageScreen
import cn.stickykee.nativeapp.ui.band.MiBandScreen
import cn.stickykee.nativeapp.ui.settings.ThemeStudioScreen
import cn.stickykee.nativeapp.ui.schedule.ScheduleScreen
import cn.stickykee.nativeapp.ui.shopping.ShoppingScreen
import cn.stickykee.nativeapp.ui.stock.StockScreen
import cn.stickykee.nativeapp.ui.theme.ThemeState
import cn.stickykee.nativeapp.ui.web.WebEditorHost
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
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
    onSessionRefresh: (UserSession) -> Unit = {},
) {
    val context = LocalContext.current
    val baseUrl = config.activeAddr()?.url.orEmpty()

    // 地图 MapView 跨详情页保活：退出地图只暂停不销毁，再次进入复用已加载瓦片与镜头
    val mapHolder = remember { MapViewHolder(context) }
    DisposableEffect(mapHolder) {
        onDispose { mapHolder.destroy() }
    }

    val apiClient = remember(baseUrl) {
        ApiClient(baseUrl).also { it.configureAuth(session.token) }
    }
    // 修改密码后服务端重发会话：新 token 立即注入同一 apiClient，避免重建打断进行中的请求
    LaunchedEffect(apiClient, session.token) { apiClient.configureAuth(session.token) }
    // 凭证落到本机 prefs：后台提醒 / 更新检查没有登录态，只能照这里存的地址与 token 拉数据
    LaunchedEffect(baseUrl, session.token) {
        if (baseUrl.isNotBlank() && session.token.isNotBlank()) {
            runCatching { cn.stickykee.nativeapp.service.NativePrefs.configure(context, baseUrl, session.token) }
            // 登录态就绪后检查新版本：发现更新会在主壳弹出更新弹窗（同一版本可「稍后」关闭）
            UpdateChecker.checkAsync(context)
        }
    }
    // 主题商店在线能力：登录态就绪后注入 ThemeApi，未登录/离线自动降级为内置 + 本地缓存
    LaunchedEffect(apiClient) { theme.attachApi(cn.stickykee.nativeapp.common.api.ThemeApi(apiClient)) }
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
        AvatarRepository.setInstanceId(instanceId)
        loadingInstance = false
    }

    val entityApi = remember(apiClient, instanceId) { EntityApi(apiClient, instanceId) }
    LaunchedEffect(entityApi) { DataMiningRuntime.attach(entityApi) }
    val sceneApi = remember(apiClient, instanceId) { SceneApi(apiClient, instanceId) }
    val trackApi = remember(apiClient, instanceId) { TrackApi(apiClient, instanceId) }
    val calendarApi = remember(apiClient, instanceId) { CalendarApi(apiClient, instanceId) }
    val prefsApi = remember(apiClient) { PrefsApi(apiClient) }
    val marketApi = remember(apiClient) { MarketApi(apiClient) }
    // 插件中心：安装 / 启停 / 配置 / 动作全部走 /api/v1/plugins/*（安装类接口服务端限管理员）
    val pluginApi = remember(apiClient) { PluginApi(apiClient) }

    val wsClient = remember { WsClient(store) }
    val wsStatus by wsClient.status.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(wsClient) {
        wsClient.status.collect { Log.d("RealtimeWs", "status=$it") }
    }

    // 头像资料 / 助手偏好：登录后拉取一次，服务端广播 reload 时刷新
    LaunchedEffect(apiClient, session.username) {
        AvatarRepository.attach(apiClient)
        AssistantPrefs.attach(apiClient)
        AvatarRepository.load()
        AssistantPrefs.load()
    }
    LaunchedEffect(wsClient) {
        wsClient.events.collect { type ->
            if (type == "reload") {
                AvatarRepository.load()
                AssistantPrefs.load()
            }
        }
    }

    val deviceId = remember {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "native"
    }
    // 原生传感器必须使用独立 device_id：web 套壳的 deviceUid() 也是 ANDROID_ID，
    // 若共用，服务端 devices / mobile_app_reg / sensor_config 会命中套壳记录并复用其
    // webhook，导致原生上报只更新套壳设备状态、HA 里看不到原生设备与中文传感器实体，
    // 设置页开关也会改到套壳那份配置。加 "-native" 后缀彻底隔离三者。
    val sensorDeviceId = remember(deviceId) { "$deviceId-native" }

    // 后台实时服务会话上下文：WS 保活、消息超级岛通知、来电全屏/悬浮唤醒都依赖这份持久化登录态；
    // 与前端页面生命周期解耦（退后台/锁屏/划掉 Activity 后仍可收到消息与来电信令）。
    LaunchedEffect(instanceId, baseUrl, session.token, session.username, deviceId) {
        if (instanceId <= 0L || baseUrl.isBlank() || session.token.isBlank()) return@LaunchedEffect
        runCatching {
            cn.stickykee.nativeapp.service.NativePrefs.configure(context, baseUrl, session.token)
            cn.stickykee.nativeapp.service.NativePrefs.setSessionMeta(context, session.username, instanceId, deviceId)
            cn.stickykee.nativeapp.service.WsForegroundService.start(context)
        }
    }

    // 本机传感器采集上报：传感器以服务端 SENSOR_DEFS 的中文名注册为独立 HA 设备实体；
    // 设备名取设置中的别名（优先传感器设备自身别名，其次本机设备别名）。
    val sensorApi = remember(apiClient) { SensorApi(apiClient) }
    val deviceApi = remember(apiClient) { DeviceApi(apiClient) }
    val sensorReporter = remember(context, apiClient, instanceId, sensorDeviceId) {
        DeviceSensorReporter(context, sensorApi, instanceId, sensorDeviceId)
    }
    suspend fun sensorContext(): Triple<Set<String>, String, Int> {
        val cfg = runCatching { sensorApi.loadAll()[sensorDeviceId].orEmpty() }.getOrNull().orEmpty()
        val enabled = cfg.filter { (k, v) -> k != "_interval" && v == "true" }.keys
        val interval = cfg["_interval"]?.toIntOrNull()?.coerceIn(15, 3600) ?: 60
        val devices = runCatching { deviceApi.list() }.getOrDefault(emptyList())
        // 注册名由客户端自己定义：优先本设备的登记名；首次注册时若只有套壳（web）设备的别名，
        // 追加「-原生」后缀，避免同一部手机在 HA 中出现两个完全同名、无法分辨的设备。
        val own = devices.firstOrNull { it.deviceId == sensorDeviceId }?.name?.takeIf { it.isNotBlank() }
        val webName = devices.firstOrNull { it.deviceId == deviceId }?.name?.takeIf { it.isNotBlank() }
        val name = own ?: webName?.let { "$it-原生" } ?: "原生客户端"
        return Triple(enabled, name, interval)
    }

    /**
     * 传感器上下文落盘：后台心跳服务不依赖前端页面存活，只读这份持久化上下文。
     * device_tracker 推送开关沿用位置类采集——原生设置页没有独立「追踪」开关，
     * 启用 geocoded_location 即视为开启位置追踪。
     */
    suspend fun persistSensorContext(): Triple<Set<String>, String, Int> {
        val (enabled, name, interval) = sensorContext()
        SensorContextStore.save(
            context, baseUrl, session.token, instanceId, sensorDeviceId, name,
            enabled, interval, enabled.contains("geocoded_location"),
        )
        return Triple(enabled, name, interval)
    }

    // 桌面布局走通用 /prefs，账号级共享键（同账号跨设备共用，换手机不丢失）
    val launcherApi = remember(apiClient) { LauncherApi(apiClient) }
    // 原生卡片布局（账号级共享键，走通用 /prefs）
    val cardApi = remember(apiClient) { CardApi(apiClient) }
    // 故障提示去重：同一故障只提示一次（断网时重复操作不会刷屏）
    val gate = remember { MessageGate() }
    // 事件总线是布局状态模块与同步模块的唯一联系，二者互不引用（§7）
    val bus = remember { EventBus() }
    val cardLayout = remember(kv, gate, bus) { CardLayoutStore(kv, gate, bus) }
    val launcherLayout = remember(kv, gate, bus) { LauncherLayoutStore(kv, gate, bus) }

    // 同步服务只面向 SyncTarget 工作（不引用布局状态类型），跑在独立协程作用域 + 非 UI 线程（§4）。
    // 本地布局改动防抖后自动上传；登录/冷启动后按配置自动拉取云端备份。
    val syncTargets = remember(apiClient) {
        listOf(
            PrefsSyncTarget(LauncherLayoutStore.SCOPE, launcherApi.layoutKey, apiClient),
            PrefsSyncTarget(CardLayoutStore.SCOPE, cardApi.layoutKey, apiClient),
        )
    }
    val sync = remember(bus, syncTargets, kv) {
        SyncService(bus, syncTargets, kv, { Log.w("Sync", it) }, { System.currentTimeMillis() })
    }
    DisposableEffect(sync) {
        sync.start()
        onDispose { sync.stop() }
    }
    val syncState by sync.state.collectAsState()
    val syncConfig by sync.config.collectAsState()

    // ---- 语音通话：信令与来电唤醒由后台实时服务统一托管 CallManager ----
    val callApi = remember(apiClient) { CallApi(apiClient) }

    val locationSensorKeys = setOf(
        "location", "geocoded_location", "car_speed", "car_heading", "driving",
        "trip_today", "altitude", "gps_accuracy", "gps_satellites",
    )
    var pendingSensorAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    // 后台定位必须单独申请：只给「仅在使用中」时，锁屏/后台拿不到定位回调，围栏永远不更新
    val backgroundLocationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        pendingSensorAction?.invoke()
        pendingSensorAction = null
    }
    val locPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val needBackground = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            GpsTracker.hasPermission(context) &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        if (needBackground) {
            // 前台定位已授权，继续请求「始终允许」；Android 11+ 会跳转应用设置页
            val launched = runCatching {
                backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }.isSuccess
            if (!launched) {
                pendingSensorAction?.invoke()
                pendingSensorAction = null
            }
        } else {
            pendingSensorAction?.invoke()
            pendingSensorAction = null
        }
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

    fun withLocationPermission(action: suspend () -> Unit) {
        if (GpsTracker.hasPermission(context)) {
            scope.launch { action() }
        } else {
            pendingSensorAction = { scope.launch { action() } }
            locPermissionLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
        }
    }

    // WS 连接 + 10s 无快照 REST 兜底（设计文档 §4）
    // token 也作为 key：改密后服务端重发会话，实时通道必须用新 token 重建。
    LaunchedEffect(instanceId, baseUrl, session.token) {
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

    // IM 推送通知已由 WsForegroundService 的后台 WS 统一处理（避免与前台连接重复弹同一条通知）；
// 此处前端 WS 只负责实体状态/布局热刷新等页面内实时能力。

    // seq 跳号（丢帧）/ 服务端标记 stale：立即 REST 权威全量纠偏，避免增量流长期错位
    LaunchedEffect(wsClient, entityApi) {
        wsClient.resync.collect {
            runCatching { entityApi.listEntities() }
                .onSuccess { store.applyReplace(it) }
                .onFailure { if (it is ApiException.Unauthorized) onLogout() }
        }
    }

    // 布局热刷新：收到 prefs 帧后通过事件总线请求一次下载；本端保存后窗口内跳过自触发回显，避免打断拖拽。
    LaunchedEffect(wsClient, bus, syncConfig) {
        if (!syncConfig.remotePushRefresh) return@LaunchedEffect
        wsClient.prefsKeys.collect { keys ->
            if (keys.any { it.startsWith("launcher_apk") } && !launcherLayout.recentSelfSave()) {
                bus.publish(SyncRequested(LauncherLayoutStore.SCOPE, "download"))
            }
            if (keys.any { (it.startsWith("dashboard_apk") && !it.startsWith("dashboard_apk_cols")) || it == "dashboard" } && !cardLayout.recentSelfSave()) {
                bus.publish(SyncRequested(CardLayoutStore.SCOPE, "download"))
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

    val stack = remember { mutableStateListOf<Detail>() }
    // 记账外壳页签由导航层持有：从「我的」进入二级页返回后，仍停留在「我的」。
    var financeTab by remember { mutableStateOf("ledger") }
    val snackbar = remember { SnackbarHostState() }
    // 设置主页的滚动位置：放在导航层持有，进二级页再返回时停在原处（小米设置同款手感）
    val settingsScroll = rememberScrollState()

    // 网络状态检测：不可达时界面给出引导（常驻提示条，不弹窗刷屏）；联网后自动重试待上传布局。
    val online = rememberNetworkOnline()
    var reconnectNoticeShown by remember { mutableStateOf(false) }
    // 网络断开时不让 WS 继续盲重试；恢复后立即用当前代次重建，避免旧连接回调污染状态。
    LaunchedEffect(online, wsClient) {
        wsClient.onNetworkChange(online)
    }
    LaunchedEffect(online, launcherLayout, cardLayout, syncConfig) {
        if (!online) return@LaunchedEffect
        launcherLayout.markOnline()
        cardLayout.markOnline()
        if (syncConfig.autoUpload && (launcherLayout.pendingSync || cardLayout.pendingSync)) {
            if (launcherLayout.pendingSync) launcherLayout.requestSync("upload")
            if (cardLayout.pendingSync) cardLayout.requestSync("upload")
        } else if (!reconnectNoticeShown && (launcherLayout.pendingSync || cardLayout.pendingSync)) {
            reconnectNoticeShown = true
            snackbar.showSnackbar("网络已恢复：本地改动尚未上传，可在设置 → 布局同步 手动上传")
        }
    }

    // 事件总线分发：同步结果回传布局状态模块（两个模块的唯一联系点，§7）。
    // 失败只更新状态提示，本地已完成的布局改动不回滚（§6）
    LaunchedEffect(bus, launcherLayout, cardLayout, snackbar) {
        bus.events.collect { e ->
            launcherLayout.handle(e)
            cardLayout.handle(e)
            if (e is SyncFailed) {
                launcherLayout.next(e.error)?.let {
                    snackbar.showSnackbar("同步状态异常：$it（本地改动未回滚，可重试）")
                }
            }
        }
    }

    fun push(detail: Detail) {
        // 栈顶已是同一页时不再重复入栈：重复点击 / 回调重入不会把同一页堆进栈，
        // 避免返回手势要退多次才回到真正的上一级（层级错乱 / 跨级观感）。
        if (stack.lastOrNull() == detail) return
        stack.add(detail)
    }

    // 单次返回只退一级：仅移除栈顶一项，绝不连退多级；栈为空时不动作（停留在桌面）。
    fun pop() {
        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
    }

    LaunchedEffect(imApi) {
        MiBandRuntime.setAssistantApi(imApi)
    }

    LaunchedEffect(Unit) {
        MiBandRuntime.setAssistantFallback {
            push(Detail.Chat(cn.stickykee.nativeapp.common.api.AssistantUser))
        }
    }

    // 主页与各设置二级页共享的状态 + 回调，避免参数爆炸；局部函数捕获 ShellScreen 依赖。
    fun buildSettingsCtx(
        onThemeStore: () -> Unit,
        onThemeStudio: () -> Unit,
    ) = SettingsContext(
        session = session,
        serverUrl = baseUrl,
        instances = instances,
        activeInstanceId = instanceId,
        wsStatus = wsStatus,
        networkOnline = online,
        theme = theme,
        syncState = syncState,
        syncConfig = syncConfig,
        apiClient = apiClient,
        deviceId = deviceId,
        sensorDeviceId = sensorDeviceId,
        onSync = { s, direction -> bus.publish(SyncRequested(s, direction)) },
        onSyncConfig = { c -> sync.setConfig(c) },
        onSwitchInstance = { id ->
            scope.launch {
                runCatching { instanceApi.switch(id) }
                    .onSuccess { instanceId = id; stack.clear() }
                    .onFailure { snackbar.showSnackbar("切换失败：${it.message}") }
            }
        },
        onReconnect = { wsClient.reconnect() },
        onReportSensors = { trigger ->
            scope.launch {
                val (enabled, name, _) = persistSensorContext()
                if (enabled.isEmpty()) {
                    snackbar.showSnackbar("请先启用至少一个本机传感器")
                    return@launch
                }
                val report: suspend () -> Unit = {
                    // 设置页保存/切换开关后重排后台心跳（这里已经即时上报，服务不再重复上报一次）
                    SensorHeartbeatService.start(context, immediate = false)
                    sensorReporter.reportNow(enabled, name, trigger).fold(
                        onSuccess = { snackbar.showSnackbar("已上报 $it 项到 HA（设备：$name）") },
                        onFailure = { snackbar.showSnackbar("上报失败：${it.message ?: "网络错误"}") },
                    )
                }
                if (enabled.any { it in locationSensorKeys } && !GpsTracker.hasPermission(context)) {
                    withLocationPermission(report)
                } else {
                    report()
                }
            }
        },
        onSessionRefresh = onSessionRefresh,
        onThemeStore = onThemeStore,
        onThemeStudio = onThemeStudio,
        onChangeServer = onChangeServer,
        onLogout = {
            // 登出后不再持有可用会话：停掉心跳与后台实时服务，清空持久化登录态
            cn.stickykee.nativeapp.service.SensorHeartbeatService.stop(context)
            cn.stickykee.nativeapp.service.WsForegroundService.stop(context)
            cn.stickykee.nativeapp.service.CallUiController.dismiss(context)
            cn.stickykee.nativeapp.service.NativePrefs.clearSession(context)
            onLogout()
        },
    )

    // 周期上报由前台心跳服务驱动：进程存活即可持续采集上报，不依赖前端页面存活。
    // 登录 / 实例切换后落盘上下文并启动（或重排）服务；无启用项时不启动、不采集。
    LaunchedEffect(apiClient, instanceId, sensorDeviceId, session.token) {
        if (instanceId <= 0L) return@LaunchedEffect
        val enabled = persistSensorContext().first
        if (enabled.isEmpty()) return@LaunchedEffect
        if (enabled.any { it in locationSensorKeys } && !GpsTracker.hasPermission(context)) {
            withLocationPermission { SensorHeartbeatService.start(context) }
            return@LaunchedEffect
        }
        // 已启用定位类传感器但只给了「仅在使用中」：后台定位收不到回调，围栏永远不会自动更新
        if (enabled.any { it in locationSensorKeys } &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            snackbar.showSnackbar("后台定位未开启：锁屏后位置与围栏不会更新，请在系统设置中允许「始终允许」")
        }
        SensorHeartbeatService.start(context)
        // 未加入电池优化白名单时，Doze 会冻结后台采集与网络：给一次可跳转的引导
        if (!KeepAlive.ignoringBatteryOptimizations(context)) {
            val picked = snackbar.showSnackbar(
                message = if (KeepAlive.isMiui()) {
                    "后台采集可能被系统限制：请允许忽略电池优化，并把省电策略设为「无限制」"
                } else {
                    "后台采集可能被系统限制：请允许应用忽略电池优化"
                },
                actionLabel = "去设置",
                withDismissAction = true,
            )
            if (picked == SnackbarResult.ActionPerformed) {
                (context as? Activity)?.let { KeepAlive.requestIgnoreBatteryOptimizations(it) }
            }
        }
    }

    BackHandler(enabled = stack.isNotEmpty()) { pop() }

    // 首次进入时加载布局（主页与编辑器共用同一份状态，避免重复请求）
    // 先读本地缓存立刻渲染，再按配置后台拉取云端备份；已有缓存则不闪 spinner。
    // 不要用 stack.size 做 key：打开/返回任意详情页都会触发全量下载，白白打断当前布局并放大竞态。
    LaunchedEffect(cardLayout, launcherLayout, syncConfig) {
        if (cardLayout.layout == null) cardLayout.bootstrap()
        if (launcherLayout.layout == null) launcherLayout.bootstrap()
        if (syncConfig.autoDownload) {
            launcherLayout.requestSync("download")
            cardLayout.requestSync("download")
        }
    }

    val canViewFinance = session.isAdmin || session.financeView == true
    val canOperateFinance = session.isAdmin || session.financeOperate == true

    Box(Modifier.fillMaxSize()) {
        when (val detail = stack.lastOrNull()) {
        null -> Scaffold(
            containerColor = Color.Transparent,
        ) { padding ->
            // 内容层保持原始布局：桌面（含 Dock）不因提示上移、收缩或重排。
            // 操作提示改为状态栏下方的悬浮抽屉（纯浮层），见本层之外的 AppSnackbarHost。
            Box(Modifier.fillMaxSize().padding(padding)) {
                when {
                    loadingInstance -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }

                    else -> LauncherScreen(
                        launcher = launcherLayout,
                        cardLayout = cardLayout,
                        entityApi = entityApi,
                        store = store,
                        theme = theme.config,
                        snackbar = snackbar,
                        onOpenApp = { appId ->
                            when (appId) {
                                "map" -> push(Detail.Map)
                                "floorplan" -> push(Detail.Floorplan)
                                "devices" -> push(Detail.Devices)
                                "messages" -> push(Detail.Conversations)
                                "life" -> push(Detail.Life)
                                "data_mining" -> push(Detail.DataMining)
                                "creator_center" -> push(Detail.CreatorCenter)
                                "mi_band" -> push(Detail.MiBandManage)
                                "settings" -> push(Detail.Settings)
                                // 桌面快捷功能：点击直达对应页面
                                "add_tx" -> {
                                    if (canOperateFinance || session.isAdmin) push(Detail.AddTransaction)
                                    else scope.launch { snackbar.showSnackbar("当前账号没有记账权限") }
                                }
                                "scan_stock" -> push(Detail.Stock("scan"))
                                "stocktake" -> push(Detail.Stock("stocktake"))
                                "add_shopping" -> push(Detail.Shopping(true))
                                "schedule" -> push(Detail.Schedule)
                            }
                        },
                    )
                }
            }
        }

        else -> {
            // 平板 / 横屏：列表与表单类页面限宽居中 —— 1280dp 一行通栏读起来太长，
            // 也让卡片、开关离得太散。地图、户型图、Web 编辑页要看全景，保持全宽。
            val win = LocalWindowLayout.current
            val fullBleed = detail == Detail.Map || detail == Detail.Floorplan ||
                detail == Detail.FloorplanEditor || detail == Detail.TrackReplay
            val clamp = win.isWide && !fullBleed
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .then(
                        if (clamp) Modifier.widthIn(max = win.contentMaxWidth) else Modifier,
                    )
                    .fillMaxSize(),
            ) {
        when (detail) {
            Detail.Map -> MapScreen(
                entityStore = store,
                apiClient = apiClient,
                instanceId = instanceId,
                onOpenTracks = { push(Detail.TrackReplay) },
                sharedMapView = mapHolder.mapView,
            )
            Detail.TrackReplay -> TrackReplayScreen(
                onBack = ::pop,
                entityStore = store,
                trackApi = trackApi,
                apiClient = apiClient,
                instanceId = instanceId,
            )
            Detail.Devices -> DevicesScreen(
                entityApi = entityApi,
                sceneApi = sceneApi,
                store = store,
                onOpenNotifications = { push(Detail.Notifications) },
                onBack = ::pop,
            )
            Detail.Notifications -> NotificationsScreen(
                entityApi = entityApi,
                store = store,
                snackbar = snackbar,
                onBack = ::pop,
            )
            Detail.Conversations -> ConversationsScreen(
                api = imApi,
                store = store,
                onOpenNotifications = { push(Detail.Notifications) },
                onOpenChat = { push(Detail.Chat(it)) },
                onBack = ::pop,
            )
            Detail.Life -> LifeHomeScreen(
                financeVisible = canViewFinance,
                canOperateFinance = canOperateFinance,
                financeApi = financeApi,
                inventoryApi = inventoryApi,
                calendarApi = calendarApi,
                prefsApi = prefsApi,
                onFinanceClick = { push(Detail.FinanceShell) },
                onLedgerClick = { push(Detail.FinanceShell) },
                onStockClick = { action -> push(Detail.Stock(action)) },
                onShoppingClick = { openAdd -> push(Detail.Shopping(openAdd)) },
                onAddTransactionClick = { push(Detail.AddTransaction) },
                onMapClick = { push(Detail.Map) },
                onHomeCanvasClick = ::pop,
                onFloorplanClick = { push(Detail.Floorplan) },
                onAutomationClick = { push(Detail.AutomationEditor) },
                onSettingsClick = { push(Detail.Settings) },
                onBandClick = { push(Detail.MiBandManage) },
                onScheduleClick = { push(Detail.Schedule) },
            )
            Detail.Settings -> SettingsScreen(
                ctx = buildSettingsCtx(
                    onThemeStore = { push(Detail.ThemeStore) },
                    onThemeStudio = { push(Detail.ThemeStudio) },
                ),
                // 主题商店是独立详情页，不进 SettingsSectionScreen 的 when 分发，
                // 否则会命中 else -> onBack() 立刻弹回设置主页，表现为点击无反应。
                onOpenSection = { id ->
                    when (id) {
                        SettingIds.THEME_STORE -> push(Detail.ThemeStore)
                        SettingIds.PLUGIN_CENTER -> push(Detail.PluginCenter)
                        SettingIds.WEATHER_THEME -> push(Detail.WeatherTheme)
                        SettingIds.MI_BAND -> push(Detail.MiBand)
                        else -> push(Detail.SettingsSection(id))
                    }
                },
                scrollState = settingsScroll,
            )
            is Detail.SettingsSection -> SettingsSectionScreen(
                id = detail.id,
                ctx = buildSettingsCtx(
                    onThemeStore = { push(Detail.ThemeStore) },
                    onThemeStudio = { push(Detail.ThemeStudio) },
                ),
                onBack = ::pop,
            )
            Detail.ThemeStore -> ThemeStoreScreen(
                theme = theme,
                onBack = ::pop,
                bus = bus,
            )
            Detail.PluginCenter -> PluginCenterScreen(
                api = pluginApi,
                theme = theme,
                canManage = session.isAdmin,
                onBack = ::pop,
            )
            Detail.ThemeStudio -> ThemeStudioScreen(
                theme = theme,
                onBack = ::pop,
            )
            Detail.WeatherTheme -> WeatherThemeScreen(onBack = ::pop)
            Detail.MiBand -> MiBandScreen(onBack = ::pop)
            Detail.MiBandManage -> MiBandManageScreen(
                onOpenConnection = { push(Detail.MiBand) },
                onOpenAssistant = {
                    withMicPermission { MiBandRuntime.openVoiceAssistant(context) }
                },
            )
            Detail.FinanceShell -> FinanceShellScreen(
                api = financeApi,
                recurringApi = recurringApi,
                canOperate = canOperateFinance,
                onAdd = { push(Detail.AddTransaction) },
                onEdit = { push(Detail.EditTransaction(it)) },
                onOpenReports = { push(Detail.FinanceReports) },
                onBudget = { push(Detail.FinanceBudget) },
                onAccounts = { push(Detail.FinanceAccounts) },
                onCategories = { push(Detail.FinanceCategories) },
                onRecurring = { push(Detail.FinanceRecurring) },
                onAuto = { push(Detail.FinanceAuto) },
                onCalc = { push(Detail.FinanceCalc) },
                onExit = ::pop,
                initialTab = financeTab,
                onTabChange = { financeTab = it },
            )

            Detail.FinanceCharts -> ChartsScreen(
                api = financeApi,
                onOpenReports = { push(Detail.FinanceReports) },
                onBack = ::pop,
            )

            Detail.FinanceCalc -> CalcScreen(kv = kv, onBack = ::pop)

            Detail.FinancePlan -> PlanScreen(
                api = financeApi,
                recurringApi = recurringApi,
                onBudget = { push(Detail.FinanceBudget) },
                onRecurring = { push(Detail.FinanceRecurring) },
                onBack = ::pop,
            )

            Detail.FinanceMe -> MeScreen(
                api = financeApi,
                onAccounts = { push(Detail.FinanceAccounts) },
                onCategories = { push(Detail.FinanceCategories) },
                onRecurring = { push(Detail.FinanceRecurring) },
                onReports = { push(Detail.FinanceReports) },
                onAuto = { push(Detail.FinanceAuto) },
                onCalc = { push(Detail.FinanceCalc) },
                onBackToLife = {
                    // 我的 → 返回生活：直接切回生活页（清空财务内部页栈）
                    stack.clear()
                    stack.add(Detail.Life)
                },
                onBack = ::pop,
            )

            Detail.Transactions -> TransactionsScreen(
                api = financeApi,
                onAddClick = { push(Detail.AddTransaction) },
                onBack = ::pop,
                canOperate = canOperateFinance,
                onEdit = { push(Detail.EditTransaction(it)) },
            )

            Detail.AddTransaction -> AddTransactionScreen(
                api = financeApi,
                onSaved = ::pop,
                onManageCategories = { push(Detail.FinanceCategories) },
            )

            is Detail.EditTransaction -> AddTransactionScreen(
                api = financeApi,
                onSaved = ::pop,
                editing = detail.tx,
                onManageCategories = { push(Detail.FinanceCategories) },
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

            is Detail.Stock -> StockScreen(
                api = inventoryApi,
                onBack = ::pop,
                initialAction = detail.action,
                onOpenShopping = { push(Detail.Shopping(false)) },
            )
            is Detail.Shopping -> ShoppingScreen(
                api = inventoryApi,
                onBack = ::pop,
                openAddOnStart = detail.openAdd,
            )

            Detail.Floorplan -> FloorplanScreen(
                prefsApi = prefsApi,
                entityApi = entityApi,
                sceneApi = sceneApi,
                store = store,
                webUrl = "$baseUrl/apk/floorplan",
                onBack = ::pop,
                onEdit = { push(Detail.FloorplanEditor) },
                appToken = session.token,
            )

            Detail.FloorplanEditor -> WebEditorHost(
                url = "$baseUrl/apk/floorplan?edit=1",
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

            Detail.DataMining -> DataMiningScreen(
                entities = store.states.collectAsState().value,
                entityApi = entityApi,
                marketApi = marketApi,
                onOpenWatchPane = { pane -> push(Detail.GoldWatch(pane.key)) },
            )

            is Detail.GoldWatch -> GoldWatchDetailScreen(
                pane = WatchPane.of(detail.pane),
                marketApi = marketApi,
                entityApi = entityApi,
                entities = store.states.collectAsState().value,
                onBack = ::pop,
            )

            Detail.CreatorCenter -> CreatorCenterScreen(
                marketApi = marketApi,
                onBack = ::pop,
            )

            Detail.Schedule -> ScheduleScreen(
                prefsApi = prefsApi,
                calendarApi = calendarApi,
                onBack = ::pop,
            )

            is Detail.Chat -> ChatScreen(
                api = imApi,
                currentUser = session.username,
                otherUser = detail.user,
                onBack = ::pop,
                onStartCall = { user -> withMicPermission { CallManager.startCall(user, user) } },
                onShareLayout = if (detail.user != cn.stickykee.nativeapp.common.api.AssistantUser) {
                    {
                        scope.launch {
                            val launcher = launcherLayout.layout ?: cn.stickykee.nativeapp.common.model.LauncherLayout()
                            val cards = cardLayout.layout ?: cn.stickykee.nativeapp.common.model.CardLayout()
                            val count = cn.stickykee.nativeapp.common.model.NativeLayoutShare.itemCount(launcher, cards)
                            if (count == 0) {
                                snackbar.showSnackbar("当前桌面与卡片为空，没有可共享的布局")
                                return@launch
                            }
                            val payload = cn.stickykee.nativeapp.common.model.NativeLayoutShare.encode(launcher, cards)
                            runCatching { imApi.sendNativeShare(detail.user, payload) }.fold(
                                onSuccess = { snackbar.showSnackbar("仪表盘布局已共享给 ${detail.user}（$count 项）") },
                                onFailure = { snackbar.showSnackbar("共享失败：${it.message ?: "网络错误"}") },
                            )
                        }
                    }
                } else null,
                onLayoutAccepted = {
                    scope.launch {
                        runCatching { prefsApi.all() }.onSuccess { prefs ->
                            prefs[launcherApi.layoutKey]?.jsonPrimitive?.contentOrNull?.let {
                                launcherLayout.applyShared(it)
                            }
                            prefs[cardApi.layoutKey]?.jsonPrimitive?.contentOrNull?.let {
                                cardLayout.applyShared(it)
                            }
                        }
                    }
                },
                snackbar = snackbar,
                wsClient = wsClient,
            )
        } // 关闭内层 when (detail)
            } // 关闭限宽容器 Box
        } // 关闭 else 分支
        } // 关闭外层 when (stack.lastOrNull())

        // 全局操作提示：状态栏下方抽屉，滑出后自动收回。
        // 纯浮层，不参与内容布局、不挤压桌面 / Dock / 任何信息窗口；
        // 挂在外层对所有页面生效，网络恢复、同步失败等全局事件在二级页也能看到。
        // 二级页自己的 Host 与它相互独立（各自的 SnackbarHostState），互不排队冲突。
        AppSnackbarHost(snackbar)
        val updateState by UpdateChecker.state.collectAsState()
        var dismissedUpdateVersion by remember { mutableStateOf<String?>(null) }
        val pendingUpdate = updateState.available
        if (pendingUpdate != null && dismissedUpdateVersion != pendingUpdate.version) {
            AlertDialog(
                onDismissRequest = {
                    if (!updateState.downloading) dismissedUpdateVersion = pendingUpdate.version
                },
                title = { Text("发现新版本 v${pendingUpdate.version}") },
                text = {
                    val body = when {
                        updateState.downloading -> "正在下载新版本 ${updateState.progress}%…"
                        updateState.message.isNotBlank() -> updateState.message
                        else -> {
                            val cur = updateState.currentVersion.ifBlank { UpdateChecker.appVersion(context) }
                            "当前版本 v$cur，是否下载并安装？"
                        }
                    }
                    val combined = if (updateState.error.isNotBlank()) "$body\n${updateState.error}" else body
                    Text(combined)
                },
                confirmButton = {
                    TextButton(
                        enabled = !updateState.downloading,
                        onClick = { UpdateChecker.downloadAndInstall(context) },
                    ) {
                        Text(
                            when {
                                updateState.downloading -> "下载中 ${updateState.progress}%"
                                updateState.message.isNotBlank() && updateState.progress >= 100 -> "重新安装"
                                else -> "立即更新"
                            },
                        )
                    }
                },
                dismissButton = {
                    TextButton(
                        enabled = !updateState.downloading,
                        onClick = { dismissedUpdateVersion = pendingUpdate.version },
                    ) { Text("稍后") }
                },
            )
        }
        CallOverlay(
            onAccept = { withMicPermission { CallManager.accept() } },
            onReject = { CallManager.reject() },
            onHangup = { CallManager.hangup() },
        )
    }
}

/**
 * 网络可达性：网络能力检查 + 系统网络回调 + 0.5 秒轮询兜底。
 * 部分模拟器/ROM 的飞行模式不会及时派发 onLost，单靠 activeNetwork 回调会让
 * 「重连中」持续显示在离线页面；轮询保证离线状态收敛且恢复后立即重连。
 */
@Composable
private fun rememberNetworkOnline(): Boolean {
    val context = LocalContext.current
    val cm = remember(context) {
        runCatching { context.getSystemService(ConnectivityManager::class.java) }.getOrNull()
    }
    if (cm == null) return true
    val online = remember { mutableStateOf(hasUsableNetwork(cm)) }
    val callback = remember {
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { online.value = hasUsableNetwork(cm) }
            override fun onLost(network: Network) { online.value = hasUsableNetwork(cm) }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                online.value = hasUsableNetwork(cm)
            }
        }
    }
    DisposableEffect(cm) {
        runCatching { cm.registerDefaultNetworkCallback(callback) }
        onDispose { runCatching { cm.unregisterNetworkCallback(callback) } }
    }
    LaunchedEffect(cm) {
        while (isActive) {
            online.value = hasUsableNetwork(cm)
            delay(500L)
        }
    }
    return online.value
}

/** 真正的可用数据网络：排除飞行模式残留 / 挂起 / 仅 VPN 的网络。 */
private fun hasUsableNetwork(cm: ConnectivityManager): Boolean = runCatching {
    val network = cm.activeNetwork ?: return@runCatching false
    val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
    val physicalTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    physicalTransport &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)
}.getOrDefault(false)


