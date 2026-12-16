package cn.stickykee.weathertheme.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import cn.stickykee.weathertheme.data.RefreshPolicy

/** 每 30 分钟一次的天气后台刷新调度（AlarmManager，无需前台服务）。 */
object WeatherRefreshScheduler {

    private const val REQUEST_CODE = 4201
    const val ACTION = "cn.stickykee.weathertheme.ACTION_REFRESH_WEATHER"

    fun schedule(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = pendingIntent(context)
        val triggerAt = System.currentTimeMillis() + RefreshPolicy.INTERVAL_MS
        runCatching {
            alarmManager.setInexactRepeating(
                AlarmManager.RTC,
                triggerAt,
                RefreshPolicy.INTERVAL_MS,
                pendingIntent,
            )
        }
    }

    fun cancel(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching { alarmManager.cancel(pendingIntent(context)) }
    }

    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, WeatherRefreshReceiver::class.java).setAction(ACTION)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
