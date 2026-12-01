<template>
  <div class="space-y-3 lg:grid lg:grid-cols-12 lg:gap-5 lg:space-y-0 lg:items-start">
    <!-- 左侧：汇总 + 列表 -->
    <div class="space-y-3 lg:col-span-7 lg:col-start-1">
      <section class="rounded-2xl bg-surface border border-border p-4">
        <div class="grid grid-cols-2 gap-3">
          <div>
            <div class="text-[11px] text-muted font-body">每月固定支出</div>
            <div class="mt-1 font-headline text-xl leading-none font-semibold tabular-nums text-error">{{ money(monthlyExpense) }}</div>
          </div>
          <div>
            <div class="text-[11px] text-muted font-body">每月固定收入</div>
            <div class="mt-1 font-headline text-xl leading-none font-semibold tabular-nums text-primary">{{ money(monthlyIncome) }}</div>
          </div>
        </div>
        <div class="mt-3 text-[11px] text-muted font-body">
          共 {{ recurring.length }} 条周期账单，{{ enabledCount }} 条自动入账
        </div>
      </section>

      <section class="rounded-2xl bg-surface border border-border overflow-hidden">
        <div class="px-4 pt-3.5 pb-2 flex items-center justify-between">
          <span class="text-sm font-medium font-body">周期账单</span>
          <span class="text-[11px] text-muted font-body">{{ recurring.length }} 条</span>
        </div>
        <div v-if="loading" class="py-8 text-center text-xs text-muted font-body">加载中…</div>
        <div v-else-if="recurring.length" class="divide-y divide-border">
          <div v-for="x in recurring" :key="x.id" class="flex items-center gap-3 px-4 py-3">
            <div class="w-10 h-10 rounded-full bg-surface-alt flex items-center justify-center flex-shrink-0 text-muted">
              <span class="material-symbols-outlined text-lg">{{ x.type === 'income' ? 'payments' : 'receipt_long' }}</span>
            </div>
            <div class="flex-1 min-w-0">
              <div class="flex items-center gap-1.5 min-w-0">
                <span class="text-sm truncate">{{ x.name }}</span>
                <span class="shrink-0 text-[10px] px-1.5 py-0.5 rounded-full bg-surface-alt text-muted font-body">
                  {{ x.type === 'income' ? '收入' : '支出' }}
                </span>
                <span v-if="!x.enabled" class="shrink-0 text-[10px] px-1.5 py-0.5 rounded-full bg-surface-alt text-muted font-body">已暂停</span>
              </div>
              <div class="text-[11px] text-muted font-body truncate">
                每月 {{ x.day_of_month }} 日 · {{ x.account_name || '账户已删除' }}<template v-if="catName(x.category_id)"> · {{ catName(x.category_id) }}</template>
              </div>
            </div>
            <div class="text-right flex-shrink-0 space-y-1">
              <div class="text-sm font-medium tabular-nums">{{ money(x.amount) }}</div>
              <div class="flex items-center justify-end gap-2">
                <button class="text-[11px]" :class="x.enabled ? 'text-muted hover:text-primary' : 'text-primary'" @click="toggle(x)">
                  {{ x.enabled ? '暂停' : '启用' }}
                </button>
                <button class="text-[11px] text-muted hover:text-error" @click="remove(x)">删除</button>
              </div>
            </div>
          </div>
        </div>
        <div v-else class="py-10 text-center">
          <div class="w-11 h-11 mx-auto rounded-full bg-surface-alt flex items-center justify-center text-muted">
            <span class="material-symbols-outlined">event_repeat</span>
          </div>
          <p class="mt-2.5 text-xs text-muted font-body">还没有周期账单</p>
        </div>
      </section>
    </div>

    <!-- 右侧：新增 -->
    <section class="rounded-2xl bg-surface border border-border p-4 space-y-3 lg:col-span-5 lg:col-start-8 lg:sticky lg:top-20">
      <div class="flex items-center justify-between">
        <span class="text-sm font-medium font-body">新增周期账单</span>
        <span class="material-symbols-outlined text-base text-muted">event_repeat</span>
      </div>
      <label class="block text-xs text-muted font-body">
        名称
        <input
          v-model="form.name"
          placeholder="如：房租 / 视频会员"
          class="mt-1 w-full px-3 py-2.5 rounded-lg bg-surface-alt border border-border text-sm text-on-surface outline-none focus:border-primary"
        />
      </label>
      <div class="grid grid-cols-1 min-[360px]:grid-cols-2 gap-2.5">
        <label class="block text-xs text-muted font-body">
          类型
          <UiSelect v-model="form.type" class="mt-1 w-full text-sm" :options="typeOptions" />
        </label>
        <label class="block text-xs text-muted font-body">
          金额（元）
          <input
            v-model="form.amount"
            type="number"
            step="0.01"
            placeholder="0.00"
            class="mt-1 w-full px-3 py-2.5 rounded-lg bg-surface-alt border border-border text-sm text-on-surface outline-none focus:border-primary"
          />
        </label>
        <label class="block text-xs text-muted font-body">
          账户
          <UiSelect v-model="form.account_id" class="mt-1 w-full text-sm" :options="accountOptions" />
        </label>
        <label class="block text-xs text-muted font-body">
          分类
          <UiSelect v-model="form.category_id" class="mt-1 w-full text-sm" :options="categoryOptions" />
        </label>
        <label class="block text-xs text-muted font-body">
          每月入账日
          <input
            v-model.number="form.day_of_month"
            type="number"
            min="1"
            max="31"
            class="mt-1 w-full px-3 py-2.5 rounded-lg bg-surface-alt border border-border text-sm text-on-surface outline-none focus:border-primary"
          />
        </label>
        <label class="flex items-center gap-2 px-1 pt-5 text-xs text-muted font-body">
          <input v-model="form.enabled" type="checkbox" />
          创建后自动入账
        </label>
      </div>
      <div v-if="error" class="text-xs text-error font-body">{{ error }}</div>
      <div class="flex justify-end">
        <button class="px-4 py-2 rounded-lg text-xs bg-primary text-white disabled:opacity-50" :disabled="saving" @click="add">
          {{ saving ? '添加中…' : '添加' }}
        </button>
      </div>
    </section>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import api from '@/api'
import UiSelect from '@/components/ui/UiSelect.vue'
import { confirmAction } from '@/composables/useConfirm'

const props = defineProps({
  accounts: { type: Array, default: () => [] },
  categories: { type: Array, default: () => [] },
})
const emit = defineEmits(['changed'])

const typeOptions = [
  { label: '支出', value: 'expense' },
  { label: '收入', value: 'income' },
]

const recurring = ref([])
const loading = ref(true)
const saving = ref(false)
const error = ref('')
const form = reactive({
  name: '',
  type: 'expense',
  amount: '',
  account_id: 0,
  category_id: 0,
  day_of_month: 1,
  enabled: true,
})

const accountOptions = computed(() => [
  { label: '选择账户', value: 0 },
  ...(props.accounts || []).filter((a) => !a.archived).map((a) => ({ label: a.name, value: a.id })),
])

const flatCategories = computed(() => (props.categories || []).flatMap((c) => [
  { id: c.id, name: c.name, type: c.type },
  ...(c.children || []).map((ch) => ({ id: ch.id, name: `${c.name} / ${ch.name}`, type: ch.type })),
]))

const categoryOptions = computed(() => [
  { label: '不指定分类', value: 0 },
  ...flatCategories.value
    .filter((c) => c.type === form.type)
    .map((c) => ({ label: c.name, value: c.id })),
])

const enabledCount = computed(() => recurring.value.filter((x) => x.enabled).length)
const monthlyExpense = computed(() => recurring.value
  .filter((x) => x.enabled && x.type !== 'income')
  .reduce((s, x) => s + Number(x.amount || 0), 0))
const monthlyIncome = computed(() => recurring.value
  .filter((x) => x.enabled && x.type === 'income')
  .reduce((s, x) => s + Number(x.amount || 0), 0))

function money(cents) {
  return '¥' + (Number(cents || 0) / 100).toFixed(2)
}

function catName(id) {
  if (!id) return ''
  return (flatCategories.value.find((c) => c.id === id) || {}).name || ''
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const res = await api.financeRecurring()
    recurring.value = res.data || []
  } catch (e) {
    error.value = e.message || '加载周期账单失败'
  } finally {
    loading.value = false
  }
}

function payload(x, enabled) {
  return {
    name: x.name,
    type: x.type,
    amount: x.amount,
    account_id: x.account_id,
    category_id: x.category_id,
    day_of_month: x.day_of_month,
    enabled,
  }
}

async function add() {
  error.value = ''
  if (!form.name.trim()) {
    error.value = '请填写名称'
    return
  }
  if (!form.account_id) {
    error.value = '请选择账户'
    return
  }
  const amount = Math.round(Number(form.amount || 0) * 100)
  if (amount <= 0) {
    error.value = '请填写金额'
    return
  }
  saving.value = true
  try {
    await api.createFinanceRecurring({
      name: form.name.trim(),
      type: form.type,
      amount,
      account_id: form.account_id,
      category_id: form.category_id,
      day_of_month: Number(form.day_of_month) || 1,
      enabled: form.enabled,
    })
    form.name = ''
    form.amount = ''
    form.day_of_month = 1
    form.enabled = true
    await load()
    emit('changed')
  } catch (e) {
    error.value = e.message || '添加失败'
  } finally {
    saving.value = false
  }
}

async function toggle(x) {
  error.value = ''
  try {
    await api.updateFinanceRecurring(x.id, payload(x, !x.enabled))
    await load()
    emit('changed')
  } catch (e) {
    error.value = e.message || '操作失败'
  }
}

async function remove(x) {
  error.value = ''
  const ok = await confirmAction({
    title: '删除周期账单',
    message: `删除周期账单「${x.name}」？`,
    confirmText: '删除',
  })
  if (!ok) return
  try {
    await api.deleteFinanceRecurring(x.id)
    await load()
    emit('changed')
  } catch (e) {
    error.value = e.message || '删除失败'
  }
}

onMounted(load)
</script>
