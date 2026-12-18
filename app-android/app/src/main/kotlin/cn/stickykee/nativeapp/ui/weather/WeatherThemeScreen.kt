package cn.stickykee.nativeapp.ui.weather

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.weather.Season
import cn.stickykee.nativeapp.common.weather.WeatherKind
import cn.stickykee.nativeapp.common.weather.WeatherOverride
import cn.stickykee.nativeapp.common.weather.WeatherPeriod
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkButtonStyle
import cn.stickykee.nativeapp.ui.design.SkChip
import cn.stickykee.nativeapp.ui.design.SkRow
import cn.stickykee.nativeapp.ui.design.SkSectionLabel
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkSwitch
import cn.stickykee.nativeapp.ui.design.SkTopBar
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.design.skGlow
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.TextStyle as JavaTextStyle
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 天气主题（设置二级页）：8 种天气 × 6 个时段动态主题。
 * 视觉与动画移植自开源项目 greywen/web-weather（MIT），素材使用其云层与烟雾纹理。
 *  - 顶部实时预览：Canvas 逐帧渲染与全局背景完全一致的天气场景；
 *  - 默认自动跟随实时天气与当前时间；可手动挑选任意组合（含雨天/冰雹的雷暴开关）；
 *  - 可选「设为全局动态背景」，开启后全应用页面共用此动态背景（默认关闭，不影响原有界面）；
 *  - 天气数据来自 Open-Meteo（免费、免 Key），每 30 分钟自动刷新。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WeatherThemeScreen(onBack: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val runtime = WeatherThemeRuntime

    LaunchedEffect(Unit) { runtime.load(context) }

    var nowMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    // 预览动画逐帧驱动（页面销毁即停止，不占用后台资源）
    val timeNanos = remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { timeNanos.value = it }
        }
    }

    var hasLocationPermission by remember { mutableStateOf(WeatherLocation.hasPermission(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        if (result.values.any { it }) {
            hasLocationPermission = true
            runtime.refresh(context, userTriggered = true)
        } else {
            Toast.makeText(context, "未授权定位，使用默认位置（上海）", Toast.LENGTH_SHORT).show()
        }
    }

    // 季节预览：仅作用于本页预览画布，不写入偏好、不影响全局背景
    var previewSeason by remember { mutableStateOf<Season?>(null) }
    val theme = runtime.theme
    val previewTheme = remember(theme, previewSeason) {
        previewSeason?.let { theme.previewSeason(it) } ?: theme
    }
    val transition = rememberWeatherThemeTransition(previewTheme)
    val assets = rememberWeatherSceneAssets()
    val snapshot = runtime.snapshot

    val dateTime = remember(nowMillis / 1000) {
        LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), ZoneId.systemDefault())
    }
    val timeText = String.format(Locale.US, "%02d:%02d", dateTime.hour, dateTime.minute)
    val dateText = "${dateTime.monthValue}月${dateTime.dayOfMonth}日 ${
        dateTime.dayOfWeek.getDisplayName(JavaTextStyle.FULL, Locale.CHINA)
    }"
    val shadow = Shadow(color = Color(0x66000000), offset = Offset(0f, 2f), blurRadius = 8f)

    Scaffold(
        containerColor = Color.Transparent,
        topBar = { SkTopBar(title = "天气主题", onBack = onBack) },
    ) { padding ->
        Box(Modifier.fillMaxSize().skGlow(p.accentInk)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .navigationBarsPadding()
                    .padding(horizontal = Sk.pageH)
                    .padding(top = 6.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // ---------- 实时预览（固定，不随下方设置项滚动） ----------
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp)
                        .clip(Sk.shape())
                        .background(Color.Black),
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        val t = (timeNanos.value % 86_400_000_000_000L) / 1_000_000_000f
                        drawWeatherThemeTransition(transition, t, assets)
                    }
                    // 上下压暗，保证预览文字可读
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color(0x44000000),
                                        Color.Transparent,
                                        Color.Transparent,
                                        Color(0x88000000),
                                    ),
                                ),
                            ),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = snapshot?.placeName?.takeIf { it.isNotBlank() } ?: "正在定位…",
                                style = TextStyle(color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, shadow = shadow),
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                            )
                            Text(
                                text = previewTheme.fullTitle,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(Color.White.copy(alpha = 0.16f))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                style = TextStyle(color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium),
                            )
                        }
                        Column {
                            Text(
                                text = timeText,
                                style = TextStyle(color = Color.White, fontSize = 44.sp, fontWeight = FontWeight.Light, shadow = shadow),
                            )
                            Text(
                                text = dateText,
                                style = TextStyle(color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, shadow = shadow),
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = snapshot?.let {
                                    "${it.temperature.roundToInt()}°  ${WeatherKind.detailLabel(it.weatherCode)}" +
                                        "  ·  最高 ${it.tempMax.roundToInt()}° / 最低 ${it.tempMin.roundToInt()}°"
                                } ?: "天气加载中…",
                                style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, shadow = shadow),
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                // ---------- 模式与全局开关 ----------
                SkSurface(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(6.dp)) {
                    SkRow(
                        title = "自动跟随天气与时间",
                        sub = "按实时天气代码与当前时刻自动匹配（默认）",
                        trailing = {
                            SkSwitch(
                                checked = runtime.auto,
                                onCheckedChange = { runtime.setAuto(context, it) },
                            )
                        },
                    )
                    Spacer(Modifier.height(2.dp))
                    SkRow(
                        title = "设为全局动态背景",
                        sub = if (runtime.enabled) "已启用：全应用共用动态天气背景，界面配色 / 卡片 / 文字自动随天气场景与当前主题强调色融合" else "开启后替换当前壁纸；关闭则完全恢复原有背景",
                        trailing = {
                            SkSwitch(
                                checked = runtime.enabled,
                                onCheckedChange = { on ->
                                    runtime.setEnabled(context, on)
                                    Toast.makeText(
                                        context,
                                        if (on) "已启用天气主题，界面配色已随天气与当前主题融合" else "已恢复原有背景与主题配色",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                },
                            )
                        },
                    )
                }

                // ---------- 季节预览（仅影响本页预览） ----------
                SkSurface(modifier = Modifier.fillMaxWidth()) {
                    SkSectionLabel(text = "季节预览", count = "仅预览")
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "临时预览四季的天空色调与季节动效，不改变当前真实季节与全局背景",
                        style = SkType.sub,
                        color = p.textMid,
                    )
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val options: List<Pair<String, Season?>> = listOf(
                            "自动" to null,
                            "春 · 花瓣" to Season.SPRING,
                            "夏 · 萤火" to Season.SUMMER,
                            "秋 · 银杏" to Season.AUTUMN,
                            "冬 · 冰晶" to Season.WINTER,
                        )
                        options.forEach { (label, season) ->
                            SkChip(
                                text = label,
                                selected = previewSeason == season,
                                onClick = { previewSeason = season },
                            )
                        }
                    }
                    if (previewSeason != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = if (previewSeason == Season.SUMMER) "夏季萤火虫仅在夜晚出现，可配合下方「手动主题 · 时间段」选择夜晚查看" else "正在预览：${previewTheme.seasonLabel} · 实际季节仍为 ${theme.seasonLabel}",
                            style = SkType.sub,
                            color = p.accentInk,
                        )
                    }
                }

                // ---------- 手动主题 ----------
                SkSurface(modifier = Modifier.fillMaxWidth()) {
                    val active = runtime.override ?: WeatherOverride(theme.kind, theme.period)
                    SkSectionLabel(text = "手动主题 · 天气类型", count = "${WeatherKind.entries.size}")
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        WeatherKind.entries.forEach { kind ->
                            SkChip(
                                text = kind.label,
                                selected = !runtime.auto && active.kind == kind,
                                onClick = {
                                    runtime.setOverride(context, WeatherOverride(kind, active.period))
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    SkSectionLabel(text = "手动主题 · 时间段", count = "${WeatherPeriod.entries.size}")
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        WeatherPeriod.entries.forEach { period ->
                            SkChip(
                                text = period.label,
                                selected = !runtime.auto && active.period == period,
                                onClick = {
                                    runtime.setOverride(context, WeatherOverride(active.kind, period))
                                },
                            )
                        }
                    }
                    if (!runtime.auto) {
                        Spacer(Modifier.height(10.dp))
                        SkButton(
                            text = "恢复自动跟随",
                            onClick = { runtime.setAuto(context, true) },
                            style = SkButtonStyle.Secondary,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = buildString {
                            append("当前：")
                            append(if (runtime.auto) "自动" else "手动")
                            append(" · ${theme.title} · ${theme.seasonLabel}")
                            append("  |  动画：")
                            append(sceneElements(theme.kind, theme.config.thunder))
                            append(if (theme.lowEnd) "  |  低端机粒子减半" else "")
                        },
                        style = SkType.sub,
                        color = p.textMid,
                    )
                }

                // ---------- 实时天气 ----------
                SkSurface(modifier = Modifier.fillMaxWidth()) {
                    SkSectionLabel(text = "实时天气", count = if (runtime.refreshing) "刷新中" else null)
                    Spacer(Modifier.height(8.dp))
                    val snap = snapshot
                    if (snap != null) {
                        Text(
                            text = "${snap.placeName.ifBlank { "当前位置" }} · ${snap.temperature.roundToInt()}° ${WeatherKind.detailLabel(snap.weatherCode)}",
                            style = SkType.rowTitle,
                            color = p.textHi,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = String.format(
                                Locale.US,
                                "坐标 %.4f, %.4f · 更新时间 %s",
                                snap.latitude,
                                snap.longitude,
                                formatUpdatedAt(snap.updatedAtMillis),
                            ),
                            style = SkType.sub,
                            color = p.textMid,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "刷新周期：每 30 分钟自动刷新（前台 + 后台闹钟）",
                            style = SkType.sub,
                            color = p.textLow,
                        )
                    } else {
                        Text(
                            text = "暂无天气数据，点击下方按钮获取",
                            style = SkType.sub,
                            color = p.textMid,
                        )
                    }
                    if (runtime.message.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(text = runtime.message, style = SkType.sub, color = p.accentInk)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SkButton(
                            text = if (runtime.refreshing) "刷新中…" else "立即刷新天气",
                            onClick = { runtime.refresh(context, userTriggered = true) },
                            enabled = !runtime.refreshing,
                            loading = runtime.refreshing,
                            modifier = Modifier.weight(1f),
                        )
                        if (!hasLocationPermission) {
                            SkButton(
                                text = "授权定位",
                                onClick = {
                                    permissionLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.ACCESS_COARSE_LOCATION,
                                            Manifest.permission.ACCESS_FINE_LOCATION,
                                        ),
                                    )
                                },
                                style = SkButtonStyle.Secondary,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                }
            }
        }
    }
}

/** 各天气类型对应的动画元素说明（对齐开源项目 WeatherCanvas 实现的动效）。 */
private fun sceneElements(kind: WeatherKind, thunder: Boolean): String = when (kind) {
    WeatherKind.SUNNY -> "太阳光晕 / 镜头光斑 / 地面反光"
    WeatherKind.CLOUDY -> "三层视差云层"
    WeatherKind.OVERCAST -> "厚云层 / 阴沉天空"
    WeatherKind.DRIZZLE -> "细雨丝 / 稀疏水花"
    WeatherKind.RAINY -> "雨丝 / 地面水花" + if (thunder) " / 分叉闪电" else ""
    WeatherKind.MODERATE_RAIN -> "中雨雨丝 / 地面水花" + if (thunder) " / 分叉闪电" else ""
    WeatherKind.HEAVY_RAIN -> "密集雨丝 / 密集水花" + if (thunder) " / 分叉闪电" else ""
    WeatherKind.STORM -> "暴雨雨幕 / 密集水花" + if (thunder) " / 分叉闪电" else ""
    WeatherKind.THUNDERSTORM -> "雷雨雨幕 / 分叉闪电 / 全屏闪光"
    WeatherKind.LIGHT_SNOW -> "小雪飘落 / 薄积雪（随温度融化）"
    WeatherKind.SNOWY -> "中雪飘落 / 积雪（随温度融化）"
    WeatherKind.HEAVY_SNOW -> "大雪 / 厚积雪（随温度融化）"
    WeatherKind.FOGGY -> "雾团 / 烟雾纹理 / 渐变洗底"
    WeatherKind.ICY -> "冰蓝天空 / 夜晚压暗"
    WeatherKind.HAIL -> "冰雹 / 弹跳碎屑 / 地面积冰 / 背景雨" + if (thunder) " / 闪电" else ""
    WeatherKind.SANDSTORM -> "沙粒 / 飞散碎屑 / 地面扬沙 / 沙尘带"
}

private fun formatUpdatedAt(millis: Long): String =
    LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())
        .let { String.format(Locale.US, "%02d-%02d %02d:%02d", it.monthValue, it.dayOfMonth, it.hour, it.minute) }
