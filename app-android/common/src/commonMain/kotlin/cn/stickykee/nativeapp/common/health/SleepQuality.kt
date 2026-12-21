package cn.stickykee.nativeapp.common.health

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 睡眠质量评估算法（纯 Kotlin，可在 Android / 服务端 JVM 共用）。
 *
 * 设计依据：
 *  - AASM 睡眠分期与 30 秒 epoch 口径（Wake / Light / Deep / REM 四分类，Light 合并 N1+N2）；
 *  - National Sleep Foundation 成人睡眠时长建议（7~9 小时）；
 *  - 临床常用睡眠效率（SE = TST / TIB >= 85%）、入睡潜伏期（10~20 分钟）、
 *    WASO / 夜间觉醒次数及睡眠结构占比（深睡约 13~23%，REM 约 20~25%）；
 *  - 小米健康官方未公开其评分公式，因此本实现采用公开可审计的 AASM + NSF 加权模型，
 *    而不是伪造“官方一致”。
 *
 * 处理流水线：
 *  原始阶段样本 -> 清洗/去重 -> 缺失补全 -> 噪声平滑与短觉醒合并 -> 会话裁剪
 *  -> 生成压缩分段 -> 计算指标 -> 5 维评分与置信度 -> 完整评估报告。
 */
object SleepQualityAnalyzer {
    const val ALGORITHM_VERSION = "sleep-quality-1.0.0"

    /** 标准 30 秒 epoch 长度（AASM 判定口径）。 */
    private const val DEFAULT_EPOCH_SEC = 30

    /**
     * 分析带时间戳的原始睡眠阶段样本。
     *
     * 返回 null 仅当没有任何有效样本；数据过短、缺失或全是清醒时仍会产出低置信度报告，
     * 以保证手环数据异常时 UI / HA 仍有稳定输出。
     */
    fun analyze(
        samples: List<SleepRawSample>,
        config: SleepScoreConfig = SleepScoreConfig.DEFAULT,
    ): SleepQualityReport? {
        val epochSec = config.epochSec.coerceIn(10, 120)
        val maxSessionMinutes = config.maxSessionMinutes.coerceIn(60, 24 * 60)
        val maxSessionSec = maxSessionMinutes * 60L
        var dropped = 0
        val valid = ArrayList<SleepRawSample>(samples.size)
        for (s in samples) {
            if (s.timestampSec <= 0L || s.timestampSec > 4_102_444_800L) { // 2100-01-01
                dropped++
                continue
            }
            if (s.durationSec != null && s.durationSec <= 0) {
                dropped++
                continue
            }
            valid.add(s)
        }
        if (valid.isEmpty()) return null

        // 同一时间戳只保留最后一条，避免手环分片重复导致重复计权。
        val uniqueByTs = LinkedHashMap<Long, SleepRawSample>()
        valid.sortedBy { it.timestampSec }.forEach { uniqueByTs[it.timestampSec] = it }
        val sorted = uniqueByTs.values.toList()

        val clean = ArrayList<CleanSample>(sorted.size)
        for (i in sorted.indices) {
            val s = sorted[i]
            val inferred: Long = if (s.durationSec != null && s.durationSec > 0) {
                s.durationSec.toLong().coerceIn(1L, maxSessionSec)
            } else if (i + 1 < sorted.size && sorted[i + 1].timestampSec > s.timestampSec) {
                (sorted[i + 1].timestampSec - s.timestampSec).coerceIn(epochSec.toLong(), maxSessionSec)
            } else {
                epochSec.toLong()
            }
            clean.add(CleanSample(s.timestampSec, s.timestampSec + inferred, s.stage))
        }

        // 按长时间空档切分会话，避免把午睡和夜间睡眠拼在一起造成假性超长睡眠。
        val clusters = ArrayList<MutableList<CleanSample>>()
        val maxGapSec = config.maxGapFillMinutes.coerceIn(5, 360) * 60L
        for (s in clean) {
            val cur = clusters.lastOrNull()
            if (cur == null || s.startSec - cur.last().endSec > maxGapSec) {
                clusters.add(mutableListOf(s))
            } else {
                cur.add(s)
            }
        }
        val best = clusters.maxWithOrNull(
            compareBy<MutableList<CleanSample>> { c -> c.sumOf { if (it.stage == SleepStageId.WAKE) 0L else (it.endSec - it.startSec) } }
                .thenBy { c -> c.last().endSec - c.first().startSec },
        ) ?: return null

        val gridStart = floorDiv(best.first().startSec, epochSec.toLong()) * epochSec.toLong()
        var gridEnd = ceilDiv(best.last().endSec, epochSec.toLong()) * epochSec.toLong()
        if (gridEnd - gridStart > maxSessionSec) {
            // 极端异常跨度过长时，保留从开始起的最大合法窗口，后续通过低置信度提示。
            gridEnd = gridStart + maxSessionSec
        }
        val epochCount = ((gridEnd - gridStart) / epochSec).toInt().coerceAtLeast(1)
        val stages = arrayOfNulls<SleepStageId>(epochCount)
        val imputed = BooleanArray(epochCount)

        for (s in best) {
            if (s.startSec >= gridEnd) break
            val from = floorDiv(s.startSec - gridStart, epochSec.toLong()).toInt().coerceIn(0, epochCount)
            val to = ceilDiv(min(s.endSec, gridEnd) - gridStart, epochSec.toLong()).toInt().coerceIn(0, epochCount)
            val stage = s.stage
            for (i in from until to) {
                stages[i] = stage
            }
        }

        // 缺失补全：沿用前一个有效阶段；开头缺口沿用后一个阶段。
        var imputedCount = 0
        var prev: SleepStageId? = null
        for (i in 0 until epochCount) {
            val cur = stages[i]
            if (cur != null) {
                prev = cur
            } else {
                val fill = prev ?: firstKnownFrom(stages, i) ?: SleepStageId.WAKE
                stages[i] = fill
                imputed[i] = true
                imputedCount++
                if (prev == null) prev = fill
            }
        }

        val arr = Array(epochCount) { stages[it] ?: SleepStageId.WAKE }
        var repaired = 0

        // 1) 5-epoch 中值抑制：仅当左右邻居一致且当前值不同（经典中值滤波），修复孤立跳变。
        val snapshot = arr.copyOf()
        for (i in 1 until epochCount - 1) {
            if (snapshot[i - 1] == snapshot[i + 1] && snapshot[i] != snapshot[i - 1]) {
                arr[i] = snapshot[i - 1]
                repaired++
            }
        }

        // 2) 过短的 Deep / REM 片段视为噪声，并入相邻主导阶段。
        val minStageRun = max(1, config.minStageRunMinutes * 60 / epochSec)
        repaired += collapseShortRuns(arr, setOf(SleepStageId.DEEP, SleepStageId.REM), minStageRun)

        // 3) 睡眠中间的微觉醒（短于阈值）合并回相邻睡眠阶段，避免 1 个 epoch 的抖动算作一次清醒。
        val minAwakeRun = max(1, config.awakeningMinMinutes * 60 / epochSec)
        repaired += collapseShortInternalRuns(arr, SleepStageId.WAKE, minAwakeRun)

        // 结束后的清醒不计入 TIB（在床结束于最后一次睡眠），但保留给分段展示。
        var lastSleepIdx = epochCount - 1
        while (lastSleepIdx >= 0 && arr[lastSleepIdx] == SleepStageId.WAKE) lastSleepIdx--
        if (lastSleepIdx < 0) {
            // 全是清醒：返回 0 分报告，不让调用方崩溃。
            return buildReport(
                score = 0.0,
                grade = SleepGrade.VERY_POOR,
                totalSleepMinutes = 0.0,
                timeInBedMinutes = epochCount * epochSec / 60.0,
                sleepOnsetLatencyMinutes = 0.0,
                sleepEfficiencyPercent = 0.0,
                awakenings = 0,
                wakeAfterSleepOnsetMinutes = 0.0,
                deepMinutes = 0.0,
                lightMinutes = 0.0,
                remMinutes = 0.0,
                componentScores = SleepComponentScores(0.0, 0.0, 0.0, 0.0, 0.0),
                confidence = 25.0,
                dataQuality = SleepDataQuality(
                    inputSamples = samples.size,
                    usedEpochs = epochCount,
                    imputedEpochs = imputedCount,
                    droppedSamples = dropped,
                    repairedEpochs = repaired,
                    warnings = listOf("未检测到有效睡眠阶段，数据可能未佩戴或采集异常"),
                ),
                segments = compressSegments(arr, 0, epochCount, gridStart, epochSec),
                advice = listOf("请确认睡眠期间正确佩戴手环，并检查手环睡眠监测权限与同步状态"),
                algorithmVersion = ALGORITHM_VERSION,
            )
        }

        var firstSleepIdx = 0
        while (firstSleepIdx <= lastSleepIdx && arr[firstSleepIdx] == SleepStageId.WAKE) firstSleepIdx++
        val countedEpochs = lastSleepIdx + 1
        val sleepEpochs = (firstSleepIdx..lastSleepIdx).count { arr[it] != SleepStageId.WAKE }
        val deepEpochs = (firstSleepIdx..lastSleepIdx).count { arr[it] == SleepStageId.DEEP }
        val lightEpochs = (firstSleepIdx..lastSleepIdx).count { arr[it] == SleepStageId.LIGHT }
        val remEpochs = (firstSleepIdx..lastSleepIdx).count { arr[it] == SleepStageId.REM }
        val wakeEpochs = (firstSleepIdx..lastSleepIdx).count { arr[it] == SleepStageId.WAKE }

        val epochMin = epochSec / 60.0
        val totalSleep = sleepEpochs * epochMin
        val timeInBed = countedEpochs * epochMin
        val sol = firstSleepIdx * epochMin
        val waso = wakeEpochs * epochMin

        // 觉醒次数：入睡后、最终醒来前的连续 WAKE 片段（经过上面的短觉醒合并后仍 >= 阈值）。
        var awakenings = 0
        var inWake = false
        for (i in firstSleepIdx..lastSleepIdx) {
            val isWake = arr[i] == SleepStageId.WAKE
            if (isWake && !inWake) awakenings++
            inWake = isWake
        }
        // 最后一段是睡眠（lastSleepIdx 非 WAKE），因此 inWake 必然为 false。

        val metrics = Metrics(
            totalSleepMinutes = totalSleep,
            timeInBedMinutes = timeInBed,
            sleepOnsetLatencyMinutes = sol,
            sleepEfficiencyPercent = if (timeInBed > 0) (totalSleep / timeInBed * 100.0).coerceIn(0.0, 100.0) else 0.0,
            awakenings = awakenings,
            wakeAfterSleepOnsetMinutes = waso,
            deepMinutes = deepEpochs * epochMin,
            lightMinutes = lightEpochs * epochMin,
            remMinutes = remEpochs * epochMin,
        )
        val warnings = ArrayList<String>()
        if (imputedCount > 0) warnings.add("已补全 $imputedCount 个缺失 epoch")
        if (repaired > 0) warnings.add("已平滑修复 $repaired 个噪声 epoch")
        if (dropped > 0) warnings.add("已过滤 $dropped 条无效样本")
        if (timeInBed < 240) warnings.add("有效睡眠时长不足 4 小时，置信度降低")
        if (config.minSessionMinutes > 0 && totalSleep < config.minSessionMinutes) {
            warnings.add("睡眠总时长低于最小评估阈值 ${config.minSessionMinutes} 分钟")
        }
        val imputeRatio = if (epochCount > 0) imputedCount.toDouble() / epochCount else 0.0
        val repairRatio = if (epochCount > 0) repaired.toDouble() / epochCount else 0.0
        val confidence = computeConfidence(imputeRatio, repairRatio, totalSleep, samples.size, dropped, 100.0)

        val assessment = score(metrics, config, confidence, warnings)
        return buildReport(
            score = assessment.totalScore,
            grade = gradeOf(assessment.totalScore),
            totalSleepMinutes = metrics.totalSleepMinutes,
            timeInBedMinutes = metrics.timeInBedMinutes,
            sleepOnsetLatencyMinutes = metrics.sleepOnsetLatencyMinutes,
            sleepEfficiencyPercent = metrics.sleepEfficiencyPercent,
            awakenings = metrics.awakenings,
            wakeAfterSleepOnsetMinutes = metrics.wakeAfterSleepOnsetMinutes,
            deepMinutes = metrics.deepMinutes,
            lightMinutes = metrics.lightMinutes,
            remMinutes = metrics.remMinutes,
            componentScores = assessment.components,
            confidence = confidence,
            dataQuality = SleepDataQuality(
                inputSamples = samples.size,
                usedEpochs = countedEpochs,
                imputedEpochs = imputedCount,
                droppedSamples = dropped,
                repairedEpochs = repaired,
                warnings = warnings,
            ),
            segments = compressSegments(arr, 0, countedEpochs, gridStart, epochSec),
            advice = buildAdvice(metrics, assessment.components, config),
            algorithmVersion = ALGORITHM_VERSION,
        )
    }

    /**
     * 仅有阶段分钟数（没有阶段时间线）时的兜底评估入口。
     * 用于旧版手环缓存 / 云端仅存汇总分钟数的场景；置信度上限 60，并显式标记。
     */
    fun analyzeMinutes(
        totalMinutes: Int,
        deepMinutes: Int,
        lightMinutes: Int,
        remMinutes: Int,
        awakeMinutes: Int,
        config: SleepScoreConfig = SleepScoreConfig.DEFAULT,
    ): SleepQualityReport? {
        val total = max(0, totalMinutes)
        val deep = max(0, deepMinutes)
        val light = max(0, lightMinutes)
        val rem = max(0, remMinutes)
        val awake = max(0, awakeMinutes)
        val parts = deep + light + rem
        if (total == 0 && parts == 0 && awake == 0) return null
        val tst = if (total > 0) total.toDouble() else parts.toDouble()
        val scale = if (parts > 0 && parts != tst.toInt()) tst / parts else 1.0
        val deepM = deep * scale
        val lightM = light * scale
        val remM = rem * scale
        val tib = tst + awake
        // 汇总数据缺失入睡过程：用清醒分钟的低比例做保守估计，并降低置信度。
        val estSol = min(20.0, awake * 0.25)
        val waso = max(0.0, awake - estSol)
        val awakenings = if (waso >= 2.0) max(1, (waso / 15.0).roundToInt()) else 0
        val metrics = Metrics(
            totalSleepMinutes = tst,
            timeInBedMinutes = tib,
            sleepOnsetLatencyMinutes = estSol,
            sleepEfficiencyPercent = if (tib > 0) (tst / tib * 100.0).coerceIn(0.0, 100.0) else 0.0,
            awakenings = awakenings,
            wakeAfterSleepOnsetMinutes = waso,
            deepMinutes = deepM,
            lightMinutes = lightM,
            remMinutes = remM,
        )
        val warnings = arrayListOf("仅基于汇总分钟数估算，缺少阶段时间线与入睡潜伏期精度")
        if (tst < 240) warnings.add("有效睡眠时长不足 4 小时，置信度降低")
        val confidence = computeConfidence(0.0, 0.0, tst, 0, 0, 60.0)
        val assessment = score(metrics, config, confidence, warnings)
        return buildReport(
            score = assessment.totalScore,
            grade = gradeOf(assessment.totalScore),
            totalSleepMinutes = tst,
            timeInBedMinutes = tib,
            sleepOnsetLatencyMinutes = estSol,
            sleepEfficiencyPercent = metrics.sleepEfficiencyPercent,
            awakenings = awakenings,
            wakeAfterSleepOnsetMinutes = waso,
            deepMinutes = deepM,
            lightMinutes = lightM,
            remMinutes = remM,
            componentScores = assessment.components,
            confidence = confidence,
            dataQuality = SleepDataQuality(
                inputSamples = 0,
                usedEpochs = 0,
                imputedEpochs = 0,
                droppedSamples = 0,
                repairedEpochs = 0,
                warnings = warnings,
            ),
            segments = emptyList(),
            advice = buildAdvice(metrics, assessment.components, config),
            algorithmVersion = ALGORITHM_VERSION,
        )
    }

    private data class CleanSample(val startSec: Long, val endSec: Long, val stage: SleepStageId)

    private data class Metrics(
        val totalSleepMinutes: Double,
        val timeInBedMinutes: Double,
        val sleepOnsetLatencyMinutes: Double,
        val sleepEfficiencyPercent: Double,
        val awakenings: Int,
        val wakeAfterSleepOnsetMinutes: Double,
        val deepMinutes: Double,
        val lightMinutes: Double,
        val remMinutes: Double,
    )

    private data class ScoreResult(val totalScore: Double, val components: SleepComponentScores)

    private fun score(metrics: Metrics, c: SleepScoreConfig, confidence: Double, warnings: List<String>): ScoreResult {
        val deepPct = if (metrics.totalSleepMinutes > 0) metrics.deepMinutes / metrics.totalSleepMinutes * 100.0 else 0.0
        val remPct = if (metrics.totalSleepMinutes > 0) metrics.remMinutes / metrics.totalSleepMinutes * 100.0 else 0.0
        val lightPct = if (metrics.totalSleepMinutes > 0) metrics.lightMinutes / metrics.totalSleepMinutes * 100.0 else 0.0

        val duration = clamp100(
            100.0 - when {
                metrics.totalSleepMinutes < c.durationOptimalMin ->
                    (c.durationOptimalMin - metrics.totalSleepMinutes) / 60.0 * c.durationPenaltyPerShortHour
                metrics.totalSleepMinutes > c.durationOptimalMax ->
                    (metrics.totalSleepMinutes - c.durationOptimalMax) / 60.0 * c.durationPenaltyPerLongHour
                else -> 0.0
            },
        )
        val efficiency = clamp100(
            if (metrics.sleepEfficiencyPercent >= c.efficiencyOptimalPct) 100.0
            else 100.0 - (c.efficiencyOptimalPct - metrics.sleepEfficiencyPercent) * c.efficiencyPenaltyPerPct,
        )
        val continuity = clamp100(
            100.0 -
                max(0, metrics.awakenings - 1) * c.awakeningPenalty * 10.0 -
                max(0.0, metrics.wakeAfterSleepOnsetMinutes - c.wasoFreeMinutes) * c.wasoPenaltyPerMinute,
        )
        // 注意：awakeningPenalty 的默认 1.0 乘以 10 即“从第 2 次起每次扣 10 分”。
        val deepScore = rangeScore(deepPct, c.deepMinPct, c.deepMaxPct, c.architecturePenaltyPerPct)
        val remScore = rangeScore(remPct, c.remMinPct, c.remMaxPct, c.architecturePenaltyPerPct)
        val lightScore = rangeScore(lightPct, c.lightMinPct, c.lightMaxPct, 2.0)
        val architecture = clamp100(deepScore * 0.4 + remScore * 0.4 + lightScore * 0.2)
        val latency = latencyScore(metrics.sleepOnsetLatencyMinutes, c)

        val weights = listOf(
            c.weightDuration to duration,
            c.weightEfficiency to efficiency,
            c.weightContinuity to continuity,
            c.weightArchitecture to architecture,
            c.weightLatency to latency,
        )
        val totalWeight = weights.sumOf { it.first }.takeIf { it > 0.0 } ?: 1.0
        var total = weights.sumOf { it.first * it.second } / totalWeight

        // 数据置信度很低时向中性分收敛，避免缺失/噪声导致极端虚高或虚低。
        if (confidence < 60.0) {
            val alpha = ((confidence - 20.0) / 40.0).coerceIn(0.0, 1.0)
            total = 50.0 + (total - 50.0) * alpha
        }
        if (metrics.totalSleepMinutes <= 0.0) total = 0.0
        val rounded = (clamp100(total) * 10.0).roundToInt() / 10.0
        return ScoreResult(
            totalScore = rounded,
            components = SleepComponentScores(
                duration = round1(duration),
                efficiency = round1(efficiency),
                continuity = round1(continuity),
                architecture = round1(architecture),
                latency = round1(latency),
            ),
        )
    }

    private fun latencyScore(sol: Double, c: SleepScoreConfig): Double {
        val idealMin = c.latencyOptimalMin
        val idealMax = c.latencyOptimalMax
        val v = when {
            sol <= idealMin -> 85.0 + (sol / idealMin.coerceAtLeast(1.0)) * 15.0
            sol <= idealMax -> 100.0
            sol <= 30.0 -> 100.0 - (sol - idealMax) / max(1.0, 30.0 - idealMax) * 20.0
            sol <= 60.0 -> 80.0 - (sol - 30.0) / 30.0 * 40.0
            else -> max(20.0, 40.0 - (sol - 60.0) * 0.5)
        }
        return clamp100(v)
    }

    private fun rangeScore(value: Double, low: Double, high: Double, penaltyPerPct: Double): Double = clamp100(
        when {
            value < low -> 100.0 - (low - value) * penaltyPerPct
            value > high -> 100.0 - (value - high) * penaltyPerPct
            else -> 100.0
        },
    )

    private fun computeConfidence(
        imputeRatio: Double,
        repairRatio: Double,
        totalSleepMinutes: Double,
        sampleCount: Int,
        dropped: Int,
        base: Double,
    ): Double {
        var conf = base
        conf -= imputeRatio * 45.0
        conf -= repairRatio * 20.0
        conf -= min(10.0, dropped * 0.5)
        if (totalSleepMinutes < 240.0) conf -= 15.0
        if (sampleCount in 1..9) conf -= 10.0
        return conf.coerceIn(20.0, 100.0)
    }

    private fun gradeOf(score: Double): SleepGrade = when {
        score >= 90.0 -> SleepGrade.EXCELLENT
        score >= 80.0 -> SleepGrade.GOOD
        score >= 70.0 -> SleepGrade.FAIR
        score >= 60.0 -> SleepGrade.POOR
        else -> SleepGrade.VERY_POOR
    }

    private fun buildAdvice(metrics: Metrics, components: SleepComponentScores, c: SleepScoreConfig): List<String> {
        val out = ArrayList<String>()
        if (metrics.totalSleepMinutes < c.durationOptimalMin) {
            out.add("睡眠时长偏短，建议固定作息并尽量保证 7~9 小时睡眠")
        } else if (metrics.totalSleepMinutes > c.durationOptimalMax) {
            out.add("睡眠时长偏长，可关注睡眠质量与日间精神状态")
        }
        if (components.latency < 80.0 && metrics.sleepOnsetLatencyMinutes > 30.0) {
            out.add("入睡时间较长，睡前减少屏幕使用与咖啡因摄入")
        }
        if (components.efficiency < 85.0) {
            out.add("睡眠效率偏低，建议减少卧床清醒时间、保持规律起床时间")
        }
        if (components.continuity < 80.0) {
            out.add("夜间觉醒较频繁，注意睡前环境安静、温度与光线")
        }
        if (components.architecture < 70.0) {
            out.add("深睡或 REM 占比偏离常见范围，可结合多日趋势观察")
        }
        if (out.isEmpty()) out.add("睡眠指标整体良好，继续保持规律作息")
        return out
    }

    private fun buildReport(
        score: Double,
        grade: SleepGrade,
        totalSleepMinutes: Double,
        timeInBedMinutes: Double,
        sleepOnsetLatencyMinutes: Double,
        sleepEfficiencyPercent: Double,
        awakenings: Int,
        wakeAfterSleepOnsetMinutes: Double,
        deepMinutes: Double,
        lightMinutes: Double,
        remMinutes: Double,
        componentScores: SleepComponentScores,
        confidence: Double,
        dataQuality: SleepDataQuality,
        segments: List<SleepSegment>,
        advice: List<String>,
        algorithmVersion: String,
    ): SleepQualityReport {
        val tst = max(0.0, totalSleepMinutes)
        fun pct(m: Double) = if (tst > 0.0) round1(m / tst * 100.0) else 0.0
        return SleepQualityReport(
            algorithmVersion = algorithmVersion,
            score = score,
            grade = grade,
            totalSleepMinutes = tst.roundToInt(),
            timeInBedMinutes = timeInBedMinutes.roundToInt(),
            sleepOnsetLatencyMinutes = round1(sleepOnsetLatencyMinutes),
            sleepEfficiencyPercent = round1(sleepEfficiencyPercent),
            awakenings = awakenings,
            wakeAfterSleepOnsetMinutes = round1(wakeAfterSleepOnsetMinutes),
            deepMinutes = deepMinutes.roundToInt(),
            lightMinutes = lightMinutes.roundToInt(),
            remMinutes = remMinutes.roundToInt(),
            deepPercent = pct(deepMinutes),
            lightPercent = pct(lightMinutes),
            remPercent = pct(remMinutes),
            componentScores = componentScores,
            confidence = round1(confidence),
            dataQuality = dataQuality,
            segments = segments,
            advice = advice,
        )
    }

    private fun compressSegments(
        stages: Array<SleepStageId>,
        from: Int,
        toExclusive: Int,
        gridStartSec: Long,
        epochSec: Int,
    ): List<SleepSegment> {
        if (toExclusive <= from) return emptyList()
        val out = ArrayList<SleepSegment>()
        var runStart = from
        var cur = stages[from]
        for (i in from + 1..toExclusive) {
            val next = if (i < toExclusive) stages[i] else null
            if (next != cur) {
                val startSec = gridStartSec + runStart.toLong() * epochSec
                val endSec = gridStartSec + i.toLong() * epochSec
                out.add(
                    SleepSegment(
                        startEpochSec = startSec,
                        endEpochSec = endSec,
                        stage = cur,
                        durationMinutes = round1((endSec - startSec) / 60.0),
                    ),
                )
                runStart = i
                if (next != null) cur = next
            }
        }
        return out
    }

    /** 将过短的指定阶段连续片段并入相邻主导阶段。 */
    private fun collapseShortRuns(arr: Array<SleepStageId>, targets: Set<SleepStageId>, minEpochs: Int): Int {
        var changed = 0
        var i = 0
        val n = arr.size
        while (i < n) {
            if (arr[i] !in targets) { i++; continue }
            var j = i + 1
            while (j < n && arr[j] == arr[i]) j++
            if (j - i < minEpochs) {
                val prev = if (i > 0) arr[i - 1] else null
                val next = if (j < n) arr[j] else null
                val replacement = when {
                    prev != null && next != null && prev == next && prev !in targets -> prev
                    prev != null && prev !in targets && (next == null || next in targets) -> prev
                    next != null && next !in targets -> next
                    prev != null && prev !in targets -> prev
                    next != null -> next
                    else -> SleepStageId.LIGHT
                }
                for (k in i until j) arr[k] = replacement
                changed += j - i
            }
            i = j
        }
        return changed
    }

    /** 睡眠中间的短清醒片段并入相邻睡眠阶段；首尾清醒不处理（用于入睡潜伏期）。 */
    private fun collapseShortInternalRuns(arr: Array<SleepStageId>, target: SleepStageId, minEpochs: Int): Int {
        var changed = 0
        var i = 0
        val n = arr.size
        while (i < n) {
            if (arr[i] != target) { i++; continue }
            var j = i + 1
            while (j < n && arr[j] == target) j++
            val internal = i > 0 && j < n
            if (internal && j - i < minEpochs) {
                val prev = arr[i - 1]
                val next = arr[j]
                val replacement = if (prev == next) prev else if (prev != target) prev else next
                for (k in i until j) arr[k] = replacement
                changed += j - i
            }
            i = j
        }
        return changed
    }

    private fun firstKnownFrom(stages: Array<SleepStageId?>, start: Int): SleepStageId? {
        for (i in start until stages.size) {
            val s = stages[i]
            if (s != null) return s
        }
        return null
    }

    private fun floorDiv(a: Long, b: Long): Long {
        var r = a / b
        if ((a xor b) < 0 && r * b != a) r--
        return r
    }

    private fun ceilDiv(a: Long, b: Long): Long {
        var r = a / b
        if ((a xor b) >= 0 && r * b != a) r++
        return r
    }

    private fun clamp100(v: Double): Double = when {
        v.isNaN() -> 0.0
        v < 0.0 -> 0.0
        v > 100.0 -> 100.0
        else -> v
    }

    private fun round1(v: Double): Double = (v * 10.0).roundToInt() / 10.0
}

@Serializable
enum class SleepStageId { WAKE, LIGHT, DEEP, REM }

@Serializable
enum class SleepGrade {
    EXCELLENT, GOOD, FAIR, POOR, VERY_POOR;

    val label: String
        get() = when (this) {
            EXCELLENT -> "优秀"
            GOOD -> "良好"
            FAIR -> "中等"
            POOR -> "一般"
            VERY_POOR -> "较差"
        }
}

@Serializable
data class SleepRawSample(
    val timestampSec: Long,
    val stage: SleepStageId,
    val durationSec: Int? = null,
    val heartRate: Double? = null,
    val spo2: Double? = null,
    val movement: Double? = null,
)

@Serializable
data class SleepSegment(
    val startEpochSec: Long,
    val endEpochSec: Long,
    val stage: SleepStageId,
    val durationMinutes: Double,
)

@Serializable
data class SleepComponentScores(
    val duration: Double,
    val efficiency: Double,
    val continuity: Double,
    val architecture: Double,
    val latency: Double,
)

@Serializable
data class SleepDataQuality(
    val inputSamples: Int,
    val usedEpochs: Int,
    val imputedEpochs: Int,
    val droppedSamples: Int,
    val repairedEpochs: Int,
    val warnings: List<String> = emptyList(),
)

@Serializable
data class SleepQualityReport(
    val algorithmVersion: String,
    val score: Double,
    val grade: SleepGrade,
    val totalSleepMinutes: Int,
    val timeInBedMinutes: Int,
    val sleepOnsetLatencyMinutes: Double,
    val sleepEfficiencyPercent: Double,
    val awakenings: Int,
    val wakeAfterSleepOnsetMinutes: Double,
    val deepMinutes: Int,
    val lightMinutes: Int,
    val remMinutes: Int,
    val deepPercent: Double,
    val lightPercent: Double,
    val remPercent: Double,
    val componentScores: SleepComponentScores,
    val confidence: Double,
    val dataQuality: SleepDataQuality,
    val segments: List<SleepSegment>,
    val advice: List<String>,
)

/**
 * 评分参数（可整体替换，便于不同人群或后续校准）。
 * 默认值参考 AASM / NSF 成人睡眠建议；修改权重时总和不必为 1，算法内部会归一化。
 */
@Serializable
data class SleepScoreConfig(
    /** 分期 epoch 长度（秒），默认 30（AASM 标准）。 */
    val epochSec: Int = 30,
    /** 仅用于报告提示的最低睡眠时长阈值（分钟）。 */
    val minSessionMinutes: Int = 45,
    /** 单次评估最大会话时长（分钟），超出截断并降低置信度。 */
    val maxSessionMinutes: Int = 16 * 60,
    /** 会话内部允许补全的最大空档（分钟），超过则拆分成不同睡眠会话。 */
    val maxGapFillMinutes: Int = 120,
    /** Deep / REM 连续片段短于该分钟数时视为噪声合并。 */
    val minStageRunMinutes: Int = 3,
    /** 入睡后连续清醒达到该分钟数才计为一次夜间觉醒。 */
    val awakeningMinMinutes: Int = 2,
    /** NSF 建议成人睡眠时长下限（分钟，7 小时）。 */
    val durationOptimalMin: Double = 420.0,
    /** NSF 建议成人睡眠时长上限（分钟，9 小时）。 */
    val durationOptimalMax: Double = 540.0,
    /** 每偏短 1 小时的时长扣分。 */
    val durationPenaltyPerShortHour: Double = 18.0,
    /** 每偏长 1 小时的时长扣分。 */
    val durationPenaltyPerLongHour: Double = 15.0,
    /** 睡眠效率达标线（%）。 */
    val efficiencyOptimalPct: Double = 85.0,
    /** 睡眠效率每低 1 个百分点的扣分。 */
    val efficiencyPenaltyPerPct: Double = 3.0,
    /** 夜间觉醒次数扣分（从第 2 次起，每次 10 分）。 */
    val awakeningPenalty: Double = 1.0,
    /** 入睡后清醒时间（WASO）免扣分额度（分钟）。 */
    val wasoFreeMinutes: Double = 20.0,
    /** WASO 超出部分每分钟扣分。 */
    val wasoPenaltyPerMinute: Double = 1.2,
    /** 深睡占比合理下限（%）。 */
    val deepMinPct: Double = 13.0,
    /** 深睡占比合理上限（%）。 */
    val deepMaxPct: Double = 23.0,
    /** REM 占比合理下限（%）。 */
    val remMinPct: Double = 20.0,
    /** REM 占比合理上限（%）。 */
    val remMaxPct: Double = 25.0,
    /** 浅睡占比合理下限（%）。 */
    val lightMinPct: Double = 50.0,
    /** 浅睡占比合理上限（%）。 */
    val lightMaxPct: Double = 65.0,
    /** 深睡 / REM 占比每偏离 1 个百分点的扣分。 */
    val architecturePenaltyPerPct: Double = 5.0,
    /** 理想入睡潜伏期下限（分钟）。 */
    val latencyOptimalMin: Double = 10.0,
    /** 理想入睡潜伏期上限（分钟）。 */
    val latencyOptimalMax: Double = 20.0,
    /** 五维权重（默认合计 1.0）。 */
    val weightDuration: Double = 0.30,
    val weightEfficiency: Double = 0.25,
    val weightContinuity: Double = 0.20,
    val weightArchitecture: Double = 0.15,
    val weightLatency: Double = 0.10,
) {
    companion object {
        val DEFAULT = SleepScoreConfig()
    }
}