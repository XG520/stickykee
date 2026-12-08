package cn.stickykee.nativeapp.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.InstanceInfo
import cn.stickykee.nativeapp.common.model.UserSession
import cn.stickykee.nativeapp.common.realtime.WsStatus
import cn.stickykee.nativeapp.service.FinanceAutoPrefs
import cn.stickykee.nativeapp.service.FinanceAutoUploader

/**
 * 设置页（S1 连接分组 + S2 自动记账开关）：
 * 账户 / 服务器 / 实例 / 实时连接 / 自动记账 / 退出登录。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    session: UserSession,
    serverUrl: String,
    instances: List<InstanceInfo>,
    activeInstanceId: Long?,
    wsStatus: WsStatus,
    onSwitchInstance: (Long) -> Unit,
    onChangeServer: () -> Unit,
    onLogout: () -> Unit,
) {
    val context = LocalContext.current
    var autoEnabled by remember { mutableStateOf(FinanceAutoPrefs.isEnabled(context)) }
    var pending by remember { mutableStateOf(FinanceAutoUploader.pendingCount(context)) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                colors = TopAppBarDefaults.topAppBarColors(),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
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

            Section("服务器") {
                LabeledValue("地址", serverUrl)
                OutlinedButton(onClick = onChangeServer, modifier = Modifier.fillMaxWidth()) {
                    Text("修改服务器地址")
                }
            }

            Section("HA 实例") {
                if (instances.isEmpty()) {
                    Text("未发现实例", style = MaterialTheme.typography.bodySmall)
                }
                instances.forEach { ins ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            ins.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (ins.id == activeInstanceId) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                        if (ins.id == activeInstanceId) {
                            Text("使用中", style = MaterialTheme.typography.bodySmall)
                        } else {
                            OutlinedButton(onClick = { onSwitchInstance(ins.id) }) { Text("切换") }
                        }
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
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("微信 / 支付宝支付通知入账")
                        Text(
                            "待上传 ${pending} 条",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = autoEnabled,
                        onCheckedChange = {
                            autoEnabled = it
                            FinanceAutoPrefs.setEnabled(context, it)
                        },
                    )
                }
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("系统通知使用权设置") }
            }

            Section("关于") {
                LabeledValue("客户端版本", "0.0.1（原生）")
                LabeledValue("包名", context.packageName)
            }

            Spacer(Modifier.height(8.dp))
            Button(
                onClick = onLogout,
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text("退出登录") }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            HorizontalDivider()
            content()
        }
    }
}

@Composable
private fun LabeledValue(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
