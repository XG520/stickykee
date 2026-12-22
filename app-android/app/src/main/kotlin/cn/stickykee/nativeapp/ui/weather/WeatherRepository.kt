package cn.stickykee.nativeapp.ui.weather

import android.content.Context
import android.util.Log
import cn.stickykee.nativeapp.common.weather.WeatherRetryPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 天气数据仓库：定位 → 拉取（带重试）→ 持久化，供界面与后台定时刷新共用。 */
object WeatherRepository {

    private const val TAG = "WeatherRepository"
    private val retryPolicy = WeatherRetryPolicy(maxRetries = 2, baseDelayMs = 300L)

    /** 使用当前定位刷新；无权限/定位失败时回退默认位置。 */
    suspend fun refreshWithLocation(context: Context): WeatherSnapshot? = withContext(Dispatchers.IO) {
        val location = runCatching { WeatherLocation.locate(context) }
            .onFailure { Log.w(TAG, "定位失败，回退默认位置: ${it.message}") }
            .getOrNull()
        val coords = location ?: WeatherLocationProvider.DEFAULT_LOCATION
        val place = if (location == null) WeatherLocationProvider.DEFAULT_PLACE else ""
        val snapshot = fetchWithRetry(coords.latitude, coords.longitude, place)
            ?: return@withContext null
        WeatherThemeStore.saveSnapshot(context, snapshot)
        snapshot
    }

    /** 后台定时刷新：有缓存坐标就复用，网络异常时保留并使用缓存快照，否则尝试定位。 */
    suspend fun refreshBackground(context: Context): WeatherSnapshot? = withContext(Dispatchers.IO) {
        val cached = WeatherThemeStore.loadSnapshot(context)
        if (cached != null) {
            val fresh = fetchWithRetry(cached.latitude, cached.longitude, cached.placeName)
            if (fresh != null) {
                WeatherThemeStore.saveSnapshot(context, fresh)
                return@withContext fresh
            }
            Log.w(TAG, "天气刷新失败，使用缓存快照 updatedAt=${cached.updatedAtMillis}")
            return@withContext cached
        }
        refreshWithLocation(context)
    }

    /** 带指数退避重试的天气拉取；每次失败都记录日志便于排查 API/网络/解析问题。 */
    suspend fun fetchWithRetry(
        latitude: Double,
        longitude: Double,
        placeName: String,
        policy: WeatherRetryPolicy = retryPolicy,
    ): WeatherSnapshot? {
        val result = policy.run(
            onFailure = { attempt, error ->
                Log.w(TAG, "天气获取失败 attempt=$attempt/${policy.maxAttempts}: ${error.message}")
            },
        ) {
            WeatherApi.fetchWeather(latitude, longitude, placeName).getOrThrow()
        }
        return result.onFailure {
            Log.w(TAG, "天气 API 连续 ${policy.maxAttempts} 次失败: ${it.message}")
        }.getOrNull()
    }
}