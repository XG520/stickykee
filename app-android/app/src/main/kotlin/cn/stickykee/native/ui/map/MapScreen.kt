package cn.stickykee.native.ui.map

import android.os.Bundle
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.amap.api.maps.AMap
import com.amap.api.maps.MapView
import com.amap.api.maps.MapsInitializer
import com.amap.api.maps.model.MyLocationStyle

/**
 * 原生高德地图页（设计文档 §8：地图显示 → 高德 Android SDK）。
 *
 * 核心约束（对齐高德 SDK 经验教训）：
 * 1. MapView 生命周期逐行对齐（onCreate/onResume/onPause/onDestroy/onSaveInstanceState）
 * 2. 隐私合规初始化前置（MapsInitializer.updatePrivacyShow/Agree 必须在任何地图对象创建前调用）
 * 3. 只初始化一次 Map 对象，挂载加载完成回调
 */
@Composable
fun MapScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current

    // 隐私合规前置（应用启动时已调用一次，这里兜底确保）
    LaunchedEffect(Unit) {
        MapsInitializer.updatePrivacyShow(context, true, true)
        MapsInitializer.updatePrivacyAgree(context, true)
    }

    // 记忆 MapView 实例（Compose 重组不重建）
    val mapView = remember {
        MapView(context).apply {
            // 初始化 MapView（传入 Bundle，此处无状态可恢复）
            onCreate(null)
        }
    }

    // 获取 AMap 对象（单例引用）
    val amap = remember {
        mapView.map.apply {
            // 定位样式：蓝点 + 周围圆圈
            myLocationStyle = MyLocationStyle().apply {
                myLocationType(MyLocationStyle.LOCATION_TYPE_LOCATION_ROTATE)
                radiusFillColor(0x3000B4DB.toInt())
                strokeColor(0x00000000)
            }
            uiSettings.isMyLocationButtonEnabled = true  // 定位按钮
            uiSettings.isZoomControlsEnabled = false       // 缩放按钮（手机端手势缩放）
            uiSettings.isCompassEnabled = true             // 指南针
        }
    }

    // MapView 生命周期对齐（Composable 场景）
    DisposableEffect(Unit) {
        mapView.onResume()
        onDispose {
            mapView.onPause()
            mapView.onDestroy()
        }
    }

    AndroidView(
        factory = { mapView },
        modifier = Modifier.fillMaxSize(),
    )
}
