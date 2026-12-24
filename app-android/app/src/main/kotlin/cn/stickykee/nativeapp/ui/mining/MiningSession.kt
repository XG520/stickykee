package cn.stickykee.nativeapp.ui.mining

import androidx.compose.runtime.mutableStateOf
import cn.stickykee.nativeapp.common.api.GoldQuantDto
import cn.stickykee.nativeapp.common.api.JdAccountDto
import cn.stickykee.nativeapp.common.api.JdOrderBookDto
import cn.stickykee.nativeapp.common.api.JdTradeDto
import cn.stickykee.nativeapp.common.api.JdTrendDto
import cn.stickykee.nativeapp.common.api.MarketAIAnalysisDto
import cn.stickykee.nativeapp.common.api.MarketHeatDto
import cn.stickykee.nativeapp.common.api.MarketStateDto
import java.util.concurrent.ConcurrentHashMap

/**
 * 实盘看盘的分区：概览只留行情与图表，分析/交易/持仓各自进二级页。
 * key 用于跨进程的二级页路由参数（[cn.stickykee.nativeapp.ui.nav.Detail.GoldWatch]），
 * 不要依赖 enum 序号，避免后续插入分区导致历史路由错位。
 */
enum class WatchPane(val key: String, val title: String) {
    Overview("overview", "实盘看盘"),
    Analysis("analysis", "分析结论"),
    Trades("trades", "交易记录"),
    Holdings("holdings", "持仓明细"),
    ;

    companion object {
        fun of(key: String?): WatchPane = entries.firstOrNull { it.key == key } ?: Overview
    }
}

/**
 * 数据分析页的进程级会话缓存。
 *
 * 项目没有 ViewModel：页面靠 `Detail` 栈的栈顶渲染，离开组合树后 `remember` 全部销毁，
 * 于是每次进入都要重新拉行情/账户/AI，观感上就是「每次点进去都在重新加载」。
 * 这里把展示态提升为进程级 Compose 状态，页面用 `by MiningSession.xxx` 直接委托：
 *  - 重进先用上次结果出画面，`LaunchedEffect` 仍在后台按 3 秒轮询刷新（stale-while-revalidate）；
 *  - 概览页与二级页共享同一份状态，进二级页不再触发全量重载；
 *  - 只存展示态，不存请求参数（品种/周期等仍以 DataMiningPrefs 为准，用户改设置立即生效）。
 */
object MiningSession {
    /** 数据分析底栏当前分区（0 实时数据 / 1 趋势分析 / 2 行情K线 / 3 实盘看盘）。 */
    val tab = mutableStateOf(0)

    // ---------- 实盘看盘：行情与图表 ----------
    val haSnap = mutableStateOf<HaGoldSnapshot?>(null)
    val marketState = mutableStateOf<MarketStateDto?>(null)
    val heat = mutableStateOf<MarketHeatDto?>(null)
    val loading = mutableStateOf(true)
    val error = mutableStateOf("")

    // ---------- 量化决策 ----------
    val quantRes = mutableStateOf<GoldQuantDto?>(null)
    /** quantRes 的产出时刻（服务端 as_of_ms）；后台快照比它新才覆盖。 */
    val quantAsOfMs = mutableStateOf(0L)
    val quantLoading = mutableStateOf(false)
    val quantError = mutableStateOf("")
    val quantExpanded = mutableStateOf(false)

    // ---------- 京东金融实盘账户 ----------
    val jdAcc = mutableStateOf<JdAccountDto?>(null)
    val jdAccLoading = mutableStateOf(false)
    val jdAccError = mutableStateOf("")
    val jdAccShownAt = mutableStateOf(0L)
    val jdSoldOnly = mutableStateOf(false)

    // ---------- 逐笔交易流水（分页） ----------
    val jdTradeSide = mutableStateOf("")
    val jdTradeItems = mutableStateOf<List<JdTradeDto>>(emptyList())
    val jdTradePage = mutableStateOf(0)
    val jdTradeHasMore = mutableStateOf(false)
    val jdTradeLoading = mutableStateOf(false)
    val jdTradeError = mutableStateOf("")

    // ---------- AI 盘面分析：最近一次成功结果（重新分析期间继续展示，避免卡片高度跳动） ----------
    val lastAnalysis = mutableStateOf<MarketAIAnalysisDto?>(null)
    val lastAnalysisFor = mutableStateOf("")
    val lastAnalysisKey = mutableStateOf("")

    /** 行情数据的落地时间，用于在页头标注「上次更新」。 */
    val marketUpdatedAt = mutableStateOf(0L)

    /** 实盘看盘页的滚动位置：从二级页返回 / 重进页面时回到原处，不跳回顶部。 */
    val watchScroll = mutableStateOf(0)

    /** 币安品种与周期目录：进程内只取一次，重进页面直接用上次结果。 */
    val symbolPresets = mutableStateOf<List<Pair<String, String>>>(emptyList())
    val symbolIntervals = mutableStateOf<List<String>>(emptyList())

    /** 图表参数：重进页面保持上次的区间与品种，不用重新点一遍。 */
    val sensorRangeIdx = mutableStateOf(0)
    val klineRangeIdx = mutableStateOf(0)
    val klineAssetId = mutableStateOf("")

    // ---------- 积存金：京东金融走势（/jd/history） ----------
    /** 当前走势周期：realtime / 1m / 6m / 1y / dayk，重进页面保持上次选择。 */
    val jdRange = mutableStateOf("realtime")
    /** 已拉到的走势：按周期缓存，切回来直接出图，不用再等一轮往返。 */
    val jdTrends = ConcurrentHashMap<String, JdTrendDto>()
    /** 当前正在展示的走势（切换周期时先从 [jdTrends] 命中，命中不到才走网络）。 */
    val jdTrend = mutableStateOf<JdTrendDto?>(null)
    val jdTrendLoading = mutableStateOf(false)
    val jdTrendError = mutableStateOf("")
    /** 走势图选中的点位下标。 */
    val jdSelIdx = mutableStateOf<Int?>(null)

    // ---------- 积存金：挂单报告（/jd/orderbook，免登录） ----------
    /** 最近一张挂单报告快照：常驻会话，返回/重进直接出图。 */
    val jdOrderBook = mutableStateOf<JdOrderBookDto?>(null)
    val jdOrderBookLoading = mutableStateOf(false)
    val jdOrderBookError = mutableStateOf("")
    /** 挂单图上选中的价格档下标。 */
    val jdOrderBookSel = mutableStateOf<Int?>(null)

    // ---------- 趋势分析 / 行情K线 的图表数据 ----------
    // 图表数据以「数据源 + 区间」为键常驻内存：进入页面即预热，切分区 / 返回 / 重进都不再转圈，
    // 命中后仍在后台按 [CHART_CACHE_TTL_MS] 静默刷新（stale-while-revalidate）。
    // 写入可能来自预热协程，用并发容器避免与页面读取互相踩踏。
    val sensorCharts = ConcurrentHashMap<String, SensorChartCache>()
    val klineCharts = ConcurrentHashMap<String, KlineChartCache>()
}

/** 图表缓存的静默刷新周期：命中后这段时间内不再请求 HA 历史。 */
internal const val CHART_CACHE_TTL_MS = 60_000L

internal fun sensorChartKey(sourceId: String, rangeIdx: Int): String = "$sourceId|$rangeIdx"

internal fun klineChartKey(assetId: String, sourceEntityId: String, rangeIdx: Int): String =
    "$assetId|$sourceEntityId|$rangeIdx"

/**
 * 传感器折线缓存。
 *
 * [raw] 存 HA 历史原点（不含当前状态），命中缓存时再用实体当前值合并一次，
 * 这样既不用重复拉历史，曲线最后一点也始终是最新读数。
 */
class SensorChartCache(
    val raw: List<ChartPoint>,
    val simulated: Boolean,
    val note: String?,
    val at: Long,
)

/** 行情 K 线缓存：存已聚合的蜡烛，区间切换即可直出。 */
class KlineChartCache(
    val candles: List<Candle>,
    val simulated: Boolean,
    val note: String?,
    val at: Long,
)
