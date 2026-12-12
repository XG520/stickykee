package cn.stickykee.nativeapp.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cn.stickykee.nativeapp.service.NativePrefs
import cn.stickykee.nativeapp.service.NotificationService
import cn.stickykee.nativeapp.service.StockReminderScheduler

/**
 * 每日库存提醒：由 AlarmManager 定点触发（对齐 Web 端 stockReminder 的后台提醒语义），
 * 正文是库存页最近一次刷新时写入的摘要；开机后重新排程，每次触发后顺延到次日。
 */
class StockReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (!NativePrefs.isStockReminderEnabled(context)) return

        if (intent.action.equals(Intent.ACTION_BOOT_COMPLETED, ignoreCase = true)) {
            StockReminderScheduler.apply(context)
            return
        }

        NotificationService.showStockReminder(context, NativePrefs.stockReminderSummary(context))
        StockReminderScheduler.apply(context)
    }
}
