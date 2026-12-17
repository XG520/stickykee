package cn.stickykee.nativeapp.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cn.stickykee.nativeapp.MainActivity
import cn.stickykee.nativeapp.call.CallManager

/**
 * 通知栏 / 超级岛来电上的「接听 / 拒绝 / 挂断」动作入口。
 * 由 CallForegroundService 常驻进程内的 CallManager 执行；按钮点击属于用户主动交互，
 * 允许在后台拉起主界面展示通话浮层。
 */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        try {
            when (intent.action) {
                NotificationService.ACTION_CALL_ACCEPT -> {
                    if (CallManager.isAttached()) {
                        CallManager.accept()
                        launchMain(context)
                    } else {
                        NotificationService.cancelCall(context)
                        CallForegroundService.dismiss(context)
                    }
                }
                NotificationService.ACTION_CALL_REJECT -> {
                    if (CallManager.isAttached()) CallManager.reject()
                    else NotificationService.cancelCall(context)
                    CallForegroundService.dismiss(context)
                }
                NotificationService.ACTION_CALL_HANGUP -> {
                    if (CallManager.isAttached()) CallManager.hangup()
                    NotificationService.cancelCall(context)
                    CallForegroundService.dismiss(context)
                }
            }
        } finally {
            runCatching { pending.finish() }
        }
    }

    private fun launchMain(context: Context) {
        runCatching {
            context.startActivity(
                Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                },
            )
        }
    }
}