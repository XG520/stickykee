package cn.stickykee.nativeapp.service

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.Locale

typealias GpsResult = (req: String, ok: Boolean, lat: Double, lng: Double, acc: Float, provider: String) -> Unit

object GpsTracker {
    private const val TAG = "GpsTracker"
    private const val LOC_REQUEST_CODE = 4201

    @Volatile
    private var pendingPermCallback: GpsResult? = null

    @Volatile
    private var watchListener: LocationListener? = null
    @Volatile
    private var locationManager: LocationManager? = null
    @Volatile
    private var gpsWatching = false

    private fun mainHandler(): Handler = Handler(Looper.getMainLooper())

    private fun hasLocPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private fun isFreshFix(loc: Location?, maxAgeMs: Long): Boolean {
        if (loc == null) return false
        try {
            val fixNanos = loc.elapsedRealtimeNanos
            if (fixNanos > 0L) {
                val ageMs = (SystemClock.elapsedRealtimeNanos() - fixNanos) / 1_000_000L
                return ageMs >= 0L && ageMs <= maxAgeMs
            }
        } catch (_: Throwable) {
        }
        val ageMs = System.currentTimeMillis() - loc.time
        return ageMs >= 0L && ageMs <= maxAgeMs
    }

    private fun isFreshGpsFix(loc: Location?): Boolean = isFreshFix(loc, 10_000L)

    private fun unwrapActivity(context: Context): Activity? {
        var c: Context = context
        while (c is android.content.ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return if (c is Activity) c else null
    }

    fun hasPermission(context: Context): Boolean {
        return try {
            hasLocPermission(context)
        } catch (e: Exception) {
            Log.e(TAG, "hasPermission error", e)
            false
        }
    }

    fun hasGps(context: Context): Boolean {
        return try {
            val hw = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS)
            hasLocPermission(context) && hw
        } catch (e: Exception) {
            Log.e(TAG, "hasGps error", e)
            false
        }
    }

    /**
     * 最近一次已知定位（可能偏旧，仅作进页面时的镜头兜底，不等新鲜定位）。
     * 无权限 / 无缓存 / 越界坐标时返回 null。
     */
    fun cachedLocation(context: Context): Location? {
        return try {
            if (!hasLocPermission(context)) return null
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (last != null && last.latitude != 0.0 && last.longitude != 0.0) last else null
        } catch (e: Exception) {
            Log.e(TAG, "cachedLocation error", e)
            null
        }
    }

    fun requestPermission(context: Context, onResult: GpsResult) {
        try {
            if (hasLocPermission(context)) {
                onResult("perm", true, 0.0, 0.0, 0f, "")
                return
            }
            val activity = unwrapActivity(context)
            if (activity == null) {
                onResult("perm", false, 0.0, 0.0, 0f, "denied")
                return
            }
            pendingPermCallback = onResult
            mainHandler().post {
                ActivityCompat.requestPermissions(
                    activity,
                    arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION),
                    LOC_REQUEST_CODE
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "requestPermission error", e)
            onResult("perm", false, 0.0, 0.0, 0f, "error")
        }
    }

    fun onRequestPermissionsResult(requestCode: Int, grantResults: IntArray) {
        if (requestCode != LOC_REQUEST_CODE) return
        val cb = pendingPermCallback ?: return
        pendingPermCallback = null
        var ok = false
        for (r in grantResults) {
            if (r == PackageManager.PERMISSION_GRANTED) {
                ok = true
                break
            }
        }
        cb("perm", ok, 0.0, 0.0, 0f, if (ok) "" else "denied")
    }

    fun gpsOnce(context: Context, req: String?, timeoutMs: Int, onResult: GpsResult) {
        val safeReq = req ?: ""
        try {
            if (!hasLocPermission(context)) {
                onResult(safeReq, false, 0.0, 0.0, 0f, "no_permission")
                return
            }
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val handler = mainHandler()
            var best: Location? = null
            var done = false
            var gotFresh = false
            var finishRef: Runnable? = null

            val listener = object : LocationListener {
                override fun onLocationChanged(loc: Location) {
                    if (!isFreshGpsFix(loc)) return
                    if (!gotFresh || loc.accuracy <= (best?.accuracy ?: Float.MAX_VALUE)) {
                        best = loc
                    }
                    gotFresh = true
                    if (best != null && best!!.accuracy <= 15f && finishRef != null) {
                        finishRef!!.run()
                    }
                }

                // API 26 上这些方法没有默认实现，必须显式实现以保证运行期安全
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }

            finishRef = Runnable {
                if (done) return@Runnable
                done = true
                // 成功后清掉尚未触发的超时回调，避免持有 Listener 直到超时
                finishRef?.let { handler.removeCallbacks(it) }
                try {
                    lm.removeUpdates(listener)
                } catch (_: Exception) {
                }
                val l = best
                if (l != null) {
                    onResult(safeReq, true, l.latitude, l.longitude, l.accuracy, l.provider ?: "gps")
                } else {
                    networkOnce(safeReq, lm, handler, onResult)
                }
            }

            handler.post {
                try {
                    lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener)
                } catch (e: SecurityException) {
                    onResult(safeReq, false, 0.0, 0.0, 0f, "no_permission")
                    return@post
                } catch (e: Exception) {
                    onResult(safeReq, false, 0.0, 0.0, 0f, "error")
                    return@post
                }
                val delay = maxOf(3000, minOf(timeoutMs, 60000)).toLong()
                handler.postDelayed(finishRef!!, delay)
            }
        } catch (e: Exception) {
            Log.e(TAG, "gpsOnce error", e)
            onResult(safeReq, false, 0.0, 0.0, 0f, "error")
        }
    }

    private fun networkOnce(req: String, lm: LocationManager, handler: Handler, onResult: GpsResult) {
        var best: Location? = null
        var done = false
        var finishRef: Runnable? = null

        val nl = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                if (!isFreshFix(loc, 120_000L)) return
                if (loc.hasAccuracy() && loc.accuracy > 100f) return
                if (best == null || loc.accuracy < best!!.accuracy) best = loc
                if (best!!.accuracy <= 100f && finishRef != null) {
                    finishRef!!.run()
                }
            }

            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }

        finishRef = Runnable {
            if (done) return@Runnable
            done = true
            finishRef?.let { handler.removeCallbacks(it) }
            try {
                lm.removeUpdates(nl)
            } catch (_: Exception) {
            }
            val l = best
            if (l != null) {
                onResult(req, true, l.latitude, l.longitude, l.accuracy, "network")
            } else {
                onResult(req, false, 0.0, 0.0, 0f, "no_fix")
            }
        }

        try {
            lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 1000L, 0f, nl)
        } catch (e: SecurityException) {
            onResult(req, false, 0.0, 0.0, 0f, "no_permission")
            return
        } catch (e: Exception) {
            onResult(req, false, 0.0, 0.0, 0f, "no_fix")
            return
        }
        handler.postDelayed(finishRef!!, 5000)
    }

    fun startWatch(context: Context, onResult: GpsResult) {
        try {
            if (!hasLocPermission(context) || gpsWatching) return
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val listener = object : LocationListener {
                override fun onLocationChanged(loc: Location) {
                    if (!isFreshGpsFix(loc)) return
                    onResult("watch", true, loc.latitude, loc.longitude, loc.accuracy, loc.provider ?: "gps")
                }

                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }
            // 先登记，避免并发重复调用注册两次；注册失败再回滚。
            // stopWatch 若在注册消息之前执行，其 removeUpdates 会排在注册之后，顺序仍正确。
            gpsWatching = true
            locationManager = lm
            watchListener = listener
            mainHandler().post {
                try {
                    lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 5f, listener)
                } catch (e: SecurityException) {
                    watchListener = null
                    locationManager = null
                    gpsWatching = false
                } catch (e: Exception) {
                    Log.e(TAG, "startWatch error", e)
                    watchListener = null
                    locationManager = null
                    gpsWatching = false
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "startWatch error", e)
            gpsWatching = false
        }
    }

    fun stopWatch() {
        try {
            if (!gpsWatching) return
            gpsWatching = false
            val listener = watchListener
            val lm = locationManager
            watchListener = null
            locationManager = null
            if (listener != null && lm != null) {
                mainHandler().post {
                    try {
                        lm.removeUpdates(listener)
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "stopWatch error", e)
        }
    }

    fun geocode(context: Context, lat: Double, lng: Double): String {
        var addr = ""
        try {
            val geo = Geocoder(context.applicationContext, Locale.CHINA)
            val list = geo.getFromLocation(lat, lng, 1)
            if (list != null && list.isNotEmpty()) {
                val a = list[0]
                addr = a.getAddressLine(0) ?: ""
                if (addr.isEmpty()) {
                    val sb = StringBuilder()
                    a.adminArea?.let { sb.append(it) }
                    a.locality?.let { sb.append(it) }
                    a.subLocality?.let { sb.append(it) }
                    a.thoroughfare?.let { sb.append(it) }
                    a.featureName?.let { sb.append(it) }
                    addr = sb.toString()
                }
            }
        } catch (_: Exception) {
        }
        return try {
            val o = JSONObject()
            o.put("ok", addr.isNotEmpty())
            o.put("address", addr)
            o.toString()
        } catch (e: Exception) {
            "{\"ok\":false,\"address\":\"\"}"
        }
    }
}