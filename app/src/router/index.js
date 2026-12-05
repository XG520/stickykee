// 路由装配根：按终端选择路由表与基址。
//
// Web 端：基址 '/'，路由表 webRoutes（公共页面 + /apk/* 兜底翻译），行为与改造前完全一致。
// APK 端：基址 '/apk/'，路由表 apkRoutes（公共页面 + APK 专属页面），
//         地址栏全部落在 /apk/* 命名空间，route.path 仍是不带前缀的路径。
//
// 终端识别的判定顺序见 ./terminal.js；跨端跳转用 navigateTo()。

import { createRouter, createWebHistory } from 'vue-router'
import { TERMINAL_APK, terminal, routeBase, ensureRouteBase } from './terminal'
import { webRoutes } from './routes/web'
import { apkRoutes } from './routes/apk'
import { installGuards } from './guards'

// 一个运行时只装配一套路由表，两端的记录不会互相覆盖，也不会出现重名/重路径冲突。
const routes = terminal === TERMINAL_APK ? apkRoutes : webRoutes

// APK 端先补齐地址栏前缀，再创建 history：
// 整页跳转可能落在不带 /apk 的旧地址（如 /login、/inventory），此处统一迁移。
ensureRouteBase()

// ===== 页面滚动记忆：返回时恢复离开前的画幅，前进时回到顶部 =====
// 键 = fullPath。APK 端 body 是真实滚动容器（见 main.css .native-app 规则），
// vue-router 自带的视口滚动/恢复全部失效，统一由本模块记录并恢复；
// savedPosition 仅用来判定「后退/前进」（popstate 时非 null，值本身不可信）。
const scrollMemory = new Map()

function getScrollTop() {
  return Math.round(window.scrollY || document.body.scrollTop || 0)
}

function setScrollTop(top) {
  window.scrollTo({ top, behavior: 'auto' })
  document.body.scrollTop = top
}

let restoreTimers = []
function cancelPendingRestore() {
  restoreTimers.forEach(clearTimeout)
  restoreTimers = []
}
/** 多次重试恢复：目标页数据异步渲染时，首次设置会被 scrollHeight 钳制，等内容撑高后重试到位。 */
function scheduleScrollRestore(top) {
  cancelPendingRestore()
  let tries = 0
  const step = () => {
    setScrollTop(top)
    if (top > 0 && Math.abs(getScrollTop() - top) > 2 && tries < 5) {
      const t = setTimeout(step, [60, 120, 200, 320, 500][tries])
      tries++
      restoreTimers.push(t)
    }
  }
  step()
}

const router = createRouter({
  history: createWebHistory(routeBase()),
  routes,
  scrollBehavior(to, from, savedPosition) {
    // 账本内部 tab 切换保持各自滚动位置（仅 keep-alive 的明细/图表），由页面 onActivated 恢复，本模块不插手。
    const keepScroll = new Set(['finance-ledger', 'finance-charts'])
    if (keepScroll.has(to.name) && keepScroll.has(from.name)) return false
    // 后退/前进（savedPosition 非 null）恢复离开时的位置；前进新访问回到顶部。
    const isPop = savedPosition != null
    const target = isPop ? scrollMemory.get(to.fullPath) || 0 : 0
    scheduleScrollRestore(target)
    // 自行处理滚动，禁用 vue-router 内置滚动（APK 下其 window 滚动无效；Web 下统一走重试恢复更稳）
    return false
  },
})

// 离开页面前记录其滚动位置：scrollBehavior 执行时旧页 DOM 已卸载，必须放 beforeEach。
router.beforeEach((to, from) => {
  if (from.name && from.fullPath !== to.fullPath) {
    scrollMemory.set(from.fullPath, getScrollTop())
  }
  return true
})

installGuards(router, routes)

export default router
