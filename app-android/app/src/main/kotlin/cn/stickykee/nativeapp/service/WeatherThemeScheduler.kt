package cn.stickykee.nativeapp.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import cn.stickykee.nativeapp.common.weather.WeatherRefreshPolicy
import cn.stickykee.nativeapp.receiver.WeatherThemeRefreshReceiver

/** 天气主题后台刷新调度：每 30 分钟触发一次（AlarmManager，无需前台服务）。 */
object WeatherThemeScheduler {

    const val ACTION = "cn.stickykee.nativeapp.WEATHER_THEME_REFRESH"
    private const val REQUEST_CODE = 4202

    fun schedule(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val triggerAt = System.currentTimeMillis() + WeatherRefreshPolicy.INTERVAL_MS
        runCatching {
            alarmManager.setInexactRepeating(
                AlarmManager.RTC,
                triggerAt,
                WeatherRefreshPolicy.INTERVAL_MS,
                pendingIntent(context),
            )
        }
    }

    fun cancel(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching { alarmManager.cancel(pendingIntent(context)) }
    }

    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, WeatherThemeRefreshReceiver::class.java).setAction(ACTION)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
