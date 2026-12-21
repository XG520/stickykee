package cn.stickykee.nativeapp.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import cn.stickykee.nativeapp.band.BandTelephonyNotifier
import cn.stickykee.nativeapp.band.MiBandRuntime
import cn.stickykee.nativeapp.band.MiBandStore

/**
 * 把手机状态栏通知转发到已连接的手环通知中心。
 *
 * 只转发新通知；忽略本应用自身通知、常驻音乐/下载类通知和分组摘要，
 * 避免把手环上的助手回复再次回环到手环。
 */
class BandNotificationService : NotificationListenerService() {

    companion object {
        /** 当前系统通知使用权列表中是否已启用本服务。 */
        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners",
            ) ?: return false
            val mine = ComponentName(context, BandNotificationService::class.java).flattenToString()
            return enabled.split(':').any { entry ->
                ComponentName.unflattenFromString(entry)?.flattenToString() == mine
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val context = applicationContext
        if (!MiBandStore.isEnabled(context)) return

        val notification = sbn.notification ?: return
        val packageName = sbn.packageName ?: return
        if (packageName == context.packageName) return
        if (!MiBandStore.isNotificationAllowed(context, packageName)) return

        val flags = notification.flags
        if (flags and Notification.FLAG_ONGOING_EVENT != 0) return
        if (flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val extras: Bundle = notification.extras ?: return
        val title = textOf(extras.getCharSequence(Notification.EXTRA_TITLE))
        var body = textOf(extras.getCharSequence(Notification.EXTRA_TEXT))
        if (body.isEmpty()) body = textOf(extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
        if (body.isEmpty()) body = textOf(extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT))
        if (title.isEmpty() && body.isEmpty()) return

        val appName = appName(context, packageName)
        val nowMs = System.currentTimeMillis()
        if (BandTelephonyNotifier.shouldSkipGenericNotification(packageName, nowMs)) return
        val epochSec = (sbn.postTime / 1000L).coerceAtLeast(1L)
        BandTelephonyNotifier.noteGenericNotification(packageName, nowMs)
        MiBandRuntime.pushPhoneNotification(
            context = context,
            packageName = packageName,
            appName = appName,
            title = title,
            body = body,
            epochSec = epochSec,
        )
    }

    private fun appName(context: Context, packageName: String): String {
        return runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        }.getOrDefault(packageName)
    }

    private fun textOf(value: CharSequence?): String = value?.toString()?.trim().orEmpty()
}
