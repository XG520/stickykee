package cn.stickykee.nativeapp.receiver

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cn.stickykee.nativeapp.band.MiBandRuntime
import cn.stickykee.nativeapp.band.MiBandStore
import cn.stickykee.nativeapp.service.MiBandService

/**
 * 全局蓝牙开关广播接收器（AndroidManifest 静态注册）。
 * 系统蓝牙关闭时通知运行时暂停重连；重新开启时拉起手环前台服务并触发自动重连，
 * 即使用户没有打开 App 也能恢复已配对手环连接。
 */
class BluetoothStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
        val appContext = context.applicationContext
        if (!MiBandStore.isEnabled(appContext)) return
        val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
        val adapter = appContext.getSystemService(BluetoothManager::class.java)?.adapter
        val adapterEnabled = runCatching { adapter?.isEnabled == true }.getOrDefault(false)
        when (state) {
            BluetoothAdapter.STATE_ON -> {
                if (!adapterEnabled) return
                // 进程/服务仍在时立即交给运行时处理；同时拉起前台服务保证重连过程存活
                runCatching { MiBandRuntime.onBluetoothStateChanged(appContext, state) }
                runCatching { MiBandService.start(appContext, state) }
            }
            BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                // 只接受系统蓝牙确实已关闭的状态，避免外部伪造广播中断正常连接
                if (adapterEnabled) return
                runCatching { MiBandRuntime.onBluetoothStateChanged(appContext, state) }
            }
        }
    }
}