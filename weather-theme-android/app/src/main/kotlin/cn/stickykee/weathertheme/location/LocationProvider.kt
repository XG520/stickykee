package cn.stickykee.weathertheme.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.abs

data class LatLon(val latitude: Double, val longitude: Double)

/**
 * 原生定位（不依赖 Google Play Services，兼容 Android 8+）：
 * 优先最近 10 分钟内的最近已知位置，其次网络定位，最后 GPS，单次修正超时自动回退。
 */
object LocationProvider {

    /** 无定位权限/定位失败时的兜底位置（上海）。 */
    val DEFAULT_LOCATION = LatLon(31.2304, 121.4737)
    const val DEFAULT_PLACE = "默认位置（上海）"

    fun hasPermission(context: Context): Boolean {
        val coarse = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val fine = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        return coarse || fine
    }

    @SuppressLint("MissingPermission")
    suspend fun locate(context: Context): LatLon? = withContext(Dispatchers.IO) {
        if (!hasPermission(context)) return@withContext null
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return@withContext null

        val providers = listOf(
            LocationManager.NETWORK_PROVIDER,
            LocationManager.GPS_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        )

        // 1) 最近已知位置里取最新的一个
        var best: Location? = null
        for (provider in providers) {
            val loc = runCatching { manager.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (best == null || loc.time > best.time) best = loc
        }
        val now = System.currentTimeMillis()
        if (best != null && abs(now - best.time) < 10 * 60 * 1000L) {
            return@withContext LatLon(best.latitude, best.longitude)
        }

        // 2) 请求一次单次定位：先网络（快），再 GPS（准）
        for (provider in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
            if (!runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)) continue
            val loc = withTimeoutOrNull(8_000L) {
                requestSingle(manager, provider)
            }
            if (loc != null) return@withContext LatLon(loc.latitude, loc.longitude)
        }

        // 3) 失败则回退到旧一点的历史位置
        if (best != null) LatLon(best.latitude, best.longitude) else null
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestSingle(manager: LocationManager, provider: String): Location? =
        suspendCancellableCoroutine { cont ->
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    manager.removeUpdates(this)
                    if (cont.isActive) cont.resume(location)
                }

                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

                override fun onProviderEnabled(provider: String) {}

                override fun onProviderDisabled(provider: String) {
                    manager.removeUpdates(this)
                    if (cont.isActive) cont.resume(null)
                }
            }
            try {
                manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            } catch (_: Exception) {
                if (cont.isActive) cont.resume(null)
                return@suspendCancellableCoroutine
            }
            cont.invokeOnCancellation {
                runCatching { manager.removeUpdates(listener) }
            }
        }
}
