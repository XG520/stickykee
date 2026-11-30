// 原生手感层：涟漪反馈 + 触感反馈 + 触控基线开关。
// 纯 Web 实现，不引入 Capacitor 插件：APK 内 WebView 加载的是服务端网页，部署后即时生效。
// 不支持的设备（桌面浏览器、无振动马达）全部静默降级，不产生副作用。

const RIPPLE_TARGET = 'button, [data-ripple]'

let installed = false
let routerRef = null

// ==================== 系统返回手势（安卓全屏手势） ====================
// 原生壳（NativeBridge.handleBack）调用 window.__hcBack()：
//   返回 '1' 表示网页已处理（关闭弹层 / 路由返回），'0' 交回原生退到桌面。
// 弹层通过 pushBackGuard 注册，最后打开的最先响应，符合系统返回语义。
const backGuards = []

/**
 * 注册一个返回手势处理器（通常用于弹层/抽屉）。
 * @param {Function} close 关闭回调
 * @returns {Function} 注销函数
 */
export function pushBackGuard(close) {
  const guard = { close }
  backGuards.push(guard)
  return () => {
    const i = backGuards.indexOf(guard)
    if (i >= 0) backGuards.splice(i, 1)
  }
}

function handleSystemBack() {
  for (let i = backGuards.length - 1; i >= 0; i--) {
    const g = backGuards[i]
    if (typeof g.close === 'function') {
      g.close()
      return '1'
    }
  }
  // 无弹层：能回上一页就回，否则交回原生（退到桌面，不杀进程）
  if (routerRef) {
    const state = routerRef.options.history.state
    if (state && state.back) {
      routerRef.back()
      return '1'
    }
  }
  return '0'
}

// ==================== 系统栏 inset 同步 ====================
// 沉浸式全屏下 WebView 的 env(safe-area-inset-*) 只反映刘海，不含状态栏/手势条，
// 因此由原生注入真实高度（--sai-*），这里在启动时再兜底读一次。
// 注意单位：旧版 APK 注入的是物理像素，需按 devicePixelRatio 折算成 CSS px，
// 否则页面顶部/底部会按 dpr 倍留白（约 3 倍，表现为大片空白）。
let insetObserver = null

function syncInsets() {
  const n = window.StickyKeeNative
  if (!n || typeof n.getInsetTop !== 'function') return
  const root = document.documentElement
  // 新版 APK 提供 getInsetUnit（返回 dp）时说明已换算好，无需再除 dpr
  const legacy = typeof n.getInsetUnit !== 'function'
  const dpr = window.devicePixelRatio || 1
  const toCss = (v) => {
    if (typeof v !== 'number' || v < 0) return null
    return legacy ? Math.round(v / dpr) : v
  }
  const put = (k, v) => {
    const c = toCss(v)
    if (c === null) return
    if (root.style.getPropertyValue(k).trim() === `${c}px`) return
    root.style.setProperty(k, `${c}px`)
  }
  const applyAll = () => {
    try {
      put('--sai-top', n.getInsetTop())
      put('--sai-bottom', n.getInsetBottom())
      if (typeof n.getInsetLeft === 'function') put('--sai-left', n.getInsetLeft())
      if (typeof n.getInsetRight === 'function') put('--sai-right', n.getInsetRight())
    } catch { /* 原生桥不可用则保持 CSS 默认值 */ }
  }
  applyAll()
  // 旧包：原生在页面加载/inset 变化时会直接写入物理像素，这里持续纠正回 CSS px。
  // observer 只能有一个：syncInsets 会被 pageshow 反复调用，重复 new 会持续累积
  // 「每个 style 变更都跑一遍 rAF」的观察者，表现为主线程越来越卡。
  if (legacy && !insetObserver) {
    let fixing = false
    insetObserver = new MutationObserver(() => {
      if (fixing) return
      fixing = true
      requestAnimationFrame(() => {
        applyAll()
        fixing = false
      })
    })
    insetObserver.observe(root, { attributes: true, attributeFilter: ['style'] })
  }
}

/**
 * 触感反馈。
 * @param {'light'|'medium'|'heavy'} style 轻触 / 中 / 重
 */
export function haptic(style = 'light') {
  const ms = style === 'heavy' ? 20 : style === 'medium' ? 12 : 7
  try {
    if (typeof window.StickyKeeNative?.vibrate === 'function') {
      window.StickyKeeNative.vibrate(ms)
      return
    }
  } catch { /* 原生桥不可用时走 WebView 振动 */ }
  try { navigator.vibrate?.(ms) } catch { /* 不支持则忽略 */ }
}

// 涟漪：独立覆盖层，不改宿主的 overflow/圆角/阴影，避免影响既有布局
function spawnRipple(host, x, y) {
  let layer = host.querySelector(':scope > .hc-ripple-layer')
  if (!layer) {
    layer = document.createElement('span')
    layer.className = 'hc-ripple-layer'
    host.appendChild(layer)
  }
  const rect = host.getBoundingClientRect()
  const size = Math.max(rect.width, rect.height) * 2.2
  const dot = document.createElement('span')
  dot.className = 'hc-ripple-dot'
  dot.style.width = `${size}px`
  dot.style.height = `${size}px`
  dot.style.left = `${x - rect.left - size / 2}px`
  dot.style.top = `${y - rect.top - size / 2}px`
  layer.appendChild(dot)
  dot.addEventListener('animationend', () => dot.remove(), { once: true })
}

function onPointerDown(e) {
  // 鼠标不触发：桌面端保留 hover / active 语义
  if (e.pointerType === 'mouse') return
  const host = e.target.closest?.(RIPPLE_TARGET)
  if (!host || host.disabled || host.dataset.ripple === 'off') return
  if (host.closest('input, textarea, select')) return
  if (getComputedStyle(host).position === 'static') host.style.position = 'relative'
  spawnRipple(host, e.clientX, e.clientY)
}

export function initNativeFeel(router) {
  routerRef = router || null
  syncInsets()
  // 页面重载/切换后重新暴露返回处理器（SPA 内通常不退订，重载时需重新挂上）
  window.__hcBack = handleSystemBack
  if (installed) return
  installed = true
  // 监听只注册一次：重复注册会让 pageshow 触发多份 syncInsets。
  window.addEventListener('pageshow', syncInsets)
  document.addEventListener('pointerdown', onPointerDown, { passive: true })
}
