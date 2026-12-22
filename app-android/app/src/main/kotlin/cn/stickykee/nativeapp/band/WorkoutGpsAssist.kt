package cn.stickykee.nativeapp.band

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import androidx.core.content.ContextCompat
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 手环运动 GPS 辅助：仅在收到手环运动开启请求后临时注册 GPS 监听，按约 1Hz 回调手机定位。
 * 不常驻、不持有唤醒锁；运动结束、超时或断连后立即注销监听并结束线程。
 *
 * 本轮修复（星历链路）：
 * 1. 监听 `PROVIDERS_CHANGED_ACTION`：运动中用户关掉 GPS 再打开时自动恢复定位请求，
 *    不再出现「一次关闭后整场运动都拿不到点」的静默失败；
 * 2. 首点精度门槛放宽到 300m、稳定后收紧到 100m，避免室内/半遮挡场景因精度差 1m
 *    导致手环等待超时（星历再好也需要一个首点回执）；
 * 3. 静止 / 亚米级抖动去重（移动 <1.5m 且不足 900ms 不上报），减少 BLE 写放大；
 * 4. 15 秒无定值时回调 [onSlowFix]，由上层结合星历可见卫星数输出诊断日志。
 */
class WorkoutGpsAssist(
    context: Context,
    private val onFix: (Location) -> Unit,
    private val onError: (String) -> Unit = {},
    private val onSlowFix: (String) -> Unit = {},
    private val onProviderState: (Boolean) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var manager: LocationManager? = null
    private var listener: LocationListener? = null
    private var providerReceiver: BroadcastReceiver? = null
    private var slowFixWatchdog: Runnable? = null
    private var lastDeliveredTimeMs = 0L
    private var lastLatitude = 0.0
    private var lastLongitude = 0.0
    private var hasFix = false
    private var requesting = false
    private var lastProviderState: Boolean? = null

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

            override fun onProviderEnabled(provider: String) {
                if (provider == LocationManager.GPS_PROVIDER) {
                    notifyProviderState(true)
                }
            }

            override fun onProviderDisabled(provider: String) {
                if (provider == LocationManager.GPS_PROVIDER) {
                    requesting = false
                    notifyProviderState(false)
                }
            }

            @Deprecated("API 29 起不再回调")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        thread = t
        handler = h
        manager = lm
        listener = locListener
        registerProviderReceiver(lm)
        h.post { requestUpdates() }
        scheduleSlowFixWatchdog()
    }

    /** 注销 GPS 监听并退出监听线程（幂等）。 */
    fun stop() {
        cancelSlowFixWatchdog()
        providerReceiver?.let { receiver ->
            runCatching { appContext.unregisterReceiver(receiver) }
        }
        providerReceiver = null
        val lm = manager
        val l = listener
        if (lm != null && l != null) {
            runCatching { lm.removeUpdates(l) }
        }
        listener = null
        manager = null
        handler = null
        requesting = false
        thread?.quitSafely()
        thread = null
    }

    private fun registerProviderReceiver(lm: LocationManager) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != LocationManager.PROVIDERS_CHANGED_ACTION) return
                if (listener == null) return
                val enabled = runCatching {
                    lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                }.getOrDefault(false)
                if (enabled) {
                    handler?.post { requestUpdates() }
                } else {
                    requesting = false
                    notifyProviderState(false)
                }
            }
        }
        val filter = IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION)
        val ok = runCatching {
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }.isSuccess
        if (ok) providerReceiver = receiver
    }

    /** 在监听线程上注册（或重新注册）定位请求。 */
    private fun requestUpdates() {
        val lm = manager ?: return
        val l = listener ?: return
        val h = handler ?: return
        val enabled = runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }
            .getOrDefault(false)
        if (!enabled) {
            requesting = false
            notifyProviderState(false)
            return
        }
        if (requesting) return
        val ok = runCatching {
            lm.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                UPDATE_INTERVAL_MS,
                0f,
                l,
                h.looper,
            )
        }.isSuccess
        if (!ok) {
            onError("注册 GPS 监听失败")
            return
        }
        requesting = true
        notifyProviderState(true)
        // 若系统刚更新过 GPS 点，先用新鲜缓存缩短首次握手等待。
        val now = System.currentTimeMillis()
        val last = runCatching { lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull()
        if (last != null && isUsable(last) && now - last.time in 0..SEED_MAX_AGE_MS) {
            deliver(last)
            return
        }
        // 室内/遮挡场景 GPS 长时间拿不到定值，手环会一直停在「卫星定位中」。
        // 此时用系统最近一次的融合/网络定位先握手，后续 GPS 点继续按原策略上报。
        fallbackSeed()?.let { deliver(it, allowCoarse = true) }
    }

    /**
     * 粗定位兜底：GPS 无新鲜定值时，取 10 分钟内、精度 ≤2 km 的融合/网络定位。
     * 仅用于让手环尽早进入运动轨迹状态，不参与精度门槛判定。
     */
    private fun fallbackSeed(): Location? {
        val lm = manager ?: return null
        val now = System.currentTimeMillis()
        val providers = listOf(
            LocationManager.FUSED_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
        )
        var best: Location? = null
        for (provider in providers) {
            val candidate = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (!isUsable(candidate)) continue
            if (candidate.accuracy > FALLBACK_MAX_ACCURACY_M) continue
            if (now - candidate.time !in 0..FALLBACK_SEED_MAX_AGE_MS) continue
            if (best == null || candidate.time > best.time) best = candidate
        }
        return best
    }

    /** 只在开关状态真正变化时回调，避免监听器与系统广播重复触发造成日志刷屏。 */
    private fun notifyProviderState(enabled: Boolean) {
        val previous = lastProviderState
        lastProviderState = enabled
        if (previous == enabled) return
        onProviderState(enabled)
    }

    private fun scheduleSlowFixWatchdog() {
        cancelSlowFixWatchdog()
        val h = handler ?: return
        val runnable = Runnable {
            slowFixWatchdog = null
            if (listener != null && !hasFix) {
                // 15 秒仍无卫星定值：先用粗定位兜底握手，手环不至于一直空转。
                val coarse = fallbackSeed()
                if (coarse != null) {
                    deliver(coarse, allowCoarse = true)
                }
                if (!hasFix) onSlowFix("15 秒内仍未取得手机首点定位")
            }
        }
        slowFixWatchdog = runnable
        h.postDelayed(runnable, SLOW_FIX_WATCHDOG_MS)
    }

    private fun cancelSlowFixWatchdog() {
        slowFixWatchdog?.let { runnable -> handler?.removeCallbacks(runnable) }
        slowFixWatchdog = null
    }

    private fun deliver(location: Location, allowCoarse: Boolean = false) {
        if (listener == null) return
        if (!isUsable(location)) return
        val time = location.time
        if (time <= lastDeliveredTimeMs) return
        if (!allowCoarse && !WorkoutGpsAccuracyPolicy.acceptAccuracy(location.accuracy, hasFix)) return
        if (!allowCoarse && !WorkoutGpsAccuracyPolicy.shouldDeliver(
                hasFix = hasFix,
                prevTimeMs = lastDeliveredTimeMs,
                prevLatitude = lastLatitude,
                prevLongitude = lastLongitude,
                timeMs = time,
                latitude = location.latitude,
                longitude = location.longitude,
            )
        ) {
            return
        }
        lastDeliveredTimeMs = time
        lastLatitude = location.latitude
        lastLongitude = location.longitude
        if (!hasFix) {
            hasFix = true
            cancelSlowFixWatchdog()
        }
        onFix(location)
    }

    private fun isUsable(location: Location): Boolean {
        val lat = location.latitude
        val lon = location.longitude
        if (lat.isNaN() || lon.isNaN() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return false
        if (lat == 0.0 && lon == 0.0) return false
        if (isMock(location)) return false
        if (location.accuracy.isNaN() || location.accuracy < 0f) return false
        return true
    }

    @Suppress("DEPRECATION")
    private fun isMock(location: Location): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) location.isMock else location.isFromMockProvider

    companion object {
        private const val UPDATE_INTERVAL_MS = 1000L
        private const val SEED_MAX_AGE_MS = 5_000L
        private const val SLOW_FIX_WATCHDOG_MS = 15_000L
        private const val FALLBACK_SEED_MAX_AGE_MS = 10 * 60_000L
        private const val FALLBACK_MAX_ACCURACY_M = 2_000f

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

/**
 * 首点/稳态精度门槛与静止去重策略（纯函数，便于单测）。
 *
 * 依据：手环在收到首个手机定位后才回复 0/2/2 进入运动，若首点被 100m 门槛长期过滤，
 * 手环侧表现为「GPS 定位中」长时间不结束；因此首点放宽到 300m，先建立握手，
 * 后续稳态仍按 100m 过滤，保证轨迹质量不下降。
 */
object WorkoutGpsAccuracyPolicy {

    const val FIRST_FIX_MAX_ACCURACY_M = 300f
    const val STEADY_MAX_ACCURACY_M = 100f
    const val MIN_MOVE_DISTANCE_M = 1.5
    const val MIN_DELIVER_INTERVAL_MS = 900L

    fun maxAccuracy(hasFix: Boolean): Float =
        if (hasFix) STEADY_MAX_ACCURACY_M else FIRST_FIX_MAX_ACCURACY_M

    fun acceptAccuracy(accuracyM: Float, hasFix: Boolean): Boolean =
        accuracyM.isFinite() && accuracyM in 0f..maxAccuracy(hasFix)

    fun shouldDeliver(
        hasFix: Boolean,
        prevTimeMs: Long,
        prevLatitude: Double,
        prevLongitude: Double,
        timeMs: Long,
        latitude: Double,
        longitude: Double,
    ): Boolean {
        if (!hasFix) return true
        val distance = distanceMeters(prevLatitude, prevLongitude, latitude, longitude)
        if (!distance.isFinite()) return false
        if (distance >= MIN_MOVE_DISTANCE_M) return true
        return timeMs - prevTimeMs >= MIN_DELIVER_INTERVAL_MS * 5
    }

    /** 球面距离（米），用于去重判断。 */
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * asin(sqrt(a).coerceIn(0.0, 1.0))
    }
}
