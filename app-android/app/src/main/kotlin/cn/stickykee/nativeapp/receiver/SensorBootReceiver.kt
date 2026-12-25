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
        // Android 15+ 起 dataSync 等类型的前台服务不允许从 BOOT_COMPLETED 广播里拉起，
        // 直接调用会抛 ForegroundServiceStartNotAllowedException 把接收器进程带崩；
        // 这里逐个兜住，失败只记日志，等服务下次被前台拉起时自动恢复正常采集。
        if (cn.stickykee.nativeapp.service.NativePrefs.hasSession(context)) {
            runCatching { cn.stickykee.nativeapp.service.WsForegroundService.start(context) }
                .onFailure { cn.stickykee.nativeapp.service.KeepAlive.log(context, "开机拉起实时连接服务失败", it.message.orEmpty()) }
        }
        if (!SensorContextStore.runnable(context)) return
        runCatching { SensorHeartbeatService.start(context) }
            .onFailure { cn.stickykee.nativeapp.service.KeepAlive.log(context, "开机拉起采集服务失败", it.message.orEmpty()) }
        runCatching { cn.stickykee.nativeapp.service.MiBandService.start(context) }
            .onFailure { cn.stickykee.nativeapp.service.KeepAlive.log(context, "开机拉起手环服务失败", it.message.orEmpty()) }
    }
}
