package cn.stickykee.nativeapp.ui.mining

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cn.stickykee.nativeapp.common.api.ApiException
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.api.GoldQuantDto
import cn.stickykee.nativeapp.common.api.JdAccountDto
import cn.stickykee.nativeapp.common.api.JdHoldingDto
import cn.stickykee.nativeapp.common.api.JdOrderBookDto
import cn.stickykee.nativeapp.common.api.JdTradeDto
import cn.stickykee.nativeapp.common.api.JdTrendDto
import cn.stickykee.nativeapp.common.api.MarketAIAnalysisDto
import cn.stickykee.nativeapp.common.api.MarketAIStateDto
import cn.stickykee.nativeapp.common.api.MarketHAGoldAiInput
import cn.stickykee.nativeapp.common.api.MarketPriceDto
import cn.stickykee.nativeapp.common.api.MarketApi
import cn.stickykee.nativeapp.common.api.MarketCandleDto
import cn.stickykee.nativeapp.common.api.MarketHeatDto
import cn.stickykee.nativeapp.common.api.MarketIndicatorsDto
import cn.stickykee.nativeapp.common.api.MarketMonitorStatusDto
import cn.stickykee.nativeapp.common.api.MarketOptionExpiryDto
import cn.stickykee.nativeapp.common.api.MarketStateDto
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.api.MarketVolumeProfileDto
import cn.stickykee.nativeapp.service.NotificationService
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkButtonStyle
import cn.stickykee.nativeapp.ui.design.SkChip
import cn.stickykee.nativeapp.ui.design.SkSectionLabel
import cn.stickykee.nativeapp.ui.design.SkStat
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkSwitch
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val DEFAULT_SYMBOLS = listOf(
    "XAUUSDT" to "黄金", "XAGUSDT" to "白银", "BTCUSDT" to "比特币",
    "ETHUSDT" to "以太坊", "SOLUSDT" to "Solana",
)
private val DEFAULT_INTERVALS = listOf("5m", "15m", "30m", "1h", "4h")
private const val AI_DISCLAIMER = "分析仅基于公开行情数据自动生成，仅供研究参考，不构成投资建议；系统不会自动下单或执行交易。"
// 量化快照轮询：后端默认 15 分钟重算一次、价格异动 0.25% 即刻重算，前端 45 秒取一次足够新。
private const val QUANT_SNAPSHOT_POLL_MS = 45_000L
// 进页面先给后台快照 2.5 秒的机会，拿不到才现场重算（避免首屏堆两个请求）。
private const val QUANT_SNAPSHOT_WAIT_MS = 2_500L
private const val ALERT_COOLDOWN_MS = 10 * 60 * 1000L
private const val ANCHOR_DEBOUNCE_MS = 160L
private const val ANCHOR_SETTLE_MS = 420L

/** 滚动锚点状态：普通字段保存，避免 onGloballyPositioned 回调写 State 触发重组循环。 */
private class WatchScrollAnchor {
    var baselineY: Float? = null
    var pendingDelta: Float = 0f
    var lastUserScrollAt: Long = 0L
    var applying: Boolean = false
    var job: Job? = null
}

internal fun marketErrorMessage(e: Throwable): String = when (e) {
    is ApiException.Server -> e.msg
    is ApiException -> e.friendly()
    else -> e.message ?: "请求失败"
}

/** 量化接口错误文案：服务端未部署新版时给出明确指引，而不是裸 404。 */
private fun quantErrorMessage(e: Throwable): String =
    if ((e as? ApiException.Server)?.httpStatus == 404) {
        "服务端尚未部署量化接口，更新服务端后此处自动生效"
    } else {
        marketErrorMessage(e)
    }

internal fun fmtPrice(v: Double): String {
    if (v <= 0.0) return "-"
    val a = abs(v)
    return when {
        a >= 100 -> String.format(Locale.ROOT, "%.2f", v)
        a >= 1 -> String.format(Locale.ROOT, "%.3f", v)
        a >= 0.01 -> String.format(Locale.ROOT, "%.5f", v)
        else -> String.format(Locale.ROOT, "%.6f", v)
    }
}

private fun fmtOptPrice(v: Double?): String = if (v == null || v <= 0.0) "-" else fmtPrice(v)

internal fun fmtCompact(v: Double): String {
    val a = abs(v)
    return when {
        a >= 1e8 -> String.format(Locale.ROOT, "%.2f亿", v / 1e8)
        a >= 1e4 -> String.format(Locale.ROOT, "%.2f万", v / 1e4)
        a >= 1 -> String.format(Locale.ROOT, "%.2f", v)
        else -> String.format(Locale.ROOT, "%.4g", v)
    }
}

internal fun fmtPct(v: Double): String = String.format(Locale.ROOT, "%+.2f%%", v)

internal fun fmtTime(ms: Long, pattern: String = "MM-dd HH:mm"): String =
    SimpleDateFormat(pattern, Locale.getDefault()).format(Date(ms))

private fun toChartCandle(c: MarketCandleDto): Candle =
    Candle(c.t, c.open, c.high, c.low, c.close, c.volume)

/**
 * 实盘看盘（数据分析新增页签）。
 * 只做公开行情分析、AI 解读与本地预警通知；不提供任何下单、仓位或自动交易功能。
 */
@Composable
fun MarketWatchSection(
    marketApi: MarketApi,
    entityApi: EntityApi,
    entities: Map<String, DisplayEntity>,
    scrollState: ScrollState,
    /** 只渲染一个分区：概览放行情与图表，分析/交易/持仓在二级页各自展开。 */
    pane: WatchPane = WatchPane.Overview,
    onOpenPane: (WatchPane) -> Unit = {},
) {
    val p = LocalPalette.current
    val t = SkType
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestEntities by rememberUpdatedState(entities)

    var watchSource by remember { mutableStateOf(DataMiningPrefs.marketWatchSource(context)) }
    var presets by remember { mutableStateOf(DEFAULT_SYMBOLS) }
    var intervals by remember { mutableStateOf(DEFAULT_INTERVALS) }
    var symbol by remember { mutableStateOf(DataMiningPrefs.marketWatchSymbol(context)) }
    var interval by remember { mutableStateOf(DataMiningPrefs.marketWatchInterval(context)) }
    var flowOn by remember { mutableStateOf(DataMiningPrefs.marketWatchFlow(context)) }
    var heatOn by remember { mutableStateOf(DataMiningPrefs.marketWatchHeat(context)) }
    var haSnap by MiningSession.haSnap
    var state by MiningSession.marketState
    var heat by MiningSession.heat
    var loading by MiningSession.loading
    var error by MiningSession.error
    var reloadKey by remember { mutableStateOf(0) }
    var selectedIndex by remember { mutableStateOf<Int?>(null) }
    var showHeat by remember { mutableStateOf(true) }
    var showVP by remember { mutableStateOf(true) }
    var h1Selected by remember { mutableStateOf<Int?>(null) }
    var settingsOpen by remember { mutableStateOf(false) }
    var aiStarting by remember { mutableStateOf(false) }
    var aiError by remember { mutableStateOf("") }
    // 积存金量化决策（服务端确定性计算）
    var quantRes by MiningSession.quantRes
    // 当前展示结论的产出时刻（服务端 as_of_ms）：用于判断后台快照是否更新，避免旧结果覆盖新结果。
    var quantAsOfMs by MiningSession.quantAsOfMs
    var quantLoading by MiningSession.quantLoading
    var quantError by MiningSession.quantError
    var quantExpanded by MiningSession.quantExpanded
    // 京东金融实盘账户（/jd/account）：与量化链路解耦，量化降级时也能看到持仓与浮盈
    var jdAcc by MiningSession.jdAcc
    var jdAccLoading by MiningSession.jdAccLoading
    var jdAccError by MiningSession.jdAccError
    var jdAccShownAt by MiningSession.jdAccShownAt
    var jdSoldOnly by MiningSession.jdSoldOnly
    // 交易流水（逐笔买入/卖出）：持仓接口不返回整笔卖光的订单，卖出流水只能走「交易记录」分页接口
    var jdTradeSide by MiningSession.jdTradeSide // "" 全部 / "sell" 只卖出
    var jdTradeItems by MiningSession.jdTradeItems
    var jdTradePage by MiningSession.jdTradePage
    var jdTradeHasMore by MiningSession.jdTradeHasMore
    var jdTradeLoading by MiningSession.jdTradeLoading
    var jdTradeError by MiningSession.jdTradeError
    // 积存金走势（京东金融报价）：周期与结果都常驻会话，切周期/返回重进直接出图
    var jdRange by MiningSession.jdRange
    var jdTrend by MiningSession.jdTrend
    var jdTrendLoading by MiningSession.jdTrendLoading
    var jdTrendError by MiningSession.jdTrendError
    var jdSelIdx by MiningSession.jdSelIdx
    var jdTrendReload by remember { mutableStateOf(0) }
    // 挂单报告（/jd/orderbook）：全市场按价格档的买卖挂单分布，免登录
    var jdBook by MiningSession.jdOrderBook
    var jdBookLoading by MiningSession.jdOrderBookLoading
    var jdBookError by MiningSession.jdOrderBookError
    var jdBookSel by MiningSession.jdOrderBookSel
    var jdBookReload by remember { mutableStateOf(0) }
    var alertBanner by remember { mutableStateOf("") }
    var lastNotifiedAIKey by remember { mutableStateOf("") }
    var aiSeenDataKey by remember { mutableStateOf("") }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var sheetError by remember { mutableStateOf("") }
    // 最近一次成功的 AI 结果：重新分析期间继续展示旧结果，避免卡片高度骤变导致视图跳动。
    var lastAnalysis by MiningSession.lastAnalysis
    var lastAnalysisFor by MiningSession.lastAnalysisFor
    var lastAnalysisKey by MiningSession.lastAnalysisKey

    // 设置弹层编辑态
    var editSource by remember { mutableStateOf(watchSource) }
    var editSymbol by remember { mutableStateOf(symbol) }
    var editInterval by remember { mutableStateOf(interval) }
    var editFlow by remember { mutableStateOf(flowOn) }
    var editHeat by remember { mutableStateOf(heatOn) }
    var editAlertOn by remember { mutableStateOf(DataMiningPrefs.marketAlertEnabled(context)) }
    var editAlertAI by remember { mutableStateOf(DataMiningPrefs.marketAlertAINotify(context)) }
    var editUpper by remember { mutableStateOf(DataMiningPrefs.marketAlertUpper(context)?.let(::fmtPrice) ?: "") }
    var editLower by remember { mutableStateOf(DataMiningPrefs.marketAlertLower(context)?.let(::fmtPrice) ?: "") }
    var editGrams by remember { mutableStateOf(DataMiningPrefs.haGoldHoldingsGrams(context)?.let(::fmtPrice) ?: "") }
    var editCost by remember { mutableStateOf(DataMiningPrefs.haGoldCostPrice(context)?.let(::fmtPrice) ?: "") }
    var editHaUpper by remember { mutableStateOf(DataMiningPrefs.haGoldAlertUpper(context)?.let(::fmtPrice) ?: "") }
    var editHaLower by remember { mutableStateOf(DataMiningPrefs.haGoldAlertLower(context)?.let(::fmtPrice) ?: "") }
    // 服务端积存金监控（全局；HA 推送手机/手表，App 关闭也生效）
    var monitorStatus by remember { mutableStateOf<MarketMonitorStatusDto?>(null) }
    var monitorLoading by remember { mutableStateOf(false) }
    var monitorError by remember { mutableStateOf("") }
    var monitorNotice by remember { mutableStateOf("") }
    var editBackendMonitor by remember { mutableStateOf(false) }
    // 创作者中心发布：确认弹窗状态（null=未打开）
    var creatorDialog by remember { mutableStateOf<CreatorDialogState?>(null) }

    // 创作者中心：先取预览（默认标题 + 正文全文），确认要发的文字后再打开确认弹窗。
    fun openCreatorDialog(asDraft: Boolean) {
        val reportAtMs = quantRes?.report?.generatedAtMs ?: 0L
        scope.launch {
            val prevResult = runCatching { marketApi.creatorPreview() }
            val prev = prevResult.getOrNull()
            val title = prev?.title?.takeIf { it.isNotBlank() } ?: "积存金量化决策分析报告"
            val previewText = prev?.previewText.orEmpty()
            creatorDialog = CreatorDialogState(
                asDraft = asDraft,
                title = title,
                previewText = previewText,
                previewChars = prev?.markdownChars ?: 0,
                previewBlocks = prev?.blockCount ?: 0,
                previewAtMs = prev?.reportAtMs ?: reportAtMs,
                msg = if (previewText.isBlank()) {
                    "正文预览加载失败：" + creatorErrorText(
                        prevResult.exceptionOrNull() ?: IllegalStateException("服务端未返回正文预览，请确认服务端已更新"),
                    )
                } else {
                    ""
                },
            )
        }
    }

    fun confirmCreatorPublish(title: String, bodyText: String, asDraft: Boolean) {
        val originalPreview = creatorDialog?.previewText.orEmpty().trim()
        val editedText = bodyText.trim().takeIf { it.isNotEmpty() && it != originalPreview }
        scope.launch {
            creatorDialog = creatorDialog?.copy(busy = true)
            runCatching { marketApi.creatorPublish(title.trim(), asDraft, editedText) }
                .onSuccess { r ->
                    creatorDialog = null
                    val msg = if (asDraft) {
                        "已存为创作者中心草稿，可在「内容管理」中编辑或删除"
                    } else if (r.url.isNotBlank()) {
                        "发布成功：" + r.url
                    } else {
                        "发布成功，请在创作者中心「内容管理」核对"
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
                .onFailure { e ->
                    creatorDialog = creatorDialog?.copy(busy = false, msg = creatorErrorText(e))
                }
        }
    }

    LaunchedEffect(settingsOpen) {
        if (!settingsOpen) return@LaunchedEffect
        monitorLoading = true
        monitorError = ""
        monitorNotice = ""
        runCatching { marketApi.monitorStatus() }
            .onSuccess { st ->
                monitorStatus = st
                editBackendMonitor = st.config.enabled
            }
            .onFailure { e -> monitorError = "读取后端监控失败：${marketErrorMessage(e)}" }
        monitorLoading = false
    }

    // 视图锚点：记录 AI 卡片底部位置，上方数据行高度变化时在滚动时补偿偏移。
    val anchor = remember { WatchScrollAnchor() }
    LaunchedEffect(scrollState) {
        var wasScrolling = false
        snapshotFlow { scrollState.isScrollInProgress }.collect { scrolling ->
            if (!anchor.applying && (scrolling || wasScrolling)) {
                anchor.lastUserScrollAt = System.currentTimeMillis()
            }
            wasScrolling = scrolling
        }
    }
    val onAnchorPositioned: (Float) -> Unit = { y ->
        val prev = anchor.baselineY
        if (prev == null) {
            anchor.baselineY = y
        } else if (abs(y - prev) >= 0.5f) {
            val diff = y - prev
            anchor.baselineY = y
            val now = System.currentTimeMillis()
            val userActive = scrollState.isScrollInProgress ||
                now - anchor.lastUserScrollAt < ANCHOR_SETTLE_MS
            if (anchor.applying || userActive || scrollState.value <= 0) {
                anchor.pendingDelta = 0f
            } else {
                anchor.pendingDelta += diff
                anchor.job?.cancel()
                anchor.job = scope.launch {
                    delay(ANCHOR_DEBOUNCE_MS)
                    val delta = anchor.pendingDelta
                    anchor.pendingDelta = 0f
                    if (abs(delta) < 0.5f) return@launch
                    val now2 = System.currentTimeMillis()
                    if (anchor.applying || scrollState.isScrollInProgress ||
                        now2 - anchor.lastUserScrollAt < ANCHOR_SETTLE_MS) return@launch
                    val oldValue = scrollState.value
                    val target = (oldValue + delta).roundToInt().coerceIn(0, scrollState.maxValue)
                    if (target == oldValue) return@launch
                    val currentY = anchor.baselineY ?: return@launch
                    anchor.applying = true
                    try {
                        scrollState.scrollTo(target)
                        anchor.baselineY = currentY - (target - oldValue)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // 滚动补偿失败不影响行情展示
                    } finally {
                        delay(40)
                        anchor.applying = false
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000)
        }
    }

    LaunchedEffect(Unit) {
        // 目录类数据进程内只取一次：命中缓存直接落本地状态，不再多跑一个往返。
        val cachedPresets = MiningSession.symbolPresets.value
        if (cachedPresets.isNotEmpty()) {
            presets = cachedPresets
            MiningSession.symbolIntervals.value.takeIf { it.isNotEmpty() }?.let { intervals = it }
            return@LaunchedEffect
        }
        runCatching { marketApi.symbols() }.onSuccess { s ->
            if (s.presets.isNotEmpty()) {
                presets = s.presets.map { it.symbol to it.name }
                MiningSession.symbolPresets.value = presets
            }
            if (s.intervals.isNotEmpty()) {
                intervals = s.intervals
                MiningSession.symbolIntervals.value = s.intervals
            }
        }
    }

    // 首次拉到某标的/周期时只记录基线，不把历史已完成的 AI 结果当成新完成事件提醒，
    // 避免刚进入看盘页或切换品种时横幅突然出现导致视图跳动。
    fun handleAIUpdate(titleName: String, dataKey: String, aiState: MarketAIStateDto?) {
        if (aiSeenDataKey != dataKey) {
            aiSeenDataKey = dataKey
            lastNotifiedAIKey = "$dataKey|${aiState?.finishedAtMs ?: 0}"
        }
        val analysis = aiState?.analysis
        if (aiState != null && analysis != null && aiState.status == "done" && aiState.finishedAtMs > 0) {
            val key = "$dataKey|${aiState.finishedAtMs}"
            if (key != lastAnalysisKey) {
                lastAnalysisKey = key
                lastAnalysisFor = dataKey
                lastAnalysis = analysis
            }
            if (key != lastNotifiedAIKey) {
                lastNotifiedAIKey = key
                val title = "AI 盘面分析完成 · $titleName"
                val body = buildString {
                    if (!analysis.parsed) {
                        append("模型返回格式异常，已保留原始内容供查看")
                    } else {
                        if (analysis.cycle.isNotBlank()) append(analysis.cycle).append(" · ")
                        if (analysis.bias.isNotBlank()) append(analysis.bias).append(" · ")
                        append(analysis.action.ifBlank { "已生成分析" })
                        if (analysis.summary.isNotBlank()) append("：").append(analysis.summary.take(90))
                    }
                }
                val bannerTail = if (!analysis.parsed) {
                    "模型返回格式异常，已保留原始内容"
                } else {
                    analysis.summary.take(60).ifBlank { analysis.action }
                }
                alertBanner = "$title：$bannerTail"
                if (DataMiningPrefs.marketAlertEnabled(context) && DataMiningPrefs.marketAlertAINotify(context)) {
                    NotificationService.showMarketAlert(context, title, body)
                }
            }
        }
    }

    LaunchedEffect(watchSource, symbol, interval, flowOn, heatOn, reloadKey) {
        // 会话缓存里已有同一品种/周期的结果时静默刷新：继续展示上次画面，不再闪骨架屏重载。
        val wantedSymbol = if (watchSource == HA_GOLD_SOURCE) HA_GOLD_SYMBOL else symbol
        val hasCache = state != null && state?.symbol == wantedSymbol && state?.interval == interval
        if (!hasCache) loading = true
        error = ""
        aiError = ""
        if (watchSource == HA_GOLD_SOURCE) {
            var cachedEntity: DisplayEntity? = latestEntities[HA_GOLD_ENTITY_ID]
            var points: List<ChartPoint> = emptyList()
            var historyStamp = 0L
            var historyInterval = ""
            var xauQuote: MarketPriceDto? = null
            var xauStamp = 0L
            while (isActive) {
                try {
                    latestEntities[HA_GOLD_ENTITY_ID]?.let { cachedEntity = it }
                    var entity = cachedEntity
                    if (entity == null) {
                        entity = runCatching { entityApi.getEntity(HA_GOLD_ENTITY_ID) }.getOrNull()
                        if (entity != null) cachedEntity = entity
                    }
                    if (entity == null) {
                        error = "未能从 Home Assistant 获取京东黄金·积存金数据，请检查 HA 连接或实体状态"
                        loading = false
                    } else {
                        val now = System.currentTimeMillis()
                        if (historyInterval != interval || now - historyStamp > 15_000L) {
                            runCatching {
                                DataMiningEngine.loadHistory(
                                    entityApi,
                                    HA_GOLD_ENTITY_ID,
                                    haHistoryRangeSec(interval),
                                    now,
                                )
                            }.onSuccess {
                                points = it
                                historyStamp = now
                                historyInterval = interval
                            }
                        }
                        if (xauQuote == null || now - xauStamp > 9_000L) {
                            runCatching { marketApi.price("XAUUSDT") }.onSuccess { q ->
                                if (q.price > 0) {
                                    xauQuote = q
                                    xauStamp = now
                                }
                            }
                        }
                        val ai = runCatching { marketApi.aiStatus(HA_GOLD_SYMBOL, interval) }
                            .getOrNull() ?: state?.ai
                        handleAIUpdate(HA_GOLD_NAME, "$HA_GOLD_SYMBOL|$interval", ai)
                        val snap = buildHaGoldSnapshot(
                            entity = entity,
                            points = points,
                            interval = interval,
                            xauQuote = xauQuote,
                            entities = latestEntities,
                            holdingsGrams = DataMiningPrefs.haGoldHoldingsGrams(context),
                            costPrice = DataMiningPrefs.haGoldCostPrice(context),
                            ai = ai,
                            nowMs = now,
                        )
                        if (snap == null) {
                            error = "京东黄金·积存金实体当前状态不是有效价格：${entity.state}"
                            loading = false
                        } else {
                            val prev = haSnap?.market
                            if (prev != null && (prev.symbol != HA_GOLD_SYMBOL || prev.interval != interval)) {
                                selectedIndex = null
                                h1Selected = null
                                alertBanner = ""
                            }
                            state = snap.market
                            haSnap = snap
                            error = ""
                            loading = false
                            MiningSession.marketUpdatedAt.value = now
                            checkHaGoldPriceAlert(context, snap.price) { msg -> alertBanner = msg }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = marketErrorMessage(e)
                    loading = false
                }
                delay(3000)
            }
        } else {
            haSnap = null
            var tick = 0
            while (isActive) {
                try {
                    val s = marketApi.state(symbol, interval, flowOn)
                    val prevSymbol = state?.symbol
                    val prevInterval = state?.interval
                    if (prevSymbol != null && (prevSymbol != s.symbol || prevInterval != s.interval)) {
                        selectedIndex = null
                        h1Selected = null
                        alertBanner = ""
                    }
                    state = s
                    error = ""
                    loading = false
                    MiningSession.marketUpdatedAt.value = System.currentTimeMillis()

                    handleAIUpdate(s.symbol, "${s.symbol}|${s.interval}", s.ai)
                    checkMarketPriceAlert(context, s) { msg -> alertBanner = msg }

                    if (heatOn && (tick % 3 == 0 || heat?.symbol != s.symbol)) {
                        runCatching { marketApi.heat(symbol, 60, 180) }.onSuccess { heat = it }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = marketErrorMessage(e)
                    loading = false
                }
                tick++
                delay(3000)
            }
        }
    }

    val bars = state?.bars.orEmpty()
    val candles: List<Candle> = remember(state) {
        buildList {
            bars.forEach { add(toChartCandle(it)) }
            state?.forming?.let { add(toChartCandle(it)) }
        }.takeLast(90)
    }
    val activeHeat = heat?.takeIf { h -> state == null || h.symbol == state?.symbol }
    val profile: MarketVolumeProfileDto? = activeHeat?.profile ?: state?.heat?.profile
    val selIdx = selectedIndex?.takeIf { candles.isNotEmpty() && it in candles.indices }
    val fallbackAnalysis = lastAnalysis.takeIf { lastAnalysisFor == "${state?.symbol}|${state?.interval}" }
    val isHaGold = watchSource == HA_GOLD_SOURCE

    // 京东金融账户：5 分钟内复用上次结果，避免每次重组都打上游（单次拉取约 1~2 秒）。
    val loadJdAccount: (Boolean) -> Unit = { force ->
        val stale = jdAcc == null || System.currentTimeMillis() - jdAccShownAt > 5 * 60 * 1000
        if (!jdAccLoading && (force || stale)) {
            scope.launch {
                jdAccLoading = true
                jdAccError = ""
                try {
                    jdAcc = marketApi.jdAccount()
                    jdAccShownAt = System.currentTimeMillis()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    jdAccError = marketErrorMessage(e)
                } finally {
                    jdAccLoading = false
                }
            }
        }
    }

    LaunchedEffect(isHaGold) {
        if (isHaGold) loadJdAccount(false)
    }

    // 积存金走势（/jd/history）：命中会话缓存先出图，再按 60 秒静默刷新。
    // 周期切换同理——切回已看过的周期不再走网络，避免图上先空一下再重画。
    LaunchedEffect(isHaGold, jdRange, jdTrendReload) {
        if (!isHaGold) return@LaunchedEffect
        val key = jdRange
        val cached = MiningSession.jdTrends[key]
        if (cached != null) {
            jdTrend = cached
            jdSelIdx = null
            if (System.currentTimeMillis() - cached.generatedAt < 60_000L) return@LaunchedEffect
        } else {
            jdTrendLoading = true
        }
        jdTrendError = ""
        try {
            val res = marketApi.jdHistory(range = key)
            MiningSession.jdTrends[key] = res
            if (jdRange == key) {
                jdTrend = res
                jdSelIdx = null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (jdTrend == null) jdTrendError = marketErrorMessage(e)
        } finally {
            jdTrendLoading = false
        }
    }

    // 挂单报告（/jd/orderbook）：上游一小时左右才出一张快照，
    // 有 5 分钟内的结果就直接用，避免每次进页面都空一下再重画。
    LaunchedEffect(isHaGold, jdBookReload) {
        if (!isHaGold) return@LaunchedEffect
        val cached = jdBook
        if (jdBookReload == 0 && cached != null &&
            System.currentTimeMillis() - cached.generatedAt < 300_000L
        ) return@LaunchedEffect
        if (cached == null) jdBookLoading = true
        jdBookError = ""
        try {
            jdBook = marketApi.jdOrderBook()
            jdBookSel = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (jdBook == null) jdBookError = marketErrorMessage(e)
        } finally {
            jdBookLoading = false
        }
    }

    // 交易流水分页：reset=true 从第 1 页重新取（首次展开 / 切换方向），否则追加下一页。
    val loadJdTrades: (String, Boolean) -> Unit = { side, reset ->
        if (!jdTradeLoading) {
            val nextPage = if (reset) 1 else jdTradePage + 1
            scope.launch {
                jdTradeLoading = true
                jdTradeError = ""
                try {
                    val res = marketApi.jdTrades(side = side, page = nextPage, size = 50)
                    jdTradeItems = if (reset) res.trades else jdTradeItems + res.trades
                    jdTradePage = res.page
                    jdTradeHasMore = res.hasMore
                    jdTradeSide = side
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    jdTradeError = marketErrorMessage(e)
                } finally {
                    jdTradeLoading = false
                }
            }
        }
    }

    // 量化决策：进页面先秒开（读后台定时分析的快照），之后再按周期刷新，不阻塞首屏。
    // 快照接口不触发上游抓取，代价极低；真正重算仍走 quantGold（服务端有 5 分钟缓存）。
    LaunchedEffect(isHaGold, haSnap != null) {
        if (!isHaGold) return@LaunchedEffect
        // ① 秒开：先展示后台算好的结论。
        if (quantRes == null) {
            runCatching { marketApi.quantSnapshot() }
                .onSuccess { s ->
                    val cached = s.result
                    if (cached != null && cached.decision.action.isNotBlank()) {
                        quantRes = cached
                        quantAsOfMs = s.asOfMs
                    }
                }
        }
        // ② 之后每 45 秒拉一次快照；比本地更旧就不覆盖。
        while (true) {
            delay(QUANT_SNAPSHOT_POLL_MS)
            val got = runCatching { marketApi.quantSnapshot() }.getOrNull() ?: continue
            val fresh = got.result ?: continue
            if (got.asOfMs <= quantAsOfMs) continue
            if (fresh.decision.action.isBlank()) continue
            quantRes = fresh
            quantAsOfMs = got.asOfMs
        }
    }

    // 后台一直没算过（比如服务刚重启/未开提醒）时的兜底：按需现场算一次。
    LaunchedEffect(isHaGold, haSnap != null) {
        val snap = haSnap
        if (!(isHaGold && snap != null && quantRes == null && !quantLoading)) return@LaunchedEffect
        delay(QUANT_SNAPSHOT_WAIT_MS)
        if (quantRes != null) return@LaunchedEffect
        quantLoading = true
        quantError = ""
        try {
            quantRes = marketApi.quantGold(haGoldAiInput(snap))
            quantAsOfMs = System.currentTimeMillis()
            quantAsOfMs = System.currentTimeMillis()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            quantError = quantErrorMessage(e)
        } finally {
            quantLoading = false
        }
    }

    val showOverview = pane == WatchPane.Overview
    val showAnalysis = pane == WatchPane.Analysis
    val showTrades = pane == WatchPane.Trades
    val showHoldings = pane == WatchPane.Holdings

    // 交易记录二级页：进入即拉第一页（概览页不再内嵌交易列表，避免进页面白等）。
    LaunchedEffect(showTrades, isHaGold) {
        if (showTrades && isHaGold && jdTradeItems.isEmpty() && !jdTradeLoading) {
            loadJdTrades("", true)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // ---------- 顶部行情头（仅概览）----------
        // 二级页不重复整块行情头，改由 GoldWatchDetailScreen 顶部渲染一行紧凑价格条，把屏幕留给明细。
        if (showOverview) {
        SkSurface(contentPadding = PaddingValues(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                if (isHaGold) state?.name ?: HA_GOLD_NAME else state?.name ?: symbol,
                                style = t.title,
                                color = p.textHi,
                                maxLines = 1,
                            )
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .background(p.accent.copy(alpha = 0.16f))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text(state?.interval ?: interval, style = t.label, color = p.accentInk)
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (isHaGold) "${HA_GOLD_ENTITY_ID} · HA 传感器 · ${HA_GOLD_UNIT}"
                            else "${state?.symbol ?: symbol} · 币安 U 本位永续公开行情",
                            style = t.sub,
                            color = p.textLow,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    SmallAction("设置", onClick = {
                        sheetError = ""
                        editSource = watchSource
                        editSymbol = symbol
                        editInterval = interval
                        editFlow = flowOn
                        editHeat = heatOn
                        editAlertOn = DataMiningPrefs.marketAlertEnabled(context)
                        editAlertAI = DataMiningPrefs.marketAlertAINotify(context)
                        editUpper = DataMiningPrefs.marketAlertUpper(context)?.let(::fmtPrice) ?: ""
                        editLower = DataMiningPrefs.marketAlertLower(context)?.let(::fmtPrice) ?: ""
                        editGrams = DataMiningPrefs.haGoldHoldingsGrams(context)?.let(::fmtPrice) ?: ""
                        editCost = DataMiningPrefs.haGoldCostPrice(context)?.let(::fmtPrice) ?: ""
                        editHaUpper = DataMiningPrefs.haGoldAlertUpper(context)?.let(::fmtPrice) ?: ""
                        editHaLower = DataMiningPrefs.haGoldAlertLower(context)?.let(::fmtPrice) ?: ""
                        settingsOpen = true
                    })
                }

                if (state != null) {
                    val s = state!!
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(fmtPrice(s.price), style = t.display, color = p.textHi)
                        if (isHaGold) {
                            Spacer(Modifier.width(4.dp))
                            Text(HA_GOLD_UNIT, style = t.sub, color = p.textLow, modifier = Modifier.padding(bottom = 6.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.padding(bottom = 4.dp)) {
                            val up = s.changePct >= 0
                            Text(
                                if (isHaGold) {
                                    val amt = haSnap?.changeAmount?.let { " (${formatHaSigned(it)})" }.orEmpty()
                                    "涨跌 ${fmtPct(s.changePct)}$amt"
                                } else {
                                    "本周期 ${fmtPct(s.changePct)}"
                                },
                                style = t.sub.copy(fontWeight = FontWeight.SemiBold),
                                color = if (up) p.err else p.ok,
                            )
                            s.change24hPct?.let { c24 ->
                                Text("24h ${fmtPct(c24)}", style = t.sub, color = if (c24 >= 0) p.err else p.ok)
                            }
                        }
                    }
                    if (isHaGold) {
                        Text(
                            "HA 更新 ${fmtTime(s.priceTimeMs, "MM-dd HH:mm")} · 昨收 ${haSnap?.prevClose?.let(::fmtPrice) ?: "--"} · 下方走势取自京东金融实时报价",
                            style = t.sub,
                            color = p.textLow,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        val formingT = s.forming?.t ?: bars.lastOrNull()?.t?.plus(s.intervalSec)
                        if (formingT != null) {
                            val remain = ((formingT + s.intervalSec) * 1000 - nowMs).coerceAtLeast(0L) / 1000
                            val mm = remain / 60
                            val ss = remain % 60
                            val nextFunding = s.orderflow?.futures?.nextFundingTimeMs?.let { String.format(Locale.ROOT, " · 下次资金费 %s", fmtTime(it, "HH:mm")) }.orEmpty()
                            Text(
                                "距本根收盘 %02d:%02d · 已收盘 ${bars.size} 根$nextFunding".format(mm, ss),
                                style = t.sub,
                                color = p.textLow,
                            )
                        }
                    }
                    if (s.warnings.isNotEmpty()) {
                        Text(
                            s.warnings.joinToString("；"),
                            style = t.sub,
                            color = p.warn,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        Text(
                            if (isHaGold) "正在读取 HA 积存金数据与历史…" else "正在获取币安行情…",
                            style = t.sub,
                            color = p.textMid,
                        )
                    }
                }
                if (error.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (state == null) "行情加载失败：$error" else "刷新失败：$error（保留上次数据）",
                            style = t.sub,
                            color = p.err,
                            modifier = Modifier.weight(1f),
                        )
                        if (state == null) {
                            Spacer(Modifier.width(8.dp))
                            SmallAction("重试", onClick = { reloadKey++ })
                        }
                    }
                }
                if (alertBanner.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                            .background(p.accent.copy(alpha = 0.12f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(alertBanner, style = t.sub, color = p.accentInk, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "关闭",
                            style = t.sub.copy(fontWeight = FontWeight.SemiBold),
                            color = p.textMid,
                            modifier = Modifier.clickable { alertBanner = "" },
                        )
                    }
                }
                Text(
                    if (isHaGold) {
                        "现价来自 Home Assistant 传感器，走势图取自京东金融积存金实时报价；仅作行情分析与提醒，不构成投资建议，也不会自动下单。"
                    } else {
                        "数据来自币安公开接口，仅作行情分析与提醒，不构成投资建议，也不会自动下单。"
                    },
                    style = t.sub,
                    color = p.textLow,
                )
            }
        }
        }

        // ---------- 积存金：京东金融报价走势（复刻京东 App 积存金页的走势图与持仓概览） ----------
        // 走势直接用京东「价格趋势」接口的真实报价，不再用 HA 历史状态聚合。
        if (showOverview && isHaGold) {
            JdGoldTrendCard(
                range = jdRange,
                trend = jdTrend,
                loading = jdTrendLoading,
                error = jdTrendError,
                selectedIndex = jdSelIdx,
                onSelect = { jdSelIdx = it },
                onRange = { next ->
                    if (next != jdRange) {
                        jdRange = next
                        jdSelIdx = null
                    }
                },
                onRetry = {
                    MiningSession.jdTrends.remove(jdRange)
                    jdTrendReload++
                },
                onOpenSettings = { settingsOpen = true },
            )
            JdOrderBookCard(
                book = jdBook,
                loading = jdBookLoading,
                error = jdBookError,
                selectedIndex = jdBookSel,
                onSelect = { jdBookSel = it },
                onRetry = { jdBookReload++ },
            )
            JdHoldingOverviewCard(
                acc = jdAcc,
                loading = jdAccLoading,
                error = jdAccError,
                onRefresh = { loadJdAccount(true) },
            )
        }

        // ---------- 概览：三类复盘的入口（明细各自进二级页，不在一屏堆叠） ----------
        if (showOverview && isHaGold) {
            WatchPaneEntries(
                quant = quantRes,
                quantLoading = quantLoading,
                acc = jdAcc,
                accLoading = jdAccLoading,
                snap = haSnap,
                onOpen = onOpenPane,
            )
        }

        // ---------- HA 积存金：持仓参考（只分析提醒，不提供交易） ----------
        if (showHoldings && isHaGold && haSnap?.hasHoldings == true) {
            val snap = haSnap!!
            SkSurface(contentPadding = PaddingValues(16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("持仓参考（仅分析）", style = t.rowTitle, color = p.textHi)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        snap.holdingsGrams?.let {
                            MiniKv("持有克重", "${fmtPrice(it)} 克", Modifier.weight(1f))
                        } ?: MiniKv("持有克重", "未填写", Modifier.weight(1f))
                        snap.holdingsValue?.let {
                            MiniKv("当前市值", "${fmtPrice(it)} 元", Modifier.weight(1f))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        snap.costPrice?.let {
                            MiniKv("成本均价", "${fmtPrice(it)} 元/克", Modifier.weight(1f))
                        } ?: MiniKv("成本均价", "未填写", Modifier.weight(1f))
                        val pnl = snap.profit
                        if (pnl != null) {
                            val color = if (pnl >= 0) p.err else p.ok
                            Column(Modifier.weight(1f)) {
                                Text("浮动盈亏", style = t.sub, color = p.textLow)
                                Text(
                                    "${formatHaSigned(pnl)} 元 (${fmtPct(snap.profitPct ?: 0.0)})",
                                    style = t.body.copy(fontWeight = FontWeight.SemiBold),
                                    color = color,
                                )
                            }
                        } else {
                            MiniKv("浮动盈亏", "需同时填写克重与成本", Modifier.weight(1f))
                        }
                    }
                    Text("持仓数据保存在本机设置中，仅用于展示与 AI 风险提示，不会执行任何买卖或自动交易。", style = t.sub, color = p.textLow)
                }
            }
        }

        // ---------- HA 积存金：黄金价格对比（XAUUSDT / 黄金T+D） ----------
        if (showAnalysis && isHaGold && haSnap != null) {
            val cmpHolder = haSnap!!
            val cmp = cmpHolder.comparison
            if (cmp.hasComparison) {
                ExportableBlock(key = "compare", title = "黄金价格对比") {
                SkSurface(contentPadding = PaddingValues(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("黄金价格对比（仅参考）", style = t.rowTitle, color = p.textHi)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (cmp.goldTdPrice != null) {
                                val diff = cmp.spreadVsTd
                                Column(Modifier.weight(1f)) {
                                    Text("黄金T+D（HA）", style = t.sub, color = p.textLow)
                                    Text("${fmtPrice(cmp.goldTdPrice)} 元/克", style = t.body, color = p.textHi)
                                    if (diff != null) {
                                        Text(
                                            "价差 ${formatHaSigned(diff)} 元/克 (${fmtPct(cmp.spreadVsTdPct ?: 0.0)})",
                                            style = t.sub,
                                            color = if (diff >= 0) p.err else p.ok,
                                        )
                                    }
                                    cmp.goldTdChangePct?.let {
                                        Text("涨跌 ${fmtPct(it)}", style = t.sub, color = if (it >= 0) p.err else p.ok)
                                    }
                                }
                            }
                            if (cmp.xauPrice != null) {
                                Column(Modifier.weight(1f)) {
                                    Text("XAUUSDT", style = t.sub, color = p.textLow)
                                    val chg = cmp.xauChangePct?.let { " (${fmtPct(it)})" }.orEmpty()
                                    Text("${fmtPrice(cmp.xauPrice)} 美元/盎司$chg", style = t.body, color = p.textHi)
                                    val cny = cmp.xauCnyPerGram
                                    if (cny != null) {
                                        Text(
                                            "折算 ${fmtPrice(cny)} 元/克（汇率 ${String.format(Locale.ROOT, "%.4f", cmp.impliedUsdCny ?: 0.0)}）",
                                            style = t.sub,
                                            color = p.textMid,
                                        )
                                        val diff = cmp.spreadVsXauCny
                                        if (diff != null) {
                                            Text(
                                                "价差 ${formatHaSigned(diff)} 元/克 (${fmtPct(cmp.spreadVsXauPct ?: 0.0)})",
                                                style = t.sub,
                                                color = if (diff >= 0) p.err else p.ok,
                                            )
                                        }
                                    } else {
                                        Text(
                                            "缺少 HA 伦敦金/黄金T+D，暂仅比较走势",
                                            style = t.sub,
                                            color = p.textLow,
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            "价差由公开行情与 HA 传感器换算得出，换算汇率由 HA 伦敦金与黄金T+D 推算，仅作参考，不构成交易建议。",
                            style = t.sub,
                            color = p.textLow,
                        )
                    }
                }
                }
            }
        }

        // ---------- 京东金融实盘账户（直接读 /jd/account，不依赖量化链路） ----------
        if (showHoldings && isHaGold) {
            JdAccountCard(
                section = JdCardSection.Holdings,
                acc = jdAcc,
                loading = jdAccLoading,
                error = jdAccError,
                soldOnly = jdSoldOnly,
                onToggleSoldOnly = { jdSoldOnly = !jdSoldOnly },
                tradeSide = jdTradeSide,
                tradeItems = jdTradeItems,
                tradeHasMore = jdTradeHasMore,
                tradeLoading = jdTradeLoading,
                tradeError = jdTradeError,
                onLoadTrades = loadJdTrades,
                onRefresh = { loadJdAccount(true) },
            )
        }

        if (showTrades && isHaGold) {
            JdAccountCard(
                section = JdCardSection.Trades,
                acc = jdAcc,
                loading = jdAccLoading,
                error = jdAccError,
                soldOnly = jdSoldOnly,
                onToggleSoldOnly = { jdSoldOnly = !jdSoldOnly },
                tradeSide = jdTradeSide,
                tradeItems = jdTradeItems,
                tradeHasMore = jdTradeHasMore,
                tradeLoading = jdTradeLoading,
                tradeError = jdTradeError,
                onLoadTrades = loadJdTrades,
                onRefresh = { loadJdAccount(true) },
            )
            GoldTradeFlowCard(quant = quantRes, loading = quantLoading, error = quantError)
        }

        // ---------- HA 积存金：量化决策（币安×积存金，服务端确定性计算） ----------
        if (showAnalysis && isHaGold && haSnap != null) {
            ExportableBlock(key = "quant", title = "量化决策结论") {
            GoldQuantCard(
                res = quantRes,
                loading = quantLoading,
                error = quantError,
                onRefresh = {
                    if (!quantLoading) {
                        val snap = haSnap
                        if (snap != null) {
                            scope.launch {
                                quantLoading = true
                                quantError = ""
                                try {
                                    quantRes = marketApi.quantGold(haGoldAiInput(snap), refresh = true)
                                    quantAsOfMs = System.currentTimeMillis()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    quantError = quantErrorMessage(e)
                                } finally {
                                    quantLoading = false
                                }
                            }
                        }
                    }
                },
            )
            }
            // 跨市场与盘口：把挂单/期货/ETF/交易时段的融合依据摊开，紧跟在结论卡之后。
            ExportableBlock(key = "ctx", title = "跨市场与盘口") {
                GoldMarketContextCard(res = quantRes, loading = quantLoading, error = quantError)
            }
            // 假设与风险：单独成卡、整卡可点，避免深层嵌套区域点不动的问题。
            ExportableBlock(key = "assume", title = "假设与风险") {
                GoldAssumptionCard(
                    res = quantRes,
                    expanded = quantExpanded,
                    onToggleExpand = { quantExpanded = !quantExpanded },
                )
            }
            // 量化报告明细：同样独立成卡，折叠入口落在卡片头部这一层（已验证可点）。
            ExportableBlock(key = "report", title = "量化报告明细") {
                GoldQuantReportCard(report = quantRes?.report, onPublish = { openCreatorDialog(it) })
            }
        }
        // 创作者中心发布确认弹窗（标题可改；存草稿 / 发布二选一）
        creatorDialog?.let { cd ->
            CreatorPublishDialog(
                state = cd,
                onDismiss = { creatorDialog = null },
                onConfirm = { title, bodyText, asDraft -> confirmCreatorPublish(title, bodyText, asDraft) },
            )
        }
        if (showAnalysis) Box(
            Modifier.onGloballyPositioned { coords ->
                onAnchorPositioned(coords.positionInRoot().y + coords.size.height)
            },
        ) {
            ExportableBlock(key = "ai", title = "AI 盘面分析") {
            AiAnalysisCard(
                ai = state?.ai,
                fallback = fallbackAnalysis,
                starting = aiStarting,
                error = aiError,
                onAnalyze = {
                    if (!aiStarting) {
                        scope.launch {
                            aiStarting = true
                            aiError = ""
                            try {
                                val job = if (isHaGold) {
                                    val snap = haSnap
                                    if (snap == null) {
                                        aiError = "积存金行情尚未加载完成，请稍后再试"
                                        return@launch
                                    }
                                    marketApi.analyzeHAGold(haGoldAiInput(snap))
                                } else {
                                    marketApi.analyze(symbol, interval)
                                }
                                val cur = state
                                if (cur != null) state = cur.copy(ai = job)
                                haSnap?.let { haSnap = it.copy(market = it.market.copy(ai = job)) }
                                alertBanner = ""
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                aiError = marketErrorMessage(e)
                            } finally {
                                aiStarting = false
                            }
                        }
                    }
                },
            )
            }
        }

        // 积存金有京东实盘报价时，主图由 JdGoldTrendCard 承担；
        // 京东凭证未配置 / 接口不可用时才回落到 HA 历史聚合 K 线，保证不出现空白页。
        val jdChartReady = isHaGold &&
            ((jdTrend?.points?.size ?: 0) >= 2 || (jdTrend?.bars?.size ?: 0) >= 2)
        if (showOverview && candles.isNotEmpty() && !jdChartReady) {
            SkSurface(contentPadding = PaddingValues(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (isHaGold) "${state?.interval ?: interval} 走势（HA 历史聚合）" else "${state?.interval ?: interval} K 线",
                            style = t.rowTitle,
                            color = p.textHi,
                            modifier = Modifier.weight(1f),
                        )
                        if (heatOn && !isHaGold) {
                            SkChip("热力", showHeat, { showHeat = !showHeat })
                            Spacer(Modifier.width(6.dp))
                            SkChip("量分布", showVP, { showVP = !showVP })
                        }
                    }
                    Text(
                        if (isHaGold) {
                            "MA5 黄 / MA10 蓝 · 开高低收由 HA 历史状态按周期聚合；无逐笔成交量，量柱为价格变动强度近似"
                        } else {
                            "MA5 黄 / MA10 蓝 · 热力：青=买盘 红=卖盘 · 量分布：POC 金线 / 虚线价值区"
                        },
                        style = t.sub,
                        color = p.textLow,
                        maxLines = 2,
                    )
                    MarketCandleChart(
                        candles = candles,
                        heat = if (!isHaGold && heatOn && showHeat) activeHeat else null,
                        profile = if (!isHaGold && showHeat && showVP) profile else null,
                        intervalSec = state?.intervalSec ?: 900L,
                        selectedIndex = selIdx,
                        onSelect = { selectedIndex = it },
                        upColor = p.err,
                        downColor = p.ok,
                        gridColor = p.textMid,
                        ma5Color = p.warn,
                        ma10Color = p.info,
                        pocColor = Color(0xFFFFC857),
                        modifier = Modifier.height(320.dp),
                    )
                    if (selIdx != null) {
                        val c = candles[selIdx]
                        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                        Text(
                            "${fmt.format(Date(c.t * 1000))}  开 ${fmtPrice(c.open)}  高 ${fmtPrice(c.high)}  低 ${fmtPrice(c.low)}  收 ${fmtPrice(c.close)}  量 ${fmtCompact(c.volume)}",
                            style = t.sub,
                            color = p.textMid,
                            maxLines = 2,
                        )
                    } else {
                        Text("点击 K 线可查看单根开高低收与成交量", style = t.sub, color = p.textLow)
                    }
                    state?.indicators?.let { ind ->
                        IndicatorGrid(ind, p.ok, p.warn)
                    }
                }
            }
        }

        // ---------- 大周期参考 ----------
        val bigCandles = remember(state) {
            state?.bigBars.orEmpty().map { Candle(it.t, it.open, it.high, it.low, it.close, it.volume) }
        }
        if (showOverview && bigCandles.size >= 2) {
            val bigPoints = bigCandles.map { ChartPoint(it.t * 1000, it.close) }
            val bigEma = DataMiningEngine.movingAverage(bigCandles, 20)
            val bigSel = h1Selected?.coerceIn(0, bigPoints.lastIndex)
            val bi = state?.bigIndicators
            SkSurface(contentPadding = PaddingValues(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("大周期 ${state?.bigInterval.orEmpty()} 参考", style = t.rowTitle, color = p.textHi, modifier = Modifier.weight(1f))
                        if (bi != null) {
                            Text("${bi.marketCycle} · EMA20 ${fmtPrice(bi.ema20)}", style = t.sub, color = p.textMid)
                        }
                    }
                    InteractiveLineChart(
                        points = bigPoints,
                        lineColor = p.accentInk,
                        gridColor = p.textMid,
                        selectedIndex = bigSel,
                        onSelect = { h1Selected = it },
                        height = 126.dp,
                        extraLines = listOf(bigEma to p.warn.copy(alpha = 0.85f)),
                    )
                    if (bigSel != null) {
                        val c = bigCandles[bigSel]
                        Text(
                            "${fmtTime(c.t * 1000)}  收盘 ${fmtPrice(c.close)}  高 ${fmtPrice(c.high)}  低 ${fmtPrice(c.low)}",
                            style = t.sub,
                            color = p.textMid,
                        )
                    } else if (bi != null) {
                        Text(
                            "支撑 ${fmtPrice(bi.support)} · 阻力 ${fmtPrice(bi.resistance)} · ATR14 ${fmtPrice(bi.atr)}",
                            style = t.sub,
                            color = p.textLow,
                        )
                    }
                }
            }
        }

        // ---------- 订单流与期权（HA 积存金无合约/期权数据，不展示） ----------
        if (showOverview && !isHaGold) {
            if (flowOn && state?.orderflow != null) {
                OrderflowCard(state!!)
            } else if (!flowOn) {
                SkSurface(contentPadding = PaddingValues(14.dp)) {
                    Text("已关闭订单流/期权数据；可在右上角「设置」中开启。", style = t.sub, color = p.textLow)
                }
            }
        }

        // ---------- 热力图与成交量分布说明 ----------
        if (showOverview && !isHaGold && heatOn) {
            HeatProfileCard(heat = activeHeat, profile = profile)
        }
    }

    // ---------- 设置弹层（独立 Dialog 窗口，避免嵌套在外层 verticalScroll 中触发无限高度测量崩溃）----------
    if (settingsOpen) {
        Dialog(
            onDismissRequest = { settingsOpen = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
                // 由 GlassSheet 内部 BackHandler 处理返回键，避免 Dialog 与页面同时消费导致退出应用。
                dismissOnBackPress = false,
            ),
        ) {
            GlassSheet(
                title = "看盘设置",
                onDismissRequest = { settingsOpen = false },
                scrollableContent = true,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SkSectionLabel("看盘来源")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SkChip("币安合约", editSource != HA_GOLD_SOURCE, {
                            editSource = "binance"
                            sheetError = ""
                        })
                        SkChip("HA 积存金", editSource == HA_GOLD_SOURCE, {
                            editSource = HA_GOLD_SOURCE
                            sheetError = ""
                        })
                    }
                    if (editSource == HA_GOLD_SOURCE) {
                        Text(
                            "$HA_GOLD_NAME · $HA_GOLD_ENTITY_ID · $HA_GOLD_UNIT（来自 Home Assistant）",
                            style = t.sub,
                            color = p.textMid,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        SkSectionLabel("交易品种（币安 U 本位永续）")
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            presets.forEach { (sym, name) ->
                                SkChip("$name $sym", editSymbol == sym, { editSymbol = sym })
                            }
                        }
                        MarketInput(
                            value = editSymbol,
                            onValueChange = { v ->
                                editSymbol = v.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.take(20)
                                if (sheetError.isNotBlank()) sheetError = ""
                            },
                            placeholder = "自定义代码，如 XAUUSDT / BTCUSDT",
                            keyboardType = KeyboardType.Text,
                        )
                    }
                    SkSectionLabel("K 线 / 走势周期")
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        intervals.forEach { iv ->
                            SkChip(iv, editInterval == iv, { editInterval = iv })
                        }
                    }
                    if (editSource == HA_GOLD_SOURCE) {
                        SkSectionLabel("持仓参考（仅分析，不下单）")
                        MarketInput(
                            value = editGrams,
                            onValueChange = { v ->
                                editGrams = v.filter { it.isDigit() || it == '.' }.take(16)
                                if (sheetError.isNotBlank()) sheetError = ""
                            },
                            placeholder = "持有克重（克，可留空）",
                            keyboardType = KeyboardType.Decimal,
                        )
                        MarketInput(
                            value = editCost,
                            onValueChange = { v ->
                                editCost = v.filter { it.isDigit() || it == '.' }.take(16)
                                if (sheetError.isNotBlank()) sheetError = ""
                            },
                            placeholder = "成本均价（元/克，可留空）",
                            keyboardType = KeyboardType.Decimal,
                        )
                        Text(
                            "持仓信息仅保存在本机，用于展示、AI 风险提示与提醒，不会执行任何买卖或自动交易。",
                            style = t.sub,
                            color = p.textLow,
                        )
                    } else {
                        SettingSwitchRow("订单流 / 期权辅助", "展示持仓量、主动买卖比、资金费率与币安期权结构", editFlow) { editFlow = it }
                        SettingSwitchRow("挂单热力图 / 成交量分布", "图上叠加订单簿热力与 72h 成交量分布", editHeat) { editHeat = it }
                    }

                    SkSectionLabel("预警通知")
                    SettingSwitchRow("启用本地预警", "价格到价或 AI 分析完成时发送系统通知", editAlertOn) { editAlertOn = it }
                    if (editAlertOn) {
                        SettingSwitchRow("AI 分析完成时通知", "分析任务完成后弹出一条通知", editAlertAI) { editAlertAI = it }
                        if (editSource == HA_GOLD_SOURCE) {
                            MarketInput(
                                value = editHaUpper,
                                onValueChange = { v ->
                                    editHaUpper = v.filter { it.isDigit() || it == '.' }.take(16)
                                    if (sheetError.isNotBlank()) sheetError = ""
                                },
                                placeholder = "上方预警价（元/克，可留空）",
                                keyboardType = KeyboardType.Decimal,
                            )
                            MarketInput(
                                value = editHaLower,
                                onValueChange = { v ->
                                    editHaLower = v.filter { it.isDigit() || it == '.' }.take(16)
                                    if (sheetError.isNotBlank()) sheetError = ""
                                },
                                placeholder = "下方预警价（元/克，可留空）",
                                keyboardType = KeyboardType.Decimal,
                            )
                        } else {
                            MarketInput(
                                value = editUpper,
                                onValueChange = { v ->
                                    editUpper = v.filter { it.isDigit() || it == '.' }.take(16)
                                    if (sheetError.isNotBlank()) sheetError = ""
                                },
                                placeholder = "上方预警价（可留空）",
                                keyboardType = KeyboardType.Decimal,
                            )
                            MarketInput(
                                value = editLower,
                                onValueChange = { v ->
                                    editLower = v.filter { it.isDigit() || it == '.' }.take(16)
                                    if (sheetError.isNotBlank()) sheetError = ""
                                },
                                placeholder = "下方预警价（可留空）",
                                keyboardType = KeyboardType.Decimal,
                            )
                        }
                        Text(
                            "仅在打开本应用并停留在看盘页时轮询触发；通知只做提醒，不包含任何下单入口。",
                            style = t.sub,
                            color = p.textLow,
                        )
                    }
                    if (editSource == HA_GOLD_SOURCE) {
                        SkSectionLabel("服务端智能监控（HA 通知）")
                        SettingSwitchRow(
                            "启用后端积存金监控",
                            "服务端持续轮询 HA 积存金，复用 App 同一套量化决策；除技术面关键节点外，还会按京东实盘持仓克重/成本计算止盈①②③、硬止损、保本与移动止盈，触发后经 HA 推送手机/手表，并由 App 直接推送到手环（App 关闭也生效）",
                            editBackendMonitor,
                        ) { checked ->
                            editBackendMonitor = checked
                            monitorError = ""
                            monitorNotice = ""
                            monitorLoading = true
                            scope.launch {
                                val iv = editInterval.trim().ifBlank { "15m" }
                                runCatching { marketApi.updateMonitor(checked, HA_GOLD_SYMBOL, iv) }
                                    .onSuccess { st ->
                                        monitorStatus = st
                                        editBackendMonitor = st.config.enabled
                                        monitorNotice = if (checked) "已启用后端监控" else "已停用后端监控"
                                    }
                                    .onFailure { e ->
                                        editBackendMonitor = !checked
                                        monitorError = "更新后端监控失败：${marketErrorMessage(e)}"
                                    }
                                monitorLoading = false
                            }
                        }
                        if (monitorLoading) {
                            Text("正在同步后端监控状态…", style = t.sub, color = p.textLow)
                        }
                        monitorNotice.takeIf { it.isNotBlank() }?.let {
                            Text(it, style = t.sub, color = p.ok)
                        }
                        monitorError.takeIf { it.isNotBlank() }?.let {
                            Text(it, style = t.sub, color = p.err)
                        }
                        monitorStatus?.let { st ->
                            val d = st.decision
                            val lines = buildList {
                                add(if (st.config.enabled) "后端监控已启用（全局共享，不按账号隔离）" else "后端监控未启用")
                                if (st.notifyTargets.isNotEmpty()) {
                                    add("HA 通知通道：${st.notifyTargets.joinToString("、")}")
                                }
                                if (st.lastCheckError.isNotBlank()) add("最近检查失败：${st.lastCheckError}")
                                if (st.decisionError.isNotBlank()) add("分析刷新失败：${st.decisionError}")
                                if (d != null) {
                                    add("量化评分 ${d.score}/${d.scoreMax} · ${d.action}")
                                    if (d.buyZone.size >= 2) {
                                        add("买入区 ${fmtPrice(d.buyZone[0])}–${fmtPrice(d.buyZone[1])} · 止损 ${fmtPrice(d.stopLoss)}")
                                    }
                                    add("止盈 ${fmtPrice(d.takeProfit1)} / ${fmtPrice(d.takeProfit2)} / ${fmtPrice(d.takeProfit3)} · 突破 ${fmtPrice(d.breakoutTrigger)}")
                                }
                                st.positionPlan?.let { pp ->
                                    add("实盘持仓 ${pp.holdingsGrams} 克 · 成本 ${fmtPrice(pp.costPrice)} · 浮动 ${pp.floatingPnlPct}%")
                                    add("实盘止盈 ${fmtPrice(pp.takeProfit1)} / ${fmtPrice(pp.takeProfit2)} / ${fmtPrice(pp.takeProfit3)}（${pp.takeProfit1Pct}% / ${pp.takeProfit2Pct}% / ${pp.takeProfit3Pct}%）")
                                    val stopKind = when (pp.effectiveStopKind) {
                                        "breakeven" -> "保本止损"
                                        "trailing" -> "移动止盈"
                                        else -> "硬止损"
                                    }
                                    add("实盘止损 ${fmtPrice(pp.stopLoss)}（-${pp.stopLossPct}%）· 当前生效：$stopKind ${fmtPrice(pp.effectiveStop)}")
                                }
                                st.lastAlerts.firstOrNull()?.let { a ->
                                    add("最近提醒：${fmtTime(a.atMs)} ${a.title}")
                                }
                            }
                            Text(lines.joinToString("\n"), style = t.sub, color = p.textMid)
                            if (st.config.enabled) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    SmallAction(if (monitorLoading) "刷新中…" else "立即刷新分析", {
                                        if (!monitorLoading) {
                                            monitorLoading = true
                                            monitorError = ""
                                            monitorNotice = ""
                                            scope.launch {
                                                runCatching { marketApi.refreshMonitor() }
                                                    .onSuccess { monitorNotice = "已触发分析刷新，稍后重新打开设置查看" }
                                                    .onFailure { e -> monitorError = "刷新失败：${marketErrorMessage(e)}" }
                                                monitorLoading = false
                                            }
                                        }
                                    })
                                    SmallAction("发送 HA 测试通知", {
                                        if (!monitorLoading) {
                                            monitorLoading = true
                                            monitorError = ""
                                            monitorNotice = ""
                                            scope.launch {
                                                runCatching { marketApi.testMonitorNotify() }
                                                    .onSuccess { res ->
                                                        monitorNotice = if (res.ok) {
                                                            "测试通知已发送：${res.channels.joinToString("、")}"
                                                        } else {
                                                            "测试通知未送达：${res.errors.joinToString("；").ifBlank { "未发现可用通知服务" }}"
                                                        }
                                                    }
                                                    .onFailure { e -> monitorError = "发送测试通知失败：${marketErrorMessage(e)}" }
                                                monitorLoading = false
                                            }
                                        }
                                    })
                                }
                            }
                            Text(
                                "后端监控只做分析与提醒，不包含任何下单或自动交易；实际买卖请以银行报价为准。",
                                style = t.sub,
                                color = p.textLow,
                            )
                        }
                    }
                    if (sheetError.isNotBlank()) {
                        Text(sheetError, style = t.sub, color = p.err)
                    }
                    Spacer(Modifier.height(4.dp))
                    SkButton("应用并刷新", onClick = applySettings@{
                        val isHaEdit = editSource == HA_GOLD_SOURCE
                        val iv = editInterval.trim().ifBlank { "15m" }
                        var sym = symbol
                        if (!isHaEdit) {
                            sym = editSymbol.trim().uppercase()
                                .filter { it in 'A'..'Z' || it in '0'..'9' }
                                .take(20)
                            if (sym.length < 3 || sym.none { it in 'A'..'Z' }) {
                                sheetError = "品种代码格式不正确，请输入类似 XAUUSDT 的代码"
                                return@applySettings
                            }
                        }
                        val grams = editGrams.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
                        val cost = editCost.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
                        if (isHaEdit) {
                            if (editGrams.isNotBlank() && (grams == null || grams <= 0.0 || grams.isNaN() || grams.isInfinite())) {
                                sheetError = "持有克重格式不正确，请输入大于 0 的数字"
                                return@applySettings
                            }
                            if (editCost.isNotBlank() && (cost == null || cost <= 0.0 || cost.isNaN() || cost.isInfinite())) {
                                sheetError = "成本均价格式不正确，请输入大于 0 的数字"
                                return@applySettings
                            }
                            if (cost != null && grams == null) {
                                sheetError = "填写成本均价时请同时填写持有克重"
                                return@applySettings
                            }
                        }
                        val upperText = if (isHaEdit) editHaUpper else editUpper
                        val lowerText = if (isHaEdit) editHaLower else editLower
                        val upper = upperText.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
                        val lower = lowerText.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
                        if (editAlertOn) {
                            if (upperText.isNotBlank() && (upper == null || upper <= 0.0 || upper.isNaN() || upper.isInfinite())) {
                                sheetError = "上方预警价格式不正确，请输入大于 0 的数字"
                                return@applySettings
                            }
                            if (lowerText.isNotBlank() && (lower == null || lower <= 0.0 || lower.isNaN() || lower.isInfinite())) {
                                sheetError = "下方预警价格式不正确，请输入大于 0 的数字"
                                return@applySettings
                            }
                            if (upper != null && lower != null && upper <= lower) {
                                sheetError = "上方预警价需要高于下方预警价"
                                return@applySettings
                            }
                        }
                        val saved = runCatching {
                            DataMiningPrefs.setMarketWatchSource(context, editSource)
                            DataMiningPrefs.setMarketWatchInterval(context, iv)
                            DataMiningPrefs.setMarketAlertEnabled(context, editAlertOn)
                            DataMiningPrefs.setMarketAlertAINotify(context, editAlertAI)
                            if (isHaEdit) {
                                DataMiningPrefs.setHaGoldHoldingsGrams(context, grams)
                                DataMiningPrefs.setHaGoldCostPrice(context, cost)
                                DataMiningPrefs.setHaGoldAlertUpper(context, upper)
                                DataMiningPrefs.setHaGoldAlertLower(context, lower)
                                DataMiningPrefs.setHaGoldAlertLastState(context, "")
                            } else {
                                DataMiningPrefs.setMarketWatchSymbol(context, sym)
                                DataMiningPrefs.setMarketWatchFlow(context, editFlow)
                                DataMiningPrefs.setMarketWatchHeat(context, editHeat)
                                DataMiningPrefs.setMarketAlertUpper(context, upper)
                                DataMiningPrefs.setMarketAlertLower(context, lower)
                                DataMiningPrefs.setMarketAlertLastState(context, "")
                            }
                        }
                        if (saved.isFailure) {
                            sheetError = "保存设置失败：${saved.exceptionOrNull()?.message ?: "未知错误"}"
                            return@applySettings
                        }
                        // 本地周期变化时同步给已启用的后端监控（全局配置，不按账号隔离）。
                        if (isHaEdit && editBackendMonitor) {
                            scope.launch {
                                runCatching { marketApi.updateMonitor(true, HA_GOLD_SYMBOL, iv) }
                                    .onSuccess { monitorStatus = it }
                            }
                        }
                        val dataChanged = editSource != watchSource || (!isHaEdit && sym != symbol) || iv != interval
                        watchSource = editSource
                        if (!isHaEdit) symbol = sym
                        interval = iv
                        if (!isHaEdit) {
                            flowOn = editFlow
                            heatOn = editHeat
                        }
                        sheetError = ""
                        if (dataChanged) {
                            // 来源/品种/周期切换属于主动导航：清空旧快照并回到顶部，重置锚点。
                            anchor.job?.cancel()
                            anchor.pendingDelta = 0f
                            anchor.baselineY = null
                            state = null
                            haSnap = null
                            heat = null
                            selectedIndex = null
                            h1Selected = null
                            alertBanner = ""
                            lastAnalysisFor = ""
                            scope.launch {
                                runCatching { scrollState.scrollTo(0) }
                            }
                        }
                        settingsOpen = false
                    })
                }
            }
        }
    }
}

private fun checkMarketPriceAlert(context: Context, s: MarketStateDto, onAlert: (String) -> Unit) {
    if (!DataMiningPrefs.marketAlertEnabled(context)) return
    val price = s.price
    if (price <= 0.0) return
    val upper = DataMiningPrefs.marketAlertUpper(context)
    val lower = DataMiningPrefs.marketAlertLower(context)
    val key = "${s.symbol}|${s.interval}"
    val side = when {
        upper != null && price >= upper -> "upper"
        lower != null && price <= lower -> "lower"
        else -> ""
    }
    val lastState = DataMiningPrefs.marketAlertLastState(context)
    if (side.isEmpty()) {
        if (lastState.endsWith("|$key")) DataMiningPrefs.setMarketAlertLastState(context, "")
        return
    }
    val tag = "$side|$key"
    val now = System.currentTimeMillis()
    val cooldownOk = now - DataMiningPrefs.marketAlertLastSentAt(context) >= ALERT_COOLDOWN_MS
    if (lastState == tag && !cooldownOk) return
    DataMiningPrefs.setMarketAlertLastState(context, tag)
    DataMiningPrefs.setMarketAlertLastSentAt(context, now)
    val target = if (side == "upper") upper else lower
    val title = "${s.symbol} 到价提醒"
    val body = "现价 ${fmtPrice(price)} 已${if (side == "upper") "触及上方" else "触及下方"}预警价 ${fmtPrice(target ?: 0.0)}（${s.interval}）"
    NotificationService.showMarketAlert(context, title, body)
    onAlert(body)
}

private fun checkHaGoldPriceAlert(context: Context, price: Double, onAlert: (String) -> Unit) {
    if (!DataMiningPrefs.marketAlertEnabled(context)) return
    if (price <= 0.0 || price.isNaN() || price.isInfinite()) return
    val upper = DataMiningPrefs.haGoldAlertUpper(context)
    val lower = DataMiningPrefs.haGoldAlertLower(context)
    if (upper == null && lower == null) return
    val side = when {
        upper != null && price >= upper -> "upper"
        lower != null && price <= lower -> "lower"
        else -> ""
    }
    val lastState = DataMiningPrefs.haGoldAlertLastState(context)
    if (side.isEmpty()) {
        if (lastState.isNotEmpty()) DataMiningPrefs.setHaGoldAlertLastState(context, "")
        return
    }
    val now = System.currentTimeMillis()
    val cooldownOk = now - DataMiningPrefs.haGoldAlertLastSentAt(context) >= ALERT_COOLDOWN_MS
    if (lastState == side && !cooldownOk) return
    DataMiningPrefs.setHaGoldAlertLastState(context, side)
    DataMiningPrefs.setHaGoldAlertLastSentAt(context, now)
    val target = if (side == "upper") upper else lower
    val title = "$HA_GOLD_NAME 到价提醒"
    val body = "现价 ${fmtPrice(price)} 元/克 已${if (side == "upper") "触及上方" else "触及下方"}预警价 ${fmtPrice(target ?: 0.0)} 元/克"
    runCatching { NotificationService.showMarketAlert(context, title, body) }
    onAlert(body)
}

@Composable
private fun IndicatorGrid(ind: MarketIndicatorsDto, downColor: Color, warnColor: Color) {
    val t = SkType
    val p = LocalPalette.current
    val cycleColor = when {
        ind.marketCycle.contains("上涨") -> p.err
        ind.marketCycle.contains("下跌") -> p.ok
        else -> p.textHi
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SkStat("市场周期", ind.marketCycle, Modifier.weight(1f), tone = cycleColor)
            SkStat("支撑 / 阻力", "${fmtPrice(ind.support)} / ${fmtPrice(ind.resistance)}", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SkStat("ATR14", fmtPrice(ind.atr), Modifier.weight(1f), sub = "波动 ${String.format(Locale.ROOT, "%.2f%%", ind.volatilityPct)}", tone = warnColor)
            SkStat("EMA20", fmtPrice(ind.ema20), Modifier.weight(1f), sub = "MA5 ${fmtPrice(ind.ma5)} · MA10 ${fmtPrice(ind.ma10)}")
        }
        Text(
            "指标基于已收盘 K 线计算，仅作分析参考",
            style = t.sub,
            color = p.textLow,
        )
    }
}

@Composable
private fun AiAnalysisCard(
    ai: MarketAIStateDto?,
    fallback: MarketAIAnalysisDto?,
    starting: Boolean,
    error: String,
    onAnalyze: () -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    val running = starting || ai?.status == "running"
    val a = if (running) (ai?.analysis ?: fallback) else ai?.analysis
    val showingFallback = running && ai?.analysis == null && fallback != null
    SkSurface(contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("AI 盘面分析", style = t.title, color = p.textHi)
                    Text(
                        when {
                            running -> if (fallback != null) "正在重新分析…" else "分析中，请稍候…"
                            ai?.status == "done" -> "最近完成 ${if (ai.finishedAtMs > 0) fmtTime(ai.finishedAtMs, "HH:mm") else ""}"
                            ai?.status == "error" -> "上次分析失败"
                            else -> "基于 K 线、订单流、期权与成交量分布生成解读"
                        },
                        style = t.sub,
                        color = p.textLow,
                    )
                }
                SkButton(
                    text = when {
                        running -> "分析中"
                        ai?.status == "done" -> "重新分析"
                        else -> "AI 分析"
                    },
                    onClick = onAnalyze,
                    modifier = Modifier.width(112.dp),
                    style = SkButtonStyle.Secondary,
                    enabled = !running,
                    loading = running,
                    fillWidth = false,
                )
            }
            if (error.isNotBlank()) {
                Text(error, style = t.sub, color = p.err)
                Text("可检查：服务器网络是否可访问币安、是否已在「设置 → AI」配置 API Key 与模型。", style = t.sub, color = p.textLow)
            }
            if (ai?.status == "error" && ai.error.isNotBlank()) {
                Text("分析失败：${ai.error}", style = t.sub, color = p.err)
                Text("请在「设置 → AI」确认 API Key、模型名称与网络可用性后重试。", style = t.sub, color = p.textLow)
            }
            if (running) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Text(
                        if (fallback != null) "正在重新分析，下方暂保留上一次结果…"
                        else "模型正在读取行情快照并生成结构化分析（通常需要十余秒）…",
                        style = t.sub,
                        color = p.textMid,
                    )
                }
            }
            if (a != null && (ai?.status == "done" || running)) {
                if (showingFallback) {
                    Text("新分析进行中，完成前继续展示上一次结果。", style = t.sub, color = p.textLow)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (a.cycle.isNotBlank()) InfoPill(a.cycle, p.accentInk)
                    if (a.bias.isNotBlank()) InfoPill(a.bias, if (a.bias.contains("多")) p.err else if (a.bias.contains("空")) p.ok else p.textMid)
                    if (a.action.isNotBlank()) InfoPill(a.action, p.textMid)
                }
                if (!a.parsed) {
                    Text(
                        "模型返回格式异常，以下为原始输出；可点击「重新分析」重试。",
                        style = t.sub,
                        color = p.warn,
                    )
                }
                if (a.summary.isNotBlank()) {
                    Text(a.summary, style = t.body, color = p.textHi)
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MiniKv("支撑", a.support?.let(::fmtPrice) ?: "-", Modifier.weight(1f))
                        MiniKv("阻力", a.resistance?.let(::fmtPrice) ?: "-", Modifier.weight(1f))
                        MiniKv("入场参考", a.entryZone?.let(::fmtPrice) ?: "-", Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MiniKv("止损参考", a.stopLoss?.let(::fmtPrice) ?: "-", Modifier.weight(1f), p.ok)
                        MiniKv("止盈1", a.takeProfit1?.let(::fmtPrice) ?: "-", Modifier.weight(1f), p.err)
                        MiniKv("止盈2", a.takeProfit2?.let(::fmtPrice) ?: "-", Modifier.weight(1f), p.err)
                    }
                    if (a.riskReward != null) {
                        Text("参考盈亏比 ${String.format(Locale.ROOT, "%.2f", a.riskReward)}", style = t.sub, color = p.textMid)
                    }
                }
                if (a.scenarios.isNotEmpty()) {
                    Text("情景推演", style = t.label, color = p.textLow)
                    a.scenarios.take(3).forEach { line ->
                        Text("• $line", style = t.sub, color = p.textMid)
                    }
                }
                if (a.risks.isNotEmpty()) {
                    Text("风险提示", style = t.label, color = p.textLow)
                    a.risks.take(3).forEach { line ->
                        Text("• $line", style = t.sub, color = p.warn)
                    }
                }
                Text(ai?.disclaimer?.ifBlank { AI_DISCLAIMER } ?: AI_DISCLAIMER, style = t.sub, color = p.textLow)
            } else if (!running && ai?.status != "error" && error.isBlank()) {
                Text(
                    "点击「AI 分析」，系统会把当前主/大周期 K 线、技术指标、订单流/期权与成交量分布摘要发送给已配置的 AI 模型，返回周期、方向倾向、关键价位与情景推演。",
                    style = t.sub,
                    color = p.textLow,
                )
                Text(AI_DISCLAIMER, style = t.sub, color = p.textLow)
            }
        }
    }
}

@Composable
private fun OrderflowCard(state: MarketStateDto) {
    val p = LocalPalette.current
    val t = SkType
    val of = state.orderflow ?: return
    val f = of.futures
    SkSurface(contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("订单流与期权结构", style = t.title, color = p.textHi, modifier = Modifier.weight(1f))
                Text("币安公开衍生品数据", style = t.sub, color = p.textLow)
            }
            if (of.warnings.isNotEmpty()) {
                Text(
                    of.warnings.joinToString("；"),
                    style = t.sub,
                    color = p.warn,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SkStat(
                    "持仓量 OI",
                    f.oi?.let(::fmtCompact) ?: "-",
                    Modifier.weight(1f),
                    sub = f.oiChangePct?.let { String.format(Locale.ROOT, "样本变化 %+.2f%%", it) } ?: "数据缺失",
                    tone = when {
                        f.oiChangePct == null -> p.textMid
                        f.oiChangePct!! >= 0 -> p.err
                        else -> p.ok
                    },
                )
                SkStat(
                    "主动买卖比",
                    f.takerRatio?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "-",
                    Modifier.weight(1f),
                    sub = if (f.buyVol != null && f.sellVol != null) "买 ${fmtCompact(f.buyVol!!)} / 卖 ${fmtCompact(f.sellVol!!)}" else "数据缺失",
                    tone = when {
                        f.takerRatio == null -> p.textMid
                        f.takerRatio!! >= 1 -> p.err
                        else -> p.ok
                    },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SkStat(
                    "账户多空比",
                    f.accountRatio?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "-",
                    Modifier.weight(1f),
                    sub = if (f.longFraction != null && f.shortFraction != null) {
                        String.format(Locale.ROOT, "多 %.1f%% / 空 %.1f%%", f.longFraction!! * 100, f.shortFraction!! * 100)
                    } else "数据缺失",
                )
                SkStat(
                    "资金费率",
                    f.fundingRate?.let { String.format(Locale.ROOT, "%+.4f%%", it * 100) } ?: "-",
                    Modifier.weight(1f),
                    sub = f.nextFundingTimeMs?.let { "下次 ${fmtTime(it, "HH:mm")}" } ?: "数据缺失",
                    tone = when {
                        f.fundingRate == null -> p.textMid
                        f.fundingRate!! >= 0 -> p.err
                        else -> p.ok
                    },
                )
            }

            if (of.options.expiries.isEmpty()) {
                Text(
                    if (of.options.missing.contains("options.unmapped")) "该品种暂不支持币安期权数据，仅展示永续合约结构。"
                    else "暂未获取到币安期权到期数据。",
                    style = t.sub,
                    color = p.textLow,
                )
            } else {
                SkSectionLabel("币安期权（${of.options.underlying}）")
                of.options.expiries.take(2).forEach { exp -> OptionExpiryBlock(exp, of.options.indexPrice) }
            }
            Text(
                "衍生品数据为中性结构参考，不推断交易方向；仅作分析与提醒。",
                style = t.sub,
                color = p.textLow,
            )
        }
    }
}

@Composable
private fun OptionExpiryBlock(exp: MarketOptionExpiryDto, indexPrice: Double?) {
    val p = LocalPalette.current
    val t = SkType
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
            .background(Sk.surfaceHigh())
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${exp.expiry} 到期", style = t.rowTitle, color = p.textHi, modifier = Modifier.weight(1f))
            Text(
                String.format(Locale.ROOT, "余 %.1f 小时", exp.hoursToExpiry),
                style = t.sub,
                color = p.textLow,
            )
        }
        if (indexPrice != null) {
            Text("期权指数价 ${fmtPrice(indexPrice)}", style = t.sub, color = p.textLow)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MiniKv("看涨OI峰", fmtOptPrice(exp.callWall), Modifier.weight(1f), p.err)
            MiniKv("看跌OI峰", fmtOptPrice(exp.putWall), Modifier.weight(1f), p.ok)
            MiniKv("Max Pain", fmtOptPrice(exp.maxPain), Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MiniKv("持仓PCR", exp.pcrOi?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "-", Modifier.weight(1f))
            MiniKv("ATM IV", exp.atmIv?.let { String.format(Locale.ROOT, "%.1f%%", it * 100) } ?: "-", Modifier.weight(1f))
            MiniKv("RR25", exp.rr25?.let { String.format(Locale.ROOT, "%+.1f%%", it * 100) } ?: "-", Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MiniKv("Gamma峰", fmtOptPrice(exp.gammaPeakStrike), Modifier.weight(1f))
            MiniKv("看涨OI", exp.callOi?.let(::fmtCompact) ?: "-", Modifier.weight(1f))
            MiniKv("看跌OI", exp.putOi?.let(::fmtCompact) ?: "-", Modifier.weight(1f))
        }
    }
}

@Composable
private fun HeatProfileCard(heat: MarketHeatDto?, profile: MarketVolumeProfileDto?) {
    val p = LocalPalette.current
    val t = SkType
    SkSurface(contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("挂单热力图与成交量分布", style = t.title, color = p.textHi)
            if (profile != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MiniKv("POC", fmtPrice(profile.poc), Modifier.weight(1f), Color(0xFFFFC857))
                    MiniKv("VAH", fmtPrice(profile.vah), Modifier.weight(1f))
                    MiniKv("VAL", fmtPrice(profile.valPrice), Modifier.weight(1f))
                }
                Text(
                    "成交量分布：近 ${profile.hours}h 1m K 线估算（量沿高低价均摊），格子 ${fmtPrice(profile.bin)}",
                    style = t.sub,
                    color = p.textLow,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text("成交量分布正在回填 72h 1m K 线，稍后自动出现。", style = t.sub, color = p.textLow)
            }
            val cols = heat?.columns.orEmpty()
            if (cols.isEmpty()) {
                Text(
                    heat?.error?.takeIf { it.isNotBlank() } ?: "挂单热力图正在采集（约每 10 秒采样一次；币安不提供历史挂单，只能从本次服务启动后累积）。",
                    style = t.sub,
                    color = if (heat?.error.isNullOrBlank()) p.textLow else p.warn,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                val lastT = cols.last().t
                Text(
                    "挂单热力图已采集 ${fmtTime(cols.first().t * 1000, "HH:mm")} ~ ${fmtTime(lastT * 1000, "HH:mm")}（${cols.size} 列，青=买盘 红=卖盘）",
                    style = t.sub,
                    color = p.textLow,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!heat?.error.isNullOrBlank() && cols.isNotEmpty()) {
                Text(heat.error, style = t.sub, color = p.warn, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text("热力图只覆盖订单簿当前可见深度；成交量分布为估算值，非逐笔成交。", style = t.sub, color = p.textLow)
        }
    }
}

/** 积存金走势周期：与京东 App 的「实时 / 近一月 / 近半年 / 近一年 / 日K」对齐。 */
private val JD_TREND_RANGES = listOf(
    "realtime" to "实时",
    "1m" to "近一月",
    "6m" to "近半年",
    "1y" to "近一年",
    "dayk" to "日K",
)

/** 京东积存金走势卡：周期切换 + 走势图 + 最高/最低标注，数据来自 /jd/history。 */
@Composable
private fun JdGoldTrendCard(
    range: String,
    trend: JdTrendDto?,
    loading: Boolean,
    error: String,
    selectedIndex: Int?,
    onSelect: (Int?) -> Unit,
    onRange: (String) -> Unit,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    val zone = remember { ZoneId.of("Asia/Shanghai") }
    val points: List<ChartPoint> = remember(trend) {
        trend?.points.orEmpty().map { ChartPoint(it.t * 1000, it.price) }
    }
    val dayBars: List<Candle> = remember(trend) {
        trend?.bars.orEmpty().map { Candle(it.t, it.open, it.high, it.low, it.close, 0.0) }
    }
    val isDayK = range == "dayk"

    // 横轴时间窗固定到自然日：当天没走完时右侧自然留白，和京东图上「还没到的时间不画线」一致。
    val window: Pair<Long, Long> = remember(points, dayBars, range) {
        val firstMs = points.firstOrNull()?.t ?: dayBars.firstOrNull()?.let { it.t * 1000 } ?: 0L
        val lastMs = points.lastOrNull()?.t ?: dayBars.lastOrNull()?.let { it.t * 1000 } ?: 0L
        if (firstMs <= 0L) return@remember 0L to 1L
        val startDay = java.time.Instant.ofEpochMilli(firstMs).atZone(zone).toLocalDate()
        val endDay = java.time.Instant.ofEpochMilli(maxOf(lastMs, firstMs)).atZone(zone).toLocalDate()
        val start = startDay.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = when (range) {
            "realtime" -> startDay.plusDays(1)
            else -> endDay.plusDays(1)
        }.atStartOfDay(zone).toInstant().toEpochMilli()
        start to end
    }
    val highPoint = remember(trend) {
        trend?.high?.takeIf { it.price > 0 }?.let { ChartPoint(it.t * 1000, it.price) }
    }
    val lowPoint = remember(trend) {
        trend?.low?.takeIf { it.price > 0 }?.let { ChartPoint(it.t * 1000, it.price) }
    }
    // 上游周期若只返回了更短的历史（常见于刚接入、历史还没攒够），
    // 用它实际覆盖的天数提示用户，别让人以为「近一年」只有一天数据是坏了。
    val coveredDays = remember(points) {
        if (points.size < 2) 0.0 else (points.last().t - points.first().t) / 86_400_000.0
    }
    val rangeSpanPct = remember(points) {
        val first = points.firstOrNull()?.v ?: 0.0
        val last = points.lastOrNull()?.v ?: 0.0
        if (first > 0) (last / first - 1) * 100 else 0.0
    }
    val selPoint = selectedIndex?.let { points.getOrNull(it) }
    val selFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    SkSurface(contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("积存金走势", style = t.rowTitle, color = p.textHi)
                    Text("京东金融 · 民生银行报价（元/克）", style = t.sub, color = p.textLow, maxLines = 1)
                }
                SmallAction(if (loading) "刷新中…" else "刷新", onRetry)
            }

            // 周期切换：文字 tab + 底部短指示条，贴近京东那张图的分段样式
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                JD_TREND_RANGES.forEach { (key, label) ->
                    JdRangeTab(label = label, selected = key == range, modifier = Modifier.weight(1f)) { onRange(key) }
                }
            }

            when {
                isDayK && dayBars.isNotEmpty() -> MarketCandleChart(
                    candles = dayBars,
                    heat = null,
                    profile = null,
                    intervalSec = 86400L,
                    selectedIndex = null,
                    onSelect = {},
                    upColor = p.err,
                    downColor = p.ok,
                    gridColor = p.textMid,
                    ma5Color = p.warn,
                    ma10Color = p.info,
                    pocColor = Color(0xFFFFC857),
                    modifier = Modifier.height(240.dp),
                    showVolume = false,
                )

                points.size >= 2 -> JdTrendChart(
                    points = points,
                    xStart = window.first,
                    xEnd = window.second,
                    highPoint = highPoint,
                    lowPoint = lowPoint,
                    selectedIndex = selectedIndex?.takeIf { it in points.indices },
                    onSelect = { onSelect(it) },
                    lineColor = Color(0xFFE39B3C),
                    gridColor = p.textMid,
                    highBubble = p.err,
                    lowBubble = p.ok,
                    tickColor = p.textLow,
                    modifier = Modifier.height(240.dp),
                )

                loading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Text("正在读取京东金融报价走势…", style = t.sub, color = p.textMid)
                }

                error.isNotBlank() -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (error.contains("尚未配置") || error.contains("未配置")) {
                            "尚未配置京东金融凭证，配置后这里用实盘报价画图。"
                        } else {
                            "走势加载失败：$error"
                        },
                        style = t.sub,
                        color = if (error.contains("尚未配置")) p.textMid else p.err,
                        maxLines = 3,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallAction("重试", onRetry)
                        SmallAction("去配置", onOpenSettings)
                    }
                }

                else -> Text(
                    if (isDayK) "日K 需要每日收盘价，京东历史价接口当前没有返回可用数据" else "当前周期暂无报价点位",
                    style = t.sub,
                    color = p.textLow,
                )
            }

            if (selPoint != null) {
                Text(
                    "${selFmt.format(Date(selPoint.t))}  ${formatJdPrice(selPoint.v)} 元/克",
                    style = t.sub.copy(fontWeight = FontWeight.SemiBold),
                    color = p.textHi,
                )
            } else if (!isDayK && points.size >= 2) {
                Text("点击或拖动可查看任意时刻报价", style = t.sub, color = p.textLow)
            }

            if (!isDayK && trend != null) {
                Text(
                    "覆盖 ${String.format(Locale.ROOT, "%.1f", coveredDays)} 天 · ${trend.count} 点 · 首末涨跌 ${fmtPct(rangeSpanPct)} · 数据源：${trend.source.ifBlank { "京东金融积存金报价" }}",
                    style = t.sub,
                    color = p.textLow,
                    maxLines = 2,
                )
                if (coveredDays > 0 && coveredDays < expectedDays(range) * 0.5) {
                    Text(
                        "该周期上游目前只回传了约 ${String.format(Locale.ROOT, "%.1f", coveredDays)} 天报价，更早的历史京东还没给；曲线上不会凭空补点。",
                        style = t.sub,
                        color = p.textMid,
                        maxLines = 2,
                    )
                }
            }
            if (isDayK && dayBars.isNotEmpty()) {
                Text(
                    "共 ${dayBars.size} 根日K · 京东只提供每日收盘价：开=前一交易日收盘、收=当日收盘，高低为开收极值，不是交易所逐笔 OHLC",
                    style = t.sub,
                    color = p.textLow,
                    maxLines = 3,
                )
            }
        }
    }
}

/** 走势周期 tab：选中态加粗 + 底部指示条。 */
@Composable
private fun JdRangeTab(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Column(modifier.clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            label,
            style = SkType.sub.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium),
            color = if (selected) p.textHi else p.textLow,
            maxLines = 1,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        Box(
            Modifier
                .height(2.dp)
                .width(18.dp)
                .clip(CircleShape)
                .background(if (selected) Color(0xFFE39B3C) else Color.Transparent),
        )
    }
}

/**
 * 京东金融「挂单报告」卡：复刻京东 App 那张按价格档的挂单分布柱状图。
 *
 * 口径说明（写进卡里，别只放在代码注释里）：
 *  - 每根柱是一个价格档，红柱向上=该价位的买单挂单量，绿柱向下=卖单挂单量，单位克；
 *  - 数据是整点/半小时的快照（右上「更新」），不是逐笔成交，也不代表一定成交；
 *  - 卡里给的是「全市场挂单」分布，不是自己账户的挂单。
 */
@Composable
private fun JdOrderBookCard(
    book: JdOrderBookDto?,
    loading: Boolean,
    error: String,
    selectedIndex: Int?,
    onSelect: (Int?) -> Unit,
    onRetry: () -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    val levels = book?.levels.orEmpty()
    // 选中档按「裁剪后的顺序」对齐，裁剪逻辑与图内保持一致
    val windowed = remember(levels, book?.price) {
        val base = book?.price ?: 0.0
        val near = levels.filter { abs(it.price - base) <= 20.0 }
        (if (near.size >= 10) near else levels).sortedByDescending { it.price }
    }
    val sel = selectedIndex?.let { windowed.getOrNull(it) }

    SkSurface(contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("挂单报告", style = t.rowTitle, color = p.textHi)
                    Text(
                        if (book != null && book.at > 0) {
                            "更新 ${fmt.format(Date(book.at))}" + if (book.cached) " · 后端缓存快照" else ""
                        } else {
                            "全市场按价格档的挂单分布"
                        },
                        style = t.sub,
                        color = p.textLow,
                        maxLines = 1,
                    )
                }
                SmallAction(if (loading) "刷新中…" else "刷新", onRetry)
            }

            when {
                windowed.size >= 2 -> JdOrderBookChart(
                    levels = levels,
                    basePrice = book?.price ?: 0.0,
                    selectedIndex = selectedIndex,
                    onSelect = { onSelect(it) },
                    gridColor = p.textMid,
                    tickColor = p.textLow,
                    buyColor = Color(0xFFE8534E),
                    sellColor = Color(0xFF17A673),
                    modifier = Modifier.height(210.dp),
                )

                loading -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Text("正在读取京东挂单报告…", style = t.sub, color = p.textMid)
                }

                error.isNotBlank() -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("挂单报告加载失败：$error", style = t.sub, color = p.err, maxLines = 3)
                    SmallAction("重试", onRetry)
                }

                else -> Text("京东当前没有返回挂单分布数据", style = t.sub, color = p.textLow)
            }

            if (sel != null) {
                Text(
                    "${formatJdPrice(sel.price)} 元/克 · 买 " +
                        "${String.format(Locale.ROOT, "%.3f", sel.buy)} 克 · 卖 " +
                        "${String.format(Locale.ROOT, "%.3f", sel.sell)} 克",
                    style = t.sub.copy(fontWeight = FontWeight.SemiBold),
                    color = p.textHi,
                )
            } else if (windowed.size >= 2) {
                Text("点任意一根柱子可看该价位的挂单量", style = t.sub, color = p.textLow)
            }

            if (book != null && windowed.size >= 2) {
                if (book.cached) {
                    val savedAt = if (book.savedAtMs > 0) book.savedAtMs else book.at
                    Text(
                        "实时接口本次未取到，显示后端保存的最近一次快照（${fmt.format(Date(savedAt))} 拉取）。",
                        style = t.sub,
                        color = p.warn,
                        maxLines = 2,
                    )
                }
                val nearBuy = windowed.sumOf { it.buy }
                val nearSell = windowed.sumOf { it.sell }
                Text(
                    "红柱向上＝该价位买单挂单量，绿柱向下＝卖单挂单量（单位：克）。" +
                        "只画现价 ${formatJdPrice(book.price)} 上下 20 元内的档位：" +
                        "窗口内挂买合计 ${String.format(Locale.ROOT, "%.2f", nearBuy)} 克、" +
                        "挂卖合计 ${String.format(Locale.ROOT, "%.2f", nearSell)} 克。",
                    style = t.sub,
                    color = p.textLow,
                    maxLines = 4,
                )
                Text(
                    "这是全市场挂单快照（整点/半小时更新一次），不是逐笔成交，也不是你自己账户的挂单；" +
                        "挂单随时可撤，柱子只反映「有人把单子挂在哪个价位」。",
                    style = t.sub,
                    color = p.textLow,
                    maxLines = 3,
                )
            }
        }
    }
}

/**
 * 京东积存金持仓概览（复刻京东 App 顶部持仓区）。
 *
 * 只展示接口给出的实盘字段：克重、市值、整仓均价、持仓收益、累计买卖。
 * 卖出手续费在京东是实时估算值，这里按 0.4% 卖出费率折算并显式标注口径，不当成实际扣费。
 */
@Composable
private fun JdHoldingOverviewCard(
    acc: JdAccountDto?,
    loading: Boolean,
    error: String,
    onRefresh: () -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    SkSurface(contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("持仓概览", style = t.rowTitle, color = p.textHi, modifier = Modifier.weight(1f))
                SmallAction(if (loading) "读取中…" else "刷新", onRefresh)
            }
            when {
                acc == null || !acc.configured -> Text(
                    "尚未配置京东金融凭证。配置后可在这里查看真实持仓克重、整仓均价与浮盈。",
                    style = t.sub,
                    color = p.textMid,
                )

                else -> {
                    Text(fmtGram(acc.totalGram), style = t.display, color = p.textHi)
                    Text(
                        buildString {
                            append("持仓克重（克）")
                            if (kotlin.math.abs(acc.availableGram - acc.totalGram) > 0.0001) append(" · 可用 ${fmtGram(acc.availableGram)} 克")
                            if (acc.frozenGram > 0) append(" · 冻结 ${fmtGram(acc.frozenGram)} 克")
                        },
                        style = t.sub,
                        color = p.textLow,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MiniKv("市值", if (acc.marketValue > 0) "≈ ${fmtYuan(acc.marketValue)} 元" else "—", Modifier.weight(1f))
                        MiniKv(
                            "卖出手续费",
                            if (acc.marketValue > 0) "≈ ${fmtYuan(acc.marketValue * 0.004)} 元" else "—",
                            Modifier.weight(1f),
                            tone = p.textMid,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MiniKv("整仓均价", if (acc.avgCostPrice > 0) "${fmtPrice(acc.avgCostPrice)} 元/克" else "—", Modifier.weight(1f))
                        val pnl = acc.floatingPnl
                        MiniKv(
                            "持仓收益",
                            "${formatHaSigned(pnl)} 元 (${fmtPct(acc.floatingPnlRate)})",
                            Modifier.weight(1f),
                            tone = if (pnl >= 0) p.err else p.ok,
                        )
                    }
                    // 累计买卖金额位数长，单独占整行，避免被 ellipsis 截成「1,795,3…」
                    MiniKv(
                        "累计买入",
                        "${fmtGram(acc.totalBuyGram)} 克 · ${fmtYuan(acc.totalBuyAmount)} 元",
                        Modifier.fillMaxWidth(),
                    )
                    MiniKv(
                        "累计卖出",
                        "${fmtGram(acc.totalSellGram)} 克 · 到账 ${fmtYuan(acc.totalSellAmount)} 元",
                        Modifier.fillMaxWidth(),
                    )
                    Text(
                        "手续费按 0.4% 卖出费率估算，仅作参考；实际操作以京东金融为准。本页只读展示，不提供下单。",
                        style = t.sub,
                        color = p.textLow,
                        maxLines = 2,
                    )
                }
            }
            if (error.isNotBlank()) {
                Text("读取失败：$error", style = t.sub, color = p.err, maxLines = 2)
            }
        }
    }
}

/** 走势周期名义覆盖天数：用来判断上游是否「只回传了更短的历史」。 */
private fun expectedDays(range: String): Double = when (range) {
    "realtime" -> 1.0
    "1m" -> 30.0
    "6m" -> 180.0
    "1y" -> 365.0
    "dayk" -> 180.0
    else -> 30.0
}

/** 金额千分位，保留两位。 */
private fun fmtYuan(v: Double): String = String.format(Locale.ROOT, "%,.2f", v)

@Composable
private fun MiniKv(label: String, value: String, modifier: Modifier = Modifier, tone: Color? = null) {    val p = LocalPalette.current
    val t = SkType
    Column(modifier) {
        Text(label, style = t.label, color = p.textLow, maxLines = 1)
        Text(value, style = t.sub.copy(fontWeight = FontWeight.SemiBold), color = tone ?: p.textHi, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun InfoPill(text: String, color: Color) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(text, style = SkType.sub.copy(fontWeight = FontWeight.SemiBold), color = color, maxLines = 1)
    }
}

/**
 * 「假设与风险」折叠入口。
 *
 * 复用量化卡片里已验证可点的 SmallAction 芯片：此前用 Row/Box + Modifier.clickable 时，
 * 语义树标记 clickable 但点击回调从不触发（同卡「刷新」正常），故改为同一实现路径。
 */
/**
 * 假设与风险 / 参数扰动明细：独立成卡、整卡可点。
 *
 * 之前折叠入口放在量化决策卡很深的位置，实测该区域触摸事件到不了（同卡头部的「刷新」正常），
 * 因此改为单独一张卡片：整卡 onClick + 顶部行内按钮双通道，位置与「刷新」同级，触摸链路稳定。
 */
@Composable
private fun GoldAssumptionCard(
    res: GoldQuantDto?,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    if (res == null) return
    val p = LocalPalette.current
    val t = SkType
    val sen = res.paramSensitivity
    SkSurface(contentPadding = PaddingValues(16.dp)) {
        // 头部行整行可点（与同卡其他卡片头部的「刷新」同层级），不再依赖深层嵌套区域的小热区。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleExpand),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("假设与风险", style = t.rowTitle, color = p.textHi)
                Text(
                    if (expanded) {
                        "点标题行收起"
                    } else {
                        "点标题行展开 ${sen.rows.size} 组参数扰动、假设前提与风险提示"
                    },
                    style = t.sub,
                    color = p.textLow,
                )
            }
            SmallAction(if (expanded) "收起 ▲" else "展开 ▼", onToggleExpand)
        }
        if (!expanded) return@SkSurface

        if (sen.rows.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("参数扰动明细（单参数邻域）", style = t.label, color = p.textLow)
            sen.rows.forEach { row ->
                Text(
                    "· ${row.group} ${row.value}${if (row.isBase) " [基准]" else ""}：" +
                        String.format(
                            Locale.ROOT,
                            "%+.1f%% / 回撤 %.1f%% / Sharpe %.2f / %d 笔",
                            row.totalRetPct, row.maxDDPct, row.sharpe, row.trades,
                        ),
                    style = t.sub,
                    color = if (row.isBase) p.textMid else p.textLow,
                )
            }
        }
        if (res.assumptions.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("假设前提", style = t.label, color = p.textLow)
            res.assumptions.forEach { Text("· $it", style = t.sub, color = p.textLow) }
        }
        if (res.risks.isNotEmpty() || res.warnings.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("风险提示", style = t.label, color = p.textLow)
            res.risks.forEach { Text("⚠ $it", style = t.sub, color = p.warn) }
            res.warnings.forEach { Text("⚠ $it", style = t.sub, color = p.warn) }
        }
    }
}

@Composable
private fun SmallAction(text: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        modifier = Modifier
            .height(34.dp)
            .clip(CircleShape)
            .background(Sk.surfaceHigh())
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = SkType.sub.copy(fontWeight = FontWeight.SemiBold), color = p.textMid)
    }
}

@Composable
private fun SmallToggle(text: String, active: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        modifier = Modifier
            .height(34.dp)
            .clip(CircleShape)
            .background(if (active) p.accent.copy(alpha = 0.18f) else Sk.surfaceHigh())
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = SkType.sub.copy(fontWeight = FontWeight.SemiBold),
            color = if (active) p.accent else p.textMid,
        )
    }
}

@Composable
private fun SettingSwitchRow(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    val t = SkType
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = t.rowTitle, color = p.textHi)
            Text(sub, style = t.sub, color = p.textLow, maxLines = 2)
        }
        SkSwitch(checked, onChange)
    }
}

@Composable
private fun MarketInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val p = LocalPalette.current
    val t = SkType
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp)
            .background(Sk.surfaceHigh(), CircleShape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = t.body.copy(color = p.textHi),
            cursorBrush = SolidColor(p.accentInk),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, style = t.body, color = p.textLow)
                    inner()
                }
            },
        )
    }
}

/**
 * 看盘 K 线：蜡烛 + MA5/MA10 + 成交量，并在图上叠加挂单热力图与成交量分布。
 * 时间轴按 K 线时间对齐，点击可查看单根详情。
 */
@Composable
private fun MarketCandleChart(
    candles: List<Candle>,
    heat: MarketHeatDto?,
    profile: MarketVolumeProfileDto?,
    intervalSec: Long,
    selectedIndex: Int?,
    onSelect: (Int) -> Unit,
    upColor: Color,
    downColor: Color,
    gridColor: Color,
    ma5Color: Color,
    ma10Color: Color,
    pocColor: Color,
    modifier: Modifier = Modifier,
    height: Dp = 300.dp,
    // 京东积存金报价接口没有成交量，日 K 只画蜡烛与均线，不画量柱
    showVolume: Boolean = true,
) {
    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .pointerInput(candles, intervalSec) {
                detectTapGestures { pos ->
                    if (candles.isNotEmpty() && size.width > 0) {
                        val firstT = candles.first().t
                        val spanT = ((candles.last().t + intervalSec) - firstT).coerceAtLeast(1L).toDouble()
                        val tAt = firstT + (pos.x / size.width) * spanT
                        val idx = candles.indices.minByOrNull { abs((candles[it].t + intervalSec / 2.0) - tAt) } ?: 0
                        onSelect(idx)
                    }
                }
            },
    ) {
        if (candles.isEmpty()) return@Canvas
        val n = candles.size
        val plotH = if (showVolume) size.height * 0.74f else size.height * 0.96f
        val volTop = size.height * 0.83f
        val volH = size.height - volTop
        val padY = 8.dp.toPx()

        // y 轴跨度不能直接用 [low, high]：1d 这类长周期聚合后，京东积存金一天只调几次价，
        // 柱与柱之间常常只差几分甚至完全相同。跨度为 0 时所有蜡烛会塌到同一条像素线上，
        // 整张图看起来像空白。这里给 y 轴一个与价格量级挂钩的最小可视跨度（0.4%），
        // 并以 [low, high] 的中点为轴居中，保证任何波动幅度下柱子都落在绘图区中部。
        val hiRaw = candles.maxOf { it.high }
        val loRaw = candles.minOf { it.low }
        val mid = (hiRaw + loRaw) / 2.0
        val span = (hiRaw - loRaw).coerceAtLeast(
            (mid * 0.004).coerceAtLeast(1e-6),
        )
        val hi = mid + span / 2
        val lo = mid - span / 2
        val volMax = candles.maxOf { it.volume }.coerceAtLeast(1e-9)
        val firstT = candles.first().t
        val lastT = candles.last().t
        val spanT = ((lastT + intervalSec) - firstT).coerceAtLeast(1L).toDouble()

        fun xOf(t: Double): Float = ((t - firstT) / spanT).toFloat() * size.width
        fun y(v: Double): Float = padY + ((hi - v) / span).toFloat() * (plotH - padY * 1.6f)
        val plotBottom = plotH - padY * 0.6f
        val slotW = (intervalSec / spanT * size.width).toFloat()
        // 1d/4h 这类长周期柱子只有几根，槽位很宽；上限放到 18dp，避免出现一根牙签立在半屏空白里
        val bodyW = (slotW * 0.62f).coerceIn(2.dp.toPx(), 18.dp.toPx())

        // 1) 挂单热力图：按价位格子与采样列绘制，青=买盘为主，红=卖盘为主
        if (heat != null && heat.bin > 0 && heat.columns.isNotEmpty()) {
            val maxAbs = heat.columns.asSequence()
                .flatMap { it.cells.asSequence() }
                .map { abs(it.second) }
                .maxOrNull()?.coerceAtLeast(1e-9) ?: 1e-9
            val colW = max(1f, (heat.columnSec / spanT).toFloat() * size.width)
            val cellH = max(1.5f, (heat.bin / span * (plotH - padY * 1.6f)).toFloat())
            heat.columns.forEach { col ->
                val x = xOf(col.t.toDouble())
                if (x + colW < 0f || x > size.width) return@forEach
                col.cells.forEach { (idx, v) ->
                    val price = (idx + 0.5) * heat.bin
                    if (price < lo || price > hi) return@forEach
                    val cy = y(price)
                    if (cy < 0f || cy > plotBottom) return@forEach
                    val ratio = (abs(v) / maxAbs).toFloat().coerceIn(0f, 1f)
                    val color = if (v >= 0) Color(0xFF22D3EE) else Color(0xFFEF4444)
                    drawRect(
                        color = color.copy(alpha = 0.10f + 0.52f * ratio),
                        topLeft = Offset(x, cy - cellH / 2f),
                        size = Size(colW + 0.5f, cellH),
                    )
                }
            }
        }

        // 2) 成交量分布：右侧横向估算量柱 + POC/VAH/VAL
        if (profile != null && profile.rows.isNotEmpty()) {
            val maxRatio = profile.rows.maxOf { it.ratio }.coerceAtLeast(1e-9)
            profile.rows.forEach { row ->
                if (row.price < lo || row.price > hi) return@forEach
                val cy = y(row.price)
                if (cy < 0f || cy > plotBottom) return@forEach
                val w = (row.ratio / maxRatio).toFloat() * size.width * 0.24f
                drawRect(
                    color = pocColor.copy(alpha = 0.13f),
                    topLeft = Offset(size.width - w, cy - 1.5f),
                    size = Size(w, 3f),
                )
            }
            val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
            fun hLine(price: Double, color: Color, dashed: Boolean) {
                if (price <= 0.0 || price < lo || price > hi) return
                val cy = y(price)
                drawLine(
                    color = color,
                    start = Offset(0f, cy),
                    end = Offset(size.width, cy),
                    strokeWidth = if (dashed) 1f else 1.4.dp.toPx(),
                    pathEffect = if (dashed) dash else null,
                )
            }
            hLine(profile.poc, pocColor, dashed = false)
            hLine(profile.vah, gridColor.copy(alpha = 0.55f), dashed = true)
            hLine(profile.valPrice, gridColor.copy(alpha = 0.55f), dashed = true)
        }

        // 3) 网格与成交量分隔
        for (g in 0..3) {
            val gy = padY + (plotH - padY * 1.6f) * g / 3f
            drawLine(gridColor.copy(alpha = 0.13f), Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
        }
        if (showVolume) {
            drawLine(gridColor.copy(alpha = 0.16f), Offset(0f, volTop - 4.dp.toPx()), Offset(size.width, volTop - 4.dp.toPx()), strokeWidth = 1f)
        }

        // 4) K 线与量柱
        candles.forEachIndexed { i, c ->
            val up = c.close >= c.open
            val color = if (up) upColor else downColor
            val x = xOf(c.t + intervalSec / 2.0)
            drawLine(color, Offset(x, y(c.high)), Offset(x, y(c.low)), strokeWidth = 1.2.dp.toPx())
            val yo = y(c.open)
            val yc = y(c.close)
            val top = min(yo, yc)
            val bh = max(1.5.dp.toPx(), abs(yc - yo))
            drawRect(
                color = if (up) color.copy(alpha = 0.92f) else color.copy(alpha = 0.86f),
                topLeft = Offset(x - bodyW / 2f, top),
                size = Size(bodyW, bh),
            )
            if (showVolume) {
                val vh = (c.volume / volMax).toFloat() * volH
                drawRect(
                    color = color.copy(alpha = 0.40f),
                    topLeft = Offset(x - bodyW / 2f, volTop + (volH - vh)),
                    size = Size(bodyW, max(1f, vh)),
                )
            }
        }

        // 5) MA5 / MA10
        val ma5 = DataMiningEngine.movingAverage(candles, 5)
        val ma10 = DataMiningEngine.movingAverage(candles, 10)
        fun drawMa(values: List<Double?>, color: Color) {
            val path = Path()
            var started = false
            var num = 0
            var firstX = 0f
            var firstY = 0f
            values.forEachIndexed { i, v ->
                if (v != null) {
                    val x = xOf(candles[i].t + intervalSec / 2.0)
                    val py = y(v.coerceIn(lo, hi))
                    if (!started) {
                        path.moveTo(x, py)
                        firstX = x
                        firstY = py
                        started = true
                    } else {
                        path.lineTo(x, py)
                    }
                    num++
                }
            }
            if (num >= 2) {
                drawPath(path, color, style = Stroke(width = 1.2.dp.toPx()))
            } else if (num == 1) {
                // 柱子不足均线周期时只有单点，lineTo 不存在会画不出任何东西，这里落一个点占位
                drawCircle(color, radius = 1.8.dp.toPx(), center = Offset(firstX, firstY))
            }
        }
        drawMa(ma5, ma5Color)
        drawMa(ma10, ma10Color)

        // 6) 选中竖线
        if (selectedIndex != null && selectedIndex in candles.indices) {
            val sx = xOf(candles[selectedIndex].t + intervalSec / 2.0)
            drawLine(gridColor.copy(alpha = 0.35f), Offset(sx, 0f), Offset(sx, size.height), strokeWidth = 1f)
        }
    }
}

/** 由 HA 积存金快照构造上报后端的行情输入（AI 分析与量化决策共用）。 */
private fun haGoldAiInput(snap: HaGoldSnapshot): MarketHAGoldAiInput = MarketHAGoldAiInput(
    entityId = HA_GOLD_ENTITY_ID,
    name = HA_GOLD_NAME,
    unit = HA_GOLD_UNIT,
    price = snap.price,
    prevClose = snap.prevClose,
    changePct = snap.market.changePct,
    changeAmount = snap.changeAmount,
    updatedAtMs = snap.updatedAtMs,
    interval = snap.market.interval,
    bars = snap.market.bars,
    bigInterval = snap.market.bigInterval,
    bigBars = snap.market.bigBars,
    holdingsGrams = snap.holdingsGrams,
    costPrice = snap.costPrice,
    reference = snap.comparison.toAiReference(),
)

/** 账户标识脱敏：只留首 2 位与末 4 位，界面上不完整展示账号。 */
private fun maskAccountId(s: String): String {
    if (s.isBlank()) return "-"
    if (s.length <= 6) return s
    return s.take(2) + "****" + s.takeLast(4)
}

internal fun fmtGram(v: Double): String {
    val s = String.format(Locale.ROOT, "%.4f", v)
    return s.trimEnd('0').trimEnd('.')
}

/**
 * 京东金融实盘账户卡。
 *
 * 直接读 /jd/account，不经过量化链路：量化服务降级、回测失败时，账户持仓与浮盈仍然可见。
 * 账户标识只显示脱敏后的首尾位，避免在界面上完整暴露账号。
 */
/** 京东账户卡的分区：概览只放入口，明细在「交易记录」「持仓明细」二级页各自展开。 */
enum class JdCardSection { Trades, Holdings }

@Composable
private fun JdAccountCard(
    section: JdCardSection,
    acc: JdAccountDto?,
    loading: Boolean,
    error: String,
    soldOnly: Boolean,
    onToggleSoldOnly: () -> Unit,
    tradeSide: String,
    tradeItems: List<JdTradeDto>,
    tradeHasMore: Boolean,
    tradeLoading: Boolean,
    tradeError: String,
    onLoadTrades: (String, Boolean) -> Unit,
    onRefresh: () -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    val forTrades = section == JdCardSection.Trades
    SkSurface(contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (forTrades) "京东金融 · 交易记录" else "京东金融 · 持仓与账户",
                    style = t.rowTitle,
                    color = p.textHi,
                    modifier = Modifier.weight(1f),
                )
                SmallAction(if (loading) "读取中…" else "刷新", onRefresh)
            }
            if (error.isNotBlank()) {
                Text("读取账户失败：$error", style = t.sub, color = p.err)
                Text("可在「设置 → 京东金融」重新填写 Cookie 后点刷新", style = t.sub, color = p.textLow)
            }

            when {
                acc == null -> {
                    if (loading) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = p.accent, strokeWidth = 2.dp)
                            Text("正在读取账户资产与持仓…", style = t.sub, color = p.textMid)
                        }
                    } else if (error.isBlank()) {
                        Text("尚未读取账户数据，点右上角刷新", style = t.sub, color = p.textLow)
                    }
                }

                !acc.configured -> {
                    Text(
                        "尚未配置京东金融凭证。前往「设置 → 京东金融」填写 Cookie 并保存，这里会显示实盘持仓。",
                        style = t.sub,
                        color = p.textMid,
                    )
                }

                else -> {
                    if (!forTrades) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            MiniKv("持仓（克）", fmtGram(acc.totalGram), Modifier.weight(1f))
                            MiniKv("可用（克）", fmtGram(acc.availableGram), Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            MiniKv("成本均价", "¥${fmtPrice(acc.avgCostPrice)}", Modifier.weight(1f))
                            MiniKv("持仓市值", "¥${fmtCompact(acc.marketValue)}", Modifier.weight(1f))
                        }
                        val pnlColor = if (acc.floatingPnl >= 0) p.err else p.ok
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            MiniKv("浮动盈亏", "¥${fmtCompact(acc.floatingPnl)}", Modifier.weight(1f), tone = pnlColor)
                            MiniKv("收益率", fmtPct(acc.floatingPnlRate), Modifier.weight(1f), tone = pnlColor)
                        }
                        MiniKv(
                            "京东实时金价（买 / 卖）",
                            "${fmtPrice(acc.buyPrice)} / ${fmtPrice(acc.sellPrice)} 元/克",
                        )
                    }
                    if (forTrades && (acc.totalBuyGram > 0 || acc.totalSellGram > 0)) {
                        Text("累计交易（京东口径）", style = t.label, color = p.textLow)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            MiniKv("累计买入", "${fmtGram(acc.totalBuyGram)} 克", Modifier.weight(1f))
                            MiniKv("累计卖出", "${fmtGram(acc.totalSellGram)} 克", Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            MiniKv(
                                "买入均价",
                                if (acc.totalBuyGram > 0) "¥${fmtPrice(acc.totalBuyAmount / acc.totalBuyGram)}" else "-",
                                Modifier.weight(1f),
                            )
                            MiniKv(
                                "卖出均价",
                                if (acc.totalSellGram > 0) "¥${fmtPrice(acc.totalSellAmount / acc.totalSellGram)}" else "-",
                                Modifier.weight(1f),
                            )
                        }
                        val extras = buildList {
                            if (acc.totalInterestGram > 0) add("利息 ${fmtGram(acc.totalInterestGram)} 克")
                            if (acc.buyUnconfirmGram > 0) add("待确认买入 ${fmtGram(acc.buyUnconfirmGram)} 克")
                            if (acc.totalIncome != 0.0) add("累计收益 ¥${fmtCompact(acc.totalIncome)}")
                        }
                        if (extras.isNotEmpty()) {
                            Text(
                                extras.joinToString(" · ") + "（均价=金额÷克重，收益为京东口径原值）",
                                style = t.sub,
                                color = p.textLow,
                            )
                        }
                    }
                    // 逐笔成交流水：持仓接口不返回整笔卖光的订单，卖出记录只能来自交易记录接口
                    if (forTrades && (acc.trades.isNotEmpty() || tradeItems.isNotEmpty() || tradeLoading)) {
                        val source = tradeItems.ifEmpty { acc.trades }
                        // 上游会保留失败单（"实时卖金失败"），它不计入账户累计卖出，必须排除才能对账
                        val okRows = source.filter { it.success }
                        val failedCount = source.count { !it.success && (tradeSide.isEmpty() || it.side == tradeSide) }
                        val sideRows = okRows.filter { tradeSide.isEmpty() || it.side == tradeSide }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("逐笔成交", style = t.label, color = p.textLow, modifier = Modifier.weight(1f))
                            SmallAction("重新读取", { onLoadTrades(tradeSide, true) })
                        }
                        // 方向筛选：服务端按上游 tradeType 分别取，各自可独立翻页
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SmallToggle("全部", tradeSide.isEmpty()) {
                                onLoadTrades("", true)
                            }
                            SmallToggle("买入", tradeSide == "buy") {
                                onLoadTrades("buy", true)
                            }
                            SmallToggle("卖出", tradeSide == "sell") {
                                onLoadTrades("sell", true)
                            }
                        }
                        Text(
                            when (tradeSide) {
                                "buy" -> "买入 ${sideRows.size} 笔 · ${fmtGram(sideRows.sumOf { it.gram })} 克"
                                "sell" -> "卖出 ${sideRows.size} 笔 · ${fmtGram(sideRows.sumOf { it.gram })} 克"
                                else -> "共 ${okRows.size} 笔"
                            },
                            style = t.sub,
                            color = p.textLow,
                        )
                        run {
                            if (tradeLoading && tradeItems.isEmpty()) {
                                Text("正在读取交易记录…", style = t.sub, color = p.textMid)
                            }
                            sideRows.forEach { JdTradeRow(it) }
                            if (tradeError.isNotBlank()) {
                                Text("读取交易失败：$tradeError", style = t.sub, color = p.err)
                            }
                            if (tradeHasMore) {
                                SmallAction(if (tradeLoading) "加载中…" else "加载更多") {
                                    onLoadTrades(tradeSide, false)
                                }
                            }
                            if (failedCount > 0) {
                                Text(
                                    "另有 $failedCount 笔失败单（未成交易，不计入累计买入/卖出）",
                                    style = t.sub,
                                    color = p.warn,
                                )
                            }
                            Text(
                                "取自京东「交易记录」：卖出为到账净额（已扣手续费），" +
                                    "买入为支付金额；成功单逐笔合计与上方「累计买入/卖出」一致。",
                                style = t.sub,
                                color = p.textLow,
                            )
                        }
                    }

                    if (!forTrades) {
                        Text(
                            "账户 ${maskAccountId(acc.jrid)} · 积存金 ${maskAccountId(acc.goldAccount)}",
                            style = t.sub,
                            color = p.textLow,
                        )
                    }

                    if (!forTrades && acc.holdings.isNotEmpty()) {
                        val soldRows = acc.holdings.filter { it.orderGram - it.gram > 0.0001 }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (soldOnly) {
                                    "卖出记录 ${soldRows.size} 笔（部分赎回）"
                                } else {
                                    "持仓明细 ${acc.holdings.size} 笔"
                                },
                                style = t.label,
                                color = p.textLow,
                                modifier = Modifier.weight(1f),
                            )
                            if (soldRows.isNotEmpty()) {
                                SmallAction(if (soldOnly) "看持仓" else "看卖出", onToggleSoldOnly)
                            }
                        }
                        run {
                            if (soldOnly) {
                                if (soldRows.isEmpty()) {
                                    Text("没有部分赎回的持仓", style = t.sub, color = p.textLow)
                                }
                                soldRows.forEach { JdHoldingRow(it) }
                            } else {
                                acc.holdings.take(20).forEach { JdHoldingRow(it) }
                                if (acc.holdings.size > 20) {
                                    Text(
                                        "共 ${acc.holdings.size} 笔，仅显示最近 20 笔；有赎回的笔点「看卖出」筛选",
                                        style = t.sub,
                                        color = p.textLow,
                                    )
                                }
                            }
                            Text(
                                "「已卖」＝原买入−当前剩余，取自持仓接口；整笔卖完的订单上游不再返回，" +
                                    "逐笔卖出时间与成交价见上方「交易流水」。",
                                style = t.sub,
                                color = p.textLow,
                            )
                        }
                    } else if (!forTrades && !loading) {
                        Text("当前没有持仓", style = t.sub, color = p.textLow)
                    }

                    acc.warnings.forEach { Text("⚠ $it", style = t.sub, color = p.warn) }
                    if (acc.fetchedAt > 0) {
                        Text("更新于 ${fmtTime(acc.fetchedAt, "MM-dd HH:mm:ss")}", style = t.sub, color = p.textLow)
                    }
                }
            }
        }
    }
}

@Composable
private fun JdHoldingRow(h: JdHoldingDto) {
    val p = LocalPalette.current
    val t = SkType
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("买入 ¥${fmtPrice(h.buyPrice)}", style = t.sub.copy(fontWeight = FontWeight.SemiBold), color = p.textHi, modifier = Modifier.weight(1f))
            Text("${fmtGram(h.gram)} 克", style = t.sub, color = p.textHi)
        }
        val soldGram = h.orderGram - h.gram
        Text(
            "可用 ${fmtGram(h.availableGram)} 克 · 持有 ${h.holdDays.ifBlank { "-" }} 天 · ${h.createTime.ifBlank { "-" }}" +
                if (soldGram > 0.0001) {
                    " · 原买入 ${fmtGram(h.orderGram)} 克 · 已卖 ${fmtGram(soldGram)} 克" +
                        if (Math.abs(h.cumulativePnl) > 0.005) " · 该笔已实现 ¥${fmtCompact(h.cumulativePnl)}" else ""
                } else {
                    ""
                },
            style = t.sub,
            color = p.textLow,
        )
    }
}

/** 逐笔成交流水单行：卖出/买入标签 + 克重 + 成交价 + 到账/支付金额 + 时间。 */
@Composable
private fun JdTradeRow(tr: JdTradeDto) {
    val p = LocalPalette.current
    val t = SkType
    val isSell = tr.side == "sell"
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (isSell) "卖出" else "买入",
                style = t.sub.copy(fontWeight = FontWeight.SemiBold),
                color = if (isSell) p.ok else p.textHi,
            )
            Text("${fmtGram(tr.gram)} 克", style = t.sub, color = p.textHi)
            Text(
                "¥${fmtPrice(tr.price)}/克",
                style = t.sub,
                color = p.textHi,
                modifier = Modifier.weight(1f),
            )
            Text(fmtTime(tr.time, "MM-dd HH:mm"), style = t.sub, color = p.textLow)
        }
        val detail = buildString {
            append(if (isSell) "到账" else "支付")
            append(" ¥").append(fmtPrice(tr.amount))
            if (tr.fee > 0) append(" · 手续费 ¥").append(fmtPrice(tr.fee))
            if (tr.conditional) append(" · 限价单")
            if (tr.statusDesc.isNotBlank()) append(" · ").append(tr.statusDesc)
        }
        Text(detail, style = t.sub, color = p.textLow)
    }
}
/**
 * 跨市场与盘口卡：把挂单报告、沪金期货、场内黄金 ETF、交易时段四路公开数据
 * 与量化结论的加减分摆在一起，让「为什么是这个结论」看得见。
 * 四路都拿不到时只提示降级原因，不显示任何编造数值。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GoldMarketContextCard(res: GoldQuantDto?, loading: Boolean, error: String) {
    val p = LocalPalette.current
    val t = SkType
    val ctx = res?.marketContext
    if (res == null && !loading && error.isBlank()) return
    SkSurface(contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("跨市场与盘口", style = t.rowTitle, color = p.textHi, modifier = Modifier.weight(1f))
                if (ctx != null && ctx.generatedAt > 0) {
                    Text("更新 ${fmtTime(ctx.generatedAt)}", style = t.sub, color = p.textLow)
                }
            }
            when {
                ctx == null && loading -> Text("正在读取挂单、期市、ETF 与交易时段…", style = t.sub, color = p.textMid)
                ctx == null || !ctx.available -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "挂单报告、期市、场内 ETF、交易时段这次都没取到，结论只用技术面与实盘账户。",
                        style = t.sub, color = p.textMid,
                    )
                    ctx?.warnings?.take(3)?.forEach { Text("· $it", style = t.sub, color = p.warn) }
                }

                else -> {
                    val bias = ctx.bias
                    val biasTone = when {
                        bias > 0 -> p.err
                        bias < 0 -> p.ok
                        else -> p.textMid
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        InfoPill(if (bias == 0) "修正 0 分" else "修正 ${if (bias > 0) "+" else ""}$bias 分", biasTone)
                        Text(
                            res?.decision?.fuseNote?.ifBlank { ctx.fuseNote }.orEmpty()
                                .ifBlank { "技术面结论已按盘口与渠道成本做有界修正" },
                            style = t.sub, color = p.textMid, modifier = Modifier.weight(1f),
                        )
                    }
                    // 数据源标签：由后端返回，数量不定。用 FlowRow 自动换行，
                    // 避免第 4 个标签被挤出卡片右侧（曾出现「交易时段」只剩「交易」）。
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ctx.sources.forEach { InfoPill(it, p.accentInk) }
                    }

                    ctx.book?.let { b ->
                        Text(
                            "盘口挂单（京东挂单报告）" + if (b.cached) " · 后端缓存" else "",
                            style = t.label, color = p.textLow,
                        )
                        if (b.cached) {
                            Text(
                                String.format(
                                    Locale.ROOT,
                                    "实时接口本次未取到，使用后端缓存快照（快照 %s，缓存 %.0f 分钟前%s）",
                                    fmtTime(b.snapAtMs), b.cacheAgeMin,
                                    if (b.stale) "；已超时效，仅展示不计分" else "",
                                ),
                                style = t.sub, color = p.warn,
                            )
                        }
                        MiniKv(
                            "近档失衡 OBI（±2 元）",
                            String.format(Locale.ROOT, "%+.2f · %s", b.obiNear, b.biasText.ifBlank { "—" }),
                            tone = when {
                                b.obiNear >= 0.2 -> p.err
                                b.obiNear <= -0.2 -> p.ok
                                else -> p.textMid
                            },
                        )
                        MiniKv(
                            "近档买 / 卖挂单",
                            String.format(Locale.ROOT, "%.2f 克 / %.2f 克（全盘 %.2f / %.2f）", b.buyNear, b.sellNear, b.buyTotal, b.sellTotal),
                        )
                        MiniKv(
                            "微价格（成交意愿）",
                            String.format(Locale.ROOT, "%.2f 元（偏离现价 %+.2f）", b.microPrice, b.microEdge),
                        )
                        if (b.bidWall > 0 || b.askWall > 0) {
                            MiniKv(
                                "最厚挂单墙",
                                String.format(Locale.ROOT, "买 %.2f（%.2f 克）· 卖 %.2f（%.2f 克）", b.bidWall, b.bidWallVol, b.askWall, b.askWallVol),
                            )
                        }
                    }

                    ctx.basis?.takeIf { it.available }?.let { bs ->
                        Text("期现与外盘", style = t.label, color = p.textLow)
                        if (bs.futuresPrice > 0) {
                            MiniKv(
                                bs.futuresName.ifBlank { bs.futuresCode } + " 期货",
                                String.format(Locale.ROOT, "%.2f 元/克（%+.2f%%）", bs.futuresPrice, bs.futuresChangePct),
                            )
                            MiniKv(
                                "期现基差（期货 − 积存金）",
                                String.format(Locale.ROOT, "%+.2f 元/克（%.0f bp）· %s", bs.basisCny, bs.basisBps, bs.state),
                                tone = if (abs(bs.basisCny) > 3) p.warn else p.textMid,
                            )
                        }
                        if (bs.au9999Valid) {
                            MiniKv(
                                "上金所 AU9999" + if (bs.au9999Source.isNotBlank()) "（${bs.au9999Source}）" else "",
                                String.format(
                                    Locale.ROOT,
                                    "%.2f 元/克（积存金 %+.2f）%s",
                                    bs.au9999,
                                    bs.au9999VsJd,
                                    if (bs.au9999Fresh) "" else "· 定格价，仅展示",
                                ),
                                tone = if (bs.au9999Fresh) p.textMid else p.textLow,
                            )
                        }
                    }

                    ctx.etf?.takeIf { it.available }?.let { e ->
                        Text("场内黄金 ETF 参照", style = t.label, color = p.textLow)
                        MiniKv(
                            "${e.name.ifBlank { "ETF" }} ${e.code}",
                            String.format(Locale.ROOT, "%.3f 元（%+.2f%%）", e.price, e.changePct),
                        )
                        if (e.channelValid) {
                            MiniKv(
                                "渠道偏离（近 ${e.calibSamples} 日关系）",
                                String.format(Locale.ROOT, "%+.2f 元/克", e.channelSpreadCny),
                                tone = when {
                                    e.channelSpreadCny <= -1.5 -> p.err
                                    e.channelSpreadCny >= 1.5 -> p.ok
                                    else -> p.textMid
                                },
                            )
                        }
                        if (e.ret20Pct != 0.0 || e.goldRet20Pct != 0.0) {
                            MiniKv(
                                "20 日动量对比",
                                String.format(Locale.ROOT, "ETF %+.2f%% · 积存金 %+.2f%%（差 %.2f 个百分点）", e.ret20Pct, e.goldRet20Pct, e.momentumGapPct),
                            )
                        }
                    }

                    ctx.gate?.let { g ->
                        Text(g.note, style = t.sub, color = if (g.trading) p.textMid else p.warn)
                    }

                    if (ctx.biasItems.isNotEmpty()) {
                        Text("修正明细", style = t.label, color = p.textLow)
                        ctx.biasItems.forEach { item ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    when {
                                        item.delta > 0 -> "＋1"
                                        item.delta < 0 -> "－1"
                                        else -> "·"
                                    },
                                    style = t.sub.copy(fontWeight = FontWeight.Bold),
                                    color = when {
                                        item.delta > 0 -> p.err
                                        item.delta < 0 -> p.ok
                                        else -> p.textLow
                                    },
                                )
                                Text("${item.name}：${item.detail}", style = t.sub, color = p.textMid, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                    ctx.notes.forEach { Text("· $it", style = t.sub, color = p.textLow) }
                    ctx.warnings.take(3).forEach { Text("⚠ $it", style = t.sub, color = p.warn) }
                    Text(
                        "加减分上限 ±2，仓位系数最低 0.70；挂单是意向不是成交，渠道偏离是相对近期关系的偏离、不是手续费。",
                        style = t.sub, color = p.textLow,
                    )
                }
            }
        }
    }
}

@Composable
private fun GoldQuantCard(
    res: GoldQuantDto?,
    loading: Boolean,
    error: String,
    onRefresh: () -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    SkSurface(contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("量化决策（币安×积存金）", style = t.rowTitle, color = p.textHi, modifier = Modifier.weight(1f))
                SmallAction(if (loading) "计算中…" else "刷新", onRefresh)
            }
            if (res == null && loading) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = p.accent, strokeWidth = 2.dp)
                    Text("正在计算趋势、波动率、相关性与回测…", style = t.sub, color = p.textMid)
                }
            }
            if (error.isNotEmpty()) {
                Text("量化分析失败：$error", style = t.sub, color = p.err)
            }
            if (res != null) {
                val dec = res.decision
                val actionColor = when {
                    dec.action.startsWith("买入") -> p.err
                    dec.action.startsWith("持有") -> p.warn
                    else -> p.textMid
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(actionColor.copy(alpha = 0.14f))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(dec.action, style = t.body.copy(fontWeight = FontWeight.Bold), color = actionColor)
                    }
                    Text("评分 ${dec.score}/${dec.scoreMax}", style = t.sub.copy(fontWeight = FontWeight.SemiBold), color = p.textMid)
                    if (loading) {
                        CircularProgressIndicator(Modifier.size(14.dp), color = p.accent, strokeWidth = 2.dp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MiniKv("建议新仓位", String.format(Locale.ROOT, "%.0f%%", dec.newPositionPct), Modifier.weight(1f))
                    MiniKv("仓位上限（波动目标）", String.format(Locale.ROOT, "%.0f%%", dec.positionCapPct), Modifier.weight(1f))
                }
                MiniKv("买入区（元/克）", "${fmtPrice(dec.buyZoneLow)} – ${fmtPrice(dec.buyZoneHigh)}", tone = p.accent)
                Text(dec.confirmRule, style = t.sub, color = p.textLow)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MiniKv("加仓触发·站上EMA20", fmtPrice(dec.addTrigger), Modifier.weight(1f))
                    MiniKv("突破触发·近10日高", fmtPrice(dec.breakoutTrigger), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MiniKv("硬止损", fmtPrice(dec.stopLoss), Modifier.weight(1f), tone = p.ok)
                    MiniKv("止盈①", fmtPrice(dec.takeProfit1), Modifier.weight(1f), tone = p.err)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MiniKv("止盈②·40日阻力", fmtPrice(dec.takeProfit2), Modifier.weight(1f), tone = p.err)
                    MiniKv("止盈③·阻力+ATR", fmtPrice(dec.takeProfit3), Modifier.weight(1f), tone = p.err)
                }
                Text("持仓者：${dec.holderRule}", style = t.sub, color = p.textLow)

                Text("关键统计", style = t.label, color = p.textLow)
                MiniKv("趋势 / 动量", "${res.cycle} · RSI ${String.format(Locale.ROOT, "%.1f", res.rsi14)} · MACD柱 ${formatHaSigned(res.macdHist)}")
                MiniKv("均线（元/克）", "EMA20 ${fmtPrice(res.ema20)} / EMA50 ${fmtPrice(res.ema50)} / EMA200 ${fmtPrice(res.ema200)}")
                MiniKv("20日年化波动", String.format(Locale.ROOT, "%.1f%%（一年分位 %.0f%%）", res.vol20AnnPct, res.vol20Percentile1y))
                MiniKv(
                    "BTC×人民币金 30日相关",
                    String.format(Locale.ROOT, "%.2f（180日区间 %.2f ~ %.2f）", res.roll30Last, res.roll30Min180, res.roll30Max180),
                )
                MiniKv(
                    "币安风险偏好",
                    "BTC 7日 ${fmtPct(res.btcRet7dPct)} · 主动买盘 ${String.format(Locale.ROOT, "%.1f%%/%.1f%%", res.btcTaker7d * 100, res.btcTaker30d * 100)}",
                )

                Text("透明打分", style = t.label, color = p.textLow)
                res.scoreItems.forEach { item ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (item.pass) "✓" else "✗", style = t.sub.copy(fontWeight = FontWeight.Bold), color = if (item.pass) p.err else p.ok)
                        Text("${item.name}（${item.detail}）", style = t.sub, color = p.textMid)
                    }
                }

                // 京东金融实盘维度：与上面同一套分析链路，单独展示清洗质量、趋势/相关性/风险与影响权重。
                val jd = res.jd
                if (jd != null && jd.available) {
                    Text("京东金融实盘维度（核心分析数据源）", style = t.label, color = p.textLow)
                    if (jd.impact.isNotBlank()) Text(jd.impact, style = t.sub, color = p.textMid)
                    Text(
                        String.format(
                            Locale.ROOT,
                            "数据质量：%d 根日线 · 覆盖率 %.0f%% · 质量分 %.0f%% · 影响权重 %.0f%%",
                            jd.dailyBars, jd.coveragePct, jd.qualityScore * 100, jd.weightPct,
                        ),
                        style = t.sub, color = p.textLow,
                    )
                    Text(
                        String.format(
                            Locale.ROOT,
                            "趋势拟合：%s · 年化 %+.1f%% · R² %.2f · 与合成序列方向一致 %.0f%%",
                            jd.trendDirection.ifBlank { "—" }, jd.trendSlopeAnnPct, jd.trendR2, jd.agreementWithSynthPct,
                        ),
                        style = t.sub, color = if (jd.divergent) p.warn else p.textMid,
                    )
                    Text(
                        String.format(
                            Locale.ROOT,
                            "相关性校验：%d 日相关 %.2f（Spearman %.2f）· Beta %.2f · 跟踪误差 %.1f%%/年",
                            jd.corrWindow, jd.corrPearson, jd.corrSpearman, jd.beta90, jd.trackingErrorAnnPct,
                        ),
                        style = t.sub, color = p.textMid,
                    )
                    Text(
                        String.format(
                            Locale.ROOT,
                            "溢价结构：%+.2f 元/克（均值 %+.2f · Z %.2f · 历史 %.0f 分位）",
                            jd.premiumLast, jd.premiumMean, jd.premiumZ, jd.premiumPctile,
                        ),
                        style = t.sub, color = if (jd.premiumExtreme) p.warn else p.textMid,
                    )
                    Text(
                        String.format(
                            Locale.ROOT,
                            "风险因子：20 日年化波动 %.1f%%（合成序列 %.2f 倍）· 最大回撤 %.1f%% · 1 日 VaR95 %.2f%%",
                            jd.vol20AnnPct, jd.volVsSynthRatio, jd.maxDDPct, jd.var95Pct,
                        ),
                        style = t.sub, color = if (jd.riskElevated) p.warn else p.textMid,
                    )
                    if (jd.holdingsGram > 0) {
                        Text(
                            String.format(
                                Locale.ROOT,
                                "实盘持仓：%.2f 克（可用 %.2f）· 成本 %.2f · 浮盈 %+.1f%%（%+.2f 元）",
                                jd.holdingsGram, jd.availableGram, jd.costPrice, jd.floatingPnlPct, jd.floatingPnlCny,
                            ),
                            style = t.sub,
                            color = if (jd.floatingPnlPct >= 0) p.err else p.ok,
                        )
                    }
                    // 交易记录维度：逐笔成交经 FIFO 配对，给出已实现盈亏与卖出择时质量
                    jd.tradeFlow?.takeIf { it.available }?.let { tf ->
                        Text(
                            String.format(
                                Locale.ROOT,
                                "交易记录：成功 %d 笔（失败 %d）· 买入 %d 笔 %.2f 克 · 卖出 %d 笔 %.2f 克",
                                tf.totalTrades - tf.failedTrades, tf.failedTrades,
                                tf.buys, tf.buyGram, tf.sells, tf.sellGram,
                            ),
                            style = t.sub, color = p.textMid,
                        )
                        if (tf.closedLots > 0) {
                            Text(
                                String.format(
                                    Locale.ROOT,
                                    "FIFO 已实现盈亏 %+.2f 元（%+.2f%% · 配对 %.2f 克/%d 批次 · 胜率 %.0f%% · 平均持有 %.0f 天）",
                                    tf.realizedPnl, tf.realizedPnlPct, tf.closedGram, tf.closedLots,
                                    tf.winRatePct, tf.avgHoldDays,
                                ),
                                style = t.sub,
                                color = if (tf.realizedPnl >= 0) p.err else p.ok,
                            )
                        }
                        if (tf.buyAvgPrice > 0 && tf.sellAvgPrice > 0) {
                            Text(
                                String.format(
                                    Locale.ROOT,
                                    "买入均价 %.2f 元/克 · 卖出均价 %.2f 元/克（较现价 %+.2f%%）",
                                    tf.buyAvgPrice, tf.sellAvgPrice, tf.sellVsLivePct,
                                ),
                                style = t.sub, color = p.textMid,
                            )
                        }
                        if (tf.feeTotal > 0 || tf.turnoverRatio > 0) {
                            Text(
                                String.format(
                                    Locale.ROOT,
                                    "手续费 %.2f 元（占成交额 %.3f%%）· 换手率 %.2f 倍 · 近 30 天 %d 笔 / 近 90 天 %d 笔",
                                    tf.feeTotal, tf.feePct, tf.turnoverRatio, tf.recent30dTrades, tf.recent90dTrades,
                                ),
                                style = t.sub, color = p.textLow,
                            )
                        }
                        tf.notes.forEach { Text("· $it", style = t.sub, color = p.textLow) }
                    }
                    if (!jd.applied && jd.gate.isNotBlank()) Text("⚠ ${jd.gate}", style = t.sub, color = p.warn)
                    jd.keyFeatures.forEach { Text("· $it", style = t.sub, color = p.textLow) }
                    jd.suggestions.forEach { Text("→ $it", style = t.sub, color = p.accent) }
                    jd.checks.filter { !it.pass }.forEach {
                        Text("✗ ${it.name}（${it.detail}）", style = t.sub, color = p.warn)
                    }
                }

                // 因子检验/相关性/报告全文明细量大，且折叠入口在本卡深层点不动，
                // 统一挪到紧邻的独立卡「量化报告明细」，本卡只留回测摘要与统计。
                Text("因子检验、相关性与报告全文见下方「量化报告明细」卡", style = t.sub, color = p.textLow)

                Text("策略回测（固定参数·T+1·无未来函数）", style = t.label, color = p.textLow)
                val bt = res.backtestTest
                val bf = res.backtestFull
                MiniKv(
                    "样本外 ${bt.start} ~ ${bt.end}",
                    String.format(Locale.ROOT, "%+.1f%% / 回撤 %.1f%% / %d 笔", bt.totalRetPct, bt.maxDDPct, bt.trades),
                )
                MiniKv("同期买入持有", String.format(Locale.ROOT, "%+.1f%% / 回撤 %.1f%%", bt.buyHoldRetPct, bt.buyHoldDDPct))
                MiniKv(
                    "全样本 ${bf.start} ~ ${bf.end}",
                    String.format(Locale.ROOT, "%+.1f%% / 回撤 %.1f%% / Sharpe %.2f", bf.totalRetPct, bf.maxDDPct, bf.sharpe),
                )

                val wf = res.backtestWalkForward
                Text("滚动 Walk-Forward 验证（参数固定·不寻优）", style = t.label, color = p.textLow)
                if (wf.foldCount == 0) {
                    Text(wf.summary.ifBlank { "历史日线不足，未生成滚动窗口" }, style = t.sub, color = p.textLow)
                } else {
                    MiniKv(
                        "样本外 ${wf.foldCount} 窗（每窗约 ${wf.testBars} 交易日）",
                        "${wf.positiveFolds}/${wf.foldCount} 窗正收益 · ${wf.beatBuyHoldFolds}/${wf.foldCount} 窗跑赢买入持有",
                    )
                    MiniKv(
                        "窗净值首尾相接",
                        String.format(Locale.ROOT, "%+.1f%% / 回撤 %.1f%% / Sharpe %.2f / %d 笔", wf.totalRetPct, wf.maxDDPct, wf.sharpe, wf.trades),
                    )
                    MiniKv("样本外同期买入持有", String.format(Locale.ROOT, "%+.1f%% / 回撤 %.1f%%", wf.buyHoldRetPct, wf.buyHoldDDPct))
                    if (wf.summary.isNotBlank()) Text(wf.summary, style = t.sub, color = p.textMid)
                    if (wf.note.isNotBlank()) Text(wf.note, style = t.sub, color = p.textLow)
                }

                val sen = res.paramSensitivity
                Text("参数敏感性分析（单参数邻域扰动）", style = t.label, color = p.textLow)
                if (sen.rows.isEmpty()) {
                    Text("参数敏感性结果暂不可用", style = t.sub, color = p.textLow)
                } else if (sen.summary.isNotBlank()) {
                    Text(sen.summary, style = t.sub, color = p.textMid)
                }
                // 折叠明细与风险提示已移到下面的「假设与风险」独立卡，避免深层嵌套里的点击丢失。
                Text(
                    if (sen.rows.isEmpty()) {
                        "假设前提与风险提示见下方「假设与风险」卡"
                    } else {
                        "${sen.rows.size} 组参数扰动明细、假设前提与风险提示见下方「假设与风险」卡"
                    },
                    style = t.sub,
                    color = p.textLow,
                )
                Text(
                    "数据 ${fmtTime(res.asOfMs)} · ${res.goldBars} 根日线 · 溢价锚定 ${res.premiumSource.ifBlank { "—" }} ${formatHaSigned(res.premiumCnyG)} 元/克",
                    style = t.sub,
                    color = p.textLow,
                )
                Text(res.disclaimer.ifEmpty { AI_DISCLAIMER }, style = t.sub, color = p.textLow)
            }
        }
    }
}

/** 创作者中心发布确认弹窗状态。msg 非空时显示错误文案。 */
internal data class CreatorDialogState(
    val asDraft: Boolean,
    val title: String,
    val previewText: String = "",
    val previewChars: Int = 0,
    val previewBlocks: Int = 0,
    val previewAtMs: Long = 0L,
    val busy: Boolean = false,
    val msg: String = "",
)

/**
 * 发布到京东创作者中心：全屏预览 / 编辑弹窗。标题与正文均可直接修改；
 * 正文未修改时服务端沿用最近一期完整报告的 Markdown，修改后按编辑后的文字发布。
 */
@Composable
private fun CreatorPublishDialog(
    state: CreatorDialogState,
    onDismiss: () -> Unit,
    onConfirm: (title: String, bodyText: String, asDraft: Boolean) -> Unit,
) {
    val p = LocalPalette.current
    var title by remember(state.title) { mutableStateOf(state.title) }
    var body by remember(state.previewText) { mutableStateOf(state.previewText) }
    val loaded = state.previewText.isNotBlank()
    val edited = body.trim() != state.previewText.trim()
    val ready = loaded && body.isNotBlank()
    Dialog(
        onDismissRequest = { if (!state.busy) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Sk.surface().copy(alpha = 1f))
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "发布到京东创作者中心",
                        style = SkType.rowTitle,
                        color = p.textHi,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "关闭 ✕",
                        style = SkType.sub.copy(fontWeight = FontWeight.SemiBold),
                        color = if (state.busy) p.textLow else p.accent,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(enabled = !state.busy) { onDismiss() }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                Text(
                    "正文取自服务端最近一期完整量化报告，已全屏展示；可直接修改，发布时按当前文字生成文章正文，发布后可在 creator.jr.jd.com「内容管理」编辑或删除。",
                    style = SkType.sub, color = p.textMid,
                )
                MarketInput(value = title, onValueChange = { title = it }, placeholder = "文章标题")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "正文内容（可编辑）",
                        style = SkType.sub.copy(fontWeight = FontWeight.SemiBold),
                        color = p.textHi,
                        modifier = Modifier.weight(1f),
                    )
                    val meta = buildList {
                        if (state.previewChars > 0) add("${state.previewChars} 字")
                        if (state.previewBlocks > 0) add("${state.previewBlocks} 块")
                        if (state.previewAtMs > 0) add(fmtTime(state.previewAtMs, "MM-dd HH:mm"))
                    }.joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(meta, style = SkType.sub, color = p.textLow)
                    }
                }
                if (edited) {
                    Text("正文已修改，发布时将按当前编辑内容生成文章正文", style = SkType.sub, color = p.accent)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Sk.surfaceHigh())
                        .padding(12.dp),
                ) {
                    if (loaded) {
                        BasicTextField(
                            value = body,
                            onValueChange = { body = it },
                            enabled = !state.busy,
                            textStyle = SkType.body.copy(color = p.textHi),
                            cursorBrush = SolidColor(p.accentInk),
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Text("正文预览尚未加载，暂时不能发布", style = SkType.sub, color = p.textLow)
                    }
                }
                if (state.busy) Text("正在提交，请稍候…", style = SkType.sub, color = p.textLow)
                if (state.msg.isNotBlank()) Text(state.msg, style = SkType.sub, color = p.err)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CreatorDialogButton("取消", Modifier.weight(1f), disabled = state.busy) { onDismiss() }
                    CreatorDialogButton("存为草稿", Modifier.weight(1f), disabled = state.busy || !ready) {
                        onConfirm(title, body, true)
                    }
                    CreatorDialogButton("发布为文章", Modifier.weight(1f), disabled = state.busy || !ready) {
                        onConfirm(title, body, false)
                    }
                }
            }
        }
    }
}

/** 确认弹窗内的简易操作按钮（与 MarketInput 同风格）。 */
@Composable
private fun CreatorDialogButton(
    text: String,
    modifier: Modifier = Modifier,
    disabled: Boolean = false,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Sk.surfaceHigh())
            .then(if (disabled) Modifier else Modifier.clickable(onClick = onClick))
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text,
            style = SkType.sub.copy(fontWeight = FontWeight.SemiBold),
            color = if (disabled) p.textLow else p.accent,
        )
    }
}

/** 创作者中心接口错误 → 面向用户文案（服务端 code 已是业务错误分类）。 */
private fun creatorErrorText(e: Throwable): String {
    if (e is ApiException.Server) {
        return when (e.code) {
            "not_configured" -> "尚未配置创作者中心 Cookie：请在「设置 → 接口与密钥 → 京东创作者中心」保存后重试"
            "credential_expired" -> "创作者中心登录态已失效：请重新抓取 creator.jr.jd.com 的 Cookie 并保存"
            "no_report" -> "暂无可发布的量化报告：请先在「积存金监控」触发一次分析"
            "title_exists" -> "已存在同名文章：请修改标题后重试"
            "too_many_requests" -> "操作过于频繁：请一分钟后再试"
            "upstream_error" -> "创作者中心返回错误：" + e.msg
            else -> e.msg
        }
    }
    if (e is ApiException) return e.friendly()
    return e.message ?: "发布失败"
}
