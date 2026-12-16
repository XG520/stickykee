package cn.stickykee.nativeapp.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cn.stickykee.nativeapp.service.WeatherThemeScheduler
import cn.stickykee.nativeapp.ui.weather.WeatherRepository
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
                val pendingResult = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        runCatching { WeatherRepository.refreshBackground(app) }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
            Intent.ACTION_BOOT_COMPLETED -> WeatherThemeScheduler.schedule(app)
        }
    }
}
