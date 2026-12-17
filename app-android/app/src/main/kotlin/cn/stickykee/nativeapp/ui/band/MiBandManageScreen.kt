package cn.stickykee.nativeapp.ui.band

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.band.MiBandCache
import cn.stickykee.nativeapp.band.MiBandRuntime
import cn.stickykee.nativeapp.band.protocol.BandWatchface
import cn.stickykee.nativeapp.band.protocol.BandWorkoutStatus
import cn.stickykee.nativeapp.band.protocol.BandWorkoutType
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkButtonStyle
import cn.stickykee.nativeapp.ui.design.SkIconBadge
import cn.stickykee.nativeapp.ui.design.SkSectionLabel
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkTopBar
import cn.stickykee.nativeapp.ui.design.skPressable
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.design.skGlow
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 手环管理页：对齐官方 App 的设备概览 + 健康数据 + 表盘 + 运动管理。
 * 连接、密钥、蓝牙选择仍在连接设置页 [MiBandScreen]。
 */
@Composable
fun MiBandManageScreen(
    onBack: () -> Unit,
    onOpenConnection: () -> Unit,
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val state by MiBandRuntime.state.collectAsState()

    LaunchedEffect(Unit) { MiBandRuntime.load(context) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { MiBandRuntime.installWatchfaceFromUri(context, it) }
    }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = { SkTopBar(title = "手环管理", onBack = onBack) },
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
            HeroCard(
                state = state,
                onSync = { MiBandRuntime.syncNow(context) },
                onOpenConnection = onOpenConnection,
            )

            QuickActionsCard(
                connected = state.phase == MiBandRuntime.Phase.CONNECTED,
                installing = state.watchfaceInstalling,
                onFindWatch = { MiBandRuntime.findWatch(true) },
                onStopFindWatch = { MiBandRuntime.findWatch(false) },
                onRingPhone = { MiBandRuntime.ringPhoneNow() },
                onStopRingPhone = { MiBandRuntime.stopPhoneRingNow() },
                onInstallWatchface = { filePicker.launch(arrayOf("*/*")) },
            )

            SkSurface(modifier = Modifier.fillMaxWidth()) {
                SkSectionLabel(text = "健康数据", count = formatTime(state.cache.syncedAt))
                Spacer(Modifier.height(8.dp))
                DataRows(state.cache)
            }

            SkSurface(modifier = Modifier.fillMaxWidth()) {
                SkSectionLabel(text = "表盘", count = "${state.watchfaces.size}")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SkButton(
                        text = "刷新表盘",
                        onClick = { MiBandRuntime.refreshWatchfaces() },
                        enabled = state.phase == MiBandRuntime.Phase.CONNECTED,
                        fillWidth = false,
                        style = SkButtonStyle.Secondary,
                    )
                    SkButton(
                        text = "安装本地表盘",
                        onClick = { filePicker.launch(arrayOf("*/*")) },
                        enabled = state.phase == MiBandRuntime.Phase.CONNECTED && !state.watchfaceInstalling,
                        fillWidth = false,
                        style = SkButtonStyle.Secondary,
                    )
                }
                if (state.watchfaceInstalling || state.watchfaceInstallMessage.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "${state.watchfaceInstallMessage} · ${state.watchfaceInstallProgress}%",
                        style = SkType.sub,
                        color = p.accent,
                    )
                }
                Spacer(Modifier.height(8.dp))
                if (state.watchfaces.isEmpty()) {
                    Text("连接后自动拉取表盘列表", style = SkType.sub, color = p.textMid)
                } else {
                    state.watchfaces.forEach { watchface ->
                        WatchfaceRow(
                            watchface = watchface,
                            connected = state.phase == MiBandRuntime.Phase.CONNECTED,
                            onApply = { MiBandRuntime.applyWatchface(watchface.id) },
                            onDelete = { MiBandRuntime.removeWatchface(watchface.id) },
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }

            SkSurface(modifier = Modifier.fillMaxWidth()) {
                SkSectionLabel(text = "运动", count = "${state.workoutTypes.size} 种")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SkButton(
                        text = "刷新运动类型",
                        onClick = { MiBandRuntime.refreshWorkoutTypes() },
                        enabled = state.phase == MiBandRuntime.Phase.CONNECTED,
                        fillWidth = false,
                        style = SkButtonStyle.Secondary,
                    )
                }
                Spacer(Modifier.height(8.dp))
                WorkoutStatusRow(state.workoutStatus)
                if (state.workoutTypes.isEmpty()) {
                    Text("连接后自动拉取运动类型", style = SkType.sub, color = p.textMid)
                } else {
                    Spacer(Modifier.height(6.dp))
                    state.workoutTypes.take(20).forEach { type ->
                        WorkoutTypeRow(type)
                        Spacer(Modifier.height(6.dp))
                    }
                    if (state.workoutTypes.size > 20) {
                        Text("仅预览前 20 项，共 ${state.workoutTypes.size} 种", style = SkType.sub, color = p.textLow)
                    }
                }
            }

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
private fun HeroCard(
    state: MiBandRuntime.UiState,
    onSync: () -> Unit,
    onOpenConnection: () -> Unit,
) {
    val p = LocalPalette.current
    val connected = state.phase == MiBandRuntime.Phase.CONNECTED
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    state.connectedName.ifBlank { "未绑定手环" },
                    style = SkType.rowTitle,
                    color = p.textHi,
                )
                Text(
                    state.connectedAddress.ifBlank { "先在连接页选择并连接设备" },
                    style = SkType.sub,
                    color = p.textMid,
                )
                Spacer(Modifier.height(4.dp))
                Text("状态：${state.statusText}", style = SkType.sub, color = p.accent)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SkButton(
                text = if (state.phase == MiBandRuntime.Phase.SYNCING) "同步中…" else "同步活动数据",
                onClick = onSync,
                enabled = connected,
                fillWidth = false,
                style = SkButtonStyle.Secondary,
            )
            SkButton(
                text = "连接设置",
                onClick = onOpenConnection,
                fillWidth = false,
                style = SkButtonStyle.Ghost,
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HeroStat("电量", state.cache.batteryLevel?.let { "$it%" } ?: "—", Modifier.weight(1f))
            HeroStat("步数", state.cache.liveSteps?.toString() ?: state.cache.todaySteps?.toString() ?: "—", Modifier.weight(1f))
            HeroStat("心率", state.cache.liveHeartRate?.takeIf { it > 0 }?.let { "$it" } ?: "—", Modifier.weight(1f))
            HeroStat("卡路里", state.cache.liveCalories?.let { "$it" } ?: "—", Modifier.weight(1f))
        }
    }
}

@Composable
private fun HeroStat(label: String, value: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Column(
        modifier = modifier
            .clip(Sk.shape(12.dp))
            .background(Sk.surfaceHigh())
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(label, style = SkType.sub, color = p.textMid)
        Spacer(Modifier.height(2.dp))
        Text(value, style = SkType.rowTitle, color = p.textHi)
    }
}

@Composable
private fun QuickActionsCard(
    connected: Boolean,
    installing: Boolean,
    onFindWatch: () -> Unit,
    onStopFindWatch: () -> Unit,
    onRingPhone: () -> Unit,
    onStopRingPhone: () -> Unit,
    onInstallWatchface: () -> Unit,
) {
    val p = LocalPalette.current
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        SkSectionLabel(text = "快捷功能")
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickAction(
                icon = Icons.Outlined.Watch,
                label = "查找手环",
                enabled = connected,
                onClick = onFindWatch,
                modifier = Modifier.weight(1f),
            )
            QuickAction(
                icon = Icons.Outlined.Refresh,
                label = "停止响铃",
                enabled = connected,
                onClick = { onStopFindWatch(); onStopRingPhone() },
                modifier = Modifier.weight(1f),
            )
            QuickAction(
                icon = Icons.Outlined.Phone,
                label = "查找手机",
                enabled = connected,
                onClick = onRingPhone,
                modifier = Modifier.weight(1f),
            )
            QuickAction(
                icon = Icons.Outlined.Download,
                label = "安装表盘",
                enabled = connected && !installing,
                onClick = onInstallWatchface,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun QuickAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    Column(
        modifier = modifier
            .clip(Sk.shape(Sk.radiusInner))
            .skPressable(scaleTo = 0.96f, enabled = enabled, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SkIconBadge(
            icon = icon,
            tone = if (enabled) p.textMid else p.textLow,
            size = Sk.badgeSm,
            glyphSize = Sk.glyphSm,
        )
        Text(
            label,
            style = SkType.sub,
            color = if (enabled) p.textHi else p.textLow,
        )
    }
}

@Composable
private fun DataRows(c: MiBandCache) {
    val p = LocalPalette.current
    val rows = buildList {
        add("充电状态" to when (c.charging) { true -> "充电中"; false -> "未充电"; null -> "—" })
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

@Composable
private fun WatchfaceRow(
    watchface: BandWatchface,
    connected: Boolean,
    onApply: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Sk.shape(12.dp))
            .background(if (watchface.active) p.accent.copy(alpha = 0.12f) else Sk.surfaceHigh())
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SkIconBadge(
            icon = Icons.Outlined.Watch,
            tone = if (watchface.active) p.accent else p.textMid,
            size = Sk.badgeSm,
            glyphSize = Sk.glyphSm,
        )
        Column(Modifier.weight(1f)) {
            Text(
                watchface.name.ifBlank { watchface.id.ifBlank { "未命名表盘" } },
                style = SkType.rowTitle,
                color = p.textHi,
            )
            Text(
                if (watchface.active) "当前表盘 · ${watchface.id}" else watchface.id,
                style = SkType.sub,
                color = p.textMid,
            )
        }
        if (!watchface.active) {
            SkButton(
                text = "应用",
                onClick = onApply,
                enabled = connected,
                fillWidth = false,
                style = SkButtonStyle.Secondary,
            )
        }
        if (watchface.canDelete) {
            SkButton(
                text = "删除",
                onClick = onDelete,
                enabled = connected,
                fillWidth = false,
                style = SkButtonStyle.Ghost,
            )
        }
    }
}

@Composable
private fun WorkoutTypeRow(type: BandWorkoutType) {
    val p = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Sk.shape(12.dp))
            .background(Sk.surfaceHigh())
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(workoutName(type.type), style = SkType.body, color = p.textHi, modifier = Modifier.weight(1f))
        type.unknown2?.let { Text("参数 $it", style = SkType.sub, color = p.textLow) }
    }
}

@Composable
private fun WorkoutStatusRow(status: BandWorkoutStatus?) {
    val p = LocalPalette.current
    if (status == null) return
    val stateText = when (status.state) {
        0 -> "已开始"
        1 -> "已恢复"
        2 -> "已暂停"
        3 -> "已结束"
        else -> "状态 ${status.state}"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Sk.shape(12.dp))
            .background(p.accent.copy(alpha = 0.08f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("当前运动 #${status.sport}", style = SkType.body, color = p.textHi, modifier = Modifier.weight(1f))
        Text(stateText, style = SkType.body, color = p.accent)
    }
}

private fun workoutName(code: Int): String = when (code) {
    1 -> "户外跑步"
    2 -> "步行"
    3 -> "徒步"
    4 -> "越野徒步"
    5 -> "越野跑"
    6 -> "户外骑行"
    501 -> "摔跤"
    else -> "运动 #$code"
}

private fun formatTime(ts: Long): String {
    if (ts <= 0L) return ""
    return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ts))
}
