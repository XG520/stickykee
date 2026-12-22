package cn.stickykee.nativeapp.band.gnss

/**
 * Yuma 历书解析器（GPS 历书标准文本格式，CelesTrak / NAVCEN 同源格式）。
 *
 * 典型片段：
 * ```
 * ******** Week 402 almanac for PRN-01 ********
 * ID:                         01
 * Health:                     000
 * Eccentricity:               0.2445697784E-002
 * Time of Applicability(s):  405504.0000
 * Orbital Inclination(rad):   0.9555525854
 * ...
 * week:                        402
 * ```
 *
 * 解析策略：按 `key: value` 逐行累积，块头（含 "almanac for PRN-"）触发上一块落库；
 * 字段缺失、数值不可解析、物理区间越界一律记入 issues 并丢弃该块，绝不静默通过。
 */
object YumaAlmanacParser {

    private val WEEK_PRN_PATTERN =
        Regex("week\\s*(\\d+).*?prn[-\\s]*(\\d+)", RegexOption.IGNORE_CASE)
    private val PRN_ONLY_PATTERN = Regex("prn[-\\s]*(\\d+)", RegexOption.IGNORE_CASE)
    private val SPACE_PATTERN = Regex("\\s+")

    private class RawBlock(
        val headerWeek: Int?,
        val headerPrn: Int?,
        val fields: Map<String, String>,
    )

    fun parse(
        text: String,
        constellation: GnssConstellation = GnssConstellation.GPS,
        source: String = "",
    ): GnssAlmanacParseResult {
        val records = ArrayList<GnssAlmanacRecord>()
        val issues = ArrayList<GnssAlmanacIssue>()
        var fields = LinkedHashMap<String, String>()
        var headerWeek: Int? = null
        var headerPrn: Int? = null
        var sawAnyBlock = false

        fun flush() {
            if (fields.isEmpty() && headerPrn == null) return
            sawAnyBlock = true
            val block = RawBlock(headerWeek, headerPrn, fields)
            val record = buildRecord(block, constellation, source, issues)
            if (record != null) records.add(record)
        }

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim().trimStart('\uFEFF')
            if (line.isEmpty()) continue
            if (line.startsWith("***")) {
                flush()
                fields = LinkedHashMap()
                val match = WEEK_PRN_PATTERN.find(line)
                headerWeek = match?.groupValues?.get(1)?.toIntOrNull()
                headerPrn = (match?.groupValues?.get(2)
                    ?: PRN_ONLY_PATTERN.find(line)?.groupValues?.get(1))?.toIntOrNull()
                continue
            }
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            val key = line.substring(0, idx).lowercase().replace(SPACE_PATTERN, " ").trim()
            val value = line.substring(idx + 1).trim()
            if (key.isEmpty() || value.isEmpty()) continue
            fields[key] = value
        }
        flush()

        if (!sawAnyBlock) {
            issues.add(GnssAlmanacIssue(null, "未识别到任何历书数据块"))
        }
        val week = records.firstOrNull()?.week ?: headerWeek
        return GnssAlmanacParseResult(records = records, issues = issues, week = week)
    }

    private fun buildRecord(
        block: RawBlock,
        constellation: GnssConstellation,
        source: String,
        issues: MutableList<GnssAlmanacIssue>,
    ): GnssAlmanacRecord? {
        val f = block.fields
        val prn = f.number("id")?.toInt()
            ?: block.headerPrn
            ?: run {
                issues.add(GnssAlmanacIssue(null, "数据块缺少 PRN 标识"))
                return null
            }
        val missing = ArrayList<String>()
        fun required(name: String, vararg prefixes: String): Double? {
            val v = f.number(*prefixes)
            if (v == null) missing.add(name)
            return v
        }

        val eccentricity = required("偏心率", "eccentricity")
        val toa = required("周内时刻", "time of applicability")
        val inclination = required("倾角", "orbital inclination")
        val rateRa = required("升交点赤经变化率", "rate of right ascen")
        val sqrtA = required("SQRT(A)", "sqrt(a)")
        val raan = required("周内升交点赤经", "right ascen at week")
        val argPerigee = required("近地点幅角", "argument of perigee")
        val meanAnomaly = required("平近点角", "mean anom")
        val af0 = required("Af0", "af0")
        val af1 = required("Af1", "af1")
        val week = f.number("week")?.toInt() ?: block.headerWeek

        if (missing.isNotEmpty()) {
            issues.add(GnssAlmanacIssue(prn, "字段缺失: ${missing.joinToString("、")}"))
            return null
        }
        if (week == null) {
            issues.add(GnssAlmanacIssue(prn, "字段缺失: GPS 周计数"))
            return null
        }
        val healthText = f.pick("health")
        val healthy = healthText?.let { raw ->
            raw.toIntOrNull()?.let { it == 0 } ?: raw.all { it == '0' }
        } ?: true

        val record = GnssAlmanacRecord(
            constellation = constellation,
            prn = prn,
            healthy = healthy,
            week = week,
            timeOfApplicabilitySec = toa!!,
            sqrtA = sqrtA!!,
            eccentricity = eccentricity!!,
            inclinationRad = inclination!!,
            rateOfRightAscension = rateRa!!,
            rightAscensionAtWeekRad = raan!!,
            argumentOfPerigeeRad = argPerigee!!,
            meanAnomalyRad = meanAnomaly!!,
            af0 = af0!!,
            af1 = af1!!,
            source = source,
        )
        val invalid = GnssAlmanacValidator.validate(record)
        if (invalid != null) {
            issues.add(GnssAlmanacIssue(prn, invalid))
            return null
        }
        return record
    }

    private fun Map<String, String>.pick(vararg prefixes: String): String? {
        for (prefix in prefixes) {
            for ((key, value) in this) {
                if (key.startsWith(prefix)) return value
            }
        }
        return null
    }

    private fun Map<String, String>.number(vararg prefixes: String): Double? {
        val raw = pick(*prefixes) ?: return null
        val token = raw.split(' ', '\t', ',').firstOrNull { it.isNotBlank() } ?: return null
        return token.toDoubleOrNull()
    }
}
