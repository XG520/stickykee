package cn.stickykee.nativeapp.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cn.stickykee.nativeapp.service.SensorContextStore
import cn.stickykee.nativeapp.service.SensorHeartbeatService

/**
 * 开机自启：登录信息已持久化（url/token/实例/设备/启用项）时拉起传感器心跳服务。
 * 未登录或无启用项时不启动、不采集；首报由服务启动时立即上报完成。
 */
class SensorBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (!intent.action.equals(Intent.ACTION_BOOT_COMPLETED, ignoreCase = true)) return
        if (cn.stickykee.nativeapp.service.NativePrefs.hasSession(context)) {
            cn.stickykee.nativeapp.service.WsForegroundService.start(context)
        }
        if (!SensorContextStore.runnable(context)) return
        SensorHeartbeatService.start(context)
        cn.stickykee.nativeapp.service.MiBandService.start(context)
    }
}
