package cn.stickykee.nativeapp.common.health

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SleepQualityAnalyzerTest {
    private val start = 1_700_000_010L
    private val epoch = 30L

    private fun transitionSamples(stages: List<Pair<Int, SleepStageId>>, base: Long = start): List<SleepRawSample> {
        val sorted = stages.sortedBy { it.first }
        return sorted.mapIndexed { idx, (minute, stage) ->
            val next = sorted.getOrNull(idx + 1)?.first
            val durSec = if (next != null && next > minute) (next - minute) * 60 else 30
            SleepRawSample(timestampSec = base + minute * 60L, stage = stage, durationSec = durSec)
        }
    }

    private fun healthyTransitionPlan(): List<Pair<Int, SleepStageId>> {
        // 20m wake + 8h sleep, deep 90m (18.75%), REM 110m (22.9%), light 280m (58.3%)
        val plan = ArrayList<Pair<Int, SleepStageId>>()
        var t = 0
        fun add(min: Int, stage: SleepStageId) { plan.add(t to stage); t += min }
        add(20, SleepStageId.WAKE)
        add(60, SleepStageId.LIGHT); add(25, SleepStageId.DEEP); add(20, SleepStageId.LIGHT); add(25, SleepStageId.REM)
        add(55, SleepStageId.LIGHT); add(25, SleepStageId.DEEP); add(20, SleepStageId.LIGHT); add(30, SleepStageId.REM)
        add(50, SleepStageId.LIGHT); add(20, SleepStageId.DEEP); add(20, SleepStageId.LIGHT); add(30, SleepStageId.REM)
        add(30, SleepStageId.LIGHT); add(20, SleepStageId.DEEP); add(25, SleepStageId.LIGHT); add(25, SleepStageId.REM)
        plan.add(t to SleepStageId.WAKE) // 结束哨兵：让最后一段 REM 有明确的结束时间
        return plan
    }

    private fun healthyEpochSamples(noise: Boolean = false): List<SleepRawSample> {
        val plan = healthyTransitionPlan()
        val epochs = ArrayList<SleepRawSample>()
        for (i in plan.indices) {
            val (min, stage) = plan[i]
            val end = plan.getOrNull(i + 1)?.first ?: (min + 30)
            var m = min
            while (m < end) {
                epochs.add(SleepRawSample(timestampSec = start + m * 60L, stage = stage, durationSec = 30))
                m += 1
            }
        }
        if (!noise) return epochs
        val noisy = epochs.toMutableList()
        // 注入 8% 单 epoch 翻转（在相邻清醒/浅睡/REM/深睡之间随机替换）
        val stages = SleepStageId.values()
        var seed = 42L
        fun nextInt(bound: Int): Int {
            seed = (seed * 1103515245L + 12345L) and 0x7FFFFFFFL
            return ((seed ushr 8) % bound).toInt()
        }
        val out = ArrayList<SleepRawSample>(noisy.size)
        var i = 0
        while (i < noisy.size) {
            val s = noisy[i]
            // 在睡眠阶段内制造 5% 单点翻转；每 20 分钟丢 1 个 epoch 制造缺口
            if (s.stage != SleepStageId.WAKE && nextInt(100) < 5) {
                val alt = stages[(s.stage.ordinal + 1 + nextInt(2)) % 3]
                out.add(s.copy(stage = alt))
            } else if (nextInt(100) < 1) {
                // 丢弃
            } else {
                out.add(s)
            }
            i++
        }
        // 打乱顺序 + 插入重复与非法时间戳样本
        out.shuffle()
        out.add(out[10].copy())
        out.add(SleepRawSample(0L, SleepStageId.LIGHT, 1800))
        out.add(SleepRawSample(start + 300, SleepStageId.LIGHT, -1))
        return out
    }

    @Test
    fun healthyNightScoresHighAndReportIsComplete() {
        val r = assertNotNull(SleepQualityAnalyzer.analyze(transitionSamples(healthyTransitionPlan())))
        assertEquals(SleepQualityReport::class, r::class)
        assertEquals(480, r.totalSleepMinutes)
        assertEquals(20.0, r.sleepOnsetLatencyMinutes)
        assertTrue(r.sleepEfficiencyPercent >= 94.0, "efficiency=${r.sleepEfficiencyPercent}")
        assertEquals(90, r.deepMinutes)
        assertEquals(280, r.lightMinutes)
        assertEquals(110, r.remMinutes)
        assertEquals(0, r.awakenings)
        assertTrue(r.score >= 90.0, "score=${r.score}")
        assertEquals(SleepGrade.EXCELLENT, r.grade)
        assertTrue(r.confidence >= 95.0, "confidence=${r.confidence}, imputed=${r.dataQuality.imputedEpochs}, repaired=${r.dataQuality.repairedEpochs}, samples=${r.dataQuality.inputSamples}")
        assertEquals(1, r.segments.count { it.stage == SleepStageId.WAKE && it.durationMinutes == 20.0 })
        assertTrue(r.advice.isNotEmpty())
        assertTrue(r.deepPercent in 18.0..19.5)
        assertTrue(r.remPercent in 22.0..24.0)
        assertTrue(r.lightPercent in 57.0..60.0)
    }

    @Test
    fun poorFragmentedNightScoresLowerThanHealthyNight() {
        val plan = listOf(
            0 to SleepStageId.WAKE,
            40 to SleepStageId.LIGHT, 90 to SleepStageId.DEEP, 110 to SleepStageId.WAKE, 120 to SleepStageId.LIGHT,
            150 to SleepStageId.REM, 165 to SleepStageId.WAKE, 175 to SleepStageId.LIGHT, 220 to SleepStageId.WAKE,
            230 to SleepStageId.LIGHT, 270 to SleepStageId.REM, 280 to SleepStageId.WAKE, 290 to SleepStageId.LIGHT,
            330 to SleepStageId.DEEP, 340 to SleepStageId.LIGHT, 350 to SleepStageId.WAKE,
        )
        val r = assertNotNull(SleepQualityAnalyzer.analyze(transitionSamples(plan)))
        val healthy = assertNotNull(SleepQualityAnalyzer.analyze(transitionSamples(healthyTransitionPlan())))
        assertTrue(r.score < healthy.score - 20.0, "poor=${r.score}, healthy=${healthy.score}")
        assertTrue(r.awakenings >= 3, "awakenings=${r.awakenings}")
        assertTrue(r.sleepEfficiencyPercent < 85.0)
        assertTrue(r.grade == SleepGrade.POOR || r.grade == SleepGrade.VERY_POOR || r.grade == SleepGrade.FAIR)
        assertTrue(r.advice.any { it.contains("睡眠效率") || it.contains("觉醒") || it.contains("时长") })
    }

    @Test
    fun noiseAndMissingDataAreRepairedWithLowerConfidenceAndStableScore() {
        val clean = assertNotNull(SleepQualityAnalyzer.analyze(healthyEpochSamples(noise = false)))
        val noisy = assertNotNull(SleepQualityAnalyzer.analyze(healthyEpochSamples(noise = true)))
        assertEquals(2, noisy.dataQuality.droppedSamples)
        assertTrue(noisy.dataQuality.repairedEpochs > 0)
        assertTrue(noisy.dataQuality.imputedEpochs > 0)
        assertTrue(noisy.confidence < clean.confidence)
        assertTrue(noisy.confidence >= 60.0, "confidence=${noisy.confidence}")
        assertTrue(noisy.score in 75.0..100.0, "score=${noisy.score}")
        assertTrue(kotlin.math.abs(noisy.score - clean.score) <= 15.0, "delta=${noisy.score - clean.score}")
    }

    @Test
    fun missingBlockInsideSessionIsBackfilled() {
        val samples = ArrayList<SleepRawSample>()
        for (m in 0 until 480) {
            if (m in 200 until 230) continue // 30 分钟缺失
            val stage = when {
                m < 20 -> SleepStageId.WAKE
                (m / 120) % 2 == 0 -> SleepStageId.LIGHT
                else -> SleepStageId.DEEP
            }
            samples.add(SleepRawSample(start + m * 60L, stage, durationSec = 30))
        }
        val r = assertNotNull(SleepQualityAnalyzer.analyze(samples))
        assertTrue(r.dataQuality.imputedEpochs >= 55, "imputed=${r.dataQuality.imputedEpochs}")
        assertTrue(r.confidence < 100.0, "confidence=${r.confidence}")
        assertTrue(r.totalSleepMinutes >= 420)
        assertTrue(r.dataQuality.warnings.any { it.contains("补全") })
    }

    @Test
    fun aggregateFallbackWorksForLegacyCache() {
        val r = assertNotNull(SleepQualityAnalyzer.analyzeMinutes(480, 90, 280, 110, 25))
        assertEquals(480, r.totalSleepMinutes)
        assertEquals(25 + 480, r.timeInBedMinutes)
        assertTrue(r.confidence <= 60.0)
        assertTrue(r.segments.isEmpty())
        assertTrue(r.score > 70.0)
        assertNull(SleepQualityAnalyzer.analyzeMinutes(0, 0, 0, 0, 0))
    }

    @Test
    fun edgeCasesReturnStableResults() {
        assertNull(SleepQualityAnalyzer.analyze(emptyList()))
        assertNull(SleepQualityAnalyzer.analyze(listOf(SleepRawSample(0, SleepStageId.LIGHT))))
        assertNull(SleepQualityAnalyzer.analyze(listOf(SleepRawSample(start, SleepStageId.LIGHT, 0))))
        val wakeAll = listOf(
            SleepRawSample(start, SleepStageId.WAKE, 1800),
            SleepRawSample(start + 1800, SleepStageId.WAKE, 1800),
        )
        val wakeReport = assertNotNull(SleepQualityAnalyzer.analyze(wakeAll))
        assertEquals(0, wakeReport.totalSleepMinutes)
        assertEquals(0.0, wakeReport.score)
        assertEquals(SleepGrade.VERY_POOR, wakeReport.grade)
        assertTrue(wakeReport.dataQuality.warnings.isNotEmpty())

        val single = assertNotNull(SleepQualityAnalyzer.analyze(listOf(SleepRawSample(start, SleepStageId.LIGHT))))
        assertNotNull(single.score)
        assertTrue(single.confidence in 20.0..100.0)
    }

    @Test
    fun reportSerializationRoundTrip() {
        val report = assertNotNull(SleepQualityAnalyzer.analyze(transitionSamples(healthyTransitionPlan())))
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val encoded = json.encodeToString(report)
        val decoded = json.decodeFromString<SleepQualityReport>(encoded)
        assertEquals(report, decoded)
    }
}