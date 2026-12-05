<template>
  <div
    ref="pageEl"
    class="pt-2 pb-3 flex flex-col gap-4 max-w-3xl mx-auto lg:max-w-none"
    :class="{ 'hc-life-fit': fitEnabled }"
  >
    <!-- 标题 -->
    <header class="shrink-0 flex items-end justify-between gap-3">
      <div>
        <h1 class="font-headline text-2xl font-semibold leading-tight">
          <span class="lg:hidden">生活</span>
          <span class="hidden lg:inline">概览</span>
        </h1>
        <p class="mt-0.5 text-[11px] text-muted font-body">
          <span class="lg:hidden">{{ todayLabel }}</span>
          <span class="hidden lg:inline">库存、购物与账本总览</span>
        </p>
      </div>
      <button
        v-if="auth.financeView"
        class="h-9 md:h-10 px-3 md:px-4 rounded-full bg-surface-alt border border-border text-[11px] md:text-xs text-muted font-body flex items-center gap-1 hover:text-on-surface hover:border-primary/40 transition-colors"
        @click="go('/inventory/finance/ledger')"
      >
        <span class="material-symbols-outlined text-base">account_balance_wallet</span>
        账本明细
      </button>
    </header>

    <div v-if="error" class="shrink-0 text-xs text-error font-body">{{ error }}</div>

    <!-- 仪表盘栅格：移动端保持「主卡 → 库存/购物 → 快捷操作」，桌面端重排为 8/4 分栏 -->
    <div class="shrink-0 grid grid-cols-2 gap-3 lg:grid-cols-12 lg:gap-4">
      <!-- 账本主卡：视觉焦点（需管理员授权的记账查看权限） -->
      <button
        v-if="auth.financeView"
        class="col-span-2 order-1 lg:col-span-8 lg:col-start-1 lg:row-start-1 w-full text-left rounded-3xl bg-surface border border-border p-5 lg:p-6 transition-transform active:scale-[.99] hover:border-primary/35"
        @click="go('/inventory/finance/ledger')"
      >
        <div class="flex items-start justify-between gap-3">
          <div class="min-w-0">
            <div class="text-[11px] text-muted font-body">{{ monthText(financeMonth) }}支出</div>
            <div class="mt-1 font-headline text-[32px] lg:text-[40px] leading-none font-semibold tabular-nums truncate">
              {{ money(stats.expense) }}
            </div>
          </div>
          <span class="material-symbols-outlined text-muted text-xl">chevron_right</span>
        </div>

        <div class="mt-3 flex flex-wrap items-center gap-x-3 gap-y-0.5 text-[11px] font-body">
          <span class="text-muted whitespace-nowrap">收入 <span class="text-accent font-medium">{{ money(stats.income) }}</span></span>
          <span class="text-muted whitespace-nowrap">结余 <span :class="balance >= 0 ? 'text-accent' : 'text-error'" class="font-medium">{{ money(balance) }}</span></span>
        </div>

        <!-- 近 7 天折线：账目列表在折线图上方的右侧，背景透明；折线绘制在最上层 -->
        <div class="mt-3 lg:mt-4 relative h-[104px]">
          <svg class="absolute inset-x-0 bottom-0 w-full h-8 z-10 pointer-events-none" viewBox="0 0 100 28" preserveAspectRatio="none" aria-hidden="true">
            <polyline
              :points="sparkPoints"
              fill="none"
              stroke="rgb(var(--c-primary))"
              stroke-width="2"
              stroke-linecap="round"
              stroke-linejoin="round"
              vector-effect="non-scaling-stroke"
            />
          </svg>
          <span class="absolute left-0 top-0 text-[9px] text-faint font-body leading-none z-10 pointer-events-none">近 7 天</span>

          <!-- 最近账目：透明背景竖向循环滚动；悬停/按住暂停 -->
          <div class="absolute top-0 right-0 h-[72px] w-[54%] max-w-[200px]" aria-hidden="true">
            <div v-if="recent.length" class="hc-ticker">
              <div class="hc-ticker__track" :style="{ animationDuration: tickerDuration }">
                <div
                  v-for="(tx, i) in tickerItems"
                  :key="`${tx.id || 'tx'}-${i}`"
                  class="hc-ticker__row"
                  :class="{ 'hc-ticker__row--dup': i >= tickerBase.length }"
                >
                  <div class="min-w-0 flex-1">
                    <div class="hc-ticker__title">
                      <span
                        v-if="txSource(tx)"
                        class="hc-ticker__tag"
                        :class="txSource(tx).cls"
                        :title="txSource(tx).hint"
                      >{{ txSource(tx).label }}</span>
                      <span class="hc-ticker__title-text">{{ hcTitle(tx) }}</span>
                    </div>
                    <div class="hc-ticker__meta">{{ hcSub(tx) }}</div>
                  </div>
                  <span class="hc-ticker__amount">{{ amountText(tx) }}</span>
                </div>
              </div>
            </div>
            <div v-else class="text-[10px] text-faint font-body py-2">{{ loading ? '加载中…' : '还没有账目记录' }}</div>
          </div>
        </div>

        <div v-if="Number(stats.budget_total) > 0" class="mt-3">
          <div class="h-1.5 rounded-full bg-surface-alt overflow-hidden">
            <div
              class="h-full rounded-full"
              :class="Number(stats.budget_left) < 0 ? 'bg-error' : 'bg-primary'"
              :style="{ width: Math.min(100, Math.max(0, Number(stats.budget_pct) || 0)) + '%' }"
            ></div>
          </div>
          <div class="mt-1 text-[10px] font-body" :class="Number(stats.budget_left) < 0 ? 'text-error' : 'text-muted'">
            {{ Number(stats.budget_left) < 0 ? '已超支 ' + money(-stats.budget_left) : '预算剩余 ' + money(stats.budget_left) }}
          </div>
        </div>
      </button>

      <!-- 快捷操作：移动端仍为四宫格，桌面端升为独立卡片 -->
      <div class="col-span-2 order-4 lg:col-span-4 lg:col-start-9 lg:row-start-1 pt-1 lg:pt-0 rounded-2xl lg:rounded-3xl lg:bg-surface lg:border lg:border-border lg:p-4 lg:flex lg:flex-col">
        <div class="hidden lg:flex items-center justify-between mb-3">
          <span class="text-sm font-medium font-body">快捷操作</span>
          <span class="material-symbols-outlined text-muted text-base">bolt</span>
        </div>
        <div class="grid grid-cols-4 lg:grid-cols-2 gap-2 lg:gap-3 lg:flex-1 lg:content-center">
          <button class="hc-quick" @click="go('/inventory/stock?scan=1')">
            <span class="hc-quick__icon"><span class="material-symbols-outlined text-xl">qr_code_scanner</span></span>
            <span class="hc-quick__label">扫码入库</span>
          </button>
          <button v-if="auth.financeOperate" class="hc-quick" @click="go('/inventory/finance/add')">
            <span class="hc-quick__icon hc-quick__icon--primary"><span class="material-symbols-outlined text-xl">add</span></span>
            <span class="hc-quick__label">记一笔</span>
          </button>
          <button class="hc-quick" @click="go('/inventory/stock?stocktake=1')">
            <span class="hc-quick__icon"><span class="material-symbols-outlined text-xl">fact_check</span></span>
            <span class="hc-quick__label">盘点</span>
          </button>
          <button class="hc-quick" @click="go('/inventory/shopping')">
            <span class="hc-quick__icon"><span class="material-symbols-outlined text-xl">add_shopping_cart</span></span>
            <span class="hc-quick__label">加购物项</span>
          </button>
        </div>
      </div>

      <!-- 库存 / 购物 卡 -->
      <button
        class="col-span-1 order-2 lg:col-span-6 lg:col-start-1 lg:row-start-2 text-left rounded-2xl bg-surface border p-4 lg:p-5 transition-transform active:scale-[.98] hover:border-primary/35"
        :class="hasStockAlert ? 'border-error/30' : 'border-border'"
        @click="go('/inventory/stock')"
      >
        <div class="flex items-center justify-between">
          <span class="text-[11px] text-muted font-body">库存</span>
          <span class="material-symbols-outlined text-base text-muted">inventory_2</span>
        </div>
        <div class="mt-2 font-headline text-2xl lg:text-3xl font-semibold tabular-nums leading-none">
          {{ inv.total || 0 }}<span class="text-[11px] text-muted font-body ml-1">件</span>
        </div>
        <div class="mt-2 text-[10px] font-body" :class="hasStockAlert ? 'text-error' : 'text-muted'">
          临期 {{ inv.expiring || 0 }} · 补货 {{ inv.low_stock || 0 }}
        </div>
      </button>

      <button
        class="col-span-1 order-3 lg:col-span-6 lg:col-start-7 lg:row-start-2 text-left rounded-2xl bg-surface border border-border p-4 lg:p-5 transition-transform active:scale-[.98] hover:border-primary/35"
        @click="go('/inventory/shopping')"
      >
        <div class="flex items-center justify-between">
          <span class="text-[11px] text-muted font-body">购物清单</span>
          <span class="material-symbols-outlined text-base text-muted">shopping_cart</span>
        </div>
        <div class="mt-2 font-headline text-2xl lg:text-3xl font-semibold tabular-nums leading-none">
          {{ shopCount }}<span class="text-[11px] text-muted font-body ml-1">项待买</span>
        </div>
        <div class="mt-2 text-[10px] text-muted font-body">
          {{ shopCount ? '缺什么就加什么' : '清单是空的' }}
        </div>
      </button>
    </div>

    <!-- 收支日历：按月展示每日收支 -->
    <section
      v-if="auth.financeView"
      class="grow shrink-0 flex flex-col rounded-2xl bg-surface border border-border p-4 lg:rounded-3xl lg:p-5"
    >
      <div class="shrink-0 flex items-center justify-between gap-3 mb-3">
        <div class="text-sm font-medium font-body">收支日历</div>
        <div class="flex items-center gap-0.5">
          <button class="hc-cal-nav" aria-label="上个月" @click="shiftMonth(-1)">
            <span class="material-symbols-outlined text-base">chevron_left</span>
          </button>
          <span class="min-w-[74px] text-center text-xs font-body text-muted">{{ monthText(financeMonth) }}</span>
          <button class="hc-cal-nav" aria-label="下个月" @click="shiftMonth(1)">
            <span class="material-symbols-outlined text-base">chevron_right</span>
          </button>
        </div>
      </div>
      <div class="shrink-0 grid grid-cols-7 gap-1 text-center text-[10px] font-body text-muted mb-1">
        <span v-for="w in weekLabels" :key="w">{{ w }}</span>
      </div>
      <div class="flex-1 hc-cal-grid grid grid-cols-7 gap-1">
        <div
          v-for="(c, i) in calendarCells"
          :key="i"
          class="h-full min-h-9 rounded-lg flex flex-col items-center justify-center gap-0.5"
          :class="c ? 'bg-surface-alt/50' : ''"
        >
          <template v-if="c">
            <span class="text-[11px] leading-none" :class="c.isToday ? 'text-primary font-semibold' : 'text-on-surface'">{{ c.day }}</span>
            <span v-if="c.expense > 0" class="text-[9px] leading-none text-muted">{{ shortMoney(c.expense) }}</span>
            <span v-else-if="c.income > 0" class="text-[9px] leading-none text-accent">+{{ shortMoney(c.income) }}</span>
          </template>
        </div>
      </div>
    </section>

    <p v-if="loading" class="shrink-0 text-center text-[11px] text-muted font-body py-2">加载中…</p>
  </div>
</template>

<script>
// 模块级：本页非 keep-alive，返回时组件重挂，内部滚动（hc-life-fit 容器，
// body 不滚动，路由层记忆不到）必须存在这里才能跨挂载恢复画幅。
let lifeInnerScroll = 0
</script>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import api from '@/api'
import { auth, store, ui } from '@/store'
import { orientation } from '@/utils/orientation'
import { isApk } from '@/utils/serverConfig'
import { financeMonth, shiftFinanceMonth } from '@/store/finance'
import { money, monthText, pad2, shortMoney } from '@/utils/finance'
import { pageKey, readPageCache, writePageCache } from '@/utils/pageCache'
import { pageItems } from '@/utils/listPayload'
import { txSource } from '@/utils/txSource'

const router = useRouter()

// ---- 生活页视口自适应 ----
// 容器高度 = 可视区实际可用高度（顶部到固定底栏/安全区之间），内容超出时在容器内滚动，
// 避免全局 body 最小高度与底部预留造成的多余空白，也避免内容被底栏遮挡。
const pageEl = ref(null)
const fitEnabled = computed(() => isApk || orientation.compact)
let fitRaf = 0
const fitTimers = new Set()
let fitRO = null
let fitTabEl = null

function applyFitHeight() {
  const el = pageEl.value
  if (!el) return
  if (!fitEnabled.value) {
    el.style.height = ''
    document.body.classList.remove('hc-fit-view')
    document.documentElement.classList.remove('hc-fit-view')
    return
  }
  document.body.classList.add('hc-fit-view')
  document.documentElement.classList.add('hc-fit-view')
  const vv = window.visualViewport
  const viewportH = vv ? vv.height : window.innerHeight
  const top = Math.max(0, el.getBoundingClientRect().top)
  const tab = document.querySelector('[data-hc-tabbar="bottom"]')
  const tabRect = tab ? tab.getBoundingClientRect() : null
  let bottom = viewportH
  if (tabRect && tabRect.height > 0 && !ui.immersive) {
    // 用底栏自身高度反推顶部，避免底栏进场动画（transform）导致测量偏差；
    // 页面底部止于底栏上沿，内容再由容器底部内边距兜底，绝不被底栏覆盖。
    bottom = viewportH - tabRect.height
  } else {
    const safeBottom = parseFloat(getComputedStyle(document.documentElement).getPropertyValue('--sai-bottom')) || 0
    bottom -= safeBottom
  }
  el.style.height = `${Math.max(180, Math.floor(bottom - top))}px`
}

function scheduleFit() {
  if (fitRaf) cancelAnimationFrame(fitRaf)
  fitRaf = requestAnimationFrame(() => {
    fitRaf = 0
    applyFitHeight()
  })
}

// 底栏可能因横竖屏切换在底部横栏 / 右侧竖栏间变化，尺寸变化时重新测量
function bindFitTab() {
  const tab = document.querySelector('[data-hc-tabbar]')
  if (!tab || tab === fitTabEl) return
  if (fitRO) fitRO.disconnect()
  fitTabEl = tab
  if (!fitRO && typeof ResizeObserver !== 'undefined') fitRO = new ResizeObserver(scheduleFit)
  fitRO?.observe(tab)
  scheduleFit()
}

function onFitOrientation() {
  scheduleFit()
  const t = setTimeout(scheduleFit, 220)
  fitTimers.add(t)
}

function setupViewportFit() {
  window.addEventListener('resize', scheduleFit)
  window.addEventListener('orientationchange', onFitOrientation)
  window.visualViewport?.addEventListener('resize', scheduleFit)
  bindFitTab()
  nextTick(() => { applyFitHeight(); bindFitTab() })
  // 原生壳注入安全区 / 字体与布局稳定的补测
  for (const ms of [60, 250, 600, 1200]) {
    const t = setTimeout(() => {
      fitTimers.delete(t)
      scheduleFit()
      bindFitTab()
    }, ms)
    fitTimers.add(t)
  }
}

// 恢复上次离开时的内部滚动位置：容器高度与内容都是异步就绪的
// （fit 高度、hydrate 缓存、load 数据），按节奏重试直到真正滚到位。
function restoreInnerScroll() {
  if (!lifeInnerScroll) return
  let tries = 0
  let timer = 0
  const step = () => {
    fitTimers.delete(timer)
    const el = pageEl.value
    if (!el || !fitEnabled.value) return
    el.scrollTop = lifeInnerScroll
    if (Math.abs(el.scrollTop - lifeInnerScroll) > 2 && tries < 5) {
      tries++
      timer = setTimeout(step, [80, 160, 300, 500, 800][tries])
      fitTimers.add(timer)
    }
  }
  timer = setTimeout(step, 80)
  fitTimers.add(timer)
}

function teardownViewportFit() {
  // 记下内部滚动画幅（本页是 hc-fit-view，body 不滚动，路由层记忆不到）
  if (pageEl.value && fitEnabled.value) lifeInnerScroll = pageEl.value.scrollTop
  window.removeEventListener('resize', scheduleFit)
  window.removeEventListener('orientationchange', onFitOrientation)
  window.visualViewport?.removeEventListener('resize', scheduleFit)
  if (fitRaf) cancelAnimationFrame(fitRaf)
  fitTimers.forEach(clearTimeout)
  fitTimers.clear()
  if (fitRO) { fitRO.disconnect(); fitRO = null }
  fitTabEl = null
  document.body.classList.remove('hc-fit-view')
  document.documentElement.classList.remove('hc-fit-view')
  if (pageEl.value) pageEl.value.style.height = ''
}

watch(fitEnabled, () => nextTick(() => { applyFitHeight(); bindFitTab() }))
// 全屏沉浸时底栏滑出，可用高度需要随之变化
watch(() => ui.immersive, () => nextTick(scheduleFit))

const stats = ref({})
const inv = ref({})
const shopCount = ref(0)
const recent = ref([])
const loading = ref(false)
const error = ref('')
// 已有数据（缓存或首轮返回）时不再整页 loading，避免二次进入闪空。
const painted = ref(false)

const balance = computed(() => Number(stats.value.income || 0) - Number(stats.value.expense || 0))
const hasStockAlert = computed(() => Number(inv.value.expiring || 0) > 0 || Number(inv.value.low_stock || 0) > 0)

// ---- 收支日历 ----
const weekLabels = ['一', '二', '三', '四', '五', '六', '日']
const todayKey = (() => {
  const d = new Date()
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`
})()
const dayStatMap = computed(() => {
  const m = {}
  for (const d of stats.value.by_day || []) m[d.day] = d
  return m
})
const calendarCells = computed(() => {
  const [y, mo] = financeMonth.value.split('-').map(Number)
  if (!y || !mo) return []
  // 周一作为一周起点，与账本内日历保持一致
  const lead = (new Date(y, mo - 1, 1).getDay() + 6) % 7
  const days = new Date(y, mo, 0).getDate()
  const cells = Array.from({ length: lead }, () => null)
  for (let d = 1; d <= days; d += 1) {
    const key = `${financeMonth.value}-${String(d).padStart(2, '0')}`
    const s = dayStatMap.value[key] || {}
    cells.push({
      day: d,
      key,
      expense: Number(s.expense || 0),
      income: Number(s.income || 0),
      isToday: key === todayKey,
    })
  }
  return cells
})
function shiftMonth(n) {
  shiftFinanceMonth(n)
  loadFinanceStats().catch(() => { /* 失败时保留旧数据，页面已有错误提示 */ })
}

const todayLabel = computed(() => {
  const d = new Date()
  return `${d.getMonth() + 1}月${d.getDate()}日 周${'日一二三四五六'[d.getDay()]}`
})

// 主卡折线：本月最后 7 天（无数据时画平线）
const sparkPoints = computed(() => {
  const byDay = {}
  for (const d of stats.value.by_day || []) byDay[d.day] = Number(d.expense || 0)
  const now = new Date()
  const values = []
  for (let i = 6; i >= 0; i -= 1) {
    const d = new Date(now.getTime() - i * 86400000)
    const key = `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`
    values.push(byDay[key] || 0)
  }
  const max = Math.max(1, ...values)
  return values
    .map((v, i) => `${(i / (values.length - 1)) * 100},${26 - (v / max) * 20}`)
    .join(' ')
})

// ---- 最近账目纵向循环滚动 ----
// 取最近 6 条；若不足 6 条则整体重复补齐，保证滚动窗口始终有内容、首尾衔接无空白。
const tickerBase = computed(() => {
  const src = recent.value.slice(0, 6)
  if (!src.length) return []
  const repeat = Math.max(1, Math.ceil(6 / src.length))
  const out = []
  for (let i = 0; i < repeat; i += 1) out.push(...src)
  return out
})
// 渲染两份相同内容，位移 -50% 即完成一次无缝循环
const tickerItems = computed(() => [...tickerBase.value, ...tickerBase.value])
// 每条约 3.6s，条目越多滚动周期越长，视觉速度保持一致
const tickerDuration = computed(() => `${Math.max(16, Math.round(tickerBase.value.length * 3))}s`)

function amountText(tx) {
  const prefix = tx.type === 'expense' ? '-' : tx.type === 'income' ? '+' : ''
  return `${prefix}${money(tx.amount)}`
}

function go(path) {
  router.push(path)
}

// 最近账目 helper（与 FinanceLedgerView 保持一致）
function hcTitle(tx) {
  const c = tx.category_name ? String(tx.category_name).trim() : ''
  return c || String(tx.note || '').trim() || '未分类'
}
function hcSub(tx) {
  const parts = []
  const when = formatWhen(tx.occurred_at)
  if (when) parts.push(when)
  if (tx.type === 'transfer') {
    if (tx.account_name) parts.push(tx.account_name)
    if (tx.to_account_name) parts.push('→ ' + tx.to_account_name)
  } else {
    if (tx.account_name) parts.push(tx.account_name)
  }
  return parts.join(' · ')
}
function formatWhen(iso) {
  if (!iso) return ''
  const d = new Date(iso)
  if (Number.isNaN(d)) return ''
  const now = new Date()
  const sameDay = (a, b) => a.getFullYear() === b.getFullYear() && a.getMonth() === b.getMonth() && a.getDate() === b.getDate()
  const hh = String(d.getHours()).padStart(2, '0')
  const mm = String(d.getMinutes()).padStart(2, '0')
  if (sameDay(d, now)) return `今天 ${hh}:${mm}`
  const yest = new Date(now.getTime() - 86400000)
  if (sameDay(d, yest)) return `昨天 ${hh}:${mm}`
  return `${d.getMonth() + 1}月${d.getDate()}日 ${hh}:${mm}`
}

const cacheKey = computed(() => pageKey('life-home', store.activeID, financeMonth.value))

// 首屏：先用上次的数据填充，请求返回后再覆盖（stale-while-revalidate）。
async function hydrate() {
  if (!store.activeID) return
  const cached = await readPageCache(cacheKey.value)
  if (!cached) return
  stats.value = cached.stats || {}
  inv.value = cached.inv || {}
  shopCount.value = Number(cached.shopCount) || 0
  recent.value = Array.isArray(cached.recent) ? cached.recent : []
  painted.value = true
}

async function loadFinanceStats() {
  if (!auth.financeView) return
  const res = await api.financeStats(financeMonth.value)
  stats.value = res.data || {}
}

async function loadRecent() {
  if (!auth.financeView) return
  const res = await api.financeTransactions({ page: 1, page_size: 5, type: 'all' })
  // /finance/transactions 返回 { items, total } 分页结构，不能直接当数组用
  recent.value = pageItems(res?.data, 5)
}

async function loadInventory() {
  const res = await api.inventoryStats(3)
  inv.value = res.data || {}
}

async function loadShopping() {
  const res = await api.inventoryShopping(false)
  shopCount.value = (res.data || []).length
}

async function load() {
  error.value = ''
  if (!painted.value) loading.value = true
  // 四个接口并行且互不阻塞：任一慢/失败只影响自己那块卡片。
  const jobs = [loadInventory(), loadShopping()]
  if (auth.financeView) jobs.push(loadFinanceStats(), loadRecent())
  const results = await Promise.allSettled(jobs)
  const failed = results.filter((r) => r.status === 'rejected')
  if (failed.length) error.value = failed[0].reason?.message || '加载失败'
  if (failed.length < results.length) {
    painted.value = true
    writePageCache(cacheKey.value, {
      stats: stats.value,
      inv: inv.value,
      shopCount: shopCount.value,
      recent: recent.value,
    })
  }
  loading.value = false
}

onMounted(async () => {
  setupViewportFit()
  restoreInnerScroll()
  await hydrate()
  load()
})

onBeforeUnmount(teardownViewportFit)

</script>

<style scoped>
/* 视口自适应容器：内容不足时由日历卡片撑满，超出时在容器内滚动 */
.hc-life-fit {
  overflow-y: auto;
  overscroll-behavior-y: contain;
  -webkit-overflow-scrolling: touch;
  scrollbar-width: none;
  scroll-padding-bottom: 12px;
}
.hc-life-fit::-webkit-scrollbar { display: none; }
/* 日历行高随剩余空间伸缩，避免底部留白；最小高度保证小屏可读 */
.hc-cal-grid { grid-auto-rows: minmax(2.25rem, 1fr); }
@media (min-width: 1024px) {
  .hc-cal-grid { grid-auto-rows: minmax(2.5rem, 1fr); }
}

/* 最近账目：折线图上方右侧的次要信息，透明背景竖向循环滚动 */
.hc-ticker {
  height: 100%;
  overflow: hidden;
  -webkit-mask-image: linear-gradient(to bottom, transparent 0, #000 8%, #000 92%, transparent 100%);
  mask-image: linear-gradient(to bottom, transparent 0, #000 8%, #000 92%, transparent 100%);
}
.hc-ticker__track {
  animation-name: hc-recent-scroll;
  animation-timing-function: linear;
  animation-iteration-count: infinite;
  will-change: transform;
}
@keyframes hc-recent-scroll {
  from { transform: translate3d(0, 0, 0); }
  to { transform: translate3d(0, -50%, 0); }
}
/* 悬停或按住时暂停，移开/松开后自动恢复 */
.hc-ticker:hover .hc-ticker__track,
.hc-ticker:active .hc-ticker__track {
  animation-play-state: paused;
}
.hc-ticker__row {
  height: 36px;
  display: flex;
  align-items: center;
  gap: 8px;
}
.hc-ticker__title {
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  line-height: 1.25;
  font-family: var(--font-body);
  color: rgb(var(--c-on-surface) / .78);
  min-width: 0;
}
.hc-ticker__title-text {
  min-width: 0;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.hc-ticker__tag {
  flex-shrink: 0;
  height: 14px;
  line-height: 14px;
  padding: 0 4px;
  border-radius: 9999px;
  font-size: 9px;
  font-weight: 500;
  white-space: nowrap;
}
.hc-ticker__meta {
  margin-top: 1px;
  font-size: 10px;
  line-height: 1.25;
  font-family: var(--font-body);
  color: rgb(var(--c-faint));
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.hc-ticker__amount {
  flex-shrink: 0;
  font-family: var(--font-body);
  font-size: 11px;
  color: rgb(var(--c-muted));
  font-variant-numeric: tabular-nums;
}
@media (min-width: 1024px) {
  .hc-ticker__title { font-size: 13px; }
}
/* 尊重系统减少动态效果：改为可手动滚动的静态列表 */
@media (prefers-reduced-motion: reduce) {
  .hc-ticker {
    height: auto;
    max-height: 176px;
    overflow-y: auto;
    -webkit-mask-image: none;
    mask-image: none;
  }
  .hc-ticker__track { animation: none; }
  .hc-ticker__row--dup { display: none; }
}
.hc-quick {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  padding: 4px 0;
}
.hc-quick__icon {
  width: 52px;
  height: 52px;
  border-radius: 9999px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: rgb(var(--c-surface-alt));
  border: 1px solid rgb(var(--c-border));
  color: rgb(var(--c-on-surface));
  transition: transform .12s ease, background-color .15s ease;
}
.hc-quick__icon--primary {
  background: rgb(var(--c-primary));
  border-color: rgb(var(--c-primary));
  color: rgb(var(--c-on-primary));
  box-shadow: 0 8px 20px rgb(var(--c-primary) / .22);
}
.hc-quick:active .hc-quick__icon {
  transform: scale(.94);
}
.hc-cal-nav {
  width: 28px;
  height: 28px;
  border-radius: 9999px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: rgb(var(--c-muted));
  transition: background-color .12s ease, color .12s ease;
}
.hc-cal-nav:hover { background: rgb(var(--c-surface-alt)); color: rgb(var(--c-on-surface)); }
.hc-quick__label {
  font-size: 11px;
  color: rgb(var(--c-muted));
  font-family: var(--font-body);
}
@media (min-width: 1024px) {
  .hc-quick__icon {
    width: 56px;
    height: 56px;
  }
  .hc-quick__label {
    font-size: 12px;
  }
}
</style>
