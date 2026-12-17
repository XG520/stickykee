package cn.stickykee.nativeapp.ui.band

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
    var enabled by remember { mutableStateOf(MiBandStore.isEnabled(context)) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        permissionsGranted = MiBandRuntime.hasPermissions(context)
        if (permissionsGranted) {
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
                }
            }
        }
    }
}
