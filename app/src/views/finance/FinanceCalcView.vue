<template>
  <div class="hc-calc-root" :style="{ paddingTop: 'env(safe-area-inset-top)' }">
    <!-- 头部 -->
    <header class="hc-calc-col flex items-center gap-2 px-3 h-14 shrink-0 border-b border-border/60">
      <button class="hc-ic" aria-label="返回" @click="router.back()">
        <span class="material-symbols-outlined">arrow_back</span>
      </button>
      <div class="flex-1 min-w-0">
        <div class="text-[10px] tracking-[0.14em] uppercase text-muted font-body">消费计算器</div>
        <h1 class="font-headline text-base font-semibold leading-tight">多笔消费快速记账</h1>
      </div>
      <button
        class="h-9 px-3 rounded-full border border-border bg-surface-alt text-[11px] text-muted font-body flex items-center gap-1"
        @click="showHistory = !showHistory"
      >
        <span class="material-symbols-outlined text-base">history</span>
        记录
      </button>
    </header>

    <!-- 主内容 -->
    <div class="hc-calc-col flex-1 min-h-0 overflow-y-auto px-4 pt-4 space-y-4">

      <!-- 实时结果 -->
      <div class="rounded-2xl border border-border bg-surface-alt/50 p-4">
        <div class="flex items-baseline gap-2">
          <span class="text-xs text-muted font-body">合计</span>
          <span class="font-headline text-[42px] leading-none font-bold tabular-nums text-primary">{{ resultText }}</span>
          <span v-if="resultValid && result < 0" class="text-xs text-error font-body">（负值）</span>
        </div>
        <div v-if="!resultValid && expr.trim()" class="mt-1 text-[11px] text-error font-body">表达式不完整或无效</div>
      </div>

      <!-- 表达式输入 -->
      <div>
        <label class="text-xs text-muted font-body block mb-1">输入表达式（支持 + - 连续运算，如 100+58.5-20+35.6）</label>
        <input
          ref="exprInput"
          v-model="expr"
          type="text"
          inputmode="decimal"
          autocomplete="off"
          placeholder="例如 100+58.5-20+35.6"
          class="w-full px-4 py-3 rounded-xl bg-surface border border-border font-headline text-lg tabular-nums outline-none focus:border-primary transition-colors"
          @keydown="onExprKeydown"
        />
        <div class="mt-2 flex gap-2">
          <button class="hc-calc-btn flex-1" :disabled="!resultValid" @click="saveRecord">
            <span class="material-symbols-outlined text-base">add_shopping_cart</span>
            记入账本
          </button>
          <button class="hc-calc-btn hc-calc-btn--ghost" @click="clearExpr">
            <span class="material-symbols-outlined text-base">backspace</span>
            清空
          </button>
        </div>
      </div>

      <!-- 历史记录区域 -->
      <div v-if="showHistory">
        <div class="flex items-center justify-between mb-2">
          <div class="text-xs text-muted font-body">历史记录（{{ records.length }} 笔）</div>
          <button
            v-if="records.length"
            class="text-[11px] text-error font-body hover:underline"
            @click="clearAll"
          >清空全部</button>
        </div>

        <!-- 总消费统计 -->
        <div v-if="total > 0" class="mb-3 px-3 py-2 rounded-xl bg-primary/8 border border-primary/20 flex items-center justify-between">
          <span class="text-xs text-muted font-body">总消费</span>
          <span class="font-headline text-lg font-bold text-primary tabular-nums">¥{{ totalText }}</span>
        </div>

        <!-- 记录列表 -->
        <div v-if="records.length" class="space-y-2">
          <div
            v-for="r in records"
            :key="r.id"
            class="flex items-center gap-2 px-3 py-2.5 rounded-xl bg-surface-alt/60 border border-border/60 group"
          >
            <div class="flex-1 min-w-0">
              <div class="text-[11px] text-muted font-body truncate">{{ r.expr }}</div>
              <div class="text-[10px] text-faint font-body">{{ r.time }}</div>
            </div>
            <div class="font-headline text-sm font-semibold tabular-nums shrink-0 text-on-surface">¥{{ fmt(r.result) }}</div>
            <button
              class="w-7 h-7 rounded-full flex items-center justify-center text-muted hover:text-error transition-colors shrink-0"
              aria-label="删除"
              @click="removeRecord(r.id)"
            >
              <span class="material-symbols-outlined text-base">delete</span>
            </button>
          </div>
        </div>
        <div v-else class="text-center py-8">
          <span class="material-symbols-outlined text-3xl text-faint">receipt_long</span>
          <div class="mt-2 text-xs text-muted font-body">暂无记录，输入表达式后点击「记入账本」</div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { haptic } from '@/utils/nativeFeel'

const router = useRouter()
const expr = ref('')
const showHistory = ref(false)
const records = ref([])
const STORAGE_KEY = 'hc_finance_calc_history'
const exprInput = ref(null)

// 实时解析表达式：只允许数字、小数点、+ - 运算符
const exprClean = computed(() => expr.value.replace(/[^0-9.+\-]/g, ''))
const resultValid = computed(() => {
  const s = exprClean.value
  if (!s) return false
  // 至少包含一个数字
  if (!/[\d.]/.test(s)) return false
  return true
})
const resultText = computed(() => {
  if (!resultValid.value) return '0'
  const v = evalExpr(exprClean.value)
  if (v === null) return '0'
  return fmt(v)
})
const total = computed(() => records.value.reduce((s, r) => s + r.result, 0))
const totalText = computed(() => fmt(total.value))

function evalExpr(s) {
  // 安全解析：只含数字、.、+、-
  // 按 + - 切分为有符号数字序列，逐段解析求和
  const parts = s.split(/(?=[+\-])/).filter(Boolean)
  if (!parts.length) return null
  let sum = 0
  for (const p of parts) {
    const sign = p[0] === '-' ? -1 : 1
    const numStr = p.replace(/^[+\-]/, '')
    const n = Number(numStr)
    if (Number.isNaN(n)) return null
    sum += sign * n
  }
  return Math.round(sum * 100) / 100 // 保留两位小数
}

function fmt(n) {
  if (n === 0) return '0.00'
  const s = n.toFixed(2)
  // 整数去掉 .00 更清爽，但保留两位也行；这里统一两位
  return s.replace(/\.00$/, '')
}

function saveRecord() {
  if (!resultValid.value) return
  haptic('light')
  const result = evalExpr(exprClean.value)
  if (result === null) return
  const now = new Date()
  const time = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')} ${String(now.getHours()).padStart(2, '0')}:${String(now.getMinutes()).padStart(2, '0')}`
  records.value.unshift({
    id: Date.now() + Math.random().toString(36).slice(2, 6),
    expr: exprClean.value,
    result,
    time,
  })
  expr.value = ''
  showHistory.value = true
}

function removeRecord(id) {
  records.value = records.value.filter((r) => r.id !== id)
}

function clearAll() {
  records.value = []
}

function clearExpr() {
  expr.value = ''
  exprInput.value?.focus()
}

function onExprKeydown(e) {
  if (e.key === 'Enter') {
    e.preventDefault()
    saveRecord()
  }
}

onMounted(() => {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (raw) records.value = JSON.parse(raw) || []
  } catch { /* 忽略解析错误 */ }
})

watch(records, (v) => {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(v))
  } catch { /* 隐私模式下忽略 */ }
}, { deep: true })
</script>

<style scoped>
.hc-calc-root {
  position: fixed;
  inset: 0;
  z-index: 80;
  display: flex;
  flex-direction: column;
  background: rgb(var(--c-background));
  color: rgb(var(--c-on-background));
}
.hc-calc-col {
  width: 100%;
  max-width: 30rem;
  margin-left: auto;
  margin-right: auto;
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

.hc-calc-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 42px;
  padding: 0 14px;
  border-radius: 12px;
  background: rgb(var(--c-primary));
  color: rgb(var(--c-on-primary));
  font-size: 13px;
  font-family: var(--font-body);
  font-weight: 500;
  box-shadow: 0 6px 18px rgb(var(--c-primary) / .20);
  transition: opacity .15s, transform .08s;
}
.hc-calc-btn:disabled { opacity: .40; box-shadow: none; }
.hc-calc-btn:not(:disabled):active { transform: scale(.98); }

.hc-calc-btn--ghost {
  background: rgb(var(--c-surface-alt));
  color: rgb(var(--c-muted));
  border: 1px solid rgb(var(--c-border));
  box-shadow: none;
}
</style>
