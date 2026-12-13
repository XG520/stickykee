package cn.stickykee.nativeapp.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cn.stickykee.nativeapp.service.DailyNotifyScheduler
import cn.stickykee.nativeapp.service.NativePrefs
import cn.stickykee.nativeapp.service.NotificationService

/**
 * 账单到期 / 预算提醒的触发点。
 *
 * 正文不在这里算：Receiver 跑在后台、没有协程也没有登录态，直接读
 * 记账页最近一次刷新时写入的摘要（与每日库存提醒同一套做法）。
 */
class BillReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action.equals(Intent.ACTION_BOOT_COMPLETED, ignoreCase = true)) {
            DailyNotifyScheduler.apply(context)
            return
        }

        when (intent.action) {
            DailyNotifyScheduler.ACTION_BILL -> {
                // 摘要为空说明还没有可提醒的账单，不必打扰
                val summary = NativePrefs.billReminderSummary(context)
                if (summary.isNotBlank()) NotificationService.showBillReminder(context, summary)
            }

            DailyNotifyScheduler.ACTION_BUDGET -> {
                val summary = NativePrefs.budgetReminderSummary(context)
                if (summary.isNotBlank()) NotificationService.showBudgetReminder(context, summary)
            }
        }

        // 单次闹钟触发后顺延到次日
        DailyNotifyScheduler.apply(context)
    }
}
