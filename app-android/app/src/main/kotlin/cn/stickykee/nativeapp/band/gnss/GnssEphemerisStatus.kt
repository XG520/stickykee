package cn.stickykee.nativeapp.band.gnss

/**
 * 星历子系统对外状态（界面与日志共用，避免各自拼字符串造成「显示异常」）。
 */
data class GnssEphemerisStatus(
    val phase: Phase = Phase.IDLE,
    val sourceLabel: String = "",
    val recordCount: Int = 0,
    val healthyCount: Int = 0,
    val fetchedAtMs: Long = 0L,
    val week: Int? = null,
    val message: String = "",
    val visibility: GnssVisibilitySummary? = null,
    val usedCache: Boolean = false,
) {
    enum class Phase { IDLE, LOADING, READY, STALE, FAILED }

    val hasData: Boolean get() = healthyCount > 0

    val ageMs: Long
        get() = if (fetchedAtMs <= 0L) -1L else (System.currentTimeMillis() - fetchedAtMs).coerceAtLeast(0L)

    val ageLabel: String get() = GnssEphemerisPolicy.ageLabel(ageMs.takeIf { it >= 0 })

    val validForPositioning: Boolean
        get() = hasData && GnssEphemerisPolicy.freshness(ageMs.takeIf { it >= 0 }) != GnssEphemerisPolicy.Freshness.STALE

    fun stateLabel(): String = when (phase) {
        Phase.IDLE -> "未加载"
        Phase.LOADING -> "更新中…"
        Phase.READY -> if (validForPositioning) "可用" else "已过期"
        Phase.STALE -> "已过期（使用缓存）"
        Phase.FAILED -> if (hasData) "更新失败（使用缓存）" else "更新失败"
    }
}

/** 某次定位时点上，星历推算出的可见卫星统计。 */
data class GnssVisibilitySummary(
    val total: Int,
    val gps: Int,
    val beidou: Int,
    val minElevationDeg: Double,
    val computedAtMs: Long,
    val latitude: Double,
    val longitude: Double,
) {
    fun label(): String = if (total <= 0) {
        "0 颗"
    } else {
        buildString {
            append(total)
            append(" 颗（GPS ")
            append(gps)
            if (beidou > 0) {
                append("、北斗 ")
                append(beidou)
            }
            append("）")
        }
    }
}

/**
 * 由历书 + 观测点计算可见卫星汇总；数据不足或坐标非法时返回 null（不伪造结果）。
 */
object GnssVisibilityCalculator {

    fun summarize(
        records: List<GnssAlmanacRecord>,
        latitude: Double,
        longitude: Double,
        atUtcMillis: Long,
        heightM: Double = 0.0,
    ): GnssVisibilitySummary? {
        if (records.isEmpty()) return null
        if (latitude.isNaN() || longitude.isNaN()) return null
        if (latitude == 0.0 && longitude == 0.0) return null
        val visible = GnssSkyMath.visibleSatellites(
            records = records,
            latitudeDeg = latitude,
            longitudeDeg = longitude,
            heightM = heightM,
            atUtcMillis = atUtcMillis,
        )
        return GnssVisibilitySummary(
            total = visible.size,
            gps = visible.count { it.constellation == GnssConstellation.GPS },
            beidou = visible.count { it.constellation == GnssConstellation.BEIDOU },
            minElevationDeg = GnssEphemerisPolicy.VISIBILITY_MIN_ELEVATION_DEG,
            computedAtMs = atUtcMillis,
            latitude = latitude,
            longitude = longitude,
        )
    }
}
