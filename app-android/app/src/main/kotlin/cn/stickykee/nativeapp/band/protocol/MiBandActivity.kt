// 协议逻辑参考自 https://github.com/cobanov/freeband (MIT License, Copyright (c) 2026 Mert Cobanov)，按其许可使用
package cn.stickykee.nativeapp.band.protocol

/**
 * 小米手环活动文件解析（7 字节文件 ID、分片重组 + CRC32、DailySummary、SleepStages、
 * SleepDetails、ManualSamples）。对应 freeband ActivityFiles.swift。
 * DailyDetails 每分钟明细、Workout、GPS 不在本层解析范围。
 */
object MiBandActivity {
    const val MINIMUM_FILE_LENGTH = 12
    const val DEFAULT_MAX_FILE_SIZE = 16 * 1024 * 1024

    const val TYPE_ACTIVITY = 0
    const val TYPE_SPORTS = 1

    const val SUBTYPE_DAILY = 0x00
    const val SUBTYPE_SLEEP_STAGES = 0x03
    const val SUBTYPE_MANUAL_SAMPLES = 0x06
    const val SUBTYPE_SLEEP = 0x08

    const val DETAIL_DETAILS = 0
    const val DETAIL_SUMMARY = 1
    const val DETAIL_GPS_TRACK = 2

    // ---- 文件 ID ----

    /** 解析 7 字节文件 ID；长度必须正好 7，否则返回 null。 */
    fun parseFileId(bytes: ByteArray): ActivityFileId? {
        if (bytes.size != 7) return null
        val ts = (bytes[0].toLong() and 0xFF) or
            ((bytes[1].toLong() and 0xFF) shl 8) or
            ((bytes[2].toLong() and 0xFF) shl 16) or
            ((bytes[3].toLong() and 0xFF) shl 24)
        val tz = bytes[4].toInt()
        val version = bytes[5].toInt() and 0xFF
        val flags = bytes[6].toInt() and 0xFF
        val type = (flags ushr 7) and 0x01
        val subtype = ((flags and 0x7F) ushr 2) and 0x1F
        val detail = flags and 0x03
        return ActivityFileId(bytes.copyOf(7), ts, tz, version, type, subtype, detail)
    }

    /** 取一段数据的头 7 字节作为文件 ID（用于文件内容开头的 id），不足 7 字节返回 null。 */
    fun parseFileIdPrefix(bytes: ByteArray): ActivityFileId? {
        if (bytes.size < 7) return null
        return parseFileId(bytes.copyOfRange(0, 7))
    }

    /** 编码 7 字节文件 ID（字段按位宽截断）。 */
    fun encodeFileId(id: ActivityFileId): ByteArray {
        val ts = id.timestampSec and 0xFFFFFFFFL
        val flags = ((id.type and 1) shl 7) or ((id.subtype and 0x1F) shl 2) or (id.detailType and 3)
        return byteArrayOf(
            (ts and 0xFF).toByte(),
            ((ts ushr 8) and 0xFF).toByte(),
            ((ts ushr 16) and 0xFF).toByte(),
            ((ts ushr 24) and 0xFF).toByte(),
            id.tz15Min.toByte(),
            id.version.toByte(),
            flags.toByte(),
        )
    }

    /** health.activityRequestFileIds 的 N×7 字节列表：长度非 7 的倍数返回空；丢弃全 0 占位符。 */
    fun parseFileIdList(bytes: ByteArray): List<ActivityFileId> {
        if (bytes.size % 7 != 0) return emptyList()
        val out = ArrayList<ActivityFileId>(bytes.size / 7)
        var i = 0
        while (i < bytes.size) {
            val id = parseFileId(bytes.copyOfRange(i, i + 7))
            if (id != null && !isPlaceholder(id)) out.add(id)
            i += 7
        }
        return out
    }

    fun isPlaceholder(id: ActivityFileId): Boolean = id.timestampSec == 0L && id.version == 0

    fun kindOf(id: ActivityFileId): ActivityFileKind {
        if (id.type == TYPE_SPORTS) {
            return when (id.detailType) {
                DETAIL_DETAILS -> ActivityFileKind.WORKOUT_DETAILS
                DETAIL_SUMMARY -> ActivityFileKind.WORKOUT_SUMMARY
                DETAIL_GPS_TRACK -> ActivityFileKind.WORKOUT_GPS
                else -> ActivityFileKind.UNKNOWN
            }
        }
        return when {
            id.subtype == SUBTYPE_DAILY && id.detailType == DETAIL_DETAILS -> ActivityFileKind.DAILY_DETAILS
            id.subtype == SUBTYPE_DAILY && id.detailType == DETAIL_SUMMARY -> ActivityFileKind.DAILY_SUMMARY
            id.subtype == SUBTYPE_SLEEP_STAGES && id.detailType == DETAIL_DETAILS -> ActivityFileKind.SLEEP_STAGES
            id.subtype == SUBTYPE_MANUAL_SAMPLES && id.detailType == DETAIL_DETAILS -> ActivityFileKind.MANUAL_SAMPLES
            id.subtype == SUBTYPE_SLEEP -> ActivityFileKind.SLEEP_DETAILS
            else -> ActivityFileKind.UNKNOWN
        }
    }

    private fun fetchRank(id: ActivityFileId): Int = when (id.detailType) {
        DETAIL_SUMMARY -> 0
        DETAIL_DETAILS -> 1
        DETAIL_GPS_TRACK -> 2
        else -> 3
    }

    /** 拉取顺序：ts、tz、type、subtype、detail fetch rank、version。 */
    val fetchOrderComparator: Comparator<ActivityFileId> = Comparator { a, b ->
        var c = a.timestampSec.compareTo(b.timestampSec)
        if (c == 0) c = a.tz15Min.compareTo(b.tz15Min)
        if (c == 0) c = a.type.compareTo(b.type)
        if (c == 0) c = a.subtype.compareTo(b.subtype)
        if (c == 0) c = fetchRank(a).compareTo(fetchRank(b))
        if (c == 0) c = a.version.compareTo(b.version)
        c
    }

    // ---- 分片重组 ----

    sealed class AssemblyResult {
        object NeedMore : AssemblyResult()
        class Complete(val file: ByteArray) : AssemblyResult()
        class Failed(val reason: String) : AssemblyResult()
    }

    /**
     * 把解密后的 channel-5 包拼成完整文件：
     * total u16 LE | num u16 LE（1 起）| 分片；num == total 结束并校验尾部 CRC32 LE。
     */
    class Assembler(val maxFileSize: Int = DEFAULT_MAX_FILE_SIZE) {
        private var buffer = java.io.ByteArrayOutputStream()
        private var total = 0
        private var nextNum = 1

        val isAssembling: Boolean get() = total != 0

        /** 已收/总计分片数；不在重组中为 null。 */
        val progress: Pair<Int, Int>? get() = if (total != 0) (nextNum - 1) to total else null

        fun reset() {
            buffer = java.io.ByteArrayOutputStream()
            total = 0
            nextNum = 1
        }

        fun add(packet: ByteArray): AssemblyResult {
            if (packet.size < 4) {
                reset()
                return AssemblyResult.Failed("chunk of ${packet.size} bytes has no header")
            }
            val chunkTotal = (packet[0].toInt() and 0xFF) or ((packet[1].toInt() and 0xFF) shl 8)
            val num = (packet[2].toInt() and 0xFF) or ((packet[3].toInt() and 0xFF) shl 8)
            if (num == 1) {
                reset()
                if (chunkTotal < 1) return AssemblyResult.Failed("first chunk announces a total of 0")
                total = chunkTotal
            } else if (!isAssembling) {
                return AssemblyResult.Failed("chunk $num/$chunkTotal out of sequence, expected 1")
            } else if (chunkTotal != total) {
                val expectedTotal = total
                reset()
                return AssemblyResult.Failed("chunk $num/$chunkTotal changes the total from $expectedTotal")
            } else if (num != nextNum) {
                val expected = nextNum
                reset()
                return AssemblyResult.Failed("chunk $num/$chunkTotal out of sequence, expected $expected")
            }
            val sliceLen = packet.size - 4
            if (sliceLen > maxFileSize - buffer.size()) {
                reset()
                return AssemblyResult.Failed("file grew past $maxFileSize bytes")
            }
            buffer.write(packet, 4, sliceLen)
            nextNum = num + 1
            if (num < total) return AssemblyResult.NeedMore

            val file = buffer.toByteArray()
            reset()
            if (file.size < MINIMUM_FILE_LENGTH) {
                return AssemblyResult.Failed("file of ${file.size} bytes is shorter than the $MINIMUM_FILE_LENGTH-byte minimum")
            }
            val trailer = crcTrailer(file)
                ?: return AssemblyResult.Failed("file of ${file.size} bytes has no crc trailer")
            if (trailer.first != trailer.second) {
                return AssemblyResult.Failed(
                    "crc stored ${trailer.first.toString(16)} computed ${trailer.second.toString(16)}",
                )
            }
            return AssemblyResult.Complete(file)
        }
    }

    private fun crcTrailer(bytes: ByteArray): Pair<Long, Long>? {
        if (bytes.size < 4) return null
        val n = bytes.size - 4
        val stored = (bytes[n].toLong() and 0xFF) or
            ((bytes[n + 1].toLong() and 0xFF) shl 8) or
            ((bytes[n + 2].toLong() and 0xFF) shl 16) or
            ((bytes[n + 3].toLong() and 0xFF) shl 24)
        val computed = MiBandCrypto.crc32(bytes.copyOfRange(0, n))
        return stored to computed
    }

    // ---- 整文件解析 ----

    /**
     * 解析完整文件：id(7) | pad(1) | body | CRC32 LE(4)。
     * 返回结果里 error != null 表示损坏/不支持；空文件（有 CRC 且 body 为空）error == null。
     */
    fun parseFile(file: ByteArray, hasCrc: Boolean = true): ParsedActivityFile {
        val id = if (file.size >= 7) parseFileIdPrefix(file) else null
        val pad = if (file.size >= 8) file[7].toInt() and 0xFF else null
        val minimum = if (hasCrc) MINIMUM_FILE_LENGTH else 8
        if (file.size < minimum || id == null || pad == null) {
            return ParsedActivityFile(
                id = id,
                pad = pad,
                crcOk = null,
                payloadLength = 0,
                error = "file of ${file.size} bytes is shorter than the $minimum-byte minimum",
            )
        }
        var end = file.size
        var crcOk: Boolean? = null
        if (hasCrc) {
            val trailer = crcTrailer(file)
                ?: return ParsedActivityFile(id, pad, false, 0, error = "file has no crc trailer")
            crcOk = trailer.first == trailer.second
            if (!crcOk) {
                return ParsedActivityFile(
                    id = id,
                    pad = pad,
                    crcOk = false,
                    payloadLength = 0,
                    error = "crc stored ${trailer.first.toString(16)} computed ${trailer.second.toString(16)}",
                )
            }
            end -= 4
        }
        val body = file.copyOfRange(8, end)
        val warnings = ArrayList<String>()
        if (pad != 0) warnings.add("pad byte 0x%02x is not 0".format(pad))

        val kind = kindOf(id)
        if (body.isEmpty() && crcOk == true) {
            return ParsedActivityFile(id, pad, crcOk, 0, warnings = warnings)
        }
        if (kind.supportedVersions.isEmpty()) {
            return ParsedActivityFile(
                id = id,
                pad = pad,
                crcOk = crcOk,
                payloadLength = body.size,
                warnings = warnings,
                error = "${kind.name.lowercase()} files are not parsed",
            )
        }
        if (id.version !in kind.supportedVersions) {
            return ParsedActivityFile(
                id = id,
                pad = pad,
                crcOk = crcOk,
                payloadLength = body.size,
                warnings = warnings,
                error = "${kind.name.lowercase()} version ${id.version} is not supported",
            )
        }
        return try {
            when (kind) {
                ActivityFileKind.DAILY_SUMMARY -> ParsedActivityFile(
                    id, pad, crcOk, body.size,
                    dailySummary = parseDailySummaryOrThrow(body, id),
                    warnings = warnings,
                )
                ActivityFileKind.SLEEP_STAGES -> ParsedActivityFile(
                    id, pad, crcOk, body.size,
                    sleepStages = parseSleepStagesOrThrow(body, id),
                    warnings = warnings,
                )
                ActivityFileKind.SLEEP_DETAILS -> {
                    val w = ArrayList(warnings)
                    ParsedActivityFile(
                        id, pad, crcOk, body.size,
                        sleepDetails = parseSleepDetailsOrThrow(body, id, w),
                        warnings = w,
                    )
                }
                ActivityFileKind.MANUAL_SAMPLES -> {
                    val w = ArrayList(warnings)
                    ParsedActivityFile(
                        id, pad, crcOk, body.size,
                        manualSamples = parseManualSamplesOrThrow(body, id, pad, w),
                        warnings = w,
                    )
                }
                ActivityFileKind.DAILY_DETAILS -> ParsedActivityFile(
                    id, pad, crcOk, body.size,
                    dailyDetails = parseDailyDetailsOrThrow(body, id),
                    warnings = warnings,
                )
                else -> ParsedActivityFile(
                    id, pad, crcOk, body.size,
                    warnings = warnings,
                    error = "${kind.name.lowercase()} files are not parsed",
                )
            }
        } catch (e: ActivityParseFailure) {
            ParsedActivityFile(id, pad, crcOk, body.size, warnings = warnings, error = e.message)
        }
    }

    // ---- 安全包装的独立解析器（失败返回 null） ----

    fun parseDailySummary(body: ByteArray, id: ActivityFileId): DailySummaryParsed? =
        try {
            parseDailySummaryOrThrow(body, id)
        } catch (_: ActivityParseFailure) {
            null
        }

    fun parseSleepStages(body: ByteArray, id: ActivityFileId): SleepStagesParsed? =
        try {
            parseSleepStagesOrThrow(body, id)
        } catch (_: ActivityParseFailure) {
            null
        }

    fun parseSleepDetails(body: ByteArray, id: ActivityFileId): SleepDetailsParsed? =
        try {
            parseSleepDetailsOrThrow(body, id, ArrayList())
        } catch (_: ActivityParseFailure) {
            null
        }

    fun parseManualSamples(body: ByteArray, id: ActivityFileId, pad: Int = 0): ManualSamplesParsed? =
        try {
            parseManualSamplesOrThrow(body, id, pad, ArrayList())
        } catch (_: ActivityParseFailure) {
            null
        }

    // ---- Daily summary ----

    private val DAILY_SUMMARY_SLOT_SIZES = intArrayOf(
        4, 2, 1, 1, 1, 4, 1, 4, 1, 1, 1, 1, 3, 2, 2, 1, 1, 4, 1, 4, 1,
        2, 2, 1, 1, 1, 1, 2, 1, 1, 2, 2,
    )

    private fun parseDailySummaryOrThrow(body: ByteArray, id: ActivityFileId): DailySummaryParsed {
        val bitmapBytes: Int
        val slotCount: Int
        when (id.version) {
            3, 4 -> {
                bitmapBytes = 3
                slotCount = 21
            }
            5 -> {
                bitmapBytes = 4
                slotCount = 32
            }
            else -> throw ActivityParseFailure("daily summary version ${id.version} unsupported")
        }
        val r = ByteReader(body)
        val bitmap = r.take(bitmapBytes)
        val slots = ArrayList<Long?>(32)
        repeat(32) { slots.add(null) }
        for (i in 0 until minOf(slotCount, DAILY_SUMMARY_SLOT_SIZES.size)) {
            if (i >= 21 && r.remaining == 0) break
            val value = r.uintLE(DAILY_SUMMARY_SLOT_SIZES[i])
            slots[i] = if (bitValid(bitmap, i)) value else null
        }
        return DailySummaryParsed(
            version = id.version,
            timestampSec = id.timestampSec,
            tz15Min = id.tz15Min,
            bitmap = bitmap,
            slots = slots,
            trailingBytes = r.remaining,
        )
    }

    // ---- Sleep stages ----

    private fun parseSleepStagesOrThrow(body: ByteArray, id: ActivityFileId): SleepStagesParsed {
        if (id.version != 2) throw ActivityParseFailure("sleep stages version ${id.version} unsupported")
        val r = ByteReader(body)
        val unknown1 = r.take(7)
        val total = r.i16()
        val bed = r.u32()
        val wake = r.u32()
        val unknown2 = r.take(3)
        val deep = r.i16()
        val light = r.i16()
        val rem = r.i16()
        val awake = r.i16()
        val unknown3 = r.u8()
        val stages = ArrayList<SleepStageSample>()
        while (r.remaining >= 5) {
            val ts = r.u32()
            val code = r.u8()
            stages.add(SleepStageSample(ts, SleepStage.fromStoredCode(code), code, null))
        }
        return SleepStagesParsed(
            version = id.version,
            unknown1 = unknown1,
            totalMinutes = total,
            bedTimeSec = bed,
            wakeTimeSec = wake,
            unknown2 = unknown2,
            deepMinutes = deep,
            lightMinutes = light,
            remMinutes = rem,
            awakeMinutes = awake,
            unknown3 = unknown3,
            noData = bed == 0L || wake == 0L || total == 0,
            stages = stages,
            trailingBytes = r.remaining,
        )
    }

    // ---- Daily details ----

    private fun parseDailyDetailsOrThrow(body: ByteArray, id: ActivityFileId): List<DailyDetailSample> {
        val headerLen = when (id.version) {
            1, 2 -> 4
            3 -> 5
            4 -> 6
            else -> throw ActivityParseFailure("daily details version ${id.version} unsupported")
        }
        if (body.size < headerLen) return emptyList()
        val header = body.copyOfRange(0, headerLen)
        val reader = ByteReader(body, headerLen, body.size)
        val out = ArrayList<DailyDetailSample>()

        fun groupPresent(group: Int): Boolean {
            val byte = header[group / 2].toInt() and 0xFF
            val nibble = if (group % 2 == 0) byte ushr 4 else byte and 0x0F
            return (nibble and 0x8) != 0
        }

        while (reader.remaining > 0) {
            val recordIndex = out.size
            try {
                fun readGroup(group: Int): Long? {
                    if (!groupPresent(group)) return null
                    val width = if (group in setOf(0, 3, 6, 9, 10)) 2 else 1
                    return reader.uintLE(width)
                }

                val g0 = readGroup(0)
                val extraFlag = ((g0 ?: 0L) ushr 14) and 1L == 1L
                readGroup(1)
                readGroup(2)
                readGroup(3)
                val g4 = readGroup(4)
                readGroup(5)
                readGroup(6)

                if (id.version <= 2) {
                    if (extraFlag) reader.take(1)
                } else {
                    readGroup(7)
                    readGroup(8)
                    if (extraFlag) reader.take(1)
                    if (id.version == 4) {
                        readGroup(9)
                        readGroup(10)
                    }
                }

                val heartRate = g4?.toInt()?.takeIf { it in 1..250 }
                out.add(DailyDetailSample(id.timestampSec + 60L * recordIndex.toLong(), heartRate))
            } catch (_: ActivityParseFailure) {
                break
            }
        }
        return out
    }

    // ---- Sleep details ----

    private val SLEEP_DETAILS_BITMAP_LENGTHS = mapOf(1 to 1, 2 to 1, 3 to 1, 4 to 1, 5 to 2, 6 to 3)
    private const val SLEEP_V6_EXTRA_LENGTH = 24
    private const val PACKET_HEADER_LENGTH = 17
    private val PAYLOADLESS_PACKET_TYPES = setOf(2, 3, 9, 12, 13, 14, 15, 18, 19)
    private const val BREATH_RECORD_LENGTH = 4
    private const val BREATH_WINDOW_SECONDS = 600L

    private fun parseSleepDetailsOrThrow(
        body: ByteArray,
        id: ActivityFileId,
        warnings: MutableList<String>,
    ): SleepDetailsParsed {
        val v = id.version
        val bitmapLength = SLEEP_DETAILS_BITMAP_LENGTHS[v]
            ?: throw ActivityParseFailure("sleep details version $v unsupported")
        val r = ByteReader(body)
        val bitmap = r.take(bitmapLength)
        val isAwake = r.u8()
        val bed = r.u32()
        val wake = r.u32()
        var idx = 3
        var quality: Int? = null
        if (v >= 4) {
            if (bitValid(bitmap, idx)) quality = r.u8()
            idx += 1
        }
        var unknownV5: ByteArray? = null
        var bed2: Long? = null
        var wake2: Long? = null
        if (v >= 5) {
            unknownV5 = r.take(9)
            bed2 = r.u32()
            wake2 = r.u32()
            idx += 5
        }
        var unknownV6: ByteArray? = null
        if (v >= 6) unknownV6 = r.take(SLEEP_V6_EXTRA_LENGTH)

        val blocksStart = r.position
        var hr: SleepSampleBlock<Int>? = null
        var spo2: SleepSampleBlock<Int>? = null
        var snore: SleepSampleBlock<Float>? = null
        var blocksError: String? = null
        try {
            if (bitValid(bitmap, idx)) hr = readSampleBlock(v, bed, r) { it.u8() }
            idx += 1
            if (bitValid(bitmap, idx)) spo2 = readSampleBlock(v, bed, r) { it.u8() }
            idx += 1
            if (v >= 3) {
                if (bitValid(bitmap, idx)) {
                    snore = if (v >= 6) {
                        readSampleBlock(v, bed, r) { it.u16().toFloat() }
                    } else {
                        readSampleBlock(v, bed, r) { it.f32() }
                    }
                }
                idx += 1
            }
            if (v >= 6 && r.remaining > 0) {
                val at = findMagic(body, r.position, r.end)
                if (at == null || at != r.position) {
                    throw ActivityParseFailure("sample blocks end at offset ${r.position}, not at a packet")
                }
            }
        } catch (e: ActivityParseFailure) {
            if (v >= 6) {
                blocksError = e.message
                warnings.add("sleep details v6: sample blocks dropped: ${e.message}")
                hr = null
                spo2 = null
                snore = null
                r.position = blocksStart
            } else {
                throw e
            }
        }

        val stream = scanPackets(body, r.position, r.end, warnings)
        val nightStages = stream.lastStagesByTs.keys.sorted().flatMap { stream.lastStagesByTs[it] ?: emptyList() }
        return SleepDetailsParsed(
            version = v,
            bitmap = bitmap,
            isAwake = isAwake,
            bedTimeSec = bed,
            wakeTimeSec = wake,
            sleepQuality = quality,
            unknownV5 = unknownV5,
            bedTime2Sec = bed2,
            wakeTime2Sec = wake2,
            unknownV6 = unknownV6,
            heartRate = hr,
            spo2 = spo2,
            snore = snore,
            blocksError = blocksError,
            packets = stream.packets,
            stages = stream.stages,
            nightStages = nightStages,
            summaries = stream.summaries,
            rrIntervals = stream.rr,
            respiratoryRate = stream.breaths,
            sleepSpans = sleepSpans(stream.packets),
            skippedBytes = stream.skipped,
            trailingBytes = stream.trailing,
            streamError = stream.error,
        )
    }

    private class StreamData {
        val packets = ArrayList<SleepPacketData>()
        val stages = ArrayList<SleepStageSample>()
        val lastStagesByTs = LinkedHashMap<Long, List<SleepStageSample>>()
        val summaries = ArrayList<SleepSummaryPacketData>()
        val rr = ArrayList<SleepRRPacketData>()
        val breaths = ArrayList<SleepBreathSampleData>()
        var skipped = 0
        var trailing = 0
        var error: String? = null
    }

    private fun scanPackets(d: ByteArray, start: Int, end: Int, warnings: MutableList<String>): StreamData {
        val s = StreamData()
        var pos = start
        try {
            while (end - pos >= PACKET_HEADER_LENGTH) {
                val at = findMagic(d, pos, end) ?: break
                s.skipped += at - pos
                val h = ByteReader(d, at + 4, end)
                val headerLength = h.u8()
                val ts = h.i64()
                val parity = h.u8()
                val type = h.u8()
                val lengthField = h.u16BE()
                pos = h.position
                if (type in PAYLOADLESS_PACKET_TYPES) {
                    s.packets.add(SleepPacketData(type, ts, parity, headerLength, lengthField, null, null))
                    continue
                }
                val length = lengthField
                if (length > end - pos) {
                    s.packets.add(SleepPacketData(type, ts, parity, headerLength, null, null, null))
                    s.error = "packet type $type wants $length bytes, ${end - pos} left"
                    pos = end
                    break
                }
                val payloadStart = pos
                val p = ByteReader(d, pos, pos + length)
                pos += length
                val payload = d.copyOfRange(payloadStart, payloadStart + length)
                s.packets.add(SleepPacketData(type, ts, parity, headerLength, null, length, payload))
                when (type) {
                    17 -> {
                        var t = ts
                        val run = ArrayList<SleepStageSample>()
                        while (p.remaining >= 2) {
                            val word = p.u16BE()
                            val code = (word ushr 12) and 0x0F
                            val minutes = word and 0x0FFF
                            run.add(SleepStageSample(t, SleepStage.fromDetailsCode(code), code, minutes))
                            t += minutes.toLong() * 60L
                        }
                        s.stages.addAll(run)
                        s.lastStagesByTs[ts] = run
                    }
                    16 -> if (length >= 13) {
                        val b0 = p.u8()
                        s.summaries.add(
                            SleepSummaryPacketData(
                                timestampSec = ts,
                                sleepIndex = (b0 ushr 4) and 0x0F,
                                wakeCount = b0 and 0x0F,
                                sleepMinutes = p.u16BE(),
                                awakeMinutes = p.u16BE(),
                                lightMinutes = p.u16BE(),
                                remMinutes = p.u16BE(),
                                deepMinutes = p.u16BE(),
                                flags = p.u8(),
                                unknownMinutes = p.u8(),
                            ),
                        )
                    }
                    1 -> {
                        s.rr.add(SleepRRPacketData(ts, payload.map { (it.toInt() and 0xFF) * 10 }))
                    }
                    10 -> {
                        val count = length / BREATH_RECORD_LENGTH
                        val windowStart = packetSeconds(ts) - BREATH_WINDOW_SECONDS
                        for (i in 0 until count) {
                            val rate = payload[i * BREATH_RECORD_LENGTH + 1].toInt() and 0xFF
                            if (rate !in 1..40) continue
                            val offset = (i + 1).toLong() * BREATH_WINDOW_SECONDS / (count + 1)
                            s.breaths.add(SleepBreathSampleData(windowStart + offset, rate))
                        }
                    }
                }
            }
        } catch (e: ActivityParseFailure) {
            s.error = e.message
        }
        s.trailing = maxOf(end - pos, 0)
        if (s.error != null) warnings.add("sleep details: ${s.error}")
        return s
    }

    private fun findMagic(d: ByteArray, from: Int, end: Int): Int? {
        val last = end - PACKET_HEADER_LENGTH
        if (from < 0 || from > last || end > d.size) return null
        var i = from
        while (i <= last) {
            if ((d[i].toInt() and 0xFF) == 0xFB &&
                (d[i + 1].toInt() and 0xFF) == 0xFA &&
                (d[i + 2].toInt() and 0xFF) == 0xFC &&
                (d[i + 3].toInt() and 0xFF) == 0xFF
            ) {
                return i
            }
            i++
        }
        return null
    }

    private fun <T> readSampleBlock(
        version: Int,
        bedTime: Long,
        r: ByteReader,
        read: (ByteReader) -> T,
    ): SleepSampleBlock<T> {
        val unit = r.i16()
        val count = r.i16()
        if (count < 0) throw ActivityParseFailure("sleep sample block count $count")
        if (count == 0) return SleepSampleBlock(unit, 0, null, emptyList())
        val first = if (version >= 2) r.u32() else bedTime
        val values = ArrayList<T>(minOf(count, r.remaining))
        repeat(count) { values.add(read(r)) }
        return SleepSampleBlock(unit, count, first, values)
    }

    fun packetSeconds(raw: Long): Long {
        val m = if (raw < 0) -raw else raw
        return when {
            m >= 100_000_000_000_000_000L -> raw / 1_000_000_000L
            m >= 100_000_000_000_000L -> raw / 1_000_000L
            m >= 100_000_000_000L -> raw / 1_000L
            else -> raw
        }
    }

    /** type 2 入睡 / type 3 醒来事件按时间配对；重复入睡保留第一次，无主的醒来丢弃。 */
    fun sleepSpans(packets: List<SleepPacketData>): List<Pair<Long, Long>> {
        data class Ev(val seconds: Long, val type: Int)
        val events = packets.filter { it.type == 2 || it.type == 3 }
            .map { Ev(packetSeconds(it.tsRaw), it.type) }
            .sortedWith(compareBy<Ev> { it.seconds }.thenBy { it.type })
        val spans = ArrayList<Pair<Long, Long>>()
        var start: Long? = null
        for (ev in events) {
            if (ev.type == 2) {
                if (start == null) start = ev.seconds
            } else {
                val open = start
                if (open != null) {
                    if (ev.seconds > open) spans.add(open to ev.seconds)
                    start = null
                }
            }
        }
        return spans
    }

    // ---- Manual samples ----

    private fun parseManualSamplesOrThrow(
        body: ByteArray,
        id: ActivityFileId,
        pad: Int,
        warnings: MutableList<String>,
    ): ManualSamplesParsed {
        val r = ByteReader(body)
        return when (id.version) {
            1 -> {
                if (pad != 0) throw ActivityParseFailure("manual samples v1 pad byte 0x%02x".format(pad))
                val header = r.u8()
                if (header != 0xFF) throw ActivityParseFailure("manual samples v1 header byte is not 0xff")
                if (r.remaining == 0 || r.remaining % 6 != 0) {
                    throw ActivityParseFailure("manual samples v1 payload of ${r.remaining} bytes")
                }
                val samples = ArrayList<ManualSampleData>()
                while (r.remaining > 0) {
                    val ts = r.u32()
                    val code = r.u8()
                    val value = r.u8()
                    val type = when (code) {
                        0x02 -> 0x12
                        0x03 -> 0x13
                        else -> throw ActivityParseFailure("manual samples v1 type 0x%02x".format(code))
                    }
                    if (value !in 1..100) {
                        throw ActivityParseFailure("manual samples v1 value $value")
                    }
                    val kind = if (type == 0x12) ManualSampleKind.SPO2 else ManualSampleKind.STRESS
                    samples.add(ManualSampleData(ts, type, kind, value.toLong()))
                }
                ManualSamplesParsed(1, samples, 0, null, 0)
            }
            2 -> {
                val samples = ArrayList<ManualSampleData>()
                var zero = 0
                var stopped: String? = null
                var trailing = 0
                while (r.remaining > 0) {
                    val at = r.position
                    try {
                        val ts = r.u32()
                        val type = r.u8()
                        val kind = manualKind(type)
                        if (kind == null) {
                            stopped = "unknown sample type 0x%02x at payload offset $at".format(type)
                            trailing = r.end - at
                            break
                        }
                        val value = if (kind == ManualSampleKind.TEMPERATURE) r.u32() else r.u8().toLong()
                        if (value == 0L) {
                            zero++
                            continue
                        }
                        samples.add(ManualSampleData(ts, type, kind, value))
                    } catch (e: ActivityParseFailure) {
                        stopped = "partial record of ${r.end - at} byte(s) at payload offset $at"
                        trailing = r.end - at
                        break
                    }
                }
                if (stopped != null) warnings.add("manual samples: $stopped")
                ManualSamplesParsed(2, samples, zero, stopped, trailing)
            }
            else -> throw ActivityParseFailure("manual samples version ${id.version} unsupported")
        }
    }

    private fun manualKind(type: Int): ManualSampleKind? = when (type) {
        0x11 -> ManualSampleKind.HEART_RATE
        0x12 -> ManualSampleKind.SPO2
        0x13 -> ManualSampleKind.STRESS
        0x44 -> ManualSampleKind.TEMPERATURE
        else -> null
    }

    // ---- 小工具 ----

    private fun bitValid(bitmap: ByteArray, index: Int): Boolean {
        if (index < 0 || index / 8 >= bitmap.size) return false
        return (bitmap[index / 8].toInt() and (0x80 ushr (index % 8))) != 0
    }

}

enum class ActivityFileKind {
    DAILY_DETAILS,
    DAILY_SUMMARY,
    SLEEP_DETAILS,
    SLEEP_STAGES,
    MANUAL_SAMPLES,
    WORKOUT_SUMMARY,
    WORKOUT_DETAILS,
    WORKOUT_GPS,
    UNKNOWN;

    val supportedVersions: Set<Int>
        get() = when (this) {
            DAILY_DETAILS -> setOf(1, 2, 3, 4)
            DAILY_SUMMARY -> setOf(3, 4, 5)
            SLEEP_DETAILS -> setOf(1, 2, 3, 4, 5, 6)
            SLEEP_STAGES -> setOf(2)
            MANUAL_SAMPLES -> setOf(1, 2)
            else -> emptySet()
        }
}

/** DailySummary 解析结果（完整字段，对应 Swift DailySummary）。 */
class DailySummaryParsed(
    val version: Int,
    val timestampSec: Long,
    val tz15Min: Int,
    val bitmap: ByteArray,
    val slots: List<Long?>,
    val trailingBytes: Int,
) {
    fun slotRaw(index: Int): Long? = slots.getOrNull(index)
    fun slot(index: Int): Int? = slots.getOrNull(index)?.toInt()

    val steps: Int? get() = slot(0)
    val activeCalories: Int? get() = slot(1)
    val hrResting: Int? get() = slot(3)
    val hrMax: Int? get() = slot(4)
    val hrMaxTs: Long? get() = slotRaw(5)
    val hrMin: Int? get() = slot(6)
    val hrMinTs: Long? get() = slotRaw(7)
    val hrAvg: Int? get() = slot(8)
    val stressAvg: Int? get() = slot(9)
    val stressMax: Int? get() = slot(10)
    val stressMin: Int? get() = slot(11)
    val standing: Int? get() = slot(12)
    val standingHours: List<Int>?
        get() = standing?.let { mask -> (0 until 24).filter { ((mask ushr it) and 1) == 1 } }
    val calories: Int? get() = slot(13)
    val recoveryHours: Int? get() = slot(14)
    val spo2Max: Int? get() = slot(16)
    val spo2MaxTs: Long? get() = slotRaw(17)
    val spo2Min: Int? get() = slot(18)
    val spo2MinTs: Long? get() = slotRaw(19)
    val spo2Avg: Int? get() = slot(20)
    val trainingLoadDay: Int? get() = slot(21)
    val trainingLoadWeek: Int? get() = slot(22)
    val trainingLoadLevel: Int? get() = slot(23)
    val vitalityIncreaseLight: Int? get() = slot(24)
    val vitalityIncreaseModerate: Int? get() = slot(25)
    val vitalityIncreaseHigh: Int? get() = slot(26)
    val vitalityCurrent: Int? get() = slot(27)

    fun toBand(): BandDailySummary {
        val standingCount = standingHours?.size
        return BandDailySummary(
            dateEpochSec = timestampSec,
            steps = steps,
            calories = calories,
            distanceMeters = null,
            hrResting = hrResting,
            hrMax = hrMax,
            hrMin = hrMin,
            hrAvg = hrAvg,
            spo2Avg = spo2Avg,
            spo2Min = spo2Min,
            spo2Max = spo2Max,
            standingHours = standingCount,
            stressAvg = stressAvg,
        )
    }
}

enum class SleepStage {
    AWAKE, LIGHT, DEEP, REM, NOT_SLEEP, UNKNOWN;

    companion object {
        /** SleepDetails type-17 packet 编码。 */
        fun fromDetailsCode(code: Int): SleepStage = when (code) {
            0 -> AWAKE
            1 -> LIGHT
            2 -> DEEP
            3 -> REM
            4 -> NOT_SLEEP
            else -> UNKNOWN
        }

        /** SleepStages 文件 phase byte 编码。 */
        fun fromStoredCode(code: Int): SleepStage = when (code) {
            2 -> DEEP
            3 -> LIGHT
            4 -> REM
            5 -> AWAKE
            else -> UNKNOWN
        }
    }
}

class SleepStageSample(
    val timestampSec: Long,
    val stage: SleepStage,
    val raw: Int,
    val durationMinutes: Int?,
)

/** SleepDetails 采样块：unit i16 | count i16 | firstTs u32 (v2+) | count values。 */
class SleepSampleBlock<T>(
    val unit: Int,
    val count: Int,
    val firstTimestampSec: Long?,
    val values: List<T>,
)

class SleepPacketData(
    val type: Int,
    val tsRaw: Long,
    val parity: Int,
    val headerLength: Int,
    val flags: Int?,
    val length: Int?,
    val payload: ByteArray?,
)

class SleepSummaryPacketData(
    val timestampSec: Long,
    val sleepIndex: Int,
    val wakeCount: Int,
    val sleepMinutes: Int,
    val awakeMinutes: Int,
    val lightMinutes: Int,
    val remMinutes: Int,
    val deepMinutes: Int,
    val flags: Int,
    val unknownMinutes: Int,
)

class SleepRRPacketData(val tsRaw: Long, val intervalsMs: List<Int>)

class SleepBreathSampleData(val timestampSec: Long, val breathsPerMinute: Int)

/** SleepDetails 解析结果（对应 Swift SleepDetails）。 */
class SleepDetailsParsed(
    val version: Int,
    val bitmap: ByteArray,
    val isAwake: Int,
    val bedTimeSec: Long,
    val wakeTimeSec: Long,
    val sleepQuality: Int?,
    val unknownV5: ByteArray?,
    val bedTime2Sec: Long?,
    val wakeTime2Sec: Long?,
    val unknownV6: ByteArray?,
    val heartRate: SleepSampleBlock<Int>?,
    val spo2: SleepSampleBlock<Int>?,
    val snore: SleepSampleBlock<Float>?,
    val blocksError: String?,
    val packets: List<SleepPacketData>,
    val stages: List<SleepStageSample>,
    val nightStages: List<SleepStageSample>,
    val summaries: List<SleepSummaryPacketData>,
    val rrIntervals: List<SleepRRPacketData>,
    val respiratoryRate: List<SleepBreathSampleData>,
    val sleepSpans: List<Pair<Long, Long>>,
    val skippedBytes: Int,
    val trailingBytes: Int,
    val streamError: String?,
) {
    val sessionFromSpans: Boolean
        get() = summaries.isEmpty() && nightStages.isEmpty() && sleepSpans.isNotEmpty()

    /** 按参考实现 SleepDetails.session 计算 BandSleepSummary；无有效会话返回 null。 */
    fun toBand(id: ActivityFileId): BandSleepSummary? {
        if (sessionFromSpans) {
            val first = sleepSpans.first()
            val last = sleepSpans.last()
            val asleepSeconds = sleepSpans.sumOf { it.second - it.first }
            val awake = Math.round((last.second - first.first - asleepSeconds) / 60.0).toInt()
            val total = Math.round(asleepSeconds / 60.0).toInt()
            return BandSleepSummary(
                dateEpochSec = id.timestampSec,
                totalMinutes = total,
                deepMinutes = 0,
                lightMinutes = 0,
                remMinutes = 0,
                awakeMinutes = awake,
                bedTimeEpochSec = first.first,
                wakeTimeEpochSec = last.second,
            )
        }
        if (bedTimeSec <= 0 || wakeTimeSec <= 0 || wakeTimeSec < bedTimeSec) return null
        val lastSummary = summaries.lastOrNull()
        val deep: Int
        val light: Int
        val rem: Int
        val awake: Int
        val total: Int
        if (lastSummary != null) {
            deep = lastSummary.deepMinutes
            light = lastSummary.lightMinutes
            rem = lastSummary.remMinutes
            awake = lastSummary.awakeMinutes
            total = lastSummary.sleepMinutes
        } else if (nightStages.isNotEmpty()) {
            fun sumStage(stage: SleepStage): Int =
                nightStages.filter { it.stage == stage }.sumOf { it.durationMinutes ?: 0 }
            deep = sumStage(SleepStage.DEEP)
            light = sumStage(SleepStage.LIGHT)
            rem = sumStage(SleepStage.REM)
            awake = sumStage(SleepStage.AWAKE)
            total = deep + light + rem
        } else {
            deep = 0
            light = 0
            rem = 0
            awake = 0
            total = 0
        }
        return BandSleepSummary(
            dateEpochSec = id.timestampSec,
            totalMinutes = total,
            deepMinutes = deep,
            lightMinutes = light,
            remMinutes = rem,
            awakeMinutes = awake,
            bedTimeEpochSec = bedTimeSec,
            wakeTimeEpochSec = wakeTimeSec,
            stages = nightStages,
            wakeCount = lastSummary?.wakeCount,
            rawQuality = sleepQuality,
        )
    }
}

/** SleepStages 解析结果（v2）。 */
class SleepStagesParsed(
    val version: Int,
    val unknown1: ByteArray,
    val totalMinutes: Int,
    val bedTimeSec: Long,
    val wakeTimeSec: Long,
    val unknown2: ByteArray,
    val deepMinutes: Int,
    val lightMinutes: Int,
    val remMinutes: Int,
    val awakeMinutes: Int,
    val unknown3: Int,
    val noData: Boolean,
    val stages: List<SleepStageSample>,
    val trailingBytes: Int,
) {
    fun toBand(id: ActivityFileId): BandSleepSummary? {
        if (noData) return null
        return BandSleepSummary(
            dateEpochSec = id.timestampSec,
            totalMinutes = totalMinutes.coerceAtLeast(0),
            deepMinutes = deepMinutes.coerceAtLeast(0),
            lightMinutes = lightMinutes.coerceAtLeast(0),
            remMinutes = remMinutes.coerceAtLeast(0),
            awakeMinutes = awakeMinutes.coerceAtLeast(0),
            bedTimeEpochSec = bedTimeSec,
            wakeTimeEpochSec = wakeTimeSec,
            stages = stages,
        )
    }
}

enum class ManualSampleKind { HEART_RATE, SPO2, STRESS, TEMPERATURE }

/** 每日明细中的一条分钟级心率记录（文件 ID 时间 + 60 秒序号）。 */
class DailyDetailSample(
    val timestampSec: Long,
    val heartRate: Int?,
)

class ManualSampleData(
    val timestampSec: Long,
    val type: Int,
    val kind: ManualSampleKind,
    val value: Long,
) {
    /** 体温：低 16 位 / 100；其他类型为 null。 */
    val celsius: Double? get() = if (kind == ManualSampleKind.TEMPERATURE) (value and 0xFFFF).toDouble() / 100.0 else null
    val temperatureHigh16: Long? get() = if (kind == ManualSampleKind.TEMPERATURE) value ushr 16 else null
}

class ManualSamplesParsed(
    val version: Int,
    val samples: List<ManualSampleData>,
    val zeroValueRecords: Int,
    val stoppedReason: String?,
    val trailingBytes: Int,
) {
    /** epochSec -> bpm，只含 HR 样本（type 0x11）。 */
    fun heartRates(): List<Pair<Long, Int>> =
        samples.filter { it.kind == ManualSampleKind.HEART_RATE && it.value > 0 }
            .map { it.timestampSec to it.value.toInt() }
}

/** 整文件解析结果。 */
class ParsedActivityFile(
    val id: ActivityFileId?,
    val pad: Int?,
    val crcOk: Boolean?,
    val payloadLength: Int,
    val dailySummary: DailySummaryParsed? = null,
    val sleepStages: SleepStagesParsed? = null,
    val sleepDetails: SleepDetailsParsed? = null,
    val manualSamples: ManualSamplesParsed? = null,
    val dailyDetails: List<DailyDetailSample>? = null,
    val warnings: List<String> = emptyList(),
    val error: String? = null,
) {
    val kind: ActivityFileKind get() = id?.let { MiBandActivity.kindOf(it) } ?: ActivityFileKind.UNKNOWN
    val isParsed: Boolean get() = error == null
    val isEmpty: Boolean get() = error == null && payloadLength == 0 && crcOk == true

    fun toBandDaily(): BandDailySummary? = dailySummary?.toBand()
    fun toBandSleep(): BandSleepSummary? {
        val fileId = id ?: return null
        return sleepStages?.toBand(fileId) ?: sleepDetails?.toBand(fileId)
    }

    fun manualHeartRates(): List<Pair<Long, Int>> = manualSamples?.heartRates() ?: emptyList()

    /** 每日明细中的有效心率样本（1..250 bpm）。 */
    fun dailyHeartRates(): List<Pair<Long, Int>> = dailyDetails
        ?.mapNotNull { sample ->
            val hr = sample.heartRate ?: return@mapNotNull null
            if (hr in 1..250) sample.timestampSec to hr else null
        }
        .orEmpty()
}

private class ActivityParseFailure(message: String) : Exception(message)

/** 最小边界检查读取器：读越界抛 ActivityParseFailure 而非崩溃（对应 ActivityByteReader）。 */
private class ByteReader(val bytes: ByteArray, start: Int = 0, endIn: Int = bytes.size) {
    val end: Int = endIn.coerceIn(0, bytes.size)
    var position: Int = start.coerceIn(0, end)
    val remaining: Int get() = end - position

    fun take(n: Int): ByteArray {
        if (n < 0 || n > remaining) {
            throw ActivityParseFailure("need $n byte(s) at offset $position, $remaining left")
        }
        val out = bytes.copyOfRange(position, position + n)
        position += n
        return out
    }

    fun uintLE(n: Int): Long {
        if (n !in 1..8) throw ActivityParseFailure("integer width $n")
        val b = take(n)
        var v = 0L
        for (i in 0 until n) v = v or ((b[i].toLong() and 0xFF) shl (8 * i))
        return v
    }

    fun uintBE(n: Int): Long {
        if (n !in 1..8) throw ActivityParseFailure("integer width $n")
        val b = take(n)
        var v = 0L
        for (x in b) v = (v shl 8) or (x.toLong() and 0xFF)
        return v
    }

    fun u8(): Int = uintLE(1).toInt()
    fun u16(): Int = uintLE(2).toInt()
    fun i16(): Int = uintLE(2).toInt().toShort().toInt()
    fun u16BE(): Int = uintBE(2).toInt()
    fun u32(): Long = uintLE(4)
    fun i64(): Long = uintLE(8)
    fun f32(): Float = java.lang.Float.intBitsToFloat(uintLE(4).toInt())
}
