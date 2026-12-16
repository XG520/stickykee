package cn.stickykee.weathertheme.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cn.stickykee.weathertheme.data.WeatherRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 后台每 30 分钟触发一次天气刷新，结果写入本地缓存。 */
class WeatherRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                runCatching { WeatherRepository.refreshBackground(context.applicationContext) }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
