<template>
  <div class="py-2 space-y-3 max-w-3xl mx-auto lg:max-w-none">
    <FinanceHeader
      :title="meta.title"
      :subtitle="meta.subtitle"
      to="/inventory/finance/me"
      back-label="返回我的"
      use-history
    />

    <div v-if="error" class="text-xs text-error font-body">{{ error }}</div>

    <div v-if="loading" class="py-16 text-center text-xs text-muted font-body">加载中…</div>
    <template v-else>
      <AccountsPanel v-if="section === 'account'" :accounts="accounts" @changed="load" />

      <section v-else-if="section === 'category'" class="rounded-2xl bg-surface border border-border p-4">
        <CategoryManager :categories="categories" @changed="load" />
      </section>

      <RecurringPanel
        v-else-if="section === 'recurring'"
        :accounts="accounts"
        :categories="categories"
        @changed="load"
      />

      <AutoImportPanel v-else :accounts="accounts" @changed="load" />
    </template>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import api from '@/api'
import FinanceHeader from '@/components/finance/FinanceHeader.vue'
import AccountsPanel from '@/components/finance/AccountsPanel.vue'
import CategoryManager from '@/components/finance/CategoryManager.vue'
import RecurringPanel from '@/components/finance/RecurringPanel.vue'
import AutoImportPanel from '@/components/finance/AutoImportPanel.vue'

const route = useRoute()

const sections = {
  account: { title: '账户管理', subtitle: '资产、账户与余额' },
  category: { title: '分类管理', subtitle: '记账 · 库存 · 计划共用一套分类' },
  recurring: { title: '周期账单', subtitle: '每月固定收支自动入账' },
  auto: { title: '自动记账', subtitle: '通知识别与官方账单导入' },
}

const section = computed(() => {
  const s = route.meta.section
  return s && sections[s] ? s : 'account'
})
const meta = computed(() => sections[section.value])

const accounts = ref([])
const categories = ref([])
const loading = ref(true)
const error = ref('')

async function load() {
  error.value = ''
  try {
    const [accs, cats] = await Promise.all([
      api.financeAccounts(true),
      api.financeCategories(),
    ])
    accounts.value = accs.data || []
    categories.value = cats.data || []
  } catch (e) {
    error.value = e.message || '加载失败'
  } finally {
    loading.value = false
  }
}

// 滚动复位交由路由层统一处理（前进回顶、返回恢复画幅），此处不再手动干预。
onMounted(load)
</script>
