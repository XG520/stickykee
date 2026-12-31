package cn.stickykee.nativeapp.common.api

import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** 平台积存金单笔持仓。gram 为当前剩余克重，orderGram 为原始买入克重。 */
data class JdHoldingDto(
    val orderId: String = "",
    val buyPrice: Double = 0.0,
    val gram: Double = 0.0,
    val orderGram: Double = 0.0,
    val availableGram: Double = 0.0,
    val holdDays: String = "",
    val createTime: String = "",
    val cumulativePnl: Double = 0.0,
)

/** 平台积存金单笔成交（交易记录接口）。amount 为买入支付/卖出到账金额，fee 为手续费。 */
data class JdTradeDto(
    val orderId: String = "",
    val side: String = "",
    val gram: Double = 0.0,
    val price: Double = 0.0,
    val amount: Double = 0.0,
    val fee: Double = 0.0,
    val time: Long = 0L,
    val statusDesc: String = "",
    val conditional: Boolean = false,
    val success: Boolean = true,
)

/** 一页成交流水（/jd/trades），按方向与页码分页。 */
data class JdTradePageDto(
    val trades: List<JdTradeDto> = emptyList(),
    val page: Int = 1,
    val hasMore: Boolean = false,
)

/** 平台积存金账户快照（/jd/account）。 */
data class JdAccountDto(
    val configured: Boolean = false,
    val savedAt: Long = 0L,
    val jrid: String = "",
    val goldAccount: String = "",
    val totalGram: Double = 0.0,
    val availableGram: Double = 0.0,
    val frozenGram: Double = 0.0,
    val avgCostPrice: Double = 0.0,
    val totalIncome: Double = 0.0,
    val totalBuyGram: Double = 0.0,
    val totalBuyAmount: Double = 0.0,
    val totalSellGram: Double = 0.0,
    val totalSellAmount: Double = 0.0,
    val totalInterestGram: Double = 0.0,
    val buyUnconfirmGram: Double = 0.0,
    val buyPrice: Double = 0.0,
    val sellPrice: Double = 0.0,
    val marketValue: Double = 0.0,
    val floatingPnl: Double = 0.0,
    val floatingPnlRate: Double = 0.0,
    val holdings: List<JdHoldingDto> = emptyList(),
    val trades: List<JdTradeDto> = emptyList(),
    val warnings: List<String> = emptyList(),
    val fetchedAt: Long = 0L,
)

/**
 * 平台积存金价格走势（/jd/history）。
 *
 * 服务端已按周期做过 LTTB 保形降采样，这里拿到的点位数量适合直接描线；
 * high / low 是区间极值点，用于图上气泡标注。dayk 周期返回聚合后的日 K 柱。
 */
data class JdTrendPointDto(val t: Long = 0L, val price: Double = 0.0)

data class JdTrendDto(
    val range: String = "realtime",
    val label: String = "",
    val points: List<JdTrendPointDto> = emptyList(),
    val bars: List<MarketCandleDto> = emptyList(),
    val high: JdTrendPointDto? = null,
    val low: JdTrendPointDto? = null,
    val count: Int = 0,
    val generatedAt: Long = 0L,
    /** 服务端给出的数据源口径（实时=当天分时报价，长周期=每日历史价）。 */
    val source: String = "",
    /** 日K口径：daily-close 表示开=前收、收=当日收盘，由收盘价序列派生。 */
    val basis: String = "",
)

/** 挂单报告里的一个价格档：buy/sell 为该价位的买、卖挂单量（克）。 */
data class JdOrderLevelDto(
    val price: Double = 0.0,
    val buy: Double = 0.0,
    val sell: Double = 0.0,
)

/**
 * 平台挂单快照（/jd/orderbook）。
 *
 * levels 按价格从高到低；at 是上游快照时间（毫秒），即平台图右上角的「更新 MM-dd HH:mm」。
 * 上游一张快照按整点/半小时更新一次，不是逐笔撮合，因此图上是「挂单分布」而不是成交流。
 */
data class JdOrderBookDto(
    val pair: String = "",
    val price: Double = 0.0,
    val floor: Double = 0.0,
    val ceil: Double = 0.0,
    val step: Double = 0.0,
    val period: Int = 0,
    val at: Long = 0L,
    val view: String = "",
    val levels: List<JdOrderLevelDto> = emptyList(),
    val buyTotal: Double = 0.0,
    val sellTotal: Double = 0.0,
    val generatedAt: Long = 0L,
    /** true 表示实时接口本次未取到，数据来自后端最近保存的挂单快照。 */
    val cached: Boolean = false,
    /** 后端最近一次成功拉到该快照的时间（毫秒，仅 cached 时有值）。 */
    val savedAtMs: Long = 0L,
)

/** 实盘看盘预置品种。 */
data class MarketSymbolDto(val symbol: String, val name: String)
data class MarketSymbolsDto(
    val presets: List<MarketSymbolDto> = emptyList(),
    val intervals: List<String> = emptyList(),
    val disclaimer: String = "",
)

data class MarketCandleDto(
    val t: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val quoteVolume: Double = 0.0,
)

data class MarketIndicatorsDto(
    val atr: Double = 0.0,
    val ema20: Double = 0.0,
    val ma5: Double = 0.0,
    val ma10: Double = 0.0,
    val marketCycle: String = "震荡区间",
    val support: Double = 0.0,
    val resistance: Double = 0.0,
    val volatilityPct: Double = 0.0,
    val changePct: Double = 0.0,
)

data class MarketFlowPointDto(val timeMs: Long = 0, val value: Double = 0.0)

data class MarketFuturesDto(
    val symbol: String = "",
    val period: String = "",
    val oi: Double? = null,
    val oiChangePct: Double? = null,
    val takerRatio: Double? = null,
    val buyVol: Double? = null,
    val sellVol: Double? = null,
    val accountRatio: Double? = null,
    val longFraction: Double? = null,
    val shortFraction: Double? = null,
    val fundingRate: Double? = null,
    val nextFundingTimeMs: Long? = null,
    val oiHistory: List<MarketFlowPointDto> = emptyList(),
    val takerHistory: List<MarketFlowPointDto> = emptyList(),
    val missing: List<String> = emptyList(),
)

data class MarketOptionWallDto(val strike: Double = 0.0, val oi: Double = 0.0, val oiUsd: Double? = null)

data class MarketOptionExpiryDto(
    val expiry: String = "",
    val expiryMs: Long = 0,
    val hoursToExpiry: Double = 0.0,
    val pcrOi: Double? = null,
    val maxPain: Double? = null,
    val atmStrike: Double? = null,
    val atmIv: Double? = null,
    val rr25: Double? = null,
    val callWall: Double? = null,
    val putWall: Double? = null,
    val callOi: Double? = null,
    val putOi: Double? = null,
    val gammaPeakStrike: Double? = null,
    val callWalls: List<MarketOptionWallDto> = emptyList(),
    val putWalls: List<MarketOptionWallDto> = emptyList(),
    val missing: List<String> = emptyList(),
)

data class MarketOptionsDto(
    val underlying: String = "",
    val indexPrice: Double? = null,
    val expiries: List<MarketOptionExpiryDto> = emptyList(),
    val missing: List<String> = emptyList(),
)

data class MarketOrderflowDto(
    val symbol: String = "",
    val period: String = "",
    val observedAtMs: Long = 0,
    val futures: MarketFuturesDto = MarketFuturesDto(),
    val options: MarketOptionsDto = MarketOptionsDto(),
    val text: String = "",
    val warnings: List<String> = emptyList(),
)

data class MarketAIAnalysisDto(
    val cycle: String = "",
    val bias: String = "",
    val action: String = "",
    val summary: String = "",
    val support: Double? = null,
    val resistance: Double? = null,
    val entryZone: Double? = null,
    val stopLoss: Double? = null,
    val takeProfit1: Double? = null,
    val takeProfit2: Double? = null,
    val riskReward: Double? = null,
    val scenarios: List<String> = emptyList(),
    val risks: List<String> = emptyList(),
    val parsed: Boolean = false,
)

data class MarketAIStateDto(
    val status: String = "idle",
    val symbol: String = "",
    val interval: String = "",
    val startedAtMs: Long = 0,
    val finishedAtMs: Long = 0,
    val analysis: MarketAIAnalysisDto? = null,
    val error: String = "",
    val disclaimer: String = "",
)

data class MarketProfileRowDto(val price: Double, val volume: Double, val ratio: Double)

data class MarketVolumeProfileDto(
    val method: String = "estimated",
    val bin: Double = 1.0,
    val hours: Int = 72,
    val poc: Double = 0.0,
    val valPrice: Double = 0.0,
    val vah: Double = 0.0,
    val total: Double = 0.0,
    val rows: List<MarketProfileRowDto> = emptyList(),
    val hvn: List<Double> = emptyList(),
)

data class MarketHeatColumnDto(val t: Long, val cells: List<Pair<Int, Double>>)

data class MarketHeatDto(
    val symbol: String = "",
    val bin: Double = 1.0,
    val columnSec: Int = 60,
    val windowMinutes: Int = 120,
    val startedAtMs: Long = 0,
    val error: String = "",
    val columns: List<MarketHeatColumnDto> = emptyList(),
    val profile: MarketVolumeProfileDto? = null,
    val observedAtMs: Long = 0,
)

data class MarketStateDto(
    val symbol: String,
    val name: String = "",
    val interval: String,
    val intervalSec: Long = 900,
    val bigInterval: String = "",
    val bigIntervalSec: Long = 3600,
    val source: String = "binance",
    val price: Double = 0.0,
    val priceTimeMs: Long = 0,
    val changePct: Double = 0.0,
    val change24hPct: Double? = null,
    val bars: List<MarketCandleDto> = emptyList(),
    val forming: MarketCandleDto? = null,
    val indicators: MarketIndicatorsDto = MarketIndicatorsDto(),
    val bigBars: List<MarketCandleDto> = emptyList(),
    val bigIndicators: MarketIndicatorsDto? = null,
    val orderflow: MarketOrderflowDto? = null,
    val heat: MarketHeatDto? = null,
    val ai: MarketAIStateDto? = null,
    val warnings: List<String> = emptyList(),
    val asOfMs: Long = 0,
)

data class MarketPriceDto(
    val symbol: String = "",
    val price: Double = 0.0,
    val change24hPct: Double? = null,
    val asOfMs: Long = 0L,
)

/** 积存金独立行情：服务端公开接口聚合结果，不依赖任何外部设备实体。 */
data class MarketGoldQuoteDto(
    val generatedAt: Long = 0L,
    val name: String = "积存金",
    val unit: String = "元/克",
    val price: Double = 0.0,
    val prevClose: Double? = null,
    val changeAmount: Double? = null,
    val changePct: Double? = null,
    val updatedAtMs: Long = 0L,
    val interval: String = "15m",
    val bigInterval: String = "",
    val bars: List<MarketCandleDto> = emptyList(),
    val bigBars: List<MarketCandleDto> = emptyList(),
    val reference: Map<String, Double?> = emptyMap(),
)

/** iOS/Android 端采集的 HA 积存金快照，用于请求后端 AI 分析（仅数据，不含交易指令）。 */
data class MarketHAGoldAiInput(
    val entityId: String,
    val name: String,
    val unit: String,
    val price: Double,
    val prevClose: Double?,
    val changePct: Double?,
    val changeAmount: Double?,
    val updatedAtMs: Long,
    val interval: String,
    val bars: List<MarketCandleDto>,
    val bigInterval: String,
    val bigBars: List<MarketCandleDto>,
    val holdingsGrams: Double?,
    val costPrice: Double?,
    val reference: Map<String, Double?>,
)

/** 积存金量化决策：打分项。 */
data class GoldQuantScoreItemDto(
    val name: String,
    val pass: Boolean,
    val detail: String,
    /** 跨市场/盘口修正项的真实加减分：+1 加分、-1 扣分、0 只展示不计分。 */
    val delta: Int = 0,
)

/** 积存金量化决策：单段回测。 */
data class GoldQuantBacktestDto(
    val start: String = "",
    val end: String = "",
    val bars: Int = 0,
    val totalRetPct: Double = 0.0,
    val maxDDPct: Double = 0.0,
    val sharpe: Double = 0.0,
    val trades: Int = 0,
    val winRatePct: Double = 0.0,
    val buyHoldRetPct: Double = 0.0,
    val buyHoldDDPct: Double = 0.0,
)

/** 积存金量化决策：滚动 walk-forward 样本外验证。 */
data class GoldQuantWalkForwardDto(
    val foldCount: Int = 0,
    val testBars: Int = 0,
    val warmupBars: Int = 0,
    val positiveFolds: Int = 0,
    val beatBuyHoldFolds: Int = 0,
    val totalRetPct: Double = 0.0,
    val maxDDPct: Double = 0.0,
    val sharpe: Double = 0.0,
    val trades: Int = 0,
    val winRatePct: Double = 0.0,
    val buyHoldRetPct: Double = 0.0,
    val buyHoldDDPct: Double = 0.0,
    val summary: String = "",
    val note: String = "",
)

/** 积存金量化决策：单组参数扰动结果。 */
data class GoldQuantParamRowDto(
    val group: String = "",
    val value: String = "",
    val isBase: Boolean = false,
    val totalRetPct: Double = 0.0,
    val maxDDPct: Double = 0.0,
    val sharpe: Double = 0.0,
    val trades: Int = 0,
    val winRatePct: Double = 0.0,
)

/** 积存金量化决策：参数敏感性分析。 */
data class GoldQuantSensitivityDto(
    val rows: List<GoldQuantParamRowDto> = emptyList(),
    val totalCount: Int = 0,
    val positiveCount: Int = 0,
    val totalRetMinPct: Double = 0.0,
    val totalRetMaxPct: Double = 0.0,
    val sharpeMin: Double = 0.0,
    val sharpeMax: Double = 0.0,
    val baseRetPct: Double = 0.0,
    val baseSharpe: Double = 0.0,
    val buyHoldRetPct: Double = 0.0,
    val summary: String = "",
)

/** 积存金量化决策：BTC×人民币金相关性窗口。 */
data class GoldQuantCorrDto(val window: Int, val pearson: Double, val spearman: Double)

/**
 * 后台定时分析的量化快照（GET market/quant/gold/snapshot）。
 * 只读服务端已算好的结论，不触发上游拉取，所以可以放心轮询/秒开。
 */
data class GoldQuantSnapshotDto(
    val available: Boolean = false,
    val asOfMs: Long = 0L,
    val ageMs: Long = 0L,
    val stale: Boolean = false,
    val staleAfterMs: Long = 0L,
    val price: Double = 0.0,
    val priceAtMs: Long = 0L,
    val withHoldings: Boolean = false,
    val refreshing: Boolean = false,
    val decisionError: String = "",
    val result: GoldQuantDto? = null,
)

/** 完整量化分析报告（服务端 QuantReport）：数据覆盖、完整性校验、因子检验、风险画像、预期收益。 */
data class GoldQuantCoverageDto(
    val key: String = "",
    val name: String = "",
    val category: String = "",
    val source: String = "",
    val status: String = "",
    val bars: Int = 0,
    val from: String = "",
    val to: String = "",
    val used: Boolean = false,
    val inScore: Boolean = false,
    val required: Boolean = false,
    val note: String = "",
)

data class GoldQuantIntegrityCheckDto(
    val id: String = "",
    val name: String = "",
    val passed: Boolean = false,
    val detail: String = "",
)

data class GoldQuantFactorTestDto(
    val key: String = "",
    val name: String = "",
    val category: String = "",
    val hypothesis: String = "",
    val n: Int = 0,
    val ic: Double = 0.0,
    val ic1d: Double = 0.0,
    val ic5d: Double = 0.0,
    val ic20d: Double = 0.0,
    val icirAnn: Double = 0.0,
    val tStat: Double = 0.0,
    val pValue: Double = 0.0,
    val longShortPct: Double = 0.0,
    val effectSize: String = "",
    val fdrPassed: Boolean = false,
    val verdict: String = "",
    val note: String = "",
)

data class GoldQuantStressDto(
    val peakDate: String = "",
    val troughDate: String = "",
    val recoveryDate: String = "",
    val depthPct: Double = 0.0,
    val declineBars: Int = 0,
    val recovered: Boolean = false,
)

data class GoldQuantExpectedDto(
    val horizonDays: Int = 0,
    val label: String = "",
    val meanPct: Double = 0.0,
    val p05Pct: Double = 0.0,
    val p25Pct: Double = 0.0,
    val p50Pct: Double = 0.0,
    val p75Pct: Double = 0.0,
    val p95Pct: Double = 0.0,
    val probLossPct: Double = 0.0,
    val probGain5Pct: Double = 0.0,
)

data class GoldQuantRiskDto(
    val sampleBars: Int = 0,
    val annRetPct: Double = 0.0,
    val annVolPct: Double = 0.0,
    val downsideVolPct: Double = 0.0,
    val sharpe: Double = 0.0,
    val sortino: Double = 0.0,
    val calmar: Double = 0.0,
    val var95Pct: Double = 0.0,
    val var99Pct: Double = 0.0,
    val cvar95Pct: Double = 0.0,
    val cvar99Pct: Double = 0.0,
    val maxDDPct: Double = 0.0,
    val maxDDUpdate: String = "",
    val currentDDPct: Double = 0.0,
    val skew: Double = 0.0,
    val excessKurt: Double = 0.0,
    val worstDayPct: Double = 0.0,
    val bestDayPct: Double = 0.0,
    val downDayPct: Double = 0.0,
    val roll60VolPct: Double = 0.0,
    val volRegime: String = "",
    val betaBtc60: Double = 0.0,
    val betaCrude60: Double = 0.0,
    val betaSilver60: Double = 0.0,
    val betaUsdcny60: Double = 0.0,
    val stress: List<GoldQuantStressDto> = emptyList(),
    val expected: List<GoldQuantExpectedDto> = emptyList(),
    val riskLevel: String = "",
    val notes: List<String> = emptyList(),
)

data class GoldQuantCorrPairDto(
    val key: String = "",
    val label: String = "",
    val pearson: Double = 0.0,
    val spearman: Double = 0.0,
    val roll60Pearson: Double = 0.0,
    val n: Int = 0,
    val interpretation: String = "",
)

data class GoldQuantReportDto(
    val generatedAtMs: Long = 0L,
    val sampleFrom: String = "",
    val sampleTo: String = "",
    val sampleBars: Int = 0,
    val coverage: List<GoldQuantCoverageDto> = emptyList(),
    val coveragePct: Double = 0.0,
    val integrityPassed: Boolean = false,
    val integrityChecks: List<GoldQuantIntegrityCheckDto> = emptyList(),
    val availableCount: Int = 0,
    val usedCount: Int = 0,
    val unavailableCount: Int = 0,
    val fullSample: Boolean = false,
    val factorCount: Int = 0,
    val factorSummary: String = "",
    val factorTests: List<GoldQuantFactorTestDto> = emptyList(),
    val corrWithGold: List<GoldQuantCorrPairDto> = emptyList(),
    val risk: GoldQuantRiskDto = GoldQuantRiskDto(),
    val expected: List<GoldQuantExpectedDto> = emptyList(),
    val logic: List<String> = emptyList(),
    val decisionBasis: List<String> = emptyList(),
    val dataGaps: List<String> = emptyList(),
    val summary: String = "",
    val markdown: String = "",
)

/** 积存金量化决策：操作建议（价位单位元/克，仅分析不执行交易）。 */
data class GoldQuantDecisionDto(
    val action: String = "",
    /** 纯技术面（7 项打分）的原始结论；与 action 不同说明跨市场修正改变了方向。 */
    val baseAction: String = "",
    val score: Int = 0,
    val scoreMax: Int = 7,
    /** 跨市场与盘口的加减分（−2..+2），以及它带来的仓位系数。 */
    val contextBias: Int = 0,
    val contextCapFactor: Double = 1.0,
    val fuseNote: String = "",
    val positionCapPct: Double = 0.0,
    val newPositionPct: Double = 0.0,
    val buyZoneLow: Double = 0.0,
    val buyZoneHigh: Double = 0.0,
    val confirmRule: String = "",
    val addTrigger: Double = 0.0,
    val breakoutTrigger: Double = 0.0,
    val stopLoss: Double = 0.0,
    val takeProfit1: Double = 0.0,
    val takeProfit2: Double = 0.0,
    val takeProfit3: Double = 0.0,
    val holderRule: String = "",
)

/** 积存金量化决策完整结果（服务端 /market/quant/gold）。 */
data class GoldQuantDto(
    val asOfMs: Long = 0L,
    val goldPrice: Double = 0.0,
    val goldSeriesSource: String = "",
    val goldBars: Int = 0,
    val premiumCnyG: Double = 0.0,
    val premiumSource: String = "",
    val usdCny: Double = 0.0,
    val cycle: String = "",
    val support: Double = 0.0,
    val resistance: Double = 0.0,
    val atr: Double = 0.0,
    val ema20: Double = 0.0,
    val ema50: Double = 0.0,
    val ema200: Double = 0.0,
    val rsi14: Double = 50.0,
    val macdHist: Double = 0.0,
    val vol20AnnPct: Double = 0.0,
    val vol20Percentile1y: Double = 0.0,
    val btcCycle: String = "",
    val btcRet7dPct: Double = 0.0,
    val btcRet30dPct: Double = 0.0,
    val btcDdFromHighPct: Double = 0.0,
    val btcTaker7d: Double = 0.0,
    val btcTaker30d: Double = 0.0,
    val correlations: List<GoldQuantCorrDto> = emptyList(),
    val roll30Last: Double = 0.0,
    val roll30Min180: Double = 0.0,
    val roll30Max180: Double = 0.0,
    val beta90: Double = 0.0,
    val scoreItems: List<GoldQuantScoreItemDto> = emptyList(),
    val decision: GoldQuantDecisionDto = GoldQuantDecisionDto(),
    val backtestFull: GoldQuantBacktestDto = GoldQuantBacktestDto(),
    val backtestTest: GoldQuantBacktestDto = GoldQuantBacktestDto(),
    val backtestWalkForward: GoldQuantWalkForwardDto = GoldQuantWalkForwardDto(),
    val paramSensitivity: GoldQuantSensitivityDto = GoldQuantSensitivityDto(),
    val assumptions: List<String> = emptyList(),
    val risks: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    /** 平台实盘维度（服务端已清洗/对齐后参与趋势、相关性与风险测算）；未接入时为 null。 */
    val jd: GoldQuantJdDto? = null,
    /** 跨市场与盘口维度（挂单报告 / 期货基差 / 场内 ETF / 交易窗口）；全部源失败时为 null。 */
    val marketContext: GoldQuantContextDto? = null,
    /** 完整量化决策分析报告（全量样本覆盖、完整性校验、因子检验、风险画像、预期收益）。 */
    val report: GoldQuantReportDto? = null,
    val disclaimer: String = "",
)

/** 平台实盘维度：数据质量、趋势拟合、相关性、溢价、风险与影响权重。 */
data class GoldQuantJdDto(
    val available: Boolean = false,
    val source: String = "",
    val dailyBars: Int = 0,
    val coveragePct: Double = 0.0,
    val qualityScore: Double = 0.0,
    val checks: List<GoldQuantScoreItemDto> = emptyList(),
    val trendDirection: String = "",
    val trendSlopeAnnPct: Double = 0.0,
    val trendR2: Double = 0.0,
    val agreementWithSynthPct: Double = 0.0,
    val divergent: Boolean = false,
    val corrWindow: Int = 0,
    val corrPearson: Double = 0.0,
    val corrSpearman: Double = 0.0,
    val beta90: Double = 0.0,
    val trackingErrorAnnPct: Double = 0.0,
    val premiumLast: Double = 0.0,
    val premiumMean: Double = 0.0,
    val premiumZ: Double = 0.0,
    val premiumPctile: Double = 0.0,
    val premiumExtreme: Boolean = false,
    val vol20AnnPct: Double = 0.0,
    val volVsSynthRatio: Double = 0.0,
    val maxDDPct: Double = 0.0,
    val var95Pct: Double = 0.0,
    val riskElevated: Boolean = false,
    val holdingsGram: Double = 0.0,
    val availableGram: Double = 0.0,
    val costPrice: Double = 0.0,
    val floatingPnlPct: Double = 0.0,
    val floatingPnlCny: Double = 0.0,
    val weightPct: Double = 0.0,
    val confidenceAdjustPct: Double = 0.0,
    val positionCapFactor: Double = 1.0,
    val applied: Boolean = false,
    val gate: String = "",
    /** 交易记录维度：FIFO 已实现盈亏与执行质量；成交记录不可用时为 null。 */
    val tradeFlow: GoldQuantTradeFlowDto? = null,
    val keyFeatures: List<String> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val impact: String = "",
)

/**
 * 交易记录维度：把逐笔成交纳入量化。
 * 已实现盈亏用 FIFO（先进先出）配对，只覆盖能与买入配对的卖出克重；
 * 卖出择时用「卖出加权均价 vs 当前价」的机会成本衡量。
 */
data class GoldQuantTradeFlowDto(
    val available: Boolean = false,
    val totalTrades: Int = 0,
    val failedTrades: Int = 0,
    val buys: Int = 0,
    val sells: Int = 0,
    val buyGram: Double = 0.0,
    val sellGram: Double = 0.0,
    val buyAvgPrice: Double = 0.0,
    val sellAvgPrice: Double = 0.0,
    val feeTotal: Double = 0.0,
    val feePct: Double = 0.0,
    val realizedPnl: Double = 0.0,
    val realizedPnlPct: Double = 0.0,
    val closedGram: Double = 0.0,
    val closedLots: Int = 0,
    val winLots: Int = 0,
    val winRatePct: Double = 0.0,
    val avgHoldDays: Double = 0.0,
    val sellVsLivePct: Double = 0.0,
    val sellOpportunityCny: Double = 0.0,
    val turnoverRatio: Double = 0.0,
    val recent30dTrades: Int = 0,
    val recent90dTrades: Int = 0,
    val notes: List<String> = emptyList(),
)

/**
 * 盘口结构（平台「挂单报告」快照）。
 * OBI=(买−卖)/(买+卖)：正值买盘更厚，负值卖压更重；微价格用买卖量加权，比中间价更贴近成交意愿。
 */
data class GoldQuantBookDto(
    val snapAtMs: Long = 0L,
    val mid: Double = 0.0,
    val levels: Int = 0,
    val buyTotal: Double = 0.0,
    val sellTotal: Double = 0.0,
    val buyNear: Double = 0.0,
    val sellNear: Double = 0.0,
    val obiNear: Double = 0.0,
    val obiFar: Double = 0.0,
    val obiDepth: Double = 0.0,
    val bestBid: Double = 0.0,
    val bestAsk: Double = 0.0,
    val microPrice: Double = 0.0,
    val microEdge: Double = 0.0,
    val bidWall: Double = 0.0,
    val bidWallVol: Double = 0.0,
    val askWall: Double = 0.0,
    val askWallVol: Double = 0.0,
    val biasText: String = "",
    /** true 表示本轮实时拉取失败，数据来自后端持久化的最近一次快照。 */
    val cached: Boolean = false,
    /** 后端最近一次成功拉到该快照的时间（毫秒）。 */
    val cachedAtMs: Long = 0L,
    /** 自后端最近一次成功拉取到现在的分钟数。 */
    val cacheAgeMin: Double = 0.0,
    /** true 表示后端缓存已超过打分时效上限，只展示不计分。 */
    val stale: Boolean = false,
)

/** 期货/现货与外盘比价：期货升贴水、AU9999 与积存金的差。 */
data class GoldQuantBasisDto(
    val available: Boolean = false,
    val futuresCode: String = "",
    val futuresName: String = "",
    val futuresPrice: Double = 0.0,
    val futuresChangePct: Double = 0.0,
    val basisCny: Double = 0.0,
    val basisBps: Double = 0.0,
    val state: String = "",
    val au9999: Double = 0.0,
    val london: Double = 0.0,
    val innerOuterSpread: Double = 0.0,
    val au9999VsJd: Double = 0.0,
    val au9999Valid: Boolean = false,
    val au9999Source: String = "",
    val au9999Fresh: Boolean = false,
    val au9999At: String = "",
    val note: String = "",
)

/** 场内黄金 ETF 参照：渠道价差按近 20 个共同交易日收盘比校准后的相对偏离。 */
data class GoldQuantEtfDto(
    val available: Boolean = false,
    val code: String = "",
    val name: String = "",
    val price: Double = 0.0,
    val changePct: Double = 0.0,
    val calibSamples: Int = 0,
    val calibFactor: Double = 0.0,
    val impliedGoldPrice: Double = 0.0,
    val channelSpreadCny: Double = 0.0,
    val channelValid: Boolean = false,
    val ret5Pct: Double = 0.0,
    val ret20Pct: Double = 0.0,
    val goldRet20Pct: Double = 0.0,
    val momentumGapPct: Double = 0.0,
    val volumeRatio20d: Double = 0.0,
    val note: String = "",
)

/** 交易窗口：不在交易时段时结论只能当参考。 */
data class GoldQuantGateDto(
    val trading: Boolean = false,
    val orderPlacement: Boolean = false,
    val closeInSeconds: Int = 0,
    val note: String = "",
)

/** 跨市场与盘口维度：挂单报告 / 期货基差 / 场内 ETF / 交易窗口的融合结果。 */
data class GoldQuantContextDto(
    val available: Boolean = false,
    val generatedAt: Long = 0L,
    val sources: List<String> = emptyList(),
    val book: GoldQuantBookDto? = null,
    val basis: GoldQuantBasisDto? = null,
    val etf: GoldQuantEtfDto? = null,
    val gate: GoldQuantGateDto? = null,
    val bias: Int = 0,
    val biasItems: List<GoldQuantScoreItemDto> = emptyList(),
    val capFactor: Double = 1.0,
    val fuseNote: String = "",
    val notes: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
)

/** 积存金后端监控配置（全局，不按账号隔离）。 */
data class MarketMonitorConfigDto(
    val enabled: Boolean = false,
    val product: String = "HAJDJCJ",
    val entityId: String = "",
    val instanceId: Long = 0L,
    val priceIntervalSec: Int = 30,
    val decisionRefreshMin: Int = 15,
    val interval: String = "15m",
)

/** 后端监控使用的量化决策摘要（与看盘页同一套 QuantGold 结果）。 */
data class MarketMonitorDecisionDto(
    val asOfMs: Long = 0L,
    val product: String = "",
    val price: Double = 0.0,
    val score: Int = 0,
    val scoreMax: Int = 7,
    val action: String = "",
    val buyZone: List<Double> = emptyList(),
    val confirmRule: String = "",
    val addTrigger: Double = 0.0,
    val breakoutTrigger: Double = 0.0,
    val stopLoss: Double = 0.0,
    val takeProfit1: Double = 0.0,
    val takeProfit2: Double = 0.0,
    val takeProfit3: Double = 0.0,
    val positionCapPct: Double = 0.0,
    val newPositionPct: Double = 0.0,
    val warnings: List<String> = emptyList(),
    val disclaimer: String = "",
)

/** 后端监控已触发的一条关键节点提醒。 */
data class MarketMonitorAlertDto(
    val id: String = "",
    val kind: String = "",
    val title: String = "",
    val message: String = "",
    val price: Double = 0.0,
    val level: Double? = null,
    val atMs: Long = 0L,
    val delivered: Boolean = false,
    val channels: List<String> = emptyList(),
    val notifyError: String = "",
)

/** 按实盘持仓（克重/成本/可用克重）算出的个性化止盈止损计划。 */
data class MarketPositionPlanDto(
    val holdingsGrams: Double = 0.0,
    val availableGrams: Double = 0.0,
    val costPrice: Double = 0.0,
    val livePrice: Double = 0.0,
    val floatingPnlCny: Double = 0.0,
    val floatingPnlPct: Double = 0.0,
    val stopLoss: Double = 0.0,
    val stopLossPct: Double = 0.0,
    val takeProfit1: Double = 0.0,
    val takeProfit2: Double = 0.0,
    val takeProfit3: Double = 0.0,
    val takeProfit1Pct: Double = 0.0,
    val takeProfit2Pct: Double = 0.0,
    val takeProfit3Pct: Double = 0.0,
    val effectiveStop: Double = 0.0,
    val effectiveStopKind: String = "",
)

/** 积存金后端监控状态（GET /market/monitor）。 */
data class MarketMonitorStatusDto(
    val config: MarketMonitorConfigDto = MarketMonitorConfigDto(),
    val supportedProducts: List<String> = emptyList(),
    val running: Boolean = false,
    val price: Double = 0.0,
    val priceAtMs: Long = 0L,
    val lastCheckAtMs: Long = 0L,
    val lastCheckError: String = "",
    val decisionAtMs: Long = 0L,
    val decisionError: String = "",
    val decision: MarketMonitorDecisionDto? = null,
    val notifyTargets: List<String> = emptyList(),
    val lastAlerts: List<MarketMonitorAlertDto> = emptyList(),
    val positionPlan: MarketPositionPlanDto? = null,
    val disclaimer: String = "",
)

/** HA 测试通知结果（POST /market/monitor/test）。 */
data class MarketMonitorNotifyTestDto(
    val ok: Boolean = false,
    val channels: List<String> = emptyList(),
    val errors: List<String> = emptyList(),
    val targets: List<String> = emptyList(),
)

/**
 * 实盘看盘 API（对齐 server `/market` 系列接口）。
 * 服务端代理数字资产公开行情并复用已配置的 AI 做盘面分析；不包含任何下单/交易接口。
 */
class MarketApi(private val api: ApiClient) {
    suspend fun symbols(): MarketSymbolsDto {
        val root = api.getJson("market/symbols") as? JsonObject ?: return MarketSymbolsDto()
        return MarketSymbolsDto(
            presets = root.array("presets").mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val sym = o.str("symbol")
                if (sym.isBlank()) null else MarketSymbolDto(sym, o.str("name"))
            },
            intervals = root.array("intervals").mapNotNull { it.jsonPrimitive.contentOrNull },
            disclaimer = root.str("disclaimer"),
        )
    }

    suspend fun state(symbol: String, interval: String, flow: Boolean = true): MarketStateDto {
        val root = api.getJson(
            "market/state",
            mapOf("symbol" to symbol, "interval" to interval, "flow" to if (flow) "1" else "0"),
        ) as? JsonObject ?: throw ApiException.Data("行情响应为空")
        return parseState(root)
    }

    suspend fun heat(symbol: String, columnSec: Int = 60, minutes: Int = 120): MarketHeatDto {
        val root = api.getJson(
            "market/heat",
            mapOf("symbol" to symbol, "col_sec" to columnSec.toString(), "minutes" to minutes.toString()),
        ) as? JsonObject ?: return MarketHeatDto(symbol = symbol)
        return parseHeat(root)
    }

    suspend fun analyze(symbol: String, interval: String): MarketAIStateDto {
        val body = JsonObject(
            mapOf("symbol" to JsonPrimitive(symbol), "interval" to JsonPrimitive(interval)),
        )
        val root = api.postJson("market/ai/analyze", body) as? JsonObject ?: return MarketAIStateDto()
        return parseAI(root)
    }

    /** 轻量最新价（黄金对比用）。 */
    suspend fun price(symbol: String): MarketPriceDto {
        val root = api.getJson("market/price", mapOf("symbol" to symbol)) as? JsonObject
            ?: return MarketPriceDto(symbol = symbol)
        return MarketPriceDto(
            symbol = root.str("symbol"),
            price = root.dbl("price") ?: 0.0,
            change24hPct = root.dbl("change_24h_pct"),
            asOfMs = root.lng("as_of_ms") ?: 0L,
        )
    }

    /** 查询 AI 分析任务状态（数字资产市场与 HA 积存金共用，按 symbol+interval 区分）。 */
    suspend fun aiStatus(symbol: String, interval: String): MarketAIStateDto {
        val root = api.getJson(
            "market/ai/status",
            mapOf("symbol" to symbol, "interval" to interval),
        ) as? JsonObject ?: return MarketAIStateDto()
        return parseAI(root)
    }

    /** 积存金独立行情：实时报价 + 对比参考 + 聚合 K 线，全部由服务端公开接口获取。 */
    suspend fun goldQuote(interval: String): MarketGoldQuoteDto {
        val root = api.getJson(
            "market/gold/quote",
            mapOf("interval" to interval),
        ) as? JsonObject ?: throw ApiException.Data("积存金行情响应为空")
        val refObj = root["reference"] as? JsonObject
        val refMap = refObj?.mapNotNull { (k, v) ->
            v.jsonPrimitive.doubleOrNull?.let { k to it }
        }?.toMap().orEmpty()
        return MarketGoldQuoteDto(
            generatedAt = root.lng("generated_at") ?: 0L,
            name = root.str("name").ifBlank { "积存金" },
            unit = root.str("unit").ifBlank { "元/克" },
            price = root.dbl("price") ?: 0.0,
            prevClose = root.dbl("prev_close"),
            changeAmount = root.dbl("change_amount"),
            changePct = root.dbl("change_pct"),
            updatedAtMs = root.lng("updated_at_ms") ?: 0L,
            interval = root.str("interval").ifBlank { interval },
            bigInterval = root.str("big_interval"),
            bars = (root["bars"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::parseCandle) }.orEmpty(),
            bigBars = (root["big_bars"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::parseCandle) }.orEmpty(),
            reference = refMap,
        )
    }

    /** 启动积存金 AI 分析任务；行情由服务端独立获取，这里只传周期与可选手动持仓。 */
    suspend fun analyzeHAGold(input: MarketHAGoldAiInput): MarketAIStateDto {
        val body = buildJsonObject {
            put("symbol", JsonPrimitive("HAJDJCJ"))
            put("interval", JsonPrimitive(input.interval))
            put("source", JsonPrimitive("ha"))
            input.holdingsGrams?.let { put("holdings_grams", JsonPrimitive(it)) }
            input.costPrice?.let { put("cost_price", JsonPrimitive(it)) }
        }
        val root = api.postJson("market/ai/analyze", body) as? JsonObject ?: return MarketAIStateDto()
        return parseAI(root)
    }

    /** 积存金量化决策（服务端确定性计算，无 AI；全部中间量可追溯）。 */
    suspend fun quantGold(input: MarketHAGoldAiInput, refresh: Boolean = false): GoldQuantDto {
        val body = buildJsonObject {
            put("interval", JsonPrimitive(input.interval))
            input.holdingsGrams?.let { put("holdings_grams", JsonPrimitive(it)) }
            input.costPrice?.let { put("cost_price", JsonPrimitive(it)) }
            put("refresh", JsonPrimitive(refresh))
        }
        val root = api.postJson("market/quant/gold", body) as? JsonObject
            ?: throw ApiException.Data("量化分析响应为空")
        return parseQuant(root)
    }

    /** 读取后台定时分析的最新快照（不触发上游，可轮询；进页面秒开用）。 */
    suspend fun quantSnapshot(): GoldQuantSnapshotDto {
        val root = api.getJson("market/quant/gold/snapshot") as? JsonObject
            ?: return GoldQuantSnapshotDto()
        val res = root["result"] as? JsonObject
        return GoldQuantSnapshotDto(
            available = root.str("available") == "true",
            asOfMs = root.lng("as_of_ms") ?: 0L,
            ageMs = root.lng("age_ms") ?: 0L,
            stale = root.str("stale") == "true",
            staleAfterMs = root.lng("stale_after_ms") ?: 0L,
            price = root.dbl("price") ?: 0.0,
            priceAtMs = root.lng("price_at_ms") ?: 0L,
            withHoldings = root.str("with_holdings") == "true",
            refreshing = root.str("refreshing") == "true",
            decisionError = root.str("decision_error"),
             result = res?.let { parseQuant(it) },
         )
     }

     // ---------- 创作者中心：把量化报告发布为文章（独立创作者中心 Cookie，正文由服务端生成） ----------

     /** 创作者中心接入状态：configured=是否已保存凭证；creatorOk=登录态是否有效。 */
     suspend fun creatorStatus(): CreatorStatusDto {
         val root = api.getJson("creator/status") as? JsonObject ?: return CreatorStatusDto()
         return CreatorStatusDto(
             configured = root.str("configured") == "true",
             creatorOk = root.str("creator_ok") == "true",
             uid = root.str("uid"),
             userName = root.str("user_name"),
             userLevel = root.intVal("user_level") ?: 0,
             avatar = root.str("avatar"),
             message = root.str("message"),
         )
     }

     /** 最近一次量化报告的发布预览（取默认标题/摘要；无报告时 409 no_report）。 */
     suspend fun creatorPreview(): CreatorPreviewDto {
         val root = api.postJson("creator/preview", JsonObject(emptyMap())) as? JsonObject
             ?: return CreatorPreviewDto()
         return CreatorPreviewDto(
             title = root.str("title"),
             summary = root.str("summary"),
             markdown = root.str("markdown"),
             previewText = root.str("preview_text"),
             markdownChars = root.intVal("markdown_chars") ?: 0,
             blockCount = root.intVal("block_count") ?: 0,
             reportAtMs = root.lng("report_at_ms") ?: 0L,
         )
     }

     /** 把最近一次量化报告发布为文章（asDraft=true 为存草稿）；markdown 非空时按用户编辑后的正文发布。 */
     suspend fun creatorPublish(
         title: String,
         asDraft: Boolean = false,
         markdown: String? = null,
     ): CreatorPublishDto {
         val body = buildJsonObject {
             put("title", JsonPrimitive(title))
             put("as_draft", JsonPrimitive(asDraft))
             if (!markdown.isNullOrBlank()) put("markdown", JsonPrimitive(markdown))
         }
         val root = api.postJson("creator/publish", body) as? JsonObject
             ?: throw ApiException.Data("创作者中心响应为空")
         return CreatorPublishDto(
             ok = root.str("ok") == "true",
             mode = root.str("mode"),
             title = root.str("title"),
             articleId = root.lng("article_id") ?: 0L,
             url = root.str("url"),
             raw = root["raw"] as? JsonObject ?: JsonObject(emptyMap()),
         )
     }

     /** 最近文章列表（核对发布结果）。 */
     suspend fun creatorArticles(page: Int = 1, size: Int = 10): List<CreatorArticleDto> {
         val root = api.getJson(
             "creator/articles",
             mapOf("page" to page.toString(), "size" to size.toString()),
         ) as? JsonObject ?: return emptyList()
         return root.array("list").mapNotNull { el ->
             val a = el as? JsonObject ?: return@mapNotNull null
             CreatorArticleDto(
                 id = a.lng("id") ?: 0L,
                 pageId = a.str("pageId"),
                 name = a.str("name"),
                 summary = a.str("summary"),
                 coverImageUrl = a.str("coverImageUrl"),
                 shareUrl = a.str("shareUrl"),
                 readNum = a.lng("readNum") ?: 0L,
                 likeNum = a.lng("likeNum") ?: 0L,
                 commentNum = a.lng("commentNum") ?: 0L,
                 modifiedTime = a.str("modifiedTime"),
             )
         }
     }

     /** 发布纯文字动态（/creator/dynamic）。 */
     suspend fun creatorDynamic(content: String): CreatorActionResultDto {
         val body = buildJsonObject { put("content", JsonPrimitive(content)) }
         val root = api.postJson("creator/dynamic", body, timeoutMs = 70_000L) as? JsonObject
             ?: throw ApiException.Data("创作中心响应为空")
         return CreatorActionResultDto(
             ok = root.str("ok") == "true",
             content = root.str("content"),
             raw = root["raw"] as? JsonObject ?: JsonObject(emptyMap()),
         )
     }

     /** 上传视频并发布（/creator/video/publish，multipart 代理平台预签名/分片上传）。 */
     suspend fun creatorVideoPublish(
         title: String,
         durationSec: Int,
         fileName: String,
         mimeType: String,
         bytes: ByteArray,
     ): CreatorActionResultDto {
         val safeName = fileName.replace("\"", "").ifBlank { "video.mp4" }
         val root = (api.postMultipart("creator/video/publish", timeoutMs = 15 * 60_000L) {
             append("title", title)
             append("duration", durationSec.coerceAtLeast(1).toString())
             append(
                 "file",
                 bytes,
                 Headers.build {
                     append(HttpHeaders.ContentType, mimeType.ifBlank { "video/mp4" })
                     append(HttpHeaders.ContentDisposition, "filename=\"$safeName\"")
                 },
             )
         }) as? JsonObject ?: throw ApiException.Data("创作中心响应为空")
         return CreatorActionResultDto(
             ok = root.str("ok") == "true",
             title = root.str("title"),
             raw = root["raw"] as? JsonObject ?: JsonObject(emptyMap()),
         )
     }

     /** 使用系统已配置的 AI 润色/生成文章或动态（/creator/ai/compose）。 */
     suspend fun creatorAiCompose(
         kind: String,
         action: String,
         title: String = "",
         content: String = "",
         prompt: String = "",
     ): CreatorAiComposeDto {
         val body = buildJsonObject {
             put("kind", JsonPrimitive(kind))
             put("action", JsonPrimitive(action))
             put("title", JsonPrimitive(title))
             put("content", JsonPrimitive(content))
             put("prompt", JsonPrimitive(prompt))
         }
         val root = api.postJson("creator/ai/compose", body, timeoutMs = 160_000L) as? JsonObject
             ?: throw ApiException.Data("AI 结果为空")
         return CreatorAiComposeDto(
             title = root.str("title"),
             content = root.str("content"),
             summary = root.str("summary"),
         )
     }

     /** 读取积存金后端监控全局状态（不按账号隔离）。 */
    /**
     * 平台账户快照（/jd/account）。
     *
     * 服务端用用户自填的 Cookie 实时拉取：资产汇总、持仓明细、金价与浮动盈亏。
     * 未配置凭证时返回 configured=false 的空对象，不抛异常。
     */
    suspend fun jdAccount(): JdAccountDto {
        val root = api.getJson("jd/account") as? JsonObject ?: return JdAccountDto()
        val snap = root["snapshot"] as? JsonObject ?: JsonObject(emptyMap())
        val assets = snap["assets"] as? JsonObject ?: JsonObject(emptyMap())
        val price = snap["price"] as? JsonObject ?: JsonObject(emptyMap())
        val holdings = (snap["holdings"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            JdHoldingDto(
                orderId = o.str("order_id"),
                buyPrice = o.dbl("buy_price") ?: 0.0,
                gram = o.dbl("gram") ?: 0.0,
                orderGram = o.dbl("order_gram") ?: 0.0,
                availableGram = o.dbl("available_gram") ?: 0.0,
                holdDays = o.str("hold_days"),
                createTime = o.str("create_time"),
                cumulativePnl = o.dbl("cumulative_pnl") ?: 0.0,
            )
        } ?: emptyList()
        val trades = (snap["trades"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            JdTradeDto(
                orderId = o.str("order_id"),
                side = o.str("side"),
                gram = o.dbl("gram") ?: 0.0,
                price = o.dbl("price") ?: 0.0,
                amount = o.dbl("amount") ?: 0.0,
                fee = o.dbl("fee") ?: 0.0,
                time = o.lng("time") ?: 0L,
                statusDesc = o.str("status_desc"),
                conditional = o["conditional"]?.jsonPrimitive?.booleanOrNull ?: false,
                success = o["success"]?.jsonPrimitive?.booleanOrNull ?: true,
            )
        } ?: emptyList()
        return JdAccountDto(
            configured = root["configured"]?.jsonPrimitive?.booleanOrNull ?: false,
            savedAt = root.lng("saved_at") ?: 0L,
            jrid = snap.str("jrid"),
            goldAccount = snap.str("gold_account"),
            totalGram = assets.dbl("total_gram") ?: 0.0,
            availableGram = assets.dbl("available_gram") ?: 0.0,
            frozenGram = assets.dbl("frozen_gram") ?: 0.0,
            avgCostPrice = assets.dbl("avg_cost_price") ?: 0.0,
            totalIncome = assets.dbl("total_income") ?: 0.0,
            totalBuyGram = assets.dbl("total_buy_gram") ?: 0.0,
            totalBuyAmount = assets.dbl("total_buy_amount") ?: 0.0,
            totalSellGram = assets.dbl("total_sell_gram") ?: 0.0,
            totalSellAmount = assets.dbl("total_sell_amount") ?: 0.0,
            totalInterestGram = assets.dbl("total_interest_gram") ?: 0.0,
            buyUnconfirmGram = assets.dbl("buy_unconfirm_gram") ?: 0.0,
            buyPrice = price.dbl("buy_price") ?: 0.0,
            sellPrice = price.dbl("sell_price") ?: 0.0,
            marketValue = snap.dbl("market_value") ?: 0.0,
            floatingPnl = snap.dbl("floating_pnl") ?: 0.0,
            floatingPnlRate = snap.dbl("floating_pnl_rate") ?: 0.0,
            holdings = holdings,
            trades = trades,
            warnings = snap.strList("warnings"),
            fetchedAt = snap.lng("fetched_at") ?: 0L,
        )
    }

    /**
     * 挂单报告（/jd/orderbook）：全市场按价格档的买卖挂单分布，免登录。
     *
     * 与 /jd/history 不同，这个接口不需要平台凭证；未配置凭证也能看。
     */
    suspend fun jdOrderBook(): JdOrderBookDto {
        val root = api.getJson("jd/orderbook") as? JsonObject ?: return JdOrderBookDto()
        val book = root["book"] as? JsonObject ?: return JdOrderBookDto()
        val levels = (book["levels"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val price = o.dbl("price") ?: return@mapNotNull null
            if (price <= 0) return@mapNotNull null
            JdOrderLevelDto(
                price = price,
                buy = o.dbl("buy") ?: 0.0,
                sell = o.dbl("sell") ?: 0.0,
            )
        } ?: emptyList()
        return JdOrderBookDto(
            pair = book.str("pair"),
            price = book.dbl("price") ?: 0.0,
            floor = book.dbl("floor") ?: 0.0,
            ceil = book.dbl("ceil") ?: 0.0,
            step = book.dbl("step") ?: 0.0,
            period = book.intVal("period") ?: 0,
            at = book.lng("at") ?: 0L,
            view = book.str("view"),
            levels = levels,
            buyTotal = book.dbl("buyTotal") ?: 0.0,
            sellTotal = book.dbl("sellTotal") ?: 0.0,
            generatedAt = root.lng("generatedAt") ?: 0L,
            cached = root["cached"]?.jsonPrimitive?.booleanOrNull ?: false,
            savedAtMs = root.lng("savedAt") ?: 0L,
        )
    }

    /**
     * 逐笔成交流水（/jd/trades）。
     *
     * side="sell" 时由服务端按上游 tradeType 只取卖出，因此能翻页拿到全部卖出历史；
     * 持仓接口不返回整笔卖光的订单，卖出流水只能走这里。
     */
    suspend fun jdTrades(side: String = "", page: Int = 1, size: Int = 50): JdTradePageDto {
        val qs = buildString {
            append("jd/trades?page=").append(page)
            append("&size=").append(size)
            if (side.isNotBlank()) append("&side=").append(side)
        }
        val root = api.getJson(qs) as? JsonObject ?: return JdTradePageDto(page = page)
        val trades = (root["trades"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            JdTradeDto(
                orderId = o.str("order_id"),
                side = o.str("side"),
                gram = o.dbl("gram") ?: 0.0,
                price = o.dbl("price") ?: 0.0,
                amount = o.dbl("amount") ?: 0.0,
                fee = o.dbl("fee") ?: 0.0,
                time = o.lng("time") ?: 0L,
                statusDesc = o.str("status_desc"),
                conditional = o["conditional"]?.jsonPrimitive?.booleanOrNull ?: false,
                success = o["success"]?.jsonPrimitive?.booleanOrNull ?: true,
            )
        } ?: emptyList()
        return JdTradePageDto(
            trades = trades,
            page = root.intVal("page") ?: page,
            hasMore = root["has_more"]?.jsonPrimitive?.booleanOrNull ?: false,
        )
    }

    /**
     * 积存金价格走势（/jd/history）。
     *
     * range: realtime（当天）/ 1m / 6m / 1y / dayk（日 K）。
     * 服务端按周期换算回看天数并用 LTTB 降采样，同时给出区间极值点；
     * 未配置凭证时直接抛异常，由调用方展示「请先配置平台」的引导。
     */
    suspend fun jdHistory(range: String = "realtime", type: String = "buy"): JdTrendDto {
        val root = api.getJson("jd/history?range=$range&type=$type") as? JsonObject
            ?: return JdTrendDto(range = range)
        val points = (root["points"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val t = o.lng("t") ?: return@mapNotNull null
            val price = o.dbl("price") ?: return@mapNotNull null
            JdTrendPointDto(t = t, price = price)
        } ?: emptyList()
        val bars = (root["bars"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val t = o.lng("t") ?: return@mapNotNull null
            val open = o.dbl("open") ?: return@mapNotNull null
            val close = o.dbl("close") ?: return@mapNotNull null
            MarketCandleDto(
                t = t,
                open = open,
                high = o.dbl("high") ?: open,
                low = o.dbl("low") ?: open,
                close = close,
                // 报价接口没有成交量，这里留 0，图上不画量柱，避免用价格差冒充成交量
                volume = 0.0,
            )
        } ?: emptyList()
        fun point(o: JsonObject?): JdTrendPointDto? {
            o ?: return null
            val t = o.lng("t") ?: return null
            val price = o.dbl("price") ?: return null
            return JdTrendPointDto(t = t, price = price)
        }
        return JdTrendDto(
            range = root.str("range").ifBlank { range },
            label = root.str("label"),
            points = points,
            bars = bars,
            high = point(root["high"] as? JsonObject),
            low = point(root["low"] as? JsonObject),
            count = root.intVal("count") ?: (if (bars.isNotEmpty()) bars.size else points.size),
            generatedAt = root.lng("generated_at") ?: root.lng("generatedAt") ?: 0L,
            source = root.str("source"),
            basis = root.str("basis"),
        )
    }

    suspend fun monitorStatus(): MarketMonitorStatusDto {        val root = api.getJson("market/monitor") as? JsonObject ?: return MarketMonitorStatusDto()
        return parseMonitor(root)
    }

    /** 启用/停用后端积存金监控并设置分析周期（全局配置）。 */
    suspend fun updateMonitor(
        enabled: Boolean,
        product: String = "HAJDJCJ",
        interval: String? = null,
    ): MarketMonitorStatusDto {
        val body = buildJsonObject {
            put("enabled", JsonPrimitive(enabled))
            put("product", JsonPrimitive(product))
            if (!interval.isNullOrBlank()) put("interval", JsonPrimitive(interval))
        }
        val root = api.putJson("market/monitor", body) as? JsonObject ?: return MarketMonitorStatusDto()
        return parseMonitor(root)
    }

    /** 立即触发后端重算量化决策。 */
    suspend fun refreshMonitor(): MarketMonitorStatusDto {
        val root = api.postJson("market/monitor/refresh") as? JsonObject ?: return MarketMonitorStatusDto()
        return parseMonitor(root)
    }

    /** 发送一条 HA 测试通知，验证手机/手表推送通道。 */
    suspend fun testMonitorNotify(): MarketMonitorNotifyTestDto {
        val root = api.postJson("market/monitor/test") as? JsonObject ?: return MarketMonitorNotifyTestDto()
        return MarketMonitorNotifyTestDto(
            ok = root["ok"]?.jsonPrimitive?.booleanOrNull ?: false,
            channels = root.strList("channels"),
            errors = root.strList("errors"),
            targets = root.strList("targets"),
        )
    }

    private fun parseMonitor(o: JsonObject): MarketMonitorStatusDto {
        val cfg = o["config"] as? JsonObject ?: JsonObject(emptyMap())
        val dec = o["decision"] as? JsonObject
        val posPlan = (o["position_plan"] as? JsonObject)?.takeIf {
            it["available"]?.jsonPrimitive?.booleanOrNull == true
        }?.let { p ->
            MarketPositionPlanDto(
                holdingsGrams = p.dbl("holdings_grams") ?: 0.0,
                availableGrams = p.dbl("available_grams") ?: 0.0,
                costPrice = p.dbl("cost_price") ?: 0.0,
                livePrice = p.dbl("live_price") ?: 0.0,
                floatingPnlCny = p.dbl("floating_pnl_cny") ?: 0.0,
                floatingPnlPct = p.dbl("floating_pnl_pct") ?: 0.0,
                stopLoss = p.dbl("stop_loss") ?: 0.0,
                stopLossPct = p.dbl("stop_loss_pct") ?: 0.0,
                takeProfit1 = p.dbl("take_profit_1") ?: 0.0,
                takeProfit2 = p.dbl("take_profit_2") ?: 0.0,
                takeProfit3 = p.dbl("take_profit_3") ?: 0.0,
                takeProfit1Pct = p.dbl("take_profit_1_pct") ?: 0.0,
                takeProfit2Pct = p.dbl("take_profit_2_pct") ?: 0.0,
                takeProfit3Pct = p.dbl("take_profit_3_pct") ?: 0.0,
                effectiveStop = p.dbl("effective_stop") ?: 0.0,
                effectiveStopKind = p.str("effective_stop_kind"),
            )
        }
        return MarketMonitorStatusDto(
            config = MarketMonitorConfigDto(
                enabled = cfg["enabled"]?.jsonPrimitive?.booleanOrNull ?: false,
                product = cfg.str("product"),
                entityId = cfg.str("entity_id"),
                instanceId = cfg.lng("instance_id") ?: 0L,
                priceIntervalSec = cfg.intVal("price_interval_sec") ?: 30,
                decisionRefreshMin = cfg.intVal("decision_refresh_min") ?: 15,
                interval = cfg.str("interval"),
            ),
            supportedProducts = o.strList("supported_products"),
            running = o["running"]?.jsonPrimitive?.booleanOrNull ?: false,
            price = o.dbl("price") ?: 0.0,
            priceAtMs = o.lng("price_at_ms") ?: 0L,
            lastCheckAtMs = o.lng("last_check_at_ms") ?: 0L,
            lastCheckError = o.str("last_check_error"),
            decisionAtMs = o.lng("decision_at_ms") ?: 0L,
            decisionError = o.str("decision_error"),
            decision = dec?.let { d ->
                MarketMonitorDecisionDto(
                    asOfMs = d.lng("as_of_ms") ?: 0L,
                    product = d.str("product"),
                    price = d.dbl("price") ?: 0.0,
                    score = d.intVal("score") ?: 0,
                    scoreMax = d.intVal("score_max") ?: 7,
                    action = d.str("action"),
                    buyZone = d.array("buy_zone").mapNotNull { it.jsonPrimitive.doubleOrNull },
                    confirmRule = d.str("confirm_rule"),
                    addTrigger = d.dbl("add_trigger") ?: 0.0,
                    breakoutTrigger = d.dbl("breakout_trigger") ?: 0.0,
                    stopLoss = d.dbl("stop_loss") ?: 0.0,
                    takeProfit1 = d.dbl("take_profit_1") ?: 0.0,
                    takeProfit2 = d.dbl("take_profit_2") ?: 0.0,
                    takeProfit3 = d.dbl("take_profit_3") ?: 0.0,
                    positionCapPct = d.dbl("position_cap_pct") ?: 0.0,
                    newPositionPct = d.dbl("new_position_pct") ?: 0.0,
                    warnings = d.strList("warnings"),
                    disclaimer = d.str("disclaimer"),
                )
            },
            notifyTargets = o.strList("notify_targets"),
            lastAlerts = o.array("last_alerts").mapNotNull { el ->
                val a = el as? JsonObject ?: return@mapNotNull null
                MarketMonitorAlertDto(
                    id = a.str("id"),
                    kind = a.str("kind"),
                    title = a.str("title"),
                    message = a.str("message"),
                    price = a.dbl("price") ?: 0.0,
                    level = a.dbl("level"),
                    atMs = a.lng("at_ms") ?: 0L,
                    delivered = a["delivered"]?.jsonPrimitive?.booleanOrNull ?: false,
                    channels = a.strList("channels"),
                    notifyError = a.str("notify_error"),
                )
            },
            positionPlan = posPlan,
            disclaimer = o.str("disclaimer"),
        )
    }

    private fun parseQuant(o: JsonObject): GoldQuantDto {
        val ind = o["indicators"] as? JsonObject ?: JsonObject(emptyMap())
        val btc = o["btc"] as? JsonObject ?: JsonObject(emptyMap())
        val dec = o["decision"] as? JsonObject ?: JsonObject(emptyMap())
        val zone = dec.arr("buy_zone")?.mapNotNull { it.jsonPrimitive.doubleOrNull } ?: emptyList()
        fun bt(key: String): GoldQuantBacktestDto {
            val b = o[key] as? JsonObject ?: return GoldQuantBacktestDto()
            return GoldQuantBacktestDto(
                start = b.str("start"), end = b.str("end"), bars = b["bars"]?.jsonPrimitive?.intOrNull ?: 0,
                totalRetPct = b.dbl("total_ret_pct") ?: 0.0, maxDDPct = b.dbl("max_dd_pct") ?: 0.0,
                sharpe = b.dbl("sharpe") ?: 0.0, trades = b["trades"]?.jsonPrimitive?.intOrNull ?: 0,
                winRatePct = b.dbl("win_rate_pct") ?: 0.0,
                buyHoldRetPct = b.dbl("buyhold_ret_pct") ?: 0.0, buyHoldDDPct = b.dbl("buyhold_dd_pct") ?: 0.0,
            )
        }
        val wfObj = o["backtest_walkforward"] as? JsonObject ?: JsonObject(emptyMap())
        val wf = GoldQuantWalkForwardDto(
            foldCount = wfObj.intVal("fold_count") ?: 0,
            testBars = wfObj.intVal("test_bars") ?: 0,
            warmupBars = wfObj.intVal("warmup_bars") ?: 0,
            positiveFolds = wfObj.intVal("positive_folds") ?: 0,
            beatBuyHoldFolds = wfObj.intVal("beat_buyhold_folds") ?: 0,
            totalRetPct = wfObj.dbl("total_ret_pct") ?: 0.0,
            maxDDPct = wfObj.dbl("max_dd_pct") ?: 0.0,
            sharpe = wfObj.dbl("sharpe") ?: 0.0,
            trades = wfObj.intVal("trades") ?: 0,
            winRatePct = wfObj.dbl("win_rate_pct") ?: 0.0,
            buyHoldRetPct = wfObj.dbl("buyhold_ret_pct") ?: 0.0,
            buyHoldDDPct = wfObj.dbl("buyhold_dd_pct") ?: 0.0,
            summary = wfObj.str("summary"),
            note = wfObj.str("note"),
        )
        val senObj = o["param_sensitivity"] as? JsonObject ?: JsonObject(emptyMap())
        val sen = GoldQuantSensitivityDto(
            rows = senObj.array("rows").mapNotNull { el ->
                val r = el as? JsonObject ?: return@mapNotNull null
                GoldQuantParamRowDto(
                    group = r.str("group"),
                    value = r.str("value"),
                    isBase = r["is_base"]?.jsonPrimitive?.booleanOrNull ?: false,
                    totalRetPct = r.dbl("total_ret_pct") ?: 0.0,
                    maxDDPct = r.dbl("max_dd_pct") ?: 0.0,
                    sharpe = r.dbl("sharpe") ?: 0.0,
                    trades = r.intVal("trades") ?: 0,
                    winRatePct = r.dbl("win_rate_pct") ?: 0.0,
                )
            },
            totalCount = senObj.intVal("total_count") ?: 0,
            positiveCount = senObj.intVal("positive_count") ?: 0,
            totalRetMinPct = senObj.dbl("total_ret_min_pct") ?: 0.0,
            totalRetMaxPct = senObj.dbl("total_ret_max_pct") ?: 0.0,
            sharpeMin = senObj.dbl("sharpe_min") ?: 0.0,
            sharpeMax = senObj.dbl("sharpe_max") ?: 0.0,
            baseRetPct = senObj.dbl("base_ret_pct") ?: 0.0,
            baseSharpe = senObj.dbl("base_sharpe") ?: 0.0,
            buyHoldRetPct = senObj.dbl("buyhold_ret_pct") ?: 0.0,
            summary = senObj.str("summary"),
        )
        return GoldQuantDto(
            asOfMs = o.lng("as_of_ms") ?: 0L,
            goldPrice = o.dbl("gold_price") ?: 0.0,
            goldSeriesSource = o.str("gold_series_source"),
            goldBars = o["gold_bars"]?.jsonPrimitive?.intOrNull ?: 0,
            premiumCnyG = o.dbl("premium_cny_per_g") ?: 0.0,
            premiumSource = o.str("premium_source"),
            usdCny = o.dbl("usd_cny") ?: 0.0,
            cycle = ind.str("market_cycle"),
            support = ind.dbl("support") ?: 0.0,
            resistance = ind.dbl("resistance") ?: 0.0,
            atr = ind.dbl("atr") ?: 0.0,
            ema20 = ind.dbl("ema20") ?: 0.0,
            ema50 = o.dbl("ema50") ?: 0.0,
            ema200 = o.dbl("ema200") ?: 0.0,
            rsi14 = o.dbl("rsi14") ?: 50.0,
            macdHist = o.dbl("macd_hist") ?: 0.0,
            vol20AnnPct = o.dbl("vol_20_ann_pct") ?: 0.0,
            vol20Percentile1y = o.dbl("vol_20_percentile_1y") ?: 0.0,
            btcCycle = btc.str("cycle"),
            btcRet7dPct = btc.dbl("ret_7d_pct") ?: 0.0,
            btcRet30dPct = btc.dbl("ret_30d_pct") ?: 0.0,
            btcDdFromHighPct = btc.dbl("dd_from_high_pct") ?: 0.0,
            btcTaker7d = btc.dbl("taker_buy_ratio_7d") ?: 0.0,
            btcTaker30d = btc.dbl("taker_buy_ratio_30d") ?: 0.0,
            correlations = o.array("correlations").mapNotNull { el ->
                val c = el as? JsonObject ?: return@mapNotNull null
                GoldQuantCorrDto(
                    window = c["window"]?.jsonPrimitive?.intOrNull ?: 0,
                    pearson = c.dbl("pearson") ?: 0.0,
                    spearman = c.dbl("spearman") ?: 0.0,
                )
            },
            roll30Last = o.dbl("roll30_last") ?: 0.0,
            roll30Min180 = o.dbl("roll30_min_180d") ?: 0.0,
            roll30Max180 = o.dbl("roll30_max_180d") ?: 0.0,
            beta90 = o.dbl("beta_gold_on_btc_90d") ?: 0.0,
            scoreItems = o.array("score_items").mapNotNull { el ->
                val s = el as? JsonObject ?: return@mapNotNull null
                GoldQuantScoreItemDto(s.str("name"), s["pass"]?.jsonPrimitive?.booleanOrNull ?: false, s.str("detail"))
            },
            decision = GoldQuantDecisionDto(
                action = dec.str("action"),
                baseAction = dec.str("base_action"),
                score = dec["score"]?.jsonPrimitive?.intOrNull ?: 0,
                scoreMax = dec["score_max"]?.jsonPrimitive?.intOrNull ?: 7,
                contextBias = dec["context_bias"]?.jsonPrimitive?.intOrNull ?: 0,
                contextCapFactor = dec.dbl("context_cap_factor") ?: 1.0,
                fuseNote = dec.str("fuse_note"),
                positionCapPct = dec.dbl("position_cap_pct") ?: 0.0,
                newPositionPct = dec.dbl("new_position_pct") ?: 0.0,
                buyZoneLow = zone.getOrElse(0) { 0.0 },
                buyZoneHigh = zone.getOrElse(1) { 0.0 },
                confirmRule = dec.str("confirm_rule"),
                addTrigger = dec.dbl("add_trigger") ?: 0.0,
                breakoutTrigger = dec.dbl("breakout_trigger") ?: 0.0,
                stopLoss = dec.dbl("stop_loss") ?: 0.0,
                takeProfit1 = dec.dbl("take_profit_1") ?: 0.0,
                takeProfit2 = dec.dbl("take_profit_2") ?: 0.0,
                takeProfit3 = dec.dbl("take_profit_3") ?: 0.0,
                holderRule = dec.str("holder_rule"),
            ),
            backtestFull = bt("backtest_full"),
            backtestTest = bt("backtest_test30"),
            backtestWalkForward = wf,
            paramSensitivity = sen,
            assumptions = o.strList("assumptions"),
            risks = o.strList("risks"),
            warnings = o.strList("warnings"),
            jd = parseJd(o["jd_dimension"] as? JsonObject),
            marketContext = parseContext(o["market_context"] as? JsonObject),
            report = parseQuantReport(o["report"] as? JsonObject),
            disclaimer = o.str("disclaimer"),
        )
    }

    /** 解析完整量化分析报告；服务端旧版本无 report 字段时返回 null。 */
    private fun parseQuantReport(ro: JsonObject?): GoldQuantReportDto? {
        if (ro == null) return null
        fun horizon(el: JsonElement?): GoldQuantExpectedDto? {
            val h = el as? JsonObject ?: return null
            return GoldQuantExpectedDto(
                horizonDays = h.intVal("horizon_days") ?: 0,
                label = h.str("label"),
                meanPct = h.dbl("mean_pct") ?: 0.0,
                p05Pct = h.dbl("p05_pct") ?: 0.0,
                p25Pct = h.dbl("p25_pct") ?: 0.0,
                p50Pct = h.dbl("p50_pct") ?: 0.0,
                p75Pct = h.dbl("p75_pct") ?: 0.0,
                p95Pct = h.dbl("p95_pct") ?: 0.0,
                probLossPct = h.dbl("prob_loss_pct") ?: 0.0,
                probGain5Pct = h.dbl("prob_gain_5pct") ?: 0.0,
            )
        }
        fun risk(r: JsonObject?): GoldQuantRiskDto {
            val q = r ?: return GoldQuantRiskDto()
            return GoldQuantRiskDto(
                sampleBars = q.intVal("sample_bars") ?: 0,
                annRetPct = q.dbl("ann_ret_pct") ?: 0.0,
                annVolPct = q.dbl("ann_vol_pct") ?: 0.0,
                downsideVolPct = q.dbl("downside_vol_pct") ?: 0.0,
                sharpe = q.dbl("sharpe") ?: 0.0,
                sortino = q.dbl("sortino") ?: 0.0,
                calmar = q.dbl("calmar") ?: 0.0,
                var95Pct = q.dbl("var_95_pct") ?: 0.0,
                var99Pct = q.dbl("var_99_pct") ?: 0.0,
                cvar95Pct = q.dbl("cvar_95_pct") ?: 0.0,
                cvar99Pct = q.dbl("cvar_99_pct") ?: 0.0,
                maxDDPct = q.dbl("max_dd_pct") ?: 0.0,
                maxDDUpdate = q.str("max_dd_update"),
                currentDDPct = q.dbl("current_dd_pct") ?: 0.0,
                skew = q.dbl("skew") ?: 0.0,
                excessKurt = q.dbl("excess_kurt") ?: 0.0,
                worstDayPct = q.dbl("worst_day_pct") ?: 0.0,
                bestDayPct = q.dbl("best_day_pct") ?: 0.0,
                downDayPct = q.dbl("down_day_pct") ?: 0.0,
                roll60VolPct = q.dbl("roll60_vol_pct") ?: 0.0,
                volRegime = q.str("vol_regime"),
                betaBtc60 = q.dbl("beta_btc_60d") ?: 0.0,
                betaCrude60 = q.dbl("beta_crude_60d") ?: 0.0,
                betaSilver60 = q.dbl("beta_silver_60d") ?: 0.0,
                betaUsdcny60 = q.dbl("beta_usdcny_60d") ?: 0.0,
                stress = q.array("stress_episodes").mapNotNull { el ->
                    val s = el as? JsonObject ?: return@mapNotNull null
                    GoldQuantStressDto(
                        peakDate = s.str("peak_date"),
                        troughDate = s.str("trough_date"),
                        recoveryDate = s.str("recovery_date"),
                        depthPct = s.dbl("depth_pct") ?: 0.0,
                        declineBars = s.intVal("decline_bars") ?: 0,
                        recovered = s["recovered"]?.jsonPrimitive?.booleanOrNull ?: false,
                    )
                },
                expected = q.array("expected_returns").mapNotNull { horizon(it) },
                riskLevel = q.str("risk_level"),
                notes = q.strList("notes"),
            )
        }
        val integ = ro["integrity"] as? JsonObject ?: JsonObject(emptyMap())
        val corr = ro["correlations"] as? JsonObject ?: JsonObject(emptyMap())
        return GoldQuantReportDto(
            generatedAtMs = ro.lng("generated_at_ms") ?: 0L,
            sampleFrom = ro.str("sample_from"),
            sampleTo = ro.str("sample_to"),
            sampleBars = ro.intVal("sample_bars") ?: 0,
            coverage = ro.array("coverage").mapNotNull { el ->
                val c = el as? JsonObject ?: return@mapNotNull null
                GoldQuantCoverageDto(
                    key = c.str("key"), name = c.str("name"), category = c.str("category"), source = c.str("source"),
                    status = c.str("status"), bars = c.intVal("bars") ?: 0, from = c.str("from"), to = c.str("to"),
                    used = c["used_in_analysis"]?.jsonPrimitive?.booleanOrNull ?: false,
                    inScore = c["in_score"]?.jsonPrimitive?.booleanOrNull ?: false,
                    required = c["required"]?.jsonPrimitive?.booleanOrNull ?: false,
                    note = c.str("note"),
                )
            },
            coveragePct = ro.dbl("coverage_pct") ?: 0.0,
            integrityPassed = integ["passed"]?.jsonPrimitive?.booleanOrNull ?: false,
            integrityChecks = integ.array("checks").mapNotNull { el ->
                val c = el as? JsonObject ?: return@mapNotNull null
                GoldQuantIntegrityCheckDto(
                    id = c.str("id"), name = c.str("name"),
                    passed = c["passed"]?.jsonPrimitive?.booleanOrNull ?: false,
                    detail = c.str("detail"),
                )
            },
            availableCount = integ.intVal("available_count") ?: 0,
            usedCount = integ.intVal("used_count") ?: 0,
            unavailableCount = integ.intVal("unavailable_count") ?: 0,
            fullSample = integ["full_sample"]?.jsonPrimitive?.booleanOrNull ?: false,
            factorCount = ro.intVal("factor_count") ?: 0,
            factorSummary = ro.str("factor_summary"),
            factorTests = ro.array("factor_tests").mapNotNull { el ->
                val f = el as? JsonObject ?: return@mapNotNull null
                GoldQuantFactorTestDto(
                    key = f.str("key"), name = f.str("name"), category = f.str("category"), hypothesis = f.str("hypothesis"),
                    n = f.intVal("n") ?: 0, ic = f.dbl("ic") ?: 0.0, ic1d = f.dbl("ic_1d") ?: 0.0,
                    ic5d = f.dbl("ic_5d") ?: 0.0, ic20d = f.dbl("ic_20d") ?: 0.0,
                    icirAnn = f.dbl("ic_ir_ann") ?: 0.0, tStat = f.dbl("t_stat") ?: 0.0, pValue = f.dbl("p_value") ?: 0.0,
                    longShortPct = f.dbl("long_short_pct") ?: 0.0, effectSize = f.str("effect_size"),
                    fdrPassed = f["fdr_passed"]?.jsonPrimitive?.booleanOrNull ?: false,
                    verdict = f.str("verdict"), note = f.str("note"),
                )
            },
            corrWithGold = corr.array("with_gold").mapNotNull { el ->
                val c = el as? JsonObject ?: return@mapNotNull null
                GoldQuantCorrPairDto(
                    key = c.str("key"), label = c.str("label"), pearson = c.dbl("pearson") ?: 0.0,
                    spearman = c.dbl("spearman") ?: 0.0, roll60Pearson = c.dbl("roll60_pearson") ?: 0.0,
                    n = c.intVal("n") ?: 0, interpretation = c.str("interpretation"),
                )
            },
            risk = risk(ro["risk"] as? JsonObject),
            expected = ro.array("expected_returns").mapNotNull { horizon(it) },
            logic = ro.strList("logic"),
            decisionBasis = ro.strList("decision_basis"),
            dataGaps = ro.strList("data_gaps"),
            summary = ro.str("summary"),
            markdown = ro.str("markdown"),
        )
    }

    /** 解析跨市场与盘口维度（服务端未接入或全部源失败时缺省为 null）。 */
    private fun parseContext(c: JsonObject?): GoldQuantContextDto? {
        if (c == null) return null
        val book = (c["book"] as? JsonObject)?.let { b ->
            GoldQuantBookDto(
                snapAtMs = b.lng("snap_at_ms") ?: 0L,
                mid = b.dbl("mid") ?: 0.0,
                levels = b.intVal("levels") ?: 0,
                buyTotal = b.dbl("buy_total") ?: 0.0,
                sellTotal = b.dbl("sell_total") ?: 0.0,
                buyNear = b.dbl("buy_near") ?: 0.0,
                sellNear = b.dbl("sell_near") ?: 0.0,
                obiNear = b.dbl("obi_near") ?: 0.0,
                obiFar = b.dbl("obi_far") ?: 0.0,
                obiDepth = b.dbl("obi_depth_weighted") ?: 0.0,
                bestBid = b.dbl("best_bid") ?: 0.0,
                bestAsk = b.dbl("best_ask") ?: 0.0,
                microPrice = b.dbl("micro_price") ?: 0.0,
                microEdge = b.dbl("micro_edge_cny") ?: 0.0,
                bidWall = b.dbl("bid_wall_price") ?: 0.0,
                bidWallVol = b.dbl("bid_wall_vol") ?: 0.0,
                askWall = b.dbl("ask_wall_price") ?: 0.0,
                askWallVol = b.dbl("ask_wall_vol") ?: 0.0,
                biasText = b.str("bias_text"),
                cached = b["cached"]?.jsonPrimitive?.booleanOrNull ?: false,
                cachedAtMs = b.lng("cached_at_ms") ?: 0L,
                cacheAgeMin = b.dbl("cache_age_min") ?: 0.0,
                stale = b["stale"]?.jsonPrimitive?.booleanOrNull ?: false,
            )
        }
        val basis = (c["basis"] as? JsonObject)?.let { b ->
            GoldQuantBasisDto(
                available = b["available"]?.jsonPrimitive?.booleanOrNull ?: false,
                futuresCode = b.str("futures_code"),
                futuresName = b.str("futures_name"),
                futuresPrice = b.dbl("futures_price") ?: 0.0,
                futuresChangePct = b.dbl("futures_change_pct") ?: 0.0,
                basisCny = b.dbl("basis_cny") ?: 0.0,
                basisBps = b.dbl("basis_bps") ?: 0.0,
                state = b.str("state"),
                au9999 = b.dbl("au9999") ?: 0.0,
                london = b.dbl("london") ?: 0.0,
                innerOuterSpread = b.dbl("inner_outer_spread") ?: 0.0,
                au9999VsJd = b.dbl("au9999_vs_jd") ?: 0.0,
                au9999Valid = b["au9999_valid"]?.jsonPrimitive?.booleanOrNull ?: false,
                au9999Source = b.str("au9999_source"),
                au9999Fresh = b["au9999_fresh"]?.jsonPrimitive?.booleanOrNull ?: false,
                au9999At = b.str("au9999_at"),
                note = b.str("note"),
            )
        }
        val etf = (c["etf"] as? JsonObject)?.let { e ->
            GoldQuantEtfDto(
                available = e["available"]?.jsonPrimitive?.booleanOrNull ?: false,
                code = e.str("code"),
                name = e.str("name"),
                price = e.dbl("price") ?: 0.0,
                changePct = e.dbl("change_pct") ?: 0.0,
                calibSamples = e.intVal("calib_samples") ?: 0,
                calibFactor = e.dbl("calib_factor") ?: 0.0,
                impliedGoldPrice = e.dbl("implied_gold_price") ?: 0.0,
                channelSpreadCny = e.dbl("channel_spread_cny") ?: 0.0,
                channelValid = e["channel_valid"]?.jsonPrimitive?.booleanOrNull ?: false,
                ret5Pct = e.dbl("ret5_pct") ?: 0.0,
                ret20Pct = e.dbl("ret20_pct") ?: 0.0,
                goldRet20Pct = e.dbl("gold_ret20_pct") ?: 0.0,
                momentumGapPct = e.dbl("momentum_gap_pct") ?: 0.0,
                volumeRatio20d = e.dbl("volume_ratio_20d") ?: 0.0,
                note = e.str("note"),
            )
        }
        val gate = (c["gate"] as? JsonObject)?.let { g ->
            GoldQuantGateDto(
                trading = g["trading"]?.jsonPrimitive?.booleanOrNull ?: false,
                orderPlacement = g["order_placement"]?.jsonPrimitive?.booleanOrNull ?: false,
                closeInSeconds = g.intVal("close_in_seconds") ?: 0,
                note = g.str("note"),
            )
        }
        return GoldQuantContextDto(
            available = c["available"]?.jsonPrimitive?.booleanOrNull ?: false,
            generatedAt = c.lng("generated_at") ?: 0L,
            sources = c.strList("sources"),
            book = book,
            basis = basis,
            etf = etf,
            gate = gate,
            bias = c["bias"]?.jsonPrimitive?.intOrNull ?: 0,
            biasItems = c.array("bias_items").mapNotNull { el ->
                val s = el as? JsonObject ?: return@mapNotNull null
                GoldQuantScoreItemDto(
                    s.str("name"),
                    s["pass"]?.jsonPrimitive?.booleanOrNull ?: false,
                    s.str("detail"),
                    s["delta"]?.jsonPrimitive?.intOrNull ?: 0,
                )
            },
            capFactor = c.dbl("cap_factor") ?: 1.0,
            fuseNote = c.str("fuse_note"),
            notes = c.strList("notes"),
            warnings = c.strList("warnings"),
        )
    }

    /** 解析平台实盘维度（服务端未接入时缺省为 null）。 */
    private fun parseJd(j: JsonObject?): GoldQuantJdDto? {
        if (j == null) return null
        val q = j["quality"] as? JsonObject ?: JsonObject(emptyMap())
        val tr = j["trend"] as? JsonObject ?: JsonObject(emptyMap())
        val co = j["correlation"] as? JsonObject ?: JsonObject(emptyMap())
        val pr = j["premium"] as? JsonObject ?: JsonObject(emptyMap())
        val rk = j["risk"] as? JsonObject ?: JsonObject(emptyMap())
        val wt = j["weight"] as? JsonObject ?: JsonObject(emptyMap())
        val pos = j["position"] as? JsonObject
        val lastCorr = co.array("windows").lastOrNull() as? JsonObject
        return GoldQuantJdDto(
            available = j["available"]?.jsonPrimitive?.booleanOrNull ?: false,
            source = j.str("source"),
            dailyBars = q.intVal("daily_bars") ?: 0,
            coveragePct = q.dbl("coverage_pct") ?: 0.0,
            qualityScore = q.dbl("score") ?: 0.0,
            checks = q.array("checks").mapNotNull { el ->
                val c = el as? JsonObject ?: return@mapNotNull null
                GoldQuantScoreItemDto(c.str("name"), c["pass"]?.jsonPrimitive?.booleanOrNull ?: false, c.str("detail"))
            },
            trendDirection = tr.str("direction"),
            trendSlopeAnnPct = tr.dbl("slope_ann_pct") ?: 0.0,
            trendR2 = tr.dbl("r2") ?: 0.0,
            agreementWithSynthPct = tr.dbl("agreement_with_synth_pct") ?: 0.0,
            divergent = tr["divergent"]?.jsonPrimitive?.booleanOrNull ?: false,
            corrWindow = lastCorr?.let { it.intVal("window") ?: 0 } ?: 0,
            corrPearson = lastCorr?.let { it.dbl("pearson") ?: 0.0 } ?: 0.0,
            corrSpearman = lastCorr?.let { it.dbl("spearman") ?: 0.0 } ?: 0.0,
            beta90 = co.dbl("beta_gold_90d") ?: 0.0,
            trackingErrorAnnPct = co.dbl("tracking_error_ann_pct") ?: 0.0,
            premiumLast = pr.dbl("last_cny_per_g") ?: 0.0,
            premiumMean = pr.dbl("mean_cny_per_g") ?: 0.0,
            premiumZ = pr.dbl("zscore") ?: 0.0,
            premiumPctile = pr.dbl("percentile") ?: 0.0,
            premiumExtreme = pr["extreme"]?.jsonPrimitive?.booleanOrNull ?: false,
            vol20AnnPct = rk.dbl("vol20_ann_pct") ?: 0.0,
            volVsSynthRatio = rk.dbl("vol_vs_synth_ratio") ?: 0.0,
            maxDDPct = rk.dbl("max_dd_pct") ?: 0.0,
            var95Pct = rk.dbl("var95_pct") ?: 0.0,
            riskElevated = rk["elevated"]?.jsonPrimitive?.booleanOrNull ?: false,
            holdingsGram = pos?.let { it.dbl("holdings_grams") ?: 0.0 } ?: 0.0,
            availableGram = pos?.let { it.dbl("available_grams") ?: 0.0 } ?: 0.0,
            costPrice = pos?.let { it.dbl("cost_price") ?: 0.0 } ?: 0.0,
            floatingPnlPct = pos?.let { it.dbl("floating_pnl_pct") ?: 0.0 } ?: 0.0,
            floatingPnlCny = pos?.let { it.dbl("floating_pnl_cny") ?: 0.0 } ?: 0.0,
            weightPct = wt.dbl("total_pct") ?: 0.0,
            confidenceAdjustPct = wt.dbl("confidence_adjust_pct") ?: 0.0,
            positionCapFactor = wt.dbl("position_cap_factor") ?: 1.0,
            applied = wt["applied"]?.jsonPrimitive?.booleanOrNull ?: false,
            gate = wt.str("gate"),
            tradeFlow = (j["trade_flow"] as? JsonObject)?.let { parseTradeFlow(it) },
            keyFeatures = j.strList("key_features"),
            suggestions = j.strList("suggestions"),
            impact = j.str("impact"),
        )
    }

    /** 解析交易记录维度（服务端取不到成交流水时该字段缺省为 null）。 */
    private fun parseTradeFlow(o: JsonObject): GoldQuantTradeFlowDto = GoldQuantTradeFlowDto(
        available = o["available"]?.jsonPrimitive?.booleanOrNull ?: false,
        totalTrades = o.intVal("total_trades") ?: 0,
        failedTrades = o.intVal("failed_trades") ?: 0,
        buys = o.intVal("buys") ?: 0,
        sells = o.intVal("sells") ?: 0,
        buyGram = o.dbl("buy_gram") ?: 0.0,
        sellGram = o.dbl("sell_gram") ?: 0.0,
        buyAvgPrice = o.dbl("buy_avg_price") ?: 0.0,
        sellAvgPrice = o.dbl("sell_avg_price") ?: 0.0,
        feeTotal = o.dbl("fee_total") ?: 0.0,
        feePct = o.dbl("fee_pct_of_amount") ?: 0.0,
        realizedPnl = o.dbl("realized_pnl") ?: 0.0,
        realizedPnlPct = o.dbl("realized_pnl_pct") ?: 0.0,
        closedGram = o.dbl("closed_gram") ?: 0.0,
        closedLots = o.intVal("closed_lots") ?: 0,
        winLots = o.intVal("win_lots") ?: 0,
        winRatePct = o.dbl("win_rate_pct") ?: 0.0,
        avgHoldDays = o.dbl("avg_hold_days") ?: 0.0,
        sellVsLivePct = o.dbl("sell_vs_live_pct") ?: 0.0,
        sellOpportunityCny = o.dbl("sell_opportunity_cny") ?: 0.0,
        turnoverRatio = o.dbl("turnover_ratio") ?: 0.0,
        recent30dTrades = o.intVal("recent_30d_trades") ?: 0,
        recent90dTrades = o.intVal("recent_90d_trades") ?: 0,
        notes = o.strList("notes"),
    )

    private fun candleJson(c: MarketCandleDto): JsonObject = buildJsonObject {
        put("t", JsonPrimitive(c.t))
        put("open", JsonPrimitive(c.open))
        put("high", JsonPrimitive(c.high))
        put("low", JsonPrimitive(c.low))
        put("close", JsonPrimitive(c.close))
        put("volume", JsonPrimitive(c.volume))
    }

    private fun parseState(o: JsonObject): MarketStateDto {
        val bigIndicators = (o["big_indicators"] as? JsonObject)?.let { parseIndicators(it) }
        return MarketStateDto(
            symbol = o.str("symbol"),
            name = o.str("name"),
            interval = o.str("interval"),
            intervalSec = o.lng("interval_sec") ?: 900L,
            bigInterval = o.str("big_interval"),
            bigIntervalSec = o.lng("big_interval_sec") ?: 3600L,
            source = o.str("source"),
            price = o.dbl("price") ?: 0.0,
            priceTimeMs = o.lng("price_time_ms") ?: 0L,
            changePct = o.dbl("change_pct") ?: 0.0,
            change24hPct = o.dbl("change_24h_pct"),
            bars = o.array("bars").mapNotNull { (it as? JsonObject)?.let(::parseCandle) },
            forming = (o["forming"] as? JsonObject)?.let(::parseCandle),
            indicators = (o["indicators"] as? JsonObject)?.let(::parseIndicators) ?: MarketIndicatorsDto(),
            bigBars = o.array("big_bars").mapNotNull { (it as? JsonObject)?.let(::parseCandle) },
            bigIndicators = bigIndicators,
            orderflow = (o["orderflow"] as? JsonObject)?.let(::parseOrderflow),
            heat = (o["heat"] as? JsonObject)?.let(::parseHeat),
            ai = (o["ai"] as? JsonObject)?.let(::parseAI),
            warnings = o.strList("warnings"),
            asOfMs = o.lng("as_of_ms") ?: 0L,
        )
    }

    private fun parseCandle(o: JsonObject): MarketCandleDto = MarketCandleDto(
        t = o.lng("t") ?: 0L,
        open = o.dbl("open") ?: 0.0,
        high = o.dbl("high") ?: 0.0,
        low = o.dbl("low") ?: 0.0,
        close = o.dbl("close") ?: 0.0,
        volume = o.dbl("volume") ?: 0.0,
        quoteVolume = o.dbl("quote_volume") ?: 0.0,
    )

    private fun parseIndicators(o: JsonObject): MarketIndicatorsDto = MarketIndicatorsDto(
        atr = o.dbl("atr") ?: 0.0,
        ema20 = o.dbl("ema20") ?: 0.0,
        ma5 = o.dbl("ma5") ?: 0.0,
        ma10 = o.dbl("ma10") ?: 0.0,
        marketCycle = o.str("market_cycle").ifBlank { "震荡区间" },
        support = o.dbl("support") ?: 0.0,
        resistance = o.dbl("resistance") ?: 0.0,
        volatilityPct = o.dbl("volatility_pct") ?: 0.0,
        changePct = o.dbl("change_pct") ?: 0.0,
    )

    private fun parseFlowPoints(arr: JsonArray): List<MarketFlowPointDto> = arr.mapNotNull { el ->
        val m = el as? JsonObject ?: return@mapNotNull null
        MarketFlowPointDto(m.lng("time_ms") ?: 0L, m.dbl("value") ?: 0.0)
    }

    private fun parseOrderflow(o: JsonObject): MarketOrderflowDto {
        val f = o["futures"] as? JsonObject
        val opt = o["options"] as? JsonObject
        return MarketOrderflowDto(
            symbol = o.str("symbol"),
            period = o.str("period"),
            observedAtMs = o.lng("observed_at_ms") ?: 0L,
            futures = if (f == null) MarketFuturesDto() else MarketFuturesDto(
                symbol = f.str("symbol"),
                period = f.str("period"),
                oi = f.dbl("oi"),
                oiChangePct = f.dbl("oi_change_pct"),
                takerRatio = f.dbl("taker_ratio"),
                buyVol = f.dbl("buy_vol"),
                sellVol = f.dbl("sell_vol"),
                accountRatio = f.dbl("account_ratio"),
                longFraction = f.dbl("long_fraction"),
                shortFraction = f.dbl("short_fraction"),
                fundingRate = f.dbl("last_funding_rate"),
                nextFundingTimeMs = f.lng("next_funding_time_ms"),
                oiHistory = (f["oi_history"] as? JsonArray)?.let(::parseFlowPoints) ?: emptyList(),
                takerHistory = (f["taker_history"] as? JsonArray)?.let(::parseFlowPoints) ?: emptyList(),
                missing = f.strList("missing"),
            ),
            options = if (opt == null) MarketOptionsDto() else MarketOptionsDto(
                underlying = opt.str("underlying"),
                indexPrice = opt.dbl("index_price"),
                expiries = opt.array("expiries").mapNotNull { el ->
                    val e = el as? JsonObject ?: return@mapNotNull null
                    val walls = { key: String ->
                        e.array(key).mapNotNull { w ->
                            val wo = w as? JsonObject ?: return@mapNotNull null
                            MarketOptionWallDto(wo.dbl("strike") ?: 0.0, wo.dbl("oi") ?: 0.0, wo.dbl("oi_usd"))
                        }
                    }
                    MarketOptionExpiryDto(
                        expiry = e.str("expiry"),
                        expiryMs = e.lng("expiry_ms") ?: 0L,
                        hoursToExpiry = e.dbl("hours_to_expiry") ?: 0.0,
                        pcrOi = e.dbl("pcr_oi"),
                        maxPain = e.dbl("max_pain"),
                        atmStrike = e.dbl("atm_strike"),
                        atmIv = e.dbl("atm_iv"),
                        rr25 = e.dbl("rr25"),
                        callWall = e.dbl("call_wall"),
                        putWall = e.dbl("put_wall"),
                        callOi = e.dbl("call_oi"),
                        putOi = e.dbl("put_oi"),
                        gammaPeakStrike = e.dbl("gamma_peak_strike"),
                        callWalls = walls("call_walls"),
                        putWalls = walls("put_walls"),
                        missing = e.strList("missing"),
                    )
                },
                missing = opt.strList("missing"),
            ),
            text = o.str("text"),
            warnings = o.strList("warnings"),
        )
    }

    private fun parseAI(o: JsonObject): MarketAIStateDto {
        val a = o["analysis"] as? JsonObject
        return MarketAIStateDto(
            status = o.str("status").ifBlank { "idle" },
            symbol = o.str("symbol"),
            interval = o.str("interval"),
            startedAtMs = o.lng("started_at_ms") ?: 0L,
            finishedAtMs = o.lng("finished_at_ms") ?: 0L,
            analysis = a?.let {
                MarketAIAnalysisDto(
                    cycle = it.str("cycle"),
                    bias = it.str("bias"),
                    action = it.str("action"),
                    summary = it.str("summary"),
                    support = it.dbl("support"),
                    resistance = it.dbl("resistance"),
                    entryZone = it.dbl("entry_zone"),
                    stopLoss = it.dbl("stop_loss"),
                    takeProfit1 = it.dbl("take_profit_1"),
                    takeProfit2 = it.dbl("take_profit_2"),
                    riskReward = it.dbl("risk_reward"),
                    scenarios = it.strList("scenarios"),
                    risks = it.strList("risks"),
                    parsed = it["parsed"]?.jsonPrimitive?.contentOrNull == "true",
                )
            },
            error = o.str("error"),
            disclaimer = o.str("disclaimer"),
        )
    }

    private fun parseHeat(o: JsonObject): MarketHeatDto {
        val prof = o["profile"] as? JsonObject
        return MarketHeatDto(
            symbol = o.str("symbol"),
            bin = o.dbl("bin") ?: 1.0,
            columnSec = o.lng("column_sec")?.toInt() ?: 60,
            windowMinutes = o.lng("window_minutes")?.toInt() ?: 120,
            startedAtMs = o.lng("started_at_ms") ?: 0L,
            error = o.str("error"),
            columns = o.array("columns").mapNotNull { el ->
                val c = el as? JsonObject ?: return@mapNotNull null
                val cells = c.array("c").mapNotNull { ce ->
                    val pair = ce as? JsonArray ?: return@mapNotNull null
                    if (pair.size < 2) return@mapNotNull null
                    val idx = pair[0].jsonPrimitive.doubleOrNull?.toInt() ?: return@mapNotNull null
                    val v = pair[1].jsonPrimitive.doubleOrNull ?: return@mapNotNull null
                    idx to v
                }
                if (cells.isEmpty()) null else MarketHeatColumnDto(c.lng("t") ?: 0L, cells)
            },
            profile = prof?.let {
                MarketVolumeProfileDto(
                    method = it.str("method").ifBlank { "estimated" },
                    bin = it.dbl("bin") ?: 1.0,
                    hours = it.lng("hours")?.toInt() ?: 72,
                    poc = it.dbl("poc") ?: 0.0,
                    valPrice = it.dbl("val") ?: 0.0,
                    vah = it.dbl("vah") ?: 0.0,
                    total = it.dbl("total") ?: 0.0,
                    rows = it.array("rows").mapNotNull { row ->
                        val ro = row as? JsonObject ?: return@mapNotNull null
                        MarketProfileRowDto(
                            price = ro.dbl("price") ?: 0.0,
                            volume = ro.dbl("volume") ?: 0.0,
                            ratio = ro.dbl("ratio") ?: 0.0,
                        )
                    },
                    hvn = it.array("hvn").mapNotNull { d -> d.jsonPrimitive.doubleOrNull },
                )
            },
            observedAtMs = o.lng("observed_at_ms") ?: 0L,
        )
    }
}

private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
private fun JsonObject.array(key: String): JsonArray = arr(key) ?: JsonArray(emptyList())
private fun JsonObject.str(key: String): String {
    val el = this[key] ?: return ""
    val p = el.jsonPrimitive
    return if (p is kotlinx.serialization.json.JsonNull) "" else p.contentOrNull ?: ""
}
private fun JsonObject.strList(key: String): List<String> =
    array(key).mapNotNull { it.jsonPrimitive.contentOrNull }
private fun JsonObject.dbl(key: String): Double? = this[key]?.jsonPrimitive?.doubleOrNull
private fun JsonObject.lng(key: String): Long? = this[key]?.jsonPrimitive?.longOrNull
private fun JsonObject.intVal(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull

/** 创作者中心接入状态（/creator/status）。 */
data class CreatorStatusDto(
    val configured: Boolean = false,
    val creatorOk: Boolean = false,
    val uid: String = "",
    val userName: String = "",
    val userLevel: Int = 0,
    val avatar: String = "",
    val message: String = "",
)

/** 最近一次量化报告的发布预览（/creator/preview）。 */
data class CreatorPreviewDto(
    val title: String = "",
    val summary: String = "",
    val markdown: String = "",
    val previewText: String = "",
    val markdownChars: Int = 0,
    val blockCount: Int = 0,
    val reportAtMs: Long = 0L,
)

/** 发布/存草稿结果（/creator/publish）。 */
data class CreatorPublishDto(
    val ok: Boolean = false,
    val mode: String = "",
    val title: String = "",
    val articleId: Long = 0L,
    val url: String = "",
    val raw: JsonObject = JsonObject(emptyMap()),
)

/** 动态/视频发布结果。 */
data class CreatorActionResultDto(
    val ok: Boolean = false,
    val title: String = "",
    val content: String = "",
    val raw: JsonObject = JsonObject(emptyMap()),
)

/** AI 润色/生成结果（/creator/ai/compose）。 */
data class CreatorAiComposeDto(
    val title: String = "",
    val content: String = "",
    val summary: String = "",
)

/** 创作者中心最近文章列表单项（/creator/articles）。 */
data class CreatorArticleDto(
    val id: Long = 0L,
    val pageId: String = "",
    val name: String = "",
    val summary: String = "",
    val coverImageUrl: String = "",
    val shareUrl: String = "",
    val readNum: Long = 0L,
    val likeNum: Long = 0L,
    val commentNum: Long = 0L,
    val modifiedTime: String = "",
)
