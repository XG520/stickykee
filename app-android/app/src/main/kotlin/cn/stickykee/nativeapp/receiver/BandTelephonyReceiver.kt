package cn.stickykee.nativeapp.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.TelephonyManager
import cn.stickykee.nativeapp.band.BandTelephonyNotifier

/** 系统来电状态广播：只在响铃时通过手环协议推送来电提醒，不拦截系统广播。 */
class BandCallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
        @Suppress("DEPRECATION")
        val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
        val appContext = context.applicationContext
        val pending = runCatching { goAsync() }.getOrNull()
        Thread({
            try {
                BandTelephonyNotifier.handlePhoneState(appContext, state, number)
            } catch (_: Throwable) {
                // 通知失败不能影响系统通话流程。
            } finally {
                runCatching { pending?.finish() }
            }
        }, "band-call-notify").start()
    }
}

/** 系统短信广播：合并多段长短信后推送到手环；不 abort，不影响系统短信应用接收。 */
class BandSmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = runCatching { Telephony.Sms.Intents.getMessagesFromIntent(intent) }
            .getOrNull()
            ?.filterNotNull()
            .orEmpty()
        if (messages.isEmpty()) return

        val sender = messages.firstNotNullOfOrNull { msg ->
            msg.originatingAddress?.takeIf { it.isNotBlank() }
        }.orEmpty()
        val body = messages.joinToString("") { msg -> msg.displayMessageBody.orEmpty() }
        if (body.isBlank()) return

        val appContext = context.applicationContext
        val pending = runCatching { goAsync() }.getOrNull()
        Thread({
            try {
                BandTelephonyNotifier.handleSms(appContext, sender, body)
            } catch (_: Throwable) {
                // 通知失败不能影响系统短信流程。
            } finally {
                runCatching { pending?.finish() }
            }
        }, "band-sms-notify").start()
    }
}