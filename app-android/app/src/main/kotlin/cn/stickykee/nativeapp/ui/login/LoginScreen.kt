package cn.stickykee.nativeapp.ui.login

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.ApiException
import cn.stickykee.nativeapp.common.api.AuthApi
import cn.stickykee.nativeapp.common.api.NetTls
import cn.stickykee.nativeapp.common.model.Addr
import cn.stickykee.nativeapp.common.model.ServerConfig
import cn.stickykee.nativeapp.common.model.UserSession
import cn.stickykee.nativeapp.common.model.activeAddr
import cn.stickykee.nativeapp.common.model.normalizedServerUrl
import cn.stickykee.nativeapp.common.server.ServerConfigRepository
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import cn.stickykee.nativeapp.security.CredentialVault
import cn.stickykee.nativeapp.ui.components.GlassConfirm
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.components.SegmentedControl
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkIconBadge
import cn.stickykee.nativeapp.ui.design.SkIconButton
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkSwitch
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Motion
import cn.stickykee.nativeapp.ui.theme.motionMs
import cn.stickykee.nativeapp.ui.theme.appBackground
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(
    repo: ServerConfigRepository,
    kv: KeyValueStore,
    vault: CredentialVault,
    apiFor: (String) -> AuthApi,
    onLoginSuccess: (UserSession, String) -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val scope = rememberCoroutineScope()

    var config by remember { mutableStateOf<ServerConfig?>(null) }
    var activeId by remember { mutableStateOf<String?>(null) }
    var urlInput by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var rememberMe by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var sheetOpen by remember { mutableStateOf(false) }
    var confirmDeleteId by remember { mutableStateOf<String?>(null) }
    var editingAddrId by remember { mutableStateOf<String?>(null) }
    var editName by remember { mutableStateOf("") }
    var editUrl by remember { mutableStateOf("") }
    var editType by remember { mutableStateOf(0) }
    // 地址协议：0=http 1=https。与 editUrl 内的前缀联动，用户不必手打 "https://"
    var editScheme by remember { mutableStateOf(0) }
    // 忽略 SSL 证书：家用 HA 多为自签 https / IP 直连，默认跟随全局开关
    var editInsecure by remember { mutableStateOf(NetTls.insecure) }
    var invalidUser by remember { mutableStateOf(false) }
    var invalidPass by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val cfg = repo.loadConfig()
        // 历史地址可能缺协议（如 192.168.0.66:18480）：补 http:// 后回写，
        // 否则 Ktor 把它当作相对路径，请求会落到 localhost:80
        val fixedUrls = cfg.addresses.map { it.copy(url = it.url.normalizedServerUrl()) }
        var resolved = if (fixedUrls != cfg.addresses) cfg.copy(addresses = fixedUrls) else cfg
        // 无活跃实例但地址簿非空时，自动选中第一个，保证登录一定基于已保存实例
        var act = resolved.activeAddr()
        if (act == null && resolved.addresses.isNotEmpty()) {
            act = resolved.addresses.first()
            resolved = resolved.copy(activeId = act.id, lastConnectedId = act.id)
        }
        if (resolved != cfg) repo.saveConfig(resolved)
        config = resolved
        activeId = act?.id
        if (act != null) {
            urlInput = act.url
            if (vault.rememberEnabled()) {
                val cred = vault.get(act.id)
                if (cred != null) {
                    username = cred.username
                    password = cred.password
                } else {
                    username = ""
                    password = ""
                }
            }
        }
        rememberMe = vault.rememberEnabled()
    }

    LaunchedEffect(toast) {
        if (toast != null) {
            delay(2200L)
            toast = null
        }
    }

    // v2：登录只基于已选中的实例，未选中时账号区锁定
    val active = config?.addresses?.firstOrNull { it.id == activeId }
    val hasActive = active != null

    // 渐变铺满整个窗口（含状态栏/手势区），内容层单独处理安全区
    // 全 app 统一背景：与 NavGraph 外壳同一份 appBackground 实现
    Box(
        modifier = Modifier
            .fillMaxSize()
            .appBackground(p)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = t.space4, vertical = t.space4)
        ) {
            Rise(index = 0) {
                Column {
                    Text(
                        text = "STICKYKEE · HOME ASSISTANT",
                        style = SkType.label,
                        color = p.accentInk.copy(alpha = 0.9f),
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "登录",
                        style = SkType.display,
                        color = p.textHi,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "选择要连接的实例，然后输入 Home Assistant 账号。",
                        style = SkType.body,
                        color = p.textMid,
                        softWrap = true,
                    )
                }
            }

            Spacer(modifier = Modifier.height(t.space4))

            Rise(index = 3) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "服务器实例",
                        style = SkType.label,
                        color = p.textLow,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "管理",
                        style = SkType.sub.copy(fontWeight = FontWeight.Medium),
                        color = p.accentInk,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(role = Role.Button, interactionSource = remember { MutableInteractionSource() }) {
                                sheetOpen = true
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Rise(index = 4) {
                val cfg = config
                if (cfg == null || cfg.addresses.isEmpty()) {
                    // 纯文字空态（原型无占位方块）
                    Column {
                        Text(text = "还没有实例", style = t.fontLG.copy(color = p.textHi))
                        Spacer(modifier = Modifier.height(t.space1))
                        Text(
                            text = "添加一个 Home Assistant 地址后登录",
                            style = t.fontSM.copy(color = p.textMid),
                            softWrap = true
                        )
                        Spacer(modifier = Modifier.height(t.space3))
                        PrimaryButton(
                            text = "添加服务器实例",
                            onClick = {
                                editingAddrId = null
                                editName = ""
                                editUrl = ""
                                editType = 0
                                editScheme = 0
                                editInsecure = NetTls.insecure
                                sheetOpen = true
                            }
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        cfg.addresses.forEach { addr ->
                            val selected = addr.id == activeId
                            SkSurface(
                                modifier = Modifier.fillMaxWidth(),
                                radius = 22.dp,
                                tint = if (selected) p.accent else null,
                                tintAlpha = 0.10f,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                                onClick = {
                                    activeId = addr.id
                                    urlInput = addr.url
                                    scope.launch {
                                        val newCfg = config?.copy(activeId = addr.id) ?: return@launch
                                        repo.saveConfig(newCfg)
                                        config = newCfg
                                        if (rememberMe) {
                                            val cred = vault.get(addr.id)
                                            if (cred != null) {
                                                username = cred.username
                                                password = cred.password
                                            } else {
                                                username = ""
                                                password = ""
                                            }
                                        } else {
                                            username = ""
                                            password = ""
                                        }
                                    }
                                },
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    SkIconBadge(
                                        icon = if (addr.type == "lan") Icons.Rounded.Home else Icons.Rounded.Language,
                                        tone = if (selected) p.accentInk else p.textMid,
                                        solid = selected,
                                        size = 40.dp,
                                        glyphSize = 20.dp,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = addr.name,
                                            style = SkType.rowTitle,
                                            color = p.textHi,
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = "${if (addr.type == "lan") "本地网络" else "远程访问"} · ${if (selected) "当前实例" else "已保存"}",
                                            style = SkType.sub,
                                            color = if (selected) p.accentInk else p.textLow,
                                        )
                                    }
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = p.accentInk,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Rise(index = 5) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .clickable(role = Role.Button, interactionSource = remember { MutableInteractionSource() }) {
                            editingAddrId = null
                            editName = ""
                            editUrl = ""
                            editType = 0
                            editScheme = 0
                            editInsecure = NetTls.insecure
                            sheetOpen = true
                        }
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AddCircleOutline,
                        contentDescription = null,
                        tint = p.accentInk,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(text = "添加服务器实例", style = SkType.sub.copy(fontWeight = FontWeight.Medium), color = p.accentInk)
                }
            }

            Spacer(modifier = Modifier.height(t.space4))

            if (!hasActive) {
                Text(
                    text = "请先选择一个服务器实例",
                    style = t.fontXS.copy(color = p.textLow),
                )
                Spacer(modifier = Modifier.height(t.space2))
            }

            // 账号区：未选中实例时整体置灰锁定（v2 不再提供地址输入框）
            Column(
                modifier = Modifier.graphicsLayer { alpha = if (hasActive) 1f else 0.42f }
            ) {
            Rise(index = 6) {
                FieldBlock(
                    label = "用户名",
                    readOnly = !hasActive,
                    value = username,
                    onValueChange = { v ->
                        username = v
                        invalidUser = false
                    },
                    placeholder = "输入 Home Assistant 用户名",
                    leadingIcon = null,
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Next,
                    useMonospace = false,
                    invalid = invalidUser,
                    invalidMessage = "请输入用户名"
                )
            }

            Spacer(modifier = Modifier.height(t.space3))

            Rise(index = 8) {
                PasswordFieldBlock(
                    value = password,
                    readOnly = !hasActive,
                    onValueChange = { v ->
                        password = v
                        invalidPass = false
                    },
                    showPassword = showPassword,
                    onToggleShow = { showPassword = !showPassword },
                    invalid = invalidPass,
                    invalidMessage = "请输入密码"
                )
            }

            Spacer(modifier = Modifier.height(t.space3))

            Rise(index = 9) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(t.buttonHeight)
                        .clickable(role = Role.Checkbox, interactionSource = remember { MutableInteractionSource() }) {
                            val next = !rememberMe
                            rememberMe = next
                            scope.launch {
                                vault.setRemember(next)
                                if (next) {
                                    if (username.isNotBlank() && password.isNotBlank() && activeId != null) {
                                        vault.put(activeId!!, username, password)
                                    }
                                    toast = "已记住密码"
                                } else {
                                    if (activeId != null) {
                                        vault.remove(activeId!!)
                                    }
                                    toast = "已清除保存的密码"
                                }
                            }
                        },
                    horizontalArrangement = Arrangement.spacedBy(t.space3),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .background(
                                if (rememberMe) p.accent else Sk.surfaceHigh(),
                                Sk.shape(12.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (rememberMe) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = p.onAccent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Text(text = "记住密码", style = SkType.body, color = p.textHi)
                }
            }

            Spacer(modifier = Modifier.height(t.space4))

            Rise(index = 10) {
                LoginButton(
                    loading = loading,
                    done = done,
                    enabled = hasActive && !loading && username.isNotBlank() && password.isNotBlank(),
                    onClick = {
                        val target = active
                        if (target == null) {
                            toast = "请先选择一个服务器实例"
                            return@LoginButton
                        }
                        if (username.isBlank() || password.isBlank()) {
                            if (username.isBlank()) invalidUser = true
                            if (password.isBlank()) invalidPass = true
                            toast = "请输入用户名和密码"
                            return@LoginButton
                        }
                        val root = urlInput.normalizedServerUrl()
                        if (root.isEmpty()) {
                            toast = "实例地址缺少协议，请填如 http://192.168.0.66:18480"
                            return@LoginButton
                        }
                        loading = true
                        done = false
                        scope.launch {
                            try {
                                val session = apiFor(root).login(username.trim(), password)
                                done = true
                                // 记住密码：登录成功后落库（之前只在勾选瞬间存，重进不回填）
                                // Keystore 失败不应阻塞登录跳转
                                if (rememberMe) {
                                    runCatching { vault.put(target.id, username.trim(), password) }
                                }
                                toast = "已连接到「${target.name}」"
                                onLoginSuccess(session, root)
                            } catch (e: ApiException.Network) {
                                toast = "无法连接 $root（需含协议与端口）· ${e.message ?: "网络错误"}"
                            } catch (e: ApiException) {
                                toast = e.message ?: "登录失败"
                            } catch (e: Exception) {
                                toast = e.message ?: "登录失败"
                            } finally {
                                loading = false
                            }
                        }
                    }
                )
            }

            Spacer(modifier = Modifier.height(t.space4))

            Rise(index = 11) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(t.space2),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = null,
                        tint = p.textLow,
                        modifier = Modifier.size(t.space2)
                    )
                    Text(text = "账号信息仅用于连接当前实例", style = t.fontXS.copy(color = p.textLow))
                }
            }
            }
        }

        if (toast != null) {
            Toast(text = toast!!, modifier = Modifier.align(Alignment.BottomCenter).safeDrawingPadding())
        }

        if (sheetOpen) {
            GlassSheet(title = "服务器实例", onDismissRequest = { sheetOpen = false }) {
                Column(modifier = Modifier.padding(t.space3)) {
                    FieldBlock(
                        label = "名称",
                        value = editName,
                        onValueChange = { editName = it },
                        placeholder = "例如：家庭主节点",
                        leadingIcon = null,
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Next,
                        useMonospace = false,
                        invalid = false,
                        invalidMessage = ""
                    )
                    Spacer(modifier = Modifier.height(t.space3))
                    // 协议：显式选择 http/https，不用手打前缀；切换时同步改写已输入的地址前缀
                    Text(
                        text = "协议",
                        style = SkType.label.copy(color = p.textLow),
                    )
                    Spacer(modifier = Modifier.height(t.space1))
                    SegmentedControl(
                        options = listOf("http", "https"),
                        selectedIndex = editScheme,
                        onSelect = { idx ->
                            editScheme = idx
                            val scheme = if (idx == 0) "http://" else "https://"
                            val host = editUrl.trim()
                                .removePrefix("http://")
                                .removePrefix("https://")
                            editUrl = if (host.isBlank()) scheme else scheme + host
                            // 选 https 时默认打开忽略自签证书（家用 HA 几乎都是自签），
                            // 用户可再手动关掉；选回 http 时该开关无效，无需回改
                            if (idx == 1) editInsecure = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(t.space3))
                    FieldBlock(
                        label = "地址",
                        value = editUrl,
                        onValueChange = {
                            editUrl = it
                            // 用户直接粘贴带协议的地址时，让上面的分段跟随，避免两处状态打架
                            editScheme = if (it.trim().startsWith("https://")) 1 else 0
                        },
                        placeholder = "192.168.1.100:8123",
                        leadingIcon = Icons.Outlined.Public,
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                        useMonospace = true,
                        invalid = false,
                        invalidMessage = ""
                    )
                    Spacer(modifier = Modifier.height(t.space3))
                    // 忽略 SSL 证书：自签 https / IP 直连时系统校验必然失败，这里给出显式开关
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(t.radiusChip))
                            .background(p.bgGlass1, RoundedCornerShape(t.radiusChip))
                            .padding(start = t.space3, end = t.space1, top = t.space1, bottom = t.space1),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "忽略 SSL 证书",
                                style = SkType.sub.copy(color = if (editScheme == 1) p.textHi else p.textLow),
                            )
                            Text(
                                text = if (editScheme == 1) "自签名 / IP 直连的 https 实例需要开启"
                                else "仅 https 地址需要",
                                style = t.fontXS.copy(color = p.textLow),
                            )
                        }
                        SkSwitch(
                            checked = editInsecure,
                            onCheckedChange = { editInsecure = it },
                            enabled = editScheme == 1,
                        )
                    }
                    Spacer(modifier = Modifier.height(t.space3))
                    SegmentedControl(
                        options = listOf("本地网络", "远程访问"),
                        selectedIndex = editType,
                        onSelect = { editType = it },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(t.space3))
                    PrimaryButton(
                        text = "保存实例",
                        onClick = {
                            if (editName.isBlank() || editUrl.isBlank()) {
                                toast = "请输入实例名称和地址"
                                return@PrimaryButton
                            }
                            scope.launch {
                                val cur = config ?: return@launch
                                val id = editingAddrId ?: newId()
                                val typeStr = if (editType == 0) "lan" else "wan"
                                val existing = cur.addresses.firstOrNull { it.id == id }
                                val newAddr = Addr(
                                    id = id,
                                    name = editName.trim(),
                                    url = editUrl.normalizedServerUrl(),
                                    type = typeStr
                                )
                                val newAddresses = if (existing != null) {
                                    cur.addresses.map { if (it.id == id) newAddr else it }
                                } else {
                                    cur.addresses + newAddr
                                }
                                val newActive = if (cur.activeId == null) id else cur.activeId
                                val newCfg = cur.copy(addresses = newAddresses, activeId = newActive)
                                repo.saveConfig(newCfg)
                                config = newCfg
                                // TLS 策略随实例保存：https + 忽略证书 → 全局开关打开并持久化，
                                // 下次冷启动在 NavGraph 里读回；http 实例不启用（该开关无意义）
                                val insecureNow = editInsecure && newAddr.url.startsWith("https://")
                                NetTls.insecure = insecureNow
                                kv.putString(NetTls.KEY_INSECURE_TLS, NetTls.encode(insecureNow))
                                if (newActive == id) {
                                    activeId = id
                                    urlInput = newAddr.url
                                }
                                sheetOpen = false
                                toast = "实例已保存"
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = true,
                        loading = false,
                        fullWidth = true
                    )

                    Spacer(modifier = Modifier.height(t.space4))

                    val cfg = config
                    if (cfg != null && cfg.addresses.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(t.space2)) {
                            cfg.addresses.forEach { addr ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(t.rowHeight)
                                        .border(BorderStroke(t.strokeWidth, p.hairline), RoundedCornerShape(t.radiusChip))
                                        .background(p.bgGlass1, RoundedCornerShape(t.radiusChip))
                                        .padding(horizontal = t.space2),
                                    horizontalArrangement = Arrangement.spacedBy(t.space2),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(text = addr.name, style = t.fontSM.copy(fontWeight = FontWeight.SemiBold, color = p.textHi))
                                        Text(
                                            text = "${if (addr.type == "lan") "本地网络" else "远程访问"} · ${addr.url}",
                                            style = t.fontXS.copy(color = p.textLow, fontFamily = t.moneyFont)
                                        )
                                    }
                                    IconButtonSlot(
                                        icon = Icons.Outlined.Delete,
                                        contentDescription = "删除实例",
                                        onClick = { confirmDeleteId = addr.id },
                                        modifier = Modifier.size(t.minTouch)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (confirmDeleteId != null) {
            val delId = confirmDeleteId!!
            val delName = config?.addresses?.firstOrNull { it.id == delId }?.name ?: ""
            GlassConfirm(
                title = "删除实例",
                text = "删除「$delName」及其已保存的凭据？",
                confirmText = "删除",
                dismissText = "取消",
                onConfirm = {
                    scope.launch {
                        val cur = config ?: return@launch
                        val remaining = cur.addresses.filter { it.id != delId }
                        val newActive = if (cur.activeId == delId) remaining.firstOrNull()?.id else cur.activeId
                        val newCfg = cur.copy(addresses = remaining, activeId = newActive)
                        repo.saveConfig(newCfg)
                        vault.remove(delId)
                        config = newCfg
                        if (newActive != null) {
                            activeId = newActive
                            val actAddr = newCfg.addresses.firstOrNull { it.id == newActive }
                            if (actAddr != null) {
                                urlInput = actAddr.url
                            }
                        } else {
                            activeId = null
                            urlInput = ""
                        }
                        confirmDeleteId = null
                        toast = "实例已删除"
                    }
                },
                onDismiss = { confirmDeleteId = null }
            )
        }
    }
}

/** 新实例 id：本地生成（不依赖服务端）。 */
private fun newId(): String = "a" + System.currentTimeMillis().toString(36)

@Composable
private fun FieldBlock(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    leadingIcon: ImageVector?,
    keyboardType: KeyboardType,
    imeAction: ImeAction,
    useMonospace: Boolean,
    invalid: Boolean,
    invalidMessage: String,
    readOnly: Boolean = false
) {
    val p = LocalPalette.current
    val t = DesignTokens
    var focused by remember { mutableStateOf(false) }

    Column {
        Text(text = label, style = SkType.label, color = p.textLow)
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(Sk.controlH)
                .background(
                    if (invalid) Sk.mix(Sk.surfaceHigh(), p.err, 0.12f)
                    else if (focused) Sk.mix(Sk.surfaceHigh(), p.accent, 0.10f)
                    else Sk.surfaceHigh(),
                    Sk.shape(18.dp)
                )
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = if (focused) p.accentInk else p.textLow,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                textStyle = SkType.body.copy(
                    color = p.textHi,
                    fontFamily = if (useMonospace) t.moneyFont else null
                ),
                cursorBrush = SolidColor(p.accentInk),
                singleLine = true,
                readOnly = readOnly,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        inner()
                        if (value.isEmpty() && placeholder.isNotEmpty()) {
                            Text(
                                text = placeholder,
                                style = SkType.body,
                                color = p.textLow,
                            )
                        }
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { focused = it.isFocused }
            )
        }
        if (invalid && invalidMessage.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = invalidMessage, style = SkType.sub, color = p.err)
        }
    }
}

@Composable
private fun PasswordFieldBlock(
    value: String,
    onValueChange: (String) -> Unit,
    showPassword: Boolean,
    onToggleShow: () -> Unit,
    invalid: Boolean,
    invalidMessage: String,
    readOnly: Boolean = false
) {
    val p = LocalPalette.current
    val t = DesignTokens
    var focused by remember { mutableStateOf(false) }

    Column {
        Text(text = "密码", style = SkType.label, color = p.textLow)
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(Sk.controlH)
                .background(
                    if (invalid) Sk.mix(Sk.surfaceHigh(), p.err, 0.12f)
                    else if (focused) Sk.mix(Sk.surfaceHigh(), p.accent, 0.10f)
                    else Sk.surfaceHigh(),
                    Sk.shape(18.dp)
                )
                .padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                textStyle = SkType.body.copy(color = p.textHi),
                cursorBrush = SolidColor(p.accentInk),
                singleLine = true,
                readOnly = readOnly,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        inner()
                        if (value.isEmpty()) {
                            Text(text = "输入密码", style = SkType.body, color = p.textLow)
                        }
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { focused = it.isFocused }
            )
            SkIconButton(
                icon = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                contentDescription = if (showPassword) "隐藏密码" else "显示密码",
                onClick = onToggleShow,
                tint = p.textMid,
            )
        }
        if (invalid && invalidMessage.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = invalidMessage, style = SkType.sub, color = p.err)
        }
    }
}

@Composable
private fun LoginButton(
    loading: Boolean,
    done: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val infiniteTransition = rememberInfiniteTransition(label = "spinner")
    val angle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(motionMs(Motion.ms(700))),
            repeatMode = RepeatMode.Restart
        ),
        label = "angle"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(Sk.controlH)
            .scale(if (pressed) 0.985f else 1f)
            .shadow(if (enabled) 16.dp else 0.dp, Sk.shape(Sk.controlH / 2), ambientColor = p.accent, spotColor = p.accent)
            .background(
                when {
                    done -> p.ok
                    enabled -> p.accent
                    else -> Sk.mix(p.accent, p.cardBg, 0.55f)
                },
                Sk.shape(Sk.controlH / 2)
            )
            .clickable(
                role = Role.Button,
                indication = null,
                interactionSource = interactionSource,
                enabled = enabled
            ) {
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (loading) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .drawBehind {
                            drawArc(
                                color = p.onAccent,
                                startAngle = angle,
                                sweepAngle = 240f,
                                useCenter = false,
                                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                            )
                        }
                )
            }
            Text(
                text = when {
                    done -> "已连接"
                    loading -> "连接中…"
                    else -> "登录"
                },
                style = SkType.button,
                color = p.onAccent
            )
        }
    }
}

@Composable
private fun Toast(text: String, modifier: Modifier) {
    val p = LocalPalette.current
    val t = DesignTokens
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val toastMs = motionMs(Motion.ms(180))
    val alpha by animateFloatAsState(targetValue = if (shown) 1f else 0f, animationSpec = tween(toastMs), label = "toastAlpha")
    val offsetY by animateFloatAsState(targetValue = if (shown) 0f else 14f, animationSpec = tween(toastMs), label = "toastY")

    Box(
        modifier = modifier
            .graphicsLayer {
                this.alpha = alpha
                translationY = offsetY
            }
            .fillMaxWidth()
            .padding(horizontal = t.space4),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp, horizontal = 18.dp)
                .background(Sk.mix(Sk.surface(), p.scrim, 0.45f), Sk.shape(20.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(text = text, style = SkType.sub.copy(fontWeight = FontWeight.Medium), color = p.textHi)
        }
    }
}

@Composable
private fun Rise(index: Int, content: @Composable () -> Unit) {
    val t = DesignTokens
    val riseMs = motionMs(Motion.ms(300))
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(Motion.ms(40).toLong() * index)
        visible = true
    }
    val alpha by animateFloatAsState(targetValue = if (visible) 1f else 0f, animationSpec = tween(riseMs), label = "riseAlpha")
    val offsetY by animateFloatAsState(targetValue = if (visible) 0f else 14f, animationSpec = tween(riseMs), label = "riseY")

    Box(
        modifier = Modifier.graphicsLayer {
            this.alpha = alpha
            translationY = offsetY
        }
    ) {
        content()
    }
}