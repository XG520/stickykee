package cn.stickykee.nativeapp

import cn.stickykee.nativeapp.common.health.SleepQualityAnalyzer
import cn.stickykee.nativeapp.common.health.SleepQualityReport
import cn.stickykee.nativeapp.common.health.SleepRawSample
import cn.stickykee.nativeapp.common.health.SleepSegment
import cn.stickykee.nativeapp.common.health.SleepStageId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random
import kotlin.math.abs

/**
 * 公开 Sleep-EDF 标注数据集的算法一致性验证。
 * 由 scripts/sleep/validate_sleep_edf.py 生成 fixture 并读取 build/sleep-validation/result.json 生成报告。
 */
class SleepDatasetValidationTest {

    private data class RecordFixture(
        val id: String,
        val runs: List<Triple<Int, Int, SleepStageId>>,
        val epochs: Int,
    )

    private data class EvalResult(
        val accuracy: Double,
        val tstErrorMinutes: Double,
        val seErrorPercent: Double,
        val deepErrorPercent: Double,
        val lightErrorPercent: Double,
        val remErrorPercent: Double,
        val score: Double,
        val confidence: Double,
        val confusion: Array<IntArray>,
        val epochs: Int,
    )

    private data class Aggregated(
        val accuracy: Double,
        val kappa: Double,
        val recall: Map<SleepStageId, Double>,
        val metricsMae: Map<String, Double>,
        val meanScore: Double,
        val minScore: Double,
        val maxScore: Double,
        val meanConfidence: Double,
        val perRecord: List<JsonObject>,
        val epochs: Int,
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val baseEpochSec = 1_700_000_010L // 30 秒网格对齐
    private val epochSec = 30

    @Test
    fun validateAgainstSleepEdfHypnograms() {
        val fixtureFile = locateProjectFile("scripts/sleep/sleep_edf_validation_fixture.json")
        assertTrue("缺少验证 fixture: $fixtureFile", fixtureFile.exists())
        val root = json.parseToJsonElement(fixtureFile.readText(Charsets.UTF_8)).jsonObject
        val records = root["records"]!!.jsonArray.map { parseRecord(it.jsonObject) }
        assertTrue("有效记录不足: ${records.size}", records.size >= 15)

        val cleanEvals = ArrayList<Pair<RecordFixture, EvalResult>>()
        val noisyEvals = ArrayList<Pair<RecordFixture, EvalResult>>()
        for (rec in records) {
            val gt = expandEpochs(rec)
            val cleanReport = SleepQualityAnalyzer.analyze(cleanSamples(rec))!!
            cleanEvals.add(rec to evaluate(cleanReport, gt, rec.epochs))

            val noisyReport = SleepQualityAnalyzer.analyze(perturbedSamples(gt))!!
            noisyEvals.add(rec to evaluate(noisyReport, gt, rec.epochs))
        }

        val clean = aggregate(cleanEvals)
        val noisy = aggregate(noisyEvals)
        val scoreMae = cleanEvals.zip(noisyEvals).map { (c, n) ->
            abs(c.second.score - n.second.score)
        }.average()

        val result = buildJsonObject {
            put("dataset", root["dataset"]?.jsonPrimitive?.content ?: "")
            put("sourceUrl", root["sourceUrl"]?.jsonPrimitive?.content ?: "")
            put("recordCount", records.size)
            put("epochSec", epochSec)
            put("records", buildJsonArray { records.forEach { add(JsonPrimitive(it.id)) } })
            put("clean", clean.toJson())
            put("perturbed", noisy.toJson())
            put("scoreMaePerturbedVsClean", round2(scoreMae))
        }
        val out = locateProjectFile("app-android/app/build/sleep-validation/result.json")
        out.parentFile?.mkdirs()
        out.writeText(result.toString(), Charsets.UTF_8)

        // 校验门槛：低于门槛说明算法退化或数据解析有误
        assertTrue("干净分段准确率过低: ${clean.accuracy}", clean.accuracy >= 0.85)
        assertTrue("干净 Kappa 过低: ${clean.kappa}", clean.kappa >= 0.80)
        assertTrue("加噪分段准确率过低: ${noisy.accuracy}", noisy.accuracy >= 0.75)
        assertTrue("干净 TST MAE 过大: ${clean.metricsMae["totalSleepMinutes"]}", (clean.metricsMae["totalSleepMinutes"] ?: 99.0) <= 12.0)
        assertTrue("加噪 TST MAE 过大: ${noisy.metricsMae["totalSleepMinutes"]}", (noisy.metricsMae["totalSleepMinutes"] ?: 99.0) <= 30.0)
        assertTrue("加噪置信度未下降", noisy.meanConfidence < clean.meanConfidence)
    }

    private fun parseRecord(obj: JsonObject): RecordFixture {
        val runs = obj["runs"]!!.jsonArray.map { run ->
            val a = run.jsonArray
            Triple(
                a[0].jsonPrimitive.int,
                a[1].jsonPrimitive.int,
                SleepStageId.valueOf(a[2].jsonPrimitive.content),
            )
        }
        return RecordFixture(
            id = obj["id"]!!.jsonPrimitive.content,
            runs = runs,
            epochs = obj["epochs"]!!.jsonPrimitive.int,
        )
    }

    private fun expandEpochs(rec: RecordFixture): List<SleepStageId> {
        val out = ArrayList<SleepStageId>(rec.epochs)
        for ((_, count, stage) in rec.runs) repeat(count) { out.add(stage) }
        return out
    }

    private fun cleanSamples(rec: RecordFixture): List<SleepRawSample> {
        val list = rec.runs.map { (startIdx, count, stage) ->
            SleepRawSample(
                timestampSec = baseEpochSec + startIdx.toLong() * epochSec,
                stage = stage,
                durationSec = count * epochSec,
            )
        }.toMutableList()
        val last = rec.runs.last()
        if (last.third != SleepStageId.WAKE) {
            list.add(
                SleepRawSample(
                    timestampSec = baseEpochSec + rec.epochs.toLong() * epochSec,
                    stage = SleepStageId.WAKE,
                    durationSec = epochSec,
                ),
            )
        }
        return list
    }

    private fun perturbedSamples(gt: List<SleepStageId>): List<SleepRawSample> {
        val rng = Random(20261221L + gt.size)
        val stages = gt.toMutableList()
        val stagesAll = SleepStageId.entries.toList()

        // 3% 随机翻转
        for (i in stages.indices) {
            if (rng.nextDouble() < 0.03) {
                val others = stagesAll.filter { it != stages[i] }
                stages[i] = others[rng.nextInt(others.size)]
            }
        }
        // 5 段连续缺失，每段 10 个 epoch（避免动到窗口首尾，保证时间范围可比）
        val dropped = BooleanArray(stages.size)
        val margin = 60.coerceAtMost(stages.size / 6)
        if (stages.size > margin * 2 + 50) {
            repeat(5) {
                val start = margin + rng.nextInt(stages.size - margin * 2 - 10)
                for (j in start until start + 10) dropped[j] = true
            }
        }

        val samples = ArrayList<SleepRawSample>()
        for (i in stages.indices) {
            if (dropped[i]) continue
            samples.add(
                SleepRawSample(
                    timestampSec = baseEpochSec + i.toLong() * epochSec,
                    stage = stages[i],
                    durationSec = epochSec,
                ),
            )
        }
        // 1% 重复样本
        val duplicateCount = (samples.size * 0.01).toInt().coerceAtLeast(1)
        repeat(duplicateCount) {
            val s = samples[rng.nextInt(samples.size)]
            samples.add(s)
        }
        samples.shuffle(rng)
        return samples
    }

    private fun evaluate(report: SleepQualityReport, gt: List<SleepStageId>, totalEpochs: Int): EvalResult {
        val predicted = arrayOfNulls<SleepStageId>(totalEpochs)
        for (seg in report.segments) fillSegment(predicted, seg)
        val confusion = Array(4) { IntArray(4) }
        for (i in 0 until totalEpochs) {
            val p = predicted[i] ?: SleepStageId.WAKE
            confusion[gt[i].ordinal][p.ordinal]++
        }
        val matches = (0..3).sumOf { confusion[it][it] }
        val accuracy = matches.toDouble() / totalEpochs

        val firstSleep = gt.indexOfFirst { it != SleepStageId.WAKE }
        val lastSleep = gt.indexOfLast { it != SleepStageId.WAKE }
        val sleepEpochs = (firstSleep..lastSleep).count { gt[it] != SleepStageId.WAKE }
        val deepEpochs = (firstSleep..lastSleep).count { gt[it] == SleepStageId.DEEP }
        val remEpochs = (firstSleep..lastSleep).count { gt[it] == SleepStageId.REM }
        val tibEpochs = lastSleep + 1
        val tst = sleepEpochs * 0.5
        val se = if (tibEpochs > 0) sleepEpochs.toDouble() / tibEpochs * 100.0 else 0.0
        val deepPct = if (sleepEpochs > 0) deepEpochs.toDouble() / sleepEpochs * 100.0 else 0.0
        val remPct = if (sleepEpochs > 0) remEpochs.toDouble() / sleepEpochs * 100.0 else 0.0
        val lightPct = if (sleepEpochs > 0) 100.0 - deepPct - remPct else 0.0

        return EvalResult(
            accuracy = accuracy,
            tstErrorMinutes = abs(report.totalSleepMinutes - tst),
            seErrorPercent = abs(report.sleepEfficiencyPercent - se),
            deepErrorPercent = abs(report.deepPercent - deepPct),
            lightErrorPercent = abs(report.lightPercent - lightPct),
            remErrorPercent = abs(report.remPercent - remPct),
            score = report.score,
            confidence = report.confidence,
            confusion = confusion,
            epochs = totalEpochs,
        )
    }

    private fun fillSegment(target: Array<SleepStageId?>, seg: SleepSegment) {
        val start = ((seg.startEpochSec - baseEpochSec) / epochSec).toInt().coerceAtLeast(0)
        val end = ((seg.endEpochSec - baseEpochSec) / epochSec).toInt().coerceAtMost(target.size)
        for (i in start until end) target[i] = seg.stage
    }

    private fun aggregate(items: List<Pair<RecordFixture, EvalResult>>): Aggregated {
        val confusion = Array(4) { IntArray(4) }
        items.forEach { (_, e) -> for (i in 0..3) for (j in 0..3) confusion[i][j] += e.confusion[i][j] }
        val total = items.sumOf { it.second.epochs }
        val matches = (0..3).sumOf { confusion[it][it] }
        val accuracy = matches.toDouble() / total
        var pe = 0.0
        for (c in 0..3) {
            val row = confusion[c].sum()
            val col = (0..3).sumOf { confusion[it][c] }
            pe += row.toDouble() * col / total / total
        }
        val po = accuracy
        val kappa = if (pe < 1.0) (po - pe) / (1.0 - pe) else 1.0
        val recall = SleepStageId.entries.associateWith { s ->
            val row = confusion[s.ordinal]
            val sum = row.sum()
            if (sum == 0) 0.0 else row[s.ordinal].toDouble() / sum
        }
        val mae = mapOf(
            "totalSleepMinutes" to items.map { it.second.tstErrorMinutes }.average(),
            "sleepEfficiencyPercent" to items.map { it.second.seErrorPercent }.average(),
            "deepPercent" to items.map { it.second.deepErrorPercent }.average(),
            "lightPercent" to items.map { it.second.lightErrorPercent }.average(),
            "remPercent" to items.map { it.second.remErrorPercent }.average(),
        )
        val perRecord = items.map { (rec, e) ->
            buildJsonObject {
                put("id", rec.id)
                put("epochs", rec.epochs)
                put("accuracy", round4(e.accuracy))
                put("tstErrorMinutes", round2(e.tstErrorMinutes))
                put("seErrorPercent", round2(e.seErrorPercent))
                put("score", round2(e.score))
                put("confidence", round2(e.confidence))
            }
        }
        return Aggregated(
            accuracy = accuracy,
            kappa = kappa,
            recall = recall,
            metricsMae = mae,
            meanScore = items.map { it.second.score }.average(),
            minScore = items.minOf { it.second.score },
            maxScore = items.maxOf { it.second.score },
            meanConfidence = items.map { it.second.confidence }.average(),
            perRecord = perRecord,
            epochs = total,
        )
    }

    private fun Aggregated.toJson(): JsonObject = buildJsonObject {
        put("epochs", epochs)
        put("accuracy", round4(accuracy))
        put("kappa", round4(kappa))
        putJsonObject("recall") { recall.forEach { (stage, value) -> put(stage.name, round4(value)) } }
        putJsonObject("metricsMae") { metricsMae.forEach { (key, value) -> put(key, round2(value)) } }
        put("meanScore", round2(meanScore))
        put("minScore", round2(minScore))
        put("maxScore", round2(maxScore))
        put("meanConfidence", round2(meanConfidence))
        put("perRecord", JsonArray(perRecord))
    }

    private fun locateProjectFile(relative: String): File = locateProjectPath(relative)

    private fun locateProjectPath(relative: String): File {
        var dir: File? = File("").absoluteFile
        repeat(8) {
            val base = dir ?: return@repeat
            val candidate = File(base, relative)
            if (candidate.exists() || File(base, "scripts/sleep/sleep_edf_validation_fixture.json").exists()) return candidate
            dir = base.parentFile
        }
        return File(File("").absoluteFile, "../../$relative").canonicalFile
    }

    private fun round2(v: Double): Double = kotlin.math.round(v * 100.0) / 100.0
    private fun round4(v: Double): Double = kotlin.math.round(v * 10000.0) / 10000.0
}