package cn.stickykee.nativeapp.ui.weather

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 天气数据仓库：定位 → 拉取 → 持久化，供界面与后台定时刷新共用。 */
object WeatherRepository {

    /** 使用当前定位刷新；无权限/定位失败时回退默认位置。 */
    suspend fun refreshWithLocation(context: Context): WeatherSnapshot? = withContext(Dispatchers.IO) {
        val location = runCatching { WeatherLocation.locate(context) }.getOrNull()
        val coords = location ?: WeatherLocationProvider.DEFAULT_LOCATION
        val place = if (location == null) WeatherLocationProvider.DEFAULT_PLACE else ""
        val snapshot = WeatherApi.fetchWeather(coords.latitude, coords.longitude, place).getOrNull()
            ?: return@withContext null
        WeatherThemeStore.saveSnapshot(context, snapshot)
        snapshot
    }

    /** 后台定时刷新：有缓存坐标就复用，否则尝试定位。 */
    suspend fun refreshBackground(context: Context): WeatherSnapshot? = withContext(Dispatchers.IO) {
        val cached = WeatherThemeStore.loadSnapshot(context)
        if (cached != null) {
            val fresh = WeatherApi.fetchWeather(cached.latitude, cached.longitude, cached.placeName).getOrNull()
            if (fresh != null) {
                WeatherThemeStore.saveSnapshot(context, fresh)
                return@withContext fresh
            }
        }
        refreshWithLocation(context)
    }
}
