package cn.stickykee.nativeapp.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Scaffold
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontFamily
import cn.stickykee.nativeapp.common.api.InstanceInfo
import cn.stickykee.nativeapp.common.model.UserSession
import cn.stickykee.nativeapp.common.realtime.WsStatus
import cn.stickykee.nativeapp.common.sync.SyncConfig
import cn.stickykee.nativeapp.common.sync.SyncState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import cn.stickykee.nativeapp.service.FinanceAutoPrefs
import cn.stickykee.nativeapp.service.FinanceAutoUploader
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.EmptyState
import cn.stickykee.nativeapp.ui.components.GlassCard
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
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.ThemeState
import kotlinx.coroutines.launch
import android.content.Intent
import android.provider.Settings

/**
 * 设置页（S1 连接分组 + S2 自动记账开关）：
 * 账户 / 服务器 / 实例 / 实时连接 / 自动记账 / 退出登录。
 */
@Composable
fun SettingsScreen(
    session: UserSession,
    serverUrl: String,
    instances: List<InstanceInfo>,
    activeInstanceId: Long?,
    wsStatus: WsStatus,
    theme: ThemeState,
    /** 同步面板状态与参数来自同步服务（事件总线），设置页不引用任何布局状态模块 */
    syncState: SyncState,
    syncConfig: SyncConfig,
    onSync: (String, String) -> Unit,
    onSyncConfig: (SyncConfig) -> Unit,
    onSwitchInstance: (Long) -> Unit,
    onThemeStore: () -> Unit,
    onChangeServer: () -> Unit,
    onLogout: () -> Unit,
    onBack: () -> Unit = {},
) {
    val context = LocalContext.current
    val p = LocalPalette.current
    val t = DesignTokens
    val scope = rememberCoroutineScope()
    var autoEnabled by remember { mutableStateOf(FinanceAutoPrefs.isEnabled(context)) }
    var pending by remember { mutableStateOf(FinanceAutoUploader.pendingCount(context)) }
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = "设置",
                navigationContent = {
                    IconButtonSlot(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回桌面",
                        onClick = onBack,
                    )
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(t.space3),
        ) {
            Section("账户") {
                LabeledValue("用户名", session.username)
                LabeledValue("管理员", if (session.isAdmin) "是" else "否")
                LabeledValue(
                    "记账权限",
                    when {
                        session.isAdmin || session.financeOperate == true -> "查看 + 操作"
                        session.financeView == true -> "仅查看"
                        else -> "无"
                    },
                )
            }

            Section("外观主题") {
                SegmentedControl(
                    options = listOf("浅色", "深色", "跟随系统"),
                    selectedIndex = when (theme.config.mode) {
                        "dark" -> 1
                        "system" -> 2
                        else -> 0
                    },
                    onSelect = { i ->
                        val mode = listOf("light", "dark", "system")[i]
                        if (mode != theme.config.mode) {
                            scope.launch { theme.save(theme.config.copy(mode = mode)) }
                        }
                    },
                )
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
                // 主题商店入口：分类 / 热门 / 检索 / 自定义主题与主题包导入
                HyperActionRow(
                    title = "主题商店",
                    value = theme.store.state.appliedId.ifBlank { "未应用主题包" },
                    onClick = onThemeStore,
                )
            }

            Section("桌面排版") {
                SegmentedControl(
                    options = GridPreset.LABELS,
                    selectedIndex = GridPreset.PRESETS.indexOfFirst { it.key == theme.config.gridPreset }.coerceAtLeast(0),
                    onSelect = { i ->
                        val key = GridPreset.PRESETS[i].key
                        if (key != theme.config.gridPreset) {
                            scope.launch { theme.save(theme.config.copy(gridPreset = key)) }
                        }
                    },
                )
            }

            Section("服务器") {
                LabeledValue("地址", serverUrl)
                SecondaryButton(text = "修改服务器地址", onClick = onChangeServer, fullWidth = true)
            }

            Section("HA 实例") {
                if (instances.isEmpty()) {
                    EmptyState(title = "未发现实例", hint = "在服务器配置页刷新实例列表")
                } else {
                    instances.forEach { ins ->
                        ListItemRow(
                            title = ins.name,
                            trailingContent = {
                                if (ins.id == activeInstanceId) {
                                    Chip(
                                        text = "使用中",
                                        selected = true,
                                        tone = ChipTone.Accent,
                                        onClick = {},
                                    )
                                } else {
                                    SecondaryButton(
                                        text = "切换",
                                        onClick = { onSwitchInstance(ins.id) },
                                    )
                                }
                            },
                        )
                    }
                }
            }

            Section("实时连接") {
                LabeledValue(
                    "状态",
                    when (wsStatus) {
                        WsStatus.CONNECTED -> "已连接"
                        WsStatus.CONNECTING -> "连接中"
                        WsStatus.RECONNECTING -> "重连中"
                        WsStatus.DISCONNECTED -> "未连接"
                    },
                )
            }

            Section("布局同步") {
                LabeledValue("状态", syncStatusText(syncState.status))
                LabeledValue(
                    "待同步",
                    if (syncState.pending.isEmpty()) "无"
                    else syncState.pending.joinToString("、") { scopeName(it) },
                )
                LabeledValue("上次结果", syncState.lastResult.ifBlank { "尚无同步记录" })
                if (syncState.lastSyncAt > 0L) {
                    LabeledValue("上次时间", timeFmt.format(Date(syncState.lastSyncAt)))
                }

                SCOPE_ORDER.forEach { scope ->
                    ListItemRow(
                        title = scopeName(scope),
                        sub = if (syncState.pending.contains(scope)) "本地改动待上传" else "与云端一致",
                        trailingContent = {
                            Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                                SecondaryButton(
                                    text = "上传",
                                    onClick = { onSync(scope, "upload") },
                                    fullWidth = false,
                                )
                                SecondaryButton(
                                    text = "下载",
                                    onClick = { onSync(scope, "download") },
                                    fullWidth = false,
                                )
                            }
                        },
                    )
                }

                Text(
                    text = "冲突策略",
                    style = t.fontXS.copy(color = p.textLow),
                )
                SegmentedControl(
                    options = listOf("本地优先", "云端优先"),
                    selectedIndex = if (syncConfig.policy == "server") 1 else 0,
                    onSelect = { i ->
                        onSyncConfig(syncConfig.copy(policy = listOf("local", "server")[i]))
                    },
                )
                Text(
                    text = "网络超时",
                    style = t.fontXS.copy(color = p.textLow),
                )
                SegmentedControl(
                    options = listOf("5s", "15s", "30s"),
                    selectedIndex = listOf(5_000L, 15_000L, 30_000L).indexOf(syncConfig.timeoutMs)
                        .let { if (it < 0) 1 else it },
                    onSelect = { i ->
                        onSyncConfig(syncConfig.copy(timeoutMs = listOf(5_000L, 15_000L, 30_000L)[i]))
                    },
                )

                ToggleRow(
                    title = "离线写入",
                    sub = "连不上服务器时改动先落本地，不阻塞界面",
                    checked = syncConfig.offlineWrites,
                    onChange = { onSyncConfig(syncConfig.copy(offlineWrites = it)) },
                )
                ToggleRow(
                    title = "云端推送热刷新",
                    sub = "收到服务端广播才拉取（默认关闭，不跑后台同步）",
                    checked = syncConfig.remotePushRefresh,
                    onChange = { onSyncConfig(syncConfig.copy(remotePushRefresh = it)) },
                )

                SecondaryButton(
                    text = "重试上次失败的同步",
                    onClick = { SCOPE_ORDER.forEach { onSync(it, "auto") } },
                    fullWidth = true,
                )
                Text(
                    text = "本地是主存储，云端只是辅助备份：只有在上面点击按钮时才会发生网络请求，没有自动后台同步。同步失败不会回滚已完成的本地布局，可直接重试。",
                    style = t.fontXS.copy(color = p.textLow),
                )
            }

            Section("自动记账") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        ListItemRow(
                            title = "微信 / 支付宝支付通知入账",
                            sub = "待上传 ${pending} 条",
                        )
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
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        }
                    },
                    fullWidth = true,
                )
            }

            Section("关于") {
                LabeledValue("客户端版本", "0.0.1（原生）")
                LabeledValue("包名", context.packageName)
            }

            Spacer(Modifier.height(t.space2))
            PrimaryButton(text = "退出登录", onClick = onLogout, fullWidth = true)
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.space2)) {
            SectionHeader(title = title)
            content()
        }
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

@Composable
private fun ToggleRow(
    title: String,
    sub: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            ListItemRow(title = title, sub = sub)
        }
        GlassToggle(checked = checked, onCheckedChange = onChange)
    }
}

/** 事件总线的域标识（与同步服务、布局状态模块的常量一致） */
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
