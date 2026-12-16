package cn.stickykee.nativeapp.ui.map

import android.content.Context
import com.amap.api.maps.MapView

/**
 * 跨页面保留同一份 [MapView] / AMap 实例：
 *
 * - 退出地图详情页只 `onPause`，不 `onDestroy`，再次进入时复用已加载的底图瓦片、
 *   镜头位置与地图状态，避免每次重建 MapView、重新拉取瓦片造成的卡顿与白屏；
 * - 生命周期由持有方（ShellScreen）管理，界面整体销毁时再统一 `onDestroy`。
 */
class MapViewHolder(context: Context) {
    val mapView: MapView = MapView(context).apply { onCreate(null) }

    fun destroy() {
        runCatching { mapView.onDestroy() }
    }
}
