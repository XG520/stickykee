<template>
  <div>
    <router-view v-slot="{ Component }">
      <keep-alive :include="['FinanceLedgerView', 'FinanceChartsView']">
        <component :is="Component" />
      </keep-alive>
    </router-view>
    <FinanceTabBar v-if="showTab" />
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import FinanceTabBar from '@/components/finance/FinanceTabBar.vue'
import { isApk } from '@/utils/serverConfig'

const route = useRoute()
// 记一笔、已保存报表、账户/分类/周期账单/自动记账为独立全屏子页，均不渲染账本底栏。
const fullPages = [
  'finance-add', 'finance-reports',
  'finance-accounts', 'finance-categories', 'finance-recurring', 'finance-auto',
]
const showTab = computed(() => !fullPages.includes(route.name))

// APK：账本/图表等长列表页依赖 document 滚动。部分 WebView 从「生活概览」
// （hc-fit-view = body overflow:hidden）返回后文档级滚动会失效，这里在进入
// 财务模块时清掉残留类，并显式让 body 成为滚动容器（见 main.css .hc-page-scroll）。
onMounted(() => {
  if (!isApk) return
  document.body.classList.remove('hc-fit-view')
  document.documentElement.classList.remove('hc-fit-view')
  document.body.classList.add('hc-page-scroll')
})
onBeforeUnmount(() => {
  document.body.classList.remove('hc-page-scroll')
})
</script>
