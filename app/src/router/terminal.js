// 终端识别与路由基址：Web 端 / APK 端共用的唯一判定入口。
// 路由层（router/index.js）与工具层（utils/serverConfig.js 的 isApk）都从这里取结论，
// 避免出现两套判断标准导致「URL 在 APK 命名空间、UI 却按 Web 渲染」的错配。
//
// APK 端不做「路由表内手写 /apk 前缀」的复制，而是把前缀交给 history 的 base：
//   · 地址栏：/apk/map、/apk/inventory/finance/add …（与 Web 端完全不同的命名空间）
//   · route.path：仍然是 /map、/inventory/finance/add（组件里的路径判断、账本 Tab 高亮、
//     俯冲转场比较等全部无需改动）
// 这样既满足「APK 端独立前缀 + 独立路由表」，又不触碰任何既有页面与交互逻辑。

export const TERMINAL_WEB = 'web'
export const TERMINAL_APK = 'apk'

// APK 端 URL 前缀（不带结尾斜杠，history 的 base 需要结尾斜杠由 routeBase 补）
export const APK_ROUTE_PREFIX = '/apk'

// 手动指定终端的会话级覆盖（按标签页生效，关闭即失效，避免污染长期访问）
const OVERRIDE_KEY = 'hc_terminal_override'

function readOverride() {
  try {
    const v = sessionStorage.getItem(OVERRIDE_KEY)
    return v === TERMINAL_APK || v === TERMINAL_WEB ? v : null
  } catch { return null }
}

function writeOverride(v) {
  try {
    if (v === TERMINAL_APK || v === TERMINAL_WEB) sessionStorage.setItem(OVERRIDE_KEY, v)
    else sessionStorage.removeItem(OVERRIDE_KEY)
  } catch { /* 隐私模式：忽略即可，仅影响手动指定，不影响自动识别 */ }
}

function readSearch() {
  try { return new URLSearchParams(window.location.search) } catch { return new URLSearchParams() }
}

// 原生桥判定沿用历史口径：必须具备地址簿存储接口才算可信的 APK 环境，
// 否则旧版 APK 会被误判为 APK 端（表现为地址簿入口出现但读写无效）。
function hasNativeBridge() {
  return typeof window !== 'undefined'
    && !!window.StickyKeeNative
    && typeof window.StickyKeeNative.getServerConfig === 'function'
}

// 请求来源 → 终端。优先级：显式参数 > URL 前缀 > 会话覆盖 > 原生桥 > 默认 Web。
// 1) ?terminal=apk|web  手动指定（显式指令最强，可跨端预览）
// 2) /apk/... 路径前缀  地址栏本身就在 APK 命名空间内
// 3) sessionStorage     本次会话内由 navigateTo({ terminal }) 写入的手动指定
// 4) ?apk=1             历史调试开关，保留兼容
// 5) window.StickyKeeNative 壳页 / 远程页面注入的原生桥，真实 APK 环境
// 6) 其余一律 Web 端
function detectTerminal() {
  if (typeof window === 'undefined') return TERMINAL_WEB
  const params = readSearch()
  const asked = params.get('terminal')
  if (asked === 'auto') writeOverride(null)
  if (asked === TERMINAL_APK || asked === TERMINAL_WEB) return asked

  const { pathname } = window.location
  if (pathname === APK_ROUTE_PREFIX || pathname.startsWith(APK_ROUTE_PREFIX + '/')) return TERMINAL_APK

  const override = readOverride()
  if (override) return override

  if (params.get('apk') === '1') {
    if (!hasNativeBridge()) console.info('[debug] 已启用 APK UI 模拟（URL 参数 ?apk=1）')
    return TERMINAL_APK
  }
  if (hasNativeBridge()) return TERMINAL_APK
  return TERMINAL_WEB
}

// 本次启动的终端（启动后不变；跨端切换通过整页跳转重建路由，见 navigateTo）
export const terminal = detectTerminal()
export const isApkTerminal = terminal === TERMINAL_APK

// 路由基址：APK 端 /apk/，Web 端 /
export function routeBase(t = terminal) {
  return t === TERMINAL_APK ? APK_ROUTE_PREFIX + '/' : '/'
}

// /apk/map → /map（Web 端基址下原样返回，用于跨端换算与日志）
export function stripRouteBase(path, t = terminal) {
  if (t !== TERMINAL_APK) return path
  const p = String(path || '')
  if (p === APK_ROUTE_PREFIX) return '/'
  if (p.startsWith(APK_ROUTE_PREFIX + '/')) return p.slice(APK_ROUTE_PREFIX.length)
  return p
}

// /map → /apk/map（Web 端基址下原样返回）
export function withRouteBase(path, t = terminal) {
  const p = String(path || '/')
  const abs = p.startsWith('/') ? p : '/' + p
  if (t !== TERMINAL_APK) return abs
  if (abs === APK_ROUTE_PREFIX || abs.startsWith(APK_ROUTE_PREFIX + '/')) return abs
  return APK_ROUTE_PREFIX + abs
}

// 启动前把地址栏补齐到 APK 前缀：
// 整页跳转（登录失效跳 /login、退出登录 location.href='/login'、权限回收 /inventory 等）
// 可能落在不带前缀的旧地址上，这里统一迁移到 /apk/xxx，保证 URL 始终处在 APK 命名空间。
export function ensureRouteBase() {
  if (!isApkTerminal || typeof window === 'undefined') return
  const { pathname, search, hash } = window.location
  const base = APK_ROUTE_PREFIX + '/'
  if (pathname === APK_ROUTE_PREFIX) {
    window.history.replaceState(window.history.state, '', base + search + hash)
    return
  }
  if (pathname.startsWith(base)) return
  window.history.replaceState(window.history.state, '', APK_ROUTE_PREFIX + pathname + search + hash)
}

// 手动指定终端（不跳转，仅写入本次会话的判定结果）
export function setTerminalOverride(t) {
  writeOverride(t)
}

export function resetTerminalOverride() {
  writeOverride(null)
}

/**
 * 终端感知的跳转：可显式指定目标终端。
 * 同一终端内走 SPA 路由；跨终端时写入会话覆盖并整页跳转到目标终端基址，
 * 由下一次启动按目标终端重建路由表（HTTP 同源，无额外部署成本）。
 *
 * @param {import('vue-router').Router} router 当前路由实例
 * @param {string|object} target 路由地址，如 '/map' 或 { path: '/map', query: {...} }
 * @param {{ terminal?: 'web'|'apk', replace?: boolean }} [options]
 */
export function navigateTo(router, target, options = {}) {
  const asked = options.terminal
  const t = asked === TERMINAL_APK || asked === TERMINAL_WEB ? asked : terminal
  const replace = !!options.replace
  if (t === terminal) {
    return replace ? router.replace(target) : router.push(target)
  }
  const resolved = router.resolve(target)
  writeOverride(t)
  window.location.replace(withRouteBase(resolved.fullPath, t))
  return Promise.resolve()
}
