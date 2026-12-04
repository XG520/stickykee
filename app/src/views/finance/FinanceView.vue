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
import { computed, onMounted } from 'vue'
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

// APK：进入财务模块时清掉「生活概览」残留的 hc-fit-view 类
//（body overflow:hidden 会导致文档级滚动失效）。
// 竖屏下 body 已统一设为滚动容器（见 main.css portrait 规则），无需再单独加类。
onMounted(() => {
  if (!isApk) return
  document.body.classList.remove('hc-fit-view')
  document.documentElement.classList.remove('hc-fit-view')
})
</script>
