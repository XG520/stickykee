package cn.stickykee.nativeapp.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import cn.stickykee.nativeapp.common.util.StockReminderSchedule
import cn.stickykee.nativeapp.receiver.BillReminderReceiver
import java.util.TimeZone

/**
 * 账单到期 / 预算提醒的每日排程。
 *
 * 与每日库存提醒（StockReminderScheduler）同一套机制：AlarmManager 定点触发 + 开机重排，
 * 精确闹钟不可用时退化为 inexact（可能延迟，但仍会送达）。
 * 两类共用一个 Receiver，用两个 requestCode 区分，互不覆盖。
 */
object DailyNotifyScheduler {

    const val ACTION_BILL = "cn.stickykee.nativeapp.BILL_REMINDER"
    const val ACTION_BUDGET = "cn.stickykee.nativeapp.BUDGET_REMINDER"

    private const val RC_BILL = 11
    private const val RC_BUDGET = 12

    /** 按当前偏好排程两类提醒；任一开关关闭则取消对应的那一个。 */
    fun apply(context: Context) {
        applyOne(context, ACTION_BILL, NativePrefs.NotifyType.BILL, RC_BILL)
        applyOne(context, ACTION_BUDGET, NativePrefs.NotifyType.BUDGET, RC_BUDGET)
    }

    private fun applyOne(context: Context, action: String, type: String, requestCode: Int) {
        val am = alarm(context) ?: return
        val pending = pending(context, action, requestCode)
        if (!NativePrefs.isNotifyEnabled(context, type)) {
            am.cancel(pending)
            return
        }
        val minutes = StockReminderSchedule.parseTimeMinutes(NativePrefs.notifyTime(context, type))
            ?: run {
                am.cancel(pending)
                return
            }
        val now = System.currentTimeMillis()
        val offsetMinutes = TimeZone.getDefault().getOffset(now) / 60_000
        val trigger = StockReminderSchedule.nextTriggerMillis(now, offsetMinutes, minutes)
        if (exactAllowed(context)) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pending)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pending)
        }
    }

    fun exactAllowed(context: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarm(context)?.canScheduleExactAlarms() == true
        } else {
            true
        }
    }.getOrDefault(false)

    private fun pending(context: Context, action: String, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, BillReminderReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun alarm(context: Context): AlarmManager? =
        context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
}
