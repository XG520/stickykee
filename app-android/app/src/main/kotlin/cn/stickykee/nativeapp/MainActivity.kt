package cn.stickykee.nativeapp

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.common.server.ServerConfigRepository
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import cn.stickykee.nativeapp.service.DeviceSensorReporter
import cn.stickykee.nativeapp.service.GpsTracker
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
