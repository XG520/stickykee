<template>
  <div class="hc-add-root" :style="{ paddingTop: 'env(safe-area-inset-top)' }">
    <!-- 头部 -->
    <header class="hc-add-col flex items-center gap-2 px-3 h-14 shrink-0 border-b border-border/60">
      <button class="hc-ic" :aria-label="editing ? '取消编辑' : '关闭'" @click="close">
        <span class="material-symbols-outlined">{{ editing ? 'close' : 'arrow_back' }}</span>
      </button>
      <div class="flex-1 min-w-0">
        <div class="text-[10px] tracking-[0.14em] uppercase text-muted font-body">{{ editing ? '编辑账目' : copySource ? '复制账目' : '记一笔' }}</div>
        <h1 class="font-headline text-base font-semibold leading-tight truncate">{{ editing ? '修改这一笔' : copySource ? '复制并新建' : '快速记一笔' }}</h1>
      </div>
      <button
        class="h-9 px-3 rounded-full border border-border bg-surface-alt text-[11px] text-muted font-body flex items-center gap-1 disabled:opacity-50"
        :disabled="recognizing"
        @click="pickImage"
      >
        <span class="material-symbols-outlined text-base">photo_camera</span>
        {{ recognizing ? '识别中…' : '识图' }}
      </button>
      <input ref="fileInput" type="file" accept="image/*" class="hidden" @change="onImage" />
    </header>

    <!-- 分类与识图结果 -->
    <div class="hc-add-col flex-1 min-h-0 overflow-y-auto px-4 pt-3">
      <!-- 来源提示：编辑自动记账生成的流水时保留出处 -->
      <div
        v-if="editingSource"
        class="mb-3 flex items-start gap-2 px-3 py-2 rounded-xl text-[11px] font-body leading-relaxed"
        :class="editingSource.cls"
      >
        <span class="material-symbols-outlined text-sm shrink-0">{{ editingSource.icon }}</span>
        <span>此记录来自{{ editingSource.label }}，保存修改后会保留来源标记。</span>
      </div>
      <div class="grid grid-cols-2 gap-1 p-1 rounded-2xl bg-surface-alt">
        <button
          class="hc-type"
          :class="type === 'expense' ? 'hc-type--on bg-surface text-on-surface shadow-sm' : 'text-muted'"
          @click="setType('expense')"
        >
          <span class="material-symbols-outlined hc-type__icon text-base">south_west</span>
          支出
        </button>
        <button
          class="hc-type"
          :class="type === 'income' ? 'hc-type--on bg-surface text-on-surface shadow-sm' : 'text-muted'"
          @click="setType('income')"
        >
          <span class="material-symbols-outlined hc-type__icon text-base">north_east</span>
          收入
        </button>
      </div>

      <div v-if="candidates.length > 1" class="mt-3 space-y-1">
        <div class="text-[11px] text-muted font-body">识别到 {{ candidates.length }} 笔，点选填入</div>
        <button
          v-for="(c, i) in candidates"
          :key="i"
          class="w-full flex items-center justify-between gap-2 px-3 py-2 rounded-xl border border-primary/25 bg-primary/5 text-xs text-left"
          @click="applyCandidate(c)"
        >
          <span class="truncate">{{ c.type === 'income' ? '收入' : '支出' }} · {{ c.category || '未分类' }}{{ c.note ? ' · ' + c.note : '' }}</span>
          <span class="flex-shrink-0 font-medium text-primary">¥{{ (Number(c.amount || 0) / 100).toFixed(2) }}</span>
        </button>
      </div>

      <div v-if="recognizeError" class="mt-2 text-xs text-error font-body">{{ recognizeError }}</div>

      <!-- 分类九宫格 -->
      <div class="mt-3 space-y-2">
        <template v-for="(row, ri) in categoryRows" :key="'cat-row-' + ri">
          <div class="grid grid-cols-4 gap-2">
            <button
              v-for="c in row"
              :key="c.id"
              class="relative flex flex-col items-center gap-1.5 pt-3 pb-2.5 rounded-2xl border transition-colors"
              :class="isTopActive(c)
                ? 'border-primary bg-primary/10 text-primary'
                : 'border-border bg-surface-alt/50 text-on-surface active:border-primary/40'"
              @click="chooseCategory(c)"
            >
              <span
                class="w-10 h-10 rounded-full flex items-center justify-center"
                :class="isTopActive(c) ? 'bg-primary text-on-primary' : 'bg-surface-alt text-muted'"
              >
                <span class="material-symbols-outlined text-[22px]">{{ c.icon || 'label' }}</span>
              </span>
              <span class="text-[11px] font-body truncate max-w-full px-1">{{ c.name }}</span>
              <span
                v-if="isTopActive(c)"
                class="absolute top-1.5 right-1.5 material-symbols-outlined text-[15px] text-primary"
              >check_circle</span>
              <span
                v-else-if="hasChildren(c)"
                class="absolute top-1.5 right-1.5 material-symbols-outlined text-[15px] text-muted"
              >{{ expandedParent && expandedParent.id === c.id ? 'expand_less' : 'expand_more' }}</span>
            </button>
          </div>

          <!-- 子分类就地展开：直接挤开下一排，避免跑到列表最底部 -->
          <div
            v-if="expandedParent && row.some((c) => c.id === expandedParent.id)"
            data-subcat-panel
            class="rounded-2xl border border-border bg-surface-alt/40 px-2.5 pt-2 pb-2.5"
          >
            <div class="flex items-center justify-between mb-1.5 px-0.5">
              <span class="text-[11px] text-muted font-body">{{ expandedParent.name }} · 子分类</span>
              <span class="material-symbols-outlined text-[14px] text-faint">subdirectory_arrow_right</span>
            </div>
            <div class="flex flex-wrap gap-1.5">
              <button
                class="hc-chip"
                :class="categoryId === expandedParent.id ? 'hc-chip--on' : ''"
                @click="selectCategory(expandedParent)"
              >「{{ expandedParent.name }}」本身</button>
              <button
                v-for="ch in expandedParent.children"
                :key="ch.id"
                class="hc-chip"
                :class="categoryId === ch.id ? 'hc-chip--on' : ''"
                @click="selectCategory(ch)"
              >{{ ch.name }}</button>
            </div>
          </div>
        </template>

        <div v-if="!topCategories.length" class="text-xs text-muted py-6 text-center font-body">
          暂无分类
          <button class="block mx-auto mt-2 text-primary" @click="loadCategories">重新加载分类</button>
        </div>
      </div>

      <div class="mt-3 pb-2 text-[11px] text-muted font-body text-center">
        {{ categoryId ? '已选：' + selectedCategoryPath : '请选择一个分类' }}
      </div>
    </div>

    <!-- 金额 + 键盘 + 操作 -->
    <div class="hc-add-col shrink-0 px-4 pb-3" :style="{ paddingBottom: 'calc(0.75rem + env(safe-area-inset-bottom))' }">
      <div v-if="error" class="text-xs text-error font-body mb-1.5">{{ error }}</div>

      <div class="flex items-end justify-between gap-3">
        <div class="flex items-baseline gap-1 min-w-0" :class="type === 'income' ? 'text-accent' : 'text-on-background'">
          <span class="text-base font-body">{{ currencySymbol }}</span>
          <span class="font-headline text-[40px] leading-none font-semibold tracking-tight tabular-nums truncate">{{ displayText }}</span>
          <span class="hc-caret"></span>
        </div>
        <div class="text-right text-[10px] font-body text-muted shrink-0 max-w-[55%] truncate">
          {{ type === 'income' ? '收入' : '支出' }}
          <template v-if="currency !== 'CNY' && cnyPreview > 0"> · ≈ ¥{{ (cnyPreview / 100).toFixed(2) }}</template>
          <template v-if="showResult && amount"> · {{ amount }}</template>
          <template v-else-if="isExpression"> = ¥{{ resultText }}</template>
        </div>
      </div>

      <!-- 键盘：删除在右上、清空在左下（对角分离，降低误触）；= 在右下拇指位 -->
      <div class="grid grid-cols-4 gap-2 mt-3">
        <button v-for="k in keyRow1" :key="k" class="hc-key" @click="press(k)">{{ k }}</button>
        <button class="hc-key hc-key--del" aria-label="删除" @click="press('del')">
          <span class="material-symbols-outlined text-xl align-middle">backspace</span>
        </button>
        <button v-for="k in keyRow2" :key="k" class="hc-key" @click="press(k)">{{ k }}</button>
        <button class="hc-key" @click="press('+')">+</button>
        <button v-for="k in keyRow3" :key="k" class="hc-key" @click="press(k)">{{ k }}</button>
        <button class="hc-key" @click="press('-')">−</button>
        <button class="hc-key hc-key--clear" aria-label="清空" @click="press('clear')">AC</button>
        <button v-for="k in keyRow4" :key="k" class="hc-key" @click="press(k)">{{ k }}</button>
        <button class="hc-key hc-key--eq" aria-label="计算结果" @click="press('=')">=</button>
      </div>

      <button class="mt-2 w-full flex items-center gap-2 px-3 py-2 rounded-xl bg-surface-alt border border-border text-left" @click="moreOpen = true">
        <span class="material-symbols-outlined text-base text-muted">tune</span>
        <span class="flex-1 min-w-0 text-[11px] text-muted font-body truncate">
          {{ accountName }} · {{ payMethodLabel(payMethod) || '支付方式' }} · {{ date }}
        </span>
        <span class="material-symbols-outlined text-base text-muted">chevron_right</span>
      </button>

      <!-- 底部拇指区：返回（次）+ 保存（主），右手单手无需够左上角 -->
      <div class="mt-2 flex items-stretch gap-2">
        <button class="flex-none px-5 rounded-xl bg-surface-alt border border-border text-sm text-muted font-body active:scale-[.98] transition-transform" @click="close">
          返回
        </button>
        <button class="hc-primary flex-1 !mt-0" :disabled="saving" @click="save">
          <span>{{ saving ? '保存中…' : (editing ? '保存修改' : '保存这一笔') }}</span>
          <span v-if="!saving" class="material-symbols-outlined text-lg">check</span>
        </button>
      </div>
    </div>

    <!-- 补充信息 Sheet -->
    <div v-if="moreOpen" class="fixed inset-0 z-20 flex items-end justify-center bg-black/50" @click.self="moreOpen = false">
      <div class="w-full max-w-lg max-h-[85vh] overflow-y-auto bg-surface border border-border rounded-t-2xl p-5 space-y-3" style="padding-bottom: calc(1.25rem + env(safe-area-inset-bottom))">
        <div class="flex items-center justify-between">
          <h3 class="font-headline text-lg font-semibold">补充信息</h3>
          <button class="text-muted hover:text-on-surface" @click="moreOpen = false">
            <span class="material-symbols-outlined">close</span>
          </button>
        </div>

        <div class="grid grid-cols-2 gap-3">
          <label class="text-xs text-muted font-body">
            账户
            <UiSelect v-model="accountId" class="mt-1 w-full text-sm" :options="accountOptions" />
          </label>
          <label class="text-xs text-muted font-body">
            日期
            <input
              v-model="date"
              type="date"
              class="mt-1 w-full px-3 py-2 rounded-lg bg-surface-alt border border-border text-sm text-on-surface outline-none focus:border-primary"
            />
          </label>
        </div>

        <div class="space-y-1.5">
          <div class="text-xs text-muted font-body">支付方式</div>
          <div class="flex flex-wrap gap-1.5">
            <button class="hc-chip" :class="!payMethod ? 'hc-chip--on' : ''" @click="payMethod = ''">不记录</button>
            <button
              v-for="p in PAY_METHOD_OPTIONS"
              :key="p.value"
              class="hc-chip"
              :class="payMethod === p.value ? 'hc-chip--on' : ''"
              @click="payMethod = p.value"
            >{{ p.label }}</button>
          </div>
        </div>

        <label class="block text-xs text-muted font-body">
          备注
          <input
            v-model="note"
            placeholder="如：午饭 / 地铁 / 工资"
            class="mt-1 w-full px-3 py-2 rounded-lg bg-surface-alt border border-border text-sm text-on-surface outline-none focus:border-primary"
            @focus="loadNoteSuggestions(note)"
          />
        </label>

        <!-- 历史备注推荐：点击直接填入，减少重复输入 -->
        <div v-if="visibleNoteSuggestions.length" class="space-y-1">
          <div class="text-[10px] text-muted font-body">历史备注</div>
          <div class="flex flex-wrap gap-1.5">
            <button
              v-for="s in visibleNoteSuggestions"
              :key="s.note"
              type="button"
              class="hc-chip max-w-full"
              @click="note = s.note"
            >
              <span class="truncate">{{ s.note }}</span>
              <span v-if="s.count > 1" class="ml-1 text-[10px] opacity-60 shrink-0">×{{ s.count }}</span>
            </button>
          </div>
        </div>

        <div class="grid grid-cols-2 gap-3">
          <label class="text-xs text-muted font-body">
            币种
            <UiSelect v-model="currency" class="mt-1 w-full text-sm" :options="currencyOptions" />
          </label>
          <label v-if="currency !== 'CNY'" class="text-xs text-muted font-body">
            汇率（1 {{ currency }} = ? 元）
            <input
              v-model="fxRate"
              type="number"
              step="0.0001"
              min="0"
              placeholder="如 7.20"
              class="mt-1 w-full px-3 py-2 rounded-lg bg-surface-alt border border-border text-sm text-on-surface outline-none focus:border-primary"
            />
          </label>
          <label class="text-xs text-muted font-body col-span-2">
            标签
            <input
              v-model="tags"
              placeholder="逗号分隔，如：出差,报销"
              class="mt-1 w-full px-3 py-2 rounded-lg bg-surface-alt border border-border text-sm text-on-surface outline-none focus:border-primary"
            />
          </label>
        </div>

        <button class="hc-primary" @click="moreOpen = false">完成</button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import api from '@/api'
import UiSelect from '@/components/ui/UiSelect.vue'
import { financeCopy, financeEditing, bumpFinanceVersion } from '@/store/finance'
import { PAY_METHOD_OPTIONS, pad2, payMethodLabel } from '@/utils/finance'
import { txSource } from '@/utils/txSource'
import { useDismissable } from '@/composables/useDismissable'

defineOptions({ name: 'FinanceAddView' })

const router = useRouter()
const editing = financeEditing.value
const editingSource = txSource(editing)
const copySource = financeCopy.value

const keyRow1 = ['7', '8', '9']
const keyRow2 = ['4', '5', '6']
const keyRow3 = ['1', '2', '3']
const keyRow4 = ['0', '.']
const currencies = ['CNY', 'USD', 'EUR', 'JPY', 'HKD', 'GBP']
const currencySymbols = { CNY: '¥', USD: '$', EUR: '€', JPY: 'JP¥', HKD: 'HK$', GBP: '£' }
const currencyOptions = currencies.map((c) => ({ label: c, value: c }))

const categories = ref([])
const accounts = ref([])
const type = ref('expense')
const amount = ref('')
const accountId = ref(0)
const categoryId = ref(0)
const date = ref('')
const note = ref('')
const tags = ref('')
const currency = ref('CNY')
const fxRate = ref('')
const payMethod = ref('')
const expandedParent = ref(null)
const moreOpen = ref(false)
// 「补充信息」Sheet：系统返回手势优先关闭浮层
useDismissable(() => moreOpen.value, () => { moreOpen.value = false })
const saving = ref(false)
const error = ref('')

const candidates = ref([])
const recognizing = ref(false)
const recognizeError = ref('')
const fileInput = ref(null)
const noteSuggestions = ref([])
let noteSuggestTimer = 0

const currencySymbol = computed(() => currencySymbols[currency.value] || currency.value)
const accountOptions = computed(() => (accounts.value || []).map((a) => ({ label: a.name, value: a.id })))
const accountName = computed(() => {
  const a = accounts.value.find((x) => x.id === accountId.value)
  return a ? a.name : '未选账户'
})

const topCategories = computed(() => categories.value.filter((c) => c.type === type.value))
// 每行 4 个：子分类面板按行插入，点击父分类时直接挤开下一排
const categoryRows = computed(() => {
  const rows = []
  for (let i = 0; i < topCategories.value.length; i += 4) {
    rows.push(topCategories.value.slice(i, i + 4))
  }
  return rows
})

const flatCategories = computed(() => {
  const out = []
  for (const c of categories.value) {
    if (c.type !== type.value) continue
    out.push(c)
    for (const ch of c.children || []) out.push({ ...ch, parent_id: ch.parent_id || c.id })
  }
  return out
})

const selectedCategory = computed(() => flatCategories.value.find((c) => c.id === categoryId.value) || null)
const selectedCategoryPath = computed(() => {
  const c = selectedCategory.value
  if (!c) return ''
  if (c.parent_id) {
    const p = topCategories.value.find((x) => x.id === c.parent_id)
    if (p) return `${p.name} · ${c.name}`
  }
  return c.name
})

const cnyPreview = computed(() => {
  if (currency.value === 'CNY') return 0
  const rate = Number(fxRate.value)
  if (!(rate > 0)) return 0
  const result = evalExpr(amount.value)
  if (result === null) return 0
  return Math.round(result * 100 * rate)
})

// 历史备注推荐（排除与当前输入完全相同的项）
const visibleNoteSuggestions = computed(() =>
  noteSuggestions.value.filter((s) => s.note !== note.value.trim()),
)

function todayString() {
  const d = new Date()
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`
}

function hasChildren(c) {
  return !!(c && c.children && c.children.length)
}

function isTopActive(c) {
  if (categoryId.value === c.id) return true
  return (c.children || []).some((ch) => ch.id === categoryId.value)
}

function defaultCategory(t) {
  const tops = categories.value.filter((c) => c.type === t)
  const preferred = tops.find((c) => c.name === '餐饮') || tops[0]
  if (!preferred) return 0
  if (hasChildren(preferred)) {
    const ch = preferred.children[0]
    return ch ? ch.id : preferred.id
  }
  return preferred.id
}

function syncDrill() {
  const c = selectedCategory.value
  if (c && c.parent_id) {
    expandedParent.value = topCategories.value.find((x) => x.id === c.parent_id) || null
  } else {
    expandedParent.value = null
  }
}

function setType(t) {
  if (type.value === t) return
  type.value = t
  expandedParent.value = null
  categoryId.value = defaultCategory(t)
  error.value = ''
}

function chooseCategory(c) {
  categoryId.value = c.id
  error.value = ''
  if (!hasChildren(c)) {
    expandedParent.value = null
    return
  }
  // 再次点击已展开的分类则收起；否则就地展开到当前行下方
  expandedParent.value = expandedParent.value && expandedParent.value.id === c.id ? null : c
  // 点击行贴近可视区底部时，保证展开的子分类面板可见
  if (expandedParent.value) {
    nextTick(() => {
      const el = document.querySelector('[data-subcat-panel]')
      if (el) el.scrollIntoView({ block: 'nearest' })
    })
  }
}

function selectCategory(c) {
  categoryId.value = c.id
  error.value = ''
}

function press(k) {
  if (k === 'clear') {
    amount.value = ''
    showResult.value = false
    resultWarned.value = false
    error.value = ''
    return
  }
  if (k === 'del') {
    if (showResult.value) {
      // 结果态：直接删除当前显示结果的一个字符，而不是跳回原表达式
      amount.value = resultText.value.slice(0, -1)
      showResult.value = false
    } else {
      amount.value = amount.value.slice(0, -1)
    }
    resultWarned.value = false
    error.value = ''
    return
  }
  if (k === '=') {
    // 没有 + / − 时是单纯数字，无需计算
    if (!isExpression.value) return
    showResult.value = true
    resultWarned.value = false
    error.value = ''
    return
  }
  // 已得出结果时：第一次按数字仅提示；再次按数字则清空并从该数字重新输入
  if (showResult.value && k !== '+' && k !== '-') {
    if (!resultWarned.value) {
      resultWarned.value = true
      error.value = '已得出结果：按 + / − 可继续计算，按 ⌫ 可修改；再按一次数字将清空并重新输入'
      return
    }
    showResult.value = false
    resultWarned.value = false
    error.value = ''
    amount.value = k === '.' ? '0.' : k
    return
  }
  // 运算符 + -：追加到当前金额后，允许继续输入下一段数字
  if (k === '+' || k === '-') {
    error.value = ''
    resultWarned.value = false
    if (showResult.value) {
      // 在结果基础上继续加减：以结果为新表达式起点
      amount.value = resultText.value
      showResult.value = false
    }
    if (!amount.value) amount.value = '0'
    // 末尾是运算符时不重复
    if (amount.value[amount.value.length - 1] === '+' || amount.value[amount.value.length - 1] === '-') return
    amount.value += k
    return
  }
  if (k === '.') {
    error.value = ''
    // 找到当前段（最后一个运算符之后的部分），判断是否已有小数点
    const segStart = Math.max(amount.value.lastIndexOf('+'), amount.value.lastIndexOf('-')) + 1
    const seg = amount.value.slice(segStart)
    if (seg.includes('.')) return
    if (seg === '') amount.value += '0'
    amount.value += '.'
    return
  }
  // 数字
  error.value = ''
  const last = amount.value[amount.value.length - 1]
  if (last === '+' || last === '-') {
    // 运算符后直接输入数字
    amount.value += k
  } else {
    // 当前段已有两位小数则忽略
    const segStart = Math.max(amount.value.lastIndexOf('+'), amount.value.lastIndexOf('-')) + 1
    const seg = amount.value.slice(segStart)
    const dotIdx = seg.indexOf('.')
    if (dotIdx >= 0 && seg.length - dotIdx - 1 >= 2) return
    if (amount.value === '0') amount.value = k
    else amount.value += k
  }
}

function evalExpr(s) {
  if (!s) return null
  // 只允许数字、小数点、+ -
  const parts = s.split(/(?=[+\-])/).filter(Boolean)
  if (!parts.length) return null
  let sum = 0
  for (const p of parts) {
    const body = p.replace(/^[+\-]/, '')
    // 悬空的末尾运算符或小数点：跳过（如 "789+" → 789）
    if (body === '' || body === '.') continue
    const n = Number(body)
    if (Number.isNaN(n)) return null
    sum += (p[0] === '-' ? -1 : 1) * n
  }
  return Math.round(sum * 100) / 100
}

const resultValid = computed(() => {
  const s = amount.value
  if (!s) return false
  if (!/[\d.]/.test(s)) return false
  return true
})
const resultText = computed(() => {
  if (!resultValid.value) return '0'
  const v = evalExpr(amount.value)
  if (v === null) return '0'
  return v === 0 ? '0' : String(v)
})

const showResult = ref(false)
// 结果态下是否已提示过「再按数字会清空重输」
const resultWarned = ref(false)
const displayText = computed(() => showResult.value ? resultText.value : (amount.value || '0'))
// 是否含运算符（排除开头的负号）
const isExpression = computed(() => /[+\-]/.test(amount.value.slice(1)))

async function loadCategories() {
  try {
    const res = await api.financeCategories()
    categories.value = res.data || []
    if (!categoryId.value) {
      const id = defaultCategory(type.value)
      if (id) categoryId.value = id
    }
    syncDrill()
  } catch (e) {
    error.value = e.message || '分类加载失败'
  }
}

async function loadNoteSuggestions(q = '') {
  try {
    const res = await api.financeNoteSuggestions(String(q || '').trim(), 8)
    noteSuggestions.value = (res.data || []).filter((s) => s && s.note)
  } catch {
    // 推荐失败不影响记账主流程，静默降级为手动输入
  }
}

async function loadAccounts() {
  try {
    const res = await api.financeAccounts()
    accounts.value = res.data || []
    if (!accountId.value) {
      const last = Number(localStorage.getItem('hc_fin_last_account') || 0)
      const found = accounts.value.find((a) => a.id === last)
      accountId.value = found ? found.id : ((accounts.value[0] || {}).id || 0)
    }
  } catch (e) {
    error.value = e.message || '账户加载失败'
  }
}

function resetFromEditing() {
  const tx = editing || copySource
  if (tx) {
    type.value = tx.type === 'income' ? 'income' : 'expense'
    const cents = Number(tx.orig_amount) > 0 ? Number(tx.orig_amount) : Number(tx.amount || 0)
    amount.value = (cents / 100).toFixed(2).replace(/\.?0+$/, '') || '0'
    accountId.value = tx.account_id || 0
    categoryId.value = tx.category_id || 0
    // 编辑保留原日期；复制默认记到今天
    date.value = editing
      ? ((tx.occurred_at || '').slice(0, 10) || todayString())
      : todayString()
    note.value = tx.note || ''
    tags.value = tx.tags || ''
    currency.value = tx.currency || 'CNY'
    fxRate.value = Number(tx.fx_rate) > 0 ? String(tx.fx_rate) : ''
    payMethod.value = tx.pay_method || ''
    return
  }
  type.value = 'expense'
  amount.value = ''
  date.value = todayString()
  note.value = ''
  tags.value = ''
  currency.value = 'CNY'
  fxRate.value = ''
  payMethod.value = ''
}

function pickImage() {
  if (recognizing.value) return
  fileInput.value?.click()
}

function applyCandidate(c) {
  type.value = c.type === 'income' ? 'income' : 'expense'
  amount.value = (Number(c.amount || 0) / 100).toFixed(2).replace(/\.?0+$/, '') || '0'
  showResult.value = false
  resultWarned.value = false
  const exact = flatCategories.value.find((x) => x.name === c.category)
  const loose = flatCategories.value.find((x) => c.category && (x.name.includes(c.category) || c.category.includes(x.name)))
  if (exact || loose) categoryId.value = (exact || loose).id
  if (c.note) note.value = c.note
  if (c.tags) tags.value = c.tags
  if (c.occurred_at) date.value = String(c.occurred_at).slice(0, 10)
  expandedParent.value = null
  error.value = ''
  candidates.value = []
}

async function onImage(e) {
  const file = e.target.files && e.target.files[0]
  if (!file) return
  recognizeError.value = ''
  recognizing.value = true
  try {
    const dataUrl = await new Promise((resolve, reject) => {
      const reader = new FileReader()
      reader.onload = () => resolve(reader.result)
      reader.onerror = reject
      reader.readAsDataURL(file)
    })
    const res = await api.financeRecognize(dataUrl)
    candidates.value = (res.data && res.data.items) || []
    if (!candidates.value.length) {
      recognizeError.value = '未识别到账目，可手动填写'
    } else {
      applyCandidate(candidates.value[0])
    }
  } catch (err) {
    recognizeError.value = err.message || '识别失败'
  } finally {
    recognizing.value = false
    e.target.value = ''
  }
}

function close() {
  if (editing || copySource) {
    financeEditing.value = null
    financeCopy.value = null
    router.back()
    return
  }
  if (window.history.length > 1) router.back()
  else router.replace('/inventory/finance/ledger')
}

async function save() {
  error.value = ''
  const result = evalExpr(amount.value)
  if (result === null) {
    error.value = '请输入有效金额'
    return
  }
  const cents = Math.round(result * 100)
  if (cents <= 0) {
    error.value = '金额必须大于 0'
    return
  }
  let cnyCents = cents
  if (currency.value !== 'CNY') {
    const rate = Number(fxRate.value)
    if (!(rate > 0)) {
      error.value = '请填写汇率'
      moreOpen.value = true
      return
    }
    cnyCents = Math.round(cents * rate)
  }
  if (!accountId.value) {
    error.value = '请选择账户'
    moreOpen.value = true
    return
  }
  if (!date.value) {
    error.value = '请选择日期'
    moreOpen.value = true
    return
  }
  const now = new Date()
  const time = editing && (editing.occurred_at || '').length > 10
    ? editing.occurred_at.slice(11, 16)
    : `${pad2(now.getHours())}:${pad2(now.getMinutes())}`
  const payload = {
    type: type.value,
    amount: cnyCents,
    account_id: accountId.value,
    category_id: categoryId.value,
    currency: currency.value,
    orig_amount: currency.value === 'CNY' ? 0 : cents,
    fx_rate: currency.value === 'CNY' ? 0 : Number(fxRate.value),
    note: note.value.trim(),
    tags: tags.value.trim(),
    pay_method: payMethod.value || '',
    occurred_at: `${date.value} ${time}`,
  }
  saving.value = true
  try {
    if (editing) await api.updateFinanceTransaction(editing.id, payload)
    else await api.createFinanceTransaction(payload)
    localStorage.setItem('hc_fin_last_account', String(accountId.value))
    bumpFinanceVersion()
    financeEditing.value = null
    financeCopy.value = null
    router.replace('/inventory/finance/ledger')
  } catch (e) {
    error.value = e.message || '保存失败'
  } finally {
    saving.value = false
  }
}

function onKeydown(e) {
  if (saving.value) return
  // 焦点在输入框（备注/日期/标签等）时不拦截键盘
  const tag = (e.target && e.target.tagName) || ''
  if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || (e.target && e.target.isContentEditable)) return
  if (e.key >= '0' && e.key <= '9') {
    press(e.key)
    e.preventDefault()
  } else if (e.key === '.') {
    press('.')
    e.preventDefault()
  } else if (e.key === '+') {
    press('+')
    e.preventDefault()
  } else if (e.key === '-' && !e.ctrlKey) {
    press('-')
    e.preventDefault()
  } else if (e.key === '=') {
    // 等号只计算结果，不保存
    press('=')
    e.preventDefault()
  } else if (e.key === 'Backspace') {
    press('del')
    e.preventDefault()
  } else if (e.key === 'Enter') {
    save()
    e.preventDefault()
  }
}

// 进入「补充信息」即预取历史备注；输入时按内容做防抖匹配
watch(moreOpen, (open) => {
  if (open) loadNoteSuggestions(note.value)
})

watch(note, (v) => {
  if (!moreOpen.value) return
  window.clearTimeout(noteSuggestTimer)
  noteSuggestTimer = window.setTimeout(() => loadNoteSuggestions(v), 300)
})

onMounted(async () => {
  resetFromEditing()
  await Promise.all([loadCategories(), loadAccounts()])
  if (editing || copySource) syncDrill()
  document.addEventListener('keydown', onKeydown)
})

onBeforeUnmount(() => {
  document.removeEventListener('keydown', onKeydown)
  window.clearTimeout(noteSuggestTimer)
  financeEditing.value = null
  financeCopy.value = null
})
</script>

<style scoped>
.hc-add-root {
  position: fixed;
  inset: 0;
  z-index: 80;
  display: flex;
  flex-direction: column;
  background: rgb(var(--c-background));
  color: rgb(var(--c-on-background));
}
.hc-ic {
  width: 44px;
  height: 44px;
  border-radius: 9999px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: rgb(var(--c-on-surface));
  flex-shrink: 0;
}
.hc-ic:hover { background: rgb(var(--c-surface-alt)); }

/* 桌面端把全屏记账页约束为居中单列，移动端保持满宽 */
.hc-add-col {
  width: 100%;
  max-width: 30rem;
  margin-left: auto;
  margin-right: auto;
}

.hc-type {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 8px 0;
  border-radius: 12px;
  font-size: 13px;
  font-family: var(--font-body);
  transition: background-color .18s, color .18s, box-shadow .18s;
}
/* 选中态颜色放在按钮上，图标节点不参与动态 class 补丁，避免图标被重建 */
.hc-type__icon { color: inherit; }
.hc-type--on .hc-type__icon { color: rgb(var(--c-primary)); }

.hc-chip {
  height: 32px;
  padding: 0 12px;
  border-radius: 9999px;
  border: 1px solid rgb(var(--c-border));
  background: rgb(var(--c-surface-alt));
  color: rgb(var(--c-muted));
  font-size: 12px;
  font-family: var(--font-body);
  display: inline-flex;
  align-items: center;
  transition: background-color .15s, color .15s, border-color .15s;
}
.hc-chip--on {
  background: rgb(var(--c-primary));
  border-color: rgb(var(--c-primary));
  color: rgb(var(--c-on-primary));
}

.hc-key {
  height: 46px;
  border-radius: 14px;
  border: 1px solid rgb(var(--c-border));
  background: rgb(var(--c-surface-alt));
  color: rgb(var(--c-on-surface));
  font-family: var(--font-headline);
  font-size: 19px;
  font-weight: 500;
  transition: background-color .12s, transform .08s, border-color .12s;
}
.hc-key:hover { border-color: rgb(var(--c-primary) / .4); }
.hc-key:active { background: rgb(var(--c-primary) / .12); transform: scale(.97); }

/* 删除键：右上角固定位，弱化配色，与数字键区分 */
.hc-key--del {
  color: rgb(var(--c-muted));
  background: rgb(var(--c-surface));
}
.hc-key--del:active { background: rgb(var(--c-surface-hover)); }

/* 清空键（AC）：左下角，红色描边，与删除键对角分离防误触 */
.hc-key--clear {
  color: rgb(var(--c-error));
  background: rgb(var(--c-error) / .08);
  border-color: rgb(var(--c-error) / .35);
  font-family: var(--font-body);
  font-size: 14px;
  font-weight: 700;
  letter-spacing: .02em;
}
.hc-key--clear:active { background: rgb(var(--c-error) / .18); }

/* 等号：右下角主操作位 */
.hc-key--eq {
  color: rgb(var(--c-primary));
  border-color: rgb(var(--c-primary) / .45);
  font-weight: 600;
}
.hc-key--eq:active { background: rgb(var(--c-primary) / .16); }

.hc-primary {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 48px;
  border-radius: 14px;
  background: rgb(var(--c-primary));
  color: rgb(var(--c-on-primary));
  font-size: 14px;
  font-family: var(--font-body);
  font-weight: 500;
  box-shadow: 0 8px 22px rgb(var(--c-primary) / .22);
  transition: opacity .15s, transform .08s;
}
.hc-primary:disabled { opacity: .45; box-shadow: none; }
.hc-primary:active:not(:disabled) { transform: scale(.99); }

.hc-caret {
  display: inline-block;
  width: 2px;
  height: 28px;
  margin-left: 1px;
  border-radius: 1px;
  background: rgb(var(--c-primary));
  animation: hc-blink 1.1s steps(1, end) infinite;
}
@keyframes hc-blink { 0%, 49% { opacity: 1; } 50%, 100% { opacity: 0; } }
</style>
