package cn.stickykee.nativeapp.ui.map

/**
 * 地图图层 / 3D 视角状态（纯逻辑，不依赖高德 SDK，便于单测）。
 *
 * 口径：
 *  - 图层：标准（矢量路网）/ 卫星（影像，带路网标注）/ 夜间；
 *  - 3D：显示 3D 建筑 + 镜头俯仰角（tilt），俯仰角 >0 即为 3D 视角；
 *  - 交通路况为独立开关，卫星图层下同样生效。
 *
 * 高德常量映射（AMap.MAP_TYPE_*）放在 MapScreen 内，避免纯逻辑层依赖 Android SDK。
 */
enum class MapLayer(val label: String) {
    Normal("标准"),
    Satellite("卫星"),
    Night("夜间"),
}

data class MapViewStyle(
    val layer: MapLayer = MapLayer.Normal,
    val buildings3D: Boolean = false,
    /** 镜头俯仰角 0..60 度。 */
    val tilt: Float = 0f,
    /** 镜头旋转角 0..360 度。 */
    val bearing: Float = 0f,
    val traffic: Boolean = false,
    /** 回放时镜头跟随移动标记。 */
    val followTrack: Boolean = true,
) {
    val is3D: Boolean get() = buildings3D || tilt > 0f
}

const val MAP_TILT_MIN = 0f
const val MAP_TILT_MAX = 60f
const val MAP_TILT_3D = 45f

object MapLayers {

    fun clampTilt(v: Float): Float = v.coerceIn(MAP_TILT_MIN, MAP_TILT_MAX)

    /** 切换 3D：开启时启用 3D 建筑并给一个自然俯仰角；关闭时回到平面视角。 */
    fun with3D(style: MapViewStyle, enabled: Boolean): MapViewStyle =
        if (enabled) style.copy(buildings3D = true, tilt = MAP_TILT_3D)
        else style.copy(buildings3D = false, tilt = MAP_TILT_MIN)

    fun withLayer(style: MapViewStyle, layer: MapLayer): MapViewStyle = style.copy(layer = layer)

    fun withTilt(style: MapViewStyle, tilt: Float): MapViewStyle =
        style.copy(tilt = clampTilt(tilt), buildings3D = clampTilt(tilt) > 0f || style.buildings3D)

    /** 旋转角归一化到 0..360。 */
    fun normalizeBearing(v: Float): Float = ((v % 360f) + 360f) % 360f
}
