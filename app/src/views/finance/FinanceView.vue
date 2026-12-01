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
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import FinanceTabBar from '@/components/finance/FinanceTabBar.vue'

const route = useRoute()
// 记一笔、已保存报表、账户/分类/周期账单/自动记账为独立全屏子页，均不渲染账本底栏。
const fullPages = [
  'finance-add', 'finance-reports',
  'finance-accounts', 'finance-categories', 'finance-recurring', 'finance-auto',
]
const showTab = computed(() => !fullPages.includes(route.name))
</script>
