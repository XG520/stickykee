<template>
  <div
    v-if="modelValue"
    class="fixed inset-0 z-[90] flex items-end sm:items-center justify-center bg-black/50 sm:p-4"
    @click.self="close"
  >
    <div class="w-full max-w-xl max-h-[90vh] overflow-y-auto bg-surface border border-border rounded-t-2xl sm:rounded-2xl p-5 space-y-4">
      <div class="flex items-center justify-between">
        <h3 class="font-headline text-lg font-semibold">导入账单</h3>
        <button class="text-muted hover:text-on-surface" @click="close">
          <span class="material-symbols-outlined">close</span>
        </button>
      </div>

      <p class="text-xs text-muted font-body leading-relaxed">
        支持<span class="text-on-surface">京东金融</span>、鲨鱼记账、支付宝、微信导出的 CSV。
        京东金融在「我的 → 账单 → 开具交易流水」导出，Excel 里另存为 CSV（UTF-8）；
        鲨鱼记账在「我的 → 设置 → 导出数据」导出；支付宝在「我的 → 账单 → 开具交易流水证明」导出（GBK）；
        微信在「我 → 服务 → 钱包 → 账单 → 常见问题 → 下载账单」导出（UTF-8）。
        分类会自动映射到现有分类，对不上的自动新建；重复交易按订单号跳过。
        京东金融的积存金买卖会自动识别克重并汇总持仓。
      </p>

      <input ref="fileInput" type="file" accept=".csv,text/csv" class="hidden" @change="onFile" />
      <div class="flex items-center gap-2 flex-wrap">
        <button
          class="px-3 py-2 rounded-lg bg-surface-alt border border-border text-xs text-muted font-body"
          @click="pickFile"
        >选择 CSV 文件</button>
        <span class="text-xs font-body text-muted truncate max-w-[240px]">{{ fileName || '未选择文件' }}</span>
        <span v-if="encodingLabel" class="text-[10px] px-1.5 py-0.5 rounded-full bg-surface-alt text-muted">
          {{ encodingLabel }}
        </span>
      </div>

      <div class="grid grid-cols-2 gap-2">
        <UiSelect v-model="accountId" class="w-full text-sm" :options="accountOptions" />
        <button
          class="px-3 py-2 rounded-lg border border-border bg-surface-alt text-xs text-muted font-body disabled:opacity-50"
          :disabled="!content || loading"
          @click="run(false)"
        >{{ loading && !commitMode ? '解析中…' : '预览' }}</button>
      </div>

      <div v-if="result" class="space-y-2">
        <div class="flex items-center justify-between">
          <span class="text-[11px] px-2 py-0.5 rounded-full bg-primary/10 text-primary font-body">{{ sourceLabel }}</span>
          <span class="text-[11px] text-muted font-body">识别到 {{ result.total }} 条记录</span>
        </div>
        <div class="grid grid-cols-4 gap-2 text-center">
          <div class="bg-surface-alt rounded-xl py-2">
            <div class="text-[11px] text-muted font-body">共</div>
            <div class="text-sm font-semibold">{{ result.total }}</div>
          </div>
          <div class="bg-surface-alt rounded-xl py-2">
            <div class="text-[11px] text-muted font-body">可导入</div>
            <div class="text-sm font-semibold text-primary">{{ result.importable }}</div>
          </div>
          <div class="bg-surface-alt rounded-xl py-2">
            <div class="text-[11px] text-muted font-body">已存在</div>
            <div class="text-sm font-semibold">{{ result.duplicates }}</div>
          </div>
          <div class="bg-surface-alt rounded-xl py-2">
            <div class="text-[11px] text-muted font-body">跳过</div>
            <div class="text-sm font-semibold">{{ result.skipped }}</div>
          </div>
        </div>

        <div v-if="commitMode && result.imported > 0" class="text-xs text-primary font-body">
          已成功导入 {{ result.imported }} 条账单。
        </div>

        <div v-if="holding" class="rounded-xl border border-border p-3 space-y-2">
          <div class="flex items-center justify-between">
            <span class="text-xs font-body text-on-surface">积存金持仓（FIFO 成本法）</span>
            <span
              class="text-[10px] px-1.5 py-0.5 rounded-full font-body"
              :class="holding.complete ? 'bg-primary/10 text-primary' : 'bg-surface-alt text-muted'"
            >{{ holding.complete ? '数据完整' : '缺克重，仅供参考' }}</span>
          </div>
          <div class="grid grid-cols-3 gap-2 text-center">
            <div class="bg-surface-alt rounded-lg py-2">
              <div class="text-[10px] text-muted font-body">持有克重</div>
              <div class="text-sm font-semibold">{{ holding.grams }} 克</div>
            </div>
            <div class="bg-surface-alt rounded-lg py-2">
              <div class="text-[10px] text-muted font-body">平均成本</div>
              <div class="text-sm font-semibold">{{ holding.avg_cost_per_gram ? money(holding.avg_cost_per_gram) + '/克' : '—' }}</div>
            </div>
            <div class="bg-surface-alt rounded-lg py-2">
              <div class="text-[10px] text-muted font-body">已实现盈亏</div>
              <div class="text-sm font-semibold" :class="holding.realized > 0 ? 'text-primary' : (holding.realized < 0 ? 'text-error' : '')">
                {{ holding.realized ? money(holding.realized) : '—' }}
              </div>
            </div>
          </div>
          <div class="text-[10px] text-muted font-body leading-relaxed">
            买入 {{ holding.buy_count }} 笔 {{ holding.buy_grams }} 克（{{ money(holding.buy_amount) }}）·
            卖出 {{ holding.sell_count }} 笔 {{ holding.sell_grams }} 克（{{ money(holding.sell_amount) }}）<template v-if="holding.dividend">·
            收益 {{ money(holding.dividend) }}</template>
          </div>
          <div v-for="(w, i) in holding.warnings || []" :key="i" class="text-[10px] text-muted font-body">· {{ w }}</div>
        </div>
        <div v-if="result.errors?.length" class="text-xs text-error font-body">{{ result.errors.join('；') }}</div>

        <div v-if="result.items?.length" class="border border-border rounded-xl divide-y divide-border max-h-60 overflow-y-auto">
          <div
            v-for="(it, i) in result.items"
            :key="i"
            class="px-3 py-2 text-xs font-body flex items-center justify-between gap-2"
          >
            <div class="min-w-0">
              <div class="truncate">{{ it.note || it.counterparty || '未命名' }}</div>
              <div class="text-[10px] text-muted">{{ it.occurred_at }} · {{ it.category_name || '未分类' }}<template v-if="it.gold && it.gold_grams"> · 积存金 {{ it.gold_grams }} 克</template><template v-if="!it.gold && it.tags"> · #{{ it.tags }}</template></div>
            </div>
            <div class="text-right flex-shrink-0">
              <div :class="it.type === 'income' ? 'text-primary' : ''">
                {{ it.type === 'income' ? '+' : '-' }}{{ money(it.amount) }}
              </div>
              <div v-if="it.duplicate" class="text-[10px] text-muted">已存在</div>
              <div v-else-if="it.skipped" class="text-[10px] text-muted">{{ it.reason || '跳过' }}</div>
            </div>
          </div>
        </div>

        <button
          v-if="!commitMode || result.imported === 0"
          class="w-full py-2 rounded-xl bg-primary text-white text-sm disabled:opacity-50"
          :disabled="loading || !result.importable"
          @click="run(true)"
        >{{ loading && commitMode ? '导入中…' : `确认导入 ${result.importable} 条` }}</button>
        <button
          v-else
          class="w-full py-2 rounded-xl border border-border text-xs text-muted font-body"
          @click="close"
        >完成</button>
      </div>

      <div v-if="error" class="text-xs text-error font-body">{{ error }}</div>
    </div>
  </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import api from '@/api'
import UiSelect from '@/components/ui/UiSelect.vue'
import { useDismissable } from '@/composables/useDismissable'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  accounts: { type: Array, default: () => [] },
  defaultAccountId: { type: Number, default: 0 },
})
const emit = defineEmits(['update:modelValue', 'changed'])

const fileInput = ref(null)
const fileName = ref('')
const encodingLabel = ref('')
const content = ref('')
const accountId = ref(0)
const result = ref(null)
const holding = ref(null)
const loading = ref(false)
const commitMode = ref(false)
const error = ref('')

const activeAccounts = computed(() => (props.accounts || []).filter((a) => !a.archived))
const accountOptions = computed(() => [
  { label: '默认账户', value: 0 },
  ...activeAccounts.value.map((a) => ({ label: a.name, value: a.id })),
])
const sourceLabel = computed(() => {
  const map = { shark: '鲨鱼记账', alipay: '支付宝账单', wechat: '微信账单', ledger: '通用账本', jd_finance: '京东金融账单' }
  return map[result.value?.source] || '账单'
})

function money(cents) {
  return '¥' + (Number(cents || 0) / 100).toFixed(2)
}

function close() {
  emit('update:modelValue', false)
}

// 系统返回手势优先关闭本弹层
useDismissable(() => !!props.modelValue, close)

function reset() {
  fileName.value = ''
  encodingLabel.value = ''
  content.value = ''
  result.value = null
  holding.value = null
  error.value = ''
  commitMode.value = false
  const first = activeAccounts.value[0]
  accountId.value = props.defaultAccountId || (first ? first.id : 0)
  if (fileInput.value) fileInput.value.value = ''
}

function pickFile() {
  fileInput.value?.click()
}

// 支付宝导出为 GBK，微信为 UTF-8（带 BOM）：先严格按 UTF-8 解码，失败再回退 GBK。
function decodeCsv(buf) {
  try {
    return { text: new TextDecoder('utf-8', { fatal: true }).decode(buf), label: 'UTF-8' }
  } catch {
    try {
      return { text: new TextDecoder('gbk').decode(buf), label: 'GBK' }
    } catch {
      return { text: new TextDecoder('utf-8').decode(buf), label: 'UTF-8' }
    }
  }
}

async function onFile(e) {
  const file = e.target.files?.[0]
  if (!file) return
  error.value = ''
  result.value = null
  fileName.value = file.name
  try {
    const buf = await file.arrayBuffer()
    const { text, label } = decodeCsv(buf)
    content.value = text
    encodingLabel.value = label
  } catch {
    error.value = '读取文件失败'
  }
}

async function run(commit) {
  if (!content.value || loading.value) return
  loading.value = true
  commitMode.value = commit
  error.value = ''
  try {
    const res = await api.financeImport({
      content: content.value,
      account_id: accountId.value,
      commit,
    })
    result.value = res.data || {}
    if (commit && Number(result.value.imported || 0) > 0) emit('changed')
    // 京东金融流水导入后立刻回显积存金持仓，缺克重时只在弹窗里标「仅供参考」，不展示估算值。
    if (commit && result.value.source === 'jd_finance') loadHolding()
  } catch (e) {
    error.value = e.message || '导入失败'
  } finally {
    loading.value = false
  }
}

async function loadHolding() {
  try {
    const res = await api.financeGoldHoldings()
    holding.value = res.data || null
  } catch {
    holding.value = null
  }
}

watch(() => props.modelValue, (v) => {
  if (v) reset()
})
</script>
