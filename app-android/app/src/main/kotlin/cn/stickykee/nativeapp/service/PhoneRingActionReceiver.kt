package cn.stickykee.nativeapp.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cn.stickykee.nativeapp.band.MiBandRuntime

/**
 * 查找手机通知栏「停止响铃」动作入口。
 */
class PhoneRingActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != NotificationService.ACTION_PHONE_RING_STOP) return
        MiBandRuntime.stopPhoneRingNow()
        NotificationService.cancelPhoneRing(context.applicationContext)
    }
}
