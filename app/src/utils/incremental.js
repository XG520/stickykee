// 长列表增量渲染的纯计算部分：只决定「当前最多展示到第几条」。
//
// 思路：一次性拿到的大数组不整块塞进 DOM，而是先渲染首屏 N 条，滚到底再追加 N 条。
// 配合 content-visibility:auto，屏外条目不参与布局与绘制，效果接近虚拟滚动，
// 但保留了原生滚动、锚点与无障碍语义。

// 初始窗口：不超过总量。
export function initialLimit(total, initial = 40) {
  const n = Math.max(0, Number(total) || 0)
  const step = Math.max(1, Number(initial) || 1)
  return Math.min(n, step)
}

// 追加一屏：不超过总量，且至少前进 1 条，避免死循环。
export function growLimit(limit, total, chunk = 40) {
  const n = Math.max(0, Number(total) || 0)
  const cur = Math.min(Math.max(0, Number(limit) || 0), n)
  if (cur >= n) return n
  const step = Math.max(1, Number(chunk) || 1)
  return Math.min(n, cur + step)
}

// 截取可见窗口；非法输入返回空数组。
export function visibleSlice(list, limit) {
  if (!Array.isArray(list)) return []
  const n = Math.max(0, Number(limit) || 0)
  return n >= list.length ? list : list.slice(0, n)
}

// 是否还有未上屏的条目。
export function hasRemaining(limit, total) {
  return Math.max(0, Number(limit) || 0) < Math.max(0, Number(total) || 0)
}
