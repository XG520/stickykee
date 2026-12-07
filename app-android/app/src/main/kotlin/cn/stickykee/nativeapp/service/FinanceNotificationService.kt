package cn.stickykee.nativeapp.service

import android.app.Notification
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 自动记账：监听微信 / 支付宝的支付通知并转入记账队列。
 * 移植自旧 APK FinanceNotificationService.java（同协议、同白名单包名）。
 *
 * 只处理白名单包名，其他应用通知直接忽略；是否支付通知、金额解析由服务端 /finance/notification 决定。
 * 通知文本提取后封装成 JSON 入队，由 FinanceAutoUploader 在后台上传。
 */
class FinanceNotificationService : NotificationListenerService() {

    companion object {
        private const val PKG_WECHAT = "com.tencent.mm"
        private const val PKG_ALIPAY = "com.eg.android.AlipayGphone"
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // 空通知直接忽略
        val n = sbn.notification ?: return
        val pkg = sbn.packageName ?: return
        // 白名单过滤：只处理微信/支付宝
        if (pkg != PKG_WECHAT && pkg != PKG_ALIPAY) return
        // 开关未开启则忽略（配置在 KeyValueStore）
        if (!FinanceAutoPrefs.isEnabled(applicationContext)) return

        val extras: Bundle = n.extras ?: return
        // 提取通知标题与文本（big_text 兜底）
        val title = textOf(extras.getCharSequence(Notification.EXTRA_TITLE))
        var text = textOf(extras.getCharSequence(Notification.EXTRA_TEXT))
        if (text.isEmpty()) {
            text = textOf(extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
        }
        if (title.isEmpty() && text.isEmpty()) return

        // 封装 JSON 入队（与旧 APK 同结构）
        val payload: JsonObject = buildJsonObject {
            put("package_name", pkg)
            put("app_name", if (pkg == PKG_WECHAT) "微信" else "支付宝")
            put("title", title)
            put("text", text)
            put("posted_at", sbn.postTime.toString())
        }
        FinanceAutoUploader.enqueue(applicationContext, payload.toString())
    }

    /** CharSequence 转 String 并 trim，空值返回空串。 */
    private fun textOf(cs: CharSequence?): String = cs?.toString()?.trim().orEmpty()
}
