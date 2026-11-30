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

const router = createRouter({
  history: createWebHistory(routeBase()),
  routes,
  scrollBehavior(to, from, savedPosition) {
    if (savedPosition) return savedPosition
    // 账本内部 tab 切换保持各自滚动位置（仅 keep-alive 的明细/图表），由页面 onActivated 恢复。
    const keepScroll = new Set(['finance-ledger', 'finance-charts'])
    if (keepScroll.has(to.name) && keepScroll.has(from.name)) {
      return false
    }
    return { top: 0 }
  },
})

installGuards(router, routes)

export default router
