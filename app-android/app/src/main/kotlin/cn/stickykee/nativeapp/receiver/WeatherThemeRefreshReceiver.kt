package cn.stickykee.nativeapp.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cn.stickykee.nativeapp.service.WeatherThemeScheduler
import cn.stickykee.nativeapp.ui.weather.WeatherRepository
import cn.stickykee.nativeapp.ui.weather.WeatherThemeStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 天气主题后台刷新 / 开机恢复：
 *  - ACTION_WEATHER_THEME_REFRESH：每 30 分钟拉取一次天气写入本地缓存；
 *  - BOOT_COMPLETED：重新排程 30 分钟闹钟。
 */
class WeatherThemeRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            WeatherThemeScheduler.ACTION -> {
                // 主题未开启时不拉取天气、不启动网络/定位，避免后台无效耗电
                if (!WeatherThemeStore.isEnabled(app)) {
                    WeatherThemeScheduler.cancel(app)
                    return
                }
                val pendingResult = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        runCatching { WeatherRepository.refreshBackground(app) }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
            Intent.ACTION_BOOT_COMPLETED ->
                if (WeatherThemeStore.isEnabled(app)) WeatherThemeScheduler.schedule(app) else WeatherThemeScheduler.cancel(app)
        }
    }
}
