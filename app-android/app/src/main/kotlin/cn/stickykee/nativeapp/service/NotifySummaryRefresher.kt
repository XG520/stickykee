package cn.stickykee.nativeapp.service

import android.content.Context
import cn.stickykee.nativeapp.common.api.ApiClient
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.api.RecurringApi
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.thread

/**
 * 冷启动时预生成「账单到期 / 预算超支」两条提醒摘要并写进 prefs。
 *
 * 后台 Receiver 没有登录态也没有协程，只能在页面里把正文算好；
 * 但用户很少主动打开周期账单页 / 预算页，所以这里在启动时补算一次，
 * 保证到点提醒有内容可弹。只抓取已开启的类型，省流量。
 */
object NotifySummaryRefresher {

    fun refreshAsync(context: Context) {
        val billOn = NativePrefs.isNotifyEnabled(context, NativePrefs.NotifyType.BILL)
        val budgetOn = NativePrefs.isNotifyEnabled(context, NativePrefs.NotifyType.BUDGET)
        if (!billOn && !budgetOn) return
        val base = NativePrefs.baseUrl(context)
        val token = NativePrefs.token(context)
        if (base.isBlank() || token.isBlank()) return
        val app = context.applicationContext
        thread(name = "sk-notify-summary") {
            runCatching {
                val api = ApiClient(base).also { it.configureAuth(token) }
                runBlocking {
                    if (billOn) {
                        val items = runCatching { RecurringApi(api).listRecurring() }.getOrNull()
                        if (items != null) {
                            NativePrefs.setBillReminderSummary(context, NotifySummaries.billSummary(items))
                        }
                    }
                    if (budgetOn) {
                        val stats = runCatching { FinanceApi(api).stats() }.getOrNull()
                        if (stats != null) {
                            NativePrefs.setBudgetReminderSummary(
                                context,
                                NotifySummaries.budgetSummary(stats.budgets),
                            )
                        }
                    }
                }
                DailyNotifyScheduler.apply(app)
            }
        }
    }
}
