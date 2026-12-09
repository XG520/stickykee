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
import cn.stickykee.nativeapp.service.FinanceAutoPrefs
import cn.stickykee.nativeapp.service.FinanceAutoUploader
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.EmptyState
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.GlassToggle
import cn.stickykee.nativeapp.ui.components.GlassTopBar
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
    onSwitchInstance: (Long) -> Unit,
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
