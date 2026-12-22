package cn.stickykee.nativeapp.common.util

/**
 * 传感器采集的判定闸门（纯逻辑，无 Android 依赖，可单测）。
 *
 * 采集器只负责取数，「能不能采信这个点」的规则集中在这里：
 *  - 新鲜度：fix 自身时间戳必须在 15s 内（注册监听瞬间系统会投递几十分钟前的缓存 fix，
 *    让它进缓存会把出门后的旧坐标推给 device_tracker）；
 *  - 精度闸门：accuracy > 100m 的点不采信（基站粗点 / 融合定位偶发的公里级错点）；
 *  - 网络点跳飞：只有 GPS 点能建立可信锚点；网络点须「连续两次自洽（≤100m）」或
 *    「距上次可信锚点 <500m」才采信——Wi-Fi 库把某个 AP 映射到几公里外却回报较好精度，
 *    HA 只按坐标算 zone（不看精度），一次错误网络点就能把「在家」翻成「离家」；
 *  - 车速滞回：≥5km/h 判行驶、<2km/h 判停车，区间内保持上一次状态，避免抖动；
 *  - 里程累计：精度 ≤50m、相邻间隔 ≤30s、位移在 2m~2km 才计入（GPS 漂移/重启跳变不计）；
 *  - device_tracker 去抖：位移 <50m 不重复推送，但静止满 10 分钟定期重推对齐
 *    （HA 重启/集成重载后 device_tracker 可能停在旧状态，靠重推自愈）。
 */
object SensorGates {
    /** 定位新鲜度上限（毫秒）。 */
    const val FRESH_MAX_MS = 15_000L

    /** 精度闸门：差于该精度的点不采信（米）。 */
    const val ACC_MAX_M = 100.0

    /** 行驶判定滞回区间（km/h）：≥ON 判行驶、<OFF 判停车，区间内保持上一次状态。 */
    const val DRIVING_ON_KMH = 5.0
    const val DRIVING_OFF_KMH = 2.0

    /** 网络点相对可信锚点的最大偏移（米）。 */
    const val NET_JUMP_MAX_M = 500.0

    /** 连续两次网络点自洽判定的最大间距（米）。 */
    const val NET_PAIR_MAX_M = 100.0

    /** 可信锚点保留期（毫秒）：过期锚点不再参与网络点校验。 */
    const val ANCHOR_KEEP_MS = 10 * 60 * 1000L

    /** 里程累计闸门：精度上限、相邻点间隔上限、位移上下限。 */
    const val TRIP_ACC_MAX_M = 50.0
    const val TRIP_STEP_MAX_MS = 30_000L
    const val TRIP_STEP_MIN_M = 2.0
    const val TRIP_STEP_MAX_M = 2000.0

    /** device_tracker 推送去抖：位移下限与静止重推周期。 */
    const val TRACK_MOVE_MIN_M = 50.0
    const val TRACK_RECONCILE_MS = 10 * 60 * 1000L

    /** 逆地理地址复用半径：仅当前位置仍在该半径内才可沿用缓存地址。 */
    const val GEOCODE_REUSE_MAX_M = 100.0

    /** 依赖持续定位监听的传感器项：未启用这些项（且未开启轨迹）时不注册 GNSS 监听。 */
    val LOCATION_SENSOR_KEYS: Set<String> = setOf(
        "location", "geocoded_location", "car_speed", "car_heading", "driving",
        "trip_today", "altitude", "gps_accuracy", "gps_satellites",
    )

    /** 当前启用项是否真的需要定位能力（定位传感器或 device_tracker 轨迹）。 */
    fun needsLocation(keys: Set<String>, trackEnabled: Boolean): Boolean =
        trackEnabled || keys.any { it in LOCATION_SENSOR_KEYS }

    /**
     * 服务端配置刷新节流：首次立即刷新；之后至少间隔 [gapMs] 才再次请求，
     * 避免每次心跳都额外打一次网络，同时不改变传感器上报周期。
     */
    fun configRefreshDue(nowElapsedMs: Long, lastRefreshElapsedMs: Long, gapMs: Long): Boolean =
        lastRefreshElapsedMs == 0L || nowElapsedMs - lastRefreshElapsedMs >= gapMs

    /**
     * 是否允许复用已缓存的逆地理地址。
     * 必须同时具备缓存文本与缓存坐标，且当前位置距缓存坐标小于复用半径；
     * 缺少缓存坐标或已经远离时必须重新解析，避免把旧地址（如家里）继续报成当前位置。
     */
    fun geocodeCacheReusable(
        hasCache: Boolean,
        hasCachePoint: Boolean,
        movedMeters: Double,
        reuseMaxM: Double = GEOCODE_REUSE_MAX_M,
    ): Boolean = hasCache && hasCachePoint && movedMeters >= 0.0 && movedMeters < reuseMaxM

    /** Haversine 两坐标距离（米）。 */
    fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
            Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
            Math.sin(dLng / 2) * Math.sin(dLng / 2)
        return 2 * r * Math.asin(Math.sqrt(a))
    }

    /** 新鲜度：点自身时间戳距今在 maxAgeMs 内才算实时点；负值（时钟跳变）不采信。 */
    fun isFresh(ageMs: Long, maxAgeMs: Long = FRESH_MAX_MS): Boolean =
        ageMs >= 0L && ageMs <= maxAgeMs

    /** 精度闸门：无精度字段（-1）放行，有精度则须优于 maxM。 */
    fun accuracyOk(accuracyM: Double, maxM: Double = ACC_MAX_M): Boolean =
        accuracyM < 0.0 || accuracyM <= maxM

    /** 车速滞回：≥5km/h 判行驶，<2km/h 判停车，2~5 区间保持上一次状态。 */
    fun drivingState(prevOn: Boolean, speedKmh: Double): Boolean =
        speedKmh >= DRIVING_ON_KMH || (speedKmh >= DRIVING_OFF_KMH && prevOn)

    /**
     * 网络点可信性：无锚点或锚点过期直接放行；否则须距锚点 <500m，
     * 或连续两次网络点相近（`distanceToPrevNetM` <0 表示上一个网络点缺失）。
     */
    fun networkTrusted(anchorAgeMs: Long, distanceToAnchorM: Double, distanceToPrevNetM: Double): Boolean {
        if (anchorAgeMs < 0L || anchorAgeMs > ANCHOR_KEEP_MS) return true
        if (distanceToAnchorM < NET_JUMP_MAX_M) return true
        return distanceToPrevNetM >= 0.0 && distanceToPrevNetM <= NET_PAIR_MAX_M
    }

    /** 里程累计：精度 / 间隔 / 位移三项闸门都通过才把本次位移计入，否则保持原值。 */
    fun accumulateTripKm(prevKm: Double, stepMeters: Double, accuracyM: Double, stepMs: Long): Double {
        if (accuracyM > TRIP_ACC_MAX_M) return prevKm
        if (stepMs <= 0L || stepMs > TRIP_STEP_MAX_MS) return prevKm
        if (stepMeters < TRIP_STEP_MIN_M || stepMeters > TRIP_STEP_MAX_M) return prevKm
        return prevKm + stepMeters / 1000.0
    }

    /**
     * device_tracker 推送决策：首次无基线直接推；位移 ≥50m 需点新鲜；
     * 位移不足 50m 时只在静止满 10 分钟时重推对齐。
     */
    fun trackerPushDecision(hasBase: Boolean, movedM: Double, sinceLastPushMs: Long, fixAgeMs: Long): Boolean {
        if (!hasBase) return true
        if (movedM >= TRACK_MOVE_MIN_M) return isFresh(fixAgeMs)
        return sinceLastPushMs >= TRACK_RECONCILE_MS
    }

}
