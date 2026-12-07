package cn.stickykee.nativeapp.ui.map

import android.content.Context
import com.amap.api.maps.model.LatLng
import com.amap.api.services.core.LatLonPoint
import com.amap.api.services.core.ServiceSettings
import com.amap.api.services.route.BusRouteResult
import com.amap.api.services.route.DriveRouteResult
import com.amap.api.services.route.RideRouteResult
import com.amap.api.services.route.RouteSearch
import com.amap.api.services.route.WalkRouteResult
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 路线规划交通方式（对齐 Web 端 driving/walking/riding/transfer）。 */
enum class RouteMode(val label: String) {
    DRIVE("驾车"),
    WALK("步行"),
    RIDE("骑行"),
    BUS("公交"),
}

/** 路线规划结果：points 为 GCJ-02 折线；distanceMeters 米；durationSeconds 秒。 */
data class RouteResult(
    val points: List<LatLng>,
    val distanceMeters: Float,
    val durationSeconds: Long,
)

private fun LatLonPoint.toLatLng(): LatLng = LatLng(latitude, longitude)

/**
 * 高德路线规划封装（搜索 SDK com.amap.api:search:9.7.1，复用现有 AMAP_KEY）。
 * 把 RouteSearch 的异步回调转成 suspend；起点/终点均为 GCJ-02。
 *
 * 注意（编译风险，打包机核对）：RouteSearch.OnRouteSearchListener 是 Java 接口，
 * 这里只 override 了 drive/walk/ride/bus 四个核心回调。若 9.7.1 还含
 * onMotorRouteSearched / onTruckRouteSearched 等抽象方法，需在各 object 里补充 override（方法体留空）。
 */
object RoutePlanner {

    suspend fun plan(
        context: Context,
        mode: RouteMode,
        from: LatLng,
        to: LatLng,
        city: String? = null,
    ): RouteResult {
        // 搜索 SDK 隐私合规（创建 RouteSearch 前调用）
        ServiceSettings.updatePrivacyShow(context, true, true)
        ServiceSettings.updatePrivacyAgree(context, true)
        val fromTo = RouteSearch.FromAndTo(
            LatLonPoint(from.latitude, from.longitude),
            LatLonPoint(to.latitude, to.longitude),
        )
        return when (mode) {
            RouteMode.DRIVE -> planDrive(context, fromTo)
            RouteMode.WALK -> planWalk(context, fromTo)
            RouteMode.RIDE -> planRide(context, fromTo)
            RouteMode.BUS -> {
                if (city.isNullOrBlank()) throw Exception("公交规划需要起点城市")
                planBus(context, fromTo, city)
            }
        }
    }

    private suspend fun planDrive(context: Context, fromTo: RouteSearch.FromAndTo): RouteResult =
        suspendCancellableCoroutine { cont ->
            val search = RouteSearch(context)
            search.setRouteSearchListener(object : RouteSearch.OnRouteSearchListener {
                override fun onDriveRouteSearched(res: DriveRouteResult?, rCode: Int) {
                    if (rCode == 1000 && res != null) {
                        val path = res.paths?.firstOrNull()
                        if (path == null) {
                            cont.resumeWithException(Exception("未找到可用路线"))
                        } else {
                            val pts = path.polyline?.map { it.toLatLng() } ?: emptyList()
                            cont.resume(RouteResult(pts, path.distance, path.duration))
                        }
                    } else {
                        cont.resumeWithException(Exception("驾车路线规划失败（rCode=$rCode）"))
                    }
                }
                override fun onWalkRouteSearched(res: WalkRouteResult?, rCode: Int) {}
                override fun onRideRouteSearched(res: RideRouteResult?, rCode: Int) {}
                override fun onBusRouteSearched(res: BusRouteResult?, rCode: Int) {}
            })
            search.calculateDriveRouteAsyn(
                RouteSearch.DriveRouteQuery(fromTo, RouteSearch.DRIVING_SINGLE_DEFAULT, null, null, ""),
            )
        }

    private suspend fun planWalk(context: Context, fromTo: RouteSearch.FromAndTo): RouteResult =
        suspendCancellableCoroutine { cont ->
            val search = RouteSearch(context)
            search.setRouteSearchListener(object : RouteSearch.OnRouteSearchListener {
                override fun onWalkRouteSearched(res: WalkRouteResult?, rCode: Int) {
                    if (rCode == 1000 && res != null) {
                        val path = res.paths?.firstOrNull()
                        if (path == null) {
                            cont.resumeWithException(Exception("未找到可用路线"))
                        } else {
                            val pts = path.polyline?.map { it.toLatLng() } ?: emptyList()
                            cont.resume(RouteResult(pts, path.distance, path.duration))
                        }
                    } else {
                        cont.resumeWithException(Exception("步行路线规划失败（rCode=$rCode）"))
                    }
                }
                override fun onDriveRouteSearched(res: DriveRouteResult?, rCode: Int) {}
                override fun onRideRouteSearched(res: RideRouteResult?, rCode: Int) {}
                override fun onBusRouteSearched(res: BusRouteResult?, rCode: Int) {}
            })
            search.calculateWalkRouteAsyn(RouteSearch.WalkRouteQuery(fromTo))
        }

    private suspend fun planRide(context: Context, fromTo: RouteSearch.FromAndTo): RouteResult =
        suspendCancellableCoroutine { cont ->
            val search = RouteSearch(context)
            search.setRouteSearchListener(object : RouteSearch.OnRouteSearchListener {
                override fun onRideRouteSearched(res: RideRouteResult?, rCode: Int) {
                    if (rCode == 1000 && res != null) {
                        val path = res.paths?.firstOrNull()
                        if (path == null) {
                            cont.resumeWithException(Exception("未找到可用路线"))
                        } else {
                            val pts = path.polyline?.map { it.toLatLng() } ?: emptyList()
                            cont.resume(RouteResult(pts, path.distance, path.duration))
                        }
                    } else {
                        cont.resumeWithException(Exception("骑行路线规划失败（rCode=$rCode）"))
                    }
                }
                override fun onDriveRouteSearched(res: DriveRouteResult?, rCode: Int) {}
                override fun onWalkRouteSearched(res: WalkRouteResult?, rCode: Int) {}
                override fun onBusRouteSearched(res: BusRouteResult?, rCode: Int) {}
            })
            search.calculateRideRouteAsyn(RouteSearch.RideRouteQuery(fromTo))
        }

    private suspend fun planBus(context: Context, fromTo: RouteSearch.FromAndTo, city: String): RouteResult =
        suspendCancellableCoroutine { cont ->
            val search = RouteSearch(context)
            search.setRouteSearchListener(object : RouteSearch.OnRouteSearchListener {
                override fun onBusRouteSearched(res: BusRouteResult?, rCode: Int) {
                    if (rCode == 1000 && res != null) {
                        val path = res.paths?.firstOrNull()
                        if (path == null) {
                            cont.resumeWithException(Exception("未找到可用路线"))
                            return
                        }
                        // 公交无单一 polyline：遍历 steps，拼接各段步行/公交/地铁的 polyline
                        val all = mutableListOf<LatLng>()
                        runCatching {
                            path.steps?.forEach { step ->
                                step.walk?.polyline?.let { pts -> all.addAll(pts.map { it.toLatLng() }) }
                                step.busLines?.forEach { line ->
                                    line.polyline?.let { pts -> all.addAll(pts.map { it.toLatLng() }) }
                                }
                            }
                        }
                        if (all.isEmpty()) {
                            cont.resumeWithException(Exception("未找到可用路线"))
                        } else {
                            cont.resume(RouteResult(all, path.distance, path.duration))
                        }
                    } else {
                        cont.resumeWithException(Exception("公交路线规划失败（rCode=$rCode）"))
                    }
                }
                override fun onDriveRouteSearched(res: DriveRouteResult?, rCode: Int) {}
                override fun onWalkRouteSearched(res: WalkRouteResult?, rCode: Int) {}
                override fun onRideRouteSearched(res: RideRouteResult?, rCode: Int) {}
            })
            search.calculateBusRouteAsyn(RouteSearch.BusRouteQuery(fromTo, RouteSearch.BUS_DEFAULT, city, 0))
        }
}
