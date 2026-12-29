package cn.stickykee.nativeapp.ui.map

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.service.AvatarRepository
import cn.stickykee.nativeapp.service.GpsTracker
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkButtonStyle
import cn.stickykee.nativeapp.ui.design.SkGlassCard
import cn.stickykee.nativeapp.ui.design.SkGlassChip
import cn.stickykee.nativeapp.ui.design.SkGlassPill
import cn.stickykee.nativeapp.ui.design.SkPanelTitle
import cn.stickykee.nativeapp.ui.design.skPressable
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.CoordinateConverter
import com.amap.api.maps.MapView
import com.amap.api.maps.model.BitmapDescriptorFactory
import com.amap.api.maps.model.CameraPosition
import com.amap.api.maps.model.Circle
import com.amap.api.maps.model.CircleOptions
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.LatLngBounds
import com.amap.api.maps.model.Marker
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.MyLocationStyle
import com.amap.api.maps.model.Polyline
import com.amap.api.maps.model.PolylineOptions
import com.amap.api.services.core.ServiceSettings
import com.amap.api.services.core.LatLonPoint
import com.amap.api.services.core.PoiItem
import com.amap.api.services.poisearch.PoiResult
import com.amap.api.services.poisearch.PoiSearch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 经纬度是否为有效定位：非 0、有限值，且落在中国大陆常见经纬度范围内（剔除定位未就绪回传的 0,0 / 越界坐标）。 */
private fun isValidGeo(lat: Double, lng: Double): Boolean =
    lat.isFinite() && lng.isFinite() &&
        !(lat == 0.0 && lng == 0.0) &&
        lat in 3.0..54.0 && lng in 73.0..135.0


/** 读取打包进 Manifest 的高德 Key；占位符/空值视为未配置有效 Android Key。 */
private fun readAmapKey(context: Context): String? = runCatching {
    context.packageManager
        .getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        .metaData?.getString("com.amap.api.v2.apikey")
}.getOrNull()

/**
 * 原生高德地图页（设计文档 §8：地图显示 → 高德 Android SDK）。
 *
 * 能力：MapView 生命周期对齐、蓝点定位、指南针；
 * 家/区域标记与范围圆、人员位置标记（用户头像 / HA 实体图片 / 首字兜底）、
 * 标准 / 卫星 / 夜间图层与 3D 建筑俯视视角、交通路况；
 * 路线规划（我的位置 → 家 / 地图选点）。
 * 「足迹回放」是独立窗口 [TrackReplayScreen]，本页只提供入口，不在此地图上叠加回放。
 *
 * @param entityStore 实时实体仓库（人员/区域列表来源）。
 * @param onOpenTracks 打开独立足迹回放窗口；为 null 时隐藏入口。
 * @param apiClient   用于经后端代理加载 HA entity_picture（可选）。
 * @param instanceId  当前实例 id，配合 [apiClient] 使用。
 */
@Composable
fun MapScreen(
    entityStore: EntityStateStore? = null,
    apiClient: ApiClient? = null,
    instanceId: Long = 0L,
    onOpenTracks: (() -> Unit)? = null,
    sharedMapView: MapView? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val trackEnabled = onOpenTracks != null
    val p = LocalPalette.current
    val t = DesignTokens

    // 我的位置（高德蓝点回调，GCJ-02），路线规划起点
    var myGcj by remember { mutableStateOf<LatLng?>(null) }
    // 定位过程中的可见提示（空 = 无提示）
    var mineError by remember { mutableStateOf<String?>(null) }
    var locPermGranted by remember { mutableStateOf(GpsTracker.hasPermission(context)) }
    val locationPermissions = arrayOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )
    val locPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        locPermGranted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                locPermGranted = GpsTracker.hasPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // 待地图加载完成后应用的初始镜头落点（GCJ-02）；进页面时地图尚未布局，
    // 直接 moveCamera 会被忽略，需等 onMapLoaded 回调再归位。
    var focusTarget by remember { mutableStateOf<LatLng?>(null) }
    // 镜头版本号：每次镜头停稳自增，触发人员信息浮层按最新投影重新贴到标记上（缩放/平移后不跑偏）。
    var mapFrame by remember { mutableIntStateOf(0) }

    // 复用外部持有的 MapView（跨页面保活）；未传入时本页自建，退出即销毁。
    // 保活实例保留已加载瓦片与镜头位置，避免每次进地图重建、重拉瓦片卡顿。
    val mapView = sharedMapView ?: remember { MapView(context).apply { onCreate(null) } }
    val shared = sharedMapView != null

    // 冷启动持久化镜头：上次退出时浏览的位置（内存实例已随进程销毁，从本地恢复）
    val savedCam = remember { MapCameraPrefs.load(context) }

    // AMap 对象 + 蓝点定位（保持原逻辑）
    val amap = remember(mapView) {
        mapView.map.apply {
            // 复用保活实例：清掉上一次遗留的标记 / 覆盖物，下面的 LaunchedEffect 按当前实体重建
            if (shared) runCatching { clear() }
            setOnMapLoadedListener {
                // 优先恢复上次镜头位置；无历史镜头时再用待定位落点归位
                savedCam?.let { cam ->
                    runCatching {
                        moveCamera(CameraUpdateFactory.newCameraPosition(cam))
                    }
                } ?: focusTarget?.let { t ->
                    runCatching { moveCamera(CameraUpdateFactory.newLatLngZoom(t, 15f)) }
                }
            }
            // 手势 / 缩放停稳后落盘镜头位置；只更新这一份状态，不重建地图
            setOnCameraChangeListener(object : AMap.OnCameraChangeListener {
                override fun onCameraChange(position: CameraPosition) {}
                override fun onCameraChangeFinish(position: CameraPosition) {
                    runCatching { MapCameraPrefs.save(context, position) }
                    mapFrame++
                }
            })
            myLocationStyle = MyLocationStyle().apply {
                // 只定位一次并居中，之后不再跟随蓝点抢占镜头：
                // LOCATION_TYPE_LOCATION_ROTATE / FOLLOW 会在每次定位回调把镜头锁回我的位置，
                // 导致点「回到家」「全览」「定位到 TA」或轨迹视野适配后又被自动拉回当前位置。
                myLocationType(MyLocationStyle.LOCATION_TYPE_LOCATE)
                radiusFillColor(0x3000B4DB)
                strokeColor(0x00000000)
            }
            // SDK 自带定位按钮固定在右下，会与右下工具组重叠：关闭后由工具组提供「回到我的位置」
            uiSettings.isMyLocationButtonEnabled = false
            uiSettings.isZoomControlsEnabled = false
            uiSettings.isCompassEnabled = true
            isMyLocationEnabled = locPermGranted
            // 蓝点定位回调：缓存我的位置（GCJ-02）作路线规划起点。
            // 定位未就绪 / 鉴权异常时可能回传 0,0 或越界坐标，必须过滤，否则点「回到我的位置」会飞到海上。
            setOnMyLocationChangeListener { loc ->
                if (loc == null) return@setOnMyLocationChangeListener
                if (!isValidGeo(loc.latitude, loc.longitude)) {
                    Log.w("MapScreen", "忽略无效蓝点定位: ${loc.latitude},${loc.longitude}")
                    return@setOnMyLocationChangeListener
                }
                myGcj = LatLng(loc.latitude, loc.longitude)
                Log.i("MapScreen", "蓝点定位: ${loc.latitude},${loc.longitude}, acc=${loc.accuracy}")
            }
        }
    }

    LaunchedEffect(locPermGranted) {
        runCatching { amap.isMyLocationEnabled = locPermGranted }
    }

    // WGS-84 → GCJ-02 转换器（复用实例）
    val converter = remember { CoordinateConverter(context).from(CoordinateConverter.CoordType.GPS) }
    fun toGcj(lat: Double, lng: Double): LatLng = converter.coord(LatLng(lat, lng)).convert()

    // 进页面主动预热一次系统定位，填充我的位置（蓝点回调迟迟不来时也有兜底起点）。
    // 系统 LocationManager 返回 WGS-84，必须经 toGcj 转 GCJ-02 再上高德底图。
    LaunchedEffect(Unit) {
        if (!locPermGranted) locPermLauncher.launch(locationPermissions)
    }
    LaunchedEffect(locPermGranted, myGcj) {
        if (!locPermGranted || myGcj != null) return@LaunchedEffect
        // 先用最近一次已知定位兜底镜头，再拉一次新鲜定位，避免等不到 GPS 时一直停在默认城市。
        GpsTracker.cachedLocation(context)?.let { last ->
            if (isValidGeo(last.latitude, last.longitude)) {
                myGcj = toGcj(last.latitude, last.longitude)
            }
        }
        GpsTracker.gpsOnce(context, "warmup", 10_000) { _, ok, lat, lng, _, _ ->
            if (ok && isValidGeo(lat, lng)) {
                myGcj = toGcj(lat, lng)
                Log.i("MapScreen", "预热系统定位: $lat,$lng")
            }
        }
    }

    DisposableEffect(mapView) {
        mapView.onResume()
        onDispose {
            // 退出前落盘当前镜头，冷启动可直接恢复；叠加层随标记增量重建
            runCatching { MapCameraPrefs.save(context, amap.cameraPosition) }
            mapView.onPause()
            // 保活实例不在这里销毁，由持有方统一释放；仅本页自建的回退视图随页面销毁。
            if (!shared) runCatching { mapView.onDestroy() }
        }
    }

    // 人员 / 家·区域标记：从实时实体表解析（口径与 Web 端 usePersonMarkers / useZones 一致）。
    // avatars 作为重组键：上传头像或资料刷新后，标记图标随之重算。
    val entityStates = if (entityStore != null) {
        entityStore.states.collectAsState().value
    } else {
        emptyMap()
    }
    val avatars by AvatarRepository.avatars.collectAsState()
    val persons = remember(entityStates, avatars) {
        MapEntities.parsePersons(entityStates.values) { AvatarRepository.avatarForEntity(it) }
    }
    val zones = remember(entityStates) { MapEntities.parseZones(entityStates.values) }
    val homeZoneMark = remember(zones) { MapEntities.homeZone(zones) }
    var selectedPerson by remember { mutableStateOf<PersonMark?>(null) }

    // 图层 / 3D 视角状态
    var style by remember { mutableStateOf(MapViewStyle()) }
    var layerPanelOpen by remember { mutableStateOf(false) }


    // ---- 路线规划状态 ----
    var routeMode by remember { mutableStateOf(RouteMode.DRIVE) }
    var routePanelOpen by remember { mutableStateOf(false) }
    var routeLoading by remember { mutableStateOf(false) }
    var routeError by remember { mutableStateOf<String?>(null) }
    var routeSummary by remember { mutableStateOf("") }
    var routePolyline by remember { mutableStateOf<Polyline?>(null) }
    var endPt by remember { mutableStateOf<LatLng?>(null) }   // 选定终点（GCJ-02）；null 时回落家
    var endMarker by remember { mutableStateOf<Marker?>(null) }
    var endName by remember { mutableStateOf("") }              // 终点名称（家人 / POI / 选点）
    var pickEnd by remember { mutableStateOf(false) }
    var destMenuOpen by remember { mutableStateOf(false) }
    var poiQuery by remember { mutableStateOf("") }
    var poiResults by remember { mutableStateOf<List<PoiItem>>(emptyList()) }
    var poiSearching by remember { mutableStateOf(false) }
    var poiError by remember { mutableStateOf<String?>(null) }

    // 家的位置：zone.home（或其它 zone 兜底）attributes（WGS-84）→ GCJ-02
    val homeGcj = remember(homeZoneMark) {
        homeZoneMark?.let { toGcj(it.lat, it.lng) }
    }
    // 首个可用的当前位置标记（person / device_tracker / 位置传感器），WGS-84 → GCJ-02
    val firstPersonGcj = remember(persons) {
        persons.firstOrNull { isValidGeo(it.lat, it.lng) }?.let { toGcj(it.lat, it.lng) }
    }
    // 终点下拉里可选的家人 / 设备（仅带有效坐标）
    val routePersons = remember(persons) { persons.filter { isValidGeo(it.lat, it.lng) } }
    // 当前终点展示名：选定名优先，否则回落到家
    val effectiveEndLabel = endName.ifBlank { homeZoneMark?.name ?: "家" }
    // 首次拿到有效落点时归位一次：系统 GPS 当前位置 → HA 人员/传感器位置 → 家；
    // 否则会一直停在高德默认的北京。只自动归位一次，之后用户手动平移 / 点标记不被抢镜头。
    var focused by remember { mutableStateOf(savedCam != null) }
    LaunchedEffect(myGcj, firstPersonGcj, homeGcj) {
        if (focused) return@LaunchedEffect
        // 有历史镜头位置时不自动跳当前位置，保留上次浏览视野
        if (savedCam != null) { focused = true; return@LaunchedEffect }
        val target = myGcj ?: firstPersonGcj ?: homeGcj ?: return@LaunchedEffect
        if (!isValidGeo(target.latitude, target.longitude)) return@LaunchedEffect
        focused = true
        focusTarget = target
        // 地图已布局则立即归位；未布局时由 onMapLoaded 回调应用 focusTarget。
        runCatching { amap.moveCamera(CameraUpdateFactory.newLatLngZoom(target, 15f)) }
    }

    fun clearRoute() {
        runCatching { routePolyline?.remove() }; routePolyline = null
        routeSummary = ""
    }

    // 选定终点（家人 / 设备 / POI 搜索结果）：落标记、清旧路线、镜头归位。
    fun applyDestination(point: LatLng, label: String) {
        endPt = point
        endName = label
        pickEnd = false
        clearRoute()
        runCatching { endMarker?.remove() }
        endMarker = amap.addMarker(
            MarkerOptions().position(point).title(label)
                .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_GREEN)),
        )
        runCatching { amap.animateCamera(CameraUpdateFactory.newLatLngZoom(point, 15f)) }
    }

    // 回到默认终点（家 zone.home）。
    fun resetDestinationHome() {
        endPt = null
        endName = ""
        pickEnd = false
        clearRoute()
        runCatching { endMarker?.remove() }
        endMarker = null
    }

    // POI 关键字搜索：以当前位置为圆心就近排序；结果点选后写为终点。
    fun runPoiSearch() {
        val kw = poiQuery.trim()
        if (kw.isEmpty()) return
        poiSearching = true
        poiError = null
        poiResults = emptyList()
        runCatching {
            ServiceSettings.updatePrivacyShow(context, true, true)
            ServiceSettings.updatePrivacyAgree(context, true)
            val query = PoiSearch.Query(kw, "", "")
            myGcj?.let { query.setLocation(LatLonPoint(it.latitude, it.longitude)) }
            query.setDistanceSort(true)
            val search = PoiSearch(context, query)
            search.setOnPoiSearchListener(object : PoiSearch.OnPoiSearchListener {
                override fun onPoiSearched(result: PoiResult?, rCode: Int) {
                    poiSearching = false
                    if (rCode == 1000 && result != null) {
                        poiResults = result.pois ?: emptyList()
                    } else {
                        poiError = "地点搜索失败（rCode=$rCode）"
                    }
                }
                override fun onPoiItemSearched(item: PoiItem?, rCode: Int) {}
            })
            search.searchPOIAsyn()
        }.onFailure {
            poiSearching = false
            poiError = it.message ?: "地点搜索失败"
        }
    }

    fun planRoute() {
        val fromP = myGcj ?: run { routeError = "无法获取当前位置（请开启定位权限）"; return }
        val toP = endPt ?: homeGcj ?: run { routeError = "没有可用的终点（请地图选点或配置家 zone.home）"; return }
        routeLoading = true; routeError = null
        scope.launch {
            try {
                val r = RoutePlanner.plan(context, routeMode, fromP, toP, null)
                clearRoute()
                routePolyline = amap.addPolyline(
                    PolylineOptions().addAll(r.points)
                        .color(android.graphics.Color.rgb(0x1a, 0x73, 0xe8)).width(8f).zIndex(20f),
                )
                routeSummary = "${routeMode.label}：${"%.1f".format(r.distanceMeters / 1000)} 公里 · 约 ${r.durationSeconds / 60 + 1} 分钟"
                if (r.points.size > 1) {
                    val b = LatLngBounds.Builder().apply { r.points.forEach { include(it) } }.build()
                    runCatching { amap.animateCamera(CameraUpdateFactory.newLatLngBounds(b, 120)) }
                }
            } catch (e: Exception) {
                val key = readAmapKey(context)
                routeError = if (key.isNullOrBlank() || key == "placeholder-for-local-compile") {
                    "未配置有效高德 Key，App 内无法规划路线；可点「开始导航」调起手机地图"
                } else {
                    e.message ?: "路线规划失败"
                }
            } finally {
                routeLoading = false
            }
        }
    }

    // 未配置有效高德 Key 时，兜底调起手机上已装的第三方地图 App（高德 → 百度 → 系统 geo）。
    // 坐标均为 GCJ-02；高德 dev=0、百度 coord_type=gcj02。
    fun launchExternalNavi(to: LatLng, toName: String) {
        val amapT = when (routeMode) {
            RouteMode.WALK -> "2"
            RouteMode.RIDE -> "3"
            else -> "0"
        }
        val baiduMode = when (routeMode) {
            RouteMode.WALK -> "walking"
            RouteMode.RIDE -> "riding"
            else -> "driving"
        }
        fun resolve(intent: Intent): Boolean = runCatching {
            intent.resolveActivity(context.packageManager) != null
        }.getOrDefault(false)

        // 高德地图 App
        val amapUri = Uri.parse("androidamap://route/plan/").buildUpon().apply {
            appendQueryParameter("sourceApplication", "stickykee")
            appendQueryParameter("dev", "0")
            appendQueryParameter("t", amapT)
            myGcj?.let {
                appendQueryParameter("slat", it.latitude.toString())
                appendQueryParameter("slon", it.longitude.toString())
                appendQueryParameter("sname", "我的位置")
            }
            appendQueryParameter("dlat", to.latitude.toString())
            appendQueryParameter("dlon", to.longitude.toString())
            appendQueryParameter("dname", toName.ifBlank { "目的地" })
        }.build()
        val amapIntent = Intent(Intent.ACTION_VIEW, amapUri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (resolve(amapIntent)) {
            runCatching { context.startActivity(amapIntent) }.onFailure {
                routeError = "高德地图拉起失败：${it.message ?: it.javaClass.simpleName}"
            }
            return
        }

        // 百度地图 App
        val origin = myGcj?.let { "latlng:${it.latitude},${it.longitude}|name:我的位置" } ?: "latlng:${to.latitude},${to.longitude}|name:我的位置"
        val dest = "latlng:${to.latitude},${to.longitude}|name:${toName.ifBlank { "目的地" }}"
        val baiduUri = Uri.parse("baidumap://map/direction").buildUpon().apply {
            appendQueryParameter("coord_type", "gcj02")
            appendQueryParameter("src", "stickykee")
            appendQueryParameter("mode", baiduMode)
            appendQueryParameter("origin", origin)
            appendQueryParameter("destination", dest)
        }.build()
        val baiduIntent = Intent(Intent.ACTION_VIEW, baiduUri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (resolve(baiduIntent)) {
            runCatching { context.startActivity(baiduIntent) }.onFailure {
                routeError = "百度地图拉起失败：${it.message ?: it.javaClass.simpleName}"
            }
            return
        }

        // 系统 geo 兜底
        val geoUri = Uri.parse("geo:${to.latitude},${to.longitude}?q=${to.latitude},${to.longitude}($toName)")
        val geoIntent = Intent(Intent.ACTION_VIEW, geoUri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (resolve(geoIntent)) {
            runCatching { context.startActivity(geoIntent) }.onFailure {
                routeError = "地图拉起失败：${it.message ?: it.javaClass.simpleName}"
            }
        } else {
            routeError = "手机上未找到可用于导航的地图应用"
        }
    }

    // 拉起导航：本包不含内置导航引擎，统一调起系统已装地图 App 完成导航（外部跳转兜底）。
    fun startNavi() {
        val end = endPt ?: homeGcj ?: run {
            routeError = "没有可用的终点（请地图选点或配置家 zone.home）"
            return
        }
        launchExternalNavi(end, effectiveEndLabel)
    }

    // ---- 家 / 区域 / 人员标记（实时实体推送时增量同步，不重建 MapView） ----
    val personMarkers = remember { mutableMapOf<String, Marker>() }
    val personIconKeys = remember { mutableMapOf<String, String>() }
    val zoneMarkers = remember { mutableListOf<Marker>() }
    val zoneCircles = remember { mutableListOf<Circle>() }

    fun personSnippet(pm: PersonMark): String = buildString {
        append(pm.stateLabel)
        // location 兜底会回退到 HA 原始 state（home / not_home / unknown …），这类占位串不上屏
        val loc = pm.location
        val rawState = loc.equals("home", true) || loc.equals("not_home", true) ||
            loc.equals("away", true) || loc.equals("unknown", true) || loc.equals("unavailable", true)
        if (loc.isNotBlank() && loc != pm.stateLabel && !rawState) append(" · ").append(loc)
        pm.accuracy?.let { append(" · 精度 ").append(it.toInt()).append(" 米") }
    }

    // 区域标记 + 家的范围圆（与 HA zone 的 radius 一致）
    LaunchedEffect(zones) {
        zoneMarkers.forEach { runCatching { it.remove() } }; zoneMarkers.clear()
        zoneCircles.forEach { runCatching { it.remove() } }; zoneCircles.clear()
        zones.forEach { z ->
            val c = toGcj(z.lat, z.lng)
            val stroke = if (z.isHome) 0xFFF59E0B.toInt() else 0xFF38BDF8.toInt()
            val fill = if (z.isHome) 0x22F59E0B.toInt() else 0x2238BDF8.toInt()
            runCatching {
                zoneCircles.add(
                    amap.addCircle(
                        CircleOptions().center(c).radius(z.radius)
                            .strokeWidth(2f).strokeColor(stroke).fillColor(fill).zIndex(1f),
                    ),
                )
            }
            runCatching {
                zoneMarkers.add(
                    amap.addMarker(
                        MarkerOptions().position(c).anchor(0.5f, 0.5f)
                            .icon(if (z.isHome) MapMarkerIcons.homeZone() else MapMarkerIcons.zone(z.name))
                            .title(z.name).snippet("范围 ${z.radius.toInt()} 米").zIndex(5f),
                    ).apply { setObject("zone:" + z.entityId) },
                )
            }
        }
    }

    // 人员标记：位置随实体增量帧更新；头像异步解码/加载后替换图标（首字兜底先上屏）
    LaunchedEffect(persons, avatars) {
        val keep = persons.map { it.entityId }.toSet()
        val iter = personMarkers.entries.iterator()
        while (iter.hasNext()) {
            val e = iter.next()
            if (e.key !in keep) {
                runCatching { e.value.remove() }
                iter.remove()
                personIconKeys.remove(e.key)
            }
        }
        persons.forEach { pm ->
            val pos = toGcj(pm.lat, pm.lng)
            val existing = personMarkers[pm.entityId]
            if (existing == null) {
                runCatching {
                    personMarkers[pm.entityId] = amap.addMarker(
                        MarkerOptions().position(pos).anchor(0.5f, 0.5f)
                            .icon(MapMarkerIcons.person(pm.name, pm.home))
                            .title(pm.name).snippet(personSnippet(pm)).zIndex(12f),
                    ).apply { setObject("person:" + pm.entityId) }
                }
            } else {
                runCatching {
                    existing.position = pos
                    existing.title = pm.name
                    existing.snippet = personSnippet(pm)
                }
            }
        }
        persons.forEach { pm ->
            val key = pm.avatar.ifBlank { pm.picture }
            val iconKey = "$key|${pm.home}"
            if (key.isEmpty() || personIconKeys[pm.entityId] == iconKey) return@forEach
            launch {
                val bm = if (pm.avatar.isNotEmpty()) {
                    withContext(Dispatchers.IO) { AvatarRepository.decode(pm.avatar) }
                } else if (apiClient != null) {
                    MapMarkerIcons.loadEntityPicture(apiClient, instanceId, pm.entityId)
                } else null
                if (bm != null) {
                    runCatching {
                        personMarkers[pm.entityId]?.setIcon(MapMarkerIcons.person(pm.name, pm.home, key, bm))
                    }
                    personIconKeys[pm.entityId] = iconKey
                }
            }
        }
    }

    // 图层 / 3D 视角：地图类型、3D 建筑、俯仰角、路况、手势
    LaunchedEffect(style) {
        amap.mapType = when (style.layer) {
            MapLayer.Normal -> AMap.MAP_TYPE_NORMAL
            MapLayer.Satellite -> AMap.MAP_TYPE_SATELLITE
            MapLayer.Night -> AMap.MAP_TYPE_NIGHT
        }
        runCatching { amap.showBuildings(style.buildings3D) }
        runCatching { amap.setTrafficEnabled(style.traffic) }
        amap.uiSettings.isTiltGesturesEnabled = true
        amap.uiSettings.isRotateGesturesEnabled = true
        val cp = runCatching { amap.cameraPosition }.getOrNull() ?: return@LaunchedEffect
        // 初始落点尚未应用时，避免按默认北京位重设镜头。
        val baseTarget = focusTarget ?: cp.target
        runCatching {
            amap.moveCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition(baseTarget, cp.zoom, style.tilt, MapLayers.normalizeBearing(cp.bearing)),
                ),
            )
        }
    }

    // 点击标记展示人员/区域信息：人员点击消费事件（return true），由锚定在标记位置的
    // 信息浮层承接，不再叠一层高德老式白色 InfoWindow；切换点击其他人员自动更新浮层内容。
    // 点到家/区域等非人员标记时收起浮层并返回 false，继续走系统气泡显示范围。
    DisposableEffect(persons) {
        amap.setOnMarkerClickListener { m ->
            val tag = m.getObject() as? String
            if (tag != null && tag.startsWith("person:")) {
                selectedPerson = persons.firstOrNull { tag == "person:" + it.entityId }
                true
            } else {
                selectedPerson = null
                false
            }
        }
        onDispose { amap.setOnMarkerClickListener(null) }
    }

    fun focusHome() {
        val c = homeGcj ?: return
        runCatching { amap.animateCamera(CameraUpdateFactory.newLatLngZoom(c, 16f)) }
    }

    fun focusMine() {
        if (!locPermGranted) {
            mineError = "需要定位权限"
            locPermLauncher.launch(locationPermissions)
            return
        }
        val cur = myGcj
        if (cur != null && isValidGeo(cur.latitude, cur.longitude)) {
            mineError = null
            runCatching { amap.animateCamera(CameraUpdateFactory.newLatLngZoom(cur, 16f)) }
            return
        }
        // 蓝点尚未回传或坐标无效：主动通过系统定位拉一次当前位置（WGS-84 → GCJ-02）
        mineError = "正在获取当前位置…"
        GpsTracker.gpsOnce(context, "mine", 10_000) { _, ok, lat, lng, _, _ ->
            if (ok && isValidGeo(lat, lng)) {
                val c = toGcj(lat, lng)
                myGcj = c
                mineError = null
                runCatching { amap.animateCamera(CameraUpdateFactory.newLatLngZoom(c, 16f)) }
            } else {
                mineError = "暂未获取到定位，请检查定位权限与位置开关"
            }
        }
    }

    fun overview() {
        val all = buildList {
            homeGcj?.let { add(it) }
            persons.forEach { add(toGcj(it.lat, it.lng)) }
            myGcj?.let { add(it) }
        }
        if (all.isEmpty()) return
        if (all.size == 1) {
            runCatching { amap.animateCamera(CameraUpdateFactory.newLatLngZoom(all.first(), 16f)) }
        } else {
            val b = LatLngBounds.Builder().apply { all.forEach { include(it) } }.build()
            runCatching { amap.animateCamera(CameraUpdateFactory.newLatLngBounds(b, 140)) }
        }
    }

    // 点击地图空白处：收起人员信息浮层（点卡片外任意地图区域即关闭）；选点模式下同时把该点设为终点并自动规划
    DisposableEffect(pickEnd) {
        amap.setOnMapClickListener { ll ->
            selectedPerson = null
            if (pickEnd) {
                endPt = ll
                endName = "地图选点"
                runCatching { endMarker?.remove() }
                endMarker = amap.addMarker(
                    MarkerOptions().position(ll).title("终点")
                        .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_GREEN)),
                )
                pickEnd = false
                planRoute()
            }
        }
        onDispose { amap.setOnMapClickListener(null) }
    }

    // 两个底部面板互斥，避免叠在一起挤压地图
    fun togglePanel(which: String) {
        when (which) {
            "route" -> { routePanelOpen = !routePanelOpen; layerPanelOpen = false }
            "layer" -> { layerPanelOpen = !layerPanelOpen; routePanelOpen = false }
        }
    }

    Box(Modifier.fillMaxSize()) {
        // 浮层几何：先按屏幕占比定宽，再让出右侧工具栏与底部安全区，最后封顶 ——
        // 顺序不能反：padding 在前会把卡片内容宽度吃掉，胶囊会被切掉半边
        // 右侧让位 += 工具条右移量，避开系统返回手势的热区
        val toolbarEndInset = 24.dp
        val toolbarWidth = 46.dp
        val panelCardModifier = Modifier
            .align(Alignment.BottomEnd)
            .fillMaxWidth(0.88f)
            .padding(end = toolbarEndInset + toolbarWidth + t.space2, bottom = t.space3)
            .widthIn(max = 286.dp)
            .navigationBarsPadding()

        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        // 顶部渐变遮罩：底图是浅色的，遮一层暗角让状态栏图标与顶部胶囊始终可读
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.28f),
                        0.6f to Color.Black.copy(alpha = 0.12f),
                        1f to Color.Transparent,
                    ),
                )
                .statusBarsPadding()
                .height(42.dp),
        )

        // 顶部摘要：复用 HA zone 展示家的范围，在家人数直接取 HA 实体原生 state。
        // 不在此处按本机坐标与 zone.radius 自行判定是否在家（围栏判定由 HA 完成）。
        // 点击整颗胶囊回到全览视角（家 + 家人 + 我），尾部「全览」提示可点。
        if (persons.isNotEmpty() || homeZoneMark != null) {
            SkGlassPill(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = t.space3, top = t.space3)
                    .skPressable(scaleTo = 0.97f, onClick = { overview() }),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Home,
                    contentDescription = null,
                    tint = p.accentInk,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = buildString {
                        homeZoneMark?.let { hz -> append(hz.name) }
                        if (persons.isNotEmpty()) {
                            if (isNotEmpty()) append(" · ")
                            append("在家 ").append(MapEntities.homeCount(persons)).append("/").append(persons.size)
                        }
                    },
                    style = t.fontSM.copy(color = p.textHi),
                    modifier = Modifier.padding(start = 6.dp).widthIn(max = 220.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(
                    Modifier
                        .padding(start = 8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(p.accent.copy(alpha = 0.20f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "全览",
                        style = t.fontXS.copy(color = p.accentInk),
                        maxLines = 1,
                    )
                }
            }
        }

        // 定位过程提示（居中在顶部胶囊下方，不遮挡地图主体）
        mineError?.let { msg ->
            SkGlassPill(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = t.space3, top = 72.dp),
            ) {
                Text(
                    text = msg,
                    style = t.fontSM.copy(color = if (msg.startsWith("暂未")) p.err else p.accentInk),
                )
            }
        }

        // 右下工具条：足迹回放 / 路线规划 / 图层与 3D / 回到家 / 回到我的位置
        // 合并成一根竖向玻璃工具条（卡片底 + 细描边 + 柔阴影），替代原来五颗各自漂浮的深灰圆点；
        // 整体左移 24dp 避开系统返回手势热区，我的位置用主色实心圆强调为主操作。
        MapToolBar(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = toolbarEndInset, bottom = t.space3),
        ) {
            if (trackEnabled) {
                MapToolButton(
                    icon = Icons.Outlined.Timeline,
                    contentDescription = "足迹回放",
                    onClick = { onOpenTracks?.invoke() },
                )
                MapToolDivider()
            }
            MapToolButton(
                icon = if (routePanelOpen) Icons.Outlined.Close else Icons.Outlined.Place,
                contentDescription = if (routePanelOpen) "关闭路线" else "路线规划",
                onClick = { togglePanel("route") },
                active = routePanelOpen,
            )
            MapToolDivider()
            MapToolButton(
                icon = if (layerPanelOpen) Icons.Outlined.Close else Icons.Outlined.ViewInAr,
                contentDescription = if (layerPanelOpen) "关闭图层" else "图层与 3D",
                onClick = { togglePanel("layer") },
                active = layerPanelOpen,
            )
            MapToolDivider()
            MapToolButton(
                icon = Icons.Outlined.Home,
                contentDescription = "回到家的位置",
                onClick = { focusHome() },
            )
            MapToolDivider()
            MapToolButton(
                icon = Icons.Outlined.MyLocation,
                contentDescription = "回到我的位置",
                onClick = { focusMine() },
                primary = true,
            )
        }

        // 路线规划：磨砂玻璃面板（半透卡片 + 高度封顶 + 内部滚动），保证文字永远有底可依
        if (routePanelOpen) {
            SkGlassCard(modifier = panelCardModifier) {
                SkPanelTitle("路线规划")
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(t.space2),
                ) {
                    // 方式选择：三等分（不做横向滚动，避免第三项被面板边缘裁掉）
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        listOf(RouteMode.DRIVE, RouteMode.WALK, RouteMode.RIDE).forEach { m ->
                            SkGlassChip(
                                text = m.label,
                                selected = routeMode == m,
                                onClick = { routeMode = m },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    // 终点下拉：家 + 家人 / 设备当前位置
                    Column(verticalArrangement = Arrangement.spacedBy(t.space1)) {
                        Row(
                            Modifier.fillMaxWidth().height(46.dp)
                                .clip(RoundedCornerShape(t.radiusChip))
                                .background(p.bgGlass1)
                                .padding(horizontal = t.space2)
                                .skPressable { destMenuOpen = !destMenuOpen },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(t.space1),
                        ) {
                            Icon(Icons.Outlined.Place, null, tint = p.textMid, modifier = Modifier.size(18.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                                Text("终点", style = t.fontXS.copy(color = p.textLow), maxLines = 1)
                                Text(
                                    effectiveEndLabel,
                                    style = t.fontSM.copy(color = p.textHi),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(
                                Icons.Outlined.ChevronLeft, null, tint = p.textMid,
                                modifier = Modifier.size(18.dp).rotate(180f),
                            )
                        }

                        if (destMenuOpen) {
                            DestOptionRow(
                                icon = Icons.Outlined.Home,
                                title = homeZoneMark?.name ?: "家",
                                subtitle = "默认终点",
                                selected = endPt == null,
                                onClick = { resetDestinationHome(); destMenuOpen = false },
                            )
                            routePersons.forEach { pm ->
                                DestOptionRow(
                                    icon = Icons.Outlined.Person,
                                    title = pm.name,
                                    subtitle = personSnippet(pm),
                                    selected = endPt != null && endName == pm.name,
                                    onClick = {
                                        applyDestination(toGcj(pm.lat, pm.lng), pm.name)
                                        destMenuOpen = false
                                    },
                                )
                            }
                        }
                    }

                    // 地点搜索（POI，就近排序）
                    Row(
                        Modifier.fillMaxWidth().height(44.dp)
                            .clip(RoundedCornerShape(t.radiusChip))
                            .background(p.bgGlass1)
                            .padding(horizontal = t.space2),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(t.space1),
                    ) {
                        Icon(Icons.Outlined.Search, null, tint = p.textLow, modifier = Modifier.size(16.dp))
                        BasicTextField(
                            value = poiQuery,
                            onValueChange = { poiQuery = it },
                            textStyle = t.fontMD.copy(color = p.textHi),
                            singleLine = true,
                            cursorBrush = SolidColor(p.accentInk),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            modifier = Modifier.weight(1f),
                            decorationBox = { inner ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (poiQuery.isEmpty()) {
                                        Text(
                                            "搜索地点，如加油站、超市",
                                            style = t.fontMD.copy(color = p.textLow),
                                            maxLines = 1,
                                        )
                                    }
                                    inner()
                                }
                            },
                        )
                        if (poiQuery.isNotEmpty()) {
                            Box(
                                modifier = Modifier.size(20.dp).clip(CircleShape)
                                    .background(p.bgGlass2)
                                    .skPressable { poiQuery = ""; poiResults = emptyList() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Outlined.Close, "清空", tint = p.textMid, modifier = Modifier.size(12.dp))
                            }
                        } else {
                            Icon(
                                Icons.Outlined.Search, "搜索", tint = p.accentInk,
                                modifier = Modifier.size(16.dp).skPressable { runPoiSearch() },
                            )
                        }
                    }

                    if (poiSearching) {
                        Text("搜索中…", style = t.fontSM.copy(color = p.textMid))
                    }
                    poiError?.let { Text(it, style = t.fontSM.copy(color = p.err)) }

                    poiResults.take(6).forEach { item ->
                        val lp = item.latLonPoint ?: return@forEach
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(t.radiusChip))
                                .background(p.bgGlass1)
                                .padding(horizontal = t.space2, vertical = t.space1)
                                .skPressable {
                                    applyDestination(
                                        LatLng(lp.latitude, lp.longitude),
                                        item.title ?: item.poiId ?: "地点",
                                    )
                                    poiResults = emptyList()
                                    poiQuery = ""
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(t.space1),
                        ) {
                            Icon(Icons.Outlined.Place, null, tint = p.textLow, modifier = Modifier.size(16.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    item.title ?: "地点",
                                    style = t.fontSM.copy(color = p.textHi),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    item.snippet ?: "",
                                    style = t.fontXS.copy(color = p.textLow),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    if (pickEnd) {
                        Text(text = "请点击地图选择终点…", style = t.fontSM.copy(color = p.accentInk))
                    }
                    SkButton(
                        text = if (pickEnd) "取消选点" else "地图选点",
                        style = SkButtonStyle.Secondary,
                        onClick = { pickEnd = !pickEnd },
                        fillWidth = true,
                    )
                    SkButton(
                        text = if (routeLoading) "规划中…" else "开始规划",
                        onClick = { planRoute() },
                        enabled = !routeLoading,
                        loading = routeLoading,
                        fillWidth = true,
                    )

                    if (routeSummary.isNotEmpty()) {
                        Text(text = routeSummary, style = t.fontSM.copy(color = p.accentInk))
                    }
                    routeError?.let { err ->
                        Text(text = err, style = t.fontSM.copy(color = p.err))
                    }
                    if (endPt != null || homeGcj != null) {
                        SkButton(
                            text = "开始导航",
                            // 未出路线前降级为次按钮，避免和「开始规划」两个主色大按钮抢焦点
                            style = if (routeSummary.isNotEmpty()) SkButtonStyle.Primary else SkButtonStyle.Secondary,
                            onClick = { startNavi() },
                            fillWidth = true,
                        )
                    }
                    if (routeSummary.isNotEmpty() || routePolyline != null) {
                        SkButton(
                            text = "清除路线",
                            style = SkButtonStyle.Ghost,
                            onClick = { clearRoute() },
                            fillWidth = true,
                        )
                    }
                }
            }
        }

        // 图层 / 3D：标准·卫星·夜间、3D 建筑、实时路况、俯仰角、镜头操作
        if (layerPanelOpen) {
            SkGlassCard(modifier = panelCardModifier) {
                SkPanelTitle("图层与 3D")
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(t.space2),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        listOf(MapLayer.Normal, MapLayer.Satellite, MapLayer.Night).forEach { layer ->
                            SkGlassChip(
                                text = layer.label,
                                selected = style.layer == layer,
                                onClick = { style = MapLayers.withLayer(style, layer) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        SkGlassChip(
                            text = "3D 建筑",
                            selected = style.is3D,
                            onClick = { style = MapLayers.with3D(style, !style.is3D) },
                            modifier = Modifier.weight(1f),
                        )
                        SkGlassChip(
                            text = "实时路况",
                            selected = style.traffic,
                            onClick = { style = style.copy(traffic = !style.traffic) },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Text(
                        text = "俯仰角 ${style.tilt.toInt()}° · 双指下滑可调",
                        style = t.fontXS.copy(color = p.textMid),
                    )
                    Slider(
                        value = style.tilt,
                        onValueChange = { style = MapLayers.withTilt(style, it) },
                        valueRange = MAP_TILT_MIN..MAP_TILT_MAX,
                        colors = SliderDefaults.colors(
                            thumbColor = p.accent,
                            activeTrackColor = p.accent,
                            inactiveTrackColor = p.accentInk.copy(alpha = 0.22f),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        SkButton(
                            text = "回到家",
                            style = SkButtonStyle.Secondary,
                            onClick = { focusHome() },
                            enabled = homeGcj != null,
                            modifier = Modifier.weight(1f),
                        )
                        SkButton(
                            text = "全览",
                            style = SkButtonStyle.Secondary,
                            onClick = { overview() },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        // 点击人员标记后的信息浮层：贴着标记位置自适应弹出（优先上方，空间不足改到下方），
        // 横向按屏幕宽度夹紧不漏出边界；点地图空白处 / 其他标记 / 关闭按钮即收起。
        // 选中态按 entityId 回查当前实体表，保证卡片内容与标记绑定的是同一份实时数据。
        val picked = selectedPerson?.let { sel -> persons.firstOrNull { it.entityId == sel.entityId } }
        LaunchedEffect(selectedPerson, persons) {
            if (selectedPerson != null && picked == null) selectedPerson = null
        }
        if (picked != null && !routePanelOpen && !layerPanelOpen) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val frameTick = mapFrame
                val anchor = remember(picked.entityId, picked.lat, picked.lng, frameTick) {
                    runCatching { amap.projection.toScreenLocation(toGcj(picked.lat, picked.lng)) }.getOrNull()
                }
                var popupSize by remember { mutableStateOf(IntSize.Zero) }
                if (anchor != null) {
                    val margin = with(LocalDensity.current) { 12.dp.roundToPx() }
                    val markerHalf = with(LocalDensity.current) { 22.dp.roundToPx() } // 标记图标半径
                    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
                    // 测量出浮层尺寸后再算位置：首次为 0 时按上方落位，布局完成后自动回正
                    val above = anchor.y - markerHalf - gap - popupSize.height
                    val below = anchor.y + markerHalf + gap
                    val preferBelow = above < margin && below + popupSize.height <= constraints.maxHeight - margin
                    val rawY = if (preferBelow) below else above
                    val y = rawY.coerceIn(
                        margin,
                        (constraints.maxHeight - popupSize.height - margin).coerceAtLeast(margin),
                    )
                    val rawX = anchor.x - popupSize.width / 2f
                    val x = rawX.toInt().coerceIn(
                        margin,
                        (constraints.maxWidth - popupSize.width - margin).coerceAtLeast(margin),
                    )
                    SkGlassCard(
                        modifier = Modifier
                            .offset { IntOffset(x, y) }
                            .widthIn(min = 236.dp, max = 272.dp)
                            .onSizeChanged { popupSize = it },
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(t.space2),
                        ) {
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (picked.home) Color(0xFF22C55E) else Color(0xFF94A3B8)),
                            )
                            Text(
                                text = picked.name,
                                style = t.fontMD.copy(fontWeight = FontWeight.Bold, color = p.textHi),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            // 关闭收成标题行尾的小图标，避免底部再放一颗与主操作等宽的大按钮。
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(p.bgGlass2)
                                    .skPressable(scaleTo = 0.9f) { selectedPerson = null },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "关闭",
                                    tint = p.textMid,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                        Column(
                            Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            PersonInfoRow(label = "当前状态", value = personSnippet(picked))
                            PersonInfoRow(label = "最后更新", value = personUpdatedText(picked.lastUpdated))
                        }
                        PersonLocateButton(
                            onClick = {
                                runCatching {
                                    amap.animateCamera(
                                        CameraUpdateFactory.newLatLngZoom(toGcj(picked.lat, picked.lng), 16f),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

/** 人员浮层底部主操作：紧凑 40dp 圆角条，替代全局 54dp 大胶囊，避免小卡片里按钮喧宾夺主。 */
@Composable
private fun PersonLocateButton(onClick: () -> Unit) {
    val p = LocalPalette.current
    val t = DesignTokens
    Row(
        modifier = Modifier.fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(p.accent)
            .skPressable(scaleTo = 0.97f, onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Outlined.MyLocation,
            contentDescription = null,
            tint = p.onAccent,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = "定位到 TA",
            style = t.fontSM.copy(fontWeight = FontWeight.SemiBold, color = p.onAccent),
            maxLines = 1,
        )
    }
}

/** 人员浮层信息行：左侧字段名、右侧字段值，长文本最多两行省略。 */
@Composable
private fun PersonInfoRow(label: String, value: String) {
    val p = LocalPalette.current
    val t = DesignTokens
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
        Text(label, style = t.fontXS.copy(color = p.textLow), maxLines = 1, modifier = Modifier.width(56.dp))
        Text(
            value,
            style = t.fontXS.copy(color = p.textMid),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 最后更新时间：HA RFC3339 字符串 → 刚刚 / N分钟前 / N小时前 / 昨天 / N天前 / MM-dd HH:mm，解析失败原样展示。 */
private fun personUpdatedText(raw: String): String {
    val s = raw.trim()
    if (s.isEmpty()) return "—"
    val ts = runCatching { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }
        .recoverCatching { java.time.Instant.parse(s).toEpochMilli() }
        .recoverCatching {
            java.time.LocalDateTime.parse(s.take(19))
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        }
        .getOrNull() ?: return s
    val diff = System.currentTimeMillis() - ts
    if (diff < 60_000L) return "刚刚"
    val minutes = diff / 60_000L
    return when {
        minutes < 60L -> "${minutes}分钟前"
        minutes < 24L * 60L -> "${minutes / 60L}小时前"
        minutes < 48L * 60L -> "昨天"
        minutes < 7L * 24L * 60L -> "${minutes / (24L * 60L)}天前"
        else -> java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ts))
    }
}

/** 终点下拉选项行：图标 + 主副标题 + 选中勾。 */
@Composable
private fun DestOptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(t.radiusChip))
            .background(if (selected) p.accent.copy(alpha = 0.16f) else p.bgGlass1)
            .padding(horizontal = t.space2, vertical = t.space1)
            .skPressable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.space1),
    ) {
        Icon(icon, null, tint = if (selected) p.accentInk else p.textMid, modifier = Modifier.size(18.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = t.fontSM.copy(color = p.textHi),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    style = t.fontXS.copy(color = p.textLow),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) Icon(Icons.Outlined.Check, null, tint = p.accentInk, modifier = Modifier.size(16.dp))
    }
}

/** 地图右下悬浮工具条容器：不透明卡片底 + 细描边 + 柔阴影，把多个工具图标收进一根竖条。 */
@Composable
private fun MapToolBar(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(23.dp)
    Column(
        modifier = modifier
            .shadow(10.dp, shape, clip = false)
            .clip(shape)
            .background(p.cardBg)
            .border(1.dp, p.divider.copy(alpha = 0.45f), shape)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

/** 工具条内的分隔线：短横线，弱化分组边界但不把工具条切碎。 */
@Composable
private fun MapToolDivider() {
    val p = LocalPalette.current
    Box(
        Modifier
            .padding(vertical = 3.dp)
            .width(22.dp)
            .height(1.dp)
            .background(p.divider.copy(alpha = 0.45f)),
    )
}

/**
 * 工具条按钮：46dp 触控区 + 38dp 圆形底。
 * - active：面板展开态，强调色淡底 + 强调色图标
 * - primary：主操作（回到我的位置），强调色实心底 + 反色图标
 */
@Composable
private fun MapToolButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    active: Boolean = false,
    primary: Boolean = false,
) {
    val p = LocalPalette.current
    Box(
        modifier = Modifier
            .size(46.dp)
            .padding(4.dp)
            .clip(CircleShape)
            .background(
                when {
                    primary -> p.accent
                    active -> p.accent.copy(alpha = 0.20f)
                    else -> Color.Transparent
                },
            )
            .skPressable(scaleTo = 0.9f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = when {
                primary -> p.onAccent
                active -> p.accentInk
                else -> p.textHi
            },
            modifier = Modifier.size(21.dp),
        )
    }
}
