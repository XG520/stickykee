// 点击 / 滑动意图判定（共享工具）
//
// 浏览器的 click 不是「按下即触发」：它在 pointerup 之后，在按下点与抬起点的最近共同祖先上
// 补发一次。中途的移动不会取消这次补发，只有手势被判定为滚动（pointercancel）时才不派发。
// 所以只要滑动手势的起点与终点落在同一个图标上，图标绑定的 click 就会被误触发；
// 移动端图标所在区域常常不可滚动（网格高度贴合视口、交互控件占用 touch-action），
// 手势不被识别为滚动，click 就直接落到图标上 —— 表现就是「滑过图标就触发交互」。
//
// 判定口径与项目现有约定一致：位移 >10px 或时长 >500ms 或被 pointercancel = 滑动，不算轻触。
// 缺少 PointerEvent 的环境（旧 WebView）不会记录手势，此时保持原有点击行为。
export const TAP_MAX_MOVE_PX = 10
export const TAP_MAX_MS = 500
export const CLICK_STALE_MS = 250

/** 纯判定：把手势快照判成「轻触」还是「滑动」，供调用方与单测共用同一口径 */
export function classifyTap(g, th = {}) {
  if (!g) return true // 无手势记录（键盘触发 / JS 主动 el.click()）→ 按点击处理
  const maxMove = th.maxMovePx ?? TAP_MAX_MOVE_PX
  const maxMs = th.maxMs ?? TAP_MAX_MS
  const staleMs = th.staleMs ?? CLICK_STALE_MS
  if ((th.sinceUpMs ?? 0) > staleMs) return true // 距抬起太久：不是本次手势补发的 click
  if (g.cancelled) return false // 手势被滚动/系统打断（pointercancel）
  if (g.movePx > maxMove) return false // 起终点位移：滑过
  if (g.elapsedMs > maxMs) return false // 停留过久：属于长按动作，不算轻触
  return true
}

// 单例手势记录：整个应用只有一条主指针，共享一份即可（与 nativeFeel.js 的文档级监听同一风格）
const gesture = { cur: null, last: null, lastUpAt: 0 }
let installed = false

function snapshot() {
  const g = gesture.cur
  if (!g) return
  gesture.last = { ...g, elapsedMs: Date.now() - g.t0 }
  gesture.lastUpAt = Date.now()
  gesture.cur = null
}

function onDown(e) {
  if (e.pointerType === 'mouse' && e.button !== 0) return // 右键走 contextmenu，不参与点击判定
  gesture.cur = {
    id: e.pointerId,
    x0: e.clientX,
    y0: e.clientY,
    t0: Date.now(),
    movePx: 0,
    cancelled: false,
    pointerType: e.pointerType,
  }
}

function onMove(e) {
  const g = gesture.cur
  if (!g || e.pointerId !== g.id) return
  const d = Math.hypot(e.clientX - g.x0, e.clientY - g.y0)
  if (d > g.movePx) g.movePx = d
}

function onUp(e) {
  if (!gesture.cur || e.pointerId !== gesture.cur.id) return
  snapshot()
}

function onCancel(e) {
  if (!gesture.cur || e.pointerId !== gesture.cur.id) return
  gesture.cur.cancelled = true
  snapshot()
}

/**
 * click 事件里调用：返回该次 click 是否来自一次真正的轻触。
 * 滑动过程中（pointercancel）与滑动结束后（补发 click）都会被拦住。
 */
export function isTap(e, options = {}) {
  if (typeof document !== 'undefined' && !installed) {
    installed = true
    document.addEventListener('pointerdown', onDown, true)
    document.addEventListener('pointermove', onMove, true)
    document.addEventListener('pointerup', onUp, true)
    document.addEventListener('pointercancel', onCancel, true)
  }
  const g = gesture.last
  if (!g) return true
  return classifyTap(g, { ...options, sinceUpMs: Date.now() - gesture.lastUpAt })
}

// 注入式卡片脚本（new Function）跑在全局作用域，读不到模块导入 —— 把同一个判定挂到一个全局名，
// 卡片脚本与 Vue 组件共用同一实现，避免在卡片里再写一份判定。
if (typeof window !== 'undefined') window.hcTap = isTap

// 单测用：清空手势记录
export function resetTap() {
  gesture.cur = null
  gesture.last = null
  gesture.lastUpAt = 0
}
