package cn.stickykee.weathertheme.data

import android.content.Context
import cn.stickykee.weathertheme.location.LatLon
import cn.stickykee.weathertheme.location.LocationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 天气数据仓库：定位 → 拉取 → 持久化，供界面与后台定时刷新共用。 */
object WeatherRepository {

    /** 使用当前定位刷新；无权限/定位失败时回退默认位置。 */
    suspend fun refreshWithLocation(context: Context): WeatherSnapshot? = withContext(Dispatchers.IO) {
        val location = runCatching { LocationProvider.locate(context) }.getOrNull()
        val coords = location ?: LatLon(
            LocationProvider.DEFAULT_LOCATION.latitude,
            LocationProvider.DEFAULT_LOCATION.longitude,
        )
        val cachedPlace = if (location == null) LocationProvider.DEFAULT_PLACE else ""
        val snapshot = WeatherApi.fetchWeather(
            latitude = coords.latitude,
            longitude = coords.longitude,
            placeName = cachedPlace,
        ).getOrNull() ?: return@withContext null
        WeatherStore.saveSnapshot(context, snapshot)
        snapshot
    }

    /** 后台定时刷新：有缓存坐标就复用，否则尝试定位。 */
    suspend fun refreshBackground(context: Context): WeatherSnapshot? = withContext(Dispatchers.IO) {
        val cached = WeatherStore.loadSnapshot(context)
        if (cached != null) {
            val fresh = WeatherApi.fetchWeather(
                latitude = cached.latitude,
                longitude = cached.longitude,
                placeName = cached.placeName,
            ).getOrNull()
            if (fresh != null) {
                WeatherStore.saveSnapshot(context, fresh)
                return@withContext fresh
            }
        }
        refreshWithLocation(context)
    }
}
