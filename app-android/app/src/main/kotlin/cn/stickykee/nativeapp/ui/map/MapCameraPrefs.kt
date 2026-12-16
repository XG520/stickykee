package cn.stickykee.nativeapp.ui.map

import android.content.Context
import com.amap.api.maps.model.CameraPosition
import com.amap.api.maps.model.LatLng

/**
 * 地图镜头位置本地持久化：
 *
 * 进程被系统杀掉 / 退出 APK 后冷启动，内存中的 MapView 会重建，瓦片由高德磁盘缓存补齐，
 * 但镜头落点需要自己记住。这里只存最后一次镜头的经纬度 / 缩放 / 俯仰 / 朝向，
 * 冷启动后直接恢复到上次浏览位置，而不是重新定位跳到当前位置。
 */
object MapCameraPrefs {
    private const val FILE = "stickykee_map_camera"
    private const val KEY_LAT = "cam_lat"
    private const val KEY_LNG = "cam_lng"
    private const val KEY_ZOOM = "cam_zoom"
    private const val KEY_TILT = "cam_tilt"
    private const val KEY_BEARING = "cam_bearing"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun load(context: Context): CameraPosition? {
        val p = prefs(context)
        val lat = p.getFloat(KEY_LAT, 0f).toDouble()
        val lng = p.getFloat(KEY_LNG, 0f).toDouble()
        val zoom = p.getFloat(KEY_ZOOM, 0f)
        if (lat == 0.0 && lng == 0.0 || !lat.isFinite() || !lng.isFinite()) return null
        if (zoom <= 0f) return null
        return CameraPosition(
            LatLng(lat, lng),
            zoom,
            p.getFloat(KEY_TILT, 0f),
            p.getFloat(KEY_BEARING, 0f),
        )
    }

    fun save(context: Context, position: CameraPosition) {
        val target = position.target ?: return
        if (!isValid(target.latitude, target.longitude)) return
        prefs(context).edit()
            .putFloat(KEY_LAT, target.latitude.toFloat())
            .putFloat(KEY_LNG, target.longitude.toFloat())
            .putFloat(KEY_ZOOM, position.zoom)
            .putFloat(KEY_TILT, position.tilt)
            .putFloat(KEY_BEARING, position.bearing)
            .apply()
    }

    private fun isValid(lat: Double, lng: Double) =
        lat.isFinite() && lng.isFinite() && !(lat == 0.0 && lng == 0.0) &&
            lat in -90.0..90.0 && lng in -180.0..180.0
}
