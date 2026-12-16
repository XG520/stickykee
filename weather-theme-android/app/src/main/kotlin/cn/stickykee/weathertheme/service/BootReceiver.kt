package cn.stickykee.weathertheme.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 开机后恢复 30 分钟刷新闹钟。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            WeatherRefreshScheduler.schedule(context.applicationContext)
        }
    }
}
