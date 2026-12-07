package cn.stickykee.nativeapp.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import cn.stickykee.nativeapp.MainActivity

/**
 * 前台保活服务：登录后启动，持有前台通知让系统不冻结/回收进程，
 * 保证后台时 WebSocket 不断、新消息通知可达。
 *
 * 通知为低重要性（IMPORTANCE_LOW）常驻通知，无提示音不打扰；点击回到应用。
 * WS 保活由 commonMain 的 WsClient 负责（含自动重连/指数退避），本服务仅保进程。
 *
 * 登出时由 UI 层调用 stopService() 停止。
 */
class WsForegroundService : Service() {

    companion object {
        private const val CHANNEL_ID = "stickykee_native_keepalive"
        private const val NOTIF_ID = 20261207

        /** 启动保活服务（登录成功后调用）。 */
        fun start(context: Context) {
            val intent = Intent(context, WsForegroundService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        /** 停止保活服务（登出时调用）。 */
        fun stop(context: Context) {
            context.stopService(Intent(context, WsForegroundService::class.java))
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // START_STICKY：进程被杀后系统自动重启服务
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "实时连接保活",
                NotificationManager.IMPORTANCE_LOW, // 低重要性：无提示音、不打扰
            ).apply {
                description = "保持后台实时连接不断开"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val launchIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Sticky Kee 运行中")
            .setContentText("实时连接已建立")
            .setSmallIcon(android.R.drawable.ic_dialog_info) // 兜底图标，打包机再换 mipmap
            .setContentIntent(launchIntent)
            .setOngoing(true)
            .build()
    }
}
