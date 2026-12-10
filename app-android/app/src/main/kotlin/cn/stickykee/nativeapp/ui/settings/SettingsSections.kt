package cn.stickykee.nativeapp.ui.settings

import android.content.Intent
import android.provider.Settings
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Scaffold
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
import cn.stickykee.nativeapp.common.model.UserSession
import cn.stickykee.nativeapp.common.realtime.WsStatus
import cn.stickykee.nativeapp.common.sync.SyncConfig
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
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 设置二级页分发：按 id 渲染对应详情页。所有二级页沿用 HyperOS 顶栏 + 返回，
 * 内容与改造前一一对应（功能不丢）。
 */
@Composable
fun SettingsSectionScreen(
    id: String,
    ctx: SettingsContext,
    onBack: () -> Unit,
) {
    when (id) {
        SettingIds.ACCOUNT -> AccountSection(ctx, onBack)
        SettingIds.DEVICES -> DevicesSection(ctx, onBack)
        SettingIds.SERVER -> ServerSection(ctx, onBack)
        SettingIds.CONNECTION -> ConnectionSection(ctx, onBack)
        SettingIds.SYNC -> SyncSection(ctx, onBack)
        SettingIds.APPEARANCE -> AppearanceSection(ctx, onBack)
        SettingIds.LAYOUT -> LayoutSection(ctx, onBack)
        SettingIds.ABOUT -> AboutSection(ctx, onBack)
        SettingIds.AUTO_FINANCE -> AutoFinanceSection(ctx, onBack)
        // 主题商店是既有的独立详情页，由 ShellScreen 直接路由，这里不重复实现
        else -> onBack()
    }
}

/** 二级页通用壳：顶栏 + 返回 + 滚动内容 */
@Composable
private fun SectionScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = title,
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.space3),
            content = { content() },
        )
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

// ---------------- 账号 ----------------
@Composable
private fun AccountSection(ctx: SettingsContext, onBack: () -> Unit) {
    val s: UserSession = ctx.session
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
    }
}

// ---------------- 我的设备（HA 实例）----------------
@Composable
private fun DevicesSection(ctx: SettingsContext, onBack: () -> Unit) {
    val t = DesignTokens
    SectionScaffold(sectionTitle(SettingIds.DEVICES), onBack) {
        Section("HA 实例") {
            if (ctx.instances.isEmpty()) {
                EmptyState(title = "未发现实例", hint = "在服务器配置页刷新实例列表")
            } else {
                ctx.instances.forEach { ins ->
                    ListItemRow(
                        title = ins.name,
                        trailingContent = {
                            if (ins.id == ctx.activeInstanceId) {
                                Chip(text = "使用中", selected = true, tone = ChipTone.Accent, onClick = {})
                            } else {
                                SecondaryButton(text = "切换", onClick = { ctx.onSwitchInstance(ins.id) })
                            }
                        },
                    )
                }
            }
        }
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
    SectionScaffold(sectionTitle(SettingIds.CONNECTION), onBack) {
        Section("实时连接") {
            LabeledValue(
                "状态",
                when (ctx.wsStatus) {
                    WsStatus.CONNECTED -> "已连接"
                    WsStatus.CONNECTING -> "连接中"
                    WsStatus.RECONNECTING -> "重连中"
                    WsStatus.DISCONNECTED -> "未连接"
                },
            )
        }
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
private fun ToggleRow(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) { ListItemRow(title = title, sub = sub) }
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
