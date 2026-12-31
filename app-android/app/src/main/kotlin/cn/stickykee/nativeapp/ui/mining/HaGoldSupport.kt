package cn.stickykee.nativeapp.ui.mining

import cn.stickykee.nativeapp.common.api.MarketAIStateDto
import cn.stickykee.nativeapp.common.api.MarketCandleDto
import cn.stickykee.nativeapp.common.api.MarketGoldQuoteDto
import cn.stickykee.nativeapp.common.api.MarketIndicatorsDto
import cn.stickykee.nativeapp.common.api.MarketPriceDto
import cn.stickykee.nativeapp.common.api.MarketStateDto
import cn.stickykee.nativeapp.common.model.DisplayEntity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** HA 实盘看盘数据源常量：积存金实盘。 */
const val HA_GOLD_SOURCE = "ha"
const val HA_GOLD_SYMBOL = "HAJDJCJ"
const val HA_GOLD_ENTITY_ID = "sensor.jing_dong_huang_jin_ji_cun_jin"
const val HA_GOLD_NAME = "积存金"
const val HA_GOLD_UNIT = "元/克"
private const val HA_GOLD_TD_ENTITY_ID = "sensor.huang_jin_t_d"
private const val HA_GOLD_LONDON_ENTITY_ID = "sensor.lun_dun_jin"
private const val TROY_OUNCE_GRAMS = 31.1035

/** 黄金价格对比（仅参考，不构成交易建议）。 */
data class HaGoldComparison(
    val xauPrice: Double? = null,
    val xauChangePct: Double? = null,
    val impliedUsdCny: Double? = null,
    val xauCnyPerGram: Double? = null,
    val spreadVsXauCny: Double? = null,
    val spreadVsXauPct: Double? = null,
    val goldTdPrice: Double? = null,
    val goldTdChangePct: Double? = null,
    val spreadVsTd: Double? = null,
    val spreadVsTdPct: Double? = null,
    val dxyPrice: Double? = null,
    val dxyChangePct: Double? = null,
) {
    val hasComparison: Boolean
        get() = xauPrice != null || goldTdPrice != null
}

/** HA 积存金快照：复用 MarketStateDto 承载图表/AI 状态，并附带持仓与对比信息。 */
data class HaGoldSnapshot(
    val market: MarketStateDto,
    val prevClose: Double?,
    val changeAmount: Double?,
    val updatedAtMs: Long,
    val holdingsGrams: Double?,
    val costPrice: Double?,
    val comparison: HaGoldComparison,
) {
    val price: Double get() = market.price
    val holdingsValue: Double? get() = holdingsGrams?.let { it * market.price }
    val profit: Double? get() = if (holdingsGrams != null && costPrice != null) holdingsGrams * (market.price - costPrice) else null
    val profitPct: Double? get() = if (costPrice != null && costPrice > 0) (market.price / costPrice - 1) * 100 else null
    val hasHoldings: Boolean get() = (holdingsGrams != null && holdingsGrams > 0) || (costPrice != null && costPrice > 0)
}

fun haIntervalSec(interval: String): Long = when (interval) {
    "5m" -> 300L
    "15m" -> 900L
    "30m" -> 1800L
    "1h" -> 3600L
    "4h" -> 14400L
    "1d" -> 86400L
    else -> 900L
}

fun haBigInterval(interval: String): String = when (interval) {
    "5m", "15m", "30m" -> "1h"
    "1h", "4h" -> "1d"
    else -> interval
}

/** 按周期选择 HA 历史回看范围，兼顾采样点数量与聚合柱数。 */
fun haHistoryRangeSec(interval: String): Long = when (interval) {
    "5m" -> 18 * 3600L
    "15m" -> 2 * 86400L
    "30m" -> 4 * 86400L
    "1h" -> 8 * 86400L
    "4h" -> 30 * 86400L
    "1d" -> 180 * 86400L
    else -> 2 * 86400L
}

private fun JsonObject.attrText(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

private fun parseAttrDouble(raw: String?): Double? =
    raw?.trim()?.replace(",", "")?.removeSuffix("%")?.removePrefix("¥")?.toDoubleOrNull()

private fun parseAttrPct(raw: String?): Double? = parseAttrDouble(raw)

private fun parseHaTime(raw: String?): Long? {
    if (raw.isNullOrBlank()) return null
    runCatching { return Instant.parse(raw.trim()).toEpochMilli() }
    val patterns = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss", "yyyy/MM/dd HH:mm:ss")
    for (pat in patterns) {
        val parsed = runCatching {
            SimpleDateFormat(pat, Locale.ROOT).apply { timeZone = java.util.TimeZone.getTimeZone("Asia/Shanghai") }
                .parse(raw.trim())?.time
        }.getOrNull()
        if (parsed != null) return parsed
    }
    return null
}

/** 从 HA 实体属性读取昨收、涨跌幅、涨跌额与时间。 */
fun DisplayEntity.haAttrDouble(key: String): Double? {
    val obj = attributes as? JsonObject ?: return null
    return parseAttrDouble(obj.attrText(key))
}

fun DisplayEntity.haAttrText(key: String): String? {
    val obj = attributes as? JsonObject ?: return null
    return obj.attrText(key)
}

fun buildHaGoldComparison(
    price: Double,
    xauQuote: MarketPriceDto?,
    entities: Map<String, DisplayEntity>,
): HaGoldComparison {
    val tdEntity = entities[HA_GOLD_TD_ENTITY_ID]
    val tdPrice = tdEntity?.state?.trim()?.toDoubleOrNull()?.takeIf { it > 0 }
    val tdChange = tdEntity?.haAttrDouble("涨跌幅")
    val london = entities[HA_GOLD_LONDON_ENTITY_ID]?.state?.trim()?.toDoubleOrNull()?.takeIf { it > 0 }
    // 伦敦金为美元/盎司报价；用国内黄金T+D 与伦敦金推算市场隐含 USD/CNY，仅用于同单位对比。
    val impliedFx = if (tdPrice != null && london != null) {
        (tdPrice * TROY_OUNCE_GRAMS / london).takeIf { it in 4.0..10.0 }
    } else null
    val xauPrice = xauQuote?.price?.takeIf { it > 0 }
    val xauCny = if (xauPrice != null && impliedFx != null) xauPrice * impliedFx / TROY_OUNCE_GRAMS else null
    val spreadXau = if (xauCny != null) price - xauCny else null
    val spreadXauPct = if (spreadXau != null && xauCny != null && xauCny > 0) spreadXau / xauCny * 100 else null
    val spreadTd = if (tdPrice != null) price - tdPrice else null
    val spreadTdPct = if (spreadTd != null && tdPrice != null) spreadTd / tdPrice * 100 else null
    return HaGoldComparison(
        xauPrice = xauPrice,
        xauChangePct = xauQuote?.change24hPct,
        impliedUsdCny = impliedFx,
        xauCnyPerGram = xauCny,
        spreadVsXauCny = spreadXau,
        spreadVsXauPct = spreadXauPct,
        goldTdPrice = tdPrice,
        goldTdChangePct = tdChange,
        spreadVsTd = spreadTd,
        spreadVsTdPct = spreadTdPct,
    )
}

/** 把 HA 历史状态点按固定周期聚合成 OHLC 柱，并把最新价并入当前柱。 */
fun buildHaCandles(
    points: List<ChartPoint>,
    bucketSec: Long,
    livePrice: Double,
    nowMs: Long,
    maxBars: Int = 90,
): List<MarketCandleDto> {
    val bucketMs = bucketSec.coerceAtLeast(60L) * 1000L
    val cleaned = points.filter { it.t <= nowMs + bucketMs && it.v > 0 && it.v.isFinite() }.sortedBy { it.t }
    val grouped = cleaned.groupBy { it.t / bucketMs }
    val result = ArrayList<MarketCandleDto>(min(maxBars, grouped.size + 1))
    for (key in grouped.keys.sorted()) {
        val bucket = grouped.getValue(key)
        if (bucket.isEmpty()) continue
        val open = bucket.first().v
        val close = bucket.last().v
        val high = bucket.maxOf { it.v }
        val low = bucket.minOf { it.v }
        val vol = bucket.zipWithNext().sumOf { abs(it.second.v - it.first.v) }.times(1000.0)
        result += MarketCandleDto(key * bucketSec, open, high, low, close, vol)
    }
    val liveBucket = (nowMs / bucketMs) * bucketSec
    val prevClose = result.lastOrNull()?.close ?: livePrice
    val liveIdx = result.indexOfLast { it.t == liveBucket }
    if (liveIdx >= 0) {
        val c = result[liveIdx]
        result[liveIdx] = c.copy(
            high = max(c.high, livePrice),
            low = min(c.low, livePrice),
            close = livePrice,
            volume = max(c.volume, abs(livePrice - prevClose) * 1000.0),
        )
    } else {
        result += MarketCandleDto(liveBucket, prevClose, max(prevClose, livePrice), min(prevClose, livePrice), livePrice, abs(livePrice - prevClose) * 1000.0)
    }
    return if (result.size > maxBars) result.takeLast(maxBars) else result
}

private fun ema(values: List<Double>, period: Int): Double {
    if (values.isEmpty()) return 0.0
    val k = 2.0 / (period + 1)
    var e = values.first()
    for (i in 1 until values.size) {
        e = values[i] * k + e * (1 - k)
    }
    return e
}

private fun atr(bars: List<MarketCandleDto>, period: Int): Double {
    if (bars.size < 2) return 0.0
    val trs = (1 until bars.size).map { i ->
        val prevClose = bars[i - 1].close
        max(
            bars[i].high - bars[i].low,
            max(abs(bars[i].high - prevClose), abs(bars[i].low - prevClose)),
        )
    }
    return trs.takeLast(period).average()
}

private fun classifyHaCycle(closes: List<Double>, price: Double, atrValue: Double): String {
    if (closes.size < 3 || price <= 0) return "震荡区间"
    val look = closes.takeLast(min(20, closes.size))
    val n = look.size
    val xMean = (n - 1) / 2.0
    val yMean = look.average()
    var num = 0.0
    var den = 0.0
    for (i in look.indices) {
        val dx = i - xMean
        num += dx * (look[i] - yMean)
        den += dx * dx
    }
    val slope = if (den > 0) num / den else 0.0
    val move = slope * n
    val movePct = move / price * 100.0
    val atrRatio = if (atrValue > 0) move / atrValue else movePct
    return when {
        movePct > 0 && (movePct >= 1.2 || atrRatio >= 2.0) -> "极速上涨"
        movePct > 0.15 && move >= 0 -> "上涨通道"
        movePct < 0 && (movePct <= -1.2 || atrRatio <= -2.0) -> "极速下跌"
        movePct < -0.15 && move <= 0 -> "下跌通道"
        else -> "震荡区间"
    }
}

fun buildHaIndicators(
    bars: List<MarketCandleDto>,
    livePrice: Double,
    fallbackChangePct: Double,
): MarketIndicatorsDto {
    if (bars.isEmpty()) {
        return MarketIndicatorsDto(marketCycle = "震荡区间", changePct = fallbackChangePct, support = livePrice, resistance = livePrice)
    }
    val closes = bars.map { it.close }
    val ma5 = if (closes.size >= 5) closes.takeLast(5).average() else closes.average()
    val ma10 = if (closes.size >= 10) closes.takeLast(10).average() else closes.average()
    val ema20 = ema(closes, 20)
    val atrValue = atr(bars, 14)
    val recent = bars.takeLast(min(40, bars.size))
    val support = recent.minOf { it.low }
    val resistance = recent.maxOf { it.high }
    val rets = bars.zipWithNext().mapNotNull { (a, b) ->
        if (a.close > 1e-9) (b.close - a.close) / a.close else null
    }
    val volPct = if (rets.size >= 2) {
        val mean = rets.average()
        sqrt(rets.sumOf { (it - mean).pow(2) } / (rets.size - 1)) * sqrt(252.0) * 100
    } else 0.0
    val changePct = if (bars.size >= 2 && bars[bars.size - 2].close > 1e-9) {
        (livePrice / bars[bars.size - 2].close - 1) * 100
    } else fallbackChangePct
    return MarketIndicatorsDto(
        atr = atrValue,
        ema20 = ema20,
        ma5 = ma5,
        ma10 = ma10,
        marketCycle = classifyHaCycle(closes, livePrice, atrValue),
        support = support,
        resistance = resistance,
        volatilityPct = volPct,
        changePct = changePct,
    )
}

/**
 * 构造 HA 积存金看盘快照；实体状态不是有效数字时返回 null。
 * 历史由 HA 状态记录聚合，只用于趋势参考，不代表交易所逐笔 K 线。
 */
fun buildHaGoldSnapshot(
    entity: DisplayEntity,
    points: List<ChartPoint>,
    interval: String,
    xauQuote: MarketPriceDto?,
    entities: Map<String, DisplayEntity>,
    holdingsGrams: Double?,
    costPrice: Double?,
    ai: MarketAIStateDto?,
    nowMs: Long = System.currentTimeMillis(),
): HaGoldSnapshot? {
    val livePrice = entity.state.trim().toDoubleOrNull()?.takeIf { it > 0 && it.isFinite() } ?: return null
    val prevClose = entity.haAttrDouble("昨日价格") ?: entity.haAttrDouble("昨收")
    val changeAmountAttr = entity.haAttrDouble("涨跌额")
    val changePctAttr = entity.haAttrDouble("涨跌幅")
    val firstPoint = points.firstOrNull()?.v?.takeIf { it > 0 }
    val changePct = changePctAttr ?: when {
        prevClose != null -> (livePrice / prevClose - 1) * 100
        firstPoint != null -> (livePrice / firstPoint - 1) * 100
        else -> 0.0
    }
    val changeAmount = changeAmountAttr ?: prevClose?.let { livePrice - it }
    val updatedAt = parseHaTime(entity.haAttrText("时间")) ?: parseHaTime(entity.lastUpdated) ?: nowMs
    val iv = interval
    val ivSec = haIntervalSec(iv)
    val bars = buildHaCandles(points, ivSec, livePrice, nowMs, 90)
    val bigIv = haBigInterval(iv)
    val bigSec = haIntervalSec(bigIv)
    val bigBars = buildHaCandles(points, bigSec, livePrice, nowMs, 60)
    val indicators = buildHaIndicators(bars, livePrice, changePct)
    val bigIndicators = if (bigBars.size >= 2) buildHaIndicators(bigBars, livePrice, changePct) else null
    val comparison = buildHaGoldComparison(livePrice, xauQuote, entities)
    val warnings = buildList {
        if (bars.size < 5) add("HA 历史采样点较少，均线与支撑阻力仅供参考")
        add("现价来自 HA 传感器；下方走势图取自京东金融积存金实时报价，非交易所逐笔 K 线")
    }
    val market = MarketStateDto(
        symbol = HA_GOLD_SYMBOL,
        name = HA_GOLD_NAME,
        interval = iv,
        intervalSec = ivSec,
        bigInterval = bigIv,
        bigIntervalSec = bigSec,
        source = HA_GOLD_SOURCE,
        price = livePrice,
        priceTimeMs = updatedAt,
        changePct = changePct,
        change24hPct = null,
        bars = bars,
        forming = null,
        indicators = indicators,
        bigBars = bigBars,
        bigIndicators = bigIndicators,
        orderflow = null,
        heat = null,
        ai = ai,
        warnings = warnings,
        asOfMs = nowMs,
    )
    return HaGoldSnapshot(
        market = market,
        prevClose = prevClose,
        changeAmount = changeAmount,
        updatedAtMs = updatedAt,
        holdingsGrams = holdingsGrams,
        costPrice = costPrice,
        comparison = comparison,
    )
}

/** 由服务端独立行情构造积存金看盘快照，不依赖任何外部设备实体。 */
fun buildStandaloneGoldSnapshot(
    quote: MarketGoldQuoteDto,
    holdingsGrams: Double?,
    costPrice: Double?,
    ai: MarketAIStateDto?,
    nowMs: Long = System.currentTimeMillis(),
): HaGoldSnapshot? {
    val livePrice = quote.price.takeIf { it > 0 && it.isFinite() } ?: return null
    val iv = quote.interval.ifBlank { "15m" }
    val ivSec = haIntervalSec(iv)
    val bigIv = quote.bigInterval.ifBlank { haBigInterval(iv) }
    val bigSec = haIntervalSec(bigIv)
    val prevClose = quote.prevClose?.takeIf { it > 0 }
    val changePct = quote.changePct ?: prevClose?.let { (livePrice / it - 1) * 100 } ?: 0.0
    val changeAmount = quote.changeAmount ?: prevClose?.let { livePrice - it }
    val updatedAt = quote.updatedAtMs.takeIf { it > 0 } ?: nowMs
    val bars = quote.bars.ifEmpty {
        listOf(MarketCandleDto((updatedAt / 1000L).coerceAtLeast(1L), livePrice, livePrice, livePrice, livePrice, 0.0))
    }
    val bigBars = quote.bigBars
    val indicators = buildHaIndicators(bars, livePrice, changePct)
    val bigIndicators = if (bigBars.size >= 2) buildHaIndicators(bigBars, livePrice, changePct) else null
    val r = quote.reference
    val comparison = HaGoldComparison(
        xauPrice = r["xauusdt_price"],
        xauChangePct = r["xauusdt_change_pct"],
        impliedUsdCny = r["implied_usd_cny"],
        xauCnyPerGram = r["xau_cny_per_gram"],
        spreadVsXauCny = r["spread_vs_xau_cny"],
        spreadVsXauPct = r["spread_vs_xau_pct"],
        goldTdPrice = r["gold_td_price"],
        goldTdChangePct = r["gold_td_change_pct"],
        spreadVsTd = r["spread_vs_td"],
        spreadVsTdPct = r["spread_vs_td_pct"],
        dxyPrice = r["dxy_price"],
        dxyChangePct = r["dxy_change_pct"],
    )
    val warnings = buildList {
        if (bars.size < 5) add("行情采样点较少，均线与支撑阻力仅供参考")
        add("现价来自公开实时报价，走势由公开分时/历史行情聚合，非交易所逐笔 K 线")
    }
    val market = MarketStateDto(
        symbol = HA_GOLD_SYMBOL,
        name = quote.name.ifBlank { HA_GOLD_NAME },
        interval = iv,
        intervalSec = ivSec,
        bigInterval = bigIv,
        bigIntervalSec = bigSec,
        source = HA_GOLD_SOURCE,
        price = livePrice,
        priceTimeMs = updatedAt,
        changePct = changePct,
        change24hPct = null,
        bars = bars,
        forming = null,
        indicators = indicators,
        bigBars = bigBars,
        bigIndicators = bigIndicators,
        orderflow = null,
        heat = null,
        ai = ai,
        warnings = warnings,
        asOfMs = nowMs,
    )
    return HaGoldSnapshot(
        market = market,
        prevClose = prevClose,
        changeAmount = changeAmount,
        updatedAtMs = updatedAt,
        holdingsGrams = holdingsGrams,
        costPrice = costPrice,
        comparison = comparison,
    )
}

/** 生成发给后端 AI 分析任务的黄金对比字段。 */
fun HaGoldComparison.toAiReference(): Map<String, Double?> = mapOf(
    "xauusdt_price" to xauPrice,
    "xauusdt_change_pct" to xauChangePct,
    "implied_usd_cny" to impliedUsdCny,
    "xau_cny_per_gram" to xauCnyPerGram,
    "spread_vs_xau_cny" to spreadVsXauCny,
    "spread_vs_xau_pct" to spreadVsXauPct,
    "gold_td_price" to goldTdPrice,
    "gold_td_change_pct" to goldTdChangePct,
    "spread_vs_td" to spreadVsTd,
    "spread_vs_td_pct" to spreadVsTdPct,
    "dxy_price" to dxyPrice,
    "dxy_change_pct" to dxyChangePct,
)

fun formatHaPrice(value: Double): String = String.format(Locale.ROOT, "%.2f", value)
fun formatHaSigned(value: Double): String = String.format(Locale.ROOT, "%+.2f", value)
