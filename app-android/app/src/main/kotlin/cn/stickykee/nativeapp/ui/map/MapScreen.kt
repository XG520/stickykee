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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import cn.stickykee.nativeapp.common.api.TrackApi
import cn.stickykee.nativeapp.common.api.TrackPoint
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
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
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.LatLngBounds
import com.amap.api.maps.model.Marker
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.MyLocationStyle
import com.amap.api.maps.model.Polyline
import com.amap.api.maps.model.PolylineOptions
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 原生高德地图页（设计文档 §8：地图显示 → 高德 Android SDK）。
 *
 * 现有能力：MapView 生命周期对齐、蓝点定位、指南针。
 * 本批新增：移动轨迹回放（选人员 + 时间范围 → 轨迹线 + 时间戳标注 + 平滑移动 marker），
 * 与 Web 端 HomeMap.vue 行为对齐（1x = 整条轨迹 60s 播完，倍速叠加）。
 *
 * @param entityStore 实时实体仓库（人员列表来源），为 null 时隐藏轨迹功能。
 * @param trackApi    轨迹数据接口，为 null 时隐藏轨迹功能。
 */
@Composable
fun MapScreen(
    onBack: () -> Unit,
    entityStore: EntityStateStore? = null,
    trackApi: TrackApi? = null,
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

    // 人员列表：device_tracker / person 且 attributes 含 latitude
    val entityStates = if (entityStore != null) {
        entityStore.states.collectAsState().value
    } else {
        emptyMap()
    }
    val persons = remember(entityStates) {
        entityStates.values.filter { e ->
            e.domain in listOf("device_tracker", "person") &&
                runCatching { e.attributes?.jsonObject?.get("latitude") != null }.getOrDefault(false)
        }.sortedBy { it.friendlyName.lowercase() }
    }

    fun fmt(ms: Long): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ms))

    fun clearTrack() {
        runCatching { polyline?.remove() }; polyline = null
        labelMarkers.forEach { runCatching { it.remove() } }; labelMarkers = emptyList()
        runCatching { movingMarker?.remove() }; movingMarker = null
        points = emptyList(); from = null; to = null
        playing = false; vTime = 0L; timeText = ""
    }

    fun updateMoving() {
        val pos = TrackEngine.samplePositionAt(points, vTime) ?: return
        runCatching { movingMarker?.position = toGcj(pos.first, pos.second) }
    }

    fun drawTrack(amapObj: AMap, pts: List<TrackPoint>) {
        runCatching { polyline?.remove() }
        labelMarkers.forEach { runCatching { it.remove() } }
        runCatching { movingMarker?.remove() }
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

        // 移动 marker
        movingMarker = amapObj.addMarker(
            MarkerOptions().position(gcj.first()).anchor(0.5f, 0.5f)
                .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED)),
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

    // 家的位置：zone.home 实体 attributes（WGS-84）→ GCJ-02
    val homeGcj = remember(entityStates) {
        runCatching {
            val a = entityStates["zone.home"]?.attributes?.jsonObject
            val lat = a?.get("latitude")?.jsonPrimitive?.doubleOrNull
            val lng = a?.get("longitude")?.jsonPrimitive?.doubleOrNull
            if (lat != null && lng != null) toGcj(lat, lng) else null
        }.getOrNull()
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

        // 轨迹面板开关
        if (trackEnabled) {
            IconButtonSlot(
                icon = if (panelOpen) Icons.Outlined.Close else Icons.Outlined.PlayArrow,
                contentDescription = "轨迹回放",
                onClick = { panelOpen = !panelOpen; if (panelOpen) routePanelOpen = false },
                modifier = Modifier.padding(t.space3).align(Alignment.TopEnd),
                tint = if (panelOpen) p.accentInk else p.textMid,
            )
        }

        // 路线规划开关（位于轨迹按钮下方）
        IconButtonSlot(
            icon = Icons.Outlined.Close,
            contentDescription = if (routePanelOpen) "关闭路线" else "路线",
            onClick = { routePanelOpen = !routePanelOpen; if (routePanelOpen) panelOpen = false },
            modifier = Modifier.padding(top = t.space3 + t.minTouch, end = t.space3).align(Alignment.TopEnd),
            tint = if (routePanelOpen) p.accentInk else p.textMid,
        )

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

                    // 人员选择
                    Text(text = "选择人员", style = t.fontSM.copy(color = p.textLow))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(t.space2),
                    ) {
                        persons.forEach { per ->
                            Chip(
                                text = per.friendlyName,
                                selected = selectedEntity == per.entityId,
                                onClick = { selectedEntity = per.entityId },
                                tone = if (selectedEntity == per.entityId) ChipTone.Accent else ChipTone.Neutral,
                            )
                        }
                    }

                    // 时间范围
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        listOf(1 to "近1小时", 6 to "近6小时", 24 to "近24小时", 168 to "近7天").forEach { (h, label) ->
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
                        text = "终点：" + (if (endPt != null) "地图选点" else if (homeGcj != null) "家（zone.home）" else "未设置"),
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
    }
}