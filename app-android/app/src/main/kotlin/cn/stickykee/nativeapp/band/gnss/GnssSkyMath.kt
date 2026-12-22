package cn.stickykee.nativeapp.band.gnss

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 星历 → 卫星位置 → 观测点方位角/仰角 的计算核心（纯函数，可离线单测）。
 *
 * 历书轨道模型依据 IS-GPS-200 §20.3.3.5.2（almanac 版开普勒参数）：
 * 由半长轴推平均角速度 n = sqrt(mu / a^3)，平近点角随时间线性推进，
 * 解开普勒方程后转到 ECEF，再按观测点经纬高做东北天（ENU）投影。
 */
object GnssSkyMath {

    /** GPS 时元 1980-01-06T00:00:00Z（UTC 毫秒）。 */
    const val GPS_EPOCH_UTC_MS = 315_964_800_000L

    /** 当前 GPS-UTC 闰秒差（2026 年仍为 18 秒）。 */
    const val GPS_UTC_LEAP_SECONDS = 18L

    private const val WEEK_MS = 604_800_000L
    private const val WEEK_SECONDS = 604_800.0
    private const val HALF_WEEK_SECONDS = 302_400.0
    private const val EARTH_MU = 3.986005e14
    private const val EARTH_OMEGA = 7.2921151467e-5
    private const val WGS84_A = 6_378_137.0
    private const val WGS84_F = 1.0 / 298.257_223_563
    private const val TWO_PI = 2.0 * Math.PI

    data class GpsTime(val week: Int, val secondsOfWeek: Double)

    data class Ecef(val x: Double, val y: Double, val z: Double) {
        val normM: Double get() = sqrt(x * x + y * y + z * z)
    }

    /** 历书推算出的卫星可见性。 */
    data class GnssVisibility(
        val prn: Int,
        val constellation: GnssConstellation,
        val azimuthDeg: Double,
        val elevationDeg: Double,
    )

    /** UTC 毫秒 → GPS 周 + 周内秒。 */
    fun gpsTime(atUtcMillis: Long): GpsTime {
        val gpsMillis = atUtcMillis - GPS_EPOCH_UTC_MS + GPS_UTC_LEAP_SECONDS * 1_000L
        var week = Math.floorDiv(gpsMillis, WEEK_MS).toInt()
        var msOfWeek = Math.floorMod(gpsMillis, WEEK_MS)
        if (msOfWeek < 0) {
            week -= 1
            msOfWeek += WEEK_MS
        }
        return GpsTime(week = week, secondsOfWeek = msOfWeek / 1000.0)
    }

    /** 观测点（WGS84 经纬高）→ ECEF。 */
    fun observerEcef(latitudeDeg: Double, longitudeDeg: Double, heightM: Double): Ecef {
        val lat = Math.toRadians(latitudeDeg)
        val lon = Math.toRadians(longitudeDeg)
        val sinLat = sin(lat)
        val n = WGS84_A / sqrt(1.0 - WGS84_F * (2 - WGS84_F) * sinLat * sinLat)
        val x = (n + heightM) * cos(lat) * cos(lon)
        val y = (n + heightM) * cos(lat) * sin(lon)
        val z = (n * (1 - WGS84_F * (2 - WGS84_F)) + heightM) * sinLat
        return Ecef(x, y, z)
    }

    /**
     * 按历书推算卫星 ECEF 位置。
     * @param secondsOfWeek 目标时刻的 GPS 周内秒
     */
    fun satelliteEcef(record: GnssAlmanacRecord, secondsOfWeek: Double): Ecef? {
        val a = record.semiMajorAxisM
        if (!a.isFinite() || a <= 0.0) return null
        var t = secondsOfWeek - record.timeOfApplicabilitySec
        if (t > HALF_WEEK_SECONDS) t -= WEEK_SECONDS
        if (t < -HALF_WEEK_SECONDS) t += WEEK_SECONDS

        val n0 = sqrt(EARTH_MU / (a * a * a))
        val meanMotion = normalizeAngle(record.meanAnomalyRad + n0 * t)
        val ecc = record.eccentricity
        var eccentricAnomaly = meanMotion
        repeat(12) { eccentricAnomaly = meanMotion + ecc * sin(eccentricAnomaly) }
        val trueAnomaly = atan2(
            sqrt(1.0 - ecc * ecc) * sin(eccentricAnomaly),
            cos(eccentricAnomaly) - ecc,
        )
        val argumentOfLatitude = trueAnomaly + record.argumentOfPerigeeRad
        val radius = a * (1.0 - ecc * cos(eccentricAnomaly))
        // 历书不含升交点赤经变化率以外的摄动项，按 ICD 历书算法补齐地球自转项。
        val rightAscension = record.rightAscensionAtWeekRad +
            (record.rateOfRightAscension - EARTH_OMEGA) * t -
            EARTH_OMEGA * record.timeOfApplicabilitySec
        val cosU = cos(argumentOfLatitude)
        val sinU = sin(argumentOfLatitude)
        val cosO = cos(rightAscension)
        val sinO = sin(rightAscension)
        val cosI = cos(record.inclinationRad)
        val sinI = sin(record.inclinationRad)
        return Ecef(
            x = radius * (cosO * cosU - sinO * sinU * cosI),
            y = radius * (sinO * cosU + cosO * sinU * cosI),
            z = radius * sinU * sinI,
        )
    }

    /** 卫星相对观测点的方位角（0-360°）与仰角（-90~90°）。 */
    fun topocentric(
        satellite: Ecef,
        observer: Ecef,
        latitudeDeg: Double,
        longitudeDeg: Double,
    ): Pair<Double, Double> {
        val dx = satellite.x - observer.x
        val dy = satellite.y - observer.y
        val dz = satellite.z - observer.z
        val lat = Math.toRadians(latitudeDeg)
        val lon = Math.toRadians(longitudeDeg)
        val sinLat = sin(lat)
        val cosLat = cos(lat)
        val sinLon = sin(lon)
        val cosLon = cos(lon)
        val east = -sinLon * dx + cosLon * dy
        val north = -sinLat * cosLon * dx - sinLat * sinLon * dy + cosLat * dz
        val up = cosLat * cosLon * dx + cosLat * sinLon * dy + sinLat * dz
        val horizontal = hypot(east, north)
        val elevation = Math.toDegrees(atan2(up, horizontal))
        var azimuth = Math.toDegrees(atan2(east, north))
        if (azimuth < 0) azimuth += 360.0
        if (azimuth >= 360.0) azimuth -= 360.0
        return azimuth to elevation
    }

    /**
     * 计算给定时刻、给定观测点上所有历书卫星的可见性（仰角 ≥ [minElevationDeg]）。
     * 结果按仰角从高到低排序，便于界面与日志直接展示。
     */
    fun visibleSatellites(
        records: List<GnssAlmanacRecord>,
        latitudeDeg: Double,
        longitudeDeg: Double,
        heightM: Double = 0.0,
        atUtcMillis: Long,
        minElevationDeg: Double = GnssEphemerisPolicy.VISIBILITY_MIN_ELEVATION_DEG,
    ): List<GnssVisibility> {
        if (records.isEmpty()) return emptyList()
        if (latitudeDeg !in -90.0..90.0 || longitudeDeg !in -180.0..180.0) return emptyList()
        val gpsTime = gpsTime(atUtcMillis)
        val observer = observerEcef(latitudeDeg, longitudeDeg, heightM)
        val result = ArrayList<GnssVisibility>(records.size)
        for (record in records) {
            if (!record.healthy) continue
            val satellite = satelliteEcef(record, gpsTime.secondsOfWeek) ?: continue
            val (azimuth, elevation) = topocentric(satellite, observer, latitudeDeg, longitudeDeg)
            if (!azimuth.isFinite() || !elevation.isFinite()) continue
            if (elevation < minElevationDeg) continue
            result.add(
                GnssVisibility(
                    prn = record.prn,
                    constellation = record.constellation,
                    azimuthDeg = azimuth,
                    elevationDeg = elevation,
                ),
            )
        }
        result.sortByDescending { it.elevationDeg }
        return result
    }

    /** 历书年龄（小时），用于判断数据是否仍可用于定位加速判定。 */
    fun almanacAgeHours(recordWeek: Int, atUtcMillis: Long): Long {
        val currentWeek = gpsTime(atUtcMillis).week
        return abs(currentWeek - recordWeek).toLong() * 168L
    }

    private fun normalizeAngle(rad: Double): Double {
        var v = rad % TWO_PI
        if (v < -Math.PI) v += TWO_PI
        if (v > Math.PI) v -= TWO_PI
        return v
    }
}
