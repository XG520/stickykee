package cn.stickykee.weathertheme.ui

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.stickykee.weathertheme.data.RefreshPolicy
import cn.stickykee.weathertheme.data.ThemeSettings
import cn.stickykee.weathertheme.data.WeatherRepository
import cn.stickykee.weathertheme.data.WeatherSnapshot
import cn.stickykee.weathertheme.data.WeatherStore
import cn.stickykee.weathertheme.location.LocationProvider
import cn.stickykee.weathertheme.service.WeatherRefreshScheduler
import cn.stickykee.weathertheme.theme.ThemeOverride
import cn.stickykee.weathertheme.theme.ThemeResolver
import cn.stickykee.weathertheme.theme.ThemeSpec
import cn.stickykee.weathertheme.theme.WeatherCondition
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.TextStyle as JavaTextStyle
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun WeatherScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var nowMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var snapshot by remember { mutableStateOf(WeatherStore.loadSnapshot(context)) }
    var settings by remember { mutableStateOf(WeatherStore.loadThemeSettings(context)) }
    var refreshing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }

    val lowEnd = remember {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val lowRam = am?.isLowRamDevice == true
        val cores = Runtime.getRuntime().availableProcessors()
        lowRam || cores <= 4
    }

    // 刷新天气（手动或自动）
    fun refreshWeather(userTriggered: Boolean) {
        if (refreshing) return
        refreshing = true
        scope.launch {
            val result = runCatching { WeatherRepository.refreshWithLocation(context) }
            val fresh = result.getOrNull()
            if (fresh != null) {
                snapshot = fresh
                message = "已更新（${formatClock(fresh.updatedAtMillis)}）"
            } else if (userTriggered) {
                message = result.exceptionOrNull()?.message?.let { "刷新失败：$it" } ?: "刷新失败，请检查网络"
            }
            refreshing = false
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        if (result.values.any { it }) {
            message = "已获取定位权限，正在更新位置与天气"
            refreshWeather(false)
        } else {
            message = "未授权定位，使用默认位置（上海）"
        }
    }

    // 时钟每秒更新
    LaunchedEffect(Unit) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    // 首次进入：读取缓存；过期则刷新；调度 30 分钟后台刷新
    LaunchedEffect(Unit) {
        WeatherRefreshScheduler.schedule(context)
        val cached = snapshot
        if (cached == null || RefreshPolicy.isStale(cached.updatedAtMillis, System.currentTimeMillis())) {
            refreshWeather(false)
        }
        if (!LocationProvider.hasPermission(context)) {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                ),
            )
        }
        // 前台常驻时也按 30 分钟节奏检查一次
        while (true) {
            delay(60_000L)
            val current = snapshot
            if (current == null || RefreshPolicy.isStale(current.updatedAtMillis, System.currentTimeMillis())) {
                refreshWeather(false)
            }
        }
    }

    // 页面暂停时停止逐帧渲染，后台不消耗 CPU / 内存
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    resumed = true
                    snapshot = WeatherStore.loadSnapshot(context)
                }
                Lifecycle.Event.ON_PAUSE -> resumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 帧时钟：仅在前台运行时驱动动画
    val timeNanos = remember { mutableStateOf(0L) }
    LaunchedEffect(resumed) {
        if (resumed) {
            while (true) {
                withFrameNanos { timeNanos.value = it }
            }
        }
    }

    val dateTime = remember(nowMillis / 1000) {
        LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), ZoneId.systemDefault())
    }
    val hour = dateTime.hour
    val minute = dateTime.minute
    val timeText = String.format(Locale.US, "%02d:%02d", hour, minute)
    val dateText = "${dateTime.monthValue}月${dateTime.dayOfMonth}日 ${
        dateTime.dayOfWeek.getDisplayName(JavaTextStyle.FULL, Locale.CHINA)
    }"

    val manual = if (settings.auto) null else settings.override
    val theme: ThemeSpec = remember(snapshot?.weatherCode, manual, hour, minute, lowEnd) {
        ThemeResolver.resolve(
            weatherCode = snapshot?.weatherCode,
            hour = hour,
            minute = minute,
            manual = manual,
            lowEnd = lowEnd,
        )
    }

    val compact = LocalConfiguration.current.screenHeightDp < 600
    val textShadow = Shadow(color = Color(0x59000000), offset = Offset(0f, 2f), blurRadius = 8f)
    val primaryText = Color.White
    val secondaryText = Color.White.copy(alpha = 0.82f)

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        WeatherScene(
            target = theme,
            timeNanos = timeNanos,
            modifier = Modifier.fillMaxSize(),
        )
        // 上下暗角，保证浅色天空下文字依然清晰
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0x40000000),
                            Color.Transparent,
                            Color.Transparent,
                            Color(0x66000000),
                        ),
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp, vertical = 10.dp),
        ) {
            // 顶部：位置 + 操作按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.LocationOn,
                    contentDescription = null,
                    tint = secondaryText,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = snapshot?.placeName?.takeIf { it.isNotBlank() } ?: "正在定位…",
                        style = TextStyle(color = primaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium, shadow = textShadow),
                        maxLines = 1,
                    )
                    Text(
                        text = if (settings.auto) "自动 · ${theme.condition.label} · ${theme.period.label}" else "手动 · ${theme.title}",
                        style = TextStyle(color = secondaryText, fontSize = 11.sp, shadow = textShadow),
                        maxLines = 1,
                    )
                }
                if (refreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color.White,
                    )
                } else {
                    IconButton(onClick = { refreshWeather(true) }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新天气", tint = primaryText)
                    }
                }
                IconButton(onClick = { showSettings = true }) {
                    Icon(Icons.Filled.Settings, contentDescription = "主题设置", tint = primaryText)
                }
            }

            // 中部：时间、日期、天气
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = timeText,
                    style = TextStyle(
                        color = primaryText,
                        fontSize = if (compact) 66.sp else 92.sp,
                        fontWeight = FontWeight.Light,
                        letterSpacing = 2.sp,
                        shadow = textShadow,
                    ),
                    maxLines = 1,
                )
                Text(
                    text = dateText,
                    style = TextStyle(color = secondaryText, fontSize = 15.sp, shadow = textShadow),
                )
                Spacer(Modifier.height(if (compact) 12.dp else 22.dp))

                val snap = snapshot
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = snap?.let { "${it.temperature.roundToInt()}°" } ?: "--°",
                        style = TextStyle(
                            color = primaryText,
                            fontSize = if (compact) 40.sp else 48.sp,
                            fontWeight = FontWeight.Light,
                            shadow = textShadow,
                        ),
                    )
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(
                            text = snap?.let { WeatherCondition.detailLabel(it.weatherCode) } ?: "获取天气中…",
                            style = TextStyle(color = primaryText, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, shadow = textShadow),
                        )
                        Text(
                            text = snap?.let { "体感 ${it.apparentTemperature.roundToInt()}°" } ?: " ",
                            style = TextStyle(color = secondaryText, fontSize = 13.sp, shadow = textShadow),
                        )
                    }
                }
                if (snap != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "最高 ${snap.tempMax.roundToInt()}° / 最低 ${snap.tempMin.roundToInt()}°  ·  湿度 ${snap.humidity}%  ·  风速 ${snap.windSpeed.roundToInt()} km/h",
                        style = TextStyle(color = secondaryText, fontSize = 12.sp, shadow = textShadow),
                        textAlign = TextAlign.Center,
                    )
                }
            }

            // 底部：当前主题徽标与设置入口
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "当前主题：${theme.title}",
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.14f))
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    style = TextStyle(color = primaryText, fontSize = 12.sp, fontWeight = FontWeight.Medium),
                )
                Spacer(Modifier.height(6.dp))
                val updatedText = snapshot?.let { "更新于 ${formatClock(it.updatedAtMillis)} · 每 30 分钟自动刷新" } ?: "每 30 分钟自动刷新"
                Text(
                    text = if (message.isNotBlank()) "$updatedText · $message" else updatedText,
                    style = TextStyle(color = secondaryText, fontSize = 10.sp, shadow = textShadow),
                    maxLines = 1,
                )
                Spacer(Modifier.height(2.dp))
            }
        }
    }

    if (showSettings) {
        WeatherSettingsSheet(
            settings = settings,
            currentTheme = theme,
            snapshot = snapshot,
            refreshing = refreshing,
            message = message,
            hasLocationPermission = LocationProvider.hasPermission(context),
            onAutoChange = { auto ->
                val updated = if (auto) {
                    ThemeSettings(auto = true, override = settings.override)
                } else {
                    ThemeSettings(
                        auto = false,
                        override = settings.override ?: ThemeOverride(theme.condition, theme.period),
                    )
                }
                settings = updated
                WeatherStore.saveThemeSettings(context, updated)
            },
            onSelectOverride = { override ->
                val updated = ThemeSettings(auto = false, override = override)
                settings = updated
                WeatherStore.saveManualTheme(context, override)
            },
            onRefresh = { refreshWeather(true) },
            onRequestLocation = {
                permissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                        Manifest.permission.ACCESS_FINE_LOCATION,
                    ),
                )
            },
            onDismiss = { showSettings = false },
        )
    }
}

private fun formatClock(millis: Long): String =
    LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())
        .let { String.format(Locale.US, "%02d:%02d", it.hour, it.minute) }

@Suppress("unused")
private fun snapshotAgeText(snapshot: WeatherSnapshot?): String {
    if (snapshot == null) return "暂无数据"
    val minutes = (System.currentTimeMillis() - snapshot.updatedAtMillis) / 60_000
    return when {
        minutes < 1 -> "刚刚"
        minutes < 60 -> "$minutes 分钟前"
        else -> "${minutes / 60} 小时前"
    }
}
