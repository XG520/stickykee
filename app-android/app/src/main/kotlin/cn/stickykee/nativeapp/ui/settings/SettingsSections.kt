package cn.stickykee.nativeapp.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Smartphone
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import cn.stickykee.nativeapp.common.api.AuthApi
import cn.stickykee.nativeapp.common.api.AssistantName
import cn.stickykee.nativeapp.common.api.AssistantUser
import cn.stickykee.nativeapp.common.api.DeviceApi
import cn.stickykee.nativeapp.common.api.ImApi
import cn.stickykee.nativeapp.common.api.PrefsApi
import cn.stickykee.nativeapp.common.api.SensorApi
import cn.stickykee.nativeapp.common.api.UserApi
import cn.stickykee.nativeapp.common.model.UserSession
import cn.stickykee.nativeapp.common.theme.ThemeCatalog
import cn.stickykee.nativeapp.service.AssistantPrefs
import cn.stickykee.nativeapp.service.DailyNotifyScheduler
import cn.stickykee.nativeapp.service.AvatarRepository
import cn.stickykee.nativeapp.service.FinanceAutoPrefs
import cn.stickykee.nativeapp.service.FinanceAutoUploader
import cn.stickykee.nativeapp.service.NativePrefs
import cn.stickykee.nativeapp.service.NotificationService
import cn.stickykee.nativeapp.service.StockReminderScheduler
import cn.stickykee.nativeapp.service.SensorContextStore
import cn.stickykee.nativeapp.service.TtsService
import cn.stickykee.nativeapp.service.UpdateChecker
import cn.stickykee.nativeapp.ui.components.UserAvatar
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.GlassConfirm
import cn.stickykee.nativeapp.ui.launcher.GridPreset
import cn.stickykee.nativeapp.ui.theme.ACCENTS
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkButtonStyle
import cn.stickykee.nativeapp.ui.design.SkChip
import cn.stickykee.nativeapp.ui.design.SkEmpty
import cn.stickykee.nativeapp.ui.design.SkField
import cn.stickykee.nativeapp.ui.design.SkIconBadge
import cn.stickykee.nativeapp.ui.design.SkIconButton
import cn.stickykee.nativeapp.ui.design.SkRow
import cn.stickykee.nativeapp.ui.design.SkRowValue
import cn.stickykee.nativeapp.ui.design.SkSectionLabel
import cn.stickykee.nativeapp.ui.design.SkSegmented
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkSwitch
import cn.stickykee.nativeapp.ui.design.SkTimeDialog
import cn.stickykee.nativeapp.ui.design.SkTopBar
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.design.skGlow
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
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
        SettingIds.WECHAT_PUSH -> WechatPushSection(ctx, onBack)
        SettingIds.NOTIFY_CHANNELS -> NotifyChannelsSection(ctx, onBack)
        SettingIds.ASSISTANT -> AssistantSection(ctx, onBack)
        // 主题商店是既有的独立详情页，由 ShellScreen 的 onOpenSection 直接路由到
        // Detail.ThemeStore；SettingsSectionScreen 拿不到 bus，故此处不重复实现。
        // 若误走到这里（例如外部直接 push SettingsSection("theme_store")），安全回退。
        SettingIds.THEME_STORE -> onBack()
        // 插件中心同样是独立详情页（Detail.PluginCenter），由 ShellScreen 的 onOpenSection 路由。
        SettingIds.PLUGIN_CENTER -> onBack()
        // 天气主题是独立详情页（Detail.WeatherTheme），由 ShellScreen 的 onOpenSection 路由。
        SettingIds.WEATHER_THEME -> onBack()
        else -> onBack()
    }
}

/** 二级页通用壳：v2 顶栏 + 返回 + 滚动内容（页边距 20dp、块间距 14dp，只用间距不画线） */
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
            SkTopBar(
                title = title,
                onBack = onBack,
            )
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().skGlow(LocalPalette.current.accentInk)) {
            Column(
                modifier = Modifier
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = Sk.pageH)
                    .padding(top = 6.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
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
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SkSectionLabel(text = title, trailing = { action() })
        SkSurface(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                content()
            }
        }
    }
}

/** 同一条注册表来自哪个客户端：同一部手机上原生与网页端各占一条记录。 */
private fun clientSource(ctx: SettingsContext, deviceId: String): String = when (deviceId) {
    ctx.sensorDeviceId -> "原生 APK"
    ctx.deviceId -> "网页端"
    else -> "其它客户端"
}

/** 传感器按功能分组（开关区按组折叠）。与服务端 SENSOR_DEFS 的 key 对应，未归类的落入「其它」。 */
private val SENSOR_GROUPS = listOf(
    "电量与充电" to setOf("battery_level", "battery_state"),
    "网络与连接" to setOf("connection_type", "network_quality", "wifi_ssid", "bssid", "public_ip"),
    "位置与出行" to setOf("geocoded_location", "car_speed", "car_heading", "driving", "trip_today", "altitude", "gps_accuracy", "gps_satellites"),
    "系统与设备" to setOf("screen_state", "light_sensor", "proximity", "current_time_zone", "last_update_trigger", "app_version"),
    "小米手环" to setOf("band_battery", "band_charging", "band_steps", "band_calories", "band_distance", "band_heart_rate", "band_hr_resting", "band_standing", "band_sleep", "band_spo2"),
    // 服务端计算型：设备不采集，由后端按北京时间算好推送（设置里打开即生效）
    "日历与节假日" to setOf("holiday", "holiday_next"),
)

private fun sensorGroupOf(key: String): String =
    SENSOR_GROUPS.firstOrNull { key in it.second }?.first ?: "其它"

/** 分组标题行：点击展开/收起，右侧显示该组已启用数。 */
@Composable
private fun GroupHeader(name: String, onCount: Int, total: Int, open: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Sk.shape(16.dp))
            .clickable(onClick = onClick)
            .background(Sk.surfaceHigh(), Sk.shape(16.dp))
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (open) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,
            contentDescription = if (open) "收起" else "展开",
            modifier = Modifier.size(18.dp),
            tint = p.accentInk,
        )
        Spacer(Modifier.width(10.dp))
        Text(name, modifier = Modifier.weight(1f), style = SkType.rowTitle, color = p.textHi)
        Text(
            "$onCount/$total",
            style = SkType.sub.copy(fontFamily = DesignTokens.moneyFont),
            color = if (onCount > 0) p.accentInk else p.textLow,
            modifier = Modifier
                .background(
                    if (onCount > 0) p.accent.copy(alpha = 0.14f) else Color.Transparent,
                    CircleShape,
                )
                .padding(horizontal = 9.dp, vertical = 3.dp),
        )
    }
}

/** 键值信息行：左侧弱化标签、右侧等宽数值，靠间距分组、不画线 */
@Composable
private fun LabeledValue(label: String, value: String) {
    val p = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f), style = SkType.body, color = p.textMid)
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = SkType.body.copy(color = p.textHi, fontFamily = DesignTokens.moneyFont),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 220.dp),
        )
    }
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
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SkField(
            value = value,
            onValueChange = onValueChange,
            placeholder = placeholder,
            label = label,
            visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardType = if (secret) KeyboardType.Password else if (label.contains("地址") || label.contains("URL")) KeyboardType.Uri else KeyboardType.Text,
        )
        hint?.let { Text(it, style = SkType.sub, color = p.textLow) }
    }
}

/** 行内结果反馈（成功 / 失败），替代 Web 端的 flash 消息。 */
@Composable
private fun StatusLine(text: String, isError: Boolean) {
    if (text.isBlank()) return
    val p = LocalPalette.current
    val tone = if (isError) p.err else p.ok
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Sk.mix(p.cardBg, tone, 0.12f), Sk.shape(14.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (isError) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = tone,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(text, style = SkType.sub, color = p.textHi)
    }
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
                    SkButton(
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
            SkButton(
                text = if (busy) "保存中…" else "保存",
                onClick = { if (!busy) submit() },
                fillWidth = true,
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
            SkButton(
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
                fillWidth = true,
            )
        }

        Section("全部用户") {
            val list = users
            when {
                list == null -> Text("加载中…", style = t.fontSM.copy(color = p.textLow))
                else -> Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
                    list.forEach { u ->
                        val isSelf = u.username == self
                        SkRow(
                            title = u.username + if (isSelf) "（我）" else "",
                            sub = permSummary(u),
                            trailing = {
                                Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                                    SkButton(style = SkButtonStyle.Secondary, 
                                        text = if (expanded == u.username) "收起" else "编辑",
                                        onClick = {
                                            expanded = if (expanded == u.username) null else u.username
                                            pwDraft = ""
                                        },
                                        fillWidth = false,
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
                                SkSegmented(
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
                                SkButton(style = SkButtonStyle.Secondary, 
                                    text = "重置密码",
                                    onClick = {
                                        if (pwDraft.length < 6) { msg = "新密码至少 6 位"; msgErr = true }
                                        else act {
                                            userApi.update(u.username, pwDraft, null)
                                            pwDraft = ""
                                        }
                                    },
                                    fillWidth = true,
                                )
                                if (!isSelf) {
                                    SkButton(style = SkButtonStyle.Secondary, 
                                        text = "删除用户",
                                        onClick = { confirmDelete = u },
                                        fillWidth = true,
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
    val shape = Sk.shape(Sk.radiusCard)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(18.dp, shape, ambientColor = p.accent, spotColor = p.accent)
            .background(Sk.mix(Sk.surface(), p.accent, 0.14f), shape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SkIconBadge(
                icon = Icons.Rounded.Smartphone,
                tone = p.accentInk,
                solid = true,
                size = 46.dp,
                glyphSize = 22.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                // 状态点 + 文字双线索，放在有宽度约束的列内，避免长文案挤出卡片边缘
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("本机设备", style = SkType.sub, color = p.textMid, maxLines = 1)
                    Box(Modifier.size(6.dp).background(if (connected) p.ok else p.err, CircleShape))
                    Text(
                        if (connected) "已连接" else "未连接",
                        style = SkType.label, color = if (connected) p.ok else p.err,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    deviceName,
                    style = SkType.title, color = p.textHi,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth()) {
            HeroStat(
                label = "注册设备",
                value = if (deviceCount >= 0) "$deviceCount" else "—",
                modifier = Modifier.weight(1f),
            )
            HeroStat(
                label = "HA 实体",
                value = if (entityCount >= 0) "$entityCount" else "—",
                modifier = Modifier.weight(1f),
            )
            HeroStat(
                label = "传感器",
                value = "$sensorOn/$sensorTotal",
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun HeroStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    Column(
        modifier = modifier
            .background(Sk.surfaceHigh(), Sk.shape(18.dp))
            .padding(vertical = 12.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 「21/23」这类比值数字比单个数字宽得多，三等分栏位放不下会被裁掉尾数，
        // 长文案时降一档字号保证完整显示（单数字仍用大号数字体）。
        val valueStyle = if (value.length >= 4) {
            SkType.title.copy(fontSize = 22.sp)
        } else {
            SkType.number
        }
        Text(
            value,
            style = valueStyle,
            color = p.textHi,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.height(4.dp))
        Text(label, style = SkType.label, color = p.textLow, maxLines = 1)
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
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SkIconBadge(
                    icon = icon,
                    tone = p.accentInk,
                    size = 38.dp,
                    glyphSize = 19.dp,
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            title,
                            style = SkType.rowTitle,
                            color = p.textHi,
                            maxLines = 1,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(8.dp))
                        action()
                    }
                    if (hint != null) {
                        Spacer(Modifier.height(3.dp))
                        Text(hint, style = SkType.sub, color = p.textLow, maxLines = 2)
                    }
                }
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Sk.surfaceHigh(), RoundedCornerShape(20.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SkIconBadge(
            icon = if (isThisClient) Icons.Outlined.Smartphone else Icons.Outlined.Public,
            tone = p.accentInk,
            size = 36.dp,
            glyphSize = 18.dp,
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                name,
                style = SkType.rowTitle,
                color = p.textHi,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (isThisClient) {
                    Text(
                        "本机",
                        style = SkType.label.copy(fontWeight = FontWeight.SemiBold),
                        color = p.accentInk,
                        maxLines = 1,
                        modifier = Modifier
                            .background(p.accentPale, RoundedCornerShape(8.dp))
                            .padding(horizontal = 7.dp, vertical = 1.dp),
                    )
                }
                Text(
                    source + (if (entityCount >= 0) " · $entityCount 实体" else ""),
                    style = SkType.sub,
                    color = p.textMid,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(1.dp))
            Text(
                deviceId,
                style = SkType.label.copy(fontFamily = DesignTokens.moneyFont),
                color = p.textLow,
                maxLines = 1,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            SkIconButton(icon = Icons.Outlined.Edit, contentDescription = "改名", onClick = onEdit)
            SkIconButton(icon = Icons.Outlined.Delete, contentDescription = "删除", onClick = onDelete)
        }
    }
}

/**
 * 「我的设备」页专属操作按钮：控件级圆角矩形 + 充足水平内边距。
 * 不用全局胶囊按钮（radiusPill = 999）：胶囊在 fillWidth = false 时宽度只包住文字，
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

/** 状态标签：浅底小圆角，不加描边，避免线框感。 */
@Composable
private fun DeviceBadge(text: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Text(
        text,
        style = SkType.label.copy(fontWeight = FontWeight.SemiBold),
        color = p.accentInk,
        maxLines = 1,
        modifier = modifier
            .background(p.accentPale, RoundedCornerShape(8.dp))
            .padding(horizontal = 9.dp, vertical = 3.dp),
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
        android.util.Log.d("SettingsSensor", "toggle $key=$on enter")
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
                SkEmpty(title = "未发现实例", hint = "在服务器配置页刷新实例列表")
            } else {
                ctx.instances.forEachIndexed { i, ins ->
                    SkRow(
                        title = ins.name,
                        trailing = {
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
            hint = "同一客户端的原生与网页端各占一条记录",
            action = {
                val n = devices?.size ?: 0
                if (n > 0) Text(
                    "共 $n 台",
                    style = SkType.sub,
                    color = p.textMid,
                    fontFamily = t.moneyFont,
                )
            },
        ) {
            val list = devices
            when {
                list == null -> Text("加载中…", style = t.fontSM.copy(color = p.textLow))
                list.isEmpty() -> SkEmpty(
                    title = "暂无注册设备",
                    hint = "到下方「上报设置」点一次立即上报即可登记本客户端",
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
                                    SkField(value = draft, onValueChange = { draft = it }, placeholder = "设置别名")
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
                    style = SkType.sub,
                    color = p.textMid,
                    fontFamily = t.moneyFont,
                )
            },
        ) {
            Text("上报间隔", style = t.fontXS.copy(color = p.textLow))
            SkSegmented(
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
                    style = SkType.sub,
                    color = p.textMid,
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

    // 京东金融（积存金）凭据：按字段逐条填写，保存时由客户端拼成标准 Cookie 串
    var jdConfigured by remember { mutableStateOf(false) }
    var jdPtKey by remember { mutableStateOf("") }
    var jdPtPin by remember { mutableStateOf("") }
    var jdEid by remember { mutableStateOf("") }
    var jdSid by remember { mutableStateOf("") }
    var jdBusy by remember { mutableStateOf(false) }
    var jdMsg by remember { mutableStateOf("") }
    var jdErr by remember { mutableStateOf(false) }
    var jdInfo by remember { mutableStateOf("") }
    // 短信登录面板（WebView 走官方 H5 登录页，登录态回填到同一个凭证接口）
    var showJdLogin by remember { mutableStateOf(false) }

    // 京东创作者中心：发布量化报告用的独立 Cookie（与京东金融凭据分开保存）
    var creatorConfigured by remember { mutableStateOf(false) }
    var creatorOk by remember { mutableStateOf(false) }
    var creatorCookie by remember { mutableStateOf("") }
    var creatorBusy by remember { mutableStateOf(false) }
    var creatorMsg by remember { mutableStateOf("") }
    var creatorErr by remember { mutableStateOf(false) }
    var creatorInfo by remember { mutableStateOf("") }

    fun jdFields() {
        jdPtKey = ""; jdPtPin = ""; jdEid = ""; jdSid = ""
    }

    // 逐字段拼装：只拼接已填写的项，避免出现空的 key=
    fun jdCookieString(): String {
        val parts = mutableListOf<String>()
        if (jdPtKey.isNotBlank()) parts += "pt_key=${jdPtKey.trim()}"
        if (jdPtPin.isNotBlank()) parts += "pt_pin=${jdPtPin.trim()}"
        if (jdEid.isNotBlank()) parts += "3AB9D23F7A4B3C9B=${jdEid.trim()}"
        if (jdSid.isNotBlank()) parts += "sid=${jdSid.trim()}"
        return parts.joinToString("; ")
    }

    fun applyJdConfigured(v: Boolean) {
        jdConfigured = v
        if (!v) jdInfo = ""
    }

    fun saveJd() = scope.launch {
        if (jdPtKey.isBlank() || jdPtPin.isBlank()) {
            jdMsg = "请至少填写 pt_key 与 pt_pin 两项"; jdErr = true; return@launch
        }
        val cookie = jdCookieString()
        jdBusy = true; jdMsg = ""; jdErr = false
        runCatching {
            ctx.apiClient.putJson("jd/config", buildJsonObject { put("cookie", cookie) })
        }.onSuccess { el ->
            applyJdConfigured(true)
            jdFields()
            jdInfo = jdSummaryText((el as? JsonObject)?.get("snapshot") as? JsonObject)
            jdMsg = "凭证校验通过，已保存并生效"
        }.onFailure {
            jdMsg = errText(it); jdErr = true
        }
        jdBusy = false
    }

    fun refreshJd() = scope.launch {
        jdBusy = true; jdMsg = ""; jdErr = false
        runCatching { ctx.apiClient.getJson("jd/account") }.onSuccess { el ->
            jdInfo = jdSummaryText((el as? JsonObject)?.get("snapshot") as? JsonObject)
            jdMsg = "已刷新账户数据"
        }.onFailure {
            jdInfo = ""; jdMsg = errText(it); jdErr = true
        }
        jdBusy = false
    }

    fun clearJd() = scope.launch {
        jdBusy = true; jdMsg = ""; jdErr = false
        runCatching { ctx.apiClient.exec(io.ktor.http.HttpMethod.Delete, "jd/config") }.onSuccess {
            applyJdConfigured(false)
            jdFields()
            jdMsg = "已清除已保存的凭证"
        }.onFailure {
            jdMsg = errText(it); jdErr = true
        }
        jdBusy = false
    }

    // 进入页面时读取「是否已配置」；已配置则静默拉一次账户摘要
    LaunchedEffect(ctx.apiClient) {
        runCatching { ctx.apiClient.getJson("jd/status") }.onSuccess { el ->
            val configured = ((el as? JsonObject)?.get("configured") as? JsonPrimitive)?.booleanOrNull ?: false
            applyJdConfigured(configured)
            if (configured) runCatching { ctx.apiClient.getJson("jd/account") }.onSuccess { acc ->
                jdInfo = jdSummaryText((acc as? JsonObject)?.get("snapshot") as? JsonObject)
            }
        }
    }

    fun applyCreatorStatus(el: JsonObject?) {
        creatorConfigured = (el?.get("configured") as? JsonPrimitive)?.booleanOrNull ?: false
        creatorOk = (el?.get("creator_ok") as? JsonPrimitive)?.booleanOrNull ?: false
        val name = (el?.get("user_name") as? JsonPrimitive)?.contentOrNull.orEmpty()
        val uid = (el?.get("uid") as? JsonPrimitive)?.contentOrNull.orEmpty()
        creatorInfo = listOf(name, uid).filter { it.isNotBlank() }.joinToString(" · ")
        val msg = (el?.get("message") as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (msg.isNotBlank()) {
            creatorMsg = msg
            creatorErr = !creatorOk
        }
    }

    fun saveCreatorConfig() = scope.launch {
        val cookie = creatorCookie.trim()
        if (cookie.isBlank()) {
            creatorMsg = "请先粘贴创作者中心（creator.jr.jd.com）请求里的完整 Cookie"
            creatorErr = true
            return@launch
        }
        creatorBusy = true; creatorMsg = ""; creatorErr = false
        runCatching {
            ctx.apiClient.putJson("creator/config", buildJsonObject { put("cookie", cookie) }) as? JsonObject
        }.onSuccess { el ->
            creatorCookie = ""
            applyCreatorStatus(el)
            creatorConfigured = true
            creatorOk = true
            creatorMsg = (el?.get("message") as? JsonPrimitive)?.contentOrNull ?: "创作者中心登录态校验通过，已保存并生效"
            creatorErr = false
        }.onFailure {
            creatorMsg = errText(it)
            creatorErr = true
        }
        creatorBusy = false
    }

    fun clearCreatorConfig() = scope.launch {
        creatorBusy = true; creatorMsg = ""; creatorErr = false
        runCatching { ctx.apiClient.exec(io.ktor.http.HttpMethod.Delete, "creator/config") }.onSuccess {
            creatorConfigured = false
            creatorOk = false
            creatorCookie = ""
            creatorInfo = ""
            creatorMsg = "已清除创作者中心 Cookie"
            creatorErr = false
        }.onFailure {
            creatorMsg = errText(it)
            creatorErr = true
        }
        creatorBusy = false
    }

    LaunchedEffect(ctx.apiClient) {
        runCatching { ctx.apiClient.getJson("creator/status") }.onSuccess { el ->
            applyCreatorStatus(el as? JsonObject)
        }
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
                SkButton(style = SkButtonStyle.Secondary, text = "保存", onClick = { saveToken() })
                if (lp.haTokenConfigured) {
                    SkButton(style = SkButtonStyle.Secondary, text = "清除", onClick = {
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

        Section("京东金融（积存金）") {
            Text(
                "推荐直接用京东账号登录（手机号 + 短信验证码）：登录态由应用内官方登录页读出，提交服务端校验并加密存储，" +
                    "只存在服务端、绑定当前账号，不会回传手机。下方 Cookie 字段是抓包手工兜底，二选一即可。",
                style = t.fontXS.copy(color = p.textLow),
            )
            LabeledValue("状态", if (jdConfigured) "已配置" else "未配置")
            FieldRow(
                "pt_key（必填）",
                jdPtKey,
                { jdPtKey = it },
                if (jdConfigured) "更新请重新填写本次抓包的值" else "抓包 Cookie 里的 pt_key 值",
                hint = "登录态主凭据，通常以 AAJ 开头",
            )
            FieldRow(
                "pt_pin（必填）",
                jdPtPin,
                { jdPtPin = it },
                if (jdConfigured) "更新请重新填写本次抓包的值" else "抓包 Cookie 里的 pt_pin 值",
                hint = "京东账号标识，形如 jd_xxxxxx",
            )
            FieldRow(
                "3AB9D23F7A4B3C9B（选填）",
                jdEid,
                { jdEid = it },
                "设备指纹 eid，用于获取实时金价",
                hint = "选填；用于实时金价接口，更新时建议一并填写",
            )
            FieldRow(
                "sid（选填）",
                jdSid,
                { jdSid = it },
                "风险校验 sid",
                hint = "选填；大部分场景可不填",
            )
            StatusLine(jdMsg, jdErr)
            Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                SkButton(
                    style = SkButtonStyle.Primary,
                    text = if (jdBusy) "处理中…" else "用京东账号登录",
                    onClick = { if (!jdBusy) showJdLogin = true },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                SkButton(
                    style = SkButtonStyle.Secondary,
                    text = if (jdBusy) "处理中…" else "保存并验证",
                    onClick = { if (!jdBusy) saveJd() },
                )
                if (jdConfigured) {
                    SkButton(
                        style = SkButtonStyle.Secondary,
                        text = "刷新账户",
                        onClick = { if (!jdBusy) refreshJd() },
                    )
                    SkButton(
                        style = SkButtonStyle.Secondary,
                        text = "清除",
                        onClick = { if (!jdBusy) clearJd() },
                    )
                }
            }
            if (showJdLogin) {
                JdLoginDialog(
                    onDismiss = { showJdLogin = false },
                    onSaved = { info ->
                        applyJdConfigured(true)
                        jdFields()
                        jdMsg = info
                        jdErr = false
                        // 登录态刚生效，顺手把账户摘要拉一次，省得用户再点「刷新账户」
                        scope.launch {
                            runCatching { ctx.apiClient.getJson("jd/account") }.onSuccess { el ->
                                jdInfo = jdSummaryText((el as? JsonObject)?.get("snapshot") as? JsonObject)
                            }
                        }
                    },
                    saveCookie = { cookie ->
                        val el = ctx.apiClient.putJson(
                            "jd/config",
                            buildJsonObject { put("cookie", cookie) },
                        ) as? JsonObject
                        jdInfo = jdSummaryText(el?.get("snapshot") as? JsonObject)
                        (el?.get("message") as? JsonPrimitive)?.contentOrNull
                            ?: "登录态校验通过，已加密保存"
                    },
                )
            }
            if (jdInfo.isNotBlank()) {
                Text(jdInfo, style = t.fontSM.copy(color = p.textHi))
            }
        }

        Section("京东创作者中心") {
            Text(
                "把量化分析报告发布为京东金融创作者中心文章。创作者中心（creator.jr.jd.com）的登录态与上方京东金融 Cookie 可能不同，" +
                    "这里单独保存并校验，不影响积存金监控。",
                style = t.fontXS.copy(color = p.textLow),
            )
            LabeledValue(
                "状态",
                when {
                    !creatorConfigured -> "未配置"
                    creatorOk -> "已连接"
                    else -> "待验证"
                },
            )
            if (creatorInfo.isNotBlank()) LabeledValue("创作者账号", creatorInfo)
            FieldRow(
                "Cookie",
                creatorCookie,
                { creatorCookie = it },
                "粘贴 creator.jr.jd.com 请求里的完整 Cookie",
                secret = true,
                hint = "浏览器登录 creator.jr.jd.com → 开发者工具 Network → 任选一个 creatorservice 请求 → 复制请求头 Cookie 整段粘贴",
            )
            StatusLine(creatorMsg, creatorErr)
            Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                SkButton(
                    style = SkButtonStyle.Primary,
                    text = if (creatorBusy) "验证中…" else "保存并验证",
                    modifier = Modifier.weight(1f),
                    fillWidth = false,
                    enabled = !creatorBusy,
                    onClick = { saveCreatorConfig() },
                )
                if (creatorConfigured) {
                    SkButton(
                        style = SkButtonStyle.Secondary,
                        text = "清除",
                        modifier = Modifier.weight(1f),
                        fillWidth = false,
                        enabled = !creatorBusy,
                        onClick = { clearCreatorConfig() },
                    )
                }
            }
        }

        Section("AI 配置") {
            if (isAdmin) {
                Text(
                    "全局配置作为所有未单独配置用户的兜底；每个用户仍可在自己的接口与密钥里填写并优先使用。",
                    style = t.fontXS.copy(color = p.textLow),
                )
                SkSegmented(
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
                SkButton(style = SkButtonStyle.Secondary, text = if (aiBusy) "处理中…" else "保存", onClick = { if (!aiBusy) saveAi() })
                SkButton(style = SkButtonStyle.Secondary, text = "测试连接", onClick = { if (!aiBusy) testAi() })
            }
        }

        if (isAdmin) {
            Section("快递条码库") {
                FieldRow("淘宝 AppKey", barcodeKey, { barcodeKey = it }, "AppKey",
                    hint = "初始化：保存后扫码商品识别立即生效")
                FieldRow("淘宝 AppSecret", barcodeSecret, { barcodeSecret = it }, "AppSecret", secret = true)
                FieldRow("ApiZero Key", apizeroKey, { apizeroKey = it }, "留空则使用匿名额度（约 5 次/天）")
                StatusLine(barcodeMsg, barcodeErr)
                SkButton(style = SkButtonStyle.Secondary, text = "保存", onClick = { saveBarcode() })
            }
        }
    }
}

/**
 * 微信通知（管理员）：微信测试号模板消息配置。
 * 与 Web 端「设置 → 接口与密钥 → 微信通知」同源（/api/v1/wechat/config）：
 * secret / 推送密钥只回传「是否已配置」，输入框留空即保留原值。
 */
@Composable
private fun WechatPushSection(ctx: SettingsContext, onBack: () -> Unit) {
    val t = DesignTokens
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()

    var loaded by remember { mutableStateOf(false) }
    var loadErr by remember { mutableStateOf("") }

    var appId by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var templateId by remember { mutableStateOf("") }
    var receiversDraft by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("") }
    var pushKey by remember { mutableStateOf("") }
    var hasSecret by remember { mutableStateOf(false) }
    var hasPushKey by remember { mutableStateOf(false) }
    var configured by remember { mutableStateOf(false) }
    var notifyMonitor by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var isErr by remember { mutableStateOf(false) }

    fun apply(el: JsonObject) {
        appId = el.str("appid").orEmpty()
        templateId = el.str("template_id").orEmpty()
        baseUrl = el.str("base_url").orEmpty()
        notifyMonitor = el.bool("notify_monitor")
        hasSecret = el.bool("has_secret")
        hasPushKey = el.bool("has_push_key")
        configured = el.bool("configured")
        val list = (el["receivers"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .orEmpty()
        receiversDraft = list.joinToString(", ")
        secret = ""
        pushKey = ""
    }

    // 逗号 / 中文逗号 / 分号 / 空白都算分隔符，去重后最多 100 个
    fun parseReceivers(raw: String): List<String> =
        raw.split(',', '，', ';', '；', ' ', '\n', '\t')
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    LaunchedEffect(ctx.apiClient) {
        runCatching { ctx.apiClient.getJson("wechat/config") }
            .onSuccess { el -> (el as? JsonObject)?.let { apply(it) } }
            .onFailure { loadErr = errText(it) }
        loaded = true
    }

    fun saveConfig() = scope.launch {
        busy = true; msg = ""; isErr = false
        val receivers = parseReceivers(receiversDraft).take(100)
        val body = buildJsonObject {
            put("appid", appId.trim())
            put("template_id", templateId.trim())
            put("receivers", buildJsonArray { receivers.forEach { add(JsonPrimitive(it)) } })
            put("base_url", baseUrl.trim())
            put("notify_monitor", notifyMonitor)
            // 留空表示保留原值，避免误把已保存的凭据清空
            if (secret.trim().isNotEmpty()) put("secret", secret.trim())
            if (pushKey.trim().isNotEmpty()) put("push_key", pushKey.trim())
        }
        runCatching { ctx.apiClient.putJson("wechat/config", body) }
            .onSuccess { el ->
                (el as? JsonObject)?.let { apply(it) }
                msg = if (configured) "配置已保存" else "已保存，但配置仍不完整（需 appid、secret、模板 ID 与接收者）"
                isErr = !configured
            }
            .onFailure { msg = errText(it); isErr = true }
        busy = false
    }

    fun sendTest() = scope.launch {
        busy = true; msg = ""; isErr = false
        runCatching { ctx.apiClient.postJson("wechat/test") }
            .onSuccess { el ->
                val obj = el as? JsonObject
                val sent = obj?.str("sent").orEmpty()
                val total = obj?.str("total").orEmpty()
                msg = "测试消息已发送：$sent/$total 成功"
            }
            .onFailure { msg = errText(it); isErr = true }
        busy = false
    }

    SectionScaffold(sectionTitle(SettingIds.WECHAT_PUSH), onBack) {
        if (!loaded) {
            Section("读取配置") {
                Text(
                    if (loadErr.isBlank()) "正在从服务器读取…" else "读取失败",
                    style = t.fontSM.copy(color = p.textLow),
                )
                if (loadErr.isNotBlank()) StatusLine(loadErr, true)
            }
            return@SectionScaffold
        }

        Section("状态") {
            LabeledValue("配置", if (configured) "已配置" else "未配置（需 appid / secret / 模板 ID / 接收者）")
            Text(
                "在微信公众平台「测试号」页面获取 appid 与 appsecret；模板正文需含 {{title.DATA}} 与 " +
                    "{{content.DATA}}，接收者须先扫码关注该测试号。Secret 与推送密钥加密保存在服务端，不会回传手机。",
                style = t.fontXS.copy(color = p.textLow),
            )
        }

        Section("测试号凭据") {
            FieldRow("AppID", appId, { appId = it }, "测试号 appid")
            FieldRow(
                "AppSecret", secret, { secret = it },
                if (hasSecret) "已配置，留空表示不修改" else "测试号 appsecret",
                secret = true,
            )
            FieldRow("模板 ID", templateId, { templateId = it }, "模板消息 template_id")
        }

        Section("接收者与跳转") {
            FieldRow(
                "接收者 OpenID", receiversDraft, { receiversDraft = it },
                "多个用逗号分隔，最多 100 个",
                hint = "已添加 ${parseReceivers(receiversDraft).size} 个；只有已关注测试号的微信号能收到消息",
            )
            FieldRow(
                "详情页 Base URL", baseUrl, { baseUrl = it }, "https://你的域名（可选）",
                hint = "点消息跳到 /detail?id=…；公网必须 https，内网可用 http",
            )
            FieldRow(
                "推送密钥", pushKey, { pushKey = it },
                if (hasPushKey) "已配置，留空表示不修改" else "可选，至少 8 位",
                secret = true,
                hint = "外部脚本调 /wxsend 时放在 X-Push-Key 请求头",
            )
        }

        Section("提醒") {
            ToggleRow(
                title = "监控告警同步推送",
                sub = "积存金监控触发提醒时额外发一条微信",
                checked = notifyMonitor,
                onChange = { notifyMonitor = it },
            )
            Text(
                "保存配置后生效；关闭只影响微信，不影响 App 与手环提醒。",
                style = t.fontXS.copy(color = p.textLow),
            )
        }

        Section("操作") {
            StatusLine(msg, isErr)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(t.space1),
            ) {
                SkButton(
                    style = SkButtonStyle.Primary,
                    text = if (busy) "处理中…" else "保存配置",
                    onClick = { if (!busy) saveConfig() },
                    modifier = Modifier.weight(1f),
                    fillWidth = false,
                )
                SkButton(
                    style = SkButtonStyle.Secondary,
                    text = "发送测试",
                    onClick = { if (!busy && configured) sendTest() },
                    modifier = Modifier.weight(1f),
                    fillWidth = false,
                )
            }
        }
    }
}

/**
 * 通知渠道（管理员）：HA 通知转发开关 + 微信 / 企业微信 / 钉钉 / QQ / 邮件 独立开关。
 * 与 Web 端「设置 → 接口与密钥 → 通知渠道」同源（/api/v1/notify/config）：
 * webhook / 密钥 / 密码只回传「是否已配置」，输入框留空即保留原值（清空请到 Web 端操作）。
 */
@Composable
private fun NotifyChannelsSection(ctx: SettingsContext, onBack: () -> Unit) {
    val t = DesignTokens
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()

    var loaded by remember { mutableStateOf(false) }
    var loadErr by remember { mutableStateOf("") }

    var haForward by remember { mutableStateOf(false) }
    var wechatEnabled by remember { mutableStateOf(false) }
    var wechatConfigured by remember { mutableStateOf(false) }

    var wecomEnabled by remember { mutableStateOf(false) }
    var wecomWebhook by remember { mutableStateOf("") }
    var hasWecomWebhook by remember { mutableStateOf(false) }
    var wecomConfigured by remember { mutableStateOf(false) }

    var dingtalkEnabled by remember { mutableStateOf(false) }
    var dingtalkWebhook by remember { mutableStateOf("") }
    var dingtalkSecret by remember { mutableStateOf("") }
    var hasDingtalkWebhook by remember { mutableStateOf(false) }
    var hasDingtalkSecret by remember { mutableStateOf(false) }
    var dingtalkConfigured by remember { mutableStateOf(false) }

    var qqEnabled by remember { mutableStateOf(false) }
    var qqAppId by remember { mutableStateOf("") }
    var qqAppSecret by remember { mutableStateOf("") }
    var qqTargetType by remember { mutableStateOf("group") }
    var qqTargetId by remember { mutableStateOf("") }
    var hasQqSecret by remember { mutableStateOf(false) }
    var qqConfigured by remember { mutableStateOf(false) }

    var emailEnabled by remember { mutableStateOf(false) }
    var emailHost by remember { mutableStateOf("") }
    var emailPort by remember { mutableStateOf("587") }
    var emailUsername by remember { mutableStateOf("") }
    var emailPassword by remember { mutableStateOf("") }
    var emailFrom by remember { mutableStateOf("") }
    var emailTo by remember { mutableStateOf("") }
    var emailTls by remember { mutableStateOf("starttls") }
    var hasEmailPassword by remember { mutableStateOf(false) }
    var emailConfigured by remember { mutableStateOf(false) }

    var enabledCount by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var isErr by remember { mutableStateOf(false) }

    fun apply(el: JsonObject) {
        fun obj(k: String): JsonObject? = el[k] as? JsonObject
        val wx = obj("wechat")
        wechatEnabled = wx?.bool("enabled") ?: false
        wechatConfigured = wx?.bool("configured") ?: false
        haForward = obj("ha_forward")?.bool("enabled") ?: false
        val wc = obj("wecom")
        wecomEnabled = wc?.bool("enabled") ?: false
        hasWecomWebhook = wc?.bool("has_webhook") ?: false
        wecomConfigured = wc?.bool("configured") ?: false
        val dt = obj("dingtalk")
        dingtalkEnabled = dt?.bool("enabled") ?: false
        hasDingtalkWebhook = dt?.bool("has_webhook") ?: false
        hasDingtalkSecret = dt?.bool("has_secret") ?: false
        dingtalkConfigured = dt?.bool("configured") ?: false
        val qq = obj("qq")
        qqEnabled = qq?.bool("enabled") ?: false
        qqAppId = qq?.str("app_id").orEmpty()
        qqTargetType = qq?.str("target_type").takeUnless { it.isNullOrBlank() } ?: "group"
        qqTargetId = qq?.str("target_id").orEmpty()
        hasQqSecret = qq?.bool("has_secret") ?: false
        qqConfigured = qq?.bool("configured") ?: false
        val em = obj("email")
        emailEnabled = em?.bool("enabled") ?: false
        emailHost = em?.str("host").orEmpty()
        val port = em?.str("port").orEmpty()
        emailPort = port.ifBlank { "587" }
        emailUsername = em?.str("username").orEmpty()
        emailFrom = em?.str("from").orEmpty()
        emailTls = em?.str("tls").takeUnless { it.isNullOrBlank() } ?: "starttls"
        hasEmailPassword = em?.bool("has_password") ?: false
        emailConfigured = em?.bool("configured") ?: false
        emailTo = (em?.get("to") as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?.joinToString(", ").orEmpty()
        enabledCount = (el["enabled_channels"] as? JsonArray)?.size ?: 0
        // 凭据不回传：清空输入，避免把旧值当新值再提交
        wecomWebhook = ""
        dingtalkWebhook = ""
        dingtalkSecret = ""
        qqAppSecret = ""
        emailPassword = ""
    }

    fun parseReceivers(raw: String): List<String> =
        raw.split(',', '，', ';', '；', ' ', '\n', '\t')
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    LaunchedEffect(ctx.apiClient) {
        runCatching { ctx.apiClient.getJson("notify/config") }
            .onSuccess { el -> (el as? JsonObject)?.let { apply(it) } }
            .onFailure { loadErr = errText(it) }
        loaded = true
    }

    fun saveConfig() = scope.launch {
        busy = true; msg = ""; isErr = false
        val body = buildJsonObject {
            put("ha_forward_enabled", haForward)
            put("wechat_enabled", wechatEnabled)
            put("wecom_enabled", wecomEnabled)
            put("dingtalk_enabled", dingtalkEnabled)
            put("qq_enabled", qqEnabled)
            put("qq_app_id", qqAppId.trim())
            put("qq_target_type", qqTargetType)
            put("qq_target_id", qqTargetId.trim())
            put("email_enabled", emailEnabled)
            put("email_host", emailHost.trim())
            put("email_port", emailPort.toIntOrNull() ?: 0)
            put("email_username", emailUsername.trim())
            put("email_from", emailFrom.trim())
            put("email_tls", emailTls)
            put("email_to", buildJsonArray { parseReceivers(emailTo).forEach { add(JsonPrimitive(it)) } })
            // 留空表示保留原值，避免误把已保存的凭据清空
            if (wecomWebhook.trim().isNotEmpty()) put("wecom_webhook", wecomWebhook.trim())
            if (dingtalkWebhook.trim().isNotEmpty()) put("dingtalk_webhook", dingtalkWebhook.trim())
            if (dingtalkSecret.trim().isNotEmpty()) put("dingtalk_secret", dingtalkSecret.trim())
            if (qqAppSecret.trim().isNotEmpty()) put("qq_app_secret", qqAppSecret.trim())
            if (emailPassword.trim().isNotEmpty()) put("email_password", emailPassword.trim())
        }
        runCatching { ctx.apiClient.putJson("notify/config", body) }
            .onSuccess { el ->
                (el as? JsonObject)?.let { apply(it) }
                msg = "渠道配置已保存"
                isErr = false
            }
            .onFailure { msg = errText(it); isErr = true }
        busy = false
    }

    fun testChannel(channel: String) = scope.launch {
        busy = true; msg = ""; isErr = false
        runCatching {
            ctx.apiClient.postJson("notify/test", buildJsonObject { put("channel", channel) })
        }
            .onSuccess { el ->
                msg = notifyResultText(el)
                isErr = msg.startsWith("没有渠道发送成功") || msg.contains("失败")
            }
            .onFailure { msg = errText(it); isErr = true }
        busy = false
    }

    SectionScaffold(sectionTitle(SettingIds.NOTIFY_CHANNELS), onBack) {
        if (!loaded) {
            Section("读取配置") {
                Text(
                    if (loadErr.isBlank()) "正在从服务器读取…" else "读取失败",
                    style = t.fontSM.copy(color = p.textLow),
                )
                if (loadErr.isNotBlank()) StatusLine(loadErr, true)
            }
            return@SectionScaffold
        }

        Section("HA 通知转发") {
            ToggleRow(
                title = "转发 HA 通知",
                sub = "HA 新通知按已启用渠道发送；积存金等系统通知不重复转发",
                checked = haForward,
                onChange = { haForward = it },
            )
            Text(
                "已启用 $enabledCount 个渠道。保存后生效，手动测试不受此开关影响。",
                style = t.fontXS.copy(color = p.textLow),
            )
        }

        Section("微信") {
            ToggleRow(
                title = "发送到微信",
                sub = if (wechatConfigured) "已配置（复用微信通知卡片）" else "未配置，请先在「微信通知」里填写",
                checked = wechatEnabled,
                onChange = { wechatEnabled = it },
            )
        }

        Section("企业微信") {
            ToggleRow(
                title = "发送到企业微信",
                sub = "群机器人 Webhook",
                checked = wecomEnabled,
                onChange = { wecomEnabled = it },
            )
            FieldRow(
                "Webhook", wecomWebhook, { wecomWebhook = it },
                if (hasWecomWebhook) "已配置，留空表示不修改" else "https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=…",
                secret = true,
            )
        }

        Section("钉钉") {
            ToggleRow(
                title = "发送到钉钉",
                sub = "群机器人 Webhook，可选加签密钥",
                checked = dingtalkEnabled,
                onChange = { dingtalkEnabled = it },
            )
            FieldRow(
                "Webhook", dingtalkWebhook, { dingtalkWebhook = it },
                if (hasDingtalkWebhook) "已配置，留空表示不修改" else "https://oapi.dingtalk.com/robot/send?access_token=…",
                secret = true,
            )
            FieldRow(
                "加签密钥", dingtalkSecret, { dingtalkSecret = it },
                if (hasDingtalkSecret) "已配置，留空表示不修改" else "SEC 开头，可选",
                secret = true,
            )
        }

        Section("QQ") {
            ToggleRow(
                title = "发送到 QQ",
                sub = "官方 QQ 机器人（群 / 频道），主动消息受官方配额限制",
                checked = qqEnabled,
                onChange = { qqEnabled = it },
            )
            FieldRow("AppID", qqAppId, { qqAppId = it }, "机器人 AppID")
            FieldRow(
                "AppSecret", qqAppSecret, { qqAppSecret = it },
                if (hasQqSecret) "已配置，留空表示不修改" else "机器人 AppSecret",
                secret = true,
            )
            Text("推送目标", style = t.fontXS.copy(color = p.textLow))
            SkSegmented(
                options = listOf("QQ 群", "QQ 频道"),
                selectedIndex = if (qqTargetType == "channel") 1 else 0,
                onSelect = { qqTargetType = if (it == 1) "channel" else "group" },
            )
            FieldRow(
                if (qqTargetType == "channel") "频道 ID" else "群 OpenID",
                qqTargetId, { qqTargetId = it },
                if (qqTargetType == "channel") "频道 ID" else "group_openid",
            )
        }

        Section("邮件") {
            ToggleRow(
                title = "发送到邮件",
                sub = "SMTP 直发，支持 STARTTLS / SSL",
                checked = emailEnabled,
                onChange = { emailEnabled = it },
            )
            FieldRow("SMTP 服务器", emailHost, { emailHost = it }, "如 smtp.qq.com")
            FieldRow("端口", emailPort, { emailPort = it }, "默认 587 / SSL 用 465", hint = "留空自动按加密方式选择端口")
            Text("加密方式", style = t.fontXS.copy(color = p.textLow))
            SkSegmented(
                options = listOf("STARTTLS", "SSL", "不加密"),
                selectedIndex = when (emailTls) {
                    "ssl" -> 1
                    "none" -> 2
                    else -> 0
                },
                onSelect = { emailTls = listOf("starttls", "ssl", "none")[it] },
            )
            FieldRow("登录用户名", emailUsername, { emailUsername = it }, "通常是邮箱地址")
            FieldRow(
                "密码 / 授权码", emailPassword, { emailPassword = it },
                if (hasEmailPassword) "已配置，留空表示不修改" else "SMTP 密码或授权码",
                secret = true,
            )
            FieldRow("发件人", emailFrom, { emailFrom = it }, "发件人邮箱地址")
            FieldRow(
                "收件人", emailTo, { emailTo = it }, "多个用逗号分隔",
                hint = "已添加 ${parseReceivers(emailTo).size} 个",
            )
        }

        Section("保存与测试") {
            StatusLine(msg, isErr)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(t.space1),
            ) {
                SkButton(
                    style = SkButtonStyle.Primary,
                    text = if (busy) "处理中…" else "保存配置",
                    onClick = { if (!busy) saveConfig() },
                    modifier = Modifier.weight(1f),
                    fillWidth = false,
                )
                SkButton(
                    style = SkButtonStyle.Secondary,
                    text = "测试已启用渠道",
                    onClick = { if (!busy && enabledCount > 0) testChannel("") },
                    modifier = Modifier.weight(1f),
                    fillWidth = false,
                )
            }
            Text(
                "也可以单独测试：" +
                    buildList {
                        if (wechatConfigured) add("微信")
                        if (wecomConfigured) add("企业微信")
                        if (dingtalkConfigured) add("钉钉")
                        if (qqConfigured) add("QQ")
                        if (emailConfigured) add("邮件")
                    }.joinToString(" / ").ifBlank { "暂无已配置渠道" },
                style = t.fontXS.copy(color = p.textLow),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                if (wecomConfigured) {
                    SkButton(text = "测试企业微信", onClick = { if (!busy) testChannel("wecom") }, style = SkButtonStyle.Secondary, fillWidth = false)
                }
                if (dingtalkConfigured) {
                    SkButton(text = "测试钉钉", onClick = { if (!busy) testChannel("dingtalk") }, style = SkButtonStyle.Secondary, fillWidth = false)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                if (qqConfigured) {
                    SkButton(text = "测试 QQ", onClick = { if (!busy) testChannel("qq") }, style = SkButtonStyle.Secondary, fillWidth = false)
                }
                if (emailConfigured) {
                    SkButton(text = "测试邮件", onClick = { if (!busy) testChannel("email") }, style = SkButtonStyle.Secondary, fillWidth = false)
                }
            }
            Text(
                "凭据只在服务端加密保存；需要清除已保存的 Webhook / 密钥时请到 Web 端「通知渠道」勾选清除。",
                style = t.fontXS.copy(color = p.textLow),
            )
        }
    }
}

/** 通知渠道测试结果：汇总成功渠道与失败原因（失败信息来自服务端脱敏后的错误）。 */
private fun notifyResultText(el: JsonElement): String {
    val o = el as? JsonObject ?: return "已发送"
    fun strOf(v: JsonElement?): String? = (v as? JsonPrimitive)?.contentOrNull
    val labels = mapOf(
        "wechat" to "微信", "wecom" to "企业微信", "dingtalk" to "钉钉",
        "qq" to "QQ", "email" to "邮件",
    )
    val sent = (o["sent"] as? JsonArray)?.mapNotNull { strOf(it) }
        ?.map { labels[it] ?: it }.orEmpty()
    val failed = (o["channels"] as? JsonArray)?.mapNotNull { it as? JsonObject }
        ?.filterNot { it.bool("ok") }
        ?.map {
            val ch = it.str("channel").orEmpty()
            "${labels[ch] ?: ch}：${it.str("error").orEmpty()}"
        }.orEmpty()
    var text = if (sent.isNotEmpty()) "已发送：${sent.joinToString("、")}" else "没有渠道发送成功"
    if (failed.isNotEmpty()) text += "；失败：${failed.joinToString("；")}"
    return text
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

/** 京东金融账户摘要：只取关键几项，避免在设置页堆砌长文本。 */
private fun jdSummaryText(snap: JsonObject?): String {
    if (snap == null) return ""
    fun str(k: String): String = (snap[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    fun obj(k: String): JsonObject? = snap[k] as? JsonObject
    fun num(o: JsonObject?, k: String): Double =
        ((o?.get(k) as? JsonPrimitive)?.contentOrNull)?.toDoubleOrNull() ?: 0.0
    fun fmt(v: Double): String = String.format(java.util.Locale.ROOT, "%.2f", v)

    val assets = obj("assets")
    val price = obj("price")
    val account = listOf(str("jrid"), str("gold_account")).filter { it.isNotBlank() }.joinToString(" · ")
    val lines = mutableListOf<String>()
    if (account.isNotBlank()) lines += "账户：$account"
    lines += "持仓 ${fmt(num(assets, "total_gram"))} 克（可用 ${fmt(num(assets, "available_gram"))} 克）" +
        " · 成本均价 ¥${fmt(num(assets, "avg_cost_price"))}"
    lines += "卖出价 ¥${fmt(num(price, "sell_price"))} · 持仓市值 ¥${fmt(num(snap, "market_value"))}"
    lines += "浮动盈亏 ¥${fmt(num(snap, "floating_pnl"))}（${fmt(num(snap, "floating_pnl_rate"))}%）" +
        " · 持仓 ${((snap["holdings"] as? kotlinx.serialization.json.JsonArray)?.size ?: 0)} 笔"
    return lines.joinToString("\n")
}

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

/** 单选胶囊组：value 是提交值（空串 = 自动 / 默认），label 是展示文案；自动换行，不横向截断。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipGroup(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    if (options.isEmpty()) return
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { (value, label) ->
            SkChip(
                text = label,
                selected = value == selected,
                onClick = { if (value != selected) onSelect(value) },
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
                SkSegmented(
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
            SkRow(
                title = "自动朗读助手回复",
                sub = "关闭时仅在助手气泡上点喇叭播放",
                onClick = { save(PrefsApi.Keys.CHAT_TTS_AUTO, (!autoRead).toString()) },
                trailing = {
                    SkSwitch(checked = autoRead, onCheckedChange = { save(PrefsApi.Keys.CHAT_TTS_AUTO, it.toString()) })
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
            SkButton(
                text = "保存名称",
                onClick = { save(PrefsApi.Keys.ASSISTANT_NAME, nameDraft.trim()) },
                enabled = nameDraft.trim() != assistantName,
                loading = busy,
                fillWidth = true,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SkButton(
                    style = SkButtonStyle.Secondary,
                    text = "上传头像",
                    onClick = { pickAvatar() },
                    modifier = Modifier.weight(1f),
                    enabled = !busy,
                    fillWidth = false,
                )
                SkButton(
                    style = SkButtonStyle.Secondary,
                    text = "清除头像",
                    onClick = { save(PrefsApi.Keys.ASSISTANT_AVATAR, "") },
                    modifier = Modifier.weight(1f),
                    enabled = assistantAvatar.isNotBlank() && !busy,
                    fillWidth = false,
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
            SkButton(style = SkButtonStyle.Secondary, text = "修改服务器地址", onClick = ctx.onChangeServer, fillWidth = true)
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
                SkRow(
                    title = scopeName(scope),
                    sub = if (sc.pending.contains(scope)) "本地改动待上传" else "与云端一致",
                    trailing = {
                        Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                            SkButton(style = SkButtonStyle.Secondary, text = "上传", onClick = { ctx.onSync(scope, "upload") }, fillWidth = false)
                            SkButton(style = SkButtonStyle.Secondary, text = "下载", onClick = { ctx.onSync(scope, "download") }, fillWidth = false)
                        }
                    },
                )
            }
        }
        Section("同步设置") {
            Text("冲突策略", style = t.fontXS.copy(color = p.textLow))
            SkSegmented(
                options = listOf("本地优先", "云端优先"),
                selectedIndex = if (cfg.policy == "server") 1 else 0,
                onSelect = { i -> ctx.onSyncConfig(cfg.copy(policy = listOf("local", "server")[i])) },
            )
            Text("网络超时", style = t.fontXS.copy(color = p.textLow))
            SkSegmented(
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
                title = "自动上传",
                sub = "布局改动后防抖自动同步到服务端",
                checked = cfg.autoUpload,
                onChange = { ctx.onSyncConfig(cfg.copy(autoUpload = it)) },
            )
            ToggleRow(
                title = "自动下载",
                sub = "登录或进入 App 后自动拉取云端布局备份",
                checked = cfg.autoDownload,
                onChange = { ctx.onSyncConfig(cfg.copy(autoDownload = it)) },
            )
            ToggleRow(
                title = "云端推送热刷新",
                sub = "收到服务端广播时自动拉取最新布局",
                checked = cfg.remotePushRefresh,
                onChange = { ctx.onSyncConfig(cfg.copy(remotePushRefresh = it)) },
            )
        }
        Section("操作") {
            SkButton(style = SkButtonStyle.Secondary, 
                text = "重试上次失败的同步",
                onClick = { SCOPE_ORDER.forEach { ctx.onSync(it, "auto") } },
                fillWidth = true,
            )
            Text(
                text = "本地改动会自动上传，登录后自动拉取云端备份；同步失败不会回滚本地布局，可直接手动重试。",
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
    SkRow(
        title = title,
        sub = sub,
        onClick = { onChange(!checked) },
        trailing = { SkSwitch(checked = checked, onCheckedChange = onChange) },
    )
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
            SkSegmented(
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ACCENTS.forEach { option ->
                    val swatch = if (theme.config.mode == "dark") option.dark else option.light
                    val selected = theme.config.accent == option.key
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(swatch)
                            .border(
                                if (selected) 3.dp else 1.dp,
                                if (selected) p.textHi else p.hairline,
                                CircleShape,
                            )
                            .clickable {
                                if (!selected) {
                                    scope.launch { theme.save(theme.config.copy(accent = option.key)) }
                                }
                            },
                    )
                }
            }
        }
        Section("主题包") {
            val applied = theme.store.state.appliedId
            SkRow(
                title = "主题商店",
                sub = if (applied.isBlank()) "还没有应用主题包" else "当前使用已应用的主题包",
                icon = Icons.Filled.Storefront,
                tone = p.accentInk,
                trailing = { SkRowValue(text = friendlyThemeName(applied)) },
                onClick = ctx.onThemeStore,
                showChevron = true,
            )
            // 主题定制：字体 / 图标 / 单图标 / 动效 / 背景 / 桌面网格，纯原生渲染、实时预览
            SkRow(
                title = "主题定制",
                sub = "字体 · 图标 · 动效 · 背景",
                icon = Icons.Outlined.Tune,
                tone = p.info,
                onClick = ctx.onThemeStudio,
                showChevron = true,
            )
        }
    }
}

/** 主题包 id → 可读名（行尾展示用，避免一长串 slug） */
internal fun friendlyThemeName(id: String): String {
    val key = id.trim()
    if (key.isBlank()) return "未应用"
    // 优先在内置目录里按 id 取名：新增内置主题不必再手工维护映射表
    ThemeCatalog.BUILT_IN.firstOrNull { it.id == key }?.name?.let { return it }
    if (key == ThemeCatalog.FNOS_DEFAULT_ID || key == "builtin-default") return "飞牛默认"
    // 自定义主题（ThemeStudioScreen 里保存的那套）id 固定为 custom
    if (key == "custom") return "我的主题"
    return when (key) {
        "aurora-night" -> "极光之夜"
        "geo-grid" -> "几何网格"
        // 其余未知 id（如未在目录登记的在线主题）统一显示「自定义主题」，
        // 不再把 slug 生硬截成 "builtin au…" 这类半成品。
        else -> "自定义主题"
    }
}

// ---------------- 桌面排版 ----------------
@Composable
private fun LayoutSection(ctx: SettingsContext, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val theme = ctx.theme
    SectionScaffold(sectionTitle(SettingIds.LAYOUT), onBack) {
        Section("网格排版") {
            SkSegmented(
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
                    SkRow(title = "微信 / 支付宝支付通知入账", sub = "待上传 $pending 条")
                }
                SkSwitch(
                    checked = autoEnabled,
                    onCheckedChange = {
                        autoEnabled = it
                        FinanceAutoPrefs.setEnabled(context, it)
                    },
                )
            }
            SkButton(style = SkButtonStyle.Secondary, 
                text = "系统通知使用权设置",
                onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                },
                fillWidth = true,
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
    var stockOn by remember { mutableStateOf(NativePrefs.isNotifyEnabled(context, NativePrefs.NotifyType.STOCK)) }
    var billOn by remember { mutableStateOf(NativePrefs.isNotifyEnabled(context, NativePrefs.NotifyType.BILL)) }
    var budgetOn by remember { mutableStateOf(NativePrefs.isNotifyEnabled(context, NativePrefs.NotifyType.BUDGET)) }
    var updateOn by remember { mutableStateOf(NativePrefs.isNotifyEnabled(context, NativePrefs.NotifyType.UPDATE)) }
    var dndWindow by remember { mutableStateOf(NativePrefs.isDndWindowEnabled(context)) }
    var dndStart by remember { mutableStateOf(NativePrefs.dndStart(context)) }
    var dndEnd by remember { mutableStateOf(NativePrefs.dndEnd(context)) }
    // 正在编辑哪一项的时间（类型名 / dnd_start / dnd_end）
    var editingTime by remember { mutableStateOf<String?>(null) }
    // 提醒正文预览：进页面先重算一次，稍后回读（后台线程写 prefs）
    var billPreview by remember { mutableStateOf(NativePrefs.billReminderSummary(context)) }
    var budgetPreview by remember { mutableStateOf(NativePrefs.budgetReminderSummary(context)) }
    var islandSupported by remember { mutableStateOf(NotificationService.islandSupported(context)) }
    var islandFocusVersion by remember { mutableStateOf(NotificationService.islandFocusVersion(context)) }
    var islandGranted by remember { mutableStateOf(NotificationService.islandPermissionGranted(context)) }
    var overlayGranted by remember { mutableStateOf(NotificationService.canDrawOverlays(context)) }
    var fullScreenGranted by remember { mutableStateOf(NotificationService.canUseFullScreenIntent(context)) }

    fun refreshNotif() {
        notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else true
    }
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { refreshNotif() }

    fun refreshPlatformPerms() {
        islandSupported = NotificationService.islandSupported(context)
        islandFocusVersion = NotificationService.islandFocusVersion(context)
        islandGranted = NotificationService.islandPermissionGranted(context)
        overlayGranted = NotificationService.canDrawOverlays(context)
        fullScreenGranted = NotificationService.canUseFullScreenIntent(context)
    }
    val permLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(permLifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshPlatformPerms()
                refreshNotif()
            }
        }
        permLifecycleOwner.lifecycle.addObserver(obs)
        onDispose { permLifecycleOwner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(Unit) {
        cn.stickykee.nativeapp.service.NotifySummaryRefresher.refreshAsync(context)
        kotlinx.coroutines.delay(2500)
        billPreview = NativePrefs.billReminderSummary(context)
        budgetPreview = NativePrefs.budgetReminderSummary(context)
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
        Section("通知权限") {
            SkRow(
                title = "系统通知",
                sub = if (notifGranted) "已授权，提醒可正常弹出" else "未授权，所有提醒都不会弹",
                icon = if (notifGranted) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                tone = if (notifGranted) p.ok else p.warn,
                trailing = {
                    SkRowValue(
                        text = if (notifGranted) "已授权" else "未授权",
                        color = if (notifGranted) p.ok else p.warn,
                    )
                },
            )
            if (!notifGranted) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SkButton(
                        style = SkButtonStyle.Secondary,
                        text = "主动询问",
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        fillWidth = false,
                    )
                    SkButton(
                        style = SkButtonStyle.Ghost,
                        text = "系统设置",
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                })
                            }
                        },
                        fillWidth = false,
                    )
                }
            } else {
                SkButton(
                    style = SkButtonStyle.Secondary,
                    text = "发一条测试通知",
                    onClick = { NotificationService.showTest(context) },
                    fillWidth = true,
                )
            }
        }

        Section("小米超级岛与来电唤醒") {
            val focusVersionLabel = when (islandFocusVersion) {
                3 -> "OS3 超级岛"
                2 -> "OS2 焦点通知"
                1 -> "OS1 焦点通知"
                else -> "未识别协议版本"
            }
            SkRow(
                title = "小米超级岛",
                sub = when {
                    !islandSupported -> "当前系统不支持超级岛"
                    islandGranted -> "焦点通知已开启 · $focusVersionLabel"
                    else -> "未开启，点下方去授权"
                },
                icon = if (islandSupported && islandGranted) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                tone = if (islandSupported && islandGranted) p.ok else p.warn,
                trailing = {
                    SkRowValue(
                        text = when {
                            !islandSupported -> "不支持"
                            islandGranted -> "已开启"
                            else -> "需开启"
                        },
                        color = if (islandSupported && islandGranted) p.ok else p.warn,
                    )
                },
            )
            if (islandSupported && !islandGranted) {
                SkButton(
                    style = SkButtonStyle.Secondary,
                    text = "去开启超级岛（焦点通知）权限",
                    onClick = { NotificationService.openAppNotificationSettings(context) },
                    fillWidth = true,
                )
            }
            SkRow(
                title = "悬浮通知（来电/查找手机）",
                sub = if (overlayGranted) {
                    "已授权，来电和查找手机可悬浮"
                } else {
                    "未授权，无法悬浮来电或查找手机"
                },
                icon = if (overlayGranted) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                tone = if (overlayGranted) p.ok else p.warn,
                trailing = {
                    SkRowValue(
                        text = if (overlayGranted) "已授权" else "未授权",
                        color = if (overlayGranted) p.ok else p.warn,
                    )
                },
            )
            if (!overlayGranted) {
                SkButton(
                    style = SkButtonStyle.Secondary,
                    text = "允许显示在其他应用上层",
                    onClick = { NotificationService.openOverlaySettings(context) },
                    fillWidth = true,
                )
            }
            SkRow(
                title = "全屏来电唤醒",
                sub = if (fullScreenGranted) {
                    "已授权，锁屏可亮屏全屏"
                } else {
                    "未授权，锁屏不能全屏唤醒"
                },
                icon = if (fullScreenGranted) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                tone = if (fullScreenGranted) p.ok else p.warn,
                trailing = {
                    SkRowValue(
                        text = if (fullScreenGranted) "已授权" else "未授权",
                        color = if (fullScreenGranted) p.ok else p.warn,
                    )
                },
            )
            if (!fullScreenGranted) {
                SkButton(
                    style = SkButtonStyle.Secondary,
                    text = "允许全屏通知（来电唤醒）",
                    onClick = { NotificationService.openFullScreenIntentSettings(context) },
                    fillWidth = true,
                )
            }
            SkButton(
                style = SkButtonStyle.Secondary,
                text = "发一条超级岛测试通知",
                onClick = { NotificationService.showTest(context) },
                fillWidth = true,
            )
        }

        Section("提醒类型") {
            ToggleRow(
                title = "消息通知",
                sub = "新消息弹系统通知；关掉即免打扰",
                checked = !dnd,
                onChange = { dnd = !it; NativePrefs.setImDnd(context, dnd) },
            )
            ToggleRow(
                title = "库存提醒",
                sub = "每日按点提醒临期与需要补货的物品",
                checked = stockOn,
                onChange = {
                    stockOn = it
                    NativePrefs.setNotifyEnabled(context, NativePrefs.NotifyType.STOCK, it)
                    StockReminderScheduler.apply(context)
                },
            )
            if (stockOn) {
                ReminderTimeRow(
                    label = "库存提醒时间",
                    time = NativePrefs.notifyTime(context, NativePrefs.NotifyType.STOCK),
                    onClick = { editingTime = NativePrefs.NotifyType.STOCK },
                )
            }
            ToggleRow(
                title = "账单到期",
                sub = "周期账单临近到期时提醒（3 天内）",
                checked = billOn,
                onChange = {
                    billOn = it
                    NativePrefs.setNotifyEnabled(context, NativePrefs.NotifyType.BILL, it)
                    DailyNotifyScheduler.apply(context)
                },
            )
            if (billOn) {
                ReminderTimeRow(
                    label = "账单提醒时间",
                    time = NativePrefs.notifyTime(context, NativePrefs.NotifyType.BILL),
                    onClick = { editingTime = NativePrefs.NotifyType.BILL },
                )
                NotifyPreview(billPreview, "暂无临期账单，不会打扰")
            }
            ToggleRow(
                title = "预算提醒",
                sub = "某个分类已用超过 80% 时提醒",
                checked = budgetOn,
                onChange = {
                    budgetOn = it
                    NativePrefs.setNotifyEnabled(context, NativePrefs.NotifyType.BUDGET, it)
                    DailyNotifyScheduler.apply(context)
                },
            )
            if (budgetOn) {
                ReminderTimeRow(
                    label = "预算提醒时间",
                    time = NativePrefs.notifyTime(context, NativePrefs.NotifyType.BUDGET),
                    onClick = { editingTime = NativePrefs.NotifyType.BUDGET },
                )
                NotifyPreview(budgetPreview, "暂无接近上限的分类")
            }
            ToggleRow(
                title = "应用更新提醒",
                sub = "服务端有新版本时弹一条",
                checked = updateOn,
                onChange = {
                    updateOn = it
                    NativePrefs.setNotifyEnabled(context, NativePrefs.NotifyType.UPDATE, it)
                },
            )
        }

        Section("免打扰时段") {
            ToggleRow(
                title = "按时段静音提醒",
                sub = "时段内库存 / 账单 / 预算不弹",
                checked = dndWindow,
                onChange = {
                    dndWindow = it
                    NativePrefs.setDndWindowEnabled(context, it)
                },
            )
            if (dndWindow) {
                ReminderTimeRow(
                    label = "开始",
                    time = dndStart,
                    onClick = { editingTime = "dnd_start" },
                )
                ReminderTimeRow(
                    label = "结束",
                    time = dndEnd,
                    onClick = { editingTime = "dnd_end" },
                )
                Text(
                    if (dndStart > dndEnd) "跨零点：${dndStart} 至次日 ${dndEnd}" else "每天 ${dndStart} 至 ${dndEnd}",
                    style = SkType.label,
                    color = p.textLow,
                )
            }
        }
        Section("通话铃声") {
            SkRow(
                title = "来电铃声",
                sub = ringName,
                icon = Icons.Outlined.Schedule,
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillAction(text = "选择", onClick = { pickRing() })
                        if (ringUri.isNotBlank()) {
                            PillAction(
                                text = "恢复默认",
                                onClick = {
                                    ringUri = ""
                                    NativePrefs.setCallRingtoneUri(context, "")
                                },
                            )
                        }
                    }
                },
            )
            Text(
                "铃声保存在本机；语音通话来电时立即生效。",
                style = SkType.sub,
                color = p.textLow,
            )
        }
    }

    // 时间全部走点选，不手输
    editingTime?.let { target ->
        val current = when (target) {
            "dnd_start" -> dndStart
            "dnd_end" -> dndEnd
            else -> NativePrefs.notifyTime(context, target)
        }
        SkTimeDialog(
            initial = current,
            onDismiss = { editingTime = null },
            onConfirm = { picked ->
                when (target) {
                    "dnd_start" -> {
                        dndStart = picked
                        NativePrefs.setDndStart(context, picked)
                    }
                    "dnd_end" -> {
                        dndEnd = picked
                        NativePrefs.setDndEnd(context, picked)
                    }
                    else -> {
                        NativePrefs.setNotifyTime(context, target, picked)
                        if (target == NativePrefs.NotifyType.STOCK) {
                            StockReminderScheduler.apply(context)
                        } else {
                            DailyNotifyScheduler.apply(context)
                        }
                    }
                }
                editingTime = null
            },
            title = when (target) {
                "dnd_start" -> "免打扰开始"
                "dnd_end" -> "免打扰结束"
                NativePrefs.NotifyType.STOCK -> "库存提醒时间"
                NativePrefs.NotifyType.BILL -> "账单提醒时间"
                else -> "预算提醒时间"
            },
        )
    }
}

/** 提醒正文预览：让用户看到「到点会弹什么」，空串时给出不打扰说明。 */
@Composable
private fun NotifyPreview(text: String, emptyHint: String) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 8.dp)) {
        Text(
            if (text.isBlank()) emptyHint else "预览：$text",
            style = SkType.label,
            color = if (text.isBlank()) p.textLow else p.textMid,
        )
    }
}

/** 提醒时间行：右侧显示当前时间 + 「选择」，点开 SkTimeDialog */
@Composable
private fun ReminderTimeRow(label: String, time: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = SkType.sub, color = p.textMid, modifier = Modifier.weight(1f))
        Text(
            time,
            style = SkType.rowTitle.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
            color = p.accentInk,
        )
        Spacer(Modifier.width(8.dp))
        PillAction(text = "选择", onClick = onClick)
    }
}

/** 行尾小胶囊操作（34dp），避免在列表行里塞满高主按钮 */
@Composable
private fun PillAction(text: String, onClick: () -> Unit, primary: Boolean = false) {
    val p = LocalPalette.current
    Box(
        modifier = Modifier
            .height(34.dp)
            .background(
                if (primary) p.accentSoft else p.bgGlass1,
                Sk.shape(17.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = SkType.label.copy(fontWeight = FontWeight.SemiBold),
            color = if (primary) p.accentInk else p.textHi,
            maxLines = 1,
        )
    }
}

// ---------------- 关于 ----------------
@Composable
private fun AboutSection(ctx: SettingsContext, onBack: () -> Unit) {
    val context = LocalContext.current
    val p = LocalPalette.current
    val versionName = remember(context) {
        @Suppress("DEPRECATION")
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: "—"
    }
    val updateState by UpdateChecker.state.collectAsState()
    val available = updateState.available
    val currentVersion = updateState.currentVersion.ifBlank { versionName }
    LaunchedEffect(Unit) {
        if (UpdateChecker.state.value.available == null && !UpdateChecker.state.value.checking) {
            UpdateChecker.checkAsync(context, manual = true)
        }
    }
    SectionScaffold(sectionTitle(SettingIds.ABOUT), onBack) {
        // 应用身份卡：图标徽章 + 名称 + 版本，取代干巴巴的两行键值
        SkSurface(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SkIconBadge(
                    icon = Icons.Filled.Storefront,
                    tone = p.accentInk,
                    size = 52.dp,
                    glyphSize = 24.dp,
                    solid = true,
                )
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("StickyKee", style = SkType.title, color = p.textHi)
                    Spacer(Modifier.height(3.dp))
                    Text("原生客户端 · 智能家居工作台", style = SkType.sub, color = p.textMid)
                }
            }
        }
        Section("应用信息") {
            SkRow(
                title = "版本号",
                icon = Icons.Outlined.Info,
                trailing = { SkRowValue(text = versionName) },
            )
            SkRow(
                title = "包名",
                icon = Icons.Outlined.Devices,
                trailing = { SkRowValue(text = context.packageName, maxWidth = 150.dp) },
            )
            SkRow(
                title = "当前账号",
                icon = Icons.Outlined.Info,
                trailing = { SkRowValue(text = ctx.session.username.ifBlank { "未登录" }) },
            )
        }
        Section("应用更新") {
            SkRow(
                title = "当前版本",
                icon = Icons.Outlined.Info,
                trailing = { SkRowValue(text = "v$currentVersion") },
            )
            SkRow(
                title = "检查更新",
                icon = Icons.Outlined.Schedule,
                onClick = {
                    if (!updateState.checking && !updateState.downloading) {
                        UpdateChecker.checkAsync(context, manual = true)
                    }
                },
                trailing = {
                    val status = when {
                        updateState.checking -> "检查中…"
                        updateState.downloading -> "下载中 ${updateState.progress}%"
                        available != null -> "发现 v${available.version}"
                        updateState.message.isNotBlank() -> updateState.message
                        else -> "点击检查"
                    }
                    SkRowValue(text = status, maxWidth = 150.dp)
                },
            )
            if (updateState.error.isNotBlank()) {
                Text(
                    text = updateState.error,
                    style = SkType.sub,
                    color = p.err,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            if (available != null) {
                SkButton(
                    text = if (updateState.downloading) {
                        "正在下载 ${updateState.progress}%"
                    } else {
                        "立即更新到 v${available.version}"
                    },
                    onClick = { UpdateChecker.downloadAndInstall(context) },
                    loading = updateState.downloading,
                    enabled = !updateState.downloading,
                    fillWidth = true,
                )
                if (updateState.message.isNotBlank()) {
                    Text(
                        text = updateState.message,
                        style = SkType.sub,
                        color = p.textMid,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
        SkButton(
            text = "退出登录",
            onClick = ctx.onLogout,
            style = SkButtonStyle.Danger,
            fillWidth = true,
        )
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
