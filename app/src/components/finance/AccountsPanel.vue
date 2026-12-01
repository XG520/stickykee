<template>
  <div class="space-y-3 lg:grid lg:grid-cols-12 lg:gap-5 lg:space-y-0 lg:items-start">
    <!-- 左侧：概览 + 列表 -->
    <div class="space-y-3 lg:col-span-7 lg:col-start-1">
      <section class="rounded-2xl bg-surface border border-border p-4">
        <div class="text-[11px] text-muted font-body">账户总余额</div>
        <div class="mt-1 font-headline text-[30px] leading-none font-semibold tabular-nums">{{ money(total) }}</div>
        <div class="mt-2 text-[11px] text-muted font-body">
          {{ active.length }} 个在用账户<template v-if="archived.length"> · {{ archived.length }} 个已归档</template>
        </div>
      </section>

      <section class="rounded-2xl bg-surface border border-border overflow-hidden">
        <div class="px-4 pt-3.5 pb-2 flex items-center justify-between">
          <span class="text-sm font-medium font-body">账户列表</span>
          <span class="text-[11px] text-muted font-body">{{ all.length }} 个</span>
        </div>
        <div v-if="all.length" class="divide-y divide-border">
          <div
            v-for="a in all"
            :key="a.id"
            class="flex items-center gap-3 px-4 py-3"
            :class="a.archived ? 'opacity-60' : ''"
          >
            <div class="w-10 h-10 rounded-full bg-surface-alt flex items-center justify-center flex-shrink-0 text-muted">
              <span class="material-symbols-outlined text-lg">{{ icons[a.kind] || 'wallet' }}</span>
            </div>
            <div class="flex-1 min-w-0">
              <div class="flex items-center gap-1.5 min-w-0">
                <span class="text-sm truncate">{{ a.name }}</span>
                <span v-if="a.archived" class="shrink-0 text-[10px] px-1.5 py-0.5 rounded-full bg-surface-alt text-muted font-body">已归档</span>
              </div>
              <div class="text-[11px] text-muted font-body truncate">{{ kinds[a.kind] || '其他' }}</div>
            </div>
            <div class="text-right flex-shrink-0">
              <div class="text-sm font-medium tabular-nums">{{ money(a.balance) }}</div>
              <div class="mt-1 flex items-center justify-end gap-2">
                <button class="text-[11px] text-muted hover:text-primary" @click="edit(a)">编辑</button>
                <button class="text-[11px] text-muted hover:text-error" @click="remove(a)">删除</button>
              </div>
            </div>
          </div>
        </div>
        <div v-else class="py-10 text-center">
          <div class="w-11 h-11 mx-auto rounded-full bg-surface-alt flex items-center justify-center text-muted">
            <span class="material-symbols-outlined">account_balance_wallet</span>
          </div>
          <p class="mt-2.5 text-xs text-muted font-body">还没有账户，先在右侧添加</p>
        </div>
      </section>
    </div>

    <!-- 右侧：新增 / 编辑 -->
    <section class="rounded-2xl bg-surface border border-border p-4 space-y-3 lg:col-span-5 lg:col-start-8 lg:sticky lg:top-20">
      <div class="flex items-center justify-between">
        <span class="text-sm font-medium font-body">{{ editingId ? '编辑账户' : '新增账户' }}</span>
        <span class="material-symbols-outlined text-base text-muted">{{ editingId ? 'edit' : 'add_card' }}</span>
      </div>
      <label class="block text-xs text-muted font-body">
        账户名称
        <input
          v-model="form.name"
          placeholder="如：现金 / 工资卡"
          class="mt-1 w-full px-3 py-2.5 rounded-lg bg-surface-alt border border-border text-sm text-on-surface outline-none focus:border-primary"
        />
      </label>
      <div class="grid grid-cols-1 min-[360px]:grid-cols-2 gap-2.5">
        <label class="block text-xs text-muted font-body">
          账户类型
          <UiSelect v-model="form.kind" class="mt-1 w-full text-sm" :options="kindOptions" />
        </label>
        <label class="block text-xs text-muted font-body">
          初始余额（元）
          <input
            v-model="form.opening"
            type="number"
            step="0.01"
            placeholder="0.00"
            class="mt-1 w-full px-3 py-2.5 rounded-lg bg-surface-alt border border-border text-sm text-on-surface outline-none focus:border-primary"
          />
        </label>
      </div>
      <p class="text-[10px] text-muted font-body leading-relaxed">
        初始余额仅用于首次创建；已产生流水后请通过记账调整，避免资产统计偏差。
      </p>
      <div v-if="error" class="text-xs text-error font-body">{{ error }}</div>
      <div class="flex justify-end gap-2 pt-0.5">
        <button v-if="editingId" class="px-3 py-2 rounded-lg text-xs text-muted border border-border" @click="cancel">取消</button>
        <button class="px-4 py-2 rounded-lg text-xs bg-primary text-white disabled:opacity-50" :disabled="saving" @click="save">
          {{ saving ? '保存中…' : editingId ? '保存' : '添加' }}
        </button>
      </div>
    </section>
  </div>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import api from '@/api'
import UiSelect from '@/components/ui/UiSelect.vue'
import { confirmAction } from '@/composables/useConfirm'
import { toast } from '@/utils/browserCommands'

const props = defineProps({
  accounts: { type: Array, default: () => [] },
})
const emit = defineEmits(['changed'])

const kinds = { cash: '现金', debit: '储蓄卡', credit: '信用卡', alipay: '支付宝', wechat: '微信', other: '其他' }
const icons = { cash: 'payments', debit: 'account_balance', credit: 'credit_card', alipay: 'qr_code', wechat: 'chat', other: 'wallet' }
const kindOptions = [
  { value: 'cash', label: '现金' },
  { value: 'debit', label: '储蓄卡' },
  { value: 'credit', label: '信用卡' },
  { value: 'alipay', label: '支付宝' },
  { value: 'wechat', label: '微信' },
  { value: 'other', label: '其他' },
]

const all = computed(() => props.accounts || [])
const active = computed(() => all.value.filter((a) => !a.archived))
const archived = computed(() => all.value.filter((a) => a.archived))
const total = computed(() => active.value.reduce((sum, a) => sum + Number(a.balance || 0), 0))

const form = reactive({ name: '', kind: 'cash', opening: '' })
const editingId = ref(0)
const saving = ref(false)
const error = ref('')

function money(cents) {
  return '¥' + (Number(cents || 0) / 100).toFixed(2)
}

function reset() {
  editingId.value = 0
  form.name = ''
  form.kind = 'cash'
  form.opening = ''
  error.value = ''
}

function edit(a) {
  editingId.value = a.id
  form.name = a.name
  form.kind = a.kind
  form.opening = (Number(a.opening_balance || 0) / 100).toString()
  error.value = ''
}

function cancel() {
  reset()
}

async function save() {
  error.value = ''
  if (!form.name.trim()) {
    error.value = '请填写账户名称'
    return
  }
  saving.value = true
  try {
    const payload = {
      name: form.name.trim(),
      kind: form.kind,
      currency: 'CNY',
      opening_balance: Math.round(Number(form.opening || 0) * 100),
      icon: icons[form.kind] || 'wallet',
      sort: 0,
    }
    if (editingId.value) {
      await api.updateFinanceAccount(editingId.value, payload)
    } else {
      await api.createFinanceAccount(payload)
    }
    reset()
    emit('changed')
  } catch (e) {
    error.value = e.message || '保存失败'
  } finally {
    saving.value = false
  }
}

async function remove(a) {
  error.value = ''
  const ok = await confirmAction({
    title: '删除账户',
    message: `删除账户「${a.name}」？\n已有流水时将转为归档。`,
    confirmText: '删除',
  })
  if (!ok) return
  try {
    const res = await api.deleteFinanceAccount(a.id)
    if (res.data && res.data.archived) {
      toast('该账户已有流水，已转为归档（不再出现在记账账户中）。')
    }
    if (editingId.value === a.id) reset()
    emit('changed')
  } catch (e) {
    error.value = e.message || '删除失败'
  }
}
</script>
