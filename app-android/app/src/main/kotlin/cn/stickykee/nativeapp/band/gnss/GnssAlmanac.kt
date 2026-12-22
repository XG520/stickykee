package cn.stickykee.nativeapp.band.gnss

/**
 * 卫星星座。模型层预留多星座，当前公开数据源仅稳定提供 GPS 历书（YUMA）。
 */
enum class GnssConstellation(val label: String) {
    GPS("GPS"),
    BEIDOU("北斗"),
    GLONASS("GLONASS"),
    GALILEO("Galileo"),
}

/**
 * 单条卫星历书（almanac）记录。
 * 字段定义遵循 IS-GPS-200 历书参数表与 Yuma 历书文本格式：
 * 轨道根数（SQRT(A)、偏心率、倾角、升交点赤经变化率、周内升交点赤经、近地点幅角、平近点角）
 * 与时钟改正项（Af0、Af1）。
 */
data class GnssAlmanacRecord(
    val constellation: GnssConstellation,
    val prn: Int,
    val healthy: Boolean,
    val week: Int,
    val timeOfApplicabilitySec: Double,
    val sqrtA: Double,
    val eccentricity: Double,
    val inclinationRad: Double,
    val rateOfRightAscension: Double,
    val rightAscensionAtWeekRad: Double,
    val argumentOfPerigeeRad: Double,
    val meanAnomalyRad: Double,
    val af0: Double,
    val af1: Double,
    val source: String = "",
) {
    /** 轨道半长轴（米）。 */
    val semiMajorAxisM: Double get() = sqrtA * sqrtA
}

/** 解析过程中被丢弃的数据块及原因（用于日志与界面提示，避免静默丢数据）。 */
data class GnssAlmanacIssue(
    val prn: Int?,
    val reason: String,
)

data class GnssAlmanacParseResult(
    val records: List<GnssAlmanacRecord>,
    val issues: List<GnssAlmanacIssue>,
    val week: Int?,
) {
    val healthyCount: Int get() = records.count { it.healthy }
    val hasUsableData: Boolean get() = records.count { it.healthy } >= GnssEphemerisPolicy.MIN_HEALTHY_RECORDS
}

/**
 * 历书字段合法区间校验。公开历书偶尔会出现截断或字段错位，
 * 这里按 GPS ICD 的物理约束做硬性拦截，避免脏数据进入可见性计算。
 */
object GnssAlmanacValidator {

    const val MIN_SQRT_A_M = 4_800.0
    const val MAX_SQRT_A_M = 6_200.0
    const val MAX_ECCENTRICITY = 0.05
    const val MIN_INCLINATION_RAD = 0.6
    const val MAX_INCLINATION_RAD = 1.25
    const val MAX_RATE_OF_RIGHT_ASCEN = 2.0e-8
    const val MAX_AF0_S = 5.0e-3
    const val MAX_AF1_S_PER_S = 2.0e-9

    /** 返回 null 表示合法，否则返回不合法原因。 */
    fun validate(record: GnssAlmanacRecord): String? {
        val maxPrn = when (record.constellation) {
            GnssConstellation.GPS -> 32
            GnssConstellation.BEIDOU -> 63
            GnssConstellation.GLONASS -> 32
            GnssConstellation.GALILEO -> 64
        }
        if (record.prn !in 1..maxPrn) return "PRN 越界(${record.prn})"
        if (record.week !in 0..4_000) return "周计数越界(${record.week})"
        if (record.timeOfApplicabilitySec !in 0.0..604_800.0) return "周内时刻越界"
        if (record.sqrtA !in MIN_SQRT_A_M..MAX_SQRT_A_M) return "轨道半长轴异常"
        if (record.eccentricity !in 0.0..MAX_ECCENTRICITY) return "偏心率异常"
        if (record.inclinationRad !in MIN_INCLINATION_RAD..MAX_INCLINATION_RAD) return "倾角异常"
        if (kotlin.math.abs(record.rateOfRightAscension) > MAX_RATE_OF_RIGHT_ASCEN) return "升交点赤经变化率异常"
        if (kotlin.math.abs(record.af0) > MAX_AF0_S) return "钟差 Af0 异常"
        if (kotlin.math.abs(record.af1) > MAX_AF1_S_PER_S) return "钟漂 Af1 异常"
        if (record.meanAnomalyRad !in -7.0..7.0) return "平近点角异常"
        if (record.argumentOfPerigeeRad !in -7.0..7.0) return "近地点幅角异常"
        if (record.rightAscensionAtWeekRad !in -7.0..7.0) return "升交点赤经异常"
        return null
    }
}
