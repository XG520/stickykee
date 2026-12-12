package cn.stickykee.nativeapp.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import cn.stickykee.nativeapp.common.util.StockReminderSchedule
import cn.stickykee.nativeapp.receiver.StockReminderReceiver
import java.util.TimeZone

/**
 * 每日库存提醒排程：保存偏好后算出下一次触发时刻（今天未到用今天，已过顺延次日）。
 *
 * Android 12+ 精确闹钟需要 SCHEDULE_EXACT_ALARM；未授权时退化为 inexact 闹钟，
 * 提醒仍会送达但可能延迟，UI 上会明确提示。
 */
object StockReminderScheduler {

    const val ACTION = "cn.stickykee.nativeapp.STOCK_REMINDER"

    /** 按当前偏好排下一次提醒；返回是否用精确闹钟。 */
    fun apply(context: Context): Boolean {
        if (!NativePrefs.isStockReminderEnabled(context)) {
            cancel(context)
            return false
        }
        val minutes = StockReminderSchedule.parseTimeMinutes(NativePrefs.stockReminderTime(context))
        if (minutes == null) {
            cancel(context)
            return false
        }
        val am = alarm(context) ?: return false
        val now = System.currentTimeMillis()
        val offsetMinutes = TimeZone.getDefault().getOffset(now) / 60_000
        val trigger = StockReminderSchedule.nextTriggerMillis(now, offsetMinutes, minutes)

        val pending = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, StockReminderReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (exactAllowed(context)) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pending)
            return true
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pending)
        return false
    }

    fun exactAllowed(context: Context): Boolean =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                alarm(context)?.canScheduleExactAlarms() == true
            } else {
                true
            }
        }.getOrDefault(false)

    private fun cancel(context: Context) {
        val am = alarm(context) ?: return
        val pending = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, StockReminderReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching { am.cancel(pending) }
    }

    private fun alarm(context: Context): AlarmManager? =
        context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
}
