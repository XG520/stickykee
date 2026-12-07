package cn.stickykee.nativeapp.ui.map

import cn.stickykee.nativeapp.common.api.TrackPoint

/**
 * 轨迹回放纯逻辑（采样 / 进度 / 速率），不依赖 Android UI，便于单测。
 * 对齐 Web 端 app/src/utils/track.js 与 HomeMap.vue 的回放算法。
 */
object TrackEngine {

    /**
     * 速率：1 倍速 = 整条轨迹 60 秒播完。
     * vTime（虚拟回放毫秒）增量 = 真实 dtMs * rate；speed 为倍速。
     */
    fun calculateRate(from: Long, to: Long, speed: Double): Double =
        if (to <= from) 0.0 else (to - from).toDouble() / 60000.0 * speed

    /** 按 t 升序二分定位 vTime 所在相邻区间，线性插值 lat/lng；越界取首/末点。 */
    fun samplePositionAt(points: List<TrackPoint>, vTime: Long): Pair<Double, Double>? {
        if (points.isEmpty()) return null
        if (vTime <= points.first().t) return points.first().lat to points.first().lng
        val last = points.last()
        if (vTime >= last.t) return last.lat to last.lng

        // 二分查找第一个 t > vTime 的索引 low；low-1 为最后一个 t <= vTime
        var low = 0
        var high = points.size - 1
        while (low < high) {
            val mid = (low + high) / 2
            if (points[mid].t <= vTime) low = mid + 1 else high = mid
        }
        val p1 = points[low - 1]
        val p2 = points[low]
        val dt = p2.t - p1.t
        if (dt == 0L) return p1.lat to p1.lng
        val ratio = (vTime - p1.t).toDouble() / dt.toDouble()
        return (p1.lat + (p2.lat - p1.lat) * ratio) to (p1.lng + (p2.lng - p1.lng) * ratio)
    }

    /** 当前进度 0..1。 */
    fun progressAt(vTime: Long, from: Long, to: Long): Float {
        if (to <= from) return 0f
        return ((vTime - from).toDouble() / (to - from).toDouble()).coerceIn(0.0, 1.0).toFloat()
    }

    /** 按进度 0..1 反算 vTime。 */
    fun timeAtProgress(p: Float, from: Long, to: Long): Long {
        if (to <= from) return from
        return from + ((to - from) * p.coerceIn(0f, 1f)).toLong()
    }
}
