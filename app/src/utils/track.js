// 地图移动轨迹回放的纯逻辑（与 DOM / AMap 无关，便于单测）。
// 服务端 /history/track 已把 HA 历史解析并按 max_points 抽稀成有序点列
//   points: [{ t: 毫秒时间戳, lat, lng }]（按 t 升序，WGS-84 坐标）。
// 前端只负责：按时间插值取播放位置、客户端二次抽稀、时间格式化。

// 轨迹的时间范围与点数（用于播放进度与时长展示）。
export function trackBounds(points) {
  if (!Array.isArray(points) || points.length === 0) return { from: 0, to: 0, count: 0 }
  return { from: points[0].t, to: points[points.length - 1].t, count: points.length }
}

// 客户端二次抽稀：点列过长时按索引等间隔采样，保证首尾点保留。
// max 非法时返回空数组；长度已不超过 max 时原样（拷贝）返回。
export function decimatePoints(points, max) {
  const n = Array.isArray(points) ? points.length : 0
  if (!n || !Number.isFinite(max) || max <= 0) return []
  if (n <= max) return points.slice()
  const out = new Array(max)
  out[0] = points[0]
  out[max - 1] = points[n - 1]
  for (let i = 1; i < max - 1; i++) {
    const idx = Math.round((i * (n - 1)) / (max - 1))
    out[i] = points[idx]
  }
  return out
}

// 按时间 t（毫秒）在点列上取插值位置（二分定位区间 + 线性插值）。
// points 需按 t 升序；t 越界时取端点；空列返回 null。
export function samplePositionAt(points, t) {
  const n = Array.isArray(points) ? points.length : 0
  if (!n) return null
  if (!Number.isFinite(t)) return null
  if (t <= points[0].t) return { lat: points[0].lat, lng: points[0].lng }
  const last = points[n - 1]
  if (t >= last.t) return { lat: last.lat, lng: last.lng }
  let lo = 0
  let hi = n - 1
  while (lo < hi) {
    const mid = (lo + hi + 1) >> 1
    if (points[mid].t <= t) lo = mid
    else hi = mid - 1
  }
  const a = points[lo]
  const b = points[lo + 1]
  const span = b.t - a.t
  const r = span > 0 ? (t - a.t) / span : 0
  return { lat: a.lat + (b.lat - a.lat) * r, lng: a.lng + (b.lng - a.lng) * r }
}

// 进度 0~1 → 绝对时间（毫秒）。from/to 非法时返回 from。
export function timeAtProgress(points, p) {
  const { from, to } = trackBounds(points)
  if (to <= from) return from
  const x = Number.isFinite(p) ? Math.min(1, Math.max(0, p)) : 0
  return from + (to - from) * x
}

// 绝对时间（毫秒）→ 进度 0~1。
export function progressAt(points, t) {
  const { from, to } = trackBounds(points)
  if (to <= from) return 0
  if (!Number.isFinite(t)) return 0
  return Math.min(1, Math.max(0, (t - from) / (to - from)))
}

// 时间戳（毫秒）→ 本地时间文案「MM-DD HH:mm:ss」；非法返回空串。
export function fmtTrackTime(t) {
  if (!Number.isFinite(t)) return ''
  const d = new Date(t)
  const p = (x) => String(x).padStart(2, '0')
  return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
}

// 时间戳（毫秒）→ 本地日期时间文案「YYYY-MM-DD HH:mm」（时间选择器回显用）。
export function toLocalInputValue(t) {
  if (!Number.isFinite(t)) return ''
  const d = new Date(t)
  const p = (x) => String(x).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`
}

// 「YYYY-MM-DDTHH:mm」→ 毫秒时间戳；非法返回 null。
export function fromLocalInputValue(s) {
  if (!s) return null
  const t = new Date(s).getTime()
  return Number.isFinite(t) ? t : null
}
