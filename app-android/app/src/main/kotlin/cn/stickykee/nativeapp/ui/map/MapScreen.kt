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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MyLocation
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.service.AvatarRepository
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.components.SectionHeader
import cn.stickykee.nativeapp.ui.components.SecondaryButton
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkChip
import cn.stickykee.nativeapp.ui.design.skPressable
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Palette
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val trackEnabled = onOpenTracks != null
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

    fun focusMine() {
        val c = myGcj ?: return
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

    // 两个底部面板互斥，避免叠在一起挤压地图
    fun togglePanel(which: String) {
        when (which) {
            "route" -> { routePanelOpen = !routePanelOpen; layerPanelOpen = false }
            "layer" -> { layerPanelOpen = !layerPanelOpen; routePanelOpen = false }
        }
    }

    Box(Modifier.fillMaxSize()) {
        // 浮动面板：贴在工具组左侧，背景透明（只有内容浮在地图上，不糊一块卡片遮住地图）
        val panelCardModifier = Modifier
            .align(Alignment.BottomEnd)
            .fillMaxWidth(0.70f)
            .widthIn(max = 300.dp)
            .navigationBarsPadding()
            .padding(end = t.space3 + MAP_TOOL_BUTTON + t.space2, bottom = t.space3)

        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        // 顶部摘要：家的范围 + 在家人数（与 Web 端地图卡同口径），避开状态栏
        // 地图页不显示返回箭头，退出走系统返回键（ShellScreen 的 BackHandler 弹栈）
        if (persons.isNotEmpty() || homeZoneMark != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = t.space3, top = t.space3),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Home,
                    contentDescription = null,
                    tint = p.accentInk,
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
                    style = t.fontSM.copy(color = p.textHi, shadow = p.mapTextShadow()),
                    modifier = Modifier.padding(start = t.space1).widthIn(max = 260.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // 右下工具组：足迹回放 / 路线规划 / 图层与 3D / 回到家 / 回到我的位置
        // 只有图标本身，不再套一层按钮底色 —— 地图保持通透，图标直接浮在地图上
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(t.space3),
            verticalArrangement = Arrangement.spacedBy(t.space1),
            horizontalAlignment = Alignment.End,
        ) {
            if (trackEnabled) {
                MapToolButton(
                    icon = Icons.Outlined.Timeline,
                    contentDescription = "足迹回放",
                    onClick = { onOpenTracks?.invoke() },
                    tint = p.textHi,
                )
            }
            MapToolButton(
                icon = if (routePanelOpen) Icons.Outlined.Close else Icons.Outlined.Place,
                contentDescription = if (routePanelOpen) "关闭路线" else "路线规划",
                onClick = { togglePanel("route") },
                tint = if (routePanelOpen) p.accentInk else p.textHi,
            )
            MapToolButton(
                icon = if (layerPanelOpen) Icons.Outlined.Close else Icons.Outlined.ViewInAr,
                contentDescription = if (layerPanelOpen) "关闭图层" else "图层与 3D",
                onClick = { togglePanel("layer") },
                tint = if (layerPanelOpen) p.accentInk else p.textHi,
            )
            MapToolButton(
                icon = Icons.Outlined.Home,
                contentDescription = "回到家的位置",
                onClick = { focusHome() },
                tint = p.textHi,
            )
            MapToolButton(
                icon = Icons.Outlined.MyLocation,
                contentDescription = "回到我的位置",
                onClick = { focusMine() },
                tint = p.textHi,
            )
        }


        // 路线规划面板（无卡片底：内容直接浮在地图上，靠文字光晕保证可读）
        if (routePanelOpen) {
            Column(
                modifier = panelCardModifier,
                verticalArrangement = Arrangement.spacedBy(t.space3),
            ) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(t.space2),
                ) {
                    MapPanelHeader("路线规划")

                    // 方式选择（横向滚动，窄面板下不挤压）
                    LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        items(listOf(RouteMode.DRIVE, RouteMode.WALK, RouteMode.RIDE)) { m ->
                            SkChip(
                                text = m.label,
                                selected = routeMode == m,
                                onClick = { routeMode = m },
                                
                            )
                        }
                    }

                    Text(
                        text = "终点：" + (if (endPt != null) "地图选点" else if (homeGcj != null) "家（${homeZoneMark?.name ?: "zone.home"}）" else "未设置"),
                        style = t.fontSM.copy(color = p.textHi, shadow = p.mapTextShadow()),
                    )
                    if (pickEnd) {
                        Text(
                            text = "请点击地图选择终点…",
                            style = t.fontSM.copy(color = p.accentInk, shadow = p.mapTextShadow()),
                        )
                    }
                    SkButton(
                        text = if (pickEnd) "取消选点" else "地图选点",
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
                        Text(
                            text = routeSummary,
                            style = t.fontMD.copy(color = p.accentInk, shadow = p.mapTextShadow()),
                        )
                    }
                    routeError?.let { err ->
                        Text(text = err, style = t.fontSM.copy(color = p.err, shadow = p.mapTextShadow()))
                    }

                    SkButton(
                        text = "清除路线",
                        onClick = { clearRoute() },
                        fillWidth = true,
                    )
                }
            }
        }

        // 图层 / 3D 面板：标准·卫星·夜间、3D 建筑、俯仰角、路况、镜头操作（同样无卡片底）
        if (layerPanelOpen) {
            Column(
                modifier = panelCardModifier,
                verticalArrangement = Arrangement.spacedBy(t.space3),
            ) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(t.space2),
                ) {
                    MapPanelHeader("图层与 3D")

                    LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        items(listOf(MapLayer.Normal, MapLayer.Satellite, MapLayer.Night)) { layer ->
                            SkChip(
                                text = layer.label,
                                selected = style.layer == layer,
                                onClick = { style = MapLayers.withLayer(style, layer) },
                                
                            )
                        }
                    }

                    LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        item {
                            SkChip(
                                text = "3D 建筑",
                                selected = style.is3D,
                                onClick = { style = MapLayers.with3D(style, !style.is3D) },
                                
                            )
                        }
                        item {
                            SkChip(
                                text = "实时路况",
                                selected = style.traffic,
                                onClick = { style = style.copy(traffic = !style.traffic) },
                                
                            )
                        }
                    }

                    Text(
                        text = "俯仰角 ${style.tilt.toInt()}°（可双指下滑调整）",
                        style = t.fontSM.copy(color = p.textHi, shadow = p.mapTextShadow()),
                    )
                    Slider(
                        value = style.tilt,
                        onValueChange = { style = MapLayers.withTilt(style, it) },
                        valueRange = MAP_TILT_MIN..MAP_TILT_MAX,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        SkButton(
                            text = "回到家",
                            onClick = { focusHome() },
                            enabled = homeGcj != null,
                            modifier = Modifier.weight(1f),
                        )
                        SkButton(
                            text = "全览",
                            onClick = { overview() },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        // 点击人员标记后的信息卡（面板打开时让位给面板；同样是透明浮层）
        val picked = selectedPerson
        if (picked != null && !routePanelOpen && !layerPanelOpen) {
            Column(
                modifier = panelCardModifier,
                verticalArrangement = Arrangement.spacedBy(t.space2),
            ) {
                MapPanelHeader(picked.name)
                Text(
                    text = personSnippet(picked),
                    style = t.fontSM.copy(color = p.textHi, shadow = p.mapTextShadow()),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                    SkButton(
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
                    SkButton(
                        text = "关闭",
                        onClick = { selectedPerson = null },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/** 工具按钮命中区（图标本身只有 26dp，点击区必须够 44dp，否则悬浮按钮很难按） */
private val MAP_TOOL_BUTTON = 44.dp

/**
 * 地图工具按钮：只有一枚图标，没有圆底、没有描边、没有阴影卡片。
 * 按压时整枚图标缩到 0.90 作为唯一反馈 —— 地图要通透，按钮不该长成一块砖。
 */
@Composable
private fun MapToolButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    tint: Color,
) {
    Box(
        modifier = Modifier
            .size(MAP_TOOL_BUTTON)
            .clip(CircleShape)
            .skPressable(scaleTo = 0.90f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(26.dp),
        )
    }
}

/**
 * 透明浮层的文字光晕：扁平面板贴在实景地图上时，纯文字会被底图吃掉，
 * 用与背景同色的柔光（shadow）把字托出来，比给整块面板铺底色少遮挡 90% 的地图。
 */
private fun Palette.mapTextShadow(): Shadow = Shadow(
    color = flatBackground.copy(alpha = 0.75f),
    offset = Offset(0f, 1f),
    blurRadius = 8f,
)

/** 浮层小标题：字重 + 光晕，替代卡片里那条灰色 micro label */
@Composable
private fun MapPanelHeader(text: String) {
    val p = LocalPalette.current
    Text(
        text = text,
        style = DesignTokens.fontSM.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
            shadow = p.mapTextShadow(),
        ),
        color = p.textHi,
    )
}