package cn.stickykee.nativeapp.ui.band

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsRun
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.band.MiBandCache
import cn.stickykee.nativeapp.band.MiBandRuntime
import cn.stickykee.nativeapp.band.gnss.GnssEphemerisStatus
import cn.stickykee.nativeapp.common.health.SleepQualityReport
import cn.stickykee.nativeapp.common.health.SleepSegment
import cn.stickykee.nativeapp.common.health.SleepStageId
import cn.stickykee.nativeapp.common.util.BandUpdateFrequencyPolicy
import cn.stickykee.nativeapp.ui.theme.Palette
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import cn.stickykee.nativeapp.band.MiBandStore
import cn.stickykee.nativeapp.band.protocol.BandWatchface
import cn.stickykee.nativeapp.band.protocol.BandWorkoutStatus
import cn.stickykee.nativeapp.band.protocol.BandWorkoutType
import cn.stickykee.nativeapp.common.api.MiWatchfaceApi
import cn.stickykee.nativeapp.common.api.WatchfaceCatalogItem
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.GlassField
import cn.stickykee.nativeapp.ui.components.SegmentedControl
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkButtonStyle
import cn.stickykee.nativeapp.ui.design.SkIconBadge
import cn.stickykee.nativeapp.ui.design.SkRow
import cn.stickykee.nativeapp.ui.design.SkSectionLabel
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.design.skGlow
import cn.stickykee.nativeapp.ui.design.skPressable
import cn.stickykee.nativeapp.ui.stock.decodeScaled
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import android.util.LruCache
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private const val ONLINE_PAGE_SIZE = 6

/**
 * 手环管理页（全新 UI，对齐 HyperOS 设计语言 + 运动感原型）：
 *  - 顶部页头（穿戴设备）
 *  - 四段切换：健康 / 运动 / 设备 / 工具（页内 [SegmentedControl]）
 *  - 健康：统计宫格 + 健康数据柱状 + 心率曲线 + 近期心率折线 + 睡眠 + 血氧
 *  - 运动：实时计时 + 运动类型网格 + 最近运动
 *  - 设备：设备 hero（点击展开详情）+ 已安装表盘横滑 + 在线表盘横滑懒加载 + 设备功能
 *  - 工具：数据同步（进度）+ 时钟同步 + 连接设置跳转 + 调试日志
 *
 * 连接、密钥、蓝牙扫描仍在 [MiBandScreen]，本页通过 [onOpenConnection] 跳转。
 */
@Composable
fun MiBandManageScreen(
    onOpenConnection: () -> Unit,
    onOpenAssistant: () -> Unit,
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val state by MiBandRuntime.state.collectAsState()
    val scope = rememberCoroutineScope()
    val catalogApi = remember { MiWatchfaceApi() }
    val catalogModel = state.activeModel.catalogModel

    // 页面可见时手环实时流常开；离开后由运行时切到按档位开窗采样，降低手环耗电。
    DisposableEffect(Unit) {
        MiBandRuntime.setLiveUiVisible(context.applicationContext, true)
        onDispose { MiBandRuntime.setLiveUiVisible(context.applicationContext, false) }
    }

    var catalogItems by remember { mutableStateOf<List<WatchfaceCatalogItem>>(emptyList()) }
    var catalogPage by remember { mutableStateOf(0) }
    var catalogHasMore by remember { mutableStateOf(true) }
    var catalogError by remember { mutableStateOf("") }
    var catalogTailError by remember { mutableStateOf("") }
    var installingCatalogId by remember { mutableStateOf("") }

    // 在线表盘按锚点分页；横滑到尾部后把下一页追加到当前列表后面。
    var onlineLoadingTail by remember { mutableStateOf(false) }

    fun mergeCatalogItems(
        current: List<WatchfaceCatalogItem>,
        incoming: List<WatchfaceCatalogItem>,
    ): List<WatchfaceCatalogItem> {
        val merged = LinkedHashMap<String, WatchfaceCatalogItem>()
        (current + incoming).forEach { item ->
            val key = item.id.ifBlank { "${item.iconUrl}|${item.name}" }
            if (!merged.containsKey(key)) merged[key] = item
        }
        return merged.values.toList()
    }

    suspend fun requestCatalogPage(reset: Boolean) {
        if (onlineLoadingTail) return
        val targetPage = if (reset) 0 else catalogPage
        onlineLoadingTail = true
        if (reset) catalogError = ""

        runCatching { catalogApi.catalogPage(catalogModel, targetPage, ONLINE_PAGE_SIZE) }
            .onSuccess { page ->
                catalogItems = mergeCatalogItems(
                    current = if (reset) emptyList() else catalogItems,
                    incoming = page.items,
                )
                catalogPage = page.page + 1
                catalogHasMore = page.hasMore
                catalogTailError = ""
            }
            .onFailure {
                val message = it.message ?: "表盘目录加载失败"
                if (reset && catalogItems.isEmpty()) {
                    catalogError = message
                } else if (!reset) {
                    catalogTailError = "继续左滑重试：$message"
                }
            }

        onlineLoadingTail = false
    }

    LaunchedEffect(Unit) { MiBandRuntime.load(context) }
    // 切换手环后按当前绑定的型号重新加载对应商店目录，避免把 8 Pro / 9 Pro 表盘混用。
    val catalogDeviceKey = "${state.connectedAddress}|${catalogModel}"
    LaunchedEffect(catalogDeviceKey) {
        catalogItems = emptyList()
        catalogPage = 0
        catalogHasMore = true
        catalogError = ""
        catalogTailError = ""
        requestCatalogPage(reset = true)
    }

    fun installCatalog(item: WatchfaceCatalogItem) {
        if (!item.hasFile) return
        if (installingCatalogId.isNotBlank()) return
        val st = MiBandRuntime.state.value
        if (st.watchfaceInstalling || st.quickAppInstalling) return
        installingCatalogId = item.id
        scope.launch {
            catalogError = ""
            try {
                runCatching { catalogApi.download(item.installUrl) }
                    .onSuccess { bytes ->
                        MiBandRuntime.installWatchfaceBytes(context, item.id, item.name, bytes)
                    }
                    .onFailure { catalogError = "下载失败：${it.message ?: "网络错误"}" }
            } finally {
                installingCatalogId = ""
            }
        }
    }

    fun loadMoreOnline() {
        if (onlineLoadingTail || !catalogHasMore) return
        scope.launch {
            catalogTailError = ""
            requestCatalogPage(reset = false)
        }
    }

    var showLogs by remember { mutableStateOf(false) }
    var section by remember { mutableStateOf(BandSection.Health) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { MiBandRuntime.importBandResourceFromUri(context, it) }
    }

    val connected = state.phase == MiBandRuntime.Phase.CONNECTED

    Column(
        modifier = Modifier
            .fillMaxSize()
            .skGlow(p.accentInk)
            .statusBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(top = 6.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            PageHeader()

            when (section) {
            BandSection.Health -> HealthSection(cache = state.cache, samples = state.heartSamples)

            BandSection.Workout -> WorkoutSection(
                connected = connected,
                status = state.workoutStatus,
                types = state.workoutTypes,
                onRefresh = { MiBandRuntime.refreshWorkoutTypes() },
            )

            BandSection.Device -> DeviceSection(
                state = state,
                connected = connected,
                onlineItems = catalogItems,
                onlineTotal = catalogItems.size,
                onlineHasMore = catalogHasMore,
                onlineLoadingTail = onlineLoadingTail,
                onlineError = catalogError,
                onlineTailError = catalogTailError,
                installing = state.watchfaceInstalling || state.quickAppInstalling || installingCatalogId.isNotBlank(),
                installingCatalogId = installingCatalogId.ifBlank {
                    if (state.watchfaceInstalling) state.watchfaceInstallingId else ""
                },
                onSync = { MiBandRuntime.syncNow(context) },
                onLoadMore = ::loadMoreOnline,
                onRefreshOnline = { scope.launch { requestCatalogPage(reset = true) } },
                onInstallLocal = { filePicker.launch(arrayOf("*/*")) },
                onInstallCatalog = ::installCatalog,
                onApplyWatchface = { MiBandRuntime.applyWatchface(it) },
                onDeleteWatchface = { MiBandRuntime.removeWatchface(it) },
                onFindWatch = { MiBandRuntime.findWatch(true) },
                onRingPhone = { MiBandRuntime.ringPhoneNow() },
                onStopAll = { MiBandRuntime.findWatch(false); MiBandRuntime.stopPhoneRingNow() },
                onSyncClock = { MiBandRuntime.syncClockNow(context) },
                onSyncWeather = { MiBandRuntime.syncWeatherNow(context) },
                onOpenAssistant = onOpenAssistant,
                onOpenConnection = onOpenConnection,
            )

            BandSection.Tools -> ToolsSection(
                state = state,
                logsExpanded = showLogs,
                onToggleLogs = { showLogs = !showLogs },
                onClearLogs = { MiBandRuntime.clearLogs(context) },
                onSyncNow = { MiBandRuntime.syncNow(context) },
                onSyncClock = { MiBandRuntime.syncClockNow(context) },
                onOpenConnection = onOpenConnection,
            )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(top = 8.dp, bottom = 10.dp),
        ) {
            SegmentedControl(
                options = BandSection.entries.map { it.label },
                selectedIndex = BandSection.entries.indexOf(section),
                onSelect = { index -> section = BandSection.entries[index] },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private enum class BandSection(val label: String) {
    Health("健康"),
    Workout("运动"),
    Device("设备"),
    Tools("工具"),
}

@Composable
private fun PageHeader() {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth()) {
        Text("穿戴设备", style = SkType.display, color = p.textHi)
        Spacer(Modifier.height(4.dp))
        Text("直连小米手环 · 本地管理", style = SkType.sub, color = p.textMid)
    }
}

/* ==================================================================== */
/*  健康页                                                             */
/* ==================================================================== */

@Composable
private fun HealthSection(
    cache: MiBandCache,
    samples: List<Pair<Long, Int>>,
) {
    val p = LocalPalette.current
    val calories = cache.liveCalories ?: cache.todayCalories
    val steps = cache.liveSteps ?: cache.todaySteps
    val heart = cache.liveHeartRate?.takeIf { it > 0 } ?: cache.todayHrResting?.takeIf { it > 0 }
    val hours = cache.liveStandingHours
    // 今日概览的日期与同步状态都取真实缓存，不再写死「12-18 · 已同步」
    val overviewMeta = remember(cache.todayDate, cache.syncedAt, cache.todaySteps) {
        val day = cache.todayDate.takeIf { it.isNotBlank() }
            ?: cache.syncedAt.takeIf { it > 0L }?.let { SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date(it)) }
            ?: "今日"
        val synced = cache.syncedAt > 0L || cache.todaySteps != null || cache.todayCalories != null ||
            cache.todayDistanceMeters != null
        "$day · ${if (synced) "已同步" else "未同步"}"
    }

    SkSurface(modifier = Modifier.fillMaxWidth()) {
        SkSectionLabel(text = "今日概览", count = overviewMeta)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SummaryStat(Icons.AutoMirrored.Outlined.DirectionsRun, "步数", steps?.toString() ?: "—", "步", p.ok, Modifier.weight(1f))
            SummaryStat(Icons.Outlined.Bolt, "热量", calories?.toString() ?: "—", "千卡", p.warn, Modifier.weight(1f))
            SummaryStat(Icons.Outlined.Favorite, "心率", heart?.toString() ?: "—", "bpm", p.err, Modifier.weight(1f))
            SummaryStat(Icons.Outlined.Schedule, "活动", hours?.takeIf { it > 0 }?.toString() ?: "—", "小时", p.info, Modifier.weight(1f))
        }
    }

    SkSectionLabel(text = "今日健康数据")
    HealthBarChart(cache = cache)

    SkSectionLabel(text = "心率曲线")
    HrCurveCard(samples = samples, cache = cache)

    val latestHeart = samples.maxByOrNull { it.first }?.second
    SkSectionLabel(
        text = "近期心率样本",
        count = if (samples.isEmpty()) "暂无样本" else buildString {
            append("${samples.size} 条")
            latestHeart?.let { append(" · $it bpm") }
        },
    )
    RecentHrLineCard(samples = samples)

    SkSectionLabel(text = "睡眠分析")
    SleepCard(cache = cache)

    SkSectionLabel(text = "血氧")
    Spo2Card(cache = cache)
}

@Composable
private fun SummaryStat(
    icon: ImageVector,
    label: String,
    value: String,
    unit: String,
    tone: Color,
    modifier: Modifier,
) {
    val p = LocalPalette.current
    Column(
        modifier = modifier
            .clip(Sk.shape(Sk.radiusInner))
            .background(Sk.surfaceHigh())
            .padding(horizontal = 8.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, contentDescription = null, tint = tone, modifier = Modifier.size(18.dp))
            Text(label, style = SkType.sub, color = p.textMid, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = SkType.rowTitle, color = p.textHi, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(4.dp))
            Text(unit, style = SkType.sub, color = p.textMid)
        }
    }
}

/**
 * 今日健康数据柱状图：只画真实有值的指标（步数 / 热量 / 心率 / 活动 / 距离）。
 * 全部为空时给出明确空态，不再摆五根「—」占位彩条。
 */
@Composable
private fun HealthBarChart(cache: MiBandCache) {
    val p = LocalPalette.current
    data class BarSpec(val label: String, val value: String, val ratio: Float, val tone: Color)
    val steps = cache.liveSteps ?: cache.todaySteps ?: 0
    val calories = cache.liveCalories ?: cache.todayCalories ?: 0
    val heart = cache.liveHeartRate ?: cache.todayHrResting ?: 0
    val hours = cache.liveStandingHours ?: 0
    val distanceKm = (cache.todayDistanceMeters ?: 0) / 1000.0
    val bars = listOfNotNull(
        if (steps > 0) BarSpec("步数", steps.toString(), (steps / 10000f).coerceIn(0.12f, 1f), p.ok) else null,
        if (calories > 0) BarSpec("热量", calories.toString(), (calories / 1000f).coerceIn(0.12f, 1f), p.warn) else null,
        if (heart > 0) BarSpec("心率", heart.toString(), (heart / 180f).coerceIn(0.12f, 1f), p.err) else null,
        if (hours > 0) BarSpec("活动", hours.toString(), (hours / 12f).coerceIn(0.12f, 1f), p.info) else null,
        if (distanceKm > 0) BarSpec("距离", "%.1f".format(distanceKm), (distanceKm / 10.0).toFloat().coerceIn(0.12f, 1f), p.info) else null,
    )
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        if (bars.isEmpty()) {
            BandEmptyState(
                icon = Icons.AutoMirrored.Outlined.ShowChart,
                title = "暂无今日健康数据",
                hint = "连接手环并同步后，这里显示步数、热量、心率、活动与距离",
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().height(96.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                bars.forEach { bar ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(bar.value, style = SkType.sub, color = p.textMid)
                        Spacer(Modifier.height(4.dp))
                        Box(
                            Modifier
                                .width(26.dp)
                                .height((96.dp * bar.ratio).coerceAtLeast(10.dp))
                                .background(bar.tone, Sk.shape(8.dp)),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(bar.label, style = SkType.sub, color = p.textLow)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("单位：步 / 千卡 / bpm / 小时 / km", style = SkType.sub, color = p.textLow)
        }
    }
}

/**
 * 全天心率曲线：只用真实心率样本（按「一天中的时刻」铺到 00:00–24:00 轴）。
 * 没有样本时给空态，不再用模拟正弦波与写死的 72/78。
 */
@Composable
private fun HrCurveCard(samples: List<Pair<Long, Int>>, cache: MiBandCache) {
    val p = LocalPalette.current
    // 以最新样本所在的自然日为基准，取当天 00:00–24:00 的样本落在时间轴上
    val daySamples = remember(samples) {
        val latest = samples.maxByOrNull { it.first }?.first ?: return@remember emptyList()
        val cal = Calendar.getInstance().apply {
            timeInMillis = latest * 1000L
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val dayStartSec = cal.timeInMillis / 1000L
        val dayEndSec = dayStartSec + 24 * 3600L
        samples.filter { it.first in dayStartSec until dayEndSec && it.second in 30..220 }
            .sortedBy { it.first }
            .map { (it.first - dayStartSec) to it.second }
    }
    val values = daySamples.map { it.second }
    val avg = values.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
    val latestBpm = values.lastOrNull()
    val minBpm = values.minOrNull()
    val maxBpm = values.maxOrNull()

    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SkSectionLabel(
                text = buildString {
                    append("静息 ${cache.todayHrResting ?: "—"}")
                    if (avg != null) append(" · 平均 $avg")
                },
                modifier = Modifier.weight(1f),
            )
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    if (latestBpm != null) "$latestBpm" else "—",
                    style = SkType.number,
                    color = if (latestBpm != null) p.err else p.textLow,
                )
                Text(
                    if (latestBpm != null) "最新 bpm" else "暂无样本",
                    style = SkType.sub,
                    color = p.textMid,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        if (daySamples.isEmpty()) {
            Text(
                "连接手环后按时间自动记录心率，生成当天 00:00–24:00 心率曲线",
                style = SkType.sub,
                color = p.textMid,
            )
        } else {
            DayHrCurve(
                samples = daySamples,
                stroke = p.err,
                fill = p.err,
                modifier = Modifier.fillMaxWidth().height(80.dp),
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("00:00", "06:00", "12:00", "18:00", "24:00").forEach {
                    Text(it, style = SkType.sub, color = p.textLow)
                }
            }
            if (minBpm != null && maxBpm != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "最低 $minBpm · 最高 $maxBpm bpm · 共 ${daySamples.size} 个样本",
                    style = SkType.sub,
                    color = p.textLow,
                )
            }
        }
    }
}

@Composable
private fun RecentHrLineCard(samples: List<Pair<Long, Int>>) {
    val p = LocalPalette.current
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        if (samples.isEmpty()) {
            BandEmptyState(
                icon = Icons.Outlined.Favorite,
                title = "暂无近期心率样本",
                hint = "连接手环后自动拉取心率样本并绘制折线",
            )
        } else {
            val pts = samples.sortedBy { it.first }.takeLast(5)
            val bps = pts.map { it.second.toFloat() }
            val lo = (bps.minOrNull() ?: 60f) - 10f
            val hi = (bps.maxOrNull() ?: 100f) + 10f
            val norm = { v: Float -> ((v - lo) / (hi - lo).coerceAtLeast(1f)).coerceIn(0f, 1f) }
            HeartRatePolyline(
                values = pts.map { norm(it.second.toFloat()) },
                stroke = p.info,
                fill = p.info,
                modifier = Modifier.fillMaxWidth().height(80.dp),
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                pts.forEach { (ts, _) ->
                    Text(formatTime(ts * 1000L).takeLast(5), style = SkType.sub, color = p.textLow)
                }
            }
        }
    }
}

@Composable
private fun SleepCard(cache: MiBandCache) {
    val p = LocalPalette.current
    val total = cache.todaySleepMinutes ?: 0
    val deep = cache.sleepDeepMinutes ?: 0
    val light = cache.sleepLightMinutes ?: 0
    val rem = cache.sleepRemMinutes ?: 0
    val awake = cache.sleepAwakeMinutes ?: 0
    val report = remember(cache.sleepReportJson) {
        cache.sleepReportJson?.let { raw ->
            runCatching {
                sleepReportJson.decodeFromString<SleepQualityReport>(raw)
            }.getOrNull()
        }
    }
    val segments = report?.segments.orEmpty()
    if (total == 0 && segments.isEmpty() && report == null && cache.sleepScore == null) {
        SkSurface(modifier = Modifier.fillMaxWidth()) {
            BandEmptyState(
                icon = Icons.Outlined.Schedule,
                title = "昨夜睡眠暂无数据",
                hint = "佩戴手环入睡并同步后，这里显示睡眠时长、分期与评分",
            )
        }
        return
    }
    var segmentsExpanded by remember(report?.segments) { mutableStateOf(false) }
    val scoreLine = when {
        report != null -> "评分 ${fmt1(report.score)} · ${report.grade.label}"
        cache.sleepScore != null -> "评分 ${fmt1(cache.sleepScore)} · 估算"
        else -> "评分 —"
    }
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SkSectionLabel(text = "昨夜睡眠", modifier = Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                Text("${total / 60}h ${total % 60}m", style = SkType.number, color = p.textHi)
                Text(scoreLine, style = SkType.sub, color = p.ok)
            }
        }
        Spacer(Modifier.height(10.dp))
        if (segments.isNotEmpty()) {
            SleepStageTimeline(segments = segments)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Sk.shape(Sk.radiusInner))
                    .skPressable(scaleTo = 0.98f, onClick = { segmentsExpanded = !segmentsExpanded })
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (segmentsExpanded) "收起睡眠时段" else "查看各时段（共 ${segments.size} 段）",
                    style = SkType.sub,
                    color = p.info,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    Icons.Outlined.KeyboardArrowDown,
                    contentDescription = null,
                    tint = p.info,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (segmentsExpanded) {
                Spacer(Modifier.height(4.dp))
                SleepSegmentList(segments = segments)
            }
        } else {
            SleepPhaseBars(
                deep = deep, light = light, rem = rem, awake = awake,
                deepColor = p.info, lightColor = p.info, remColor = p.warn, awakeColor = p.err,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            LegendDot(p.info.copy(alpha = 0.6f), "深 ${deep} 分")
            LegendDot(p.info.copy(alpha = 0.3f), "浅 ${light} 分")
            LegendDot(p.warn.copy(alpha = 0.5f), "REM ${rem} 分")
            LegendDot(p.err.copy(alpha = 0.35f), "清醒 ${awake} 分")
        }
        Spacer(Modifier.height(10.dp))
        if (report != null) {
            Text(
                "效率 ${fmt1(report.sleepEfficiencyPercent)}% · 入睡 ${fmt1(report.sleepOnsetLatencyMinutes)} 分 · 觉醒 ${report.awakenings} 次 · 置信度 ${report.confidence.toInt()}%",
                style = SkType.sub,
                color = p.textMid,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "深睡 ${fmt1(report.deepPercent)}% · REM ${fmt1(report.remPercent)}% · 浅睡 ${fmt1(report.lightPercent)}%",
                style = SkType.sub,
                color = p.textMid,
            )
            report.advice.firstOrNull()?.let { tip ->
                Spacer(Modifier.height(6.dp))
                Text(tip, style = SkType.sub, color = p.textHi)
            }
        } else {
            Text(
                "暂无完整分段评估，同步手环睡眠数据后自动生成",
                style = SkType.sub,
                color = p.textLow,
            )
        }
    }
}

private val sleepReportJson = Json { ignoreUnknownKeys = true }

private fun fmt1(value: Double): String = String.format(Locale.US, "%.1f", value)

@Composable
private fun Spo2Card(cache: MiBandCache) {
    val p = LocalPalette.current
    val avg = cache.spo2Avg?.takeIf { it in 50..100 }
    val min = cache.spo2Min?.takeIf { it in 50..100 }
    val max = cache.spo2Max?.takeIf { it in 50..100 }
    val tone = when {
        avg == null -> p.textLow
        avg >= 95 -> p.ok
        avg >= 90 -> p.warn
        else -> p.err
    }
    val verdict = when {
        avg == null -> "暂无数据"
        avg >= 95 -> "正常"
        avg >= 90 -> "偏低"
        else -> "明显偏低"
    }
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SkIconBadge(icon = Icons.Outlined.Favorite, tone = p.info, size = Sk.badge)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("血氧饱和度", style = SkType.rowTitle, color = p.textHi)
                Spacer(Modifier.height(2.dp))
                Text(
                    when {
                        avg == null -> "手环日汇总暂无血氧采样，需手环开启全天血氧并佩戴"
                        else -> buildString {
                            append("正常范围 95%–100%")
                            if (min != null && max != null) append(" · 当日 ${min}–${max}%") 
                            if (cache.spo2Date.isNotBlank()) append(" · ${cache.spo2Date}")
                        }
                    },
                    style = SkType.sub,
                    color = p.textLow,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(if (avg != null) "$avg%" else "—", style = SkType.number, color = tone)
                Text(verdict, style = SkType.sub, color = tone)
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, text: String) {
    val p = LocalPalette.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Text(text, style = SkType.sub, color = p.textMid)
    }
}

/* ==================================================================== */
/*  运动页                                                             */
/* ==================================================================== */

@Composable
private fun WorkoutSection(
    connected: Boolean,
    status: BandWorkoutStatus?,
    types: List<BandWorkoutType>,
    onRefresh: () -> Unit,
) {
    val p = LocalPalette.current
    // 手环端正在进行的运动：只展示协议实际带来的项目、状态与开始时间，
    // 实时距离/心率/配速手环不会经由该通道上报，不做本地推算或写死。
    if (status != null && status.state in 0..1) {
        val activeName = workoutName(status.sport)
        SkSurface(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SkIconBadge(icon = Icons.AutoMirrored.Outlined.DirectionsRun, tone = p.ok, size = Sk.badge)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(activeName, style = SkType.rowTitle, color = p.textHi)
                    Text(
                        if (status.state == 0) "进行中 · 手环端记录" else "已暂停 · 手环端记录",
                        style = SkType.sub,
                        color = p.textMid,
                    )
                }
            }
            if (status.timestampSec > 0L) {
                Spacer(Modifier.height(10.dp))
                Text("开始于 ${formatTime(status.timestampSec * 1000L)}", style = SkType.sub, color = p.textMid)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "实时距离、配速与心率请在手表端查看；运动结束后记录保存在手环内",
                style = SkType.sub,
                color = p.textLow,
            )
        }
    }

    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SkSectionLabel(text = "运动", count = "${types.size} 种", modifier = Modifier.weight(1f))
            SkButton(text = "刷新", onClick = onRefresh, enabled = connected, fillWidth = false, style = SkButtonStyle.Secondary)
        }
        Spacer(Modifier.height(10.dp))
        if (types.isEmpty()) {
            BandEmptyState(
                icon = Icons.AutoMirrored.Outlined.DirectionsRun,
                title = "暂无运动类型",
                hint = "连接手环后自动拉取手环支持的运动项目",
            )
        } else {
            val items = types.take(12)
            for (start in items.indices step 3) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val slice = items.subList(start, minOf(start + 3, items.size))
                    slice.forEach { type -> WorkoutTypeTile(type, Modifier.weight(1f)) }
                    repeat(3 - slice.size) { Box(Modifier.weight(1f)) }
                }
                if (start + 3 < items.size) Spacer(Modifier.height(8.dp))
            }
            if (types.size > 12) {
                Spacer(Modifier.height(6.dp))
                Text("仅预览前 12 项，共 ${types.size} 种", style = SkType.sub, color = p.textLow)
            }
        }
    }

    RecentWorkoutCard()
}

@Composable
private fun WorkoutTypeTile(type: BandWorkoutType, modifier: Modifier) {
    val p = LocalPalette.current
    val name = workoutName(type.type)
    val tone = when (type.type) {
        1 -> p.ok; 2 -> p.info; 3 -> p.warn; 4 -> p.info; 5 -> p.err; 6 -> p.accent; else -> p.textMid
    }
    Column(
        modifier = modifier
            .clip(Sk.shape(Sk.radiusInner))
            .background(Sk.surfaceHigh())
            .padding(vertical = 12.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SkIconBadge(icon = Icons.AutoMirrored.Outlined.DirectionsRun, tone = tone, size = Sk.badgeSm)
        Spacer(Modifier.height(6.dp))
        Text(name, style = SkType.sub, color = p.textHi, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RecentWorkoutCard() {
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        SkSectionLabel(text = "最近运动")
        Spacer(Modifier.height(8.dp))
        // 客户端尚未接入手环运动记录文件的读取与解析，这里如实展示空态，不摆放示例记录。
        BandEmptyState(
            icon = Icons.AutoMirrored.Outlined.DirectionsRun,
            title = "暂无运动记录",
            hint = "客户端暂未接入手环运动记录读取，当前仅支持查看支持的运动类型",
        )
    }
}

/* ==================================================================== */
/*  设备页                                                             */
/* ==================================================================== */

@Composable
private fun DeviceSection(
    state: MiBandRuntime.UiState,
    connected: Boolean,
    onlineItems: List<WatchfaceCatalogItem>,
    onlineTotal: Int,
    onlineHasMore: Boolean,
    onlineLoadingTail: Boolean,
    onlineError: String,
    onlineTailError: String,
    installing: Boolean,
    installingCatalogId: String,
    onSync: () -> Unit,
    onLoadMore: () -> Unit,
    onRefreshOnline: () -> Unit,
    onInstallLocal: () -> Unit,
    onInstallCatalog: (WatchfaceCatalogItem) -> Unit,
    onApplyWatchface: (String) -> Unit,
    onDeleteWatchface: (String) -> Unit,
    onFindWatch: () -> Unit,
    onRingPhone: () -> Unit,
    onStopAll: () -> Unit,
    onSyncClock: () -> Unit,
    onSyncWeather: () -> Unit,
    onOpenAssistant: () -> Unit,
    onOpenConnection: () -> Unit,
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val onlineListState = rememberLazyListState()
    var pendingDeleteWatchface by remember { mutableStateOf<BandWatchface?>(null) }

    pendingDeleteWatchface?.let { wf ->
        AlertDialog(
            onDismissRequest = { pendingDeleteWatchface = null },
            title = { Text("删除表盘", color = p.textHi) },
            text = {
                Text(
                    "确定删除「${wf.name.ifBlank { wf.id }}」吗？删除后如需使用需要重新安装。",
                    color = p.textMid,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = wf.id
                        pendingDeleteWatchface = null
                        onDeleteWatchface(id)
                    },
                ) { Text("删除", color = p.err) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteWatchface = null }) { Text("取消", color = p.textMid) }
            },
        )
    }

    LaunchedEffect(
        onlineItems.size,
        onlineHasMore,
        onlineLoadingTail,
        onlineTailError,
    ) {
        if (
            onlineItems.isEmpty() ||
            !onlineHasMore ||
            onlineLoadingTail ||
            onlineTailError.isNotBlank()
        ) {
            return@LaunchedEffect
        }
        snapshotFlow {
            val layoutInfo = onlineListState.layoutInfo
            val totalCount = layoutInfo.totalItemsCount
            val lastVisibleIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            totalCount > 0 && lastVisibleIndex >= totalCount - 3
        }
            .distinctUntilChanged()
            .collect { nearTail -> if (nearTail) onLoadMore() }
    }

    // ---- 设备 hero（点击展开详情）----
    var expanded by remember { mutableStateOf(false) }
    SkSurface(modifier = Modifier.fillMaxWidth(), onClick = { expanded = !expanded }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(width = 88.dp, height = 108.dp)
                    .clip(Sk.shape(26.dp))
                    .background(p.bgGlass1),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Watch, contentDescription = null, tint = p.textHi, modifier = Modifier.size(44.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(shortBandName(state.connectedName), style = SkType.heroTitle, color = p.textHi, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(
                    state.statusText.ifBlank { if (connected) "已连接" else "未连接" },
                    style = SkType.body,
                    color = if (connected) p.ok else p.textMid,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    buildString {
                        state.cache.batteryLevel?.let { append("电量 $it%") }
                        state.cache.charging?.let {
                            append(if (isNotEmpty()) " · " else "")
                            append(if (it) "充电中" else "未充电")
                        }
                        if (isEmpty()) append("等待同步")
                    },
                    style = SkType.sub,
                    color = p.textMid,
                )
                state.cache.batteryLevel?.let { level ->
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.width(120.dp).height(6.dp).clip(CircleShape).background(p.hairline)) {
                        Box(
                            Modifier
                                .fillMaxHeight()
                                .width((120.dp * level / 100f))
                                .background(if (level >= 20) p.ok else p.err, CircleShape),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SkButton(
                        text = if (state.phase == MiBandRuntime.Phase.SYNCING) "同步中…" else "同步",
                        onClick = onSync,
                        enabled = connected,
                        fillWidth = false,
                        style = SkButtonStyle.Secondary,
                    )
                    SkButton(text = "同步时钟", onClick = onSyncClock, enabled = connected, fillWidth = false, style = SkButtonStyle.Ghost)
                }
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.Outlined.KeyboardArrowDown,
                contentDescription = if (expanded) "收起" else "展开",
                tint = p.accentInk,
                modifier = Modifier.size(22.dp),
            )
        }
        if (expanded) {
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(p.hairline))
            Spacer(Modifier.height(10.dp))
            DeviceDetailRows(state = state, address = MiBandStore.deviceAddress(context))
        }
    }

    // ---- 已安装表盘（横滑）----
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        SkSectionLabel(text = "已安装表盘", count = "${state.watchfaces.size}")
        Spacer(Modifier.height(10.dp))
        if (state.watchfaces.isEmpty()) {
            BandEmptyState(
                icon = Icons.Outlined.Watch,
                title = "暂无已安装表盘",
                hint = "连接手环后自动拉取已安装表盘",
            )
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                state.watchfaces.forEach { wf ->
                    WatchfaceThumb(
                        watchface = wf,
                        connected = connected,
                        controlsEnabled = connected && !installing && state.watchfaceDeletingId.isBlank(),
                        deleting = state.watchfaceDeletingId == wf.id,
                        onApply = onApplyWatchface,
                        onDelete = { pendingDeleteWatchface = wf },
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SkButton(text = "刷新表盘", onClick = { MiBandRuntime.refreshWatchfaces() }, enabled = connected, fillWidth = false, style = SkButtonStyle.Secondary)
            SkButton(text = "安装本地文件", onClick = onInstallLocal, enabled = connected && !installing, fillWidth = false, style = SkButtonStyle.Secondary)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "支持米坛下载的 .bin 表盘与 .rpk 快应用：可分享到糯米，或点「安装本地文件」选择",
            style = SkType.sub,
            color = p.textLow,
        )
        if (state.watchfaceInstalling) {
            Spacer(Modifier.height(8.dp))
            Text("正在安装… ${state.watchfaceInstallProgress}%", style = SkType.sub, color = p.accent)
        }
        if (state.quickAppInstalling) {
            Spacer(Modifier.height(8.dp))
            Text(
                "正在安装快应用… ${state.quickAppInstallMessage.ifBlank { "${state.quickAppInstallProgress}%" }}",
                style = SkType.sub,
                color = p.accent,
            )
        }
    }

    // ---- 已安装快应用 ----
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SkSectionLabel(text = "已安装快应用", count = "${state.quickApps.size}", modifier = Modifier.weight(1f))
            SkButton(
                text = "刷新",
                onClick = { MiBandRuntime.refreshQuickApps() },
                enabled = connected,
                fillWidth = false,
                style = SkButtonStyle.Secondary,
            )
        }
        Spacer(Modifier.height(8.dp))
        if (state.quickApps.isEmpty()) {
            BandEmptyState(
                icon = Icons.Outlined.Watch,
                title = "暂无已安装快应用",
                hint = "暂未读取到快应用列表，连接手环后点击右上角刷新",
            )
        } else {
            state.quickApps.forEach { app ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            app.name,
                            style = SkType.body,
                            color = p.textHi,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            app.id,
                            style = SkType.sub,
                            color = p.textLow,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    SkButton(
                        text = "卸载",
                        onClick = { MiBandRuntime.uninstallQuickApp(app.id, app.sha) },
                        enabled = connected && !installing,
                        fillWidth = false,
                        style = SkButtonStyle.Ghost,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "卸载会直接删除手环内的快应用，安装/卸载期间请保持手环连接",
            style = SkType.sub,
            color = p.textLow,
        )
    }

    // ---- 在线表盘（横滑 + 懒加载）----
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SkSectionLabel(text = "在线表盘", count = "$onlineTotal", modifier = Modifier.weight(1f))
            SkButton(text = "刷新", onClick = onRefreshOnline, fillWidth = false, style = SkButtonStyle.Secondary)
        }
        Spacer(Modifier.height(10.dp))
        when {
            onlineError.isNotBlank() -> Text(onlineError, style = SkType.sub, color = p.err)
            onlineItems.isEmpty() -> Row(verticalAlignment = Alignment.CenterVertically) {
                if (onlineLoadingTail) {
                    CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("正在加载在线表盘…", style = SkType.sub, color = p.textMid)
                } else {
                    Text("暂无可选表盘", style = SkType.sub, color = p.textLow)
                }
            }
            else -> {
                LazyRow(
                    state = onlineListState,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(
                        items = onlineItems,
                        key = { it.id.ifBlank { "${it.iconUrl}|${it.name}" } },
                    ) { item ->
                        OnlineWatchfaceItem(
                            api = remember { MiWatchfaceApi() },
                            item = item,
                            busy = installingCatalogId == item.id,
                            enabled = connected && !installing && item.hasFile,
                            onInstall = { onInstallCatalog(item) },
                        )
                    }

                    if (onlineLoadingTail || onlineHasMore || onlineTailError.isNotBlank()) {
                        item(key = "online-watchface-load-tail") {
                            Box(
                                modifier = Modifier
                                    .width(96.dp)
                                    .height(112.dp)
                                    .clip(Sk.shape(18.dp))
                                    .background(Sk.surfaceHigh())
                                    .then(
                                        if (onlineTailError.isNotBlank()) {
                                            Modifier.skPressable { onLoadMore() }
                                        } else {
                                            Modifier
                                        },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                when {
                                    onlineLoadingTail -> CircularProgressIndicator(
                                        color = p.accent,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(24.dp),
                                    )
                                    onlineTailError.isNotBlank() -> Text(
                                        "重试",
                                        style = SkType.body,
                                        color = p.accent,
                                    )
                                    else -> Text("…", style = SkType.display, color = p.textLow)
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                val footer = when {
                    onlineLoadingTail -> "正在加载更多表盘…"
                    onlineTailError.isNotBlank() -> onlineTailError
                    onlineHasMore -> "左滑到尾部自动追加更多表盘"
                    else -> "已加载全部 ${onlineItems.size} 个表盘"
                }
                Text(
                    text = footer,
                    style = SkType.sub,
                    color = if (onlineTailError.isNotBlank()) p.err else p.textLow,
                    modifier = if (onlineTailError.isNotBlank()) {
                        Modifier.skPressable { onLoadMore() }
                    } else {
                        Modifier
                    },
                )
            }
        }
    }

    UpdateFrequencyCard(
        currentSeconds = state.updateIntervalSec,
        connected = connected && state.phase == MiBandRuntime.Phase.CONNECTED,
        onApply = { seconds -> MiBandRuntime.setUpdateIntervalSeconds(context, seconds) },
    )

    LaunchedEffect(Unit) {
        if (state.gnss.phase == GnssEphemerisStatus.Phase.IDLE) {
            MiBandRuntime.refreshGnssEphemeris(context.applicationContext, force = false)
        }
    }

    // 缓存命中（未触网）时补算一次可见卫星，避免卡片长期停在「待定位后计算」。
    LaunchedEffect(state.gnss.hasData, state.gnss.visibility) {
        if (state.gnss.hasData && state.gnss.visibility == null) {
            MiBandRuntime.refreshGnssVisibility(context.applicationContext)
        }
    }

    EphemerisCard(
        status = state.gnss,
        onRefresh = { MiBandRuntime.refreshGnssEphemeris(context.applicationContext, force = true) },
    )

    // ---- 设备功能 ----
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        SkSectionLabel(text = "设备功能")
        Spacer(Modifier.height(4.dp))
        BandActionRow(Icons.Outlined.Watch, "查找手环", "让手环震动并发光提醒", connected, onFindWatch)
        BandActionRow(Icons.Outlined.Phone, "查找手机", "从手环端触发手机响铃", connected, onRingPhone)
        BandActionRow(Icons.Outlined.Schedule, "同步时间", "将手机日期、时间与时区写入手环", connected, onSyncClock)
        BandActionRow(Icons.Outlined.Cloud, "同步天气", "把当前位置天气、高低温和日出日落写入手环", connected, onSyncWeather)
        BandActionRow(Icons.Outlined.Mic, "智家助手", "手机录音识别后交给 HA 助手，回复回显到手环", true, onOpenAssistant)
        BandActionRow(Icons.Outlined.Settings, "连接设置", "蓝牙权限、配对地址与认证密钥", true, onOpenConnection)
        Spacer(Modifier.height(6.dp))
        SkButton(text = "停止响铃", onClick = onStopAll, enabled = connected, fillWidth = false, style = SkButtonStyle.Ghost)
    }
}

@Composable
private fun DeviceDetailRows(state: MiBandRuntime.UiState, address: String) {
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
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { (label, value) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = SkType.body, color = p.textMid, modifier = Modifier.weight(1f))
                Text(value, style = SkType.body, color = p.textHi, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun EphemerisCard(
    status: GnssEphemerisStatus,
    onRefresh: () -> Unit,
) {
    val p = LocalPalette.current
    val loading = status.phase == GnssEphemerisStatus.Phase.LOADING
    val rows = buildList {
        add("状态" to status.stateLabel())
        add("数据源" to status.sourceLabel.ifBlank { "—" })
        add("更新于" to if (status.fetchedAtMs > 0L) status.ageLabel else "—")
        add("历书卫星" to if (status.hasData) "${status.healthyCount} / ${status.recordCount} 颗" else "—")
        add("可见卫星" to (status.visibility?.label() ?: if (status.hasData) "待定位后计算" else "—"))
    }
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        SkSectionLabel(text = "定位与星历", count = status.stateLabel())
        Spacer(Modifier.height(6.dp))
        Text(
            "拉取公开 GPS 历书（YUMA）推算可见卫星，用于校验手环运动定位链路与诊断定值快慢。" +
                "手环 8 Pro 的星历无法经公开 BLE 协议注入，运动轨迹定位仍由手机实时提供。",
            style = SkType.sub,
            color = p.textMid,
        )
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            rows.forEach { (label, value) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = SkType.body, color = p.textMid, modifier = Modifier.weight(1f))
                    Text(
                        value,
                        style = SkType.body,
                        color = p.textHi,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (status.message.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                status.message,
                style = SkType.sub,
                color = p.textLow,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(10.dp))
        SkButton(
            text = if (loading) "更新中…" else "立即更新星历",
            onClick = onRefresh,
            enabled = !loading,
            fillWidth = false,
            style = SkButtonStyle.Secondary,
        )
    }
}

@Composable
private fun UpdateFrequencyCard(
    currentSeconds: Int,
    connected: Boolean,
    onApply: (Int) -> Unit,
) {
    val p = LocalPalette.current
    val currentPreset = BandUpdateFrequencyPolicy.isPreset(currentSeconds)
    var showCustom by remember(currentSeconds) { mutableStateOf(!currentPreset) }
    var customText by remember(currentSeconds) {
        mutableStateOf(if (currentPreset) "" else currentSeconds.toString())
    }
    val parsedCustom = BandUpdateFrequencyPolicy.parseCustom(customText)
    val customError = if (customText.isEmpty()) null else BandUpdateFrequencyPolicy.customError(customText)
    var notesExpanded by remember { mutableStateOf(false) }

    SkSurface(modifier = Modifier.fillMaxWidth()) {
        SkSectionLabel(text = "数据更新频率", count = "当前 ${currentSeconds} 秒")
        Spacer(Modifier.height(6.dp))
        Text(
            "控制手环实时数据（步数、心率、卡路里）的刷新与上报节拍；修改后立即生效，无需重启应用或重新连接手环。",
            style = SkType.sub,
            color = p.textMid,
        )
        Spacer(Modifier.height(10.dp))
        // 档位胶囊 3 枚一行等宽，避免横滑时右侧「60秒 / 自定义」被裁掉一半。
        val chips = BandUpdateFrequencyPolicy.PRESETS.map { sec ->
            sec to (if (sec == BandUpdateFrequencyPolicy.DEFAULT_SECONDS) "${sec}秒 · 推荐" else "${sec}秒")
        } + (-1 to "自定义")
        chips.chunked(3).forEachIndexed { rowIdx, row ->
            if (rowIdx > 0) Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (sec, label) ->
                    if (sec < 0) {
                        Chip(
                            text = label,
                            selected = showCustom || !currentPreset,
                            onClick = {
                                showCustom = true
                                if (currentPreset) customText = "" else customText = currentSeconds.toString()
                            },
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        Chip(
                            text = label,
                            selected = !showCustom && currentSeconds == sec,
                            onClick = {
                                showCustom = false
                                customText = ""
                                onApply(sec)
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        if (showCustom || !currentPreset) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlassField(
                    value = customText,
                    onValueChange = { raw -> customText = raw.filter { it.isDigit() }.take(4) },
                    placeholder = "${BandUpdateFrequencyPolicy.MIN_SECONDS}–${BandUpdateFrequencyPolicy.MAX_SECONDS} 秒",
                    keyboardType = KeyboardType.Number,
                    modifier = Modifier.weight(1f),
                )
                SkButton(
                    text = "应用",
                    onClick = {
                        parsedCustom?.let { sec ->
                            onApply(sec)
                            customText = sec.toString()
                            showCustom = sec !in BandUpdateFrequencyPolicy.PRESETS
                        }
                    },
                    enabled = parsedCustom != null,
                    fillWidth = false,
                    style = SkButtonStyle.Secondary,
                )
            }
            customError?.let { msg ->
                Spacer(Modifier.height(4.dp))
                Text(msg, style = SkType.sub, color = p.err)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "当前生效：${currentSeconds} 秒 · ${BandUpdateFrequencyPolicy.powerLabel(currentSeconds)} · ${BandUpdateFrequencyPolicy.realtimeLabel(currentSeconds)}",
            style = SkType.body,
            color = p.textHi,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            BandUpdateFrequencyPolicy.explanation(currentSeconds),
            style = SkType.sub,
            color = p.textMid,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Sk.shape(Sk.radiusInner))
                .skPressable(scaleTo = 0.98f, onClick = { notesExpanded = !notesExpanded })
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (notesExpanded) "收起档位与实现说明" else "查看档位与实现说明",
                style = SkType.sub,
                color = p.info,
                modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.Outlined.KeyboardArrowDown,
                contentDescription = if (notesExpanded) "收起" else "展开",
                tint = p.info,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            if (connected) {
                "手环端：已开启实时数据流（每 30 秒保活）；手机端按 ${currentSeconds} 秒节流接收、落盘与上报"
            } else {
                "手环端：当前未连接，连接成功后自动开启实时数据流并按 ${currentSeconds} 秒节流"
            },
            style = SkType.sub,
            color = if (connected) p.ok else p.textLow,
        )
        if (notesExpanded) {
            Spacer(Modifier.height(8.dp))
            Text(
                "档位参考：1 秒 = 最快接收窗口（手环实际约 1–5 秒/帧）、高功耗；5–10 秒 = 中等功耗、日常推荐；30–60 秒 = 低功耗；自定义 ${BandUpdateFrequencyPolicy.MIN_SECONDS}–${BandUpdateFrequencyPolicy.MAX_SECONDS} 秒 = 更低功耗、延迟相应增加。",
                style = SkType.sub,
                color = p.textLow,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "说明：手环固件实时统计流没有秒级频率字段，无法直接设置 1/5/10/30/60 秒采集周期。应用通过下发实时流开启命令，由手机端按设定档位节流接收、落盘并上报；手环本身推送节奏约 1–5 秒一帧（待机时约 5 秒），1 秒档为手机端最快接收窗口。为降低手环耗电，实时流只在本页可见或运动期间常开；离开本页后改为每 60 秒开窗采样 12 秒（与档位取较大值），避免心率传感器持续工作。",
                style = SkType.sub,
                color = p.textLow,
            )
        }
    }
}

@Composable
private fun BandActionRow(icon: ImageVector, title: String, sub: String, enabled: Boolean, onClick: () -> Unit) {
    SkRow(title = title, sub = sub, icon = icon, showChevron = true, onClick = if (enabled) onClick else null)
}

/* ==================================================================== */
/*  工具页                                                             */
/* ==================================================================== */

@Composable
private fun ToolsSection(
    state: MiBandRuntime.UiState,
    logsExpanded: Boolean,
    onToggleLogs: () -> Unit,
    onClearLogs: () -> Unit,
    onSyncNow: () -> Unit,
    onSyncClock: () -> Unit,
    onOpenConnection: () -> Unit,
) {
    val p = LocalPalette.current

    SkSurface(modifier = Modifier.fillMaxWidth()) {
        SkSectionLabel(text = "数据同步")
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            SkIconBadge(icon = Icons.Outlined.Refresh, tone = p.ok, size = Sk.badge)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("同步活动数据", style = SkType.rowTitle, color = p.textHi)
                Text("拉取最新步数、心率、睡眠数据", style = SkType.sub, color = p.textMid)
            }
            SkButton(
                text = if (state.phase == MiBandRuntime.Phase.SYNCING) "同步中…" else "同步",
                onClick = onSyncNow,
                enabled = state.phase != MiBandRuntime.Phase.SYNCING,
                fillWidth = false,
                style = SkButtonStyle.Secondary,
            )
        }
    }

    SkSurface(modifier = Modifier.fillMaxWidth()) {
        SkSectionLabel(text = "时钟同步")
        Spacer(Modifier.height(4.dp))
        BandActionRow(Icons.Outlined.Schedule, "同步时间到手表", "写入当前日期、时间与时区", true, onSyncClock)
    }

    SkSurface(modifier = Modifier.fillMaxWidth()) {
        SkSectionLabel(text = "连接设置")
        Spacer(Modifier.height(4.dp))
        BandActionRow(Icons.Outlined.Settings, "蓝牙与密钥", "蓝牙权限、配对地址与认证密钥", true, onOpenConnection)
    }

    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SkSectionLabel(text = "调试日志", count = "${state.logs.size}", modifier = Modifier.weight(1f))
            Text(
                if (logsExpanded) "收起" else "展开",
                style = SkType.sub,
                color = p.accentInk,
                modifier = Modifier.clip(Sk.shape(12.dp)).skPressable(scaleTo = 0.94f, onClick = onToggleLogs),
            )
        }
        if (logsExpanded) {
            Spacer(Modifier.height(8.dp))
            if (state.logs.isEmpty()) {
                Text("暂无日志", style = SkType.sub, color = p.textMid)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    state.logs.takeLast(30).forEach { line -> Text(line, style = SkType.sub, color = p.textMid) }
                }
            }
            Spacer(Modifier.height(8.dp))
            SkButton(text = "清空日志", onClick = onClearLogs, style = SkButtonStyle.Ghost, fillWidth = false)
        }
    }
}

/* ==================================================================== */
/*  表盘组件                                                           */
/* ==================================================================== */

@Composable
private fun WatchfaceThumb(
    watchface: BandWatchface,
    connected: Boolean,
    controlsEnabled: Boolean,
    deleting: Boolean,
    onApply: (String) -> Unit,
    onDelete: () -> Unit,
) {
    val p = LocalPalette.current
    val canDelete = connected && watchface.canDelete && !watchface.active
    Column(
        modifier = Modifier
            .width(96.dp)
            .clip(Sk.shape(18.dp))
            .skPressable(enabled = controlsEnabled && connected && !watchface.active) { onApply(watchface.id) },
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
        Text(watchface.name.ifBlank { watchface.id.ifBlank { "未命名表盘" } }, style = SkType.sub, color = p.textHi, maxLines = 1)
        Text(
            if (watchface.active) "当前" else "点击应用",
            style = SkType.sub,
            color = if (watchface.active) p.accent else p.textLow,
            maxLines = 1,
        )
        if (canDelete) {
            Text(
                if (deleting) "删除中…" else "删除",
                style = SkType.sub,
                color = if (deleting) p.textMid else if (controlsEnabled) p.err else p.textLow,
                maxLines = 1,
                modifier = Modifier
                    .clip(Sk.shape(8.dp))
                    .skPressable(enabled = controlsEnabled && !deleting) { onDelete() }
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun OnlineWatchfaceItem(api: MiWatchfaceApi, item: WatchfaceCatalogItem, busy: Boolean, enabled: Boolean, onInstall: () -> Unit) {
    val p = LocalPalette.current
    Column(
        modifier = Modifier
            .width(108.dp)
            .clip(Sk.shape(18.dp))
            .background(Sk.surfaceHigh())
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        OnlineWatchfaceThumb(api, item)
        Spacer(Modifier.height(8.dp))
        Text(item.name.ifBlank { "未命名表盘" }, style = SkType.sub, color = p.textHi, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("${formatWatchfaceSize(item.installSize)} · ${item.installFormat}", style = SkType.sub, color = p.textLow, maxLines = 1)
        Spacer(Modifier.height(6.dp))
        SkButton(
            text = if (busy) "安装中" else "安装",
            onClick = onInstall,
            enabled = enabled && !busy,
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
            Image(bitmap = image, contentDescription = item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(Icons.Outlined.Watch, contentDescription = null, tint = p.textMid, modifier = Modifier.size(34.dp))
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

/* ==================================================================== */
/*  图表 Canvas                                                        */
/* ==================================================================== */

/**
 * 手环各数据卡片的统一空态：图标徽章 + 标题 + 一句说明。
 * 数据为空时直接这样展示，不用占位彩条、零值或模拟曲线冒充「已有数据」。
 */
@Composable
private fun BandEmptyState(icon: ImageVector, title: String, hint: String) {
    val p = LocalPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SkIconBadge(icon = icon, tone = p.textMid, size = Sk.badge)
        Column(Modifier.weight(1f)) {
            Text(title, style = SkType.rowTitle, color = p.textHi)
            Spacer(Modifier.height(2.dp))
            Text(hint, style = SkType.sub, color = p.textMid)
        }
    }
}

/**
 * 全天心率曲线：samples 为 (当天 0 点起的秒数, bpm)，按真实时间落在 00:00–24:00 的横轴上，
 * 纵轴固定 40–140 bpm 并夹紧，样本越少越稀疏、不补点不做波形平滑造假。
 */
@Composable
private fun DayHrCurve(
    samples: List<Pair<Long, Int>>,
    stroke: Color,
    fill: Color,
    modifier: Modifier,
) {
    Canvas(modifier) {
        if (samples.isEmpty()) return@Canvas
        val w = size.width
        val h = size.height
        val pad = 10f
        val usableW = w - pad * 2f
        val usableH = h - pad * 2f
        val loBpm = 40f
        val hiBpm = 140f
        val daySec = 24f * 3600f
        val pts = samples.map { (secOfDay, bpm) ->
            Offset(
                x = pad + usableW * (secOfDay.toFloat() / daySec).coerceIn(0f, 1f),
                y = pad + usableH * (1f - ((bpm.toFloat() - loBpm) / (hiBpm - loBpm)).coerceIn(0f, 1f)),
            )
        }
        if (pts.size == 1) {
            drawCircle(color = stroke, radius = 8f, center = pts.first())
            return@Canvas
        }
        val line = Path().apply {
            moveTo(pts.first().x, pts.first().y)
            pts.drop(1).forEach { lineTo(it.x, it.y) }
        }
        drawPath(line, style = Stroke(width = 5f, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round), color = stroke.copy(alpha = 0.85f))
        val area = Path().apply {
            moveTo(pts.first().x, h - pad)
            pts.forEach { lineTo(it.x, it.y) }
            lineTo(pts.last().x, h - pad)
            close()
        }
        drawPath(area, color = fill.copy(alpha = 0.14f))
        pts.forEach { drawCircle(color = stroke, radius = 5f, center = it) }
    }
}

/** 近期心率折线（多点） */
@Composable
private fun HeartRatePolyline(values: List<Float>, stroke: Color, fill: Color, modifier: Modifier) {
    Canvas(modifier) {
        if (values.isEmpty()) return@Canvas
        val w = size.width
        val h = size.height
        val pad = 12f
        val usableW = w - pad * 2f
        val usableH = h - pad * 2f
        val n = values.size
        val pts = values.mapIndexed { i, v ->
            Offset(
                x = pad + usableW * (if (n == 1) 0.5f else i.toFloat() / (n - 1)),
                y = pad + usableH * (1f - v),
            )
        }
        val line = Path().apply {
            moveTo(pts.first().x, pts.first().y)
            pts.drop(1).forEach { lineTo(it.x, it.y) }
        }
        drawPath(line, style = Stroke(width = 5f, cap = StrokeCap.Round), color = stroke)
        val area = Path().apply {
            moveTo(pts.first().x, h - pad)
            pts.forEach { lineTo(it.x, it.y) }
            lineTo(pts.last().x, h - pad)
            close()
        }
        drawPath(area, color = fill.copy(alpha = 0.15f))
        pts.forEach { drawCircle(color = stroke, radius = 6f, center = it) }
    }
}

/** 按真实睡眠分段绘制时间轴，每段宽度与持续时长成比例。 */
@Composable
private fun SleepStageTimeline(segments: List<SleepSegment>) {
    val p = LocalPalette.current
    val ordered = remember(segments) { segments.sortedBy { it.startEpochSec } }
    val startSec = ordered.first().startEpochSec
    val endSec = ordered.last().endEpochSec
    Row(
        modifier = Modifier.fillMaxWidth().height(32.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        ordered.forEach { seg ->
            Box(
                Modifier
                    .weight(seg.durationMinutes.toFloat().coerceAtLeast(0.1f))
                    .fillMaxHeight()
                    .background(sleepStageColor(seg.stage, p), Sk.shape(4.dp)),
            )
        }
    }
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatSleepHm(startSec), style = SkType.sub, color = p.textLow)
        Text(formatSleepHm((startSec + endSec) / 2), style = SkType.sub, color = p.textLow)
        Text(formatSleepHm(endSec), style = SkType.sub, color = p.textLow)
    }
}

/** 展开后的睡眠时段明细：阶段、起止时间节点与持续时长。 */
@Composable
private fun SleepSegmentList(segments: List<SleepSegment>) {
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        segments.forEach { seg ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .background(sleepStageColor(seg.stage, p), CircleShape),
                )
                Text(
                    sleepStageLabel(seg.stage),
                    style = SkType.sub,
                    color = p.textMid,
                    modifier = Modifier.width(42.dp),
                )
                Text(
                    formatSleepSegmentRange(seg.startEpochSec, seg.endEpochSec),
                    style = SkType.sub,
                    color = p.textHi,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "${fmt1(seg.durationMinutes)} 分",
                    style = SkType.sub,
                    color = p.textLow,
                )
            }
        }
    }
}

private fun sleepStageLabel(stage: SleepStageId): String = when (stage) {
    SleepStageId.DEEP -> "深睡"
    SleepStageId.LIGHT -> "浅睡"
    SleepStageId.REM -> "REM"
    SleepStageId.WAKE -> "清醒"
}

private fun sleepStageColor(stage: SleepStageId, p: Palette): Color = when (stage) {
    SleepStageId.DEEP -> p.info.copy(alpha = 0.85f)
    SleepStageId.LIGHT -> p.info.copy(alpha = 0.38f)
    SleepStageId.REM -> p.warn.copy(alpha = 0.7f)
    SleepStageId.WAKE -> p.err.copy(alpha = 0.6f)
}

private fun formatSleepHm(epochSec: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(epochSec * 1000L))

private fun formatSleepSegmentRange(startSec: Long, endSec: Long): String {
    val start = formatSleepHm(startSec)
    val end = formatSleepHm(endSec)
    val dayFormat = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
    val sameDay = dayFormat.format(Date(startSec * 1000L)) == dayFormat.format(Date(endSec * 1000L))
    return if (sameDay) "$start – $end" else "$start – 次日 $end"
}

/** 睡眠分期柱状（无分段报告时的聚合兜底） */
@Composable
private fun SleepPhaseBars(
    deep: Int, light: Int, rem: Int, awake: Int,
    deepColor: Color, lightColor: Color, remColor: Color, awakeColor: Color,
) {
    val total = (deep + light + rem + awake).coerceAtLeast(1)
    data class Seg(val ratio: Float, val color: Color)
    val segs = buildList {
        repeat(3) { add(Seg(deep / total.toFloat(), deepColor)) }
        repeat(4) { add(Seg(light / total.toFloat(), lightColor)) }
        repeat(2) { add(Seg(rem / total.toFloat(), remColor)) }
        repeat(1) { add(Seg(awake / total.toFloat(), awakeColor)) }
        repeat(2) { add(Seg(deep / total.toFloat(), deepColor)) }
    }
    Row(
        Modifier.fillMaxWidth().height(40.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        segs.forEach { seg ->
            Box(
                Modifier
                    .weight(1f)
                    .height((40.dp * seg.ratio).coerceAtLeast(4.dp))
                    .background(seg.color, Sk.shape(6.dp)),
            )
        }
    }
}

/* ==================================================================== */
/*  工具函数                                                           */
/* ==================================================================== */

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
