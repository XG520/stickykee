package cn.stickykee.nativeapp.band.gnss

/**
 * 星历缓存与刷新策略（纯函数，便于单测）。
 *
 * 设计目标：
 * - 历书本身以「周」为周期更新，6 小时内认为新鲜，7 天后精度明显劣化直接判为过期；
 * - 任何一次刷新（手动/自动）都受最小间隔保护，避免界面反复点按造成无谓流量；
 * - 网络失败按指数退避重试，最多 [MAX_RETRIES] 次，再切换备用源。
 */
object GnssEphemerisPolicy {

    /** 自动刷新阈值：超过 6 小时视为「该刷新了」，但数据仍可用。 */
    const val SOFT_TTL_MS = 6 * 60 * 60 * 1000L

    /** 硬过期阈值：超过 7 天不再用于可见性判定。 */
    const val HARD_TTL_MS = 7 * 24 * 60 * 60 * 1000L

    /** 两次刷新之间的最小间隔（手动强制刷新除外）。 */
    const val MIN_REFRESH_INTERVAL_MS = 5 * 60 * 1000L

    /** 单次刷新失败后的最大重试次数（不含首次）。 */
    const val MAX_RETRIES = 2

    /** 一次有效历书至少需要的卫星条数。 */
    const val MIN_RECORDS = 8

    /** 一次有效历书至少需要的健康卫星条数。 */
    const val MIN_HEALTHY_RECORDS = 6

    /** 可见性判定最低仰角。 */
    const val VISIBILITY_MIN_ELEVATION_DEG = 5.0

    enum class Freshness { EMPTY, FRESH, REFRESH_DUE, STALE }

    fun freshness(ageMs: Long?): Freshness = when {
        ageMs == null || ageMs < 0 -> Freshness.EMPTY
        ageMs <= SOFT_TTL_MS -> Freshness.FRESH
        ageMs <= HARD_TTL_MS -> Freshness.REFRESH_DUE
        else -> Freshness.STALE
    }

    fun shouldRefresh(
        lastAttemptAtMs: Long,
        lastSuccessAtMs: Long,
        nowMs: Long,
        force: Boolean,
    ): Boolean {
        if (force) return true
        val age = if (lastSuccessAtMs <= 0L) null else nowMs - lastSuccessAtMs
        if (freshness(age) == Freshness.FRESH) return false
        // 刚失败过（或刚刷新过）就等冷却结束，避免弱网下连续打点。
        if (lastAttemptAtMs > 0L && nowMs - lastAttemptAtMs < MIN_REFRESH_INTERVAL_MS) return false
        return true
    }

    /** 第 [retryIndex] 次重试前的等待时长（从 1 开始）。 */
    fun backoffMs(retryIndex: Int): Long = when {
        retryIndex <= 1 -> 1_000L
        retryIndex == 2 -> 2_500L
        else -> 5_000L
    }

    fun isValidResult(recordCount: Int, healthyCount: Int): Boolean =
        recordCount >= MIN_RECORDS && healthyCount >= MIN_HEALTHY_RECORDS

    /** 缓存年龄的中文描述，供界面与日志复用。 */
    fun ageLabel(ageMs: Long?): String {
        if (ageMs == null || ageMs < 0) return "无数据"
        val minutes = ageMs / 60_000L
        return when {
            minutes < 1 -> "刚刚"
            minutes < 60 -> "${minutes} 分钟前"
            minutes < 60 * 24 -> "${minutes / 60} 小时前"
            else -> "${minutes / (60 * 24)} 天前"
        }
    }
}
