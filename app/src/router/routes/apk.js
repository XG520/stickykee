// APK 端路由表（基址 /apk/）。
//
// 组成 = 跨端公共页面 + APK 端专属页面。
// 前缀由 history 的 base 注入（routeBase() = '/apk/'），所以：
//   · 地址栏：/apk/、/apk/map、/apk/inventory/finance/ledger …
//   · route.path：/、/map、/inventory/finance/ledger …（与 Web 端一致，组件无需改动）
//
// 新增 APK 专属页面时，只需在下方 apkOnlyRoutes 里追加一条：
//   1) 组件放到 @/views/apk/ 目录（建议独立目录，避免与 Web 页面混放）；
//   2) path 写不带 /apk 的相对根路径（如 '/messages'），实际地址自动变为 /apk/messages；
//   3) name 统一用 apk- 前缀，避免与公共页面重名；
//   4) meta.terminals 固定为 ['apk']，守卫会阻止 Web 端误入。
// Web 端路由表不含这些记录，因此两端互不影响。

import { sharedRoutes } from './shared'

export const apkOnlyRoutes = [
  // 示例（随用随开，取消注释并补上对应页面组件即可）：
  // {
  //   path: '/messages',
  //   name: 'apk-messages',
  //   component: () => import('@/views/apk/ApkMessagesView.vue'),
  //   meta: { title: '消息', terminals: ['apk'] },
  // },
]

export const apkRoutes = [
  ...sharedRoutes,
  ...apkOnlyRoutes,
]
