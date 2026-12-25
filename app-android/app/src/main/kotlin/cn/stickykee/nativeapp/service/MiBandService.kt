package cn.stickykee.nativeapp.service

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import cn.stickykee.nativeapp.MainActivity
import cn.stickykee.nativeapp.band.MiBandRuntime
import cn.stickykee.nativeapp.band.MiBandStore

/**
 * 小米手环直连保活前台服务（connectedDevice）：
 * 开启直连后常驻，负责自动重连、保持认证会话与定时活动同步，使手环数据可被传感器心跳采集。
 */
class MiBandService : Service() {

    /** 是否成功以前台服务形式常驻；为 false 时不再安排重启，避免无权限期间反复拉起退出。 */
    private var foregroundPromoted = false

    companion object {
        private const val CHANNEL_ID = "stickykee_mi_band"
        private const val NOTIF_ID = 20261217
        private const val EXTRA_BLUETOOTH_STATE = "bluetooth_state"
        private const val NO_BLUETOOTH_STATE = Int.MIN_VALUE

        /**
         * Android 14+ 起，connectedDevice 类型的前台服务要求调用方已持有
         * BLUETOOTH_CONNECT / BLUETOOTH_SCAN 等任一权限，否则 startForeground 抛 SecurityException
         * 直接杀死进程（首次安装未授权时表现为黑屏）。这里先判权限，未授权就不拉起服务。
         */
        fun hasBluetoothPermissions(context: Context): Boolean {
            val ctx = context.applicationContext
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        }

        fun start(context: Context, bluetoothState: Int? = null) {
            if (!MiBandStore.isEnabled(context)) return
            if (!hasBluetoothPermissions(context)) {
                KeepAlive.log(context, "手环服务未启动：缺少蓝牙权限")
                return
            }
            val intent = Intent(context, MiBandService::class.java)
            if (bluetoothState != null) {
                intent.putExtra(EXTRA_BLUETOOTH_STATE, bluetoothState)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MiBandService::class.java))
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (!hasBluetoothPermissions(this)) {
            // 没有蓝牙权限时无法以前台服务形式常驻，直接退出，等服务重新被拉起（授权后）。
            KeepAlive.log(this, "手环服务跳过创建：缺少蓝牙权限")
            stopSelf()
            return
        }
        createNotificationChannel()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
            0
        }
        val promoted = runCatching {
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), type)
        }.onFailure {
            KeepAlive.log(this, "手环前台服务启动失败", it.message.orEmpty())
        }.isSuccess
        if (!promoted) {
            stopSelf()
            return
        }
        foregroundPromoted = true
        MiBandRuntime.load(this)
        registerBluetoothStateReceiver()
        KeepAlive.log(this, "手环服务创建")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!MiBandStore.isEnabled(this)) {
            KeepAlive.log(this, "手环服务退出：直连未开启")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!hasBluetoothPermissions(this)) {
            KeepAlive.log(this, "手环服务退出：缺少蓝牙权限，等待授权后重启")
            stopSelf()
            return START_NOT_STICKY
        }
        val bluetoothState = intent?.getIntExtra(EXTRA_BLUETOOTH_STATE, NO_BLUETOOTH_STATE) ?: NO_BLUETOOTH_STATE
        if (bluetoothState != NO_BLUETOOTH_STATE) {
            KeepAlive.log(this, "手环服务启动", "系统蓝牙状态变化 state=$bluetoothState")
            MiBandRuntime.onBluetoothStateChanged(this, bluetoothState)
        } else {
            KeepAlive.log(this, "手环服务启动", "自动连接")
            MiBandRuntime.autoConnectIfEnabled(this)
        }
        return START_STICKY
    }

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            if (state == BluetoothAdapter.STATE_ON ||
                state == BluetoothAdapter.STATE_OFF ||
                state == BluetoothAdapter.STATE_TURNING_OFF
            ) {
                MiBandRuntime.onBluetoothStateChanged(applicationContext, state)
            }
        }
    }

    private fun registerBluetoothStateReceiver() {
        runCatching {
            val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(bluetoothStateReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(bluetoothStateReceiver, filter)
            }
        }.onFailure {
            KeepAlive.log(this, "蓝牙状态监听注册失败", it.message.orEmpty())
        }
    }

    private fun unregisterBluetoothStateReceiver() {
        runCatching { unregisterReceiver(bluetoothStateReceiver) }
    }

    override fun onDestroy() {
        unregisterBluetoothStateReceiver()
        // 只有用户关闭手环直连时才释放连接；系统回收/重建服务时保持运行时连接，
        // 由 START_STICKY 重启后继续使用已有会话或自动重连。
        val stillEnabled = MiBandStore.isEnabled(this)
        // 前台服务没能正常起来（如缺少蓝牙权限）时不再安排重启，否则会 1 秒一次地「拉起→退出」空转
        val canKeepAlive = stillEnabled && foregroundPromoted
        KeepAlive.log(
            this,
            "手环服务销毁",
            when {
                !stillEnabled -> "用户已关闭"
                !foregroundPromoted -> "缺少蓝牙权限，暂不重启"
                else -> "仍启用，安排重启"
            },
        )
        if (!stillEnabled) {
            MiBandRuntime.hostDestroyed()
        } else if (canKeepAlive) {
            scheduleRestart()
        }
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val stillEnabled = MiBandStore.isEnabled(this)
        val canKeepAlive = stillEnabled && foregroundPromoted
        KeepAlive.log(this, "手环任务被移除", if (canKeepAlive) "安排重启" else "不重启")
        if (canKeepAlive) scheduleRestart()
        super.onTaskRemoved(rootIntent)
    }

    private fun scheduleRestart() {
        runCatching {
            val restart = Intent(applicationContext, MiBandService::class.java)
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(this, 40701, restart, flags)
            } else {
                PendingIntent.getService(this, 40701, restart, flags)
            }
            val am = getSystemService(AlarmManager::class.java) ?: return
            am.set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 1_000L, pi)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "小米手环直连",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "保持与小米手环的直连并同步数据"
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
            .setContentTitle("小米手环直连中")
            .setContentText("保持手环连接，实时同步步数、心率与睡眠数据")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(launchIntent)
            .setOngoing(true)
            .build()
    }
}
