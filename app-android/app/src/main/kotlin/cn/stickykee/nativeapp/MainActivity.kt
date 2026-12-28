package cn.stickykee.nativeapp

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import cn.stickykee.nativeapp.band.MiBandRuntime
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.common.server.ServerConfigRepository
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import cn.stickykee.nativeapp.service.DeviceSensorReporter
import cn.stickykee.nativeapp.service.GpsTracker
import cn.stickykee.nativeapp.service.MiBandService
import cn.stickykee.nativeapp.security.CredentialVault
import cn.stickykee.nativeapp.ui.nav.NavGraph

/**
 * 应用入口：组装依赖（KeyValueStore → ServerConfigRepository → EntityStateStore），
 * 交给 NavGraph 驱动路由。
 */
class MainActivity : ComponentActivity() {

    // Android 13+ 通知权限（前台服务通知与 IM 消息通知需要）
    private val requestNotification = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* 拒绝不阻塞使用，仅无通知展示 */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 沉浸式：内容延伸到状态栏/导航栏之下，由各屏幕自行处理安全区
        // （WebView 页用 --sai-* 注入，普通页用 safeDrawingPadding/Scaffold inset）
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestNotification.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        // 每次冷启动重排定时提醒：升级 APK / 清数据 / 系统杀掉闹钟后仍能按点提醒
        runCatching {
            cn.stickykee.nativeapp.service.StockReminderScheduler.apply(this)
            cn.stickykee.nativeapp.service.DailyNotifyScheduler.apply(this)
        }
        // 新版本检查：命中才弹一条系统通知（同一版本只提醒一次）
        cn.stickykee.nativeapp.service.UpdateChecker.checkAsync(this)
        // 预生成账单 / 预算提醒正文，后台到点直接照读
        cn.stickykee.nativeapp.service.NotifySummaryRefresher.refreshAsync(this)
        // 注册通知渠道（系统设置里可见分类开关）
        runCatching { cn.stickykee.nativeapp.service.NotificationService.init(this) }
        // 冷启动时若已开启手环直连，拉起保活前台服务并由服务自动回连已保存设备
        runCatching { MiBandService.start(applicationContext) }
        // 卡片包运行时：加载内置 assets/cards 与已导入的 filesDir/card_plugins
        runCatching { cn.stickykee.nativeapp.ui.launcher.CardPluginRegistry.init(applicationContext) }

        val kvStore = KeyValueStore(applicationContext)
        val repo = ServerConfigRepository(kvStore)
        val store = EntityStateStore()
        val vault = CredentialVault(kvStore)

        // 高德隐私合规：必须在任何地图对象创建前完成（应用级一次性）
        com.amap.api.maps.MapsInitializer.updatePrivacyShow(applicationContext, true, true)
        com.amap.api.maps.MapsInitializer.updatePrivacyAgree(applicationContext, true)

        setContent {
            // 主题（含持久化）与统一背景在 NavGraph 内注入
            NavGraph(repo = repo, store = store, vault = vault, kv = kvStore)
        }

        if (savedInstanceState == null) handleIncomingResource(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingResource(intent)
    }

    /** 接收从文件管理器/米坛 App 分享过来的表盘 BIN 或快应用 RPK（ACTION_SEND）。 */
    private fun handleIncomingResource(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        } ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        if (uri == null) return
        // 防止 Activity 重建时重复触发安装
        intent.removeExtra(Intent.EXTRA_STREAM)
        Thread { MiBandRuntime.importBandResourceFromUri(applicationContext, uri) }.start()
    }

    override fun onStart() {
        super.onStart()
        // 应用回到前台才允许手环实时流常开；Home/息屏触发 onStop 后切回后台按需采样
        runCatching { MiBandRuntime.setAppInForeground(applicationContext, true) }
    }

    override fun onStop() {
        runCatching { MiBandRuntime.setAppInForeground(applicationContext, false) }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        DeviceSensorReporter.foreground = true
    }

    override fun onPause() {
        super.onPause()
        DeviceSensorReporter.foreground = false
    }

    /** 定位权限结果转发给 GpsTracker（WebView 桥 requestGpsPermission 用）。 */
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        GpsTracker.onRequestPermissionsResult(requestCode, grantResults)
    }
}
