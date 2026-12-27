package cn.stickykee.nativeapp.ui.map

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.api.TrackApi
import cn.stickykee.nativeapp.common.api.TrackPoint
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.service.AvatarRepository
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkButtonStyle
import cn.stickykee.nativeapp.ui.design.SkGlassCard
import cn.stickykee.nativeapp.ui.design.SkGlassChip
import cn.stickykee.nativeapp.ui.design.SkGlassOption
import cn.stickykee.nativeapp.ui.design.SkGlassPill
import cn.stickykee.nativeapp.ui.design.SkGlassSelectRow
import cn.stickykee.nativeapp.ui.design.SkIconButton
import cn.stickykee.nativeapp.ui.design.SkPanelTitle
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
 * 足迹 / 轨迹回放独立窗口（对齐高德地图「足迹」的行程回放体验）。
 *
 * 与主地图 [MapScreen] 完全分离：拥有独立的 MapView 与镜头，只画一条行程——
 * 淡色全程底线 + 随播放逐渐展开的高亮路径 + 沿路径移动的人员头像 + 起终点与时间戳标注，
 * 底部是行程摘要与播放控制条。轨迹数据来自 HA **设备下「所在位置」传感器**
 * （geocoded_location，如 sensor.xiao_mi_15_3_suo_zai_wei_zhi_2）的定位历史
 * （后端 `/instances/{id}/history/track`），device_tracker / person 仅作兼容兜底。
 *
 * @param onBack 返回主地图（系统返回键由 ShellScreen 的 BackHandler 弹栈）。
 */
@Composable
fun TrackReplayScreen(
    onBack: () -> Unit,
    entityStore: EntityStateStore? = null,
    trackApi: TrackApi? = null,
    apiClient: ApiClient? = null,
    instanceId: Long = 0L,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = LocalPalette.current
    val t = DesignTokens

    // 独立窗口专用地图（不与主地图共用 MapView / 镜头）
    val mapView = remember { MapView(context).apply { onCreate(null) } }
    val amap = remember {
        mapView.map.apply {
            uiSettings.isMyLocationButtonEnabled = false
            uiSettings.isZoomControlsEnabled = false
            uiSettings.isCompassEnabled = true
            uiSettings.isTiltGesturesEnabled = true
            uiSettings.isRotateGesturesEnabled = true
            // 足迹窗口只回放历史路径，不开启蓝点连续定位，避免定位回调抢占回放镜头
            isMyLocationEnabled = false
        }
    }
    val converter = remember { CoordinateConverter(context).from(CoordinateConverter.CoordType.GPS) }
    fun toGcj(lat: Double, lng: Double): LatLng = converter.coord(LatLng(lat, lng)).convert()

    DisposableEffect(Unit) {
        mapView.onResume()
        onDispose {
            mapView.onPause()
            mapView.onDestroy()
        }
    }

    // 设备列表与头像（与地图标记同源）
    val entityStates = if (entityStore != null) {
        entityStore.states.collectAsState().value
    } else {
        emptyMap()
    }
    val avatars by AvatarRepository.avatars.collectAsState()
    val persons = remember(entityStates, avatars) {
        MapEntities.parsePersons(entityStates.values) { AvatarRepository.avatarForEntity(it) }
    }
    val sources = remember(entityStates) { MapEntities.trackSources(entityStates.values) }

    // ---- 行程选择 / 图层 ----
    var settingsOpen by remember { mutableStateOf(true) }
    var sourcePickerOpen by remember { mutableStateOf(false) }
    var selectedEntity by remember { mutableStateOf<String?>(null) }
    var rangeHours by remember { mutableStateOf<Int?>(24) } // null = 近 30 天
    var layer by remember { mutableStateOf(MapLayer.Normal) }
    var buildings3D by remember { mutableStateOf(false) }
    var follow by remember { mutableStateOf(true) }

    LaunchedEffect(sources) {
        if (selectedEntity == null || sources.none { it.entityId == selectedEntity }) {
            selectedEntity = sources.firstOrNull()?.entityId
        }
    }
    LaunchedEffect(layer, buildings3D) {
        amap.mapType = when (layer) {
            MapLayer.Normal -> AMap.MAP_TYPE_NORMAL
            MapLayer.Satellite -> AMap.MAP_TYPE_SATELLITE
            MapLayer.Night -> AMap.MAP_TYPE_NIGHT
        }
        runCatching { amap.showBuildings(buildings3D) }
    }

    // ---- 回放状态 ----
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var points by remember { mutableStateOf<List<TrackPoint>>(emptyList()) }
    var from by remember { mutableStateOf<Long?>(null) }
    var to by remember { mutableStateOf<Long?>(null) }
    var playing by remember { mutableStateOf(false) }
    var vTime by remember { mutableStateOf(0L) }
    var speed by remember { mutableStateOf(1.0) }
    var timeText by remember { mutableStateOf("") }

    // 地图元素引用（变化不触发重组）
    var basePolyline by remember { mutableStateOf<Polyline?>(null) }
    var walkedPolyline by remember { mutableStateOf<Polyline?>(null) }
    var movingMarker by remember { mutableStateOf<Marker?>(null) }
    var startMarker by remember { mutableStateOf<Marker?>(null) }
    var endMarker by remember { mutableStateOf<Marker?>(null) }
    var labelMarkers by remember { mutableStateOf<List<Marker>>(emptyList()) }
    var trackGcj by remember { mutableStateOf<List<LatLng>>(emptyList()) }
    var lastWalkMs by remember { mutableStateOf(0L) }
    var lastFollowMs by remember { mutableStateOf(0L) }

    fun fmtTime(ms: Long): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ms))
    fun fmtDay(ms: Long): String = SimpleDateFormat("MM月dd日", Locale.getDefault()).format(Date(ms))

    /** 位置传感器按设备名关联主地图人员头像；device_tracker / person 直接按实体 ID 或 source 匹配。 */
    fun personFor(entity: String): PersonMark? {
        persons.firstOrNull { it.entityId == entity || it.source == entity }?.let { return it }
        val device = sources.firstOrNull { it.entityId == entity }?.deviceName.orEmpty()
        if (device.isBlank()) return null
        return persons.firstOrNull {
            it.name.equals(device, ignoreCase = true) || it.name.contains(device) || device.contains(it.name)
        }
    }

    fun clearTrack() {
        runCatching { basePolyline?.remove() }; basePolyline = null
        runCatching { walkedPolyline?.remove() }; walkedPolyline = null
        labelMarkers.forEach { runCatching { it.remove() } }; labelMarkers = emptyList()
        runCatching { movingMarker?.remove() }; movingMarker = null
        runCatching { startMarker?.remove() }; startMarker = null
        runCatching { endMarker?.remove() }; endMarker = null
        trackGcj = emptyList(); lastWalkMs = 0L
        points = emptyList(); from = null; to = null
        playing = false; vTime = 0L; timeText = ""
    }

    /** 已走过路径：高亮线随虚拟时间延长到当前位置，形成「路径逐渐展开」的足迹动画。 */
    fun updateWalked(gcj: LatLng, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastWalkMs < 100) return
        lastWalkMs = now
        val n = TrackEngine.walkedCount(points, vTime)
        val walked = ArrayList<LatLng>(n + 1).apply {
            addAll(trackGcj.take(n))
            if (isEmpty() || last() != gcj) add(gcj)
        }
        if (walked.size < 2) {
            runCatching { walkedPolyline?.setVisible(false) }
            return
        }
        runCatching {
            val line = walkedPolyline
            if (line == null) {
                walkedPolyline = amap.addPolyline(
                    PolylineOptions().addAll(walked)
                        .color(android.graphics.Color.rgb(0x63, 0x66, 0xF1))
                        .width(8f).zIndex(12f),
                )
            } else {
                line.setPoints(walked)
                line.setVisible(true)
            }
        }
    }

    fun updateMoving(force: Boolean = false) {
        val pos = TrackEngine.samplePositionAt(points, vTime) ?: return
        val gcj = toGcj(pos.first, pos.second)
        runCatching { movingMarker?.position = gcj }
        updateWalked(gcj, force)
        if (follow && playing && System.currentTimeMillis() - lastFollowMs > 200) {
            lastFollowMs = System.currentTimeMillis()
            runCatching { amap.moveCamera(CameraUpdateFactory.newLatLng(gcj)) }
        }
    }

    /** 在独立地图窗口里画出整条行程，并把镜头适配到全程。 */
    fun drawTrack(pts: List<TrackPoint>) {
        runCatching { basePolyline?.remove() }; basePolyline = null
        runCatching { walkedPolyline?.remove() }; walkedPolyline = null
        trackGcj = emptyList(); lastWalkMs = 0L
        labelMarkers.forEach { runCatching { it.remove() } }; labelMarkers = emptyList()
        runCatching { movingMarker?.remove() }; movingMarker = null
        runCatching { startMarker?.remove() }; startMarker = null
        runCatching { endMarker?.remove() }; endMarker = null
        if (pts.isEmpty()) return

        val gcj = pts.map { toGcj(it.lat, it.lng) }
        trackGcj = gcj

        basePolyline = amap.addPolyline(
            PolylineOptions().addAll(gcj)
                .color(android.graphics.Color.argb(90, 0x63, 0x66, 0xF1))
                .width(5f).zIndex(10f),
        )

        // 时间戳标注点（至多 12 个）
        val step = maxOf(1, pts.size / 12)
        val labels = mutableListOf<Marker>()
        var i = 0
        while (i < pts.size) {
            labels.add(
                amap.addMarker(
                    MarkerOptions().position(gcj[i]).title(fmtTime(pts[i].t))
                        .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE)),
                ),
            )
            i += step
        }
        labelMarkers = labels

        startMarker = amap.addMarker(
            MarkerOptions().position(gcj.first()).anchor(0.5f, 0.5f)
                .title("起点 · " + fmtTime(pts.first().t))
                .icon(MapMarkerIcons.trackEnd(start = true)).zIndex(14f),
        )
        endMarker = amap.addMarker(
            MarkerOptions().position(gcj.last()).anchor(0.5f, 0.5f)
                .title("终点 · " + fmtTime(pts.last().t))
                .icon(MapMarkerIcons.trackEnd(start = false)).zIndex(14f),
        )

        val pm = selectedEntity?.let { personFor(it) }
        movingMarker = amap.addMarker(
            MarkerOptions().position(gcj.first()).anchor(0.5f, 0.5f)
                .title(pm?.name ?: "足迹回放")
                .icon(MapMarkerIcons.person(pm?.name ?: "足迹", true)).zIndex(16f),
        )

        if (gcj.size > 1) {
            val b = LatLngBounds.Builder().apply { gcj.forEach { include(it) } }.build()
            runCatching { amap.animateCamera(CameraUpdateFactory.newLatLngBounds(b, 120)) }
        }
        updateWalked(gcj.first(), true)
    }

    fun loadTrack() {
        val entity = selectedEntity ?: run { error = "请选择要回放的定位来源"; return }
        val api = trackApi ?: return
        loading = true; error = null; playing = false
        scope.launch {
            try {
                val nowSec = System.currentTimeMillis() / 1000
                // 显式给出起止时间：后端缺省只查近 24 小时；「全部」按 HA recorder 保留期取近 30 天
                val startSec = nowSec - (rangeHours ?: 720).toLong() * 3600L
                val result = api.track(entity, startSec, nowSec)
                if (result.points.isEmpty()) {
                    clearTrack()
                    error = "该定位来源在所选时间范围内没有 HA 定位历史记录，可扩大时间范围或确认设备「所在位置」传感器已上报"
                } else {
                    points = result.points
                    from = result.from ?: result.points.first().t
                    to = result.to ?: result.points.last().t
                    vTime = from ?: 0L
                    timeText = fmtTime(vTime)
                    drawTrack(result.points)
                    // 异步把回放标记换成人员头像（与主地图人员标记同源）
                    val pm = personFor(entity)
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
                    if (result.points.size >= 2) settingsOpen = false
                }
            } catch (e: Exception) {
                error = "轨迹加载失败：${e.message}"
            } finally {
                loading = false
            }
        }
    }

    // 播放帧循环（vsync 驱动，与 Web requestAnimationFrame / 原地图回放同口径）
    LaunchedEffect(playing, from, to, speed) {
        val f = from ?: return@LaunchedEffect
        val e = to ?: return@LaunchedEffect
        if (!playing) return@LaunchedEffect
        val rate = TrackEngine.calculateRate(f, e, speed)
        var last = withFrameNanos { it }
        var lastLabelMs = 0L
        while (isActive && playing) {
            withFrameNanos { now ->
                val dtMs = (now - last) / 1_000_000.0
                last = now
                if (dtMs > 0) {
                    var nv = vTime + (dtMs * rate).toLong()
                    if (nv >= e) { nv = e; playing = false }
                    vTime = nv
                    updateMoving()
                    val nowMs = now / 1_000_000
                    if (!playing || nowMs - lastLabelMs > 200) {
                        timeText = fmtTime(vTime)
                        lastLabelMs = nowMs
                    }
                }
            }
        }
    }

    fun overview() {
        if (trackGcj.isEmpty()) return
        if (trackGcj.size == 1) {
            runCatching { amap.animateCamera(CameraUpdateFactory.newLatLngZoom(trackGcj.first(), 16f)) }
        } else {
            val b = LatLngBounds.Builder().apply { trackGcj.forEach { include(it) } }.build()
            runCatching { amap.animateCamera(CameraUpdateFactory.newLatLngBounds(b, 120)) }
        }
    }

    fun startOrPause() {
        if (points.size < 2) {
            error = "该定位来源的 HA 定位历史不足，扩大时间范围或等待更多定位上报后即可回放"
            return
        }
        if (playing) { playing = false; return }
        if (vTime >= (to ?: 0L)) vTime = from ?: 0L
        error = null
        updateMoving(true)
        // 从行程起点开始播放，保证回放始终在窗口视野内
        runCatching {
            amap.animateCamera(
                CameraUpdateFactory.newLatLngZoom(toGcj(points.first().lat, points.first().lng), 16f),
            )
        }
        playing = true
    }

    val currentSource = sources.firstOrNull { it.entityId == selectedEntity }
    val st = TrackEngine.stats(points)

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        // 顶部渐变遮罩：浅色底图上保证状态栏与顶栏的可读性
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.34f),
                        1f to Color.Transparent,
                    ),
                )
                .statusBarsPadding()
                .height(36.dp),
        )

        // 顶栏：返回主地图 + 标题胶囊（自适应宽度，不再拉成通栏大胶囊）+ 行程设置开关
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(t.space3),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(t.space2),
        ) {
            SkIconButton(
                icon = Icons.Outlined.ChevronLeft,
                contentDescription = "返回主地图",
                onClick = onBack,
                tint = p.textHi,
            )
            SkGlassPill(modifier = Modifier.widthIn(max = 248.dp)) {
                Column {
                    Text(text = "足迹回放", style = t.fontMD.copy(color = p.textHi), maxLines = 1)
                    Text(
                        text = currentSource?.name?.let { "$it · ${fmtDay(from ?: System.currentTimeMillis())} 行程" }
                            ?: "选择定位来源后生成行程",
                        style = t.fontXS.copy(color = p.textLow),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            SkIconButton(
                icon = if (settingsOpen) Icons.Outlined.Close else Icons.Outlined.Layers,
                contentDescription = if (settingsOpen) "收起设置" else "行程设置",
                onClick = { settingsOpen = !settingsOpen },
                tint = if (settingsOpen) p.accentInk else p.textMid,
            )
        }

        // 行程设置卡：定位来源 / 时间范围 / 地图样式 / 生成，生成后自动收起
        if (settingsOpen) {
            SkGlassCard(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = t.minTouch + t.space3 + t.space2, end = t.space3)
                    .fillMaxWidth(0.9f)
                    .widthIn(max = 340.dp),
            ) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(t.space2),
                ) {
                    SkPanelTitle("行程设置")

                    if (sources.isEmpty()) {
                        Text(text = "暂无可用的 HA 定位来源（设备下「所在位置」传感器）", style = t.fontSM.copy(color = p.textLow))
                    } else {
                        // 来源可能很多、名字很长：面板里只留一行「当前选择」，点开走底部弹层列表
                        SkGlassSelectRow(
                            label = "定位来源",
                            value = currentSource?.name ?: "",
                            placeholder = "请选择定位来源",
                            onClick = { sourcePickerOpen = true },
                        )
                    }

                    TrackSectionLabel("时间范围")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        listOf(1 to "近1小时", 6 to "近6小时", 24 to "近24小时").forEach { (h, label) ->
                            SkGlassChip(
                                text = label,
                                selected = rangeHours == h,
                                onClick = { rangeHours = if (rangeHours == h) null else h },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        listOf(168 to "近7天", 720 to "近30天").forEach { (h, label) ->
                            SkGlassChip(
                                text = label,
                                selected = rangeHours == h,
                                onClick = { rangeHours = if (rangeHours == h) null else h },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    TrackSectionLabel("地图样式")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        listOf(MapLayer.Normal, MapLayer.Satellite, MapLayer.Night).forEach { l ->
                            SkGlassChip(
                                text = l.label,
                                selected = layer == l,
                                onClick = { layer = l },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        SkGlassChip(
                            text = "3D 建筑",
                            selected = buildings3D,
                            onClick = { buildings3D = !buildings3D },
                            modifier = Modifier.weight(1f),
                        )
                        SkGlassChip(
                            text = "镜头跟随",
                            selected = follow,
                            onClick = { follow = !follow },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    SkButton(
                        text = if (loading) "加载行程中…" else "生成行程",
                        onClick = { loadTrack() },
                        enabled = !loading && selectedEntity != null,
                        loading = loading,
                        fillWidth = true,
                    )
                    error?.let { Text(text = it, style = t.fontSM.copy(color = p.err)) }
                }
            }
        }

        // 底部播放条：行程摘要 + 进度 + 控制（玻璃卡，与地图浮层同一套材质）
        SkGlassCard(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = t.space2, vertical = t.space2)
                .fillMaxWidth()
                .widthIn(max = 560.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(t.space2)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                    androidx.compose.material3.Icon(
                        imageVector = Icons.Outlined.Route,
                        contentDescription = null,
                        tint = p.accent,
                        modifier = Modifier.padding(end = 0.dp),
                    )
                    Text(
                        text = if (points.isEmpty()) "尚未生成行程" else
                            "${fmtDay(from ?: 0L)}  ${fmtTime(from ?: 0L)} - ${fmtTime(to ?: 0L)}",
                        style = t.fontSM.copy(color = p.textHi),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(text = timeText, style = t.fontMD.copy(color = p.accent, fontFamily = t.moneyFont))
                }

                if (points.isNotEmpty()) {
                    // 只有 1 个点说明这段时间 HA 只存了「起点状态」，画不出轨迹：直接说清楚，
                    // 而不是丢一个「0 米」让人以为轨迹功能坏了。
                    if (points.size == 1) {
                        Text(
                            text = "该时段只有 1 个定位点（HA 只回存了区间起点状态），换更长时段或先让设备移动一段再试",
                            style = t.fontXS.copy(color = p.textMid),
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                        // 时长文案最长（如「23 小时 59 分」），列宽按内容分配避免被截断
                        listOf(
                            Triple("里程", st.distanceText, 1f),
                            Triple("时长", st.durationText, 1.6f),
                            Triple("定位点", "${st.points}", 0.9f),
                            Triple("均速", st.avgSpeedText, 1.25f),
                        ).forEach { (k, v, w) ->
                            Column(Modifier.weight(w)) {
                                Text(text = v, style = t.fontSM.copy(color = p.textHi), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(text = k, style = t.fontXS.copy(color = p.textLow))
                            }
                        }
                    }

                    error?.let {
                        if (!settingsOpen) {
                            Text(text = it, style = t.fontSM.copy(color = p.err))
                        }
                    }

                    Slider(
                        value = if (from != null && to != null) TrackEngine.progressAt(vTime, from!!, to!!) else 0f,
                        onValueChange = { pr ->
                            val f = from; val e = to
                            if (f != null && e != null) {
                                vTime = TrackEngine.timeAtProgress(pr, f, e)
                                updateMoving(true); timeText = fmtTime(vTime)
                            }
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = p.accent,
                            activeTrackColor = p.accent,
                            inactiveTrackColor = p.accentInk.copy(alpha = 0.22f),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // 倍速：五档等宽一行，不再横向滚动
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                        listOf(0.5, 1.0, 2.0, 4.0, 8.0).forEach { s ->
                            SkGlassChip(
                                text = "${s}x",
                                selected = speed == s,
                                onClick = { speed = s },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                    SkIconButton(
                        icon = Icons.Outlined.Replay,
                        contentDescription = "回到起点",
                        onClick = {
                            vTime = from ?: 0L
                            updateMoving(true); timeText = fmtTime(vTime)
                        },
                        tint = p.textMid,
                    )
                    // 可回放时播放键用主色实心圆强调
                    SkIconButton(
                        icon = if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = if (playing) "暂停" else "播放行程",
                        onClick = { startOrPause() },
                        tint = if (points.size < 2) p.textLow else p.onAccent,
                        filled = points.size >= 2,
                    )
                    SkIconButton(
                        icon = Icons.Outlined.FastForward,
                        contentDescription = "快进",
                        onClick = {
                            val f = from; val e = to
                            if (f != null && e != null) {
                                vTime = (vTime + ((e - f) * 0.1).toLong()).coerceAtMost(e)
                                updateMoving(true); timeText = fmtTime(vTime)
                            }
                        },
                        tint = p.textMid,
                    )
                    SkIconButton(
                        icon = Icons.Outlined.ZoomOutMap,
                        contentDescription = "全程概览",
                        onClick = { overview() },
                        tint = p.textMid,
                    )
                    Spacer(Modifier.weight(1f))
                }

                if (points.size < 2 && points.isNotEmpty()) {
                    Text(
                        text = "该定位来源的 HA 定位历史不足，扩大时间范围或等待更多定位上报后即可回放移动路径。",
                        style = t.fontXS.copy(color = p.warn),
                    )
                }
                if (points.isNotEmpty()) {
                    // 清除行程是低频破坏性操作：收成右对齐小胶囊，不再占满一整行抢焦点
                    SkButton(
                        text = "清除行程",
                        onClick = { clearTrack(); settingsOpen = true },
                        style = SkButtonStyle.Danger,
                        fillWidth = false,
                        modifier = Modifier.align(Alignment.End),
                    )
                }
            }
        }

        // 定位来源选择：底部弹层（来源多、名字长，直接铺在面板里会把卡片撑成一张长表）
        if (sourcePickerOpen) {
            GlassSheet(
                title = "选择定位来源",
                onDismissRequest = { sourcePickerOpen = false },
                scrollableContent = true,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(t.space2)) {
                    sources.forEach { src ->
                        SkGlassOption(
                            title = src.name,
                            subtitle = if (src.isLocationSensor) "设备下的「所在位置」传感器" else "HA 实体",
                            selected = selectedEntity == src.entityId,
                            onClick = {
                                selectedEntity = src.entityId
                                sourcePickerOpen = false
                            },
                        )
                    }
                }
            }
        }
    }
}

/** 设置卡里的小节标题：给时间范围、地图样式这类选项组一个轻量分组名。 */
@Composable
private fun TrackSectionLabel(text: String) {
    val p = LocalPalette.current
    Text(
        text = text,
        style = DesignTokens.fontXS.copy(color = p.textLow),
        modifier = Modifier.padding(top = 2.dp),
    )
}
