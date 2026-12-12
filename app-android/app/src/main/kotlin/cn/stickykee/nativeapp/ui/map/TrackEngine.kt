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

    /**
     * vTime 之前（含）已经走过的点数量，用于地图上渐进绘制「已走过路径」。
     * 返回 0..points.size；配合 [samplePositionAt] 的当前插值点拼出高亮线。
     */
    fun walkedCount(points: List<TrackPoint>, vTime: Long): Int {
        if (points.isEmpty()) return 0
        if (vTime < points.first().t) return 0
        if (vTime >= points.last().t) return points.size
        var low = 0
        var high = points.size - 1
        while (low < high) {
            val mid = (low + high) / 2
            if (points[mid].t <= vTime) low = mid + 1 else high = mid
        }
        return low
    }

    /** 当前进度 0..1。 */
    fun progressAt(vTime: Long, from: Long, to: Long): Float {
        if (to <= from) return 0f
        return ((vTime - from).toDouble() / (to - from).toDouble()).coerceIn(0.0, 1.0).toFloat()
    }

/** 轨迹统计：总里程（米）、时长（毫秒）、点数。用于轨迹面板摘要，纯逻辑便于单测。 */
    data class Stats(val points: Int, val meters: Double, val durationMs: Long) {
        /** 格式化里程：不足 1km 显示米，否则公里保留 2 位。 */
        val distanceText: String
            get() = if (meters < 1000) "${meters.toInt()} 米" else "%.2f 公里".format(meters / 1000)
        val durationText: String
            get() {
                val min = durationMs / 60000
                return if (min < 60) "$min 分钟" else "${min / 60} 小时 ${min % 60} 分"
            }
        /** 平均速度（公里/小时），时长为 0 时显示「—」。 */
        val avgSpeedText: String
            get() = if (durationMs <= 0L) "—" else "%.1f km/h".format(meters * 3.6 / (durationMs / 1000.0))
    }

    fun stats(points: List<TrackPoint>): Stats {
        if (points.isEmpty()) return Stats(0, 0.0, 0L)
        var meters = 0.0
        for (i in 1 until points.size) {
            meters += haversine(points[i - 1], points[i])
        }
        val duration = (points.last().t - points.first().t).coerceAtLeast(0L)
        return Stats(points.size, meters, duration)
    }

    private fun haversine(a: TrackPoint, b: TrackPoint): Double {
        val r = 6371000.0
        val rad = Math.PI / 180
        val dLat = (b.lat - a.lat) * rad
        val dLng = (b.lng - a.lng) * rad
        val s = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
            Math.cos(a.lat * rad) * Math.cos(b.lat * rad) * Math.sin(dLng / 2) * Math.sin(dLng / 2)
        return 2 * r * Math.asin(Math.sqrt(s))
    }

    /** 按进度 0..1 反算 vTime。 */
    fun timeAtProgress(p: Float, from: Long, to: Long): Long {
        if (to <= from) return from
        return from + ((to - from) * p.coerceIn(0f, 1f)).toLong()
    }
}
