package cn.stickykee.nativeapp.ui.weather

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.stickykee.nativeapp.common.weather.WeatherOverride
import cn.stickykee.nativeapp.common.weather.WeatherRefreshPolicy
import cn.stickykee.nativeapp.common.weather.WeatherSimulation
import cn.stickykee.nativeapp.common.weather.WeatherTheme
import cn.stickykee.nativeapp.common.weather.WeatherThemeResolver
import cn.stickykee.nativeapp.common.weather.decodeWeatherOverride
import cn.stickykee.nativeapp.common.weather.encode
import cn.stickykee.nativeapp.service.WeatherThemeScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Calendar
import java.util.Locale

/**
 * 天气主题运行时（对齐 ThemeRuntime 的单例状态风格）：
 *  - 天气主题默认关闭，开启后作为全局动态背景替换现有壁纸层；
 *  - 默认自动跟随实时天气与当前时刻（0–24h），可切换为手动主题（天气类型 + 时间段）；
 *  - 天气每 30 分钟刷新（前台惰性检查 + 后台 AlarmManager 闹钟）；
 *  - 视觉与动画移植自开源项目 greywen/web-weather（MIT）。
 *
 * 所有可观察状态都是 Compose snapshot state，读取即订阅，切换即时生效。
 */
object WeatherThemeRuntime {

    /** 是否启用为全局动态背景（默认 false，保持原有行为不变）。 */
    var enabled by mutableStateOf(false)
        private set

    /** 自动跟随天气与时间（默认 true）。 */
    var auto by mutableStateOf(true)
        private set

    /** 手动主题（auto=false 时生效）。 */
    var override by mutableStateOf<WeatherOverride?>(null)
        private set

    /** 手动模式下是否开启雷暴（仅雨天/冰雹有效）。 */
    var thunder by mutableStateOf(false)
        private set

    var snapshot by mutableStateOf<WeatherSnapshot?>(null)
        private set

    var refreshing by mutableStateOf(false)
        private set

    var message by mutableStateOf("")
        private set

    /** 低端机判定：低内存设备或核心数 ≤ 4 → 粒子预算减半。 */
    var lowEnd by mutableStateOf(false)
        private set

    private var loaded = false
    private var minuteTick by mutableStateOf(System.currentTimeMillis() / 60_000L)
    private var prefsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** 当前生效主题（读取即订阅天气、模式、时间与低端机标记）。 */
    val theme: WeatherTheme
        get() {
            // 订阅分钟刻度：时刻/昼夜压暗/太阳位置随时间自动推进
            @Suppress("UNUSED_VARIABLE") val tick = minuteTick
            val cal = Calendar.getInstance()
            return WeatherThemeResolver.resolve(
                metrics = snapshot?.toMetrics(),
                hour = cal.get(Calendar.HOUR_OF_DAY),
                minute = cal.get(Calendar.MINUTE),
                manual = if (auto) null else override,
                lowEnd = lowEnd,
                month = cal.get(Calendar.MONTH) + 1,
                day = cal.get(Calendar.DAY_OF_MONTH),
            )
        }

    /** 供设置主页展示的状态摘要。 */
    val summary: String
        get() {
            if (!enabled) return "未开启"
            return if (auto) "自动 · ${theme.solarTerm.ifBlank { theme.seasonLabel }}" else "手动 · ${theme.solarTerm.ifBlank { theme.seasonLabel }}"
        }

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val app = context.applicationContext
        enabled = WeatherThemeStore.isEnabled(app)
        auto = WeatherThemeStore.isAuto(app)
        override = decodeWeatherOverride(WeatherThemeStore.loadManual(app))
        thunder = WeatherThemeStore.isThunder(app)
        snapshot = WeatherThemeStore.loadSnapshot(app)
        lowEnd = detectLowEnd(app)

        prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null) return@OnSharedPreferenceChangeListener
            // 后台刷新写入新快照后同步到运行时（主线程更新 snapshot 状态）
            scope.launch {
                snapshot = WeatherThemeStore.loadSnapshot(app)
            }
        }.also { WeatherThemeStore.prefs(app).registerOnSharedPreferenceChangeListener(it) }

        if (enabled) WeatherThemeScheduler.schedule(app) else WeatherThemeScheduler.cancel(app)
        // 分钟刻度：让时间和时段自动推进（60s 检查一次，仅主题开启时才刷新天气，避免关闭时后台空转）
        scope.launch {
            var lastAttemptAt = 0L
            while (true) {
                minuteTick = System.currentTimeMillis() / 60_000L
                // 主题开启且数据过期时拉取最新天气；失败后 5 分钟内不重复请求，避免断网时反复打网络
                val now = System.currentTimeMillis()
                val cur = snapshot
                if (enabled &&
                    (cur == null || WeatherRefreshPolicy.isStale(cur.updatedAtMillis, now)) &&
                    (lastAttemptAt == 0L || now - lastAttemptAt >= 5 * 60_000L)
                ) {
                    lastAttemptAt = now
                    refresh(app, userTriggered = false)
                }
                delay(60_000L)
            }
        }
        if (enabled) {
            val cached = snapshot
            if (cached == null || WeatherRefreshPolicy.isStale(cached.updatedAtMillis, System.currentTimeMillis())) {
                refresh(app, userTriggered = false)
            }
        }
    }

    fun setEnabled(context: Context, on: Boolean) {
        enabled = on
        val app = context.applicationContext
        WeatherThemeStore.setEnabled(app, on)
        if (on) {
            WeatherThemeScheduler.schedule(app)
            val cached = snapshot
            if (cached == null || WeatherRefreshPolicy.isStale(cached.updatedAtMillis, System.currentTimeMillis())) {
                refresh(app, userTriggered = false)
            }
        } else {
            WeatherThemeScheduler.cancel(app)
        }
    }

    fun setAuto(context: Context, on: Boolean) {
        auto = on
        WeatherThemeStore.setAuto(context.applicationContext, on)
    }

    fun setOverride(context: Context, next: WeatherOverride) {
        // 手动切换天气时随机生成风向/风力（如原项目 wind：正=向右，负=向左）
        val resolved = if (next.wind == 0f) {
            next.copy(wind = WeatherSimulation.randomManualWind(next.kind))
        } else next
        override = resolved
        auto = false
        val app = context.applicationContext
        WeatherThemeStore.saveManual(app, resolved.encode())
        WeatherThemeStore.setAuto(app, false)
    }

    fun setThunder(context: Context, on: Boolean) {
        thunder = on
        WeatherThemeStore.setThunder(context.applicationContext, on)
    }

    fun refresh(context: Context, userTriggered: Boolean = false) {
        if (refreshing) return
        refreshing = true
        val app = context.applicationContext
        scope.launch {
            val result = runCatching { WeatherRepository.refreshWithLocation(app) }
            val fresh = result.getOrNull()
            if (fresh != null) {
                snapshot = fresh
                message = "已更新（${formatClock(fresh.updatedAtMillis)}）"
            } else {
                message = if (userTriggered) {
                    "刷新失败：${result.exceptionOrNull()?.message ?: "请检查网络"}"
                } else if (snapshot == null) {
                    "暂无天气数据，使用默认主题"
                } else {
                    "天气获取失败，继续使用缓存"
                }
            }
            refreshing = false
        }
    }

    private fun detectLowEnd(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val lowRam = am?.isLowRamDevice == true
        return lowRam || Runtime.getRuntime().availableProcessors() <= 4
    }

    private fun formatClock(millis: Long): String =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())
            .let { String.format(Locale.US, "%02d:%02d", it.hour, it.minute) }
}
