package cn.stickykee.nativeapp.ui.mining

import android.content.Context
import cn.stickykee.nativeapp.common.api.EntityApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.Random
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** 数据分析统一数据模型：折线图 / K 线 / 传感器洞察共用。 */
data class ChartPoint(val t: Long, val v: Double)

data class Candle(
    val t: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
)

data class SensorSeries(
    val points: List<ChartPoint>,
    val simulated: Boolean,
    val sourceTitle: String,
    val unit: String = "",
)

data class SensorInsight(
    val first: Double,
    val last: Double,
    val change: Double,
    val changePct: Double,
    val min: Double,
    val max: Double,
    val avg: Double,
    val volatilityPct: Double,
    val trend: String,
    val summary: String,
)

data class MarketAsset(
    val id: String,
    val name: String,
    val code: String,
    val unit: String,
    val decimals: Int,
    val basePrice: Double,
    val seed: Long,
    val drift: Double,
    val volatility: Double,
    val volumeScale: Double,
)

val MARKET_ASSETS = listOf(
    MarketAsset("sh000001", "上证指数", "000001.SH", "点", 2, 3260.0, 11L, 0.00035, 0.0095, 3.2e8),
    MarketAsset("sh000300", "沪深300", "000300.SH", "点", 2, 3880.0, 23L, 0.00030, 0.0105, 1.8e8),
    MarketAsset("au9999", "黄金现货", "Au99.99", "元/克", 2, 612.0, 37L, 0.00042, 0.0065, 5.6e4),
    MarketAsset("fund_mix", "偏股基金", "混合型示例", "净值", 4, 1.4280, 53L, 0.00038, 0.0085, 6.2e7),
)

data class MarketSeries(
    val candles: List<Candle>,
    val simulated: Boolean,
    val sourceTitle: String,
)

data class MarketInsight(
    val last: Double,
    val change: Double,
    val changePct: Double,
    val periodHigh: Double,
    val periodLow: Double,
    val ma5: Double?,
    val ma10: Double?,
    val trend: String,
    val trendDetail: String,
    val volatilityPct: Double,
    val support: Double,
    val resistance: Double,
)

/** 传感器可用的图表类型；智能模式会按数据形态自动选择。 */
enum class SensorChartKind { LINE, AREA, BAR, HISTOGRAM }

data class SensorChartAdvice(val kind: SensorChartKind, val reason: String)

/** 行情图表类型；智能模式默认优先 K 线，样本异常时回退折线。 */
enum class MarketChartKind { CANDLE, LINE, AREA, VOLUME }

data class MarketChartAdvice(val kind: MarketChartKind, val reason: String)

/** 直方图分箱：数值区间 [start, end] 与落入其中的采样点数。 */
data class HistBin(val start: Double, val end: Double, val count: Int, val ratio: Double)

object DataMiningEngine {

    suspend fun loadHistory(
        api: EntityApi,
        entityId: String,
        rangeSec: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): List<ChartPoint> = withContext(Dispatchers.IO) {
        val end = nowMs / 1000
        val start = end - rangeSec
        val root = api.history(entityId, start.toString(), end.toString())
        parseHistoryPoints(root)
    }

    /** 兼容 HA history 的分组数组与单层数组；数值才保留，按时间排序。 */
    fun parseHistoryPoints(root: JsonElement?): List<ChartPoint> {
        val arr = root as? JsonArray ?: return emptyList()
        val records = mutableListOf<JsonObject>()
        for (group in arr) {
            val ga = group as? JsonArray
            if (ga != null) ga.forEach { (it as? JsonObject)?.let(records::add) }
            else (group as? JsonObject)?.let(records::add)
        }
        val raw = records.mapNotNull { o ->
            val v = o["state"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val ts = o["last_changed"]?.jsonPrimitive?.content
                ?: o["last_updated"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val t = parseTimeMs(ts) ?: return@mapNotNull null
            ChartPoint(t, v)
        }.sortedBy { it.t }
        if (raw.size <= 240) return raw
        // 桌面/手机 Canvas 不需要上千点：等距抽样并保留首尾
        val step = (raw.size - 1) / 239.0
        return (0 until 240).map { i -> raw[(i * step).toInt().coerceIn(0, raw.lastIndex)] }.distinctBy { it.t }
    }

    private fun parseTimeMs(raw: String): Long? {
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm:ss",
        )
        for (pat in patterns) {
            val tzUtc = pat.endsWith("'Z'")
            runCatching {
                SimpleDateFormat(pat, Locale.ROOT).apply {
                    if (tzUtc) timeZone = java.util.TimeZone.getTimeZone("UTC")
                }.parse(raw)?.time
            }.getOrNull()?.let { return it }
        }
        return raw.toDoubleOrNull()?.let { (it * if (it < 1e12) 1000 else 1).toLong() }
    }

    /**
     * 把实体当前状态并入历史曲线。绑定实体但历史样本稀疏时，至少保留当前 HA 数值，
     * 不能再用模拟序列替代已绑定的真实实体。
     */
    fun mergeCurrentState(
        points: List<ChartPoint>,
        state: String,
        lastUpdated: String?,
    ): List<ChartPoint> {
        val current = state.toDoubleOrNull() ?: return points
        val t = parseTimeMs(lastUpdated.orEmpty()) ?: System.currentTimeMillis()
        val merged = points.toMutableList()
        val existing = merged.indexOfLast { abs(it.t - t) <= 60_000L }
        if (existing >= 0) {
            merged[existing] = ChartPoint(t, current)
        } else {
            merged.add(ChartPoint(t, current))
        }
        return merged.sortedBy { it.t }.distinctBy { it.t }
    }

    // ------------------------------------------------------------------ 传感器模拟/分析

    /** 无实体/无历史时的演示序列：确定性种子，同一数据源每次打开一致。 */
    fun simulatedSensorSeries(
        sourceId: String,
        rangeSec: Long,
        nowMs: Long = System.currentTimeMillis(),
        unit: String = "",
    ): List<ChartPoint> {
        val seed = sourceId.hashCode().toLong()
        val rnd = Random(seed)
        val count = 72
        val end = nowMs
        val start = end - rangeSec * 1000L
        val base = when {
            sourceId.contains("temp") -> 23.5
            sourceId.contains("humid") -> 56.0
            sourceId.contains("power") -> 168.0
            sourceId.contains("co2") -> 720.0
            sourceId.contains("pm") -> 38.0
            else -> 42.0 + (abs(seed) % 28)
        }
        val amp = base * 0.055
        val trend = ((seed % 7) - 3) * amp * 0.05
        val phase = (abs(seed) % 100) / 100.0 * 6.28
        val out = ArrayList<ChartPoint>(count)
        var walk = 0.0
        for (i in 0 until count) {
            val p = i / (count - 1.0)
            val t = (start + p * (end - start)).toLong()
            val wave = kotlin.math.sin(p * 6.28 * 1.6 + phase) * amp +
                kotlin.math.sin(p * 6.28 * 0.55 + phase / 2) * amp * 0.65
            walk = walk * 0.82 + rnd.nextGaussian() * amp * 0.10
            val v = base + wave + walk + trend * (p - 0.5) * 2 + amp * 0.4
            out += ChartPoint(t, roundValue(v))
        }
        return out
    }

    fun analyzeSensor(points: List<ChartPoint>, unit: String): SensorInsight? {
        if (points.size < 2) return null
        val first = points.first().v
        val last = points.last().v
        val change = last - first
        val changePct = if (abs(first) > 1e-9) change / first * 100.0 else 0.0
        val mn = points.minOf { it.v }
        val mx = points.maxOf { it.v }
        val avg = points.sumOf { it.v } / points.size
        val returns = points.zipWithNext().mapNotNull { (a, b) ->
            if (abs(a.v) > 1e-9) (b.v - a.v) / a.v else null
        }
        val vol = if (returns.size >= 2) {
            val mean = returns.average()
            sqrt(returns.sumOf { (it - mean).pow(2) } / (returns.size - 1)) * 100.0
        } else 0.0
        val trend = when {
            changePct > 3.0 -> "明显上行"
            changePct > 0.8 -> "温和上行"
            changePct < -3.0 -> "明显下行"
            changePct < -0.8 -> "温和回落"
            else -> "窄幅震荡"
        }
        val rangeTxt = withUnit(formatNum(mx), unit) + " / " + withUnit(formatNum(mn), unit)
        val summary = "区间${trend} ${signedPct(changePct)}，" +
            "最高 $rangeTxt，均值 ${withUnit(formatNum(avg), unit)}；" +
            "波动率 ${String.format(Locale.ROOT, "%.2f", vol)}%${if (vol > 6) "，变化较活跃" else "，整体平稳"}。"
        return SensorInsight(first, last, change, changePct, mn, mx, avg, vol, trend, summary)
    }

    /**
     * 智能图表推荐：只看数据形态，不依赖实体名或单位。
     * - 稀疏脉冲 / 离散档位 -> 柱状，突出峰值与档位差异；
     * - 线性拟合度高（单边趋势） -> 面积，强化累计变化幅度；
     * - 其余波动往复数据 -> 折线，保留细节。
     */
    fun recommendSensorChart(points: List<ChartPoint>): SensorChartAdvice {
        if (points.size < 4) {
            return SensorChartAdvice(SensorChartKind.LINE, "数据点较少，折线最清晰")
        }
        val vals = points.map { it.v }
        val mn = vals.min()
        val mx = vals.max()
        val span = mx - mn
        if (span < 1e-9) {
            return SensorChartAdvice(SensorChartKind.LINE, "数值基本平稳，折线更直观")
        }
        val base = median(vals)
        val sparse = if (abs(base) <= 1e-9) {
            vals.count { abs(it) > span * 0.08 } <= vals.size * 0.35
        } else {
            vals.count { it > base + span * 0.35 || it < base - span * 0.35 } <= vals.size * 0.30 &&
                mx > base * 2.2
        }
        if (sparse) {
            return SensorChartAdvice(SensorChartKind.BAR, "数据呈稀疏脉冲，柱状更能突出峰值")
        }
        val levels = vals.map { ((it - mn) / span * 16).toInt().coerceIn(0, 16) }.distinct().size
        if (levels <= 3 && points.size >= 8) {
            return SensorChartAdvice(SensorChartKind.BAR, "数据集中在少数档位，柱状便于对比")
        }
        val n = vals.size
        val xMean = (n - 1) / 2.0
        val yMean = vals.average()
        var sxx = 0.0
        var sxy = 0.0
        var syy = 0.0
        for (i in vals.indices) {
            val dx = i - xMean
            val dy = vals[i] - yMean
            sxx += dx * dx
            sxy += dx * dy
            syy += dy * dy
        }
        val r2 = if (sxx > 1e-12 && syy > 1e-12) (sxy * sxy) / (sxx * syy) else 0.0
        if (r2 >= 0.62) {
            return SensorChartAdvice(
                SensorChartKind.AREA,
                "线性趋势明显（拟合度 ${(r2 * 100).toInt()}%），面积图强化走势",
            )
        }
        return SensorChartAdvice(SensorChartKind.LINE, "数据往复波动，折线最能还原细节")
    }

    /** 柱状图用的时间分桶：把序列等分为若干段并取均值，保留桶中点时间。 */
    fun bucketAverage(points: List<ChartPoint>, buckets: Int = 12): List<ChartPoint> {
        if (points.size <= 2 || buckets < 2) return points
        val n = min(buckets, points.size)
        val out = ArrayList<ChartPoint>(n)
        for (i in 0 until n) {
            val from = i * points.size / n
            val to = ((i + 1) * points.size / n).coerceAtLeast(from + 1).coerceAtMost(points.size)
            val slice = points.subList(from, to)
            if (slice.isEmpty()) continue
            val avg = slice.sumOf { it.v } / slice.size
            val midT = (slice.first().t + slice.last().t) / 2
            out += ChartPoint(midT, avg)
        }
        return out
    }

    /** 直方图分箱：等宽区间统计频次，用于看数据集中在哪一段。 */
    fun histogramBins(points: List<ChartPoint>, binCount: Int = 10): List<HistBin> {
        if (points.isEmpty()) return emptyList()
        val bins = binCount.coerceAtLeast(1)
        val vals = points.map { it.v }
        val mn = vals.min()
        val mx = vals.max()
        val span = mx - mn
        if (span < 1e-9) {
            return listOf(HistBin(mn, mx, points.size, 1.0))
        }
        val counts = IntArray(bins)
        for (v in vals) {
            val idx = if (v >= mx) bins - 1 else (((v - mn) / span) * bins).toInt().coerceIn(0, bins - 1)
            counts[idx]++
        }
        val step = span / bins
        return counts.mapIndexed { i, c ->
            val start = mn + step * i
            val end = if (i == bins - 1) mx else start + step
            HistBin(start, end, c, c.toDouble() / points.size)
        }
    }

    /** 直方图解读：找出峰值区间并判断集中/分散与偏斜方向。 */
    fun describeDistribution(points: List<ChartPoint>, bins: List<HistBin>, unit: String): String? {
        if (points.size < 2 || bins.isEmpty()) return null
        val peak = bins.maxByOrNull { it.count } ?: return null
        val avg = points.sumOf { it.v } / points.size
        val mid = median(points.map { it.v })
        val spread = bins.count { it.ratio >= 0.08 }
        val shape = when {
            abs(avg - mid) <= (points.maxOf { it.v } - points.minOf { it.v }) * 0.08 -> "分布较对称"
            avg > mid -> "右偏分布（少数高值拉高均值）"
            else -> "左偏分布（少数低值拉低均值）"
        }
        val focus = if (peak.ratio >= 0.35) "高度集中" else if (spread <= 5) "相对集中" else "较为分散"
        return "数据${focus}在 ${withUnit(formatNum(peak.start), unit)}–${withUnit(formatNum(peak.end), unit)}（占 ${(peak.ratio * 100).toInt()}%），$shape。"
    }

    private fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val s = values.sorted()
        val mid = s.size / 2
        return if (s.size % 2 == 1) s[mid] else (s[mid - 1] + s[mid]) / 2.0
    }

    /** 智能 K 线推荐：开高低收有效则 K 线；平盘/样本过少回退收盘折线。 */
    fun recommendMarketChart(candles: List<Candle>): MarketChartAdvice {
        if (candles.size < 5) {
            return MarketChartAdvice(MarketChartKind.LINE, "样本较少，收盘折线更清晰")
        }
        val flat = candles.count { abs(it.high - it.low) <= abs(it.close) * 0.0006 + 1e-9 }
        if (flat >= candles.size * 0.8) {
            return MarketChartAdvice(MarketChartKind.LINE, "开高低收差异很小，收盘折线更直观")
        }
        return MarketChartAdvice(MarketChartKind.CANDLE, "开高低收完整，K 线最能体现多空力量")
    }

    fun candlesToClosePoints(candles: List<Candle>): List<ChartPoint> =
        candles.map { ChartPoint(it.t, it.close) }

    // ------------------------------------------------------------------ 行情 K 线模拟/分析

    fun simulatedCandles(
        asset: MarketAsset,
        count: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): List<Candle> {
        val total = max(count + 20, 110)
        val days = tradingDays(nowMs, total)
        val rnd = Random(asset.seed * 7919L + 17L)
        var price = asset.basePrice * (1.0 - asset.drift * total * 0.6)
        val out = ArrayList<Candle>(total)
        for (i in 0 until total) {
            val p = i / total.toDouble()
            val cycle = kotlin.math.sin(p * 6.28 * 1.35 + asset.seed * 0.13) * asset.basePrice * 0.035
            val target = asset.basePrice * (0.965 + p * asset.drift * total * 0.7) + cycle
            val gap = rnd.nextGaussian() * asset.volatility * 0.28
            val open = (price * (1.0 + gap)).coerceAtLeast(asset.basePrice * 0.25)
            val pull = (target - open) / open * 0.22
            val ret = pull + asset.drift + rnd.nextGaussian() * asset.volatility
            val close = (open * (1.0 + ret)).coerceAtLeast(asset.basePrice * 0.25)
            val hi = max(open, close) * (1.0 + abs(rnd.nextGaussian()) * asset.volatility * 0.34 + asset.volatility * 0.12)
            val lo = min(open, close) * (1.0 - abs(rnd.nextGaussian()) * asset.volatility * 0.34 - asset.volatility * 0.12)
            val vol = asset.volumeScale * (0.65 + abs(ret) / asset.volatility * 0.5 + abs(rnd.nextGaussian()) * 0.25)
            out += Candle(days[i], roundValue(open), roundValue(hi), roundValue(lo), roundValue(close), vol)
            price = close
        }
        return out.takeLast(count)
    }

    /** 把任意传感器历史聚合成 K 线：按时间等分桶，每桶开高低收 + 变动量近似成交量。 */
    fun candlesFromHistory(points: List<ChartPoint>, count: Int): List<Candle> {
        if (points.isEmpty()) return emptyList()
        val n = min(count, points.size)
        val out = ArrayList<Candle>(n)
        for (i in 0 until n) {
            val from = (i * points.size / n).coerceIn(0, points.lastIndex)
            val to = ((i + 1) * points.size / n).coerceIn(from + 1, points.size)
            val bucket = points.subList(from, to)
            if (bucket.isEmpty()) continue
            val open = bucket.first().v
            val close = bucket.last().v
            val hi = bucket.maxOf { it.v }
            val lo = bucket.minOf { it.v }
            val vol = bucket.zipWithNext().sumOf { abs(it.second.v - it.first.v) }.let {
                if (it <= 0.0) bucket.size.toDouble() else it * 1000.0
            }
            out += Candle(bucket.last().t, open, hi, lo, close, vol)
        }
        return out
    }

    fun movingAverage(candles: List<Candle>, period: Int): List<Double?> =
        candles.indices.map { i ->
            if (i + 1 < period) null
            else candles.subList(i + 1 - period, i + 1).sumOf { it.close } / period
        }

    fun analyzeMarket(candles: List<Candle>): MarketInsight? {
        if (candles.size < 2) return null
        val last = candles.last()
        val prev = candles[candles.size - 2]
        val change = last.close - prev.close
        val changePct = if (abs(prev.close) > 1e-9) change / prev.close * 100.0 else 0.0
        val periodHigh = candles.maxOf { it.high }
        val periodLow = candles.minOf { it.low }
        val ma5s = movingAverage(candles, 5)
        val ma10s = movingAverage(candles, 10)
        val ma5 = ma5s.lastOrNull()
        val ma10 = ma10s.lastOrNull()
        val trend = when {
            ma5 != null && ma10 != null && last.close >= ma5 && ma5 >= ma10 -> "多头排列"
            ma5 != null && ma10 != null && last.close <= ma5 && ma5 <= ma10 -> "空头排列"
            else -> "均线纠缠"
        }
        val trendDetail = when (trend) {
            "多头排列" -> "收盘站上 MA5 且 MA5 高于 MA10，短线动能偏强。"
            "空头排列" -> "收盘跌破 MA5 且 MA5 低于 MA10，短线承压偏弱。"
            else -> "价格围绕均线反复穿插，方向尚未选择，适合等待突破。"
        }
        val rets = candles.zipWithNext().mapNotNull { (a, b) ->
            if (abs(a.close) > 1e-9) (b.close - a.close) / a.close else null
        }
        val volDaily = if (rets.size >= 2) {
            val mean = rets.average()
            sqrt(rets.sumOf { (it - mean).pow(2) } / (rets.size - 1))
        } else 0.0
        val recent = candles.takeLast(min(20, candles.size))
        return MarketInsight(
            last = last.close,
            change = change,
            changePct = changePct,
            periodHigh = periodHigh,
            periodLow = periodLow,
            ma5 = ma5,
            ma10 = ma10,
            trend = trend,
            trendDetail = trendDetail,
            volatilityPct = volDaily * sqrt(252.0) * 100.0,
            support = recent.minOf { it.low },
            resistance = recent.maxOf { it.high },
        )
    }

    // ------------------------------------------------------------------ 工具

    private fun tradingDays(nowMs: Long, count: Int): List<Long> {
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 15)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val days = ArrayList<Long>(count)
        while (days.size < count) {
            val dow = cal.get(Calendar.DAY_OF_WEEK)
            if (dow != Calendar.SATURDAY && dow != Calendar.SUNDAY) days += cal.timeInMillis
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        return days.reversed()
    }

    private fun roundValue(v: Double): Double =
        if (abs(v) >= 1000) kotlin.math.round(v * 100) / 100 else kotlin.math.round(v * 10000) / 10000

    fun formatNum(v: Double, decimals: Int = 2): String {
        val isInt = decimals == 0 || abs(v - v.toLong()) < 1e-9
        return if (isInt) v.toLong().toString() else String.format(Locale.ROOT, "%.${decimals}f", v)
    }

    /** 拼接数值与单位：°C/% 紧贴，load/元每克等拉丁或中文单位加一个空格。 */
    fun withUnit(value: String, unit: String): String {
        if (unit.isBlank()) return value
        val tight = unit in setOf("%", "°C", "℃", "°", "‰", "′", "″")
        return if (tight) value + unit else "$value $unit"
    }

    fun signedPct(v: Double): String = String.format(Locale.ROOT, "%+.2f%%", v)

    fun formatTime(ms: Long, pattern: String = "MM-dd HH:mm"): String =
        SimpleDateFormat(pattern, Locale.getDefault()).format(Date(ms))
}

/** 数据分析本地偏好：实体绑定、上次查看的传感器。 */
object DataMiningPrefs {
    private const val FILE = "stickykee_data_mining"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun sensorSource(context: Context): String =
        prefs(context).getString("sensor_source", "").orEmpty()

    fun setSensorSource(context: Context, source: String) {
        prefs(context).edit().putString("sensor_source", source).apply()
    }

    fun marketSource(context: Context, assetId: String): String =
        prefs(context).getString("market_source_$assetId", "").orEmpty()

    fun setMarketSource(context: Context, assetId: String, entityId: String) {
        prefs(context).edit().putString("market_source_$assetId", entityId).apply()
    }

    // ---- 实盘看盘：品种/周期/辅助开关 ----
    fun marketWatchSymbol(context: Context): String =
        prefs(context).getString("mw_symbol", "XAUUSDT").orEmpty().ifBlank { "XAUUSDT" }

    fun setMarketWatchSymbol(context: Context, symbol: String) {
        prefs(context).edit().putString("mw_symbol", symbol).apply()
    }

    fun marketWatchInterval(context: Context): String =
        prefs(context).getString("mw_interval", "15m").orEmpty().ifBlank { "15m" }

    fun setMarketWatchInterval(context: Context, interval: String) {
        prefs(context).edit().putString("mw_interval", interval).apply()
    }

    fun marketWatchFlow(context: Context): Boolean =
        prefs(context).getBoolean("mw_flow", true)

    fun setMarketWatchFlow(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("mw_flow", on).apply()
    }

    fun marketWatchHeat(context: Context): Boolean =
        prefs(context).getBoolean("mw_heat", true)

    fun setMarketWatchHeat(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("mw_heat", on).apply()
    }

    // ---- 实盘看盘：数据来源与 HA 寄存金（持仓仅用于分析提醒，不涉及交易） ----
    fun marketWatchSource(context: Context): String =
        prefs(context).getString("mw_source", "binance").orEmpty().ifBlank { "binance" }

    fun setMarketWatchSource(context: Context, source: String) {
        prefs(context).edit().putString("mw_source", source).apply()
    }

    fun haGoldHoldingsGrams(context: Context): Double? =
        prefs(context).getString("mw_ha_grams", "").orEmpty().toDoubleOrNull()?.takeIf { it > 0 }

    fun setHaGoldHoldingsGrams(context: Context, v: Double?) {
        prefs(context).edit().putString("mw_ha_grams", v?.toString().orEmpty()).apply()
    }

    fun haGoldCostPrice(context: Context): Double? =
        prefs(context).getString("mw_ha_cost", "").orEmpty().toDoubleOrNull()?.takeIf { it > 0 }

    fun setHaGoldCostPrice(context: Context, v: Double?) {
        prefs(context).edit().putString("mw_ha_cost", v?.toString().orEmpty()).apply()
    }

    fun haGoldAlertUpper(context: Context): Double? =
        prefs(context).getString("mw_ha_upper", "").orEmpty().toDoubleOrNull()

    fun setHaGoldAlertUpper(context: Context, v: Double?) {
        prefs(context).edit().putString("mw_ha_upper", v?.toString().orEmpty()).apply()
    }

    fun haGoldAlertLower(context: Context): Double? =
        prefs(context).getString("mw_ha_lower", "").orEmpty().toDoubleOrNull()

    fun setHaGoldAlertLower(context: Context, v: Double?) {
        prefs(context).edit().putString("mw_ha_lower", v?.toString().orEmpty()).apply()
    }

    fun haGoldAlertLastState(context: Context): String =
        prefs(context).getString("mw_ha_alert_state", "").orEmpty()

    fun setHaGoldAlertLastState(context: Context, state: String) {
        prefs(context).edit().putString("mw_ha_alert_state", state).apply()
    }

    fun haGoldAlertLastSentAt(context: Context): Long =
        prefs(context).getLong("mw_ha_alert_sent", 0L)

    fun setHaGoldAlertLastSentAt(context: Context, ms: Long) {
        prefs(context).edit().putLong("mw_ha_alert_sent", ms).apply()
    }

    // ---- 实盘看盘：本地预警通知（阈值到达 / AI 分析完成） ----
    fun marketAlertEnabled(context: Context): Boolean =
        prefs(context).getBoolean("mw_alert_enabled", false)

    fun setMarketAlertEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("mw_alert_enabled", on).apply()
    }

    fun marketAlertUpper(context: Context): Double? =
        prefs(context).getString("mw_alert_upper", "").orEmpty().toDoubleOrNull()

    fun setMarketAlertUpper(context: Context, v: Double?) {
        prefs(context).edit().putString("mw_alert_upper", v?.toString().orEmpty()).apply()
    }

    fun marketAlertLower(context: Context): Double? =
        prefs(context).getString("mw_alert_lower", "").orEmpty().toDoubleOrNull()

    fun setMarketAlertLower(context: Context, v: Double?) {
        prefs(context).edit().putString("mw_alert_lower", v?.toString().orEmpty()).apply()
    }

    fun marketAlertAINotify(context: Context): Boolean =
        prefs(context).getBoolean("mw_alert_ai", true)

    fun setMarketAlertAINotify(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("mw_alert_ai", on).apply()
    }

    fun marketAlertLastState(context: Context): String =
        prefs(context).getString("mw_alert_last_state", "").orEmpty()

    fun setMarketAlertLastState(context: Context, state: String) {
        prefs(context).edit().putString("mw_alert_last_state", state).apply()
    }

    fun marketAlertLastSentAt(context: Context): Long =
        prefs(context).getLong("mw_alert_last_sent", 0L)

    fun setMarketAlertLastSentAt(context: Context, ms: Long) {
        prefs(context).edit().putLong("mw_alert_last_sent", ms).apply()
    }
}

/** 桌面折线图卡片用的历史缓存；返回空历史时由卡片层保留当前真实状态，不自动替换模拟数据。 */
object DataMiningRuntime {
    @Volatile private var api: EntityApi? = null
    private val cache = ConcurrentHashMap<String, Pair<Long, List<ChartPoint>>>()
    private const val TTL_MS = 60_000L

    fun attach(entityApi: EntityApi?) {
        if (api !== entityApi) cache.clear()
        api = entityApi
    }

    suspend fun loadCached(entityId: String, rangeSec: Long): List<ChartPoint>? {
        if (entityId.isBlank()) return null
        val key = "$entityId:$rangeSec"
        val hit = cache[key]
        val now = System.currentTimeMillis()
        if (hit != null && now - hit.first < TTL_MS) return hit.second
        val entityApi = api ?: return hit?.second
        val points = runCatching {
            DataMiningEngine.loadHistory(entityApi, entityId, rangeSec, now)
        }.getOrNull().orEmpty()
        if (points.isNotEmpty()) {
            cache[key] = now to points
            return points
        }
        return null
    }

    fun cached(entityId: String, rangeSec: Long): List<ChartPoint>? {
        val hit = cache["$entityId:$rangeSec"] ?: return null
        return if (System.currentTimeMillis() - hit.first < TTL_MS) hit.second else null
    }
}