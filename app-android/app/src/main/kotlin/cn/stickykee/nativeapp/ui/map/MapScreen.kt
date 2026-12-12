package cn.stickykee.nativeapp.ui.map

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.api.TrackApi
import cn.stickykee.nativeapp.common.api.TrackPoint
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.service.AvatarRepository
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.components.SectionHeader
import cn.stickykee.nativeapp.ui.components.SecondaryButton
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 原生高德地图页（设计文档 §8：地图显示 → 高德 Android SDK）。
 *
 * 能力：MapView 生命周期对齐、蓝点定位、指南针；
 * 家/区域标记与范围圆、人员位置标记（用户头像 / HA 实体图片 / 首字兜底）、
 * 标准 / 卫星 / 夜间图层与 3D 建筑俯视视角、交通路况；
 * 移动轨迹回放（选人员 + 时间范围 → 轨迹线 + 时间戳标注 + 平滑移动 marker），
 * 与 Web 端 HomeMap.vue 行为对齐（1x = 整条轨迹 60s 播完，倍速叠加）；
 * 路线规划（我的位置 → 家 / 地图选点）。
 *
 * @param entityStore 实时实体仓库（人员/区域列表来源），为 null 时隐藏轨迹功能。
 * @param trackApi    轨迹数据接口，为 null 时隐藏轨迹功能。
 * @param apiClient   用于经后端代理加载 HA entity_picture（可选）。
 * @param instanceId  当前实例 id，配合 [apiClient] 使用。
 */
@Composable
fun MapScreen(
    onBack: () -> Unit,
    entityStore: EntityStateStore? = null,
    trackApi: TrackApi? = null,
    apiClient: ApiClient? = null,
    instanceId: Long = 0L,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val trackEnabled = entityStore != null && trackApi != null
    val p = LocalPalette.current
    val t = DesignTokens

    // 我的位置（高德蓝点回调，GCJ-02），路线规划起点
    var myGcj by remember { mutableStateOf<LatLng?>(null) }

    // 记忆 MapView 实例（Compose 重组不重建）
    val mapView = remember { MapView(context).apply { onCreate(null) } }

    // AMap 对象 + 蓝点定位（保持原逻辑）
    val amap = remember {
        mapView.map.apply {
            myLocationStyle = MyLocationStyle().apply {
                myLocationType(MyLocationStyle.LOCATION_TYPE_LOCATION_ROTATE)
                radiusFillColor(0x3000B4DB)
                strokeColor(0x00000000)
            }
            uiSettings.isMyLocationButtonEnabled = true
            uiSettings.isZoomControlsEnabled = false
            uiSettings.isCompassEnabled = true
            isMyLocationEnabled = ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED
            // 蓝点定位回调：缓存我的位置（GCJ-02）作路线规划起点
            setOnMyLocationChangeListener { loc -> myGcj = LatLng(loc.latitude, loc.longitude) }
        }
    }

    // WGS-84 → GCJ-02 转换器（复用实例）
    val converter = remember { CoordinateConverter(context).from(CoordinateConverter.CoordType.GPS) }
    fun toGcj(lat: Double, lng: Double): LatLng = converter.coord(LatLng(lat, lng)).convert()

    DisposableEffect(Unit) {
        mapView.onResume()
        onDispose {
            mapView.onPause()
            mapView.onDestroy()
        }
    }

    // ---- 轨迹回放状态 ----
    var panelOpen by remember { mutableStateOf(false) }
    var selectedEntity by remember { mutableStateOf<String?>(null) }
    var rangeHours by remember { mutableStateOf<Int?>(6) } // 默认近6小时；null=全部
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    var points by remember { mutableStateOf<List<TrackPoint>>(emptyList()) }
    var from by remember { mutableStateOf<Long?>(null) }
    var to by remember { mutableStateOf<Long?>(null) }
    var playing by remember { mutableStateOf(false) }
    var vTime by remember { mutableStateOf(0L) }
    var speed by remember { mutableStateOf(1.0) }
    var timeText by remember { mutableStateOf("") }

    // 地图元素引用（不触发重组）
    var polyline by remember { mutableStateOf<Polyline?>(null) }
    var labelMarkers by remember { mutableStateOf<List<Marker>>(emptyList()) }
    var movingMarker by remember { mutableStateOf<Marker?>(null) }
    var trackStartMarker by remember { mutableStateOf<Marker?>(null) }
    var trackEndMarker by remember { mutableStateOf<Marker?>(null) }
    var lastFollowMs by remember { mutableStateOf(0L) }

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

    fun fmt(ms: Long): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ms))

    fun clearTrack() {
        runCatching { polyline?.remove() }; polyline = null
        labelMarkers.forEach { runCatching { it.remove() } }; labelMarkers = emptyList()
        runCatching { movingMarker?.remove() }; movingMarker = null
        runCatching { trackStartMarker?.remove() }; trackStartMarker = null
        runCatching { trackEndMarker?.remove() }; trackEndMarker = null
        points = emptyList(); from = null; to = null
        playing = false; vTime = 0L; timeText = ""
    }

    fun updateMoving() {
        val pos = TrackEngine.samplePositionAt(points, vTime) ?: return
        val gcj = toGcj(pos.first, pos.second)
        runCatching { movingMarker?.position = gcj }
        // 回放跟随：约每 200ms 移动一次镜头，避免逐帧动画压垮地图渲染
        if (style.followTrack && playing && System.currentTimeMillis() - lastFollowMs > 200) {
            lastFollowMs = System.currentTimeMillis()
            runCatching { amap.moveCamera(CameraUpdateFactory.newLatLng(gcj)) }
        }
    }

    fun drawTrack(amapObj: AMap, pts: List<TrackPoint>) {
        runCatching { polyline?.remove() }
        labelMarkers.forEach { runCatching { it.remove() } }
        runCatching { movingMarker?.remove() }
        runCatching { trackStartMarker?.remove() }; trackStartMarker = null
        runCatching { trackEndMarker?.remove() }; trackEndMarker = null
        if (pts.isEmpty()) return

        val gcj = pts.map { toGcj(it.lat, it.lng) }

        // 轨迹线（#6366f1，宽 4，0.9 透明度）
        polyline = amapObj.addPolyline(
            PolylineOptions().addAll(gcj)
                .color(android.graphics.Color.argb(229, 0x63, 0x66, 0xF1))
                .width(4f).zIndex(10f),
        )

        // 时间戳标注点（至多 12 个）
        val step = maxOf(1, pts.size / 12)
        val list = mutableListOf<Marker>()
        var i = 0
        while (i < pts.size) {
            list.add(
                amapObj.addMarker(
                    MarkerOptions().position(gcj[i]).title(fmt(pts[i].t))
                        .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE)),
                ),
            )
            i += step
        }
        labelMarkers = list

        // 起终点标记：起点绿、终点红，配合时间戳标注看清轨迹方向
        trackStartMarker = amapObj.addMarker(
            MarkerOptions().position(gcj.first()).anchor(0.5f, 0.5f)
                .title("起点 · " + fmt(pts.first().t))
                .icon(MapMarkerIcons.trackEnd(start = true)).zIndex(14f),
        )
        trackEndMarker = amapObj.addMarker(
            MarkerOptions().position(gcj.last()).anchor(0.5f, 0.5f)
                .title("终点 · " + fmt(pts.last().t))
                .icon(MapMarkerIcons.trackEnd(start = false)).zIndex(14f),
        )

        // 移动 marker：优先用选中人员头像，未加载时先显示默认圆点
        val pm = persons.firstOrNull { it.entityId == selectedEntity }
        movingMarker = amapObj.addMarker(
            MarkerOptions().position(gcj.first()).anchor(0.5f, 0.5f)
                .title(pm?.name ?: "轨迹回放")
                .icon(MapMarkerIcons.person(pm?.name ?: "轨迹", true)).zIndex(16f),
        )

        // 视野适配
        if (gcj.size > 1) {
            val b = LatLngBounds.Builder().apply { gcj.forEach { include(it) } }.build()
            runCatching { amapObj.animateCamera(CameraUpdateFactory.newLatLngBounds(b, 100)) }
        }
    }

    fun generateTrack() {
        val entity = selectedEntity ?: run { error = "请选择人员"; return }
        val api = trackApi ?: return
        loading = true; error = null
        playing = false
        scope.launch {
            try {
                val nowSec = System.currentTimeMillis() / 1000
                val startSec = rangeHours?.let { nowSec - it * 3600L }
                val endSec = rangeHours?.let { nowSec }
                val result = api.track(entity, startSec, endSec)
                if (result.points.isEmpty()) {
                    clearTrack()
                    error = "所选时间范围内没有可用的轨迹数据"
                } else {
                    points = result.points
                    from = result.from ?: result.points.first().t
                    to = result.to ?: result.points.last().t
                    vTime = from ?: 0L
                    playing = false
                    timeText = fmt(vTime)
                    drawTrack(amap, result.points)
                    // 回放 marker 换成选中人员头像（与人员标记同源）
                    val pm = persons.firstOrNull { it.entityId == selectedEntity }
                    if (pm != null) launch {
                        val key = pm.avatar.ifBlank { pm.picture }
                        val bm = if (pm.avatar.isNotEmpty()) {
                            withContext(Dispatchers.IO) { AvatarRepository.decode(pm.avatar) }
                        } else if (apiClient != null) {
                            MapMarkerIcons.loadEntityPicture(apiClient, instanceId, pm.entityId)
                        } else null
                        if (bm != null) runCatching {
                            movingMarker?.setIcon(MapMarkerIcons.person(pm.name, true, key, bm))
                        }
                    }
                }
            } catch (e: Exception) {
                error = "轨迹加载失败：${e.message}"
            } finally {
                loading = false
            }
        }
    }

    // 播放帧循环（vsync 驱动，对齐 Web requestAnimationFrame）
    LaunchedEffect(playing, from, to, speed) {
        val f = from ?: return@LaunchedEffect
        val t = to ?: return@LaunchedEffect
        if (!playing) return@LaunchedEffect
        val rate = TrackEngine.calculateRate(f, t, speed)
        var last = withFrameNanos { it }
        var lastLabelMs = 0L
        while (isActive && playing) {
            withFrameNanos { now ->
                val dtMs = (now - last) / 1_000_000.0
                last = now
                if (dtMs > 0) {
                    var nv = vTime + (dtMs * rate).toLong()
                    if (nv >= t) { nv = t; playing = false }
                    vTime = nv
                    updateMoving()
                    val nowMs = now / 1_000_000
                    if (!playing || nowMs - lastLabelMs > 200) {
                        timeText = fmt(vTime)
                        lastLabelMs = nowMs
                    }
                }
            }
        }
    }

    // ---- 路线规划状态 ----
    var routeMode by remember { mutableStateOf(RouteMode.DRIVE) }
    var routePanelOpen by remember { mutableStateOf(false) }
    var routeLoading by remember { mutableStateOf(false) }
    var routeError by remember { mutableStateOf<String?>(null) }
    var routeSummary by remember { mutableStateOf("") }
    var routePolyline by remember { mutableStateOf<Polyline?>(null) }
    var endPt by remember { mutableStateOf<LatLng?>(null) }   // 地图选点终点（GCJ-02）
    var endMarker by remember { mutableStateOf<Marker?>(null) }
    var pickEnd by remember { mutableStateOf(false) }

    // 家的位置：zone.home（或其它 zone 兜底）attributes（WGS-84）→ GCJ-02
    val homeGcj = remember(homeZoneMark) {
        homeZoneMark?.let { toGcj(it.lat, it.lng) }
    }

    fun clearRoute() {
        runCatching { routePolyline?.remove() }; routePolyline = null
        routeSummary = ""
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
                routeError = e.message ?: "路线规划失败"
            } finally {
                routeLoading = false
            }
        }
    }

    // ---- 家 / 区域 / 人员标记（实时实体推送时增量同步，不重建 MapView） ----
    val personMarkers = remember { mutableMapOf<String, Marker>() }
    val personIconKeys = remember { mutableMapOf<String, String>() }
    val zoneMarkers = remember { mutableListOf<Marker>() }
    val zoneCircles = remember { mutableListOf<Circle>() }

    fun personSnippet(pm: PersonMark): String = buildString {
        append(pm.stateLabel)
        if (pm.location.isNotBlank() && pm.location != pm.stateLabel) append(" · ").append(pm.location)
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
        runCatching {
            amap.moveCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition(cp.target, cp.zoom, style.tilt, MapLayers.normalizeBearing(cp.bearing)),
                ),
            )
        }
    }

    // 点击标记展示人员/区域信息；false 让 SDK 继续弹 InfoWindow
    DisposableEffect(persons) {
        amap.setOnMarkerClickListener { m ->
            val tag = m.getObject() as? String
            selectedPerson = persons.firstOrNull { tag == "person:" + it.entityId }
            false
        }
        onDispose { amap.setOnMarkerClickListener(null) }
    }

    fun focusHome() {
        val c = homeGcj ?: return
        runCatching { amap.animateCamera(CameraUpdateFactory.newLatLngZoom(c, 16f)) }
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

    // 地图选点（选点模式下点击地图设终点并自动规划）
    DisposableEffect(pickEnd) {
        if (pickEnd) {
            amap.setOnMapClickListener { ll ->
                endPt = ll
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

    // 三个底部面板互斥，避免叠在一起挤压地图
    fun togglePanel(which: String) {
        when (which) {
            "track" -> { panelOpen = !panelOpen; routePanelOpen = false; layerPanelOpen = false }
            "route" -> { routePanelOpen = !routePanelOpen; panelOpen = false; layerPanelOpen = false }
            "layer" -> { layerPanelOpen = !layerPanelOpen; panelOpen = false; routePanelOpen = false }
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        // 返回按钮
        IconButtonSlot(
            icon = Icons.AutoMirrored.Outlined.ArrowBack,
            contentDescription = "返回",
            onClick = onBack,
            modifier = Modifier.padding(t.space3).align(Alignment.TopStart),
            tint = p.accentInk,
        )

        // 顶部摘要：家的范围 + 在家人数（与 Web 端地图卡同口径）
        if (persons.isNotEmpty() || homeZoneMark != null) {
            GlassCard(
                shape = RoundedCornerShape(t.radiusSheet),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = t.space3, top = t.space3 + t.minTouch),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.Home,
                        contentDescription = null,
                        tint = p.accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = buildString {
                            homeZoneMark?.let { append(it.name).append(" · ").append(it.radius.toInt()).append(" 米") }
                            if (persons.isNotEmpty()) {
                                if (isNotEmpty()) append(" · ")
                                append("在家 ").append(MapEntities.homeCount(persons)).append("/").append(persons.size)
                            }
                        },
                        style = t.fontSM.copy(color = p.textHi),
                        modifier = Modifier.padding(start = t.space2),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 右上角工具组：轨迹回放 / 路线规划 / 图层与 3D / 回到家
        Column(
            modifier = Modifier.align(Alignment.TopEnd).padding(t.space3),
            verticalArrangement = Arrangement.spacedBy(t.space2),
            horizontalAlignment = Alignment.End,
        ) {
            if (trackEnabled) {
                IconButtonSlot(
                    icon = if (panelOpen) Icons.Outlined.Close else Icons.Outlined.PlayArrow,
                    contentDescription = "轨迹回放",
                    onClick = { togglePanel("track") },
                    tint = if (panelOpen) p.accentInk else p.textMid,
                )
            }
            IconButtonSlot(
                icon = if (routePanelOpen) Icons.Outlined.Close else Icons.Outlined.Place,
                contentDescription = if (routePanelOpen) "关闭路线" else "路线规划",
                onClick = { togglePanel("route") },
                tint = if (routePanelOpen) p.accentInk else p.textMid,
            )
            IconButtonSlot(
                icon = if (layerPanelOpen) Icons.Outlined.Close else Icons.Outlined.ViewInAr,
                contentDescription = if (layerPanelOpen) "关闭图层" else "图层与 3D",
                onClick = { togglePanel("layer") },
                tint = if (layerPanelOpen) p.accentInk else p.textMid,
            )
            IconButtonSlot(
                icon = Icons.Outlined.Home,
                contentDescription = "回到家的位置",
                onClick = { focusHome() },
                tint = p.textMid,
            )
        }

        // 轨迹回放面板
        if (trackEnabled && panelOpen) {
            GlassCard(
                shape = RoundedCornerShape(t.radiusSheet),
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(t.space3),
            ) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(t.space3),
                ) {
                    SectionHeader(title = "轨迹回放")

                    // 人员选择（与地图头像标记同一份数据）
                    Text(text = "选择人员", style = t.fontSM.copy(color = p.textLow))
                    if (persons.isEmpty()) {
                        Text(text = "暂无带位置的人员实体", style = t.fontSM.copy(color = p.textLow))
                    }
                    LazyRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(t.space2),
                    ) {
                        items(persons, key = { it.entityId }) { per ->
                            Chip(
                                text = per.name,
                                selected = selectedEntity == per.entityId,
                                onClick = { selectedEntity = per.entityId },
                                tone = if (selectedEntity == per.entityId) ChipTone.Accent else ChipTone.Neutral,
                            )
                        }
                    }

                    // 时间范围（横向滚动，避免多选项被挤压成竖排）
                    LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        items(listOf(1 to "近1小时", 6 to "近6小时", 24 to "近24小时", 168 to "近7天")) { (h, label) ->
                            Chip(
                                text = label,
                                selected = rangeHours == h,
                                onClick = { rangeHours = if (rangeHours == h) null else h },
                                tone = if (rangeHours == h) ChipTone.Accent else ChipTone.Neutral,
                            )
                        }
                    }

                    PrimaryButton(
                        text = if (loading) "加载轨迹中…" else "生成轨迹",
                        onClick = { generateTrack() },
                        enabled = !loading && selectedEntity != null,
                        loading = loading,
                        fullWidth = true,
                    )

                    error?.let { err ->
                        Text(text = err, style = t.fontSM.copy(color = p.err))
                    }

                    // 播放控制
                    if (points.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(t.space2))
                        val st = TrackEngine.stats(points)
                        Text(
                            text = "${st.points} 个定位点 · ${st.distanceText} · ${st.durationText} · ${fmt(from ?: 0L)} ~ ${fmt(to ?: 0L)}",
                            style = t.fontSM.copy(color = p.textLow),
                        )
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            IconButtonSlot(
                                icon = if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                contentDescription = if (playing) "暂停" else "播放",
                                onClick = {
                                    if (playing) playing = false
                                    else {
                                        if (vTime >= (to ?: 0L)) vTime = from ?: 0L
                                        playing = true
                                    }
                                },
                                tint = p.accentInk,
                            )
                            IconButtonSlot(
                                icon = Icons.Outlined.FastForward,
                                contentDescription = "快进",
                                onClick = {
                                    val f = from; val t = to
                                    if (f != null && t != null) {
                                        vTime = (vTime + ((t - f) * 0.1).toLong()).coerceAtMost(t)
                                        updateMoving(); timeText = fmt(vTime)
                                    }
                                },
                                tint = p.accentInk,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = timeText,
                                style = t.fontMD.copy(color = p.textHi, fontFamily = t.moneyFont),
                            )
                        }

                        Slider(
                            value = if (from != null && to != null) TrackEngine.progressAt(vTime, from!!, to!!) else 0f,
                            onValueChange = { pr ->
                                val f = from; val t = to
                                if (f != null && t != null) {
                                    vTime = TrackEngine.timeAtProgress(pr, f, t)
                                    updateMoving(); timeText = fmt(vTime)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                            listOf(0.5, 1.0, 2.0, 4.0, 8.0).forEach { s ->
                                Chip(
                                    text = "${s}x",
                                    selected = speed == s,
                                    onClick = { speed = s },
                                    tone = if (speed == s) ChipTone.Accent else ChipTone.Neutral,
                                )
                            }
                        }

                        SecondaryButton(
                            text = "清除轨迹",
                            onClick = { clearTrack() },
                            fullWidth = true,
                        )
                    }
                }
            }
        }

        // 路线规划面板
        if (routePanelOpen) {
            GlassCard(
                shape = RoundedCornerShape(t.radiusSheet),
                modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(t.space3),
            ) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(t.space3),
                ) {
                    SectionHeader(title = "路线规划")

                    // 方式选择（本批开放驾车/步行/骑行；公交需逆地理取起点城市，下批补）
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        listOf(RouteMode.DRIVE, RouteMode.WALK, RouteMode.RIDE).forEach { m ->
                            Chip(
                                text = m.label,
                                selected = routeMode == m,
                                onClick = { routeMode = m },
                                tone = if (routeMode == m) ChipTone.Accent else ChipTone.Neutral,
                            )
                        }
                    }

                    Text(
                        text = "终点：" + (if (endPt != null) "地图选点" else if (homeGcj != null) "家（${homeZoneMark?.name ?: "zone.home"}）" else "未设置"),
                        style = t.fontSM.copy(color = p.textMid),
                    )
                    if (pickEnd) {
                        Text(text = "请点击地图选择终点…", style = t.fontSM.copy(color = p.accent))
                    }
                    SecondaryButton(
                        text = if (pickEnd) "取消选点" else "地图选点",
                        onClick = { pickEnd = !pickEnd },
                        fullWidth = true,
                    )

                    PrimaryButton(
                        text = if (routeLoading) "规划中…" else "开始规划",
                        onClick = { planRoute() },
                        enabled = !routeLoading,
                        loading = routeLoading,
                        fullWidth = true,
                    )

                    if (routeSummary.isNotEmpty()) {
                        Text(text = routeSummary, style = t.fontMD.copy(color = p.accent))
                    }
                    routeError?.let { err ->
                        Text(text = err, style = t.fontSM.copy(color = p.err))
                    }

                    SecondaryButton(
                        text = "清除路线",
                        onClick = { clearRoute() },
                        fullWidth = true,
                    )
                }
            }
        }

        // 图层 / 3D 面板：标准·卫星·夜间、3D 建筑、俯仰角、路况、镜头操作
        if (layerPanelOpen) {
            GlassCard(
                shape = RoundedCornerShape(t.radiusSheet),
                modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(t.space3),
            ) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(t.space3),
                ) {
                    SectionHeader(title = "图层与 3D")

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        listOf(MapLayer.Normal, MapLayer.Satellite, MapLayer.Night).forEach { layer ->
                            Chip(
                                text = layer.label,
                                selected = style.layer == layer,
                                onClick = { style = MapLayers.withLayer(style, layer) },
                                tone = if (style.layer == layer) ChipTone.Accent else ChipTone.Neutral,
                            )
                        }
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        Chip(
                            text = "3D 建筑",
                            selected = style.is3D,
                            onClick = { style = MapLayers.with3D(style, !style.is3D) },
                            tone = if (style.is3D) ChipTone.Accent else ChipTone.Neutral,
                        )
                        Chip(
                            text = "实时路况",
                            selected = style.traffic,
                            onClick = { style = style.copy(traffic = !style.traffic) },
                            tone = if (style.traffic) ChipTone.Accent else ChipTone.Neutral,
                        )
                        Chip(
                            text = "回放跟随",
                            selected = style.followTrack,
                            onClick = { style = style.copy(followTrack = !style.followTrack) },
                            tone = if (style.followTrack) ChipTone.Accent else ChipTone.Neutral,
                        )
                    }

                    Text(text = "俯仰角 ${style.tilt.toInt()}°（可双指下滑调整）", style = t.fontSM.copy(color = p.textLow))
                    Slider(
                        value = style.tilt,
                        onValueChange = { style = MapLayers.withTilt(style, it) },
                        valueRange = MAP_TILT_MIN..MAP_TILT_MAX,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        SecondaryButton(
                            text = "回到家",
                            onClick = { focusHome() },
                            enabled = homeGcj != null,
                            modifier = Modifier.weight(1f),
                        )
                        SecondaryButton(
                            text = "全览",
                            onClick = { overview() },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        // 点击人员标记后的信息卡（面板打开时让位给面板）
        val picked = selectedPerson
        if (picked != null && !panelOpen && !routePanelOpen && !layerPanelOpen) {
            GlassCard(
                shape = RoundedCornerShape(t.radiusSheet),
                modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(t.space3),
            ) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space2)) {
                    SectionHeader(title = picked.name)
                    Text(
                        text = personSnippet(picked),
                        style = t.fontSM.copy(color = p.textMid),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        SecondaryButton(
                            text = "定位到 TA",
                            onClick = {
                                runCatching {
                                    amap.animateCamera(
                                        CameraUpdateFactory.newLatLngZoom(toGcj(picked.lat, picked.lng), 16f),
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        SecondaryButton(
                            text = "关闭",
                            onClick = { selectedPerson = null },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}