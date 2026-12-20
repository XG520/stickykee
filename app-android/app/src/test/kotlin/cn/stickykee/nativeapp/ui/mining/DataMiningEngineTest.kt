package cn.stickykee.nativeapp.ui.mining

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataMiningEngineTest {

    @Test
    fun parseHistory_sortsAndSkipsNonNumeric() {
        val root = Json.parseToJsonElement(
            """[[
              {"state":"23.5","last_changed":"2026-12-17T06:00:00Z"},
              {"state":"unavailable","last_changed":"2026-12-17T06:05:00Z"},
              {"state":"24.1","last_changed":"2026-12-17T06:10:00+00:00"}
            ],[
              {"state":"22.8","last_changed":"2026-12-17T05:50:00Z"}
            ]]""",
        )
        val pts = DataMiningEngine.parseHistoryPoints(root)
        assertEquals(3, pts.size)
        assertTrue(pts.zipWithNext().all { (a, b) -> a.t <= b.t })
        assertEquals(22.8, pts.first().v, 1e-9)
        assertEquals(24.1, pts.last().v, 1e-9)
    }

    @Test
    fun simulatedSensor_isDeterministicAndAnalyzable() {
        val now = 1_790_000_000_000L
        val a = DataMiningEngine.simulatedSensorSeries("demo_temp", 24L * 3600, now, "°C")
        val b = DataMiningEngine.simulatedSensorSeries("demo_temp", 24L * 3600, now, "°C")
        assertEquals(a, b)
        assertEquals(72, a.size)
        val insight = DataMiningEngine.analyzeSensor(a, "°C")
        assertNotNull(insight)
        insight!!
        assertTrue(insight.max >= insight.min)
        assertTrue(insight.volatilityPct >= 0.0)
        assertTrue(insight.summary.contains("区间"))
    }

    @Test
    fun simulatedCandles_obeyOhlcAndAnalysis() {
        val now = 1_790_000_000_000L
        for (asset in MARKET_ASSETS) {
            val cs = DataMiningEngine.simulatedCandles(asset, 60, now)
            assertEquals(60, cs.size)
            for (c in cs) {
                assertTrue("high>=open", c.high >= c.open)
                assertTrue("high>=close", c.high >= c.close)
                assertTrue("low<=open", c.low <= c.open)
                assertTrue("low<=close", c.low <= c.close)
                assertTrue(c.volume > 0.0)
            }
            val ma5 = DataMiningEngine.movingAverage(cs, 5)
            assertEquals(4, ma5.take(4).count { it == null })
            assertNotNull(ma5.last())
            val insight = DataMiningEngine.analyzeMarket(cs)
            assertNotNull(insight)
            insight!!
            assertTrue(insight.periodHigh >= insight.periodLow)
            assertTrue(insight.trend in setOf("多头排列", "空头排列", "均线纠缠"))
            assertTrue(insight.volatilityPct >= 0.0)
        }
    }

    @Test
    fun candlesFromHistory_aggregatesBuckets() {
        val pts = (0 until 40).map { ChartPoint(1_000L * it, 10.0 + it * 0.5) }
        val cs = DataMiningEngine.candlesFromHistory(pts, 8)
        assertEquals(8, cs.size)
        assertEquals(10.0, cs.first().open, 1e-9)
        assertTrue(cs.all { it.high >= it.low && it.volume > 0.0 })
        val sparse = DataMiningEngine.candlesFromHistory(pts.take(2), 8)
        assertEquals(2, sparse.size)
        assertTrue(sparse.all { it.high >= it.low })
        assertTrue(DataMiningEngine.candlesFromHistory(emptyList(), 8).isEmpty())
    }

    @Test
    fun mergeCurrentState_keepsBoundEntityCurrentValueWithoutDuplicate() {
        val history = listOf(ChartPoint(1_000L, 20.0), ChartPoint(2_000L, 21.0))
        val merged = DataMiningEngine.mergeCurrentState(history, "22.5", "2026-12-20T05:00:00Z")
        assertEquals(3, merged.size)
        assertEquals(22.5, merged.last().v, 1e-9)

        val latest = history.last().toUtcString()
        val sameMinute = DataMiningEngine.mergeCurrentState(history, "23.0", latest)
        assertEquals(2, sameMinute.size)
        assertEquals(23.0, sameMinute.last().v, 1e-9)

        val nonNumeric = DataMiningEngine.mergeCurrentState(history, "unavailable", "2026-12-20T05:00:00Z")
        assertEquals(history, nonNumeric)
    }

    private fun ChartPoint.toUtcString(): String =
        java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.ROOT)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            .format(java.util.Date(t))

    @Test
    fun recommendSensorChart_matchesDataShape() {
        val now = 1_790_000_000_000L
        val linear = (0 until 24).map { ChartPoint(now + it * 60_000L, 20.0 + it * 0.8) }
        assertEquals(SensorChartKind.AREA, DataMiningEngine.recommendSensorChart(linear).kind)

        val wave = (0 until 48).map {
            ChartPoint(now + it * 60_000L, 20.0 + kotlin.math.sin(it * 1.1) * 4.0)
        }
        assertEquals(SensorChartKind.LINE, DataMiningEngine.recommendSensorChart(wave).kind)

        val sparse = (0 until 48).map {
            ChartPoint(now + it * 60_000L, if (it == 12 || it == 30) 80.0 else 0.0)
        }
        assertEquals(SensorChartKind.BAR, DataMiningEngine.recommendSensorChart(sparse).kind)

        assertEquals(SensorChartKind.LINE, DataMiningEngine.recommendSensorChart(linear.take(2)).kind)
    }

    @Test
    fun bucketAverage_andHistogram_preserveTotals() {
        val now = 1_790_000_000_000L
        val pts = (0 until 72).map { ChartPoint(now + it * 60_000L, 20.0 + (it % 9)) }
        val bars = DataMiningEngine.bucketAverage(pts, 12)
        assertEquals(12, bars.size)
        val avgAll = pts.sumOf { it.v } / pts.size
        val avgBars = bars.sumOf { it.v } / bars.size
        assertEquals(avgAll, avgBars, 1e-9)

        val bins = DataMiningEngine.histogramBins(pts, 10)
        assertEquals(10, bins.size)
        assertEquals(pts.size, bins.sumOf { it.count })
        assertEquals(1.0, bins.sumOf { it.ratio }, 1e-9)
        assertTrue(bins.first().start <= pts.minOf { it.v })
        assertTrue(bins.last().end >= pts.maxOf { it.v })
        val summary = DataMiningEngine.describeDistribution(pts, bins, "°C")
        assertNotNull(summary)
        assertTrue(summary!!.contains("分布") || summary.contains("集中") || summary.contains("分散"))
    }

    @Test
    fun recommendMarketChart_prefersCandleForValidOhlc() {
        val now = 1_790_000_000_000L
        val cs = DataMiningEngine.simulatedCandles(MARKET_ASSETS.first(), 30, now)
        assertEquals(MarketChartKind.CANDLE, DataMiningEngine.recommendMarketChart(cs).kind)
        val flat = cs.map { Candle(it.t, 10.0, 10.0, 10.0, 10.0, 100.0) }
        assertEquals(MarketChartKind.LINE, DataMiningEngine.recommendMarketChart(flat).kind)
        assertEquals(cs.size, DataMiningEngine.candlesToClosePoints(cs).size)
    }
}