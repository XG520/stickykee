package cn.stickykee.nativeapp.common.weather

/**
 * 天气刷新策略（纯逻辑，可单测）：
 * 每 30 分钟刷新一次；数据缺失或距上次成功刷新达到间隔即视为过期。
 */
object WeatherRefreshPolicy {
    const val INTERVAL_MS: Long = 30L * 60L * 1000L

    fun isStale(lastUpdatedMillis: Long, nowMillis: Long): Boolean =
        lastUpdatedMillis <= 0L || nowMillis - lastUpdatedMillis >= INTERVAL_MS

    fun nextRefreshAt(lastUpdatedMillis: Long): Long =
        if (lastUpdatedMillis <= 0L) 0L else lastUpdatedMillis + INTERVAL_MS
}
