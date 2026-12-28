package cn.stickykee.nativeapp.ui.band

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.stickykee.nativeapp.band.MiBandModel
import cn.stickykee.nativeapp.band.MiBandRuntime
import cn.stickykee.nativeapp.band.MiBandStore
import cn.stickykee.nativeapp.service.BandNotificationService
import cn.stickykee.nativeapp.service.NotificationService
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkButtonStyle
import cn.stickykee.nativeapp.ui.design.SkField
import cn.stickykee.nativeapp.ui.design.SkRow
import cn.stickykee.nativeapp.ui.design.SkRowValue
import cn.stickykee.nativeapp.ui.design.SkSectionLabel
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkSwitch
import cn.stickykee.nativeapp.ui.design.SkTopBar
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.design.skGlow
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 手环连接设置页：只负责启用、密钥、蓝牙扫描与连接。
 * 表盘、运动、步数/心率/睡眠等管理功能在 [MiBandManageScreen]。
 */
@Composable
fun MiBandScreen(onBack: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val state by MiBandRuntime.state.collectAsState()

    LaunchedEffect(Unit) { MiBandRuntime.load(context) }

    var keyInput by remember { mutableStateOf(MiBandStore.authKeyHex(context)) }
    var permissionsGranted by remember { mutableStateOf(MiBandRuntime.hasPermissions(context)) }
    var notifGranted by remember { mutableStateOf(hasNotificationPermission(context)) }
    var micGranted by remember { mutableStateOf(hasPermission(context, Manifest.permission.RECORD_AUDIO)) }
    var locationGranted by remember { mutableStateOf(hasLocationPermission(context)) }
    var overlayGranted by remember { mutableStateOf(NotificationService.canDrawOverlays(context)) }
    var fullScreenGranted by remember { mutableStateOf(NotificationService.canUseFullScreenIntent(context)) }
    var enabled by remember { mutableStateOf(MiBandStore.isEnabled(context)) }
    var notificationListenerEnabled by remember {
        mutableStateOf(BandNotificationService.isEnabled(context))
    }
    var callNotify by remember { mutableStateOf(MiBandStore.callNotificationsEnabled(context)) }
    var smsNotify by remember { mutableStateOf(MiBandStore.smsNotificationsEnabled(context)) }
    var callPermGranted by remember { mutableStateOf(hasCallNotificationPermissions(context)) }
    var callControlGranted by remember { mutableStateOf(hasCallControlPermission(context)) }
    var smsPermGranted by remember {
        mutableStateOf(hasPermission(context, Manifest.permission.RECEIVE_SMS))
    }
    var whitelist by remember { mutableStateOf(MiBandStore.notificationWhitelist(context)) }
    var appPickerOpen by remember { mutableStateOf(false) }
    var appQuery by remember { mutableStateOf("") }
    var installedApps by remember { mutableStateOf<List<AppPickerApp>>(emptyList()) }
    var appsLoading by remember { mutableStateOf(false) }

    fun refreshPermissionStates() {
        permissionsGranted = MiBandRuntime.hasPermissions(context)
        notifGranted = hasNotificationPermission(context)
        micGranted = hasPermission(context, Manifest.permission.RECORD_AUDIO)
        locationGranted = hasLocationPermission(context)
        overlayGranted = NotificationService.canDrawOverlays(context)
        fullScreenGranted = NotificationService.canUseFullScreenIntent(context)
        callPermGranted = hasCallNotificationPermissions(context)
        callControlGranted = hasCallControlPermission(context)
        smsPermGranted = hasPermission(context, Manifest.permission.RECEIVE_SMS)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationListenerEnabled = BandNotificationService.isEnabled(context)
                whitelist = MiBandStore.notificationWhitelist(context)
                refreshPermissionStates()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        refreshPermissionStates()
        if (permissionsGranted) {
            Toast.makeText(context, "蓝牙权限已授权", Toast.LENGTH_SHORT).show()
            // 首次安装：用户先打开直连再授权，需在此补拉前台服务并建连
            if (enabled) MiBandRuntime.onBluetoothPermissionsGranted(context)
        } else {
            Toast.makeText(context, "未授权蓝牙权限，无法扫描和连接手环", Toast.LENGTH_SHORT).show()
        }
    }

    val telephonyPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        refreshPermissionStates()
        val callOk = hasCallNotificationPermissions(context)
        val callControlOk = hasCallControlPermission(context)
        val smsOk = hasPermission(context, Manifest.permission.RECEIVE_SMS)
        val tip = when {
            callOk && !callControlOk -> "来电提醒已授权，拒接来电尚未授权"
            callOk && smsOk -> "来电与短信通知权限已授权"
            callOk -> "来电通知权限已授权"
            smsOk -> "短信通知权限已授权"
            else -> "未授权来电/短信权限，手环无法接收对应提醒"
        }
        Toast.makeText(context, tip, Toast.LENGTH_SHORT).show()
    }

    val logKeyPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val imported = MiBandRuntime.importKeyFromLogUri(context, uri)
        if (imported != null) {
            keyInput = MiBandStore.authKeyHex(context)
            val label = when (MiBandStore.importedModel(imported)) {
                MiBandModel.BAND_8_PRO -> "8 Pro"
                MiBandModel.BAND_9_PRO -> "9 Pro"
                else -> "手环"
            }
            val tip = if (MiBandStore.hasPendingKey(context)) {
                "已暂存 $label 密钥（${imported.sourceField}），扫描绑定 $label 后自动应用"
            } else {
                "已导入 $label 密钥（${imported.sourceField}），已保存到对应手环并开始连接"
            }
            Toast.makeText(context, tip, Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(context, "未在日志中找到 8 Pro / 9 Pro 的 32 位密钥", Toast.LENGTH_SHORT).show()
        }
    }

    fun requestBluetoothPermissions() {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.BLUETOOTH)
        }
        permissionLauncher.launch(perms)
    }

    fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        }
    }

    fun requestMicPermission() {
        permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
    }

    fun requestCallNotificationPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_CONTACTS,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            permissions.add(Manifest.permission.ANSWER_PHONE_CALLS)
        }
        telephonyPermissionLauncher.launch(permissions.toTypedArray())
    }

    fun requestSmsNotificationPermissions() {
        telephonyPermissionLauncher.launch(
            arrayOf(
                Manifest.permission.RECEIVE_SMS,
                Manifest.permission.READ_CONTACTS,
            ),
        )
    }

    fun requestLocationPermission() {
        permissionLauncher.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
    }

    fun openAppNotificationSettings() {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                },
            )
        }.onFailure {
            Toast.makeText(context, "无法打开应用通知设置", Toast.LENGTH_SHORT).show()
        }
    }

    fun toggleWhitelistApp(packageName: String) {
        val next = whitelist.toMutableSet()
        if (packageName in next) next.remove(packageName) else next.add(packageName)
        whitelist = next
        MiBandStore.setNotificationWhitelist(context, next)
    }

    LaunchedEffect(appPickerOpen) {
        if (appPickerOpen) {
            appsLoading = true
            appQuery = ""
            installedApps = withContext(Dispatchers.IO) { loadInstalledApps(context) }
            appsLoading = false
        }
    }

    val filteredApps = remember(appQuery, installedApps) {
        val q = appQuery.trim().lowercase()
        if (q.isBlank()) installedApps
        else installedApps.filter {
            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }
    }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = { SkTopBar(title = "手环连接", onBack = onBack) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .skGlow(p.accentInk)
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(top = 6.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SkSurface(modifier = Modifier.fillMaxWidth()) {
                SkRow(
                    title = "启用手环直连",
                    sub = "停用「小米运动健康」后由本应用直连；不要在原应用解绑手环，否则密钥失效",
                    trailing = {
                        SkSwitch(
                            checked = enabled,
                            onCheckedChange = { on ->
                                if (on && !MiBandRuntime.hasPermissions(context)) {
                                    requestBluetoothPermissions()
                                }
                                enabled = on
                                MiBandRuntime.setEnabled(context, on)
                            },
                        )
                    },
                )
                Spacer(Modifier.height(2.dp))
                Text("状态：${state.statusText}", style = SkType.rowTitle, color = p.textHi)
                if (state.connectedName.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "设备：${state.connectedName}（${state.connectedAddress}）",
                        style = SkType.sub,
                        color = p.textMid,
                    )
                }
                val key = MiBandStore.authKeyHex(context)
                if (key.isNotBlank()) {
                    Text("密钥：${MiBandStore.maskKey(key)}", style = SkType.sub, color = p.textMid)
                }
                if (state.cache.deviceInfo.isNotBlank()) {
                    Text("设备信息：${state.cache.deviceInfo}", style = SkType.sub, color = p.textMid)
                }
                if (state.savedDevices.isNotEmpty()) {
                    Text("当前协议：${state.activeModel.label}（${state.activeModel.catalogModel}）", style = SkType.sub, color = p.textMid)
                }
            }

            // ---- 多手环：每只独立保存地址/密钥/型号；8 Pro 与 9 Pro 各走各的协议与表盘目录 ----
            if (state.savedDevices.isNotEmpty()) {
                SkSurface(modifier = Modifier.fillMaxWidth()) {
                    SkSectionLabel(text = "我的手环", count = "${state.savedDevices.size} 台")
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "每只手环独立保存密钥和型号，互不覆盖；切换后按绑定的型号使用 8 Pro 或 9 Pro 协议。",
                        style = SkType.sub,
                        color = p.textMid,
                    )
                    Spacer(Modifier.height(10.dp))
                    state.savedDevices.forEach { dev ->
                        val active = dev.address.equals(MiBandStore.deviceAddress(context), ignoreCase = true)
                        val model = MiBandModel.resolve(dev)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(Sk.shape(12.dp))
                                .background(if (active) p.accent.copy(alpha = 0.12f) else Sk.surfaceHigh())
                                .clickable(enabled = !active) {
                                    if (MiBandRuntime.selectSavedDevice(context, dev.address)) {
                                        keyInput = MiBandStore.authKeyHex(context)
                                        Toast.makeText(
                                            context,
                                            "已切换到 ${dev.name.ifBlank { dev.address }}（${model.label} 协议）",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    dev.name.ifBlank { "未命名手环" },
                                    style = SkType.rowTitle,
                                    color = p.textHi,
                                )
                                Text(
                                    "${model.label} 协议 · ${dev.address}",
                                    style = SkType.sub,
                                    color = p.textMid,
                                )
                                if (dev.authKeyHex.isNotBlank()) {
                                    Text("密钥：${MiBandStore.maskKey(dev.authKeyHex)}", style = SkType.sub, color = p.textLow)
                                } else {
                                    Text("未填写密钥", style = SkType.sub, color = p.warn)
                                }
                            }
                            Text(
                                if (active) "当前" else "切换",
                                style = SkType.sub,
                                color = if (active) p.accent else p.textMid,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }

            SkSurface(modifier = Modifier.fillMaxWidth()) {
                SkSectionLabel(
                    text = "通知同步",
                    count = if (notificationListenerEnabled) "已授权" else "未授权",
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "手机状态栏通知实时转发到手环通知中心；本应用回复、常驻通知和分组摘要不会回环。",
                    style = SkType.sub,
                    color = p.textMid,
                )
                Spacer(Modifier.height(10.dp))
                SkRow(
                    title = "来电通知",
                    sub = when {
                        !callNotify -> "已关闭，来电不会推送到手环"
                        !callPermGranted -> "未授权来电状态/联系人，无法显示来电"
                        !callControlGranted -> "来电提醒可用；未授权来电控制，手环拒接/静音受限"
                        else -> "响铃时显示联系人或号码，手环可拒接/静音"
                    },
                    trailing = {
                        SkSwitch(
                            checked = callNotify,
                            onCheckedChange = { on ->
                                callNotify = on
                                MiBandStore.setCallNotificationsEnabled(context, on)
                                if (on && !hasCallNotificationPermissions(context)) {
                                    requestCallNotificationPermissions()
                                }
                            },
                        )
                    },
                )
                if (callNotify && (!callPermGranted || !callControlGranted)) {
                    Spacer(Modifier.height(8.dp))
                    SkButton(
                        text = if (!callPermGranted) "授权来电通知" else "授权拒接/静音来电",
                        onClick = { requestCallNotificationPermissions() },
                        style = SkButtonStyle.Secondary,
                        fillWidth = true,
                    )
                }
                Spacer(Modifier.height(10.dp))
                SkRow(
                    title = "短信通知",
                    sub = when {
                        !smsNotify -> "已关闭，短信不会推送到手环"
                        !smsPermGranted -> "未授权接收短信，无法推送短信内容"
                        else -> "收到短信时推送联系人或号码与内容，长短信自动合并"
                    },
                    trailing = {
                        SkSwitch(
                            checked = smsNotify,
                            onCheckedChange = { on ->
                                smsNotify = on
                                MiBandStore.setSmsNotificationsEnabled(context, on)
                                if (on && !hasPermission(context, Manifest.permission.RECEIVE_SMS)) {
                                    requestSmsNotificationPermissions()
                                }
                            },
                        )
                    },
                )
                if (smsNotify && !smsPermGranted) {
                    Spacer(Modifier.height(8.dp))
                    SkButton(
                        text = "授权短信通知",
                        onClick = { requestSmsNotificationPermissions() },
                        style = SkButtonStyle.Secondary,
                        fillWidth = true,
                    )
                }
                Spacer(Modifier.height(10.dp))
                SkRow(
                    title = "接收应用",
                    sub = if (whitelist.isEmpty()) {
                        "未限制：接收所有应用通知"
                    } else {
                        "仅接收 ${whitelist.size} 个所选应用，其他应用不推送"
                    },
                    showChevron = true,
                    onClick = { appPickerOpen = true },
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SkButton(
                        text = if (notificationListenerEnabled) "通知使用权已开启" else "打开通知使用权",
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                            }.onFailure {
                                Toast.makeText(context, "无法打开通知使用权设置", Toast.LENGTH_SHORT).show()
                            }
                        },
                        style = SkButtonStyle.Secondary,
                        fillWidth = false,
                    )
                    SkButton(
                        text = "检查状态",
                        onClick = {
                            notificationListenerEnabled = BandNotificationService.isEnabled(context)
                            Toast.makeText(
                                context,
                                if (notificationListenerEnabled) "通知同步已授权" else "尚未授权通知同步",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        style = SkButtonStyle.Ghost,
                        fillWidth = false,
                    )
                }
            }

            SkSurface(modifier = Modifier.fillMaxWidth()) {
                SkSectionLabel(
                    text = "权限检查",
                    count = when {
                        notificationListenerEnabled && notifGranted && permissionsGranted -> "已就绪"
                        else -> "待检查"
                    },
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "运行时权限可直接在本页询问；通知使用权、悬浮窗和全屏 Intent 需要跳转到系统设置授权。",
                    style = SkType.sub,
                    color = p.textMid,
                )
                Spacer(Modifier.height(10.dp))

                SkRow(
                    title = "通知使用权",
                    sub = if (notificationListenerEnabled) "已授权，可转发状态栏通知" else "未授权，手环收不到手机通知",
                    trailing = {
                        SkRowValue(
                            text = if (notificationListenerEnabled) "已授权" else "未授权",
                            color = if (notificationListenerEnabled) p.ok else p.warn,
                        )
                    },
                )
                if (!notificationListenerEnabled) {
                    Spacer(Modifier.height(8.dp))
                    SkButton(
                        text = "打开通知使用权",
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                            }.onFailure {
                                Toast.makeText(context, "无法打开通知使用权设置", Toast.LENGTH_SHORT).show()
                            }
                        },
                        style = SkButtonStyle.Secondary,
                        fillWidth = true,
                    )
                }

                Spacer(Modifier.height(10.dp))
                SkRow(
                    title = "系统通知",
                    sub = if (notifGranted) "已授权，可弹出提醒与岛通知" else "未授权，应用提醒不会展示",
                    trailing = {
                        SkRowValue(
                            text = if (notifGranted) "已授权" else "未授权",
                            color = if (notifGranted) p.ok else p.warn,
                        )
                    },
                )
                if (!notifGranted) {
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SkButton(
                            text = "主动询问",
                            onClick = { requestNotificationPermission() },
                            style = SkButtonStyle.Secondary,
                            fillWidth = false,
                        )
                        SkButton(
                            text = "系统设置",
                            onClick = { openAppNotificationSettings() },
                            style = SkButtonStyle.Ghost,
                            fillWidth = false,
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                SkRow(
                    title = "蓝牙与位置",
                    sub = when {
                        permissionsGranted && locationGranted -> "已授权，可扫描和连接手环"
                        permissionsGranted -> "蓝牙已授权，位置权限未完全授予"
                        else -> "未授权，无法扫描和连接手环"
                    },
                    trailing = {
                        SkRowValue(
                            text = if (permissionsGranted) "已授权" else "未授权",
                            color = if (permissionsGranted) p.ok else p.warn,
                        )
                    },
                )
                if (!permissionsGranted || !locationGranted) {
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SkButton(
                            text = "授权蓝牙",
                            onClick = { requestBluetoothPermissions() },
                            style = SkButtonStyle.Secondary,
                            fillWidth = false,
                        )
                        if (!locationGranted) {
                            SkButton(
                                text = "授权位置",
                                onClick = { requestLocationPermission() },
                                style = SkButtonStyle.Ghost,
                                fillWidth = false,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                SkRow(
                    title = "麦克风",
                    sub = if (micGranted) "已授权，可使用语音助手/通话" else "未授权，语音采集不可用",
                    trailing = {
                        SkRowValue(
                            text = if (micGranted) "已授权" else "未授权",
                            color = if (micGranted) p.ok else p.warn,
                        )
                    },
                )
                if (!micGranted) {
                    Spacer(Modifier.height(8.dp))
                    SkButton(
                        text = "授权麦克风",
                        onClick = { requestMicPermission() },
                        style = SkButtonStyle.Secondary,
                        fillWidth = true,
                    )
                }

                Spacer(Modifier.height(10.dp))
                SkRow(
                    title = "悬浮窗",
                    sub = if (overlayGranted) "已授权，来电/查找手机可悬浮" else "未授权，无法显示悬浮卡片",
                    trailing = {
                        SkRowValue(
                            text = if (overlayGranted) "已授权" else "未授权",
                            color = if (overlayGranted) p.ok else p.warn,
                        )
                    },
                )
                if (!overlayGranted) {
                    Spacer(Modifier.height(8.dp))
                    SkButton(
                        text = "允许显示在其他应用上层",
                        onClick = { NotificationService.openOverlaySettings(context) },
                        style = SkButtonStyle.Secondary,
                        fillWidth = true,
                    )
                }

                Spacer(Modifier.height(10.dp))
                SkRow(
                    title = "全屏来电唤醒",
                    sub = if (fullScreenGranted) "已授权，锁屏可全屏唤醒" else "未授权，锁屏不能全屏来电",
                    trailing = {
                        SkRowValue(
                            text = if (fullScreenGranted) "已授权" else "未授权",
                            color = if (fullScreenGranted) p.ok else p.warn,
                        )
                    },
                )
                if (!fullScreenGranted) {
                    Spacer(Modifier.height(8.dp))
                    SkButton(
                        text = "允许全屏通知",
                        onClick = { NotificationService.openFullScreenIntentSettings(context) },
                        style = SkButtonStyle.Secondary,
                        fillWidth = true,
                    )
                }
            }

            if (appPickerOpen) {
                AlertDialog(
                    onDismissRequest = { appPickerOpen = false },
                    containerColor = Sk.surface(),
                    title = { Text("选择通知应用", style = SkType.title, color = p.textHi) },
                    text = {
                        // 必须显式包一层 Column：AlertDialog 的 text 槽是叠加容器，
                        // 直接放多个子项会让列表盖住搜索框（曾出现「搜索被遮挡」）。
                        Column(Modifier.fillMaxWidth()) {
                            when {
                                appsLoading -> Box(
                                    Modifier.fillMaxWidth().height(96.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(color = p.accentInk, strokeWidth = 2.dp)
                                }

                                installedApps.isEmpty() -> Text(
                                    "未找到可选择的应用",
                                    style = SkType.sub,
                                    color = p.textMid,
                                )

                                else -> {
                                    SkField(
                                        value = appQuery,
                                        onValueChange = { appQuery = it },
                                        placeholder = "搜索应用名称或包名",
                                        modifier = Modifier.fillMaxWidth(),
                                        keyboardType = KeyboardType.Text,
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    if (filteredApps.isEmpty()) {
                                        Text("未匹配到应用", style = SkType.sub, color = p.textMid)
                                    } else {
                                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                                            items(filteredApps, key = { it.packageName }) { app ->
                                                val checked = app.packageName in whitelist
                                                SkRow(
                                                    title = app.label,
                                                    sub = app.packageName,
                                                    onClick = { toggleWhitelistApp(app.packageName) },
                                                    trailing = {
                                                        SkSwitch(
                                                            checked = checked,
                                                            onCheckedChange = { toggleWhitelistApp(app.packageName) },
                                                        )
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                onClick = {
                                    whitelist = emptySet()
                                    MiBandStore.setNotificationWhitelist(context, emptySet())
                                },
                            ) {
                                Text("清空选择", color = p.textMid)
                            }
                            TextButton(onClick = { appPickerOpen = false }) {
                                Text("关闭", color = p.textMid)
                            }
                        }
                    },
                )
            }

            SkSurface(modifier = Modifier.fillMaxWidth()) {
                SkSectionLabel(text = "认证密钥（auth key）", count = "16 字节 / 32 位 hex")
                Spacer(Modifier.height(8.dp))
                SkField(
                    value = keyInput,
                    onValueChange = { keyInput = it },
                    placeholder = "粘贴 32 位十六进制 auth key",
                    label = "auth key",
                    keyboardType = KeyboardType.Ascii,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SkButton(
                        text = "保存密钥",
                        onClick = {
                            if (MiBandRuntime.saveAuthKey(context, keyInput)) {
                                keyInput = MiBandStore.authKeyHex(context)
                                Toast.makeText(context, "密钥已保存", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, "格式不正确：需 32 位十六进制", Toast.LENGTH_SHORT).show()
                            }
                        },
                        fillWidth = false,
                    )
                    SkButton(
                        text = "清空",
                        onClick = {
                            keyInput = ""
                            MiBandRuntime.saveAuthKey(context, "")
                        },
                        style = SkButtonStyle.Secondary,
                        fillWidth = false,
                    )
                    SkButton(
                        text = "导入日志",
                        onClick = {
                            logKeyPicker.launch(arrayOf("text/plain", "application/octet-stream", "*/*"))
                        },
                        style = SkButtonStyle.Ghost,
                        fillWidth = false,
                    )
                }
            }

            SkSurface(modifier = Modifier.fillMaxWidth()) {
                SkSectionLabel(text = "蓝牙与设备", count = if (permissionsGranted) "权限已授权" else "未授权")
                Spacer(Modifier.height(8.dp))
                if (!permissionsGranted) {
                    SkButton(text = "授权蓝牙权限", onClick = { requestBluetoothPermissions() })
                    Spacer(Modifier.height(8.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SkButton(
                        text = if (state.phase == MiBandRuntime.Phase.SCANNING) "扫描中…" else "扫描附近手环",
                        onClick = {
                            if (!permissionsGranted) requestBluetoothPermissions() else MiBandRuntime.startScan(context)
                        },
                        enabled = permissionsGranted && state.phase != MiBandRuntime.Phase.SCANNING,
                        fillWidth = false,
                        style = SkButtonStyle.Secondary,
                    )
                }
                if (state.phase == MiBandRuntime.Phase.SCANNING) {
                    Spacer(Modifier.height(8.dp))
                    SkButton(
                        text = "停止扫描",
                        onClick = { MiBandRuntime.stopScan() },
                        fillWidth = false,
                        style = SkButtonStyle.Ghost,
                    )
                }
                if (state.scanResults.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    state.scanResults.forEach { dev ->
                        val selected = dev.address == MiBandStore.deviceAddress(context)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(Sk.shape(12.dp))
                                .background(if (selected) p.accent.copy(alpha = 0.12f) else Sk.surfaceHigh())
                                .clickable {
                                    // 已保存过的手环保留各自密钥；新扫描到的设备作为新配置加入，不覆盖其他手环。
                                    MiBandRuntime.saveDevice(context, dev.address, dev.name)
                                    keyInput = MiBandStore.authKeyHex(context)
                                    val saved = MiBandStore.deviceForAddress(context, dev.address)
                                    val label = MiBandModel.resolve(saved).label
                                    Toast.makeText(context, "已选择 ${dev.name}（$label 协议）", Toast.LENGTH_SHORT).show()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(dev.name, style = SkType.rowTitle, color = p.textHi)
                                Text(dev.address, style = SkType.sub, color = p.textMid)
                            }
                            Text("${dev.rssi} dBm", style = SkType.sub, color = p.textLow)
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SkButton(
                        text = if (state.phase == MiBandRuntime.Phase.CONNECTED) "断开连接" else "连接手环",
                        onClick = {
                            if (state.phase == MiBandRuntime.Phase.CONNECTED ||
                                state.phase == MiBandRuntime.Phase.CONNECTING ||
                                state.phase == MiBandRuntime.Phase.AUTHENTICATING
                            ) {
                                enabled = false
                                MiBandRuntime.setEnabled(context, false)
                            } else {
                                if (!permissionsGranted) {
                                    requestBluetoothPermissions()
                                } else if (MiBandStore.deviceAddress(context).isBlank()) {
                                    Toast.makeText(context, "请先扫描并选择手环", Toast.LENGTH_SHORT).show()
                                } else {
                                    MiBandRuntime.saveAuthKey(context, keyInput)
                                    if (MiBandStore.parseAuthKey(MiBandStore.authKeyHex(context)) == null) {
                                        Toast.makeText(context, "请先填写并保存 auth key", Toast.LENGTH_SHORT).show()
                                    } else {
                                        enabled = true
                                        MiBandRuntime.setEnabled(context, true)
                                    }
                                }
                            }
                        },
                        fillWidth = false,
                    )
                }
            }
        }
    }
}

private data class AppPickerApp(val label: String, val packageName: String)

private fun hasPermission(context: Context, permission: String): Boolean {
    return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}

private fun hasCallNotificationPermissions(context: Context): Boolean {
    return hasPermission(context, Manifest.permission.READ_PHONE_STATE) &&
        hasPermission(context, Manifest.permission.READ_CALL_LOG)
}

private fun hasCallControlPermission(context: Context): Boolean {
    return Build.VERSION.SDK_INT < Build.VERSION_CODES.P ||
        hasPermission(context, Manifest.permission.ANSWER_PHONE_CALLS)
}

private fun hasNotificationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        hasPermission(context, Manifest.permission.POST_NOTIFICATIONS)
    } else true
}

private fun hasLocationPermission(context: Context): Boolean {
    return hasPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ||
        hasPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
}

private fun loadInstalledApps(context: Context): List<AppPickerApp> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(intent, 0)
        .mapNotNull { resolve ->
            val appInfo = resolve.activityInfo?.applicationInfo ?: return@mapNotNull null
            val label = pm.getApplicationLabel(appInfo).toString()
            if (label.isBlank()) null else AppPickerApp(label, appInfo.packageName)
        }
        .filter { it.packageName != context.packageName }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
}
