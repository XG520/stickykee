package cn.stickykee.nativeapp.ui.band

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsRun
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.band.MiBandCache
import cn.stickykee.nativeapp.band.MiBandRuntime
import cn.stickykee.nativeapp.band.MiBandStore
import cn.stickykee.nativeapp.band.protocol.BandWatchface
import cn.stickykee.nativeapp.band.protocol.BandWorkoutStatus
import cn.stickykee.nativeapp.band.protocol.BandWorkoutType
import cn.stickykee.nativeapp.common.api.MiWatchfaceApi
import cn.stickykee.nativeapp.common.api.WatchfaceCatalogItem
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkButtonStyle
import cn.stickykee.nativeapp.ui.design.SkIconBadge
import cn.stickykee.nativeapp.ui.design.SkRow
import cn.stickykee.nativeapp.ui.design.SkSectionLabel
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.components.SegmentedControl
import cn.stickykee.nativeapp.ui.design.skGlow
import cn.stickykee.nativeapp.ui.design.skPressable
import cn.stickykee.nativeapp.ui.stock.decodeScaled
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import android.util.LruCache
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val BAND_MODEL = "lchz.watch.m67"

/**
 * 手环管理页：参考小米运动健康的设备概览、健康摘要、表盘市场与功能入口。
 * 页面只保留手环直连相关能力，不加入广告、新闻、营销活动等入口；
 * 连接、密钥、蓝牙选择仍在连接设置页 [MiBandScreen]。
 */
@Composable
fun MiBandManageScreen(
    onOpenConnection: () -> Unit,
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val state by MiBandRuntime.state.collectAsState()
    val scope = rememberCoroutineScope()
    val catalogApi = remember { MiWatchfaceApi() }

    var catalogItems by remember { mutableStateOf<List<WatchfaceCatalogItem>>(emptyList()) }
    var catalogLoading by remember { mutableStateOf(false) }
    var catalogError by remember { mutableStateOf("") }
    var installingCatalogId by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { MiBandRuntime.load(context) }

    fun loadCatalog() {
        scope.launch {
            catalogLoading = true
            catalogError = ""
            runCatching { catalogApi.catalog(BAND_MODEL) }
                .onSuccess { catalogItems = it }
                .onFailure { catalogError = it.message ?: "表盘目录加载失败" }
            catalogLoading = false
        }
    }

    fun installCatalog(item: WatchfaceCatalogItem) {
        if (!item.hasFile) return
        scope.launch {
            installingCatalogId = item.id
            runCatching { catalogApi.download(item.installUrl) }
                .onSuccess { bytes ->
                    MiBandRuntime.installWatchfaceBytes(context, item.id, item.name, bytes)
                }
                .onFailure { catalogError = "下载失败：${it.message ?: "网络错误"}" }
            installingCatalogId = ""
        }
    }

    LaunchedEffect(Unit) { loadCatalog() }

    var showWatchfaces by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }
    var section by remember { mutableStateOf(BandSection.Health) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { MiBandRuntime.installWatchfaceFromUri(context, it) }
    }

    val connected = state.phase == MiBandRuntime.Phase.CONNECTED

    Column(
        modifier = Modifier
            .fillMaxSize()
            .skGlow(p.accentInk)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 18.dp)
            .padding(top = 6.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PageHeader()

        SegmentedControl(
            options = BandSection.entries.map { it.label },
            selectedIndex = BandSection.entries.indexOf(section),
            onSelect = { index -> section = BandSection.entries[index] },
        )

        when (section) {
            BandSection.Health -> {
                HealthSummaryCard(cache = state.cache)
                HealthDetailsCard(cache = state.cache, samples = state.heartSamples)
            }

            BandSection.Workout -> {
                WorkoutCard(
                    connected = connected,
                    status = state.workoutStatus,
                    types = state.workoutTypes,
                    onRefresh = { MiBandRuntime.refreshWorkoutTypes() },
                )
            }

            BandSection.Device -> {
                DeviceHeroCard(
                    state = state,
                    connected = connected,
                    onSync = { MiBandRuntime.syncNow(context) },
                )

                DeviceDetailsCard(
                    state = state,
                    address = MiBandStore.deviceAddress(context),
                )

                WatchfaceMarketCard(
                    connected = connected,
                    installing = state.watchfaceInstalling,
                    watchfaces = state.watchfaces,
                    showAll = showWatchfaces,
                    onToggleAll = { showWatchfaces = !showWatchfaces },
                    onRefresh = { MiBandRuntime.refreshWatchfaces() },
                    onInstall = { filePicker.launch(arrayOf("*/*")) },
                    installMessage = state.watchfaceInstallMessage,
                    installProgress = state.watchfaceInstallProgress,
                    onApply = { id -> MiBandRuntime.applyWatchface(id) },
                    onDelete = { id -> MiBandRuntime.removeWatchface(id) },
                )

                OnlineWatchfaceCard(
                    api = catalogApi,
                    connected = connected,
                    installing = state.watchfaceInstalling,
                    installingCatalogId = installingCatalogId,
                    items = catalogItems,
                    loading = catalogLoading,
                    error = catalogError,
                    onRefresh = ::loadCatalog,
                    onInstall = ::installCatalog,
                )

                DeviceFunctionCard(
                    connected = connected,
                    onFindWatch = { MiBandRuntime.findWatch(true) },
                    onStopFindWatch = { MiBandRuntime.findWatch(false) },
                    onRingPhone = { MiBandRuntime.ringPhoneNow() },
                    onStopRingPhone = { MiBandRuntime.stopPhoneRingNow() },
                    onSyncClock = { MiBandRuntime.syncClockNow(context) },
                    onOpenConnection = onOpenConnection,
                )

                DebugLogCard(
                    logs = state.logs,
                    expanded = showLogs,
                    onToggle = { showLogs = !showLogs },
                    onClear = { MiBandRuntime.clearLogs(context) },
                )
            }
        }
    }
}

private enum class BandSection(val label: String) {
    Health("健康"),
    Workout("运动"),
    Device("设备"),
}

@Composable
private fun PageHeader() {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth()) {
        Text("穿戴设备", style = SkType.display, color = p.textHi)
        Spacer(Modifier.height(4.dp))
        Text("直连小米手环 8 Pro / 9 Pro · 本地管理", style = SkType.sub, color = p.textMid)
    }
}

@Composable
private fun DeviceHeroCard(
    state: MiBandRuntime.UiState,
    connected: Boolean,
    onSync: () -> Unit,
) {
    val p = LocalPalette.current
    val name = shortBandName(state.connectedName)
    val batteryLine = buildString {
        state.cache.batteryLevel?.let { append("电量 $it%") }
        state.cache.charging?.let { charging ->
            append(if (isNotEmpty()) " · " else "")
            append(if (charging) "充电中" else "未充电")
        }
        if (isEmpty()) append("等待同步电量")
    }
    val statusText = state.statusText.ifBlank { if (connected) "已连接" else "未连接" }

    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(width = 96.dp, height = 124.dp)
                    .clip(Sk.shape(26.dp))
                    .background(p.bgGlass1),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Watch,
                    contentDescription = null,
                    tint = p.textHi,
                    modifier = Modifier.size(48.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    name,
                    style = SkType.heroTitle,
                    color = p.textHi,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    statusText,
                    style = SkType.body,
                    color = if (connected) p.ok else p.textMid,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    batteryLine,
                    style = SkType.sub,
                    color = p.textMid,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SkButton(
                        text = if (state.phase == MiBandRuntime.Phase.SYNCING) "同步中…" else "同步",
                        onClick = onSync,
                        enabled = connected,
                        fillWidth = false,
                        style = SkButtonStyle.Secondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceDetailsCard(
    state: MiBandRuntime.UiState,
    address: String,
) {
    val p = LocalPalette.current
    val c = state.cache
    val rows = buildList {
        add("型号" to (c.model.ifBlank { "—" }))
        add("固件" to (c.firmware.ifBlank { "—" }))
        add("序列号" to (c.serialNumber.ifBlank { "—" }))
        add("蓝牙地址" to (address.ifBlank { "—" }))
        add("佩戴" to when (c.worn) { true -> "已佩戴"; false -> "未佩戴"; null -> "—" })
        add("状态" to when (c.asleep) { true -> "睡眠中"; false -> "清醒"; null -> "—" })
    }
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        SkSectionLabel(text = "设备信息")
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            rows.forEach { (label, value) ->
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = SkType.body, color = p.textMid, modifier = Modifier.weight(1f))
                    Text(value, style = SkType.body, color = p.textHi, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun HealthSummaryCard(cache: MiBandCache) {
    val p = LocalPalette.current
    val calories = cache.liveCalories ?: cache.todayCalories
    val steps = cache.liveSteps ?: cache.todaySteps
    val hours = cache.liveStandingHours
    val heart = cache.liveHeartRate?.takeIf { it > 0 } ?: cache.todayHrResting?.takeIf { it > 0 }

    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SummaryStat(
                icon = Icons.AutoMirrored.Outlined.DirectionsRun,
                label = "步数",
                value = steps?.toString() ?: "—",
                unit = "步",
                tone = p.ok,
                modifier = Modifier.weight(1f),
            )
            SummaryStat(
                icon = Icons.Outlined.Bolt,
                label = "热量",
                value = calories?.toString() ?: "—",
                unit = "千卡",
                tone = p.warn,
                modifier = Modifier.weight(1f),
            )
            SummaryStat(
                icon = Icons.Outlined.Favorite,
                label = "心率",
                value = heart?.toString() ?: "—",
                unit = "bpm",
                tone = p.err,
                modifier = Modifier.weight(1f),
            )
            SummaryStat(
                icon = Icons.Outlined.Schedule,
                label = "活动",
                value = hours?.takeIf { it > 0 }?.toString() ?: "—",
                unit = "小时",
                tone = p.info,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SummaryStat(
    icon: ImageVector,
    label: String,
    value: String,
    unit: String,
    tone: Color,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    Column(
        modifier = modifier
            .clip(Sk.shape(18.dp))
            .background(Sk.surfaceHigh())
            .padding(horizontal = 8.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, contentDescription = null, tint = tone, modifier = Modifier.size(18.dp))
            Text(
                label,
                style = SkType.sub,
                color = p.textMid,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                value,
                style = SkType.rowTitle,
                color = p.textHi,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(4.dp))
            Text(unit, style = SkType.sub, color = p.textMid)
        }
    }
}

@Composable
private fun WatchfaceMarketCard(
    connected: Boolean,
    installing: Boolean,
    watchfaces: List<BandWatchface>,
    showAll: Boolean,
    onToggleAll: () -> Unit,
    onRefresh: () -> Unit,
    onInstall: () -> Unit,
    installMessage: String,
    installProgress: Int,
    onApply: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val p = LocalPalette.current
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        SkSectionLabel(
            text = "表盘市场",
            count = "${watchfaces.size}",
            trailing = {
                Text(
                    if (showAll) "收起" else "全部",
                    style = SkType.sub,
                    color = p.accentInk,
                    modifier = Modifier.clip(Sk.shape(12.dp)),
                )
            },
        )
        Spacer(Modifier.height(10.dp))

        if (watchfaces.isEmpty()) {
            Text("连接后自动拉取已安装表盘；也可以从本机选择表盘文件安装。", style = SkType.sub, color = p.textMid)
        } else {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                watchfaces.forEach { watchface ->
                    WatchfaceThumb(watchface = watchface, connected = connected, onApply = onApply)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SkButton(
                text = "刷新表盘",
                onClick = onRefresh,
                enabled = connected,
                fillWidth = false,
                style = SkButtonStyle.Secondary,
            )
            SkButton(
                text = "安装本地表盘",
                onClick = onInstall,
                enabled = connected && !installing,
                fillWidth = false,
                style = SkButtonStyle.Secondary,
            )
        }

        if (installMessage.isNotBlank() || installing) {
            Spacer(Modifier.height(10.dp))
            Text(
                "${installMessage.ifBlank { "表盘处理中" }} · ${installProgress}%",
                style = SkType.sub,
                color = p.accent,
            )
        }

        if (showAll) {
            Spacer(Modifier.height(12.dp))
            if (watchfaces.isEmpty()) {
                Text("暂无表盘记录", style = SkType.sub, color = p.textLow)
            } else {
                watchfaces.forEach { watchface ->
                    WatchfaceRow(
                        watchface = watchface,
                        connected = connected,
                        onApply = { onApply(watchface.id) },
                        onDelete = { onDelete(watchface.id) },
                    )
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun OnlineWatchfaceCard(
    api: MiWatchfaceApi,
    connected: Boolean,
    installing: Boolean,
    installingCatalogId: String,
    items: List<WatchfaceCatalogItem>,
    loading: Boolean,
    error: String,
    onRefresh: () -> Unit,
    onInstall: (WatchfaceCatalogItem) -> Unit,
) {
    val p = LocalPalette.current
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SkSectionLabel(
                text = "在线表盘",
                count = "${items.size}",
                modifier = Modifier.weight(1f),
            )
            SkButton(
                text = "刷新",
                onClick = onRefresh,
                enabled = !loading,
                fillWidth = false,
                style = SkButtonStyle.Secondary,
            )
        }
        Spacer(Modifier.height(10.dp))

        when {
            loading -> Text("表盘目录加载中…", style = SkType.sub, color = p.textMid)
            error.isNotBlank() -> Text(error, style = SkType.sub, color = p.err)
            items.isEmpty() -> Text("暂无可选表盘", style = SkType.sub, color = p.textLow)
            else -> FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items.forEach { item ->
                    OnlineWatchfaceItem(
                        api = api,
                        item = item,
                        connected = connected,
                        busy = installing || installingCatalogId == item.id,
                        onInstall = { onInstall(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun OnlineWatchfaceItem(
    api: MiWatchfaceApi,
    item: WatchfaceCatalogItem,
    connected: Boolean,
    busy: Boolean,
    onInstall: () -> Unit,
) {
    val p = LocalPalette.current
    Column(
        modifier = Modifier
            .width(108.dp)
            .clip(Sk.shape(18.dp))
            .background(Sk.surfaceHigh())
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        OnlineWatchfaceThumb(api = api, item = item)
        Spacer(Modifier.height(8.dp))
        Text(
            item.name.ifBlank { "未命名表盘" },
            style = SkType.sub,
            color = p.textHi,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "${formatWatchfaceSize(item.installSize)} · ${item.installFormat}",
            style = SkType.sub,
            color = p.textLow,
            maxLines = 1,
        )
        Spacer(Modifier.height(6.dp))
        SkButton(
            text = if (busy) "安装中" else "安装",
            onClick = onInstall,
            enabled = connected && !busy && item.hasFile,
            fillWidth = false,
            style = SkButtonStyle.Secondary,
        )
    }
}

@Composable
private fun OnlineWatchfaceThumb(api: MiWatchfaceApi, item: WatchfaceCatalogItem) {
    val p = LocalPalette.current
    var bmp by remember(item.iconUrl) { mutableStateOf(WatchfaceIconCache.get(item.iconUrl)) }
    LaunchedEffect(item.iconUrl) {
        if (bmp == null && item.iconUrl.isNotBlank()) {
            bmp = runCatching { decodeScaled(api.download(item.iconUrl), 240) }.getOrNull()
            bmp?.let { WatchfaceIconCache.put(item.iconUrl, it) }
        }
    }
    Box(
        modifier = Modifier
            .size(width = 92.dp, height = 116.dp)
            .clip(Sk.shape(18.dp))
            .background(Sk.surfaceHigh()),
        contentAlignment = Alignment.Center,
    ) {
        val image = bmp
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                Icons.Outlined.Watch,
                contentDescription = null,
                tint = p.textMid,
                modifier = Modifier.size(34.dp),
            )
        }
    }
}

private object WatchfaceIconCache {
    private val cache = LruCache<String, ImageBitmap>(16)
    fun get(url: String): ImageBitmap? = cache.get(url)
    fun put(url: String, bitmap: ImageBitmap) { cache.put(url, bitmap) }
}

private fun formatWatchfaceSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    bytes >= 1024L -> "${bytes / 1024L} KB"
    bytes > 0L -> "${bytes} B"
    else -> "未知大小"
}

@Composable
private fun WatchfaceThumb(
    watchface: BandWatchface,
    connected: Boolean,
    onApply: (String) -> Unit,
) {
    val p = LocalPalette.current
    Column(
        modifier = Modifier
            .width(96.dp)
            .clip(Sk.shape(18.dp))
            .skPressable(enabled = connected && !watchface.active) { onApply(watchface.id) },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(width = 84.dp, height = 112.dp)
                .clip(Sk.shape(18.dp))
                .background(if (watchface.active) p.accent.copy(alpha = 0.14f) else Sk.surfaceHigh()),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.Watch,
                contentDescription = null,
                tint = if (watchface.active) p.accent else p.textMid,
                modifier = Modifier.size(34.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            watchface.name.ifBlank { watchface.id.ifBlank { "未命名表盘" } },
            style = SkType.sub,
            color = p.textHi,
            maxLines = 1,
        )
        Text(
            if (watchface.active) "当前" else "点击应用",
            style = SkType.sub,
            color = if (watchface.active) p.accent else p.textLow,
            maxLines = 1,
        )
    }
}

@Composable
private fun DeviceFunctionCard(
    connected: Boolean,
    onFindWatch: () -> Unit,
    onStopFindWatch: () -> Unit,
    onRingPhone: () -> Unit,
    onStopRingPhone: () -> Unit,
    onSyncClock: () -> Unit,
    onOpenConnection: () -> Unit,
) {
    val p = LocalPalette.current
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        SkSectionLabel(text = "设备功能")
        Spacer(Modifier.height(4.dp))
        BandActionRow(
            icon = Icons.Outlined.Watch,
            title = "查找手环",
            sub = "让手环震动并发光提醒",
            enabled = connected,
            onClick = onFindWatch,
        )
        BandActionRow(
            icon = Icons.Outlined.Phone,
            title = "查找手机",
            sub = "从手环端触发手机响铃",
            enabled = connected,
            onClick = onRingPhone,
        )
        BandActionRow(
            icon = Icons.Outlined.Schedule,
            title = "同步时间",
            sub = "将手机日期、时间与时区写入手环",
            enabled = connected,
            onClick = onSyncClock,
        )
        BandActionRow(
            icon = Icons.Outlined.Settings,
            title = "连接设置",
            sub = "蓝牙权限、配对地址与认证密钥",
            enabled = true,
            onClick = onOpenConnection,
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SkButton(
                text = "停止响铃",
                onClick = { onStopFindWatch(); onStopRingPhone() },
                enabled = connected,
                fillWidth = false,
                style = SkButtonStyle.Ghost,
            )
        }
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
private fun BandActionRow(
    icon: ImageVector,
    title: String,
    sub: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    SkRow(
        title = title,
        sub = sub,
        icon = icon,
        showChevron = true,
        onClick = if (enabled) onClick else null,
    )
}

@Composable
private fun WorkoutCard(
    connected: Boolean,
    status: BandWorkoutStatus?,
    types: List<BandWorkoutType>,
    onRefresh: () -> Unit,
) {
    val p = LocalPalette.current
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SkSectionLabel(text = "运动", count = "${types.size} 种", modifier = Modifier.weight(1f))
            SkButton(
                text = "刷新",
                onClick = onRefresh,
                enabled = connected,
                fillWidth = false,
                style = SkButtonStyle.Secondary,
            )
        }
        Spacer(Modifier.height(8.dp))
        WorkoutStatusRow(status)
        if (types.isEmpty()) {
            Text("连接后自动拉取运动类型", style = SkType.sub, color = p.textMid)
        } else {
            Spacer(Modifier.height(6.dp))
            types.take(20).forEach { type ->
                WorkoutTypeRow(type)
                Spacer(Modifier.height(6.dp))
            }
            if (types.size > 20) {
                Text("仅预览前 20 项，共 ${types.size} 种", style = SkType.sub, color = p.textLow)
            }
        }
    }
}

@Composable
private fun HealthDetailsCard(
    cache: MiBandCache,
    samples: List<Pair<Long, Int>>,
) {
    val p = LocalPalette.current
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        SkSectionLabel(text = "健康数据", count = formatTime(cache.syncedAt))
        Spacer(Modifier.height(8.dp))
        DataRows(cache)
        if (samples.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            SkSectionLabel(text = "近期心率", count = "${samples.size} 条")
            Spacer(Modifier.height(6.dp))
            samples.take(5).forEach { (ts, bpm) ->
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        formatTime(ts * 1000L),
                        style = SkType.body,
                        color = p.textMid,
                        modifier = Modifier.weight(1f),
                    )
                    Text("$bpm bpm", style = SkType.body, color = p.textHi)
                }
            }
        }
    }
}

@Composable
private fun DebugLogCard(
    logs: List<String>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onClear: () -> Unit,
) {
    val p = LocalPalette.current
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SkSectionLabel(text = "调试日志", count = "${logs.size}", modifier = Modifier.weight(1f))
            Text(
                if (expanded) "收起" else "展开",
                style = SkType.sub,
                color = p.accentInk,
                modifier = Modifier.clip(Sk.shape(12.dp)),
            )
        }
        if (expanded) {
            Spacer(Modifier.height(8.dp))
            if (logs.isEmpty()) {
                Text("暂无日志", style = SkType.sub, color = p.textMid)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    logs.takeLast(30).forEach { line ->
                        Text(line, style = SkType.sub, color = p.textMid)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            SkButton(
                text = "清空日志",
                onClick = onClear,
                style = SkButtonStyle.Ghost,
                fillWidth = false,
            )
        }
    }
}

@Composable
private fun DataRows(c: MiBandCache) {
    val p = LocalPalette.current
    val rows = buildList {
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Sk.shape(12.dp))
            .background(p.accent.copy(alpha = 0.08f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(workoutName(status.sport), style = SkType.body, color = p.textHi)
            if (status.timestampSec > 0) {
                Text(formatTime(status.timestampSec * 1000L), style = SkType.sub, color = p.textLow)
            }
        }
        Text(workoutStateText(status.state), style = SkType.body, color = p.accent)
    }
}

private fun shortBandName(raw: String): String {
    if (raw.isBlank()) return "小米手环 8 Pro"
    return when {
        raw.contains("9 Pro", ignoreCase = true) -> "小米手环 9 Pro"
        raw.contains("8 Pro", ignoreCase = true) -> "小米手环 8 Pro"
        raw.contains("9", ignoreCase = true) -> "小米手环 9"
        raw.contains("8", ignoreCase = true) -> "小米手环 8"
        else -> raw
    }
}

private fun workoutStateText(state: Int): String = when (state) {
    0 -> "已开始"
    1 -> "已恢复"
    2 -> "已暂停"
    3 -> "已结束"
    else -> "状态 $state"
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
