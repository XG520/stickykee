package cn.stickykee.nativeapp.ui.band

import android.Manifest
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import cn.stickykee.nativeapp.band.MiBandCache
import cn.stickykee.nativeapp.band.MiBandRuntime
import cn.stickykee.nativeapp.band.MiBandStore
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkButtonStyle
import cn.stickykee.nativeapp.ui.design.SkField
import cn.stickykee.nativeapp.ui.design.SkRow
import cn.stickykee.nativeapp.ui.design.SkSectionLabel
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkSwitch
import cn.stickykee.nativeapp.ui.design.SkTopBar
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.design.skGlow
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 小米手环直连设置页：
 * 填 auth key → 授权蓝牙 → 扫描选择手环 → 连接认证 → 实时数据与活动同步。
 * 本页只是运行时（MiBandRuntime）的展示与操作入口，协议/BLE 细节在 band 包。
 */
@Composable
fun MiBandScreen(onBack: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val state by MiBandRuntime.state.collectAsState()

    LaunchedEffect(Unit) { MiBandRuntime.load(context) }

    var keyInput by remember { mutableStateOf(MiBandStore.authKeyHex(context)) }
    var permissionsGranted by remember { mutableStateOf(MiBandRuntime.hasPermissions(context)) }
    var enabled by remember { mutableStateOf(MiBandStore.isEnabled(context)) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        permissionsGranted = MiBandRuntime.hasPermissions(context)
        val ok = result.values.any { it }
        if (ok) {
            permissionsGranted = MiBandRuntime.hasPermissions(context)
            Toast.makeText(context, "蓝牙权限已授权", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "未授权蓝牙权限，无法扫描和连接手环", Toast.LENGTH_SHORT).show()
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

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = { SkTopBar(title = "小米手环直连", onBack = onBack) },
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
            // ---------- 总开关与状态 ----------
            SkSurface(modifier = Modifier.fillMaxWidth()) {
                SkRow(
                    title = "启用小米手环直连",
                    sub = "断开并停用「小米运动健康」后，由本应用直接连接手环（注意：不要在小米运动健康里解绑手环，否则密钥失效）",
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
            }

            // ---------- auth key ----------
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
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    buildString {
                        append("获取步骤（Android）：\n")
                        append("1. 先安装并登录「小米运动健康」，正常绑好手环并确认能同步；\n")
                        append("2. 手环保持与手机连接过一次后，日志位于 /sdcard/Android/data/com.xiaomi.wearable/files/log/XiaomiFit.device.log（如无导出入口可连电脑用 adb 读取）；\n")
                        append("3. adb 执行：adb shell \"grep -Eo '(encryptKey|token|authKey|huamiAuthKey)[\\\":= ]+[[:xdigit:]]{32}' /sdcard/Android/data/com.xiaomi.wearable/files/log/*.log | grep -oE '[[:xdigit:]]{32}' | sort | uniq\"\n")
                        append("4. 若输出多条，取最靠近日志末尾的一条填入上方并保存；\n")
                        append("5. 完成后在系统设置里强行停止或卸载「小米运动健康」，再回到本页开启并连接。")
                    },
                    style = SkType.sub,
                    color = p.textMid,
                )
            }

            // ---------- 蓝牙权限与扫描 ----------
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
                    if (state.phase == MiBandRuntime.Phase.SCANNING) {
                        SkButton(
                            text = "停止扫描",
                            onClick = { MiBandRuntime.stopScan() },
                            fillWidth = false,
                            style = SkButtonStyle.Ghost,
                        )
                    }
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
                                    MiBandRuntime.saveDevice(context, dev.address, dev.name)
                                    Toast.makeText(context, "已选择 ${dev.name}", Toast.LENGTH_SHORT).show()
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
                    SkButton(
                        text = if (state.phase == MiBandRuntime.Phase.SYNCING) "同步中…" else "同步活动数据",
                        onClick = { MiBandRuntime.syncNow(context) },
                        enabled = state.phase == MiBandRuntime.Phase.CONNECTED,
                        fillWidth = false,
                        style = SkButtonStyle.Secondary,
                    )
                }
            }

            // ---------- 数据展示 ----------
            SkSurface(modifier = Modifier.fillMaxWidth()) {
                SkSectionLabel(text = "手环数据", count = formatTime(state.cache.syncedAt))
                Spacer(Modifier.height(8.dp))
                DataRows(state.cache)
            }

            // ---------- 调试日志 ----------
            SkSurface(modifier = Modifier.fillMaxWidth()) {
                SkSectionLabel(text = "调试日志", count = "${state.logs.size}")
                Spacer(Modifier.height(8.dp))
                if (state.logs.isEmpty()) {
                    Text("暂无日志", style = SkType.sub, color = p.textMid)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        state.logs.takeLast(30).forEach { line ->
                            Text(line, style = SkType.sub, color = p.textMid)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                SkButton(
                    text = "清空日志",
                    onClick = { MiBandRuntime.clearLogs(context) },
                    style = SkButtonStyle.Ghost,
                    fillWidth = false,
                )
            }
        }
    }
}

@Composable
private fun DataRows(c: MiBandCache) {
    val p = LocalPalette.current
    val rows = buildList {
        add("电量" to (c.batteryLevel?.let { "$it%" } ?: "—"))
        add("充电状态" to when (c.charging) { true -> "充电中"; false -> "未充电"; null -> "—" })
        add("实时步数" to (c.liveSteps?.toString() ?: "—"))
        add("实时卡路里" to (c.liveCalories?.let { "$it kcal" } ?: "—"))
        add("实时心率" to (c.liveHeartRate?.takeIf { it > 0 }?.let { "$it bpm" } ?: "—"))
        add("活动小时" to (c.liveStandingHours?.let { "$it 小时" } ?: "—"))
        add("今日步数" to (c.todaySteps?.toString() ?: "—"))
        add("今日卡路里" to (c.todayCalories?.let { "$it kcal" } ?: "—"))
        add("今日距离" to (c.todayDistanceMeters?.let { "${it / 1000.0} km" } ?: "—"))
        add("静息心率" to (c.todayHrResting?.takeIf { it > 0 }?.let { "$it bpm" } ?: "—"))
        add("睡眠时长" to (c.todaySleepMinutes?.let { "${it / 60} 小时 ${it % 60} 分" } ?: "—"))
        add("睡眠分期" to if (c.todaySleepMinutes != null) {
            "深 ${c.sleepDeepMinutes ?: 0} / 浅 ${c.sleepLightMinutes ?: 0} / REM ${c.sleepRemMinutes ?: 0} / 清醒 ${c.sleepAwakeMinutes ?: 0} 分"
        } else "—")
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { (label, value) ->
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = SkType.body, color = p.textMid, modifier = Modifier.weight(1f))
                Text(value, style = SkType.body, color = p.textHi)
            }
        }
    }
}

private fun formatTime(ts: Long): String {
    if (ts <= 0L) return ""
    return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ts))
}
