package cn.stickykee.nativeapp.band

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import androidx.core.content.ContextCompat

/**
 * 手环运动 GPS 辅助：仅在收到手环运动开启请求后临时注册 GPS 监听，按约 1Hz 回调手机定位。
 * 不常驻、不持有唤醒锁；运动结束、超时或断连后立即注销监听并结束线程。
 */
class WorkoutGpsAssist(
    context: Context,
    private val onFix: (Location) -> Unit,
    private val onError: (String) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var manager: LocationManager? = null
    private var listener: LocationListener? = null
    private var lastDeliveredTimeMs = 0L

    /** 启动 GPS 监听（幂等）。 */
    fun start() {
        if (listener != null) return
        if (!hasFineLocationPermission(appContext)) {
            onError("缺少精确位置权限")
            return
        }
        val lm = runCatching {
            appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        }.getOrNull()
        if (lm == null) {
            onError("系统定位服务不可用")
            return
        }
        val t = HandlerThread("sk-band-workout-gps").also { it.start() }
        val h = Handler(t.looper)
        val locListener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                deliver(location)
            }

            override fun onProviderEnabled(provider: String) {}

            override fun onProviderDisabled(provider: String) {
                if (provider == LocationManager.GPS_PROVIDER) {
                    onError("手机 GPS 定位已关闭")
                }
            }

            @Deprecated("API 29 起不再回调")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
        }
        thread = t
        handler = h
        manager = lm
        listener = locListener
        h.post {
            if (listener !== locListener) return@post
            val ok = runCatching {
                lm.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    UPDATE_INTERVAL_MS,
                    0f,
                    locListener,
                    h.looper,
                )
            }.isSuccess
            if (!ok) {
                onError("注册 GPS 监听失败")
                stop()
                return@post
            }
            // 若系统刚更新过 GPS 点，先用新鲜缓存缩短首次握手等待。
            val now = System.currentTimeMillis()
            val last = runCatching { lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull()
            if (last != null && isUsable(last) && now - last.time in 0..SEED_MAX_AGE_MS) {
                deliver(last)
            }
        }
    }

    /** 注销 GPS 监听并退出监听线程（幂等）。 */
    fun stop() {
        val lm = manager
        val l = listener
        if (lm != null && l != null) {
            runCatching { lm.removeUpdates(l) }
        }
        listener = null
        manager = null
        handler = null
        thread?.quitSafely()
        thread = null
    }

    private fun deliver(location: Location) {
        if (listener == null) return
        if (!isUsable(location)) return
        val time = location.time
        if (time <= lastDeliveredTimeMs) return
        lastDeliveredTimeMs = time
        onFix(location)
    }

    private fun isUsable(location: Location): Boolean {
        val lat = location.latitude
        val lon = location.longitude
        if (lat.isNaN() || lon.isNaN() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return false
        if (lat == 0.0 && lon == 0.0) return false
        if (isMock(location)) return false
        if (location.accuracy.isNaN() || location.accuracy > MAX_ACCURACY_M) return false
        return true
    }

    @Suppress("DEPRECATION")
    private fun isMock(location: Location): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) location.isMock else location.isFromMockProvider

    companion object {
        private const val UPDATE_INTERVAL_MS = 1000L
        private const val SEED_MAX_AGE_MS = 5_000L
        private const val MAX_ACCURACY_M = 100f

        fun hasFineLocationPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(
                context.applicationContext,
                Manifest.permission.ACCESS_FINE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED

        fun hasBackgroundLocationPermission(context: Context): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContextCompat.checkSelfPermission(
                    context.applicationContext,
                    Manifest.permission.ACCESS_BACKGROUND_LOCATION,
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }

        fun isGpsEnabled(context: Context): Boolean = runCatching {
            val lm = context.applicationContext
                .getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            lm?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true
        }.getOrDefault(false)
    }
}
