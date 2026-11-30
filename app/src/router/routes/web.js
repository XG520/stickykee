// Web 端路由表（基址 /）。
// 组成 = 跨端公共页面 + Web 端兜底规则；APK 端专属页面不会出现在这里。

import { APK_ROUTE_PREFIX } from '../terminal'
import { sharedRoutes } from './shared'

// 收集公共页面已注册的完整路径，用于把误入 /apk/* 的 Web 请求翻译回对应页面，
// 避免把 APK 链接发到浏览器时出现空白页（未收录的路径统一回到首页）。
function collectPaths(list, parent = '') {
  const paths = new Set()
  for (const r of list) {
    const joined = r.path.startsWith('/') ? r.path : `${parent}/${r.path}`
    // 归一化：合并重复斜杠、去掉末尾斜杠（根路径除外），与路由匹配的实际路径保持一致。
    const full = (joined.replace(/\/{2,}/g, '/').replace(/\/+$/, '')) || '/'
    paths.add(full)
    if (r.children) {
      for (const p of collectPaths(r.children, full)) paths.add(p)
    }
  }
  return paths
}

const sharedPaths = collectPaths(sharedRoutes)

export const webRoutes = [
  ...sharedRoutes,
  {
    // 兜底：被显式指定为 Web 端却带着 /apk 前缀时（如 /apk/settings?terminal=web），
    // 自动去掉前缀落到对应 Web 页面，保持「同一页面两端等价」。
    path: `${APK_ROUTE_PREFIX}/:pathMatch(.*)*`,
    name: 'web-apk-prefix-fallback',
    redirect: (to) => {
      const raw = to.params.pathMatch
      const rest = Array.isArray(raw) ? raw.join('/') : String(raw || '')
      const target = ('/' + rest).replace(/\/+$/, '') || '/'
      return sharedPaths.has(target) ? target : '/'
    },
  },
]
