package cn.stickykee.nativeapp.band.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * 活动文件解析测试：使用 freeband 的 Gadgetbridge / synthetic fixtures
 * （app/src/test/resources/band/ 目录下的 json），断言与 ios_tests_activity_swift_main.swift 对齐。
 */
class MiBandActivityFixturesTest {

    private fun hex(s: String): ByteArray = hexToBytes(s)
    private fun toHex(b: ByteArray): String = b.toHex()

    private fun fixture(name: String): JsonObject {
        val stream = javaClass.classLoader!!.getResourceAsStream("band/$name")
            ?: error("missing fixture band/$name")
        val text = stream.use { it.readBytes().toString(Charsets.UTF_8) }
        return Json.parseToJsonElement(text).jsonObject
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun concat(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (p in parts) out.write(p)
        return out.toByteArray()
    }

    private fun u32le(v: Long): ByteArray = bytes(
        (v and 0xFF).toInt(), ((v ushr 8) and 0xFF).toInt(),
        ((v ushr 16) and 0xFF).toInt(), ((v ushr 24) and 0xFF).toInt(),
    )

    private fun isNull(e: JsonElement?): Boolean = e == null || e is JsonNull

    private fun JsonObject.intOrNull(key: String): Int? {
        val e = this[key]
        return if (isNull(e)) null else e!!.jsonPrimitive.int
    }

    private fun JsonObject.longOrNull(key: String): Long? {
        val e = this[key]
        return if (isNull(e)) null else e!!.jsonPrimitive.longOrNull
    }

    private fun stageByName(name: String): SleepStage = when (name) {
        "awake" -> SleepStage.AWAKE
        "light" -> SleepStage.LIGHT
        "deep" -> SleepStage.DEEP
        "rem" -> SleepStage.REM
        "not_sleep" -> SleepStage.NOT_SLEEP
        else -> SleepStage.UNKNOWN
    }

    private fun makeFile(id7: ByteArray, pad: Int, body: ByteArray, withCrc: Boolean = true): ByteArray {
        val head = concat(id7, bytes(pad), body)
        if (!withCrc) return head
        return concat(head, u32le(MiBandCrypto.crc32(head)))
    }

    // ------------------------------------------------------------------
    // Daily summary fixture (Gadgetbridge, 无 CRC)
    // ------------------------------------------------------------------

    private fun checkDailySummary(name: String, ds: DailySummaryParsed, d: JsonObject) {
        fun checkInt(key: String, actual: Int?) {
            val exp = d[key]
            if (isNull(exp)) {
                assertNull("$name $key", actual)
            } else {
                assertEquals("$name $key", exp!!.jsonPrimitive.int, actual)
            }
        }

        fun checkLong(key: String, actual: Long?) {
            val exp = d[key]
            if (isNull(exp)) {
                assertNull("$name $key", actual)
            } else {
                assertEquals("$name $key", exp!!.jsonPrimitive.longOrNull, actual)
            }
        }

        checkInt("steps", ds.steps)
        checkInt("active_calories", ds.activeCalories)
        checkInt("hr_resting", ds.hrResting)
        checkInt("hr_max", ds.hrMax)
        checkLong("hr_max_ts", ds.hrMaxTs)
        checkInt("hr_min", ds.hrMin)
        checkLong("hr_min_ts", ds.hrMinTs)
        checkInt("hr_avg", ds.hrAvg)
        checkInt("stress_avg", ds.stressAvg)
        checkInt("stress_max", ds.stressMax)
        checkInt("stress_min", ds.stressMin)
        checkInt("standing", ds.standing)
        checkInt("calories", ds.calories)
        checkInt("recovery_hours", ds.recoveryHours)
        checkInt("spo2_max", ds.spo2Max)
        checkLong("spo2_max_ts", ds.spo2MaxTs)
        checkInt("spo2_min", ds.spo2Min)
        checkLong("spo2_min_ts", ds.spo2MinTs)
        checkInt("spo2_avg", ds.spo2Avg)
        checkInt("training_load_day", ds.trainingLoadDay)
        checkInt("training_load_week", ds.trainingLoadWeek)
        checkInt("training_load_level", ds.trainingLoadLevel)
        checkInt("vitality_light", ds.vitalityIncreaseLight)
        checkInt("vitality_moderate", ds.vitalityIncreaseModerate)
        checkInt("vitality_high", ds.vitalityIncreaseHigh)
        checkInt("vitality_current", ds.vitalityCurrent)
    }

    @Test
    fun dailySummaryFixture() {
        val cases = fixture("gb_daily_summary.json")["cases"]!!.jsonArray
        assertTrue(cases.isNotEmpty())
        for (el in cases) {
            val c = el.jsonObject
            val name = c["name"]!!.jsonPrimitive.content
            val raw = c["hex"]!!.jsonPrimitive.content
            val hasCrc = c["has_crc"]?.jsonPrimitive?.booleanOrNull ?: true
            val r = MiBandActivity.parseFile(hex(raw), hasCrc = hasCrc)
            if (c["expect_error"]?.jsonPrimitive?.booleanOrNull == true) {
                assertNotNull("$name should error", r.error)
                continue
            }
            assertNull("$name: ${r.error}", r.error)
            assertEquals(name, ActivityFileKind.DAILY_SUMMARY, r.kind)
            val ds = r.dailySummary
            assertNotNull("$name daily", ds)
            checkDailySummary(name, ds!!, c["expect"]!!.jsonObject["data"]!!.jsonObject)
            // 映射到 BandDailySummary 不崩溃且关键字段一致
            val band = ds.toBand()
            assertEquals(name, ds.steps, band.steps)
            assertEquals(name, ds.calories, band.calories)
            assertEquals(name, ds.hrResting, band.hrResting)
        }
    }

    // ------------------------------------------------------------------
    // Manual samples v1 fixture (Gadgetbridge, 带 CRC)
    // ------------------------------------------------------------------

    @Test
    fun manualSamplesV1Fixture() {
        val cases = fixture("gb_manual_samples_v1.json")["cases"]!!.jsonArray
        assertTrue(cases.isNotEmpty())
        for (el in cases) {
            val c = el.jsonObject
            val name = c["name"]!!.jsonPrimitive.content
            val r = MiBandActivity.parseFile(hex(c["hex"]!!.jsonPrimitive.content))
            if (c["expect_error"]?.jsonPrimitive?.booleanOrNull == true) {
                assertNotNull("$name should error", r.error)
                continue
            }
            assertNull("$name: ${r.error}", r.error)
            assertEquals(name, ActivityFileKind.MANUAL_SAMPLES, r.kind)
            val id = r.id!!
            val expect = c["expect"]!!.jsonObject
            val fid = expect["file_id"]?.jsonObject
            if (fid != null) {
                assertEquals(name, fid["version"]!!.jsonPrimitive.int, id.version)
                assertEquals(name, fid["tz_quarters"]!!.jsonPrimitive.int, id.tz15Min)
                assertEquals(name, fid["subtype"]!!.jsonPrimitive.int, id.subtype)
                assertEquals(name, fid["detail"]!!.jsonPrimitive.int, id.detailType)
            }
            val samples = r.manualSamples!!.samples
            val expectedSamples = expect["data"]!!.jsonObject["samples"]!!.jsonArray
            assertEquals(name, expectedSamples.size, samples.size)
            for (i in expectedSamples.indices) {
                val e = expectedSamples[i].jsonObject
                e.intOrNull("ts")?.let { assertEquals(name, it.toLong(), samples[i].timestampSec) }
                assertEquals(name, e["type"]!!.jsonPrimitive.int, samples[i].type)
                assertEquals(name, e["value"]!!.jsonPrimitive.int.toLong(), samples[i].value)
            }
        }
    }

    // ------------------------------------------------------------------
    // synthetic.json：文件、分片、ID 列表、拉取顺序
    // ------------------------------------------------------------------

    private fun checkSleepDetails(name: String, sd: SleepDetailsParsed, d: JsonObject) {
        d.intOrNull("is_awake")?.let { assertEquals("$name is_awake", it, sd.isAwake) }
        d.longOrNull("bed_time")?.let { assertEquals("$name bed_time", it, sd.bedTimeSec) }
        d.longOrNull("wakeup_time")?.let { assertEquals("$name wakeup_time", it, sd.wakeTimeSec) }
        if (d.containsKey("sleep_quality")) {
            val exp = d["sleep_quality"]
            if (isNull(exp)) assertNull("$name sleep_quality", sd.sleepQuality)
            else assertEquals("$name sleep_quality", exp!!.jsonPrimitive.int, sd.sleepQuality)
        }
        d.longOrNull("bed_time2")?.let { assertEquals("$name bed_time2", it, sd.bedTime2Sec) }
        d.longOrNull("wakeup_time2")?.let { assertEquals("$name wakeup_time2", it, sd.wakeTime2Sec) }
        d["v6_unknown_hex"]?.takeIf { !isNull(it) }?.let {
            assertEquals("$name v6_unknown", it.jsonPrimitive.content, toHex(sd.unknownV6 ?: ByteArray(0)))
        }
        d.longOrNull("skipped_bytes")?.let { assertEquals("$name skipped", it.toInt(), sd.skippedBytes) }
        d.longOrNull("trailing_bytes")?.let { assertEquals("$name trailing", it.toInt(), sd.trailingBytes) }

        if (d.containsKey("blocks_error")) {
            assertNotNull("$name blocks_error", sd.blocksError)
        }

        fun checkBlock(key: String, unit: Int, count: Int, firstTs: Long?, values: List<Int>) {
            val block = when (key) {
                "hr" -> sd.heartRate?.let { SleepSampleBlock(it.unit, it.count, it.firstTimestampSec, it.values.map { v -> v.toInt() }) }
                "spo2" -> sd.spo2?.let { SleepSampleBlock(it.unit, it.count, it.firstTimestampSec, it.values.map { v -> v.toInt() }) }
                else -> sd.snore?.let { SleepSampleBlock(it.unit, it.count, it.firstTimestampSec, it.values.map { v -> v.toInt() }) }
            }
            assertNotNull("$name $key block", block)
            assertEquals("$name $key unit", unit, block!!.unit)
            assertEquals("$name $key count", count, block.count)
            assertEquals("$name $key first_ts", firstTs, block.firstTimestampSec)
            assertEquals("$name $key values", values, block.values)
        }

        for (key in listOf("hr", "spo2", "snore")) {
            val e = d[key] ?: continue
            if (isNull(e)) {
                when (key) {
                    "hr" -> assertNull("$name hr", sd.heartRate)
                    "spo2" -> assertNull("$name spo2", sd.spo2)
                    "snore" -> assertNull("$name snore", sd.snore)
                }
            } else {
                val o = e.jsonObject
                checkBlock(
                    key,
                    o["unit"]!!.jsonPrimitive.int,
                    o["count"]!!.jsonPrimitive.int,
                    o.longOrNull("first_ts"),
                    o["values"]!!.jsonArray.map { it.jsonPrimitive.int },
                )
            }
        }

        d["packets"]?.takeIf { !isNull(it) }?.jsonArray?.let { packets ->
            assertTrue("$name packet count ${sd.packets.size} < ${packets.size}", sd.packets.size >= packets.size)
            for (i in packets.indices) {
                val e = packets[i].jsonObject
                val p = sd.packets[i]
                assertEquals("$name packet $i type", e["type"]!!.jsonPrimitive.int, p.type)
                e.intOrNull("flags")?.let { assertEquals("$name packet $i flags", it, p.flags) }
                e.intOrNull("parity")?.let { assertEquals("$name packet $i parity", it, p.parity) }
                if (e.containsKey("length")) {
                    val l = e["length"]
                    if (isNull(l)) assertNull("$name packet $i length", p.length)
                    else assertEquals("$name packet $i length", l!!.jsonPrimitive.int, p.length)
                }
                e["payload_hex"]?.takeIf { !isNull(it) }?.let {
                    assertEquals("$name packet $i payload", it.jsonPrimitive.content, toHex(p.payload ?: ByteArray(0)))
                }
            }
        }

        d["stages"]?.takeIf { !isNull(it) }?.jsonArray?.let { stages ->
            assertEquals("$name stages count", stages.size, sd.stages.size)
            for (i in stages.indices) {
                val e = stages[i].jsonObject
                val s = sd.stages[i]
                assertEquals("$name stage $i ts", e["ts"]!!.jsonPrimitive.longOrNull, s.timestampSec)
                assertEquals("$name stage $i stage", stageByName(e["stage"]!!.jsonPrimitive.content), s.stage)
                assertEquals("$name stage $i duration", e["duration_min"]!!.jsonPrimitive.int, s.durationMinutes)
            }
        }

        d["summaries"]?.takeIf { !isNull(it) }?.jsonArray?.let { sums ->
            assertEquals("$name summaries count", sums.size, sd.summaries.size)
            for (i in sums.indices) {
                val e = sums[i].jsonObject
                val s = sd.summaries[i]
                e.intOrNull("sleep_index")?.let { assertEquals("$name sum $i index", it, s.sleepIndex) }
                e.intOrNull("wake_count")?.let { assertEquals("$name sum $i wake count", it, s.wakeCount) }
                e.intOrNull("sleep_min")?.let { assertEquals("$name sum $i sleep_min", it, s.sleepMinutes) }
                e.intOrNull("awake_min")?.let { assertEquals("$name sum $i awake_min", it, s.awakeMinutes) }
                e.intOrNull("light_min")?.let { assertEquals("$name sum $i light_min", it, s.lightMinutes) }
                e.intOrNull("rem_min")?.let { assertEquals("$name sum $i rem_min", it, s.remMinutes) }
                e.intOrNull("deep_min")?.let { assertEquals("$name sum $i deep_min", it, s.deepMinutes) }
                e.intOrNull("flags")?.let { assertEquals("$name sum $i flags", it, s.flags) }
                e.intOrNull("unknown_min")?.let { assertEquals("$name sum $i unknown_min", it, s.unknownMinutes) }
            }
        }

        d["rr"]?.takeIf { !isNull(it) }?.jsonArray?.let { rrs ->
            assertEquals("$name rr count", rrs.size, sd.rrIntervals.size)
            for (i in rrs.indices) {
                val e = rrs[i].jsonObject
                val rr = sd.rrIntervals[i]
                assertEquals("$name rr $i ts_raw", e["ts_raw"]!!.jsonPrimitive.longOrNull, rr.tsRaw)
                assertEquals(
                    "$name rr $i values",
                    e["rr_ms"]!!.jsonArray.map { it.jsonPrimitive.int },
                    rr.intervalsMs,
                )
            }
        }

        d["respiratory"]?.takeIf { !isNull(it) }?.jsonArray?.let { breaths ->
            assertEquals("$name respiratory count", breaths.size, sd.respiratoryRate.size)
            for (i in breaths.indices) {
                val e = breaths[i].jsonObject
                val b = sd.respiratoryRate[i]
                assertEquals("$name breath $i ts", e["ts"]!!.jsonPrimitive.longOrNull, b.timestampSec)
                assertEquals("$name breath $i brpm", e["brpm"]!!.jsonPrimitive.int, b.breathsPerMinute)
            }
        }
    }

    private fun checkSleepStages(name: String, st: SleepStagesParsed, d: JsonObject) {
        d.intOrNull("total_min")?.let { assertEquals("$name total_min", it, st.totalMinutes) }
        d.longOrNull("bed_time")?.let { assertEquals("$name bed_time", it, st.bedTimeSec) }
        d.longOrNull("wakeup_time")?.let { assertEquals("$name wakeup_time", it, st.wakeTimeSec) }
        d.intOrNull("deep_min")?.let { assertEquals("$name deep_min", it, st.deepMinutes) }
        d.intOrNull("light_min")?.let { assertEquals("$name light_min", it, st.lightMinutes) }
        d.intOrNull("rem_min")?.let { assertEquals("$name rem_min", it, st.remMinutes) }
        d.intOrNull("awake_min")?.let { assertEquals("$name awake_min", it, st.awakeMinutes) }
        d["no_data"]?.let { assertEquals("$name no_data", it.jsonPrimitive.booleanOrNull, st.noData) }
        d["stages"]?.takeIf { !isNull(it) }?.jsonArray?.let { stages ->
            assertEquals("$name stages count", stages.size, st.stages.size)
            for (i in stages.indices) {
                val e = stages[i].jsonObject
                val s = st.stages[i]
                assertEquals("$name stage $i ts", e["ts"]!!.jsonPrimitive.longOrNull, s.timestampSec)
                assertEquals("$name stage $i stage", stageByName(e["stage"]!!.jsonPrimitive.content), s.stage)
                e.intOrNull("raw")?.let { assertEquals("$name stage $i raw", it, s.raw) }
            }
        }
    }

    private fun checkManualSamples(name: String, ms: ManualSamplesParsed, d: JsonObject) {
        d.intOrNull("zero_value_records")?.let { assertEquals("$name zero", it, ms.zeroValueRecords) }
        val expected = d["samples"]!!.jsonArray
        assertEquals("$name samples", expected.size, ms.samples.size)
        for (i in expected.indices) {
            val e = expected[i].jsonObject
            val s = ms.samples[i]
            assertEquals("$name sample $i ts", e["ts"]!!.jsonPrimitive.longOrNull, s.timestampSec)
            assertEquals("$name sample $i type", e["type"]!!.jsonPrimitive.int, s.type)
            assertEquals("$name sample $i value", e["value"]!!.jsonPrimitive.longOrNull, s.value)
            e["celsius"]?.takeIf { !isNull(it) }?.let {
                assertEquals("$name sample $i celsius", it.jsonPrimitive.doubleOrNull!!, s.celsius!!, 1e-9)
            }
        }
    }

    @Test
    fun syntheticFixture() {
        val cases = fixture("synthetic.json")["cases"]!!.jsonArray
        assertTrue(cases.isNotEmpty())
        for (el in cases) {
            val c = el.jsonObject
            val name = c["name"]!!.jsonPrimitive.content
            when (val kind = c["kind"]!!.jsonPrimitive.content) {
                "crc" -> {
                    val data = hex(c["hex"]!!.jsonPrimitive.content)
                    assertEquals(name, c["expect"]!!.jsonPrimitive.content, java.lang.Long.toHexString(MiBandCrypto.crc32(data)))
                }
                "idlist" -> {
                    val ids = MiBandActivity.parseFileIdList(hex(c["hex"]!!.jsonPrimitive.content))
                    assertEquals(
                        name,
                        c["expect"]!!.jsonArray.map { it.jsonObject["hex"]!!.jsonPrimitive.content },
                        ids.map { it.hex },
                    )
                    // 长度非 7 的倍数 -> 空
                    val raw = hex(c["hex"]!!.jsonPrimitive.content)
                    assertTrue(MiBandActivity.parseFileIdList(raw + bytes(1)).isEmpty())
                    assertTrue(MiBandActivity.parseFileIdList(ByteArray(0)).isEmpty())
                }
                "fetch_order" -> {
                    val ids = c["ids"]!!.jsonArray.map {
                        MiBandActivity.parseFileId(hex(it.jsonPrimitive.content))!!
                    }
                    val sorted = ids.sortedWith(MiBandActivity.fetchOrderComparator)
                    assertEquals(
                        name,
                        c["expect"]!!.jsonArray.map { it.jsonPrimitive.content },
                        sorted.map { it.hex },
                    )
                }
                "chunks" -> {
                    val asm = MiBandActivity.Assembler()
                    var complete: ByteArray? = null
                    val failures = ArrayList<String>()
                    for (chunkEl in c["chunks"]!!.jsonArray) {
                        when (val r = asm.add(hex(chunkEl.jsonPrimitive.content))) {
                            is MiBandActivity.AssemblyResult.NeedMore -> {}
                            is MiBandActivity.AssemblyResult.Complete -> complete = r.file
                            is MiBandActivity.AssemblyResult.Failed -> failures.add(r.reason)
                        }
                    }
                    if (c["expect_error"]?.jsonPrimitive?.booleanOrNull == true) {
                        assertTrue("$name expected failure", failures.isNotEmpty())
                        continue
                    }
                    if (c["expect_crc_ok"]?.jsonPrimitive?.booleanOrNull == false) {
                        assertTrue("$name expected crc failure: $failures", failures.any { it.contains("crc") })
                        assertNull(name, complete)
                        continue
                    }
                    assertTrue("$name failures: $failures", failures.isEmpty())
                    assertNotNull("$name complete", complete)
                    if (c.containsKey("expect_file_hex")) {
                        assertEquals(name, c["expect_file_hex"]!!.jsonPrimitive.content, toHex(complete!!))
                    }
                    val expect = c["expect"]!!.jsonObject
                    val fid = expect["file_id"]?.jsonObject
                    val completeId = MiBandActivity.parseFileIdPrefix(complete!!)
                    assertNotNull("$name file id", completeId)
                    if (fid != null) {
                        assertEquals(name, fid["version"]!!.jsonPrimitive.int, completeId!!.version)
                    }
                    if (expect.containsKey("kind") && expect["kind"]!!.jsonPrimitive.content == "manual_samples") {
                        val parsed = MiBandActivity.parseFile(complete)
                        assertNull("$name parse: ${parsed.error}", parsed.error)
                        val samples = parsed.manualSamples!!.samples
                        val expectedSamples = expect["data"]!!.jsonObject["samples"]!!.jsonArray
                        assertEquals(name, expectedSamples.size, samples.size)
                        val first = expectedSamples[0].jsonObject
                        assertEquals(name, first["ts"]!!.jsonPrimitive.longOrNull, samples[0].timestampSec)
                        assertEquals(name, first["value"]!!.jsonPrimitive.int.toLong(), samples[0].value)
                    }
                }
                "file" -> {
                    val raw = hex(c["hex"]!!.jsonPrimitive.content)
                    val r = MiBandActivity.parseFile(raw)
                    if (c["expect_error"]?.jsonPrimitive?.booleanOrNull == true) {
                        assertNotNull("$name expected error", r.error)
                        continue
                    }
                    assertNull("$name: ${r.error}", r.error)
                    assertTrue("$name parsed", r.isParsed)
                    val expect = c["expect"]!!.jsonObject
                    val data = expect["data"]?.jsonObject
                    val kindName = r.kind
                    when (kindName) {
                        ActivityFileKind.DAILY_DETAILS -> {
                            // 我们不解析每分钟明细，仅验证封装/CRC
                            assertEquals("$name", true, r.crcOk)
                        }
                        ActivityFileKind.DAILY_SUMMARY -> {
                            assertNotNull("$name daily", r.dailySummary)
                            if (data != null) checkDailySummary(name, r.dailySummary!!, data)
                        }
                        ActivityFileKind.SLEEP_DETAILS -> {
                            assertNotNull("$name sleep details", r.sleepDetails)
                            if (data != null) checkSleepDetails(name, r.sleepDetails!!, data)
                        }
                        ActivityFileKind.SLEEP_STAGES -> {
                            assertNotNull("$name sleep stages", r.sleepStages)
                            if (data != null) checkSleepStages(name, r.sleepStages!!, data)
                        }
                        ActivityFileKind.MANUAL_SAMPLES -> {
                            assertNotNull("$name manual", r.manualSamples)
                            if (data != null) checkManualSamples(name, r.manualSamples!!, data)
                        }
                        else -> {}
                    }
                    val crc = expect["crc"]?.jsonObject
                    if (crc != null) {
                        assertEquals("$name crc", crc["ok"]!!.jsonPrimitive.booleanOrNull, r.crcOk)
                    }
                }
                else -> error("unhandled fixture kind $kind")
            }
        }
    }

    // ------------------------------------------------------------------
    // Swift 主测试中的额外断言
    // ------------------------------------------------------------------

    private fun caseBytes(fixtureName: String, prefix: String): ByteArray {
        val cases = fixture(fixtureName)["cases"]!!.jsonArray
        for (el in cases) {
            val c = el.jsonObject
            if (c["name"]!!.jsonPrimitive.content.startsWith(prefix)) {
                return hex(c["hex"]!!.jsonPrimitive.content)
            }
        }
        error("no case $prefix in $fixtureName")
    }

    @Test
    fun sleepSessionAssertions() {
        // v5：分钟数来自 type-16 summary
        val v5 = MiBandActivity.parseFile(caseBytes("synthetic.json", "sleep details v5 (SUMMARY)"))
        assertNull(v5.error)
        val sd5 = v5.sleepDetails!!
        assertEquals(78, sd5.sleepQuality)
        assertEquals(1, sd5.isAwake)
        assertEquals(1760469600L, sd5.bedTimeSec)
        assertEquals(1760478000L, sd5.wakeTimeSec)
        assertEquals(1760467800L, sd5.bedTime2Sec)
        assertEquals(2, sd5.skippedBytes)
        assertEquals(0, sd5.trailingBytes)
        assertEquals(2, sd5.packets[0].type)
        assertEquals(5, sd5.packets[0].flags)
        assertEquals(listOf(58, 55, 60), sd5.heartRate!!.values)
        assertEquals(1760469720L, sd5.heartRate!!.firstTimestampSec!! + 2 * 60)
        assertNull(sd5.snore)
        val session5 = sd5.toBand(v5.id!!)!!
        assertEquals(45, session5.deepMinutes)
        assertEquals(70, session5.lightMinutes)
        assertEquals(20, session5.remMinutes)
        assertEquals(5, session5.awakeMinutes)
        assertEquals(135, session5.totalMinutes)
        assertEquals(1760469600L, session5.bedTimeEpochSec)
        assertEquals(1760478000L, session5.wakeTimeEpochSec)
        assertEquals(
            listOf(SleepStage.LIGHT, SleepStage.DEEP, SleepStage.REM, SleepStage.AWAKE, SleepStage.LIGHT),
            sd5.stages.map { it.stage },
        )

        // v2：无 summary，分钟数来自 stage 时长
        val v2 = MiBandActivity.parseFile(caseBytes("synthetic.json", "sleep details v2 (DETAILS)"))
        assertNull(v2.error)
        val sd2 = v2.sleepDetails!!
        assertNull(sd2.sleepQuality)
        assertEquals(0, sd2.heartRate!!.count)
        assertNull(sd2.heartRate!!.firstTimestampSec)
        val session2 = sd2.toBand(v2.id!!)!!
        assertEquals(50, session2.deepMinutes)
        assertEquals(60, session2.lightMinutes)
        assertEquals(0, session2.remMinutes)
        assertEquals(0, session2.awakeMinutes)
        assertEquals(110, session2.totalMinutes)

        // v6：同一夜发送两次取最后一次
        val v6 = MiBandActivity.parseFile(caseBytes("synthetic.json", "sleep details v6 (Band 10 Pro shape)"))
        assertNull(v6.error)
        val sd6 = v6.sleepDetails!!
        assertEquals(11, sd6.stages.size)
        assertEquals(7, sd6.nightStages.size)
        assertEquals(
            listOf(
                SleepStage.LIGHT, SleepStage.DEEP, SleepStage.REM, SleepStage.LIGHT,
                SleepStage.AWAKE, SleepStage.DEEP, SleepStage.REM,
            ),
            sd6.nightStages.map { it.stage },
        )
        assertNull(sd6.blocksError)
        assertEquals(24, sd6.unknownV6!!.size)
        assertEquals(listOf(57f, 45f), sd6.snore!!.values)
        assertEquals(600, sd6.snore!!.unit)
        val session6 = sd6.toBand(v6.id!!)!!
        assertEquals(115, session6.lightMinutes)
        assertEquals(30, session6.deepMinutes)
        assertEquals(15, session6.remMinutes)
        assertEquals(20, session6.awakeMinutes)
        assertEquals(160, session6.totalMinutes)

        // v6 采样块错位：丢弃块但保留整夜
        val v6bad = MiBandActivity.parseFile(caseBytes("synthetic.json", "sleep details v6, snore bit set"))
        assertNull(v6bad.error)
        val sdb = v6bad.sleepDetails!!
        assertNull(sdb.heartRate)
        assertNull(sdb.spo2)
        assertNull(sdb.snore)
        assertNotNull(sdb.blocksError)
        assertEquals(115, sdb.toBand(v6bad.id!!)!!.lightMinutes)
        assertEquals(7, sdb.nightStages.size)
        assertTrue(sdb.skippedBytes > 0)
        assertTrue(v6bad.warnings.any { it.contains("sample blocks dropped") })
    }

    @Test
    fun sleepStagesAndDailySummaryExtraAssertions() {
        val stages = MiBandActivity.parseFile(caseBytes("synthetic.json", "sleep stages v2, five"))
        assertNull(stages.error)
        val st = stages.sleepStages!!
        assertEquals(420, st.totalMinutes)
        assertEquals(1760390000L, st.bedTimeSec)
        assertEquals(1760415200L, st.wakeTimeSec)
        assertEquals(90, st.deepMinutes)
        assertEquals(240, st.lightMinutes)
        assertEquals(70, st.remMinutes)
        assertEquals(20, st.awakeMinutes)
        assertEquals(5, st.stages.size)
        val session = st.toBand(stages.id!!)!!
        assertEquals(90, session.deepMinutes)
        assertEquals(240, session.lightMinutes)
        assertEquals(1760415200L, session.wakeTimeEpochSec)

        val noData = MiBandActivity.parseFile(caseBytes("synthetic.json", "sleep stages v2 with no data"))
        assertNull(noData.error)
        assertTrue(noData.sleepStages!!.noData)
        assertNull(noData.sleepStages!!.toBand(noData.id!!))

        val shortSummary = MiBandActivity.parseFile(caseBytes("synthetic.json", "daily summary v5 ending after slot 29"))
        assertNull(shortSummary.error)
        val ds = shortSummary.dailySummary!!
        assertEquals(12345, ds.steps)
        assertEquals(280, ds.vitalityCurrent)
        assertNull(ds.slots[30])
        assertNull(ds.slots[31])
        assertEquals(0, ds.trailingBytes)
        assertEquals(32, ds.slots.size)

        // v5 all bits set 的 Swift 断言
        val full = MiBandActivity.parseFile(hex(
            "00f1536504050100ffffffff39300000fa004b3cb4e8f4536537d0f8536550285a0a0101019808e0016063b8fc53655ca00054655f8200bc02020519281801031e07004100",
        ), hasCrc = false)
        assertNull(full.error)
        val fds = full.dailySummary!!
        assertEquals(12345, fds.steps)
        assertEquals(2200, fds.calories)
        assertEquals(60, fds.hrResting)
        assertEquals(80, fds.hrAvg)
        assertEquals(1700001000L, fds.hrMaxTs)
        assertEquals(1700004000L, fds.spo2MinTs)
        assertEquals(listOf(0, 8, 16), fds.standingHours)
        assertEquals(280, fds.vitalityCurrent)
        assertEquals(32, fds.slots.size)
        assertEquals(1700000000L, fds.timestampSec)
        assertEquals(4, fds.tz15Min)
        val band = fds.toBand()
        assertEquals(3, band.standingHours)
        assertEquals(2200, band.calories)
        assertEquals(95, band.spo2Avg)
        assertNull(band.distanceMeters)
    }

    @Test
    fun fileIdAndAssemblerAssertions() {
        // 7 字节文件 ID 字段与编码
        val id = MiBandActivity.parseFileId(hex("21f328650403a0"))!!
        assertEquals(1697182497L, id.timestampSec)
        assertEquals(4, id.tz15Min)
        assertEquals(3, id.version)
        assertEquals(1, id.type)
        assertEquals(8, id.subtype)
        assertEquals(0, id.detailType)
        assertEquals(ActivityFileKind.WORKOUT_DETAILS, MiBandActivity.kindOf(id))
        assertEquals("21f328650403a0", toHex(MiBandActivity.encodeFileId(id)))
        assertEquals("21f328650403a0", id.hex)

        val masked = MiBandActivity.parseFileId(hex("21f3286504008c"))!!
        assertEquals(1, masked.type)
        assertEquals(3, masked.subtype)
        assertEquals(0, masked.detailType)
        assertEquals("21f3286504008c", toHex(MiBandActivity.encodeFileId(masked)))

        assertNull(MiBandActivity.parseFileId(ByteArray(0)))
        assertNull(MiBandActivity.parseFileId(ByteArray(6)))
        assertNull(MiBandActivity.parseFileId(ByteArray(8)))
        val placeholder = MiBandActivity.parseFileId(hex("00000000000000"))!!
        assertTrue(MiBandActivity.isPlaceholder(placeholder))
        assertTrue(!MiBandActivity.isPlaceholder(MiBandActivity.parseFileId(hex("21f3286504008c"))!!))

        // 各种 kind
        fun kind(type: Int, subtype: Int, detail: Int) =
            MiBandActivity.kindOf(ActivityFileId(ByteArray(7), 1, 0, 1, type, subtype, detail))
        assertEquals(ActivityFileKind.DAILY_DETAILS, kind(0, 0, 0))
        assertEquals(ActivityFileKind.DAILY_SUMMARY, kind(0, 0, 1))
        assertEquals(ActivityFileKind.UNKNOWN, kind(0, 0, 2))
        assertEquals(ActivityFileKind.SLEEP_STAGES, kind(0, 3, 0))
        assertEquals(ActivityFileKind.UNKNOWN, kind(0, 3, 1))
        assertEquals(ActivityFileKind.MANUAL_SAMPLES, kind(0, 6, 0))
        assertEquals(ActivityFileKind.UNKNOWN, kind(0, 6, 1))
        for (d in 0..3) assertEquals(ActivityFileKind.SLEEP_DETAILS, kind(0, 8, d))
        assertEquals(ActivityFileKind.WORKOUT_DETAILS, kind(1, 8, 0))
        assertEquals(ActivityFileKind.WORKOUT_SUMMARY, kind(1, 8, 1))
        assertEquals(ActivityFileKind.WORKOUT_GPS, kind(1, 8, 2))
        assertEquals(ActivityFileKind.UNKNOWN, kind(1, 8, 3))
        assertEquals(ActivityFileKind.UNKNOWN, kind(0, 0x1F, 0))

        // 分片重组边界
        val manualId = hex("efb9856af4011800")
        val body = hex("efb9856a0261")
        val file = makeFile(manualId.copyOfRange(0, 7), 0, body)

        val shortChunk = concat(bytes(1, 0, 1, 0), file.copyOfRange(0, 11))
        assertTrue(MiBandActivity.Assembler().add(shortChunk) is MiBandActivity.AssemblyResult.Failed)

        val zeroTotal = MiBandActivity.Assembler().add(bytes(0, 0, 1, 0, 1, 2))
        assertTrue(zeroTotal is MiBandActivity.AssemblyResult.Failed)
        val tooShortPacket = MiBandActivity.Assembler().add(bytes(2, 0, 2))
        assertTrue(tooShortPacket is MiBandActivity.AssemblyResult.Failed)

        val limited = MiBandActivity.Assembler(maxFileSize = 15)
        val tooBig = limited.add(concat(bytes(1, 0, 1, 0), file))
        assertTrue(tooBig is MiBandActivity.AssemblyResult.Failed)
        assertTrue(!limited.isAssembling)

        // 装配错误后能恢复
        limited.reset()
        val small = makeFile(manualId.copyOfRange(0, 7), 0, ByteArray(0))
        assertEquals(12, small.size)
        val recovered = limited.add(concat(bytes(1, 0, 1, 0), small))
        assertTrue(recovered is MiBandActivity.AssemblyResult.Complete)

        // 顺序：先收到 2/3 再收到 1/3
        val asm = MiBandActivity.Assembler()
        assertTrue(asm.add(concat(bytes(3, 0, 2, 0), bytes(1, 2))) is MiBandActivity.AssemblyResult.Failed)
        assertTrue(asm.add(concat(bytes(3, 0, 1, 0), bytes(1, 2))) is MiBandActivity.AssemblyResult.NeedMore)
        assertEquals(1 to 3, asm.progress)
        asm.reset()
        assertTrue(asm.add(concat(bytes(3, 0, 2, 0), bytes(1, 2))) is MiBandActivity.AssemblyResult.Failed)

        // 损坏 CRC 的完整文件
        val badFile = file.copyOf()
        badFile[badFile.size - 1] = (badFile[badFile.size - 1].toInt() xor 1).toByte()
        val parsedBad = MiBandActivity.parseFile(badFile)
        assertNotNull(parsedBad.error)
        assertTrue(parsedBad.error!!.contains("crc"))
    }

    @Test
    fun manualSamplesTrailingAndEmptyFileAssertions() {
        val full = caseBytes("synthetic.json", "manual samples v2")
        assertNull(MiBandActivity.parseFile(full).error)
        val parsedFull = MiBandActivity.parseFile(full)
        val id7 = full.copyOfRange(0, 7)
        val body = full.copyOfRange(8, full.size - 4)
        assertEquals(4, parsedFull.manualSamples!!.samples.size)
        assertEquals(listOf(36.74, 36.73), parsedFull.manualSamples!!.samples.mapNotNull { it.celsius })
        assertEquals(ManualSampleKind.SPO2, parsedFull.manualSamples!!.samples[0].kind)
        assertEquals(1, parsedFull.manualSamples!!.zeroValueRecords)
        assertTrue(parsedFull.manualSamples!!.heartRates().isEmpty())

        // 末尾 3 字节残缺记录：保留前面的样本
        val partialFile = makeFile(id7, 0, concat(body, bytes(1, 2, 3)))
        val partial = MiBandActivity.parseFile(partialFile)
        assertNull(partial.error)
        assertEquals(4, partial.manualSamples!!.samples.size)
        assertEquals(3, partial.manualSamples!!.trailingBytes)
        assertNotNull(partial.manualSamples!!.stoppedReason)
        assertTrue(partial.warnings.isNotEmpty())

        // 未知类型 0x99 的 7 字节记录
        val unknownRec = concat(bytes(1, 0, 0, 0), bytes(0x99, 0x00, 0x00))
        val unknownFile = makeFile(id7, 0, concat(body, unknownRec))
        val unknown = MiBandActivity.parseFile(unknownFile)
        assertNull(unknown.error)
        assertEquals(4, unknown.manualSamples!!.samples.size)
        assertEquals(7, unknown.manualSamples!!.trailingBytes)
        assertTrue(unknown.manualSamples!!.stoppedReason!!.contains("0x99"))

        // 空 body 带 CRC -> empty；不带 CRC 的 8 字节不算 empty
        val emptyFile = makeFile(id7, 0, ByteArray(0))
        val empty = MiBandActivity.parseFile(emptyFile)
        assertNull(empty.error)
        assertTrue(empty.isEmpty)
        assertTrue(empty.crcOk == true)
        val noCrcEmpty = MiBandActivity.parseFile(makeFile(id7, 0, ByteArray(0), withCrc = false), hasCrc = false)
        assertTrue(!noCrcEmpty.isEmpty)
        assertNull(noCrcEmpty.error)

        // 把带 CRC 的文件按有 CRC 解析，若截断 CRC 必须失败
        val truncated = MiBandActivity.parseFile(full.copyOf(full.size - 4))
        assertNotNull(truncated.error)

        // 非零 pad 字节产生 warning 但可解析
        val padded = makeFile(id7, 7, body)
        val paddedParsed = MiBandActivity.parseFile(padded)
        assertNull(paddedParsed.error)
        assertTrue(paddedParsed.warnings.any { it.contains("pad") })
    }

    @Test
    fun dailyDetailsHeartRateFixture() {
        val v4 = MiBandActivity.parseFile(caseBytes("synthetic.json", "daily details v4"))
        assertNull(v4.error)
        assertEquals(
            listOf(1760389200L to 72, 1760389260L to 180),
            v4.dailyHeartRates(),
        )
        val v3 = MiBandActivity.parseFile(caseBytes("synthetic.json", "daily details v3"))
        assertNull(v3.error)
        assertEquals(listOf(1760475600L to 88), v3.dailyHeartRates())
        val v2 = MiBandActivity.parseFile(caseBytes("synthetic.json", "daily details v2"))
        assertNull(v2.error)
        assertEquals(listOf(1760389200L to 95), v2.dailyHeartRates())
    }

    @Test
    fun manualSamplesHeartRateV2() {
        // 类型 0x11（HR）映射到 manualHeartRates：epochSec -> bpm
        val id = MiBandActivity.encodeFileId(ActivityFileId(ByteArray(0), 1700000000L, 0, 2, 0, 6, 0))
        val body = concat(
            u32le(1700000000),
            bytes(0x11, 80),
            u32le(1700000060),
            bytes(0x11, 0), // 0 值被丢弃并计数
            u32le(1700000120),
            bytes(0x12, 96),
        )
        val file = makeFile(id, 0, body)
        val r = MiBandActivity.parseFile(file)
        assertNull(r.error)
        val ms = r.manualSamples!!
        assertEquals(1, ms.zeroValueRecords)
        assertEquals(listOf(1700000000L to 80), ms.heartRates())
        val bandSleep = r.toBandSleep()
        assertNull(bandSleep)
        assertNull(r.toBandDaily())
    }
}
