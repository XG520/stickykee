package cn.stickykee.nativeapp.ui.settings

import android.Manifest
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.api.AuthApi
import cn.stickykee.nativeapp.common.api.AssistantName
import cn.stickykee.nativeapp.common.api.AssistantUser
import cn.stickykee.nativeapp.common.api.DeviceApi
import cn.stickykee.nativeapp.common.api.ImApi
import cn.stickykee.nativeapp.common.api.PrefsApi
import cn.stickykee.nativeapp.common.api.SensorApi
import cn.stickykee.nativeapp.common.api.UserApi
import cn.stickykee.nativeapp.common.model.UserSession
import cn.stickykee.nativeapp.common.sync.SyncConfig
import cn.stickykee.nativeapp.service.AssistantPrefs
import cn.stickykee.nativeapp.service.AvatarRepository
import cn.stickykee.nativeapp.service.FinanceAutoPrefs
import cn.stickykee.nativeapp.service.FinanceAutoUploader
import cn.stickykee.nativeapp.service.NativePrefs
import cn.stickykee.nativeapp.service.SensorContextStore
import cn.stickykee.nativeapp.service.TtsService
import cn.stickykee.nativeapp.ui.components.EmptyState
import cn.stickykee.nativeapp.ui.components.UserAvatar
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.GlassConfirm
import cn.stickykee.nativeapp.ui.components.GlassField
import cn.stickykee.nativeapp.ui.components.GlassToggle
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.HyperActionRow
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.ListItemRow
import cn.stickykee.nativeapp.ui.components.PillButton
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
        SettingIds.ASSISTANT -> AssistantSection(ctx, onBack)
        // 主题商店是既有的独立详情页，由 ShellScreen 的 onOpenSection 直接路由到
        // Detail.ThemeStore；SettingsSectionScreen 拿不到 bus，故此处不重复实现。
        // 若误走到这里（例如外部直接 push SettingsSection("theme_store")），安全回退。
        SettingIds.THEME_STORE -> onBack()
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
                // 二级页都是顶层页（不在别的 Scaffold 内容里），顶栏必须自己给状态栏让位：
                // Scaffold 只把状态栏 inset 计入内容 padding，不会推 topBar。
                // 用组件默认的 true，所有二级页共用同一口径。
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
    val context = LocalContext.current
    val authApi = remember(ctx.apiClient) { AuthApi(ctx.apiClient) }
    val userApi = remember(ctx.apiClient) { UserApi(ctx.apiClient) }
    val t = DesignTokens
    val p = LocalPalette.current

    // 头像：本地选图 → 缩放压缩为 data URL → PUT /users/me；成功后即时刷新缓存与全局会话
    var avatar by remember { mutableStateOf(s.avatar.orEmpty()) }
    var avatarBusy by remember { mutableStateOf(false) }
    var avatarMsg by remember { mutableStateOf("") }

    val avatarPicker = ImagePicker { uri ->
        scope.launch {
            avatarBusy = true; avatarMsg = ""
            val data = AvatarRepository.loadAvatarDataUrl(context, uri)
            if (data == null) { avatarMsg = "读取图片失败"; avatarBusy = false; return@launch }
            runCatching { userApi.updateSelfAvatar(data) }
                .onSuccess {
                    AvatarRepository.put(s.username, data)
                    avatar = data
                    ctx.onSessionRefresh(s.copy(avatar = data))
                    avatarMsg = "头像已更新"
                }
                .onFailure { avatarMsg = "上传失败：${errText(it)}" }
            avatarBusy = false
        }
    }
    fun clearAvatar() = scope.launch {
        avatarBusy = true; avatarMsg = ""
        runCatching { userApi.updateSelfAvatar("") }
            .onSuccess {
                AvatarRepository.put(s.username, "")
                avatar = ""
                ctx.onSessionRefresh(s.copy(avatar = ""))
                avatarMsg = "已清除头像"
            }
            .onFailure { avatarMsg = "清除失败：${errText(it)}" }
        avatarBusy = false
    }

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
        Section("头像") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                UserAvatar(s.username, avatar.ifBlank { null }, 60.dp)
                Spacer(Modifier.width(16.dp))
                Column {
                    PrimaryButton(
                        text = if (avatarBusy) "处理中…" else "上传头像",
                        onClick = { if (!avatarBusy) avatarPicker() },
                        enabled = !avatarBusy,
                    )
                    if (avatar.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "清除头像",
                            style = t.fontXS.copy(color = p.textLow),
                            modifier = Modifier.clickable(enabled = !avatarBusy) { clearAvatar() },
                        )
                    }
                }
            }
            if (avatarMsg.isNotEmpty()) StatusLine(avatarMsg, false)
        }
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

/**
 * 「我的设备」页专属：本机概览英雄卡。
 * 把散落在下方各区块的关键状态上收，一屏先看到「我是谁、连没连、有多少」。
 * 颜色全部取自 Palette，随明暗主题切换；不使用硬编码色值。
 */
@Composable
private fun DeviceHeroCard(
    deviceName: String,
    entityCount: Int,
    deviceCount: Int,
    sensorOn: Int,
    sensorTotal: Int,
    connected: Boolean,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = RoundedCornerShape(t.radiusCard)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(t.cardElevation, shape, clip = false)
            // 必须是不透明底色：半透明 accentSoft 会让卡片阴影透上来形成灰雾（与 GlassCard 同口径）
            .background(p.accentPale, shape)
            .clip(shape)
            .border(t.strokeWidth, p.hairline, shape)
            .padding(t.space3),
        verticalArrangement = Arrangement.spacedBy(t.space3),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .background(p.accent, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Smartphone,
                    contentDescription = null,
                    tint = p.onAccent,
                    modifier = Modifier.size(t.iconSize + 4.dp),
                )
            }
            Spacer(Modifier.size(t.space2))
            Column(modifier = Modifier.weight(1f)) {
                // 状态点 + 文字双线索，放在有宽度约束的列内，避免长文案挤出卡片边缘
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                    Text("本机设备", style = t.fontXS.copy(color = p.textMid), maxLines = 1)
                    Box(Modifier.size(6.dp).background(if (connected) p.ok else p.err, CircleShape))
                    Text(
                        if (connected) "已连接" else "未连接",
                        style = t.fontXS.copy(color = if (connected) p.ok else p.err),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.size(t.space0))
                Text(
                    deviceName,
                    style = t.fontLG.copy(fontWeight = FontWeight.SemiBold, color = p.textHi),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth()) {
            HeroStat(
                label = "注册设备",
                value = if (deviceCount >= 0) "$deviceCount" else "—",
                icon = Icons.Outlined.Devices,
                modifier = Modifier.weight(1f),
            )
            HeroStat(
                label = "HA 实体",
                value = if (entityCount >= 0) "$entityCount" else "—",
                icon = Icons.Outlined.Sensors,
                modifier = Modifier.weight(1f),
            )
            HeroStat(
                label = "传感器",
                value = "$sensorOn/$sensorTotal",
                icon = Icons.Outlined.Tune,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun HeroStat(
    label: String,
    value: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(
        modifier = modifier
            .background(p.bgGlass1, RoundedCornerShape(t.radiusChip))
            .border(t.strokeWidth, p.hairline, RoundedCornerShape(t.radiusChip))
            .padding(vertical = t.space2, horizontal = t.space1),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(t.space0),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = p.textMid, modifier = Modifier.size(t.iconSizeSm))
        Text(
            value,
            style = t.fontLG.copy(fontWeight = FontWeight.SemiBold, fontFamily = t.moneyFont, color = p.textHi),
            maxLines = 1,
        )
        Text(label, style = t.fontXS.copy(color = p.textLow), maxLines = 1)
    }
}

/**
 * 「我的设备」页专属区块卡：语义图标 + 标题 + 说明 + 右侧操作槽。
 * 与全局 [Section] 的区别仅在标题行，卡片材质、圆角、间距仍走 GlassCard / DesignTokens。
 */
@Composable
private fun DeviceSection(
    title: String,
    icon: ImageVector,
    hint: String? = null,
    action: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(t.space2)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .background(p.accentSoft, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = p.accentInk,
                        modifier = Modifier.size(t.iconSizeSm),
                    )
                }
                Spacer(Modifier.size(t.space2))
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = t.fontSM.copy(fontWeight = FontWeight.SemiBold, color = p.textHi), maxLines = 1)
                    if (hint != null) {
                        Spacer(Modifier.size(t.space0))
                        Text(hint, style = t.fontXS.copy(color = p.textLow), maxLines = 2)
                    }
                }
                action()
            }
            content()
        }
    }
}

/** 注册表行：类型图标 + 「本机」标识 + 来源/实体数 + 独立一行的短 ID，编辑/删除交互保持不变。 */
@Composable
private fun DeviceRegistryItem(
    name: String,
    isThisClient: Boolean,
    source: String,
    entityCount: Int,
    deviceId: String,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(p.bgGlass2, RoundedCornerShape(t.radiusChip))
            .border(t.strokeWidth, p.hairline, RoundedCornerShape(t.radiusChip))
            .padding(t.space2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(p.accentSoft, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (isThisClient) Icons.Outlined.Smartphone else Icons.Outlined.Public,
                contentDescription = null,
                tint = p.accentInk,
                modifier = Modifier.size(t.iconSizeSm),
            )
        }
        Spacer(Modifier.size(t.space2))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(t.space1),
            ) {
                Text(
                    name,
                    style = t.fontMD.copy(fontWeight = FontWeight.Medium, color = p.textHi),
                    maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isThisClient) {
                    Text(
                        "本机",
                        style = t.fontXS.copy(color = p.accentInk, fontWeight = FontWeight.SemiBold),
                        modifier = Modifier
                            .background(p.accentPale, RoundedCornerShape(HyperStyle.shapeXs))
                            .padding(horizontal = t.space1, vertical = 2.dp),
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.size(t.space0))
            Text(
                source + (if (entityCount >= 0) " · $entityCount 实体" else ""),
                style = t.fontXS.copy(color = p.textMid),
                maxLines = 1,
            )
            Spacer(Modifier.size(t.space0))
            Text(
                deviceId,
                style = t.fontXS.copy(fontFamily = t.moneyFont, color = p.textLow),
                maxLines = 1,
            )
        }
        Spacer(Modifier.size(t.space1))
        Row(horizontalArrangement = Arrangement.spacedBy(t.space0)) {
            IconButtonSlot(icon = Icons.Outlined.Edit, contentDescription = "改名", onClick = onEdit)
            IconButtonSlot(icon = Icons.Outlined.Delete, contentDescription = "删除", onClick = onDelete)
        }
    }
}

/**
 * 「我的设备」页专属操作按钮：控件级圆角矩形 + 充足水平内边距。
 * 不用全局胶囊按钮（radiusPill = 999）：胶囊在 fullWidth = false 时宽度只包住文字，
 * 文字会贴到椭圆弧线上，形成「椭圆按钮、字与边框不协调」的观感。
 * 颜色与交互强度沿用 Palette / DesignTokens，明暗主题自适应。
 */
@Composable
private fun DeviceActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = RoundedCornerShape(t.radiusChip)
    Box(
        modifier = modifier
            .height(t.minTouch)
            .background(if (primary) p.accent else p.bgGlass1, shape)
            .border(t.strokeWidth, if (primary) p.accent else p.hairline, shape)
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = t.space3),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = t.fontSM.copy(
                fontWeight = FontWeight.SemiBold,
                color = if (primary) p.onAccent else p.textHi,
            ),
            maxLines = 1,
        )
    }
}

/** 状态标签：小圆角矩形 + 发丝描边，替代胶囊 Chip，避免椭圆边框贴字。 */
@Composable
private fun DeviceBadge(text: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val t = DesignTokens
    // 标签高度只比文字略高，12dp 圆角会接近半圆、看起来仍像胶囊；用 shapeXs 明确为圆角矩形
    val shape = RoundedCornerShape(HyperStyle.shapeXs)
    Text(
        text,
        style = t.fontXS.copy(fontWeight = FontWeight.SemiBold, color = p.accentInk),
        maxLines = 1,
        modifier = modifier
            .background(p.accentPale, shape)
            .border(t.strokeWidth, p.accent, shape)
            .padding(horizontal = t.space2, vertical = t.space0),
    )
}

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
        // 改名走「设备注册表」行内编辑；首次登记由「上报设置」的上报动作完成
        //（服务端 /sensors/report 会按 device_id 自动 upsert），因此不再单列注册名输入区。
        val ownDevice = devices?.firstOrNull { it.deviceId == ctx.sensorDeviceId }
        val ownName = ownDevice?.name?.takeIf { it.isNotBlank() }
        val webName = devices?.firstOrNull { it.deviceId == ctx.deviceId }
            ?.name?.takeIf { it.isNotBlank() }
        val currentDeviceName = ownName ?: webName?.let { "$it-原生" } ?: "原生客户端"
        val enabledCount = sensorDefs.count { sensorOn[it.key] ?: false }

        DeviceHeroCard(
            deviceName = currentDeviceName,
            entityCount = ownDevice?.entityCount ?: -1,
            deviceCount = devices?.size ?: 0,
            sensorOn = enabledCount,
            sensorTotal = sensorDefs.size,
            connected = devices != null && !msgErr,
        )

        DeviceSection(
            title = "HA 实例",
            icon = Icons.Outlined.Public,
            hint = "设备与实体所在的 Home Assistant 实例",
        ) {
            if (ctx.instances.isEmpty()) {
                EmptyState(title = "未发现实例", hint = "在服务器配置页刷新实例列表", showGlyph = false)
            } else {
                ctx.instances.forEachIndexed { i, ins ->
                    ListItemRow(
                        title = ins.name,
                        drawDivider = i < ctx.instances.size - 1,
                        trailingContent = {
                            if (ins.id == ctx.activeInstanceId) {
                                DeviceBadge("使用中")
                            } else {
                                DeviceActionButton("切换", onClick = { ctx.onSwitchInstance(ins.id) })
                            }
                        },
                    )
                }
            }
        }

        DeviceSection(
            title = "设备注册表",
            icon = Icons.Outlined.Devices,
            hint = "同一客户端的原生与网页套壳各占一条记录",
            action = {
                val n = devices?.size ?: 0
                if (n > 0) Text(
                    "共 $n 台",
                    style = t.fontXS.copy(color = p.textMid),
                    fontFamily = t.moneyFont,
                )
            },
        ) {
            val list = devices
            when {
                list == null -> Text("加载中…", style = t.fontSM.copy(color = p.textLow))
                list.isEmpty() -> EmptyState(
                    title = "暂无注册设备",
                    hint = "到下方「上报设置」点一次立即上报即可登记本客户端",
                    showGlyph = false,
                )
                else -> Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
                    list.forEach { d ->
                        val isThisClient = d.deviceId == ctx.sensorDeviceId
                        DeviceRegistryItem(
                            name = d.name,
                            isThisClient = isThisClient,
                            source = clientSource(ctx, d.deviceId),
                            entityCount = d.entityCount,
                            deviceId = d.deviceId,
                            onEdit = { editingId = d.deviceId; draft = d.name },
                            onDelete = { confirmDelete = d },
                        )
                        if (editingId == d.deviceId) {
                            // 行内编辑别名：与 Web 端一致的轻量交互
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(t.space1),
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    GlassField(value = draft, onValueChange = { draft = it }, placeholder = "设置别名")
                                }
                                DeviceActionButton("保存", onClick = { saveAlias(d) }, primary = true)
                                DeviceActionButton("取消", onClick = { editingId = null })
                            }
                        }
                    }
                }
            }
            StatusLine(msg, msgErr)
        }

        DeviceSection(
            title = "上报设置",
            icon = Icons.Outlined.Schedule,
            hint = "开关与间隔写入云端后立刻上报一次，之后按间隔自动更新",
            action = {
                val last = SensorContextStore.lastReportAt(context)
                Text(
                    intervalLabel(sensorInterval) + " · " + (if (last > 0L) timeFmt.format(Date(last)) else "尚未上报"),
                    style = t.fontXS.copy(color = p.textMid),
                    fontFamily = t.moneyFont,
                )
            },
        ) {
            Text("上报间隔", style = t.fontXS.copy(color = p.textLow))
            SegmentedControl(
                options = INTERVAL_OPTIONS.map { it.second },
                selectedIndex = INTERVAL_OPTIONS.indexOfFirst { it.first == sensorInterval }
                    .let { if (it < 0) 2 else it },
                onSelect = { i -> changeInterval(INTERVAL_OPTIONS[i].first) },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                DeviceActionButton(
                    "立即上报",
                    onClick = { ctx.onReportSensors("manual") },
                )
                DeviceActionButton(
                    "保存并注册",
                    primary = true,
                    modifier = Modifier.weight(1f),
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
                )
            }
            // 说明已上移到区块标题下的 hint，此处不再重复；仅保留操作结果反馈
            StatusLine(sensorMsg, sensorErr)
        }

        DeviceSection(
            title = "传感器开关",
            icon = Icons.Outlined.Sensors,
            hint = "选择需要同步到 Home Assistant 的传感器",
            action = {
                if (sensorDefs.isNotEmpty()) Text(
                    "已启用 $enabledCount/${sensorDefs.size}",
                    style = t.fontXS.copy(color = p.textMid),
                    fontFamily = t.moneyFont,
                )
            },
        ) {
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

// ---------------- 助手与 TTS ----------------

/** 选图：API 33+ 用系统图片选取器，低版本回退 GetContent（两处头像上传共用）。 */
@Composable
private fun ImagePicker(onPicked: (Uri) -> Unit): () -> Unit {
    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onPicked(uri)
    }
    val getContent = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) onPicked(uri)
    }
    return {
        if (Build.VERSION.SDK_INT >= 33) {
            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } else {
            getContent.launch("image/*")
        }
    }
}

/** 单选胶囊组：value 是提交值（空串 = 自动 / 默认），label 是展示文案。 */
@Composable
private fun ChipGroup(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    if (options.isEmpty()) return
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.space1),
    ) {
        options.forEach { (value, label) ->
            PillButton(
                text = label,
                onClick = { if (value != selected) onSelect(value) },
                selected = value == selected,
            )
        }
    }
}

@Composable
private fun AssistantSection(ctx: SettingsContext, onBack: () -> Unit) {
    val t = DesignTokens
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val prefsApi = remember(ctx.apiClient) { PrefsApi(ctx.apiClient) }
    val imApi = remember(ctx.apiClient) { ImApi(ctx.apiClient) }

    val agent by AssistantPrefs.agent.collectAsState()
    val engine by AssistantPrefs.ttsEngine.collectAsState()
    val voice by AssistantPrefs.edgeVoice.collectAsState()
    val autoRead by AssistantPrefs.chatTtsAuto.collectAsState()
    val rate by AssistantPrefs.ttsRate.collectAsState()
    val assistantName by AssistantPrefs.name.collectAsState()
    val assistantAvatar by AssistantPrefs.avatar.collectAsState()

    var agents by remember { mutableStateOf<List<ImApi.AgentInfo>>(emptyList()) }
    var engines by remember { mutableStateOf<List<ImApi.TtsServiceInfo>>(emptyList()) }
    var agentsErr by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var msgErr by remember { mutableStateOf(false) }
    var nameDraft by remember(assistantName) { mutableStateOf(assistantName) }

    // 进入时回显：偏好读本地 /prefs，引擎与智能体列表读 HA（HA 不可用只保留内置项）
    LaunchedEffect(Unit) {
        runCatching { AssistantPrefs.load() }
        runCatching { imApi.agents() }
            .onSuccess { agents = it.agents }
            .onFailure { agentsErr = "智能体列表加载失败：" + errText(it) }
        runCatching { imApi.ttsServices() }.onSuccess { engines = it.services }
    }

    fun save(key: String, value: String) {
        if (busy) {
            msg = "上一条保存还没结束，稍后再试"
            msgErr = true
            return
        }
        scope.launch {
            busy = true
            msg = ""
            msgErr = false
            runCatching { prefsApi.put(key to value) }
                .onSuccess {
                    when (key) {
                        PrefsApi.Keys.HA_ASSIST_AGENT -> AssistantPrefs.putAgent(value)
                        PrefsApi.Keys.TTS_ENGINE_APK -> AssistantPrefs.putTtsEngine(value)
                        PrefsApi.Keys.EDGE_VOICE -> AssistantPrefs.putEdgeVoice(value)
                        PrefsApi.Keys.CHAT_TTS_AUTO -> AssistantPrefs.putChatTtsAuto(value == "true")
                        PrefsApi.Keys.TTS_RATE -> AssistantPrefs.putTtsRate(value)
                        PrefsApi.Keys.ASSISTANT_NAME -> AssistantPrefs.putName(value)
                        PrefsApi.Keys.ASSISTANT_AVATAR -> AssistantPrefs.putAvatar(value)
                    }
                    msg = "已保存"
                }
                .onFailure { msg = "保存失败：" + errText(it); msgErr = true }
            busy = false
        }
    }

    val pickAvatar = ImagePicker { uri ->
        scope.launch {
            val data = AvatarRepository.loadAvatarDataUrl(context, uri)
            if (data == null) {
                msg = "读取图片失败"
                msgErr = true
                return@launch
            }
            save(PrefsApi.Keys.ASSISTANT_AVATAR, data)
        }
    }

    val displayName = assistantName.ifBlank { AssistantName }

    SectionScaffold(sectionTitle(SettingIds.ASSISTANT), onBack) {
        Section("对话智能体") {
            ChipGroup(
                options = listOf("" to "自动选择") + agents.map { it.id to it.name.ifBlank { it.id } },
                selected = agent,
                onSelect = { save(PrefsApi.Keys.HA_ASSIST_AGENT, it) },
            )
            StatusLine(agentsErr, true)
        }

        Section("TTS 引擎与语音") {
            ChipGroup(
                options = listOf("" to "自动", "edge" to "Edge TTS", "system" to "本机 TTS") +
                    engines.map { it.id to it.name.ifBlank { it.id } },
                selected = engine,
                onSelect = { save(PrefsApi.Keys.TTS_ENGINE_APK, it) },
            )
            if (engine == "edge") {
                ChipGroup(
                    options = listOf("" to "默认音色") + TtsService.edgeVoices(),
                    selected = voice,
                    onSelect = { save(PrefsApi.Keys.EDGE_VOICE, it) },
                )
            }
            if (engine == "system") {
                // 语速档位：远端可能存 "1.0" 之类的写法，取最接近的档位回显
                val rateOptions = listOf("0.75", "1", "1.25", "1.5")
                val r = rate.toFloatOrNull() ?: 1f
                val nearest = rateOptions.minByOrNull { kotlin.math.abs(it.toFloat() - r) } ?: "1"
                SegmentedControl(
                    options = rateOptions,
                    selectedIndex = rateOptions.indexOf(nearest),
                    onSelect = { i -> save(PrefsApi.Keys.TTS_RATE, rateOptions[i]) },
                )
            }
            Text(
                text = "引擎请求失败时回退本机系统 TTS；原生端「自动」由服务端智能选择引擎（优先 HA，失败用 Edge）。",
                style = t.fontXS.copy(color = p.textMid),
            )
        }

        Section("朗读偏好") {
            ListItemRow(
                title = "自动朗读助手回复",
                sub = "关闭时仅在助手气泡上点喇叭播放",
                onClick = { save(PrefsApi.Keys.CHAT_TTS_AUTO, (!autoRead).toString()) },
                trailingContent = {
                    GlassToggle(checked = autoRead, onCheckedChange = { save(PrefsApi.Keys.CHAT_TTS_AUTO, it.toString()) })
                },
            )
        }

        Section("助手形象") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(t.space2),
            ) {
                UserAvatar(AssistantUser, assistantAvatar.ifBlank { null }, 60.dp)
                Text(
                    text = "自定义名称与头像，聊天标题和会话列表优先显示；清除后恢复默认。",
                    style = t.fontXS.copy(color = p.textMid),
                    modifier = Modifier.weight(1f),
                )
            }
            FieldRow(
                label = "助手名称",
                value = nameDraft,
                onValueChange = { nameDraft = it },
                placeholder = AssistantName,
                hint = "留空则用默认「" + AssistantName + "」",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                PrimaryButton(
                    text = "保存名称",
                    onClick = { save(PrefsApi.Keys.ASSISTANT_NAME, nameDraft.trim()) },
                    enabled = nameDraft.trim() != assistantName,
                    loading = busy,
                    fullWidth = false,
                )
                SecondaryButton(
                    text = "上传头像",
                    onClick = { pickAvatar() },
                    enabled = !busy,
                    fullWidth = false,
                )
                SecondaryButton(
                    text = "清除头像",
                    onClick = { save(PrefsApi.Keys.ASSISTANT_AVATAR, "") },
                    enabled = assistantAvatar.isNotBlank() && !busy,
                    fullWidth = false,
                )
            }
        }

        StatusLine(msg, msgErr)
    }
}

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
