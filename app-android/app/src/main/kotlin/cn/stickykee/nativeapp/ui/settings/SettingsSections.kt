package cn.stickykee.nativeapp.ui.settings

import android.Manifest
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.api.AuthApi
import cn.stickykee.nativeapp.common.api.DeviceApi
import cn.stickykee.nativeapp.common.api.PrefsApi
import cn.stickykee.nativeapp.common.api.SensorApi
import cn.stickykee.nativeapp.common.api.UserApi
import cn.stickykee.nativeapp.common.model.UserSession
import cn.stickykee.nativeapp.common.sync.SyncConfig
import cn.stickykee.nativeapp.service.FinanceAutoPrefs
import cn.stickykee.nativeapp.service.FinanceAutoUploader
import cn.stickykee.nativeapp.service.NativePrefs
import cn.stickykee.nativeapp.service.SensorContextStore
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.EmptyState
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.GlassConfirm
import cn.stickykee.nativeapp.ui.components.GlassField
import cn.stickykee.nativeapp.ui.components.GlassToggle
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.HyperActionRow
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.ListItemRow
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.components.SectionHeader
import cn.stickykee.nativeapp.ui.components.SecondaryButton
import cn.stickykee.nativeapp.ui.components.SegmentedControl
import cn.stickykee.nativeapp.ui.launcher.GridPreset
import cn.stickykee.nativeapp.ui.theme.ACCENTS
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 设置二级页分发：按 id 渲染对应详情页。所有二级页沿用 HyperOS 顶栏 + 返回，
 * 功能面与 Web 端设置（APK 壳）对齐；高德地图密钥已固化在打包配置，不在此重复。
 */
@Composable
fun SettingsSectionScreen(
    id: String,
    ctx: SettingsContext,
    onBack: () -> Unit,
) {
    when (id) {
        SettingIds.ACCOUNT -> AccountSection(ctx, onBack)
        SettingIds.USERS -> UsersSection(ctx, onBack)
        SettingIds.DEVICES -> DevicesSection(ctx, onBack)
        SettingIds.KEYS -> KeysSection(ctx, onBack)
        SettingIds.SERVER -> ServerSection(ctx, onBack)
        SettingIds.CONNECTION -> ConnectionSection(ctx, onBack)
        SettingIds.SYNC -> SyncSection(ctx, onBack)
        SettingIds.APPEARANCE -> AppearanceSection(ctx, onBack)
        SettingIds.LAYOUT -> LayoutSection(ctx, onBack)
        SettingIds.ABOUT -> AboutSection(ctx, onBack)
        SettingIds.AUTO_FINANCE -> AutoFinanceSection(ctx, onBack)
        SettingIds.NOTIFY -> NotifySection(ctx, onBack)
        // 主题商店是既有的独立详情页，由 ShellScreen 直接路由，这里不重复实现
        else -> onBack()
    }
}

/** 二级页通用壳：顶栏 + 返回 + 滚动内容 */
@Composable
private fun SectionScaffold(
    title: String,
    onBack: () -> Unit,
    overlay: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = title,
                // Scaffold 的 topBar 槽已含状态栏 inset，这里再 inset 会重复计入
                statusBarPadding = false,
                navigationContent = {
                    IconButtonSlot(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回",
                        onClick = onBack,
                    )
                },
            )
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .padding(padding)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.space3),
                content = { content() },
            )
            // 确认弹层是浮层：放在滚动内容之外，不受滚动位置影响
            overlay()
        }
    }
}

@Composable
private fun Section(
    title: String,
    action: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.space2)) {
            SectionHeader(title = title, actionContent = action)
            content()
        }
    }
}

/** 同一条注册表来自哪个客户端：同一部手机上原生与网页套壳各占一条记录。 */
private fun clientSource(ctx: SettingsContext, deviceId: String): String = when (deviceId) {
    ctx.sensorDeviceId -> "原生 APK"
    ctx.deviceId -> "网页套壳"
    else -> "其它客户端"
}

/** 传感器按功能分组（开关区按组折叠）。与服务端 SENSOR_DEFS 的 key 对应，未归类的落入「其它」。 */
private val SENSOR_GROUPS = listOf(
    "电量与充电" to setOf("battery_level", "battery_state"),
    "网络与连接" to setOf("connection_type", "network_quality", "wifi_ssid", "bssid", "public_ip"),
    "位置与出行" to setOf("geocoded_location", "car_speed", "car_heading", "driving", "trip_today", "altitude", "gps_accuracy", "gps_satellites"),
    "系统与设备" to setOf("screen_state", "light_sensor", "proximity", "current_time_zone", "last_update_trigger", "app_version"),
)

private fun sensorGroupOf(key: String): String =
    SENSOR_GROUPS.firstOrNull { key in it.second }?.first ?: "其它"

/** 分组标题行：点击展开/收起，右侧显示该组已启用数。 */
@Composable
private fun GroupHeader(name: String, onCount: Int, total: Int, open: Boolean, onClick: () -> Unit) {
    val t = DesignTokens
    val p = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = t.space1),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.space1),
    ) {
        Icon(
            imageVector = if (open) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,
            contentDescription = if (open) "收起" else "展开",
            modifier = Modifier.size(t.iconSizeSm),
            tint = p.textLow,
        )
        Text(name, modifier = Modifier.weight(1f), style = t.fontSM.copy(color = p.textMid))
        Text(
            "$onCount/$total",
            style = t.fontXS.copy(color = p.textMid),
            fontFamily = t.moneyFont,
        )
    }
}

@Composable
private fun LabeledValue(label: String, value: String) {
    ListItemRow(
        title = label,
        trailingContent = {
            Text(
                text = value,
                style = DesignTokens.fontMD.copy(color = LocalPalette.current.textMid),
                fontFamily = DesignTokens.moneyFont,
            )
        },
    )
}

/** 表单行：标签 + 输入域（支持密码掩码），接口与密钥 / 修改密码共用。 */
@Composable
private fun FieldRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    secret: Boolean = false,
    hint: String? = null,
) {
    val t = DesignTokens
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
        Text(label, style = t.fontSM.copy(color = p.textMid))
        GlassField(
            value = value,
            onValueChange = onValueChange,
            placeholder = placeholder,
            visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardType = if (secret) KeyboardType.Password else if (label.contains("地址") || label.contains("URL")) KeyboardType.Uri else KeyboardType.Text,
        )
        hint?.let { Text(it, style = t.fontXS.copy(color = p.textLow)) }
    }
}

/** 行内结果反馈（成功 / 失败），替代 Web 端的 flash 消息。 */
@Composable
private fun StatusLine(text: String, isError: Boolean) {
    if (text.isBlank()) return
    val p = LocalPalette.current
    Text(
        text = text,
        style = DesignTokens.fontXS.copy(color = if (isError) p.err else p.accentInk),
    )
}

// ---------------- 账号 ----------------
@Composable
private fun AccountSection(ctx: SettingsContext, onBack: () -> Unit) {
    val s: UserSession = ctx.session
    val scope = rememberCoroutineScope()
    val authApi = remember(ctx.apiClient) { AuthApi(ctx.apiClient) }
    val t = DesignTokens
    val p = LocalPalette.current

    var oldPw by remember { mutableStateOf("") }
    var newPw by remember { mutableStateOf("") }
    var confirmPw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var msgErr by remember { mutableStateOf(false) }

    fun submit() {
        when {
            oldPw.isBlank() || newPw.isBlank() -> { msg = "请填写当前密码与新密码"; msgErr = true }
            newPw.length < 6 -> { msg = "新密码至少 6 位"; msgErr = true }
            newPw != confirmPw -> { msg = "两次输入的新密码不一致"; msgErr = true }
            else -> scope.launch {
                busy = true; msg = ""; msgErr = false
                runCatching { authApi.changePassword(oldPw, newPw) }
                    .onSuccess { fresh ->
                        ctx.onSessionRefresh(fresh) // 服务端重发会话，外壳刷新全局登录态
                        oldPw = ""; newPw = ""; confirmPw = ""
                        msg = "密码已修改，会话已更新"; msgErr = false
                    }
                    .onFailure {
                        msg = it.message ?: "修改失败"; msgErr = true
                    }
                busy = false
            }
        }
    }

    SectionScaffold(sectionTitle(SettingIds.ACCOUNT), onBack) {
        Section("账号信息") {
            LabeledValue("用户名", s.username)
            LabeledValue("管理员", if (s.isAdmin) "是" else "否")
            LabeledValue(
                "记账权限",
                when {
                    s.isAdmin || s.financeOperate == true -> "查看 + 操作"
                    s.financeView == true -> "仅查看"
                    else -> "无"
                },
            )
        }
        Section("修改密码") {
            FieldRow("当前密码", oldPw, { oldPw = it }, "当前密码", secret = true)
            FieldRow("新密码", newPw, { newPw = it }, "新密码（至少 6 位）", secret = true)
            FieldRow("确认新密码", confirmPw, { confirmPw = it }, "再次输入新密码", secret = true)
            StatusLine(msg, msgErr)
            PrimaryButton(
                text = if (busy) "保存中…" else "保存",
                onClick = { if (!busy) submit() },
                fullWidth = true,
                enabled = !busy,
            )
        }
    }
}

// ---------------- 用户管理（管理员） ----------------
@Composable
private fun UsersSection(ctx: SettingsContext, onBack: () -> Unit) {
    val t = DesignTokens
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val userApi = remember(ctx.apiClient) { UserApi(ctx.apiClient) }
    val self = ctx.session.username

    var users by remember { mutableStateOf<List<UserApi.User>?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var msg by remember { mutableStateOf("") }
    var msgErr by remember { mutableStateOf(false) }

    // 新建用户表单
    var newUsername by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var newIsAdmin by remember { mutableStateOf(false) }

    // 重置密码草稿（按用户名缓存）
    var pwDraft by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf<UserApi.User?>(null) }

    fun reload() = scope.launch {
        runCatching { userApi.list() }
            .onSuccess { users = it; msg = ""; msgErr = false }
            .onFailure { msg = errText(it); msgErr = true }
    }
    LaunchedEffect(userApi) { reload() }

    fun act(block: suspend () -> Unit) = scope.launch {
        runCatching { block() }
            .onSuccess { msg = ""; msgErr = false; reload() }
            .onFailure { msg = errText(it); msgErr = true }
    }

    fun permSummary(u: UserApi.User): String = buildList {
        if (u.isAdmin) add("管理员")
        if (u.financeOperate) add("记账操作")
        else if (u.financeView) add("仅查看")
        if (u.hasHaToken) add("HA 已配置")
    }.joinToString(" · ").ifBlank { "普通用户" }

    SectionScaffold(sectionTitle(SettingIds.USERS), onBack) {
        Section("新建用户") {
            FieldRow("用户名", newUsername, { newUsername = it }, "用户名")
            FieldRow("密码", newPassword, { newPassword = it }, "密码（至少 6 位）", secret = true)
            ToggleRow(
                title = "设为管理员",
                sub = "管理员可管理用户、全局配置与诊断",
                checked = newIsAdmin,
                onChange = { newIsAdmin = it },
            )
            PrimaryButton(
                text = "创建用户",
                onClick = {
                    if (newUsername.isBlank() || newPassword.length < 6) {
                        msg = "请填写用户名与至少 6 位密码"; msgErr = true
                    } else {
                        act {
                            userApi.create(newUsername.trim(), newPassword, newIsAdmin)
                            newUsername = ""; newPassword = ""; newIsAdmin = false
                        }
                    }
                },
                fullWidth = true,
            )
        }

        Section("全部用户") {
            val list = users
            when {
                list == null -> Text("加载中…", style = t.fontSM.copy(color = p.textLow))
                else -> Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
                    list.forEach { u ->
                        val isSelf = u.username == self
                        ListItemRow(
                            title = u.username + if (isSelf) "（我）" else "",
                            sub = permSummary(u),
                            trailingContent = {
                                Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                                    SecondaryButton(
                                        text = if (expanded == u.username) "收起" else "编辑",
                                        onClick = {
                                            expanded = if (expanded == u.username) null else u.username
                                            pwDraft = ""
                                        },
                                        fullWidth = false,
                                    )
                                }
                            },
                        )
                        if (expanded == u.username) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(p.bgGlass1, HyperStyle.shape(t.radiusChip))
                                    .padding(t.space2),
                                verticalArrangement = Arrangement.spacedBy(t.space2),
                            ) {
                                ToggleRow(
                                    title = "管理员",
                                    sub = if (isSelf) "不能修改自己的管理员身份" else "可管理用户与全局配置",
                                    checked = u.isAdmin,
                                    onChange = { on ->
                                        if (!isSelf) act { userApi.update(u.username, null, on) }
                                        else { msg = "不能修改自己的管理员身份"; msgErr = true }
                                    },
                                )
                                ToggleRow(
                                    title = "记账查看",
                                    sub = "允许查看财务模块数据",
                                    checked = u.financeView,
                                    onChange = { act { userApi.setFinancePerm(u.username, it, u.financeOperate && it) } },
                                )
                                ToggleRow(
                                    title = "记账操作",
                                    sub = "允许新增/编辑账目（需先开查看）",
                                    checked = u.financeOperate,
                                    onChange = { on ->
                                        if (on && !u.financeView) { msg = "请先开启记账查看"; msgErr = true }
                                        else act { userApi.setFinancePerm(u.username, u.financeView, on) }
                                    },
                                )
                                Text("地图 Key 策略", style = t.fontXS.copy(color = p.textLow))
                                SegmentedControl(
                                    options = listOf("全局 Key", "本人 Key"),
                                    selectedIndex = if (u.mapUseAdmin) 0 else 1,
                                    onSelect = { i -> act { userApi.setMapPolicy(u.username, i == 0) } },
                                )
                                FieldRow(
                                    "重置密码",
                                    pwDraft,
                                    { pwDraft = it },
                                    "输入新密码（至少 6 位）",
                                    secret = true,
                                )
                                SecondaryButton(
                                    text = "重置密码",
                                    onClick = {
                                        if (pwDraft.length < 6) { msg = "新密码至少 6 位"; msgErr = true }
                                        else act {
                                            userApi.update(u.username, pwDraft, null)
                                            pwDraft = ""
                                        }
                                    },
                                    fullWidth = true,
                                )
                                if (!isSelf) {
                                    SecondaryButton(
                                        text = "删除用户",
                                        onClick = { confirmDelete = u },
                                        fullWidth = true,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            StatusLine(msg, msgErr)
        }
    }

    confirmDelete?.let { u ->
        GlassConfirm(
            title = "删除用户「${u.username}」？",
            text = "删除后该用户无法登录，其个人偏好将被移除。此操作不可撤销。",
            confirmText = "删除",
            dismissText = "取消",
            onConfirm = {
                confirmDelete = null
                act { userApi.delete(u.username) }
            },
            onDismiss = { confirmDelete = null },
        )
    }
}

// ---------------- 我的设备（HA 实例 + 设备别名 + 传感器上报）----------------
@Composable
private fun DevicesSection(ctx: SettingsContext, onBack: () -> Unit) {
    val t = DesignTokens
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val deviceApi = remember(ctx.apiClient) { DeviceApi(ctx.apiClient) }
    val sensorApi = remember(ctx.apiClient) { SensorApi(ctx.apiClient) }
    // 上次上报时间读持久化上下文（后台心跳服务也会写它）
    val context = LocalContext.current
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    var devices by remember { mutableStateOf<List<DeviceApi.Device>?>(null) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var msgErr by remember { mutableStateOf(false) }
    // 删除是不可撤销的（同时移除 HA 设备），需二次确认
    var confirmDelete by remember { mutableStateOf<DeviceApi.Device?>(null) }
    // 注册名与传感器状态分开提示，避免两条反馈挤在同一行
    var nameMsg by remember { mutableStateOf("") }
    var nameErr by remember { mutableStateOf(false) }
    // 开关区按组折叠：默认展开有启用项的组
    var openGroups by remember { mutableStateOf<Set<String>>(emptySet()) }

    // ---- 传感器上报配置（原生专用 sensor_config.<sensorDeviceId>，与 web 套壳隔离）----
    var sensorDefs by remember { mutableStateOf<List<SensorApi.Def>>(emptyList()) }
    var sensorDevice by remember { mutableStateOf(ctx.sensorDeviceId) }
    var sensorOn by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var sensorInterval by remember { mutableStateOf(60) }
    var sensorMsg by remember { mutableStateOf("") }
    var sensorErr by remember { mutableStateOf(false) }

    // 间隔档位与 Web 端 INTERVALS 一致
    val INTERVAL_OPTIONS = remember {
        listOf(15 to "15秒", 30 to "30秒", 60 to "1分钟", 120 to "2分钟", 300 to "5分钟", 900 to "15分钟")
    }
    fun intervalLabel(sec: Int): String =
        INTERVAL_OPTIONS.firstOrNull { it.first == sec }?.second ?: "$sec 秒"

    LaunchedEffect(sensorApi) {
        runCatching { sensorApi.definitions() }
            .onSuccess { defs ->
                sensorDefs = defs
                sensorOn = defs.associate { it.key to false }
                runCatching { sensorApi.loadAll() }
                    .onSuccess { all ->
                        val mine = all[sensorDevice].orEmpty()
                        sensorOn = defs.associate { it.key to (mine[it.key] == "true") }
                        sensorInterval = mine["_interval"]?.toIntOrNull() ?: 60
                        // 默认只展开有启用项的组，其余收起
                        openGroups = SENSOR_GROUPS.map { it.first }
                            .filter { g -> mine.any { (k, v) -> v == "true" && sensorGroupOf(k) == g } }
                            .toSet()
                            .ifEmpty { setOf(SENSOR_GROUPS.first().first) }
                    }
            }
            .onFailure { sensorMsg = errText(it); sensorErr = true }
    }

    fun reloadSensors() = scope.launch {
        runCatching {
            sensorApi.update { all ->
                val mine = all[sensorDevice]?.toMutableMap() ?: mutableMapOf()
                sensorOn.forEach { (k, v) -> mine[k] = if (v) "true" else "false" }
                mine["_interval"] = sensorInterval.toString()
                all[sensorDevice] = mine
            }
        }.onSuccess { sensorMsg = "已保存，上报配置即时生效"; sensorErr = false; ctx.onReportSensors("manual") }
            .onFailure { sensorMsg = errText(it); sensorErr = true }
    }

    fun toggleSensor(key: String, on: Boolean) = scope.launch {
        sensorOn = sensorOn + (key to on)
        runCatching {
            sensorApi.update { all ->
                val mine = all[sensorDevice]?.toMutableMap() ?: mutableMapOf()
                mine[key] = if (on) "true" else "false"
                mine["_interval"] = sensorInterval.toString()
                all[sensorDevice] = mine
            }
        }.onSuccess {
            android.util.Log.d("SettingsSensor", "toggle $key=$on ok")
            sensorMsg = ""; sensorErr = false
            // 开关写入后立刻落盘上下文并上报一次（trigger=manual），同时重排后台心跳
            ctx.onReportSensors("manual")
        }.onFailure {
            android.util.Log.e("SettingsSensor", "toggle $key=$on fail", it)
            sensorMsg = errText(it); sensorErr = true; sensorOn = sensorOn + (key to !on)
        }
    }

    fun changeInterval(sec: Int) = scope.launch {
        val prev = sensorInterval
        sensorInterval = sec
        runCatching {
            sensorApi.update { all ->
                val mine = all[sensorDevice]?.toMutableMap() ?: mutableMapOf()
                mine["_interval"] = sec.toString()
                all[sensorDevice] = mine
            }
        }.onSuccess { sensorMsg = "上报间隔已更新"; sensorErr = false; ctx.onReportSensors("manual") }
            .onFailure { sensorMsg = errText(it); sensorErr = true; sensorInterval = prev }
    }

    fun reload() = scope.launch {
        runCatching { deviceApi.list() }
            .onSuccess { devices = it; msg = ""; msgErr = false }
            .onFailure { devices = emptyList(); msg = errText(it); msgErr = true }
    }
    LaunchedEffect(deviceApi) { reload() }

    fun saveAlias(d: DeviceApi.Device) {
        val name = draft.trim()
        if (name.isEmpty() || name == d.name) { editingId = null; return }
        scope.launch {
            runCatching { deviceApi.rename(d.deviceId, name) }
                .onSuccess { r ->
                    editingId = null
                    msg = if (r.haRenamed) "别名已更新，HA 设备名已同步" else "别名已更新；${r.haMessage.ifBlank { "HA 设备名未同步" }}"
                    msgErr = !r.haRenamed
                    reload()
                }
                .onFailure { msg = errText(it); msgErr = true }
        }
    }

    fun remove(d: DeviceApi.Device) {
        scope.launch {
            runCatching { deviceApi.delete(d.deviceId) }
                .onSuccess { msg = "设备已删除"; msgErr = false; reload() }
                .onFailure { msg = errText(it); msgErr = true }
        }
    }

    SectionScaffold(
        sectionTitle(SettingIds.DEVICES),
        onBack,
        overlay = {
            confirmDelete?.let { d ->
                GlassConfirm(
                    title = "删除设备「${d.name}」？",
                    text = "该设备的注册记录、传感器开关与 HA 设备都会被移除，此操作不可撤销。",
                    confirmText = "删除",
                    dismissText = "取消",
                    onConfirm = {
                        confirmDelete = null
                        remove(d)
                    },
                    onDismiss = { confirmDelete = null },
                )
            }
        },
    ) {
        // 阅读顺序：我是谁 → 连哪个实例 → 注册表里有谁 → 怎么上报 → 上报什么
        val ownDevice = devices?.firstOrNull { it.deviceId == ctx.sensorDeviceId }
        val ownName = ownDevice?.name?.takeIf { it.isNotBlank() }
        val webName = devices?.firstOrNull { it.deviceId == ctx.deviceId }
            ?.name?.takeIf { it.isNotBlank() }
        val currentDeviceName = ownName ?: webName?.let { "$it-原生" } ?: "原生客户端"
        // 与套壳设备同名（历史数据）时预填「-原生」后缀，点一次保存即可在 HA 中区分
        val suggestedName = if (ownName != null && ownName == webName) "$ownName-原生" else currentDeviceName
        var nameDraft by remember(suggestedName) { mutableStateOf(suggestedName) }
        val enabledCount = sensorDefs.count { sensorOn[it.key] ?: false }

        Section("本机客户端") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(t.leadingSlotSize), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Smartphone, null, Modifier.size(t.iconSizeSm), tint = p.rowIcon)
                }
                Spacer(modifier = Modifier.size(t.space1))
                Column(modifier = Modifier.weight(1f)) {
                    Text(currentDeviceName, style = t.fontLG.copy(color = p.textHi), maxLines = 1)
                    Spacer(modifier = Modifier.size(t.space0))
                    val ownCount = ownDevice?.entityCount ?: -1
                    Text(
                        "原生 APK · " + if (ownCount >= 0) "HA 实体 $ownCount" else "实体未同步",
                        style = t.fontXS.copy(color = p.textMid),
                    )
                }
            }
            GlassField(value = nameDraft, onValueChange = { nameDraft = it }, placeholder = "自定义注册名")
            Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                SecondaryButton(
                    "保存注册名",
                    onClick = {
                        val name = nameDraft.trim()
                        scope.launch {
                            runCatching { deviceApi.register(ctx.sensorDeviceId, name) }
                                .onSuccess { r ->
                                    nameMsg = if (r.haRenamed) "注册名已保存，HA 设备名已同步"
                                    else "注册名已保存；" + r.haMessage.ifBlank { "首次上报后自动同步到 HA" }
                                    nameErr = !r.haRenamed
                                    reload()
                                    ctx.onReportSensors("manual")
                                }
                                .onFailure { nameMsg = errText(it); nameErr = true }
                        }
                    },
                    enabled = nameDraft.trim().isNotEmpty() && nameDraft.trim() != currentDeviceName,
                    fullWidth = false,
                )
            }
            Text(
                "同一部手机上原生与网页套壳各占一条注册记录，注册名由客户端自定义。",
                style = t.fontXS.copy(color = p.textLow),
            )
            StatusLine(nameMsg, nameErr)
        }

        Section("HA 实例") {
            if (ctx.instances.isEmpty()) {
                EmptyState(title = "未发现实例", hint = "在服务器配置页刷新实例列表", showGlyph = false)
            } else {
                ctx.instances.forEachIndexed { i, ins ->
                    ListItemRow(
                        title = ins.name,
                        drawDivider = i < ctx.instances.size - 1,
                        trailingContent = {
                            if (ins.id == ctx.activeInstanceId) {
                                Chip(text = "使用中", selected = true, tone = ChipTone.Accent, onClick = {})
                            } else {
                                SecondaryButton(text = "切换", onClick = { ctx.onSwitchInstance(ins.id) }, fullWidth = false)
                            }
                        },
                    )
                }
            }
        }

        Section("设备注册表", action = {
            val n = devices?.size ?: 0
            if (n > 0) Text(
                "共 $n 台",
                style = t.fontXS.copy(color = p.textMid),
                fontFamily = t.moneyFont,
            )
        }) {
            val list = devices
            when {
                list == null -> Text("加载中…", style = t.fontSM.copy(color = p.textLow))
                list.isEmpty() -> EmptyState(
                    title = "暂无注册设备",
                    hint = "保存一次注册名即可登记本客户端",
                    showGlyph = false,
                )
                else -> list.forEachIndexed { i, d ->
                    val isThisClient = d.deviceId == ctx.sensorDeviceId
                    ListItemRow(
                        title = d.name,
                        sub = (if (isThisClient) "本机 · " else "") + clientSource(ctx, d.deviceId) +
                            (if (d.entityCount >= 0) " · ${d.entityCount} 实体" else "") + " · " + d.deviceId,
                        drawDivider = editingId != d.deviceId && i < list.size - 1,
                        trailingContent = {
                            Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                                IconButtonSlot(
                                    icon = Icons.Outlined.Edit,
                                    contentDescription = "改名",
                                    onClick = { editingId = d.deviceId; draft = d.name },
                                )
                                IconButtonSlot(
                                    icon = Icons.Outlined.Delete,
                                    contentDescription = "删除",
                                    onClick = { confirmDelete = d },
                                )
                            }
                        },
                    )
                    if (editingId == d.deviceId) {
                        // 行内编辑别名：与 Web 端一致的轻量交互
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                            Box(modifier = Modifier.weight(1f)) {
                                GlassField(value = draft, onValueChange = { draft = it }, placeholder = "设置别名")
                            }
                            SecondaryButton("保存", onClick = { saveAlias(d) }, fullWidth = false)
                            SecondaryButton("取消", onClick = { editingId = null }, fullWidth = false)
                        }
                    }
                }
            }
            StatusLine(msg, msgErr)
        }

        Section("上报设置", action = {
            val last = SensorContextStore.lastReportAt(context)
            Text(
                intervalLabel(sensorInterval) + " · " + (if (last > 0L) timeFmt.format(Date(last)) else "尚未上报"),
                style = t.fontXS.copy(color = p.textMid),
                fontFamily = t.moneyFont,
            )
        }) {
            Text("上报间隔", style = t.fontXS.copy(color = p.textLow))
            SegmentedControl(
                options = INTERVAL_OPTIONS.map { it.second },
                selectedIndex = INTERVAL_OPTIONS.indexOfFirst { it.first == sensorInterval }
                    .let { if (it < 0) 2 else it },
                onSelect = { i -> changeInterval(INTERVAL_OPTIONS[i].first) },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                SecondaryButton(
                    "立即上报",
                    onClick = { ctx.onReportSensors("manual") },
                    fullWidth = false,
                )
                PrimaryButton(
                    "保存并注册",
                    onClick = {
                        scope.launch {
                            runCatching {
                                sensorApi.update { all ->
                                    val mine = all[sensorDevice]?.toMutableMap() ?: mutableMapOf()
                                    sensorOn.forEach { (k, v) -> mine[k] = if (v) "true" else "false" }
                                    mine["_interval"] = sensorInterval.toString()
                                    all[sensorDevice] = mine
                                }
                            }.onSuccess {
                                sensorMsg = "配置已保存，正在注册到 HA…"
                                sensorErr = false
                            }.onFailure { sensorMsg = errText(it); sensorErr = true }
                        }
                        ctx.onReportSensors("manual")
                    },
                    modifier = Modifier.weight(1f),
                    fullWidth = false,
                )
            }
            Text(
                "开关与间隔写入云端后立刻上报一次，之后由本机按间隔自动更新实体状态。",
                style = t.fontXS.copy(color = p.textLow),
            )
            StatusLine(sensorMsg, sensorErr)
        }

        Section("传感器开关", action = {
            if (sensorDefs.isNotEmpty()) Text(
                "已启用 $enabledCount/${sensorDefs.size}",
                style = t.fontXS.copy(color = p.textMid),
                fontFamily = t.moneyFont,
            )
        }) {
            if (sensorDefs.isEmpty()) {
                Text(
                    if (sensorMsg.isBlank()) "传感器清单加载中…" else "传感器清单不可用，请检查服务端连接",
                    style = t.fontSM.copy(color = p.textLow),
                )
            } else {
                val groups = (SENSOR_GROUPS.map { it.first } + "其它")
                    .map { g -> g to sensorDefs.filter { sensorGroupOf(it.key) == g } }
                    .filter { it.second.isNotEmpty() }
                groups.forEachIndexed { gi, (name, defs) ->
                    val open = name in openGroups
                    GroupHeader(
                        name = name,
                        onCount = defs.count { sensorOn[it.key] ?: false },
                        total = defs.size,
                        open = open,
                        onClick = { openGroups = if (open) openGroups - name else openGroups + name },
                    )
                    if (open) {
                        defs.forEachIndexed { i, def ->
                            ToggleRow(
                                title = def.label,
                                sub = def.desc.ifBlank { def.key },
                                checked = sensorOn[def.key] ?: false,
                                onChange = { toggleSensor(def.key, it) },
                                // 组内最后一行后若还有下一组，仍保留分割线
                                drawDivider = i < defs.size - 1 || gi < groups.size - 1,
                            )
                        }
                    }
                }
            }
        }

    }
}

/** ai_config / barcode_config / ha_token 状态的一次性快照。 */
private class KeysPrefs(
    val haTokenConfigured: Boolean = false,
    val aiOwnBaseUrl: String = "",
    val aiOwnModel: String = "",
    val aiOwnHasKey: Boolean = false,
    val aiGlobalBaseUrl: String = "",
    val aiGlobalModel: String = "",
    val aiGlobalHasKey: Boolean = false,
    val aiEffectiveModel: String = "",
    val aiEffectiveSource: String = "",
    val barcodeKey: String = "",
    val barcodeSecret: String = "",
    val apizeroKey: String = "",
)

@Composable
private fun KeysSection(ctx: SettingsContext, onBack: () -> Unit) {
    val t = DesignTokens
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val prefsApi = remember(ctx.apiClient) { PrefsApi(ctx.apiClient) }
    val isAdmin = ctx.session.isAdmin

    var loaded by remember { mutableStateOf<KeysPrefs?>(null) }
    var loadErr by remember { mutableStateOf("") }

    // HA Token
    var tokenDraft by remember { mutableStateOf("") }
    var tokenMsg by remember { mutableStateOf("") }
    var tokenErr by remember { mutableStateOf(false) }

    // AI 配置
    var aiScope by remember { mutableStateOf("user") }
    var aiBaseUrl by remember { mutableStateOf("") }
    var aiModel by remember { mutableStateOf("") }
    var aiKey by remember { mutableStateOf("") }
    var aiHas by remember { mutableStateOf(false) }
    var aiMsg by remember { mutableStateOf("") }
    var aiErr by remember { mutableStateOf(false) }
    var aiBusy by remember { mutableStateOf(false) }

    // 条码库（管理员）
    var barcodeKey by remember { mutableStateOf("") }
    var barcodeSecret by remember { mutableStateOf("") }
    var apizeroKey by remember { mutableStateOf("") }
    var barcodeMsg by remember { mutableStateOf("") }
    var barcodeErr by remember { mutableStateOf(false) }

    fun apply(prefs: JsonObject) {
        fun str(k: String): String = (prefs[k] as? JsonPrimitive)?.contentOrNull ?: ""
        // 服务端布尔统一以字符串回传（strconv.FormatBool）；兼容 JSON 布尔原始值
        fun bool(k: String): Boolean {
            val p = prefs[k] as? JsonPrimitive ?: return false
            return if (p.isString) p.content == "true" else p.booleanOrNull ?: false
        }
        val ai = runCatching { str("ai_config").let { PrefsJson.parse(it) } }.getOrNull()
        loaded = KeysPrefs(
            haTokenConfigured = bool("ha_token_configured"),
            aiOwnBaseUrl = ai?.str("own_base_url").orEmpty(),
            aiOwnModel = ai?.str("own_model").orEmpty(),
            aiOwnHasKey = ai?.bool("own_has_key") ?: false,
            aiGlobalBaseUrl = ai?.str("global_base_url").orEmpty(),
            aiGlobalModel = ai?.str("global_model").orEmpty(),
            aiGlobalHasKey = ai?.bool("global_has_key") ?: false,
            aiEffectiveModel = ai?.str("model").orEmpty(),
            aiEffectiveSource = ai?.str("source").orEmpty(),
            barcodeKey = PrefsJson.parse(str("barcode_config"))?.str("taobao_app_key").orEmpty(),
            barcodeSecret = PrefsJson.parse(str("barcode_config"))?.str("taobao_app_secret").orEmpty(),
            apizeroKey = PrefsJson.parse(str("barcode_config"))?.str("apizero_key").orEmpty(),
        )
    }

    LaunchedEffect(prefsApi) {
        runCatching { prefsApi.all() }
            .onSuccess { apply(it) }
            .onFailure { loadErr = errText(it) }
    }

    fun saveToken() = scope.launch {
        tokenMsg = ""; tokenErr = false
        val value = tokenDraft.trim()
        runCatching { prefsApi.put(PrefsApi.Keys.HA_TOKEN to value) }
            .onSuccess {
                tokenDraft = ""
                tokenMsg = if (value.isBlank()) "已保存（清空后 HA 访问将禁用）" else "已保存，连接即时生效"
            }
            .onFailure { tokenMsg = errText(it); tokenErr = true }
    }

    fun saveAi() = scope.launch {
        aiBusy = true; aiMsg = ""; aiErr = false
        val scopeStr = if (isAdmin && aiScope == "global") "global" else "user"
        runCatching {
            prefsApi.put(PrefsApi.Keys.AI_CONFIG to PrefsApi.aiConfig(
                scope = scopeStr,
                baseUrl = aiBaseUrl.trim(),
                model = aiModel.trim(),
                apiKey = aiKey,
                clearKey = false,
            ))
        }.onSuccess {
            aiKey = ""
            aiMsg = if (scopeStr == "global") "全局 AI 配置已保存" else "AI 配置已保存"
        }.onFailure { aiMsg = errText(it); aiErr = true }
        aiBusy = false
    }

    fun testAi() = scope.launch {
        saveAi() // 先保存，测试使用输入框里的 URL / Key / 模型
        aiBusy = true
        runCatching {
            val data = ctx.apiClient.postJson("ai/test")
            val obj = data as? JsonObject
            val model = obj?.let { (it["model"] as? JsonPrimitive)?.contentOrNull } ?: aiModel
            val latency = obj?.let { (it["latency_ms"] as? JsonPrimitive)?.contentOrNull }
            aiMsg = "连接成功 · $model" + (latency?.let { " · ${it}ms" } ?: "")
        }.onFailure { aiMsg = errText(it); aiErr = true }
        aiBusy = false
    }

    fun saveBarcode() = scope.launch {
        barcodeMsg = ""; barcodeErr = false
        runCatching {
            prefsApi.put(PrefsApi.Keys.BARCODE_CONFIG to PrefsApi.barcodeConfig(
                barcodeKey.trim(), barcodeSecret.trim(), apizeroKey.trim(),
            ))
        }.onSuccess { barcodeMsg = "条码库凭据已保存" }
            .onFailure { barcodeMsg = errText(it); barcodeErr = true }
    }

    val lp = loaded
    SectionScaffold(sectionTitle(SettingIds.KEYS), onBack) {
        if (lp == null) {
            Section("读取偏好") {
                Text(
                    if (loadErr.isBlank()) "正在从服务器读取…" else "读取失败",
                    style = t.fontSM.copy(color = p.textLow),
                )
                if (loadErr.isNotBlank()) StatusLine(loadErr, true)
            }
            return@SectionScaffold
        }

        Section("HA 个人 Token") {
            LabeledValue("状态", if (lp.haTokenConfigured) "已配置" else "未配置（HA 访问已禁用）")
            FieldRow(
                "Token",
                tokenDraft,
                { tokenDraft = it },
                if (lp.haTokenConfigured) "已配置，输入新值覆盖；清空提交则禁用" else "粘贴你的 Long-Lived Token",
                secret = true,
                hint = "配置后即可访问 HA 实体；保存即时生效",
            )
            StatusLine(tokenMsg, tokenErr)
            Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                SecondaryButton("保存", onClick = { saveToken() })
                if (lp.haTokenConfigured) {
                    SecondaryButton("清除", onClick = {
                        tokenDraft = ""
                        scope.launch {
                            runCatching { prefsApi.put(PrefsApi.Keys.HA_TOKEN to "") }
                                .onSuccess { tokenMsg = "已清除，HA 访问已禁用"; tokenErr = false }
                                .onFailure { tokenMsg = errText(it); tokenErr = true }
                        }
                    })
                }
            }
        }

        Section("AI 配置") {
            if (isAdmin) {
                Text(
                    "全局配置作为所有未单独配置用户的兜底；每个用户仍可在自己的接口与密钥里填写并优先使用。",
                    style = t.fontXS.copy(color = p.textLow),
                )
                SegmentedControl(
                    options = listOf("本人", "全局"),
                    selectedIndex = if (aiScope == "global") 1 else 0,
                    onSelect = { i ->
                        aiScope = if (i == 1) "global" else "user"
                        // 切换范围时回填对应已保存的值（Key 永不明文回传）
                        if (aiScope == "global") {
                            aiBaseUrl = lp.aiGlobalBaseUrl; aiModel = lp.aiGlobalModel; aiHas = lp.aiGlobalHasKey
                        } else {
                            aiBaseUrl = lp.aiOwnBaseUrl; aiModel = lp.aiOwnModel; aiHas = lp.aiOwnHasKey
                        }
                    },
                )
            }
            // 进入页面时回填本人配置
            LaunchedEffect(lp, aiScope) {
                if (isAdmin && aiScope == "global") {
                    aiBaseUrl = lp.aiGlobalBaseUrl; aiModel = lp.aiGlobalModel; aiHas = lp.aiGlobalHasKey
                } else {
                    aiBaseUrl = lp.aiOwnBaseUrl; aiModel = lp.aiOwnModel; aiHas = lp.aiOwnHasKey
                }
            }
            FieldRow("API 地址", aiBaseUrl, { aiBaseUrl = it }, "https://api.openai.com/v1",
                hint = "兼容 OpenAI 协议的地址，例如 https://api.deepseek.com/v1")
            FieldRow("模型", aiModel, { aiModel = it }, "gpt-4o-mini")
            FieldRow("API Key", aiKey, { aiKey = it }, if (aiHas) "已配置，留空表示不修改" else "sk-…", secret = true)
            if (lp.aiEffectiveModel.isNotBlank()) {
                LabeledValue(
                    "当前生效",
                    listOf(lp.aiEffectiveModel, lp.aiEffectiveSource).filter { it.isNotBlank() }.joinToString(" · "),
                )
            }
            StatusLine(aiMsg, aiErr)
            Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                SecondaryButton(if (aiBusy) "处理中…" else "保存", onClick = { if (!aiBusy) saveAi() })
                SecondaryButton("测试连接", onClick = { if (!aiBusy) testAi() })
            }
        }

        if (isAdmin) {
            Section("快递条码库") {
                FieldRow("淘宝 AppKey", barcodeKey, { barcodeKey = it }, "AppKey",
                    hint = "初始化：保存后扫码商品识别立即生效")
                FieldRow("淘宝 AppSecret", barcodeSecret, { barcodeSecret = it }, "AppSecret", secret = true)
                FieldRow("ApiZero Key", apizeroKey, { apizeroKey = it }, "留空则使用匿名额度（约 5 次/天）")
                StatusLine(barcodeMsg, barcodeErr)
                SecondaryButton("保存", onClick = { saveBarcode() })
            }
        }
    }
}

/** 宽松 JSON 解析：坏配置返回空对象不抛错（与 Web 端容错口径一致）。 */
private object PrefsJson {
    private val json = cn.stickykee.nativeapp.common.model.stickyJson
    fun parse(raw: String?): JsonObject? {
        if (raw.isNullOrBlank()) return null
        return runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
    }
}

/** 统一错误文案：业务类保留服务端 message，网络类给通用引导。 */
private fun errText(e: Throwable): String =
    (e as? cn.stickykee.nativeapp.common.api.ApiException)?.friendly()
        ?: (e.message ?: "操作失败，请稍后重试")

private fun JsonObject.str(k: String): String? =
    (this[k] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.contentOrNull

private fun JsonObject.bool(k: String): Boolean =
    (this[k] as? JsonPrimitive)?.booleanOrNull ?: (str(k) == "true")

// ---------------- 服务器 ----------------
@Composable
private fun ServerSection(ctx: SettingsContext, onBack: () -> Unit) {
    SectionScaffold(sectionTitle(SettingIds.SERVER), onBack) {
        Section("服务器") {
            LabeledValue("地址", ctx.serverUrl)
            SecondaryButton(text = "修改服务器地址", onClick = ctx.onChangeServer, fullWidth = true)
        }
    }
}

// ---------------- 实时连接 ----------------
@Composable
private fun ConnectionSection(ctx: SettingsContext, onBack: () -> Unit) {
    val instanceName = ctx.instances.firstOrNull { it.id == ctx.activeInstanceId }?.name
        ?: ctx.activeInstanceId?.let { "实例 #$it" }
        ?: "未选择"
    SectionScaffold(sectionTitle(SettingIds.CONNECTION), onBack) {
        ConnectionStatusCard(
            status = ctx.wsStatus,
            networkOnline = ctx.networkOnline,
            onReconnect = ctx.onReconnect,
        )
        Section("连接详情") {
            LabeledValue("连接协议", "WebSocket")
            LabeledValue("当前实例", instanceName)
            LabeledValue("服务器", ctx.serverUrl.substringAfter("://"))
            LabeledValue("心跳保活", "20 秒 · 超时自动恢复")
        }
        Text(
            text = "实时通道用于设备状态、消息和通话信令。断网时暂停重试；网络恢复后会自动连接，不会反复切换状态。",
            style = DesignTokens.fontXS.copy(color = LocalPalette.current.textLow),
            modifier = Modifier.padding(horizontal = DesignTokens.space1),
        )
    }
}

// ---------------- 布局同步 ----------------
@Composable
private fun SyncSection(ctx: SettingsContext, onBack: () -> Unit) {
    val t = DesignTokens
    val p = LocalPalette.current
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val sc = ctx.syncState
    val cfg = ctx.syncConfig
    SectionScaffold(sectionTitle(SettingIds.SYNC), onBack) {
        Section("同步状态") {
            LabeledValue("状态", syncStatusText(sc.status))
            LabeledValue(
                "待同步",
                if (sc.pending.isEmpty()) "无" else sc.pending.joinToString("、") { scopeName(it) },
            )
            LabeledValue("上次结果", sc.lastResult.ifBlank { "尚无同步记录" })
            if (sc.lastSyncAt > 0L) {
                LabeledValue("上次时间", timeFmt.format(Date(sc.lastSyncAt)))
            }
        }
        Section("按类型同步") {
            SCOPE_ORDER.forEach { scope ->
                ListItemRow(
                    title = scopeName(scope),
                    sub = if (sc.pending.contains(scope)) "本地改动待上传" else "与云端一致",
                    trailingContent = {
                        Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                            SecondaryButton("上传", onClick = { ctx.onSync(scope, "upload") }, fullWidth = false)
                            SecondaryButton("下载", onClick = { ctx.onSync(scope, "download") }, fullWidth = false)
                        }
                    },
                )
            }
        }
        Section("同步设置") {
            Text("冲突策略", style = t.fontXS.copy(color = p.textLow))
            SegmentedControl(
                options = listOf("本地优先", "云端优先"),
                selectedIndex = if (cfg.policy == "server") 1 else 0,
                onSelect = { i -> ctx.onSyncConfig(cfg.copy(policy = listOf("local", "server")[i])) },
            )
            Text("网络超时", style = t.fontXS.copy(color = p.textLow))
            SegmentedControl(
                options = listOf("5s", "15s", "30s"),
                selectedIndex = listOf(5_000L, 15_000L, 30_000L).indexOf(cfg.timeoutMs).let { if (it < 0) 1 else it },
                onSelect = { i -> ctx.onSyncConfig(cfg.copy(timeoutMs = listOf(5_000L, 15_000L, 30_000L)[i])) },
            )
            ToggleRow(
                title = "离线写入",
                sub = "连不上服务器时改动先落本地，不阻塞界面",
                checked = cfg.offlineWrites,
                onChange = { ctx.onSyncConfig(cfg.copy(offlineWrites = it)) },
            )
            ToggleRow(
                title = "云端推送热刷新",
                sub = "收到服务端广播才拉取（默认关闭）",
                checked = cfg.remotePushRefresh,
                onChange = { ctx.onSyncConfig(cfg.copy(remotePushRefresh = it)) },
            )
        }
        Section("操作") {
            SecondaryButton(
                text = "重试上次失败的同步",
                onClick = { SCOPE_ORDER.forEach { ctx.onSync(it, "auto") } },
                fullWidth = true,
            )
            Text(
                text = "本地是主存储，云端只是辅助备份：只有点击按钮时才发生网络请求；同步失败不会回滚本地布局，可直接重试。",
                style = t.fontXS.copy(color = p.textLow),
            )
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    sub: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    drawDivider: Boolean = true,
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) { ListItemRow(title = title, sub = sub, drawDivider = drawDivider) }
        GlassToggle(checked = checked, onCheckedChange = onChange)
    }
}

// ---------------- 外观主题 ----------------
@Composable
private fun AppearanceSection(ctx: SettingsContext, onBack: () -> Unit) {
    val t = DesignTokens
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val theme = ctx.theme
    SectionScaffold(sectionTitle(SettingIds.APPEARANCE), onBack) {
        Section("深浅模式") {
            SegmentedControl(
                options = listOf("浅色", "深色", "跟随系统"),
                selectedIndex = when (theme.config.mode) {
                    "dark" -> 1; "system" -> 2; else -> 0
                },
                onSelect = { i ->
                    val mode = listOf("light", "dark", "system")[i]
                    if (mode != theme.config.mode) scope.launch { theme.save(theme.config.copy(mode = mode)) }
                },
            )
        }
        Section("强调色") {
            Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                ACCENTS.forEach { option ->
                    val swatch = if (theme.config.mode == "dark") option.dark else option.light
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(swatch)
                            .border(
                                t.strokeWidth,
                                if (theme.config.accent == option.key) p.textHi else p.hairline,
                                CircleShape,
                            )
                            .clickable {
                                if (option.key != theme.config.accent) {
                                    scope.launch { theme.save(theme.config.copy(accent = option.key)) }
                                }
                            },
                    )
                }
            }
        }
        Section("主题包") {
            HyperActionRow(
                title = "主题商店",
                value = theme.store.state.appliedId.ifBlank { "未应用主题包" },
                onClick = ctx.onThemeStore,
            )
        }
    }
}

// ---------------- 桌面排版 ----------------
@Composable
private fun LayoutSection(ctx: SettingsContext, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val theme = ctx.theme
    SectionScaffold(sectionTitle(SettingIds.LAYOUT), onBack) {
        Section("网格排版") {
            SegmentedControl(
                options = GridPreset.LABELS,
                selectedIndex = GridPreset.PRESETS.indexOfFirst { it.key == theme.config.gridPreset }.coerceAtLeast(0),
                onSelect = { i ->
                    val key = GridPreset.PRESETS[i].key
                    if (key != theme.config.gridPreset) scope.launch { theme.save(theme.config.copy(gridPreset = key)) }
                },
            )
        }
    }
}

// ---------------- 自动记账 ----------------
@Composable
private fun AutoFinanceSection(ctx: SettingsContext, onBack: () -> Unit) {
    val context = LocalContext.current
    var autoEnabled by remember { mutableStateOf(FinanceAutoPrefs.isEnabled(context)) }
    val pending = remember { FinanceAutoUploader.pendingCount(context) }
    SectionScaffold(sectionTitle(SettingIds.AUTO_FINANCE), onBack) {
        Section("支付通知入账") {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    ListItemRow(title = "微信 / 支付宝支付通知入账", sub = "待上传 $pending 条")
                }
                GlassToggle(
                    checked = autoEnabled,
                    onCheckedChange = {
                        autoEnabled = it
                        FinanceAutoPrefs.setEnabled(context, it)
                    },
                )
            }
            SecondaryButton(
                text = "系统通知使用权设置",
                onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                },
                fullWidth = true,
            )
        }
    }
}

// ---------------- 通知与提醒 ----------------
@Composable
private fun NotifySection(ctx: SettingsContext, onBack: () -> Unit) {
    val context = LocalContext.current
    val t = DesignTokens
    val p = LocalPalette.current

    var dnd by remember { mutableStateOf(NativePrefs.isImDnd(context)) }
    var ringUri by remember { mutableStateOf(NativePrefs.callRingtoneUri(context)) }
    var notifGranted by remember { mutableStateOf(false) }

    fun refreshNotif() {
        notifGranted = if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        } else true
    }
    LaunchedEffect(Unit) { refreshNotif() }

    // 系统铃声选择器：选定后存本机 URI，来电立即生效
    val ringtonePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val picked = runCatching {
            @Suppress("DEPRECATION")
            result.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        }.getOrNull()
        if (picked != null) {
            ringUri = picked.toString()
            NativePrefs.setCallRingtoneUri(context, ringUri)
        }
    }

    fun pickRing() {
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE)
            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "选择通话铃声")
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            runCatching { putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(ringUri)) }
        }
        runCatching { ringtonePicker.launch(intent) }
    }

    val ringName = remember(ringUri) {
        if (ringUri.isBlank()) "系统默认"
        else runCatching {
            RingtoneManager.getRingtone(context, Uri.parse(ringUri))?.getTitle(context) ?: "自定义铃声"
        }.getOrDefault("自定义铃声")
    }

    SectionScaffold(sectionTitle(SettingIds.NOTIFY), onBack) {
        Section("消息通知") {
            ToggleRow(
                title = "消息免打扰",
                sub = "开启后新消息通知走静默渠道：不响不震，仍显示",
                checked = dnd,
                onChange = { dnd = it; NativePrefs.setImDnd(context, it) },
            )
            LabeledValue(
                "通知权限",
                if (notifGranted) "已授权" else "未授权（新消息不弹通知）",
            )
            if (!notifGranted) {
                SecondaryButton(
                    text = "前往系统设置授权",
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            })
                        }
                    },
                    fullWidth = true,
                )
            }
        }
        Section("通话铃声") {
            ListItemRow(
                title = "来电铃声",
                sub = ringName,
                trailingContent = {
                    Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                        SecondaryButton("选择", onClick = { pickRing() }, fullWidth = false)
                        if (ringUri.isNotBlank()) {
                            SecondaryButton("恢复默认", onClick = {
                                ringUri = ""
                                NativePrefs.setCallRingtoneUri(context, "")
                            }, fullWidth = false)
                        }
                    }
                },
            )
            Text(
                "铃声保存在本机；语音通话来电时立即生效。",
                style = t.fontXS.copy(color = p.textLow),
            )
        }
    }
}

// ---------------- 关于 ----------------
@Composable
private fun AboutSection(ctx: SettingsContext, onBack: () -> Unit) {
    val context = LocalContext.current
    SectionScaffold(sectionTitle(SettingIds.ABOUT), onBack) {
        Section("应用信息") {
            LabeledValue("客户端版本", "0.0.1（原生）")
            LabeledValue("包名", context.packageName)
        }
        Spacer(Modifier.height(DesignTokens.space1))
        PrimaryButton(text = "退出登录", onClick = ctx.onLogout, fullWidth = true)
    }
}

private val SCOPE_ORDER = listOf("launcher", "card")

private fun scopeName(scope: String): String = when (scope) {
    "card" -> "卡片布局"
    else -> "桌面布局"
}

private fun syncStatusText(status: String): String = when (status) {
    "running" -> "同步中"
    "ok" -> "完成"
    "error" -> "异常（本地未回滚）"
    "skip" -> "跳过"
    else -> "空闲"
}
