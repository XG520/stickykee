package cn.stickykee.nativeapp.ui.mining

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.api.MarketApi
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.components.SegmentedControl
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkChip
import cn.stickykee.nativeapp.ui.design.SkMeasure
import cn.stickykee.nativeapp.ui.design.SkSearchField
import cn.stickykee.nativeapp.ui.design.SkSectionLabel
import cn.stickykee.nativeapp.ui.design.SkStat
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.design.skGlow
import cn.stickykee.nativeapp.ui.launcher.SENSOR_NUMERIC_DOMAINS
import cn.stickykee.nativeapp.ui.launcher.displayName
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import java.util.Locale
import kotlin.math.abs

private const val SIM_SENSOR_ID = "__sim__"

private val RANGE_LABELS = listOf("24小时", "7天", "30天")
private val RANGE_SEC = listOf(24L * 3600, 7L * 86400, 30L * 86400)
private val KLINE_LABELS = listOf("30日", "60日", "90日")
private val KLINE_COUNTS = listOf(30, 60, 90)

/**
 * 预热实盘看盘首屏：HA 积存金快照（实体 + 历史 + 国际金报价 + AI 状态）先算好放进会话，
 * 切到该分区时直接是完整画面，而不是先看一段「正在读取…」。
 * 只写展示态，不碰选中项/告警条等交互态；页面挂载后 3 秒轮询会立刻用最新值覆盖。
 */
private suspend fun warmHaGoldWatch(
    context: android.content.Context,
    entityApi: EntityApi,
    marketApi: MarketApi,
    entities: Map<String, DisplayEntity>,
) {
    if (MiningSession.haSnap.value != null) return
    val interval = DataMiningPrefs.marketWatchInterval(context)
    val entity = entities[HA_GOLD_ENTITY_ID]
        ?: runCatching { entityApi.getEntity(HA_GOLD_ENTITY_ID) }.getOrNull()
        ?: return
    val now = System.currentTimeMillis()
    val points = runCatching {
        DataMiningEngine.loadHistory(entityApi, HA_GOLD_ENTITY_ID, haHistoryRangeSec(interval), now)
    }.getOrNull().orEmpty()
    val xau = runCatching { marketApi.price("XAUUSDT") }.getOrNull()
    val ai = runCatching { marketApi.aiStatus(HA_GOLD_SYMBOL, interval) }.getOrNull()
    val snap = buildHaGoldSnapshot(
        entity = entity,
        points = points,
        interval = interval,
        xauQuote = xau,
        entities = entities,
        holdingsGrams = DataMiningPrefs.haGoldHoldingsGrams(context),
        costPrice = DataMiningPrefs.haGoldCostPrice(context),
        ai = ai,
        nowMs = now,
    ) ?: return
    // 页面可能已经抢先写入，别用过期的预热结果覆盖它
    if (MiningSession.haSnap.value != null) return
    MiningSession.haSnap.value = snap
    MiningSession.marketState.value = snap.market
    MiningSession.marketUpdatedAt.value = now
    MiningSession.loading.value = false
    warmQuantSnapshot(marketApi)
}

/**
 * 预热量化结论：直接取服务端定时分析快照（不触发上游抓取），
 * 让看盘页的分析/概览一挂载就有结论，而不是先转圈再算。
 */
private suspend fun warmQuantSnapshot(marketApi: MarketApi) {
    if (MiningSession.quantRes.value != null) return
    val got = runCatching { marketApi.quantSnapshot() }.getOrNull() ?: return
    val res = got.result ?: return
    if (res.decision.action.isBlank()) return
    if (MiningSession.quantRes.value != null) return
    MiningSession.quantRes.value = res
    MiningSession.quantAsOfMs.value = got.asOfMs
}

/** 预热京东金融账户与首页交易流水，让入口卡的持仓/交易摘要也直接有数（幂等写入）。 */
private suspend fun warmJdFinance(marketApi: MarketApi) {
    if (MiningSession.jdAcc.value == null) {
        runCatching { marketApi.jdAccount() }.getOrNull()?.let { acc ->
            if (MiningSession.jdAcc.value == null) {
                MiningSession.jdAcc.value = acc
                MiningSession.jdAccShownAt.value = System.currentTimeMillis()
            }
        }
    }
    if (MiningSession.jdTradeItems.value.isEmpty()) {
        runCatching { marketApi.jdTrades(side = "", page = 1, size = 50) }.getOrNull()?.let { res ->
            if (MiningSession.jdTradeItems.value.isEmpty()) {
                MiningSession.jdTradeItems.value = res.trades
                MiningSession.jdTradePage.value = res.page
                MiningSession.jdTradeHasMore.value = res.hasMore
                MiningSession.jdTradeSide.value = ""
            }
        }
    }
}

/**
 * 预热趋势分析分区的三个区间：串行并留小间隔，避免一口气打满 HA。
 * 已有缓存（含上次进程内预热的结果）直接跳过。
 */
private suspend fun warmSensorCharts(
    entityApi: EntityApi,
    entities: Map<String, DisplayEntity>,
    sourceId: String,
) {
    val bound = entities[sourceId.takeIf { it.isNotBlank() && it != SIM_SENSOR_ID }.orEmpty()]
    // 选的是真实传感器但实体列表还没下发：不预热、不写缓存，
    // 否则会把模拟序列写进真实传感器的缓存键，之后一直显示「模拟数据」
    if (bound == null && sourceId.isNotBlank() && sourceId != SIM_SENSOR_ID) return
    val unit = bound?.unit.orEmpty().ifBlank {
        if (bound == null) simUnitFor(sourceId) else ""
    }
    for (idx in RANGE_SEC.indices) {
        val key = sensorChartKey(sourceId, idx)
        if (MiningSession.sensorCharts[key] != null) continue
        MiningSession.sensorCharts[key] = buildSensorChart(entityApi, bound, sourceId, idx, unit)
        delay(120)
    }
}

/**
 * 预热行情 K 线分区的三个区间：只拉一次 200 天历史，聚合后写三个 key，
 * 所以切「30日 / 60日 / 90日」也是直出。
 */
private suspend fun warmKlineCharts(
    entityApi: EntityApi,
    entities: Map<String, DisplayEntity>,
    assetId: String,
    sourceEntityId: String,
) {
    val asset = MARKET_ASSETS.firstOrNull { it.id == assetId } ?: return
    val source = entities[sourceEntityId.takeIf { it.isNotBlank() }]
    if (source == null) {
        for (idx in KLINE_COUNTS.indices) {
            val key = klineChartKey(assetId, sourceEntityId, idx)
            if (MiningSession.klineCharts[key] == null) {
                MiningSession.klineCharts[key] = buildKlineChart(entityApi, asset, null, idx)
            }
        }
        return
    }
    val pending = KLINE_COUNTS.indices.filter { MiningSession.klineCharts[klineChartKey(assetId, sourceEntityId, it)] == null }
    if (pending.isEmpty()) return
    val pts = runCatching {
        DataMiningEngine.loadHistory(entityApi, source.entityId, 200L * 86400L)
    }.getOrNull().orEmpty()
    val merged = DataMiningEngine.mergeCurrentState(pts, source.state, source.lastUpdated)
    val now = System.currentTimeMillis()
    for (idx in pending) {
        MiningSession.klineCharts[klineChartKey(assetId, sourceEntityId, idx)] = klineCacheFrom(merged, idx, now)
    }
}

internal enum class SensorChartMode(val label: String) {
    AUTO("智能"), LINE("折线"), AREA("面积"), BAR("柱状"), HISTOGRAM("分布")
}

private enum class MarketChartMode(val label: String) {
    AUTO("智能"), CANDLE("K线"), LINE("折线"), AREA("面积"), VOLUME("量能")
}

internal val SENSOR_CHART_MODES = listOf(
    SensorChartMode.AUTO, SensorChartMode.LINE, SensorChartMode.AREA,
    SensorChartMode.BAR, SensorChartMode.HISTOGRAM,
)
private val MARKET_CHART_MODES = listOf(
    MarketChartMode.AUTO, MarketChartMode.CANDLE, MarketChartMode.LINE,
    MarketChartMode.AREA, MarketChartMode.VOLUME,
)

internal fun SensorChartKind.label(): String = when (this) {
    SensorChartKind.LINE -> "折线图"
    SensorChartKind.AREA -> "面积图"
    SensorChartKind.BAR -> "柱状图"
    SensorChartKind.HISTOGRAM -> "分布图"
}

private fun MarketChartKind.label(): String = when (this) {
    MarketChartKind.CANDLE -> "K线图"
    MarketChartKind.LINE -> "收盘折线"
    MarketChartKind.AREA -> "趋势面积"
    MarketChartKind.VOLUME -> "成交量柱状"
}

private fun formatVolume(v: Double): String = when {
    v >= 1e8 -> String.format(Locale.ROOT, "%.2f亿", v / 1e8)
    v >= 1e4 -> String.format(Locale.ROOT, "%.1f万", v / 1e4)
    else -> String.format(Locale.ROOT, "%.0f", v)
}

private fun simUnitFor(sourceId: String): String = when {
    sourceId.contains("temp") -> "°C"
    sourceId.contains("humid") -> "%"
    sourceId.contains("power") -> "W"
    sourceId.contains("co2") -> "ppm"
    sourceId.contains("pm") -> "μg/m³"
    else -> ""
}

/**
 * 数据分析工作台：
 *  - 传感器趋势：HA 数值实体历史折线 + 当前状态 + 区间统计 + 规则洞察；仅未绑定实体时用模拟序列演示；
 *  - 行情 K 线：内置上证指数/沪深300/黄金/基金四类资产，支持把任意数值传感器配置为数据源，
 *    未配置则使用确定性模拟 K 线；已绑定实体即使历史稀疏也不回退模拟行情。
 */
@Composable
fun DataMiningScreen(
    entities: Map<String, DisplayEntity>,
    entityApi: EntityApi,
    marketApi: MarketApi,
    /** 实盘看盘的分区详情页（分析/交易/持仓）由外层导航栈打开。 */
    onOpenWatchPane: (WatchPane) -> Unit = {},
) {
    val p = LocalPalette.current
    val t = SkType
    val context = LocalContext.current
    var tab by MiningSession.tab
    val numericEntities = remember(entities) {
        entities.values
            .filter { it.domain in SENSOR_NUMERIC_DOMAINS && it.state.toDoubleOrNull() != null }
            .sortedBy { displayName(it) }
    }

    var sensorPickerOpen by remember { mutableStateOf(false) }
    var marketPickerOpen by remember { mutableStateOf(false) }
    var sensorSource by remember { mutableStateOf(DataMiningPrefs.sensorSource(context)) }
    // 有真实数值传感器时，趋势分析不该默认停在「模拟演示」：偏好为空或指向已不存在的实体时，
    // 自动绑定第一个真实传感器并回写偏好；只有用户明确选过模拟演示才保留。
    LaunchedEffect(numericEntities, sensorSource) {
        if (sensorSource != SIM_SENSOR_ID &&
            numericEntities.isNotEmpty() &&
            numericEntities.none { it.entityId == sensorSource }
        ) {
            val pick = numericEntities.first().entityId
            sensorSource = pick
            DataMiningPrefs.setSensorSource(context, pick)
        }
    }
    var assetId by remember { mutableStateOf(MiningSession.klineAssetId.value.ifBlank { MARKET_ASSETS.first().id }) }
    var marketSource by remember(assetId) { mutableStateOf(DataMiningPrefs.marketSource(context, assetId)) }
    // 看盘页数据每 3 秒刷新，滚动状态提升到页面级，用于锚点补偿与防抖；
    // 起始位置取自会话缓存，从二级页返回 / 重进页面时不跳回顶部。
    val pageScrollState = rememberScrollState(initial = MiningSession.watchScroll.value)
    LaunchedEffect(pageScrollState) {
        snapshotFlow { pageScrollState.value }.collect { MiningSession.watchScroll.value = it }
    }

    // 首屏预热：进入数据分析就把其他分区的图表数据拉进内存（延迟 250ms，避开首帧绘制）。
    // 之后切到「趋势分析 / 行情K线」直接出图，而不是点进去才开始转圈；命中已有缓存则整段跳过。
    LaunchedEffect(Unit) {
        delay(250)
        launch { warmSensorCharts(entityApi, entities, sensorSource) }
        launch { warmKlineCharts(entityApi, entities, assetId, marketSource) }
        // 已经停在该分区时由页面自身拉取，不重复请求
        if (MiningSession.tab.value != 3) {
            launch { warmHaGoldWatch(context, entityApi, marketApi, entities) }
            launch { warmJdFinance(marketApi) }
        }
    }

    // 底栏与手环页（MiBandManageScreen）同一套写法：内容区 weight(1f) 独立滚动，
    // 分段切换作为同级节点贴底，透明底 + 无分隔线，既不遮挡内容也不需要测高。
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
                .verticalScroll(pageScrollState)
                .padding(horizontal = Sk.pageH)
                .padding(top = 4.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (tab) {
                0 -> DynamicSensorDashboard(
                    numericEntities = numericEntities,
                    onOpenEntity = { entityId ->
                        sensorSource = entityId
                        DataMiningPrefs.setSensorSource(context, entityId)
                        tab = 1
                    },
                )
                1 -> SensorAnalysisSection(
                    entities = entities,
                    numericEntities = numericEntities,
                    entityApi = entityApi,
                    sourceId = sensorSource,
                    onChangeSource = { sensorPickerOpen = true },
                )
                2 -> {
                    val asset = MARKET_ASSETS.firstOrNull { it.id == assetId } ?: MARKET_ASSETS.first()
                    MarketKlineSection(
                        asset = asset,
                        entities = entities,
                        entityApi = entityApi,
                        sourceEntityId = marketSource,
                        onChangeSource = { marketPickerOpen = true },
                        onSelectAsset = {
                            assetId = it
                            MiningSession.klineAssetId.value = it
                        },
                    )
                }
                else -> MarketWatchSection(
                    marketApi = marketApi,
                    entityApi = entityApi,
                    entities = entities,
                    scrollState = pageScrollState,
                    pane = WatchPane.Overview,
                    onOpenPane = onOpenWatchPane,
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = Sk.pageH)
                .padding(top = 8.dp, bottom = 10.dp),
        ) {
            SegmentedControl(
                options = listOf("实时数据", "趋势分析", "行情K线", "实盘看盘"),
                selectedIndex = tab,
                onSelect = { tab = it },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    if (sensorPickerOpen) {
        SourcePickerSheet(
            title = "选择传感器数据源",
            entities = numericEntities,
            selectedEntityId = sensorSource.takeIf { it != SIM_SENSOR_ID }.orEmpty(),
            simLabel = "模拟演示 · 室内温度",
            simSub = "无实体时展示完整折线与洞察",
            onPick = { picked ->
                sensorSource = picked
                DataMiningPrefs.setSensorSource(context, picked)
                sensorPickerOpen = false
            },
            onDismiss = { sensorPickerOpen = false },
        )
    }
    if (marketPickerOpen) {
        SourcePickerSheet(
            title = "配置 K 线数据源",
            entities = numericEntities,
            selectedEntityId = marketSource,
            simLabel = "模拟行情（演示）",
            simSub = "内置确定性行情序列，不构成投资建议",
            onPick = { picked ->
                marketSource = picked
                DataMiningPrefs.setMarketSource(context, assetId, picked)
                marketPickerOpen = false
            },
            onDismiss = { marketPickerOpen = false },
        )
    }
}


// ---------------------------------------------------------------------------
// 传感器分析
// ---------------------------------------------------------------------------

/**
 * 拉取并组装一条传感器折线（纯数据、不含展示态），趋势分析分区与首屏预热共用同一实现。
 * 未绑定实体时用确定性模拟序列，保证演示态也能直出。
 */
private suspend fun buildSensorChart(
    entityApi: EntityApi,
    bound: DisplayEntity?,
    sourceId: String,
    rangeIdx: Int,
    unit: String,
): SensorChartCache {
    val now = System.currentTimeMillis()
    if (bound == null) {
        return SensorChartCache(
            raw = DataMiningEngine.simulatedSensorSeries("demo_temp", RANGE_SEC[rangeIdx], unit = unit),
            simulated = true,
            note = null,
            at = now,
        )
    }
    val real = runCatching {
        DataMiningEngine.loadHistory(entityApi, bound.entityId, RANGE_SEC[rangeIdx])
    }.getOrNull().orEmpty()
    val present = DataMiningEngine.mergeCurrentState(real, bound.state, bound.lastUpdated)
    return SensorChartCache(
        raw = real,
        simulated = false,
        note = if (present.size < 2) "历史样本较少，展示当前/已有数值" else null,
        at = now,
    )
}

@Composable
private fun SensorAnalysisSection(
    entities: Map<String, DisplayEntity>,
    numericEntities: List<DisplayEntity>,
    entityApi: EntityApi,
    sourceId: String,
    onChangeSource: () -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    val boundEntity = entities[sourceId.takeIf { it.isNotBlank() && it != SIM_SENSOR_ID }.orEmpty()]
    val unit = boundEntity?.unit.orEmpty().ifBlank {
        if (boundEntity == null) simUnitFor(sourceId) else ""
    }
    val sourceTitle = boundEntity?.let { "HA · ${displayName(it)}" } ?: "模拟演示 · 室内温度"
    var rangeIdx by MiningSession.sensorRangeIdx
    val chartKey = sensorChartKey(sourceId, rangeIdx)
    val realSourcePending = sourceId.isNotBlank() && sourceId != SIM_SENSOR_ID
    val isSimSource = sourceId.isBlank() || sourceId == SIM_SENSOR_ID
    // 真实传感器已生效时，忽略此前可能被写进来的模拟缓存
    val cachedChart = MiningSession.sensorCharts[chartKey]?.takeIf { c -> !(c.simulated && realSourcePending && boundEntity != null) }
    // 命中缓存时首帧直接出图：缓存的 raw 只含历史，这里再并入实体当前读数，最后一点仍是实时值。
    var points by remember(chartKey) {
        mutableStateOf(
            cachedChart?.let { c ->
                if (c.simulated || boundEntity == null) c.raw
                else DataMiningEngine.mergeCurrentState(c.raw, boundEntity.state, boundEntity.lastUpdated)
            }.orEmpty(),
        )
    }
    var simulated by remember(chartKey) { mutableStateOf(cachedChart?.simulated ?: isSimSource) }
    var loading by remember(chartKey) { mutableStateOf(cachedChart == null) }
    var note by remember(chartKey) { mutableStateOf(cachedChart?.note) }
    var selected by remember(chartKey) { mutableStateOf<Int?>(null) }
    var chartMode by remember(sourceId) { mutableStateOf(SensorChartMode.AUTO) }

    LaunchedEffect(chartKey, boundEntity?.state, boundEntity?.lastUpdated, entityApi) {
        if (boundEntity == null && realSourcePending) {
            // 真实传感器实体还没下发到本地：先保持转圈，实体到达后本效果会被取消并重启；
            // 兜底 4 秒仍找不到实体才退回模拟序列，避免永久转圈或把模拟数据写进真实缓存键。
            loading = true
            delay(4000)
            val fallback = buildSensorChart(entityApi, null, sourceId, rangeIdx, unit)
            points = fallback.raw
            simulated = true
            note = "未找到该传感器，暂用模拟序列"
            loading = false
            return@LaunchedEffect
        }
        val fresh = MiningSession.sensorCharts[chartKey]?.takeIf { c ->
            !(c.simulated && realSourcePending && boundEntity != null)
        }
        if (fresh != null && System.currentTimeMillis() - fresh.at < CHART_CACHE_TTL_MS) {
            // 缓存仍新鲜：不请求 HA 历史，只把当前读数并入曲线
            points = if (fresh.simulated || boundEntity == null) fresh.raw
            else DataMiningEngine.mergeCurrentState(fresh.raw, boundEntity.state, boundEntity.lastUpdated)
            simulated = fresh.simulated
            note = fresh.note
            loading = false
            return@LaunchedEffect
        }
        if (fresh == null) {
            // 只有冷启动（无任何缓存）才显示转圈，后续静默刷新
            loading = true
            selected = null
        }
        val entry = buildSensorChart(entityApi, boundEntity, sourceId, rangeIdx, unit)
        points = if (entry.simulated || boundEntity == null) entry.raw
        else DataMiningEngine.mergeCurrentState(entry.raw, boundEntity.state, boundEntity.lastUpdated)
        simulated = entry.simulated
        note = entry.note
        loading = false
    }

    val insight = remember(points, unit) { DataMiningEngine.analyzeSensor(points, unit) }
    val decimals = if (unit == "°C" || unit == "%" || unit.isEmpty()) 1 else 2
    val selPoint = selected?.takeIf { it in points.indices }?.let { points[it] }
    val lineColor = if (insight != null && insight.change < 0) p.err else p.accent
    val advice = remember(points) { DataMiningEngine.recommendSensorChart(points) }
    val activeKind = when (chartMode) {
        SensorChartMode.AUTO -> advice.kind
        SensorChartMode.LINE -> SensorChartKind.LINE
        SensorChartMode.AREA -> SensorChartKind.AREA
        SensorChartMode.BAR -> SensorChartKind.BAR
        SensorChartMode.HISTOGRAM -> SensorChartKind.HISTOGRAM
    }
    val barPoints = remember(points) { DataMiningEngine.bucketAverage(points, 12) }
    val histBins = remember(points) { DataMiningEngine.histogramBins(points, 10) }
    val distSummary = remember(points, histBins, unit) {
        DataMiningEngine.describeDistribution(points, histBins, unit)
    }

    // 数据源
    SkSurface(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp), onClick = onChangeSource) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text("数据源", style = t.label, color = p.textLow)
                Spacer(Modifier.height(3.dp))
                Text(sourceTitle, style = t.body.copy(fontWeight = FontWeight.SemiBold), color = p.textHi, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                "切换",
                style = t.label.copy(fontWeight = FontWeight.SemiBold),
                color = p.accentInk,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(p.accent.copy(alpha = 0.14f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }

    // 指标头图
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (simulated) "模拟数据" else "HA 历史",
                        style = t.label.copy(fontWeight = FontWeight.SemiBold),
                        color = if (simulated) p.warn else p.accentInk,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background((if (simulated) p.warn else p.accent).copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                    if (note != null) {
                        Text(note!!, style = t.label, color = p.textLow, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        points.lastOrNull()?.let { DataMiningEngine.formatNum(it.v, decimals) } ?: "—",
                        style = t.number.copy(fontSize = t.number.fontSize * 1.25f),
                        color = p.textHi, maxLines = 1,
                    )
                    if (unit.isNotBlank()) {
                        Text(unit, style = t.sub, color = p.textMid, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
                    }
                }
            }
            if (insight != null) {
                val up = insight.change >= 0
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        DataMiningEngine.signedPct(insight.changePct),
                        style = t.body.copy(fontWeight = FontWeight.SemiBold),
                        color = if (up) p.err else p.ok,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background((if (up) p.err else p.ok).copy(alpha = 0.13f))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(insight.trend, style = t.label, color = p.textMid)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        SegmentedControl(
            options = RANGE_LABELS,
            selectedIndex = rangeIdx,
            onSelect = { rangeIdx = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Sk.shape())
                .background(Sk.surfaceHigh())
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SENSOR_CHART_MODES.forEach { mode ->
                    CompactChartChip(
                        text = mode.label,
                        selected = chartMode == mode,
                        onClick = {
                            chartMode = mode
                            selected = null
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (chartMode == SensorChartMode.AUTO) {
                    "智能推荐：${activeKind.label()} · ${advice.reason}"
                } else {
                    "手动选择：${activeKind.label()} · 智能建议 ${advice.kind.label()}"
                },
                style = t.label,
                color = if (chartMode == SensorChartMode.AUTO) p.accentInk else p.textMid,
                maxLines = 2,
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val readout = when (activeKind) {
                    SensorChartKind.HISTOGRAM -> selected?.takeIf { it in histBins.indices }?.let { idx ->
                        val b = histBins[idx]
                        "${DataMiningEngine.formatNum(b.start, decimals)}–${DataMiningEngine.formatNum(b.end, decimals)}$unit · ${b.count} 个采样点"
                    } ?: "点击柱体查看数值分布"
                    SensorChartKind.BAR -> selected?.takeIf { it in barPoints.indices }?.let { idx ->
                        val pattern = if (rangeIdx == 0) "HH:mm" else "MM-dd"
                        "${DataMiningEngine.formatTime(barPoints[idx].t, pattern)} · 均值 ${DataMiningEngine.formatNum(barPoints[idx].v, decimals)}"
                    } ?: "点击柱体看时段均值"
                    else -> selPoint?.let {
                        "${DataMiningEngine.formatTime(it.t)} · ${DataMiningEngine.formatNum(it.v, decimals)}$unit"
                    } ?: "点击曲线查看历史点"
                }
                val selectedHit = when (activeKind) {
                    SensorChartKind.HISTOGRAM -> selected?.let { it in histBins.indices } == true
                    SensorChartKind.BAR -> selected?.let { it in barPoints.indices } == true
                    else -> selPoint != null
                }
                Text(
                    readout,
                    style = t.label.copy(color = if (selectedHit) p.textHi else p.textLow),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (points.size >= 2) {
                    val mn = points.minOf { it.v }
                    val mx = points.maxOf { it.v }
                    Text(
                        if (activeKind == SensorChartKind.HISTOGRAM) "${points.size} 个采样点"
                        else "高 ${DataMiningEngine.formatNum(mx, decimals)} / 低 ${DataMiningEngine.formatNum(mn, decimals)}",
                        style = t.label, color = p.textLow,
                        maxLines = 1,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
            // 样本不足时画布画不出曲线：不要留一块 190dp 的空白框，给出明确的空态说明
            val chartReady = when (activeKind) {
                SensorChartKind.HISTOGRAM -> histBins.isNotEmpty()
                SensorChartKind.BAR -> barPoints.size >= 2
                else -> points.size >= 2
            }
            if (loading) {
                Box(Modifier.fillMaxWidth().height(190.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = p.accent, strokeWidth = 2.5.dp, modifier = Modifier.height(26.dp))
                }
            } else if (!chartReady) {
                Box(Modifier.fillMaxWidth().height(150.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            if (points.isEmpty()) "该时段还没有历史采样" else "该时段只有 1 个采样点，暂不成线",
                            style = t.body.copy(fontWeight = FontWeight.SemiBold),
                            color = p.textHi,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (points.isEmpty()) "换到更长的时间范围，或等待数据上报后再看"
                            else "再上报一个点就会连成走势，也可以先切到更长的时间范围",
                            style = t.sub,
                            color = p.textMid,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
            } else {
                when (activeKind) {
                    SensorChartKind.LINE -> InteractiveLineChart(
                        points = points,
                        lineColor = lineColor,
                        gridColor = p.textMid,
                        selectedIndex = selected,
                        onSelect = { selected = if (selected == it) null else it },
                        height = 190.dp,
                        filled = false,
                        strokeDp = 2.4.dp,
                    )
                    SensorChartKind.AREA -> InteractiveLineChart(
                        points = points,
                        lineColor = lineColor,
                        gridColor = p.textMid,
                        selectedIndex = selected,
                        onSelect = { selected = if (selected == it) null else it },
                        height = 190.dp,
                        filled = true,
                        fillAlpha = 0.34f,
                        strokeDp = 2.8.dp,
                    )
                    SensorChartKind.BAR -> InteractiveBarChart(
                        points = barPoints,
                        barColor = lineColor,
                        gridColor = p.textMid,
                        selectedIndex = selected,
                        onSelect = { selected = if (selected == it) null else it },
                        height = 190.dp,
                    )
                    SensorChartKind.HISTOGRAM -> HistogramChart(
                        bins = histBins,
                        barColor = lineColor,
                        gridColor = p.textMid,
                        selectedIndex = selected,
                        onSelect = { selected = if (selected == it) null else it },
                        height = 190.dp,
                    )
                }
            }
            if (points.size >= 2) {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    when (activeKind) {
                        SensorChartKind.HISTOGRAM -> {
                            Text(
                                "低 ${DataMiningEngine.withUnit(DataMiningEngine.formatNum(points.minOf { it.v }, decimals), unit)}",
                                style = t.label, color = p.textLow,
                            )
                            Text(
                                "高 ${DataMiningEngine.withUnit(DataMiningEngine.formatNum(points.maxOf { it.v }, decimals), unit)}",
                                style = t.label, color = p.textLow,
                            )
                        }
                        SensorChartKind.BAR -> {
                            Text(DataMiningEngine.formatTime(barPoints.first().t), style = t.label, color = p.textLow)
                            Text(DataMiningEngine.formatTime(barPoints.last().t), style = t.label, color = p.textLow)
                        }
                        else -> {
                            Text(DataMiningEngine.formatTime(points.first().t), style = t.label, color = p.textLow)
                            Text(DataMiningEngine.formatTime(points.last().t), style = t.label, color = p.textLow)
                        }
                    }
                }
            }
            if (activeKind == SensorChartKind.HISTOGRAM && distSummary != null) {
                Spacer(Modifier.height(5.dp))
                Text(distSummary, style = t.label, color = p.textMid, maxLines = 2)
            }
        }
    }

    if (insight != null) {
        // 统计
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SkStat("区间最高", DataMiningEngine.formatNum(insight.max, decimals), Modifier.weight(1f), unit = unit)
            SkStat("区间最低", DataMiningEngine.formatNum(insight.min, decimals), Modifier.weight(1f), unit = unit)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SkStat("区间均值", DataMiningEngine.formatNum(insight.avg, decimals), Modifier.weight(1f), unit = unit)
            SkStat("波动率", String.format(Locale.ROOT, "%.1f%%", insight.volatilityPct), Modifier.weight(1f))
        }
        // 趋势洞察
        SkSurface(modifier = Modifier.fillMaxWidth(), tint = p.accent, tintAlpha = 0.08f) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("趋势洞察", style = t.label, color = p.accentInk, modifier = Modifier.weight(1f))
                Text(insight.trend, style = t.sub.copy(fontWeight = FontWeight.SemiBold), color = p.accentInk)
            }
            Spacer(Modifier.height(6.dp))
            Text(insight.summary, style = t.body, color = p.textHi)
            Spacer(Modifier.height(8.dp))
            Text(
                "分析基于区间首尾变化、极值与收益率波动率；数据来源为 HA 历史时滞后取决于传感器上报频率。",
                style = t.label, color = p.textLow, maxLines = 3,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 实时传感器总览：不固定实体，HA 新增数值实体会随状态刷新自动加入。
// ---------------------------------------------------------------------------

private enum class MetricCategory(val label: String) {
    HEALTH("健康"),
    ENVIRONMENT("环境"),
    AIR("空气"),
    ENERGY("能耗"),
    WATER("水燃气"),
    DEVICE("设备"),
    OTHER("其他"),
}

private data class MetricItem(
    val entity: DisplayEntity,
    val category: MetricCategory,
)

private fun metricCategory(e: DisplayEntity): MetricCategory {
    val haystack = listOf(
        e.deviceClass.orEmpty(),
        e.unit.orEmpty(),
        e.entityId,
        e.friendlyName,
        e.area.orEmpty(),
    ).joinToString(" ").lowercase(Locale.ROOT)

    fun containsAny(vararg keys: String): Boolean = keys.any { haystack.contains(it) }

    val normalizedUnit = e.unit.orEmpty().trim().lowercase(Locale.ROOT)
    val unitCategory = when (normalizedUnit) {
        "°c", "℃", "k", "°f", "%rh", "hpa", "pa", "lux", "lx", "db" ->
            MetricCategory.ENVIRONMENT
        "ppm", "ppb", "μg/m³", "ug/m³", "mg/m³", "aqi" -> MetricCategory.AIR
        "w", "kw", "wh", "kwh", "v", "a", "mah" -> MetricCategory.ENERGY
        "l", "ml", "m³", "m³/h", "l/min", "gal" -> MetricCategory.WATER
        "bpm", "spo2", "mmhg", "mg/dl", "kcal", "step" -> MetricCategory.HEALTH
        "dbm" -> MetricCategory.DEVICE
        else -> null
    }

    return unitCategory ?: when {
        containsAny(
            "heart_rate", "blood_pressure", "blood_glucose", "oxygen", "spo2", "body_temperature",
            "weight", "steps", "sleep", "calorie", "心率", "血压", "血糖", "血氧", "体温",
            "体重", "步数", "睡眠", "卡路里", "运动距离",
        ) -> MetricCategory.HEALTH

        containsAny(
            "co2", "carbon_dioxide", "pm25", "pm10", "pm_", "voc", "aqi", "hcho",
            "formaldehyde", "air_quality", "二氧化碳", "甲醛", "空气", "雾霾", "颗粒物",
        ) -> MetricCategory.AIR

        containsAny(
            "temperature", "humidity", "pressure", "illuminance", "irradiance", "noise",
            "uv_index", "温度", "湿度", "气压", "光照", "照度", "噪声", "噪音", "紫外线",
        ) -> MetricCategory.ENVIRONMENT

        containsAny(
            "power", "energy", "voltage", "current", "battery", "electric", "watt",
            "功率", "电量", "电能", "电压", "电流", "电池", "充电", "耗电", "用电",
        ) -> MetricCategory.ENERGY

        containsAny(
            "water", "gas", "flow",
            "用水", "水量", "水流", "燃气", "煤气", "流量",
        ) -> MetricCategory.WATER

        containsAny(
            "signal", "rssi", "connectivity", "uptime", "counter", "count", "duration",
            "信号", "在线时长", "运行时长", "计数", "次数",
        ) -> MetricCategory.DEVICE

        else -> MetricCategory.OTHER
    }
}

private fun metricDecimals(entity: DisplayEntity, value: Double): Int {
    val rawDecimals = entity.state.substringAfter('.', "").takeWhile { it.isDigit() }.length
    return when {
        rawDecimals > 0 -> rawDecimals.coerceAtMost(3)
        value % 1.0 == 0.0 -> 0
        else -> 2
    }
}

private fun sensorUpdateLabel(raw: String): String {
    if (raw.isBlank()) return "等待上报"
    val time = raw.substringAfter('T', "").take(5)
    return if (time.length == 5 && time[2] == ':') "更新 $time" else "已同步"
}

@Composable
private fun DynamicSensorDashboard(
    numericEntities: List<DisplayEntity>,
    onOpenEntity: (String) -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<MetricCategory?>(null) }
    var visibleCount by remember { mutableStateOf(METRIC_PAGE_SIZE) }

    val metrics = remember(numericEntities) {
        numericEntities
            .map { MetricItem(it, metricCategory(it)) }
            .sortedWith(
                compareBy<MetricItem> { it.category.ordinal }
                    .thenBy { it.entity.area.orEmpty() }
                    .thenBy { displayName(it.entity) },
            )
    }
    val categoryCounts = remember(metrics) {
        MetricCategory.entries.associateWith { c -> metrics.count { it.category == c } }
    }
    val filtered = remember(metrics, query, category) {
        val q = query.trim()
        metrics.filter { item ->
            val categoryMatch = category == null || item.category == category
            if (!categoryMatch) return@filter false
            if (q.isBlank()) return@filter true
            val e = item.entity
            listOf(
                displayName(e), e.entityId, e.area.orEmpty(), e.floor.orEmpty(),
                e.deviceClass.orEmpty(), e.unit.orEmpty(), item.category.label,
            ).any { it.contains(q, ignoreCase = true) }
        }
    }

    LaunchedEffect(query, category) {
        visibleCount = METRIC_PAGE_SIZE
    }

    SkSurface(modifier = Modifier.fillMaxWidth(), tint = p.accent, tintAlpha = 0.08f) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("实时数据", style = t.title, color = p.textHi)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (metrics.isEmpty()) "HA 新增数值传感器后会自动归类到这里"
                    else "已自动归类 · HA 新增实体无需配置",
                    style = t.sub,
                    color = p.textMid,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            SkMeasure(
                value = "${metrics.size}",
                unit = "项",
                color = p.accentInk,
                scale = 1.2f,
            )
        }
    }

    SkSearchField(
        value = query,
        onValueChange = { query = it },
        placeholder = "搜索设备、传感器、区域或实体 ID",
        modifier = Modifier.fillMaxWidth(),
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SkChip(
            text = "全部 ${metrics.size}",
            selected = category == null,
            onClick = { category = null },
        )
        MetricCategory.entries.forEach { c ->
            val count = categoryCounts[c] ?: 0
            if (count > 0) {
                SkChip(
                    text = "${c.label} $count",
                    selected = category == c,
                    onClick = { category = if (category == c) null else c },
                )
            }
        }
    }

    if (metrics.isEmpty()) {
        SkSurface(modifier = Modifier.fillMaxWidth()) {
            Text("暂无数值传感器", style = t.title, color = p.textHi)
            Spacer(Modifier.height(6.dp))
            Text(
                "HA 中出现 sensor、number、input_number 或 counter 数值实体后，会自动显示在这里。",
                style = t.body,
                color = p.textMid,
            )
        }
    } else if (filtered.isEmpty()) {
        SkSurface(modifier = Modifier.fillMaxWidth()) {
            Text("没有匹配的传感器", style = t.title, color = p.textHi)
            Spacer(Modifier.height(6.dp))
            Text("换个关键词，或切换分类筛选。", style = t.body, color = p.textMid)
        }
    } else {
        filtered.take(visibleCount).chunked(2).forEach { rowItems ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                rowItems.forEach { item ->
                    MetricCard(
                        item = item,
                        onClick = { onOpenEntity(item.entity.entityId) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (rowItems.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        if (filtered.size > visibleCount) {
            SkSurface(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 12.dp),
                onClick = { visibleCount += METRIC_PAGE_SIZE },
            ) {
                Text(
                    "显示剩余 ${filtered.size - visibleCount} 项",
                    style = t.body.copy(fontWeight = FontWeight.SemiBold),
                    color = p.accentInk,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun MetricCard(
    item: MetricItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val t = SkType
    val e = item.entity
    val value = e.state.toDoubleOrNull()
    val valueText = if (value != null) {
        DataMiningEngine.formatNum(value, metricDecimals(e, value))
    } else {
        e.state.ifBlank { "—" }
    }
    val tone = when (item.category) {
        MetricCategory.HEALTH -> p.err
        MetricCategory.ENVIRONMENT -> p.info
        MetricCategory.AIR -> p.ok
        MetricCategory.ENERGY -> p.warn
        MetricCategory.WATER -> p.accentInk
        MetricCategory.DEVICE -> p.textMid
        MetricCategory.OTHER -> p.accent
    }
    // 左上角是"在哪里的哪类读数"，右上角只放区域；不再用实体 ID 兜底（master_temperature 这类
    // 英文 ID 对用户没有意义，还会被截断），脚注只保留"更新于何时"。
    val area = e.area?.takeIf { it.isNotBlank() } ?: e.floor?.takeIf { it.isNotBlank() }
    val footer = sensorUpdateLabel(e.lastUpdated)

    SkSurface(
        modifier = modifier,
        contentPadding = PaddingValues(13.dp),
        tint = tone,
        tintAlpha = 0.055f,
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(RoundedCornerShape(50))
                    .background(tone),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                item.category.label,
                style = t.label.copy(fontWeight = FontWeight.SemiBold),
                color = tone,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!area.isNullOrBlank()) {
                Spacer(Modifier.width(6.dp))
                Text(
                    area,
                    style = t.sub,
                    color = p.textMid,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        // 数值与单位同行基线对齐：23.8 后面紧跟 °C，而不是把单位飘在卡片右上角
        SkMeasure(
            value = valueText,
            unit = e.unit,
            scale = 1.22f,
        )
        Spacer(Modifier.height(7.dp))
        Text(
            displayName(e),
            style = t.body.copy(fontWeight = FontWeight.SemiBold),
            color = p.textHi,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            footer,
            style = t.label,
            color = p.textMid,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private const val METRIC_PAGE_SIZE = 40

// ---------------------------------------------------------------------------
// 行情 K 线
// ---------------------------------------------------------------------------

/**
 * 拉取并聚合一条 K 线（纯数据），行情 K 线分区与首屏预热共用。
 * 已绑定实体即使历史稀疏也不回退模拟行情，只给出说明。
 */
private suspend fun buildKlineChart(
    entityApi: EntityApi,
    asset: MarketAsset,
    source: DisplayEntity?,
    rangeIdx: Int,
): KlineChartCache {
    val now = System.currentTimeMillis()
    val count = KLINE_COUNTS[rangeIdx]
    if (source == null) {
        return KlineChartCache(
            candles = DataMiningEngine.simulatedCandles(asset, count),
            simulated = true,
            note = null,
            at = now,
        )
    }
    val pts = runCatching {
        DataMiningEngine.loadHistory(entityApi, source.entityId, 200L * 86400L)
    }.getOrNull().orEmpty()
    val merged = DataMiningEngine.mergeCurrentState(pts, source.state, source.lastUpdated)
    return klineCacheFrom(merged, rangeIdx, now)
}

/** 从已合并的历史点聚合出某个区间的 K 线缓存；三个区间共用一份历史，只付一次网络成本。 */
private fun klineCacheFrom(merged: List<ChartPoint>, rangeIdx: Int, at: Long): KlineChartCache {
    val candles = DataMiningEngine.candlesFromHistory(merged, KLINE_COUNTS[rangeIdx])
    return KlineChartCache(
        candles = candles,
        simulated = false,
        note = when {
            candles.isEmpty() -> "实体历史不足，暂未聚合 K 线"
            candles.size < 2 -> "历史样本较少，仅展示已有收盘点"
            else -> null
        },
        at = at,
    )
}

@Composable
private fun MarketKlineSection(
    asset: MarketAsset,
    entities: Map<String, DisplayEntity>,
    entityApi: EntityApi,
    sourceEntityId: String,
    onChangeSource: () -> Unit,
    onSelectAsset: (String) -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    val sourceEntity = entities[sourceEntityId.takeIf { it.isNotBlank() }]
    val sourceTitle = sourceEntity?.let { "HA · ${displayName(it)}" } ?: "模拟行情（演示）"
    val unit = if (sourceEntity != null) sourceEntity.unit.orEmpty().ifBlank { asset.unit } else asset.unit
    var rangeIdx by MiningSession.klineRangeIdx
    val chartKey = klineChartKey(asset.id, sourceEntityId, rangeIdx)
    val cachedChart = MiningSession.klineCharts[chartKey]
    // 命中缓存时首帧直接出图，进入分区不再转圈
    var candles by remember(chartKey) { mutableStateOf(cachedChart?.candles.orEmpty()) }
    var simulated by remember(chartKey) { mutableStateOf(cachedChart?.simulated ?: (sourceEntity == null)) }
    var loading by remember(chartKey) { mutableStateOf(cachedChart == null) }
    var note by remember(chartKey) { mutableStateOf(cachedChart?.note) }
    var selected by remember(chartKey) { mutableStateOf<Int?>(null) }
    var chartMode by remember(asset.id) { mutableStateOf(MarketChartMode.AUTO) }

    LaunchedEffect(chartKey, sourceEntity?.state, sourceEntity?.lastUpdated, entityApi) {
        val fresh = MiningSession.klineCharts[chartKey]
        if (fresh != null && System.currentTimeMillis() - fresh.at < CHART_CACHE_TTL_MS) {
            candles = fresh.candles
            simulated = fresh.simulated
            note = fresh.note
            loading = false
            return@LaunchedEffect
        }
        if (fresh == null) {
            loading = true
            selected = null
        }
        val entry = buildKlineChart(entityApi, asset, sourceEntity, rangeIdx)
        candles = entry.candles
        simulated = entry.simulated
        note = entry.note
        loading = false
    }

    val insight = remember(candles) { DataMiningEngine.analyzeMarket(candles) }
    val selCandle = selected?.takeIf { it in candles.indices }?.let { candles[it] }
    val selPrev = selected?.takeIf { it > 0 && it in candles.indices }?.let { candles[it - 1] }
    val advice = remember(candles) { DataMiningEngine.recommendMarketChart(candles) }
    val activeKind = when (chartMode) {
        MarketChartMode.AUTO -> advice.kind
        MarketChartMode.CANDLE -> MarketChartKind.CANDLE
        MarketChartMode.LINE -> MarketChartKind.LINE
        MarketChartMode.AREA -> MarketChartKind.AREA
        MarketChartMode.VOLUME -> MarketChartKind.VOLUME
    }
    val closePoints = remember(candles) { DataMiningEngine.candlesToClosePoints(candles) }
    val ma5Line = remember(candles) { DataMiningEngine.movingAverage(candles, 5) }
    val ma10Line = remember(candles) { DataMiningEngine.movingAverage(candles, 10) }
    val volPoints = remember(candles) { candles.map { ChartPoint(it.t, it.volume) } }
    val volColors = remember(candles, p.err, p.ok) {
        candles.map { if (it.close >= it.open) p.err else p.ok }
    }

    // 资产切换 chips（横向滚动，放在最上方便于切换）
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MARKET_ASSETS.forEach { m ->
            SkChip(
                text = m.name,
                selected = m.id == asset.id,
                onClick = { onSelectAsset(m.id) },
            )
        }
    }

    // 数据源
    SkSurface(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp), onClick = onChangeSource) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text("${asset.name} · 数据源", style = t.label, color = p.textLow)
                Spacer(Modifier.height(3.dp))
                Text(sourceTitle, style = t.body.copy(fontWeight = FontWeight.SemiBold), color = p.textHi, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                "配置实体",
                style = t.label.copy(fontWeight = FontWeight.SemiBold),
                color = p.accentInk,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(p.accent.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }

    // 行情头图
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (simulated) "模拟" else "HA 聚合K线",
                        style = t.label.copy(fontWeight = FontWeight.SemiBold),
                        color = if (simulated) p.warn else p.accentInk,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background((if (simulated) p.warn else p.accent).copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                    Text(asset.code, style = t.label, color = p.textLow, maxLines = 1)
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        insight?.let { DataMiningEngine.formatNum(it.last, asset.decimals) } ?: "—",
                        style = t.number.copy(fontSize = t.number.fontSize * 1.25f),
                        color = p.textHi, maxLines = 1,
                    )
                    Text(unit, style = t.sub, color = p.textMid, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
                }
            }
            if (insight != null) {
                val up = insight.change >= 0
                val color = if (up) p.err else p.ok
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        (if (up) "+" else "") + DataMiningEngine.formatNum(insight.change, asset.decimals),
                        style = t.sub.copy(fontWeight = FontWeight.SemiBold), color = color,
                    )
                    Text(
                        DataMiningEngine.signedPct(insight.changePct),
                        style = t.body.copy(fontWeight = FontWeight.SemiBold), color = color,
                        modifier = Modifier
                            .padding(top = 3.dp)
                            .clip(RoundedCornerShape(50))
                            .background(color.copy(alpha = 0.13f))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }
        if (note != null) {
            Spacer(Modifier.height(6.dp))
            Text(note!!, style = t.label, color = p.warn)
        }
    }

    // 行情图表
    SkSurface(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
        SegmentedControl(
            options = KLINE_LABELS,
            selectedIndex = rangeIdx,
            onSelect = { rangeIdx = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MARKET_CHART_MODES.forEach { mode ->
                CompactChartChip(
                    text = mode.label,
                    selected = chartMode == mode,
                    onClick = {
                        chartMode = mode
                        selected = null
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (chartMode == MarketChartMode.AUTO) {
                "智能推荐：${activeKind.label()} · ${advice.reason}"
            } else {
                "手动选择：${activeKind.label()} · 智能建议 ${advice.kind.label()}"
            },
            style = t.label,
            color = if (chartMode == MarketChartMode.AUTO) p.accentInk else p.textMid,
            maxLines = 2,
        )
        Spacer(Modifier.height(6.dp))
        if (activeKind == MarketChartKind.CANDLE) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("MA5", style = t.label, color = p.warn, fontWeight = FontWeight.SemiBold)
                Text("MA10", style = t.label, color = p.info, fontWeight = FontWeight.SemiBold)
                Text("红涨绿跌 · 点击蜡烛看单日", style = t.label, color = p.textLow, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else if (activeKind == MarketChartKind.LINE || activeKind == MarketChartKind.AREA) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("收盘", style = t.label, color = p.accentInk, fontWeight = FontWeight.SemiBold)
                Text("MA5", style = t.label, color = p.warn, fontWeight = FontWeight.SemiBold)
                Text("MA10", style = t.label, color = p.info, fontWeight = FontWeight.SemiBold)
                Text("点击曲线看单日", style = t.label, color = p.textLow, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("成交量", style = t.label, color = p.accentInk, fontWeight = FontWeight.SemiBold)
                Text("红涨绿跌 · 点击量柱看单日", style = t.label, color = p.textLow, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(4.dp))
        if (loading) {
            Box(Modifier.fillMaxWidth().height(250.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = p.accent, strokeWidth = 2.5.dp, modifier = Modifier.height(26.dp))
            }
        } else if (candles.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(250.dp), contentAlignment = Alignment.Center) {
                Text("暂无行情数据", style = t.sub, color = p.textMid)
            }
        } else {
            when (activeKind) {
                MarketChartKind.CANDLE -> CandlestickChart(
                    candles = candles,
                    upColor = p.err,
                    downColor = p.ok,
                    gridColor = p.textMid,
                    ma5Color = p.warn,
                    ma10Color = p.info,
                    selectedIndex = selected,
                    onSelect = { selected = if (selected == it) null else it },
                    height = 250.dp,
                )
                MarketChartKind.LINE -> InteractiveLineChart(
                    points = closePoints,
                    lineColor = p.accentInk,
                    gridColor = p.textMid,
                    selectedIndex = selected,
                    onSelect = { selected = if (selected == it) null else it },
                    height = 250.dp,
                    filled = false,
                    strokeDp = 2.4.dp,
                    extraLines = listOf(ma5Line to p.warn, ma10Line to p.info),
                )
                MarketChartKind.AREA -> InteractiveLineChart(
                    points = closePoints,
                    lineColor = p.accentInk,
                    gridColor = p.textMid,
                    selectedIndex = selected,
                    onSelect = { selected = if (selected == it) null else it },
                    height = 250.dp,
                    filled = true,
                    fillAlpha = 0.32f,
                    strokeDp = 2.6.dp,
                    extraLines = listOf(ma5Line to p.warn, ma10Line to p.info),
                )
                MarketChartKind.VOLUME -> InteractiveBarChart(
                    points = volPoints,
                    barColor = p.accentInk,
                    gridColor = p.textMid,
                    selectedIndex = selected,
                    onSelect = { selected = if (selected == it) null else it },
                    height = 250.dp,
                    barColors = volColors,
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(DataMiningEngine.formatTime(candles.first().t, "MM-dd"), style = t.label, color = p.textLow)
                Text(DataMiningEngine.formatTime(candles.last().t, "MM-dd"), style = t.label, color = p.textLow)
            }
            if (selCandle != null) {
                Spacer(Modifier.height(8.dp))
                val up = selCandle.close >= selCandle.open
                val prevClose = selPrev?.close
                val cChange = prevClose?.let { selCandle.close - it }
                val cPct = prevClose?.takeIf { abs(it) > 1e-9 }?.let { (selCandle.close - it) / it * 100.0 }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Sk.shape())
                        .background(Sk.surfaceHigh())
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(DataMiningEngine.formatTime(selCandle.t, "yyyy-MM-dd"), style = t.label.copy(color = p.textHi, fontWeight = FontWeight.SemiBold))
                        Text(
                            "收 ${DataMiningEngine.formatNum(selCandle.close, asset.decimals)}" +
                                (cPct?.let { "  ${DataMiningEngine.signedPct(it)}" } ?: ""),
                            style = t.label.copy(color = if (up) p.err else p.ok, fontWeight = FontWeight.SemiBold),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("开 ${DataMiningEngine.formatNum(selCandle.open, asset.decimals)}", style = t.label, color = p.textMid)
                        Text("高 ${DataMiningEngine.formatNum(selCandle.high, asset.decimals)}", style = t.label, color = p.textMid)
                        Text("低 ${DataMiningEngine.formatNum(selCandle.low, asset.decimals)}", style = t.label, color = p.textMid)
                        Text("量 ${formatVolume(selCandle.volume)}", style = t.label, color = p.textMid)
                    }
                    if (cChange != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "较前收 ${if (cChange >= 0) "+" else ""}${DataMiningEngine.formatNum(cChange, asset.decimals)}",
                            style = t.label, color = if (cChange >= 0) p.err else p.ok,
                        )
                    }
                }
            }
        }
    }

    if (insight != null) {
        SkSurface(modifier = Modifier.fillMaxWidth(), tint = p.accent, tintAlpha = 0.08f) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("K线研判", style = t.label, color = p.textLow)
                    Spacer(Modifier.height(3.dp))
                    Text("趋势 · ${insight.trend}", style = t.title, color = p.textHi)
                }
                Text(
                    insight.trend,
                    style = t.label.copy(fontWeight = FontWeight.SemiBold),
                    color = p.accentInk,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(p.accent.copy(alpha = 0.14f))
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(insight.trendDetail, style = t.body, color = p.textHi)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetStat("MA5", insight.ma5?.let { DataMiningEngine.formatNum(it, asset.decimals) } ?: "—", Modifier.weight(1f))
                SheetStat("MA10", insight.ma10?.let { DataMiningEngine.formatNum(it, asset.decimals) } ?: "—", Modifier.weight(1f))
                SheetStat("年化波动", String.format(Locale.ROOT, "%.1f%%", insight.volatilityPct), Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetStat("区间最高", DataMiningEngine.formatNum(insight.periodHigh, asset.decimals), Modifier.weight(1f))
                SheetStat("区间最低", DataMiningEngine.formatNum(insight.periodLow, asset.decimals), Modifier.weight(1f))
                SheetStat("20日支撑", DataMiningEngine.formatNum(insight.support, asset.decimals), Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetStat("20日压力", DataMiningEngine.formatNum(insight.resistance, asset.decimals), Modifier.weight(1f))
                SheetStat("区间涨跌", DataMiningEngine.signedPct((candles.last().close - candles.first().open) / candles.first().open * 100.0), Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Text(
                if (simulated) "当前为模拟行情数据，仅用于界面演示与分析方法展示，不构成任何投资建议。"
                else "K 线由所绑定 HA 实体的历史值等分聚合（开高低收+变动量），仅作趋势分析参考，不构成投资建议。",
                style = t.label, color = p.textLow, maxLines = 3,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 数据源选择弹层
// ---------------------------------------------------------------------------

@Composable
private fun SourcePickerSheet(
    title: String,
    entities: List<DisplayEntity>,
    selectedEntityId: String,
    simLabel: String,
    simSub: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    var q by remember { mutableStateOf("") }
    val query = q.trim().lowercase()
    val shown = entities.filter {
        query.isBlank() || displayName(it).lowercase().contains(query) || it.entityId.lowercase().contains(query)
    }
    GlassSheet(title = title, onDismissRequest = onDismiss, scrollableContent = true) {
        SkSearchField(
            value = q,
            onValueChange = { q = it },
            placeholder = "搜索传感器名称或实体 ID",
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        SourceRow(
            title = simLabel,
            sub = simSub,
            selected = selectedEntityId.isBlank(),
            onClick = { onPick("") },
        )
        if (shown.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            SkSectionLabel("HA 数值实体 · ${shown.size}")
            Spacer(Modifier.height(6.dp))
            shown.take(80).forEach { e ->
                SourceRow(
                    title = displayName(e).ifBlank { e.entityId },
                    sub = "${e.entityId} · 当前 ${e.state}${e.unit.orEmpty()}",
                    selected = selectedEntityId == e.entityId,
                    onClick = { onPick(e.entityId) },
                )
            }
            if (shown.size > 80) {
                Spacer(Modifier.height(6.dp))
                Text("仅展示前 80 项，请输入关键词缩小范围", style = t.label, color = p.textLow)
            }
        } else if (query.isNotBlank()) {
            Spacer(Modifier.height(16.dp))
            Text("没有匹配的数值传感器", style = t.sub, color = p.textMid, modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp))
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun SourceRow(
    title: String,
    sub: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(Sk.shape(18.dp))
            .background(if (selected) p.accent.copy(alpha = 0.14f) else Sk.surfaceHigh())
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = t.body.copy(fontWeight = FontWeight.SemiBold), color = if (selected) p.accentInk else p.textHi, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(sub, style = t.label, color = p.textMid, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (selected) {
            Text("已选", style = t.label.copy(fontWeight = FontWeight.SemiBold), color = p.accentInk)
        }
    }
}
