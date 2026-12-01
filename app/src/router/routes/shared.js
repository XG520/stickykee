// 跨端公共页面目录：Web 端与 APK 端共用的页面定义。
//
// 约定：
//   · 路径与路由名必须与历史版本完全一致（组件内含大量 route.path / route.name 判断）；
//   · 新增「两端都要用」的页面写在这里，两端路由表自动同时生效；
//   · 仅某一端使用的页面不要写在这里，分别放到 web.routes.js 或 apk.routes.js。
//
// APK 端的 /apk 前缀不在此处书写，而是由 history 的 base 注入（见 router/terminal.js），
// 因此共享页面在 APK 端的地址栏是 /apk/map，而 route.path 仍是 /map。

export const sharedRoutes = [
  { path: '/login', name: 'login', component: () => import('@/views/LoginView.vue'), meta: { title: '登录', public: true } },
  { path: '/', name: 'home', component: () => import('@/views/HomeView.vue'), meta: { title: '首页' } },
  { path: '/map', name: 'map', component: () => import('@/views/MapView.vue'), meta: { title: '地图' } },
  { path: '/overview', name: 'overview', component: () => import('@/views/OverviewView.vue'), meta: { title: '能耗总览' } },
  { path: '/floorplan', name: 'floorplan', component: () => import('@/views/FloorplanView.vue'), meta: { title: '户型图' } },
  { path: '/devices', name: 'devices', component: () => import('@/views/DevicesView.vue'), meta: { title: '设备' } },
  {
    // 生活工作台：桌面端由 LifeLayout 提供左侧二级导航，移动端布局保持不变
    path: '/inventory',
    component: () => import('@/views/inventory/LifeLayout.vue'),
    meta: { title: '生活' },
    children: [
      { path: '', name: 'inventory', component: () => import('@/views/inventory/InventoryHomeView.vue'), meta: { title: '生活' } },
      { path: 'stock', name: 'inventory-stock', component: () => import('@/views/inventory/StockView.vue'), meta: { title: '库存' } },
      { path: 'shopping', name: 'inventory-shopping', component: () => import('@/views/inventory/ShoppingView.vue'), meta: { title: '购物清单' } },
      {
        path: 'finance',
        component: () => import('@/views/finance/FinanceView.vue'),
        // finance: 需管理员授权的记账查看权限；financeOperate: 记一笔需要操作权限
        meta: { title: '账本', hideGlobalTab: true, finance: true },
        children: [
          { path: '', redirect: '/inventory/finance/ledger' },
          { path: 'ledger', name: 'finance-ledger', component: () => import('@/views/finance/FinanceLedgerView.vue'), meta: { title: '账本' } },
          { path: 'charts', name: 'finance-charts', component: () => import('@/views/finance/FinanceChartsView.vue'), meta: { title: '图表' } },
          { path: 'add', name: 'finance-add', component: () => import('@/views/finance/FinanceAddView.vue'), meta: { title: '记一笔', financeOperate: true } },
          { path: 'calc', name: 'finance-calc', component: () => import('@/views/finance/FinanceCalcView.vue'), meta: { title: '消费计算器', financeOperate: true } },
          { path: 'plan', name: 'finance-plan', component: () => import('@/views/finance/FinancePlanView.vue'), meta: { title: '计划' } },
          { path: 'me', name: 'finance-me', component: () => import('@/views/finance/FinanceMeView.vue'), meta: { title: '我的' } },
          { path: 'reports', name: 'finance-reports', component: () => import('@/views/finance/FinanceReportsView.vue'), meta: { title: '已保存报表' } },
          // 账户 / 分类 / 周期账单 / 自动记账：独立全屏页（原「账户与分类」抽屉拆分为 4 个页面）
          { path: 'accounts', name: 'finance-accounts', component: () => import('@/views/finance/FinanceManageView.vue'), meta: { title: '账户管理', section: 'account' } },
          { path: 'categories', name: 'finance-categories', component: () => import('@/views/finance/FinanceManageView.vue'), meta: { title: '分类管理', section: 'category' } },
          { path: 'recurring', name: 'finance-recurring', component: () => import('@/views/finance/FinanceManageView.vue'), meta: { title: '周期账单', section: 'recurring' } },
          { path: 'auto', name: 'finance-auto', component: () => import('@/views/finance/FinanceManageView.vue'), meta: { title: '自动记账', section: 'auto' } },
        ],
      },
    ],
  },
  { path: '/scenes', name: 'scenes', component: () => import('@/views/ScenesView.vue'), meta: { title: '场景' } },
  { path: '/settings', name: 'settings', component: () => import('@/views/SettingsView.vue'), meta: { title: '设置' } },
]
