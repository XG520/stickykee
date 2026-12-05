<template>
  <!-- 桌面端（≥1024）由「生活」工作台左侧二级导航承担；平板与手机保留底部 5 位栏。
       APK 横屏时改为右侧竖栏，与全局底栏保持一致。 -->

  <nav
    class="z-[60] bg-surface/95 backdrop-blur-md border-border"
    :class="rail
      ? 'fixed top-0 right-0 bottom-0 left-auto w-16 border-l flex flex-col'
      : 'lg:hidden fixed bottom-0 left-0 right-0 border-t'"
    :style="rail
      ? { paddingTop: 'var(--sai-top)', paddingRight: 'var(--sai-right)', paddingBottom: 'var(--sai-bottom)' }
      : { paddingBottom: 'var(--sai-bottom)' }"
  >
    <div :class="rail ? 'flex-1 min-h-0 overflow-y-auto flex flex-col items-center gap-0.5 py-1' : 'max-w-lg mx-auto grid grid-cols-5 items-end h-16'">
      <router-link
        v-for="t in leftTabs"
        :key="t.to"
        :to="t.to"
        data-ripple
        class="flex flex-col items-center justify-end gap-0.5"
        :class="[rail ? 'w-full py-1.5' : 'pb-1.5', isActive(t) ? 'text-primary' : 'text-muted']"
        @click="haptic('light')"
      >
        <span
          class="material-symbols-outlined text-2xl leading-none"
          :style="fillStyle(t)"
        >{{ t.icon }}</span>
        <span class="text-[10px] font-body" :class="isActive(t) ? 'font-medium' : ''">{{ t.label }}</span>
      </router-link>

      <div :class="rail ? 'w-full flex flex-col items-center py-1.5' : 'relative flex flex-col items-center justify-end h-full pb-1.5'">
        <router-link
          v-if="canOperate"
          to="/inventory/finance/add"
          aria-label="记一笔"
          data-ripple
          :class="rail
            ? 'w-11 h-11 rounded-full bg-primary text-on-primary flex items-center justify-center shadow-lg active:scale-95 transition-transform'
            : 'absolute -top-6 w-14 h-14 rounded-full bg-primary text-on-primary flex items-center justify-center shadow-lg active:scale-95 transition-transform'"
          style="box-shadow: 0 10px 26px rgb(var(--c-primary) / .35)"
          @click="haptic('medium')"
        >
          <span class="material-symbols-outlined text-2xl">add</span>
        </router-link>
        <span class="text-[10px] font-body text-muted">记账</span>
      </div>

      <router-link
        v-for="t in rightTabs"
        :key="t.to"
        :to="t.to"
        data-ripple
        class="flex flex-col items-center justify-end gap-0.5"
        :class="[rail ? 'w-full py-1.5' : 'pb-1.5', isActive(t) ? 'text-primary' : 'text-muted']"
        @click="haptic('light')"
      >
        <span
          class="material-symbols-outlined text-2xl leading-none"
          :style="fillStyle(t)"
        >{{ t.icon }}</span>
        <span class="text-[10px] font-body" :class="isActive(t) ? 'font-medium' : ''">{{ t.label }}</span>
      </router-link>

      <!-- 横屏竖栏模式的退出项（竖排不显拥挤）；竖屏底部横栏不加退出位，
           退出走左上角返回按钮或系统返回手势。 -->
      <router-link
        v-if="rail"
        to="/inventory"
        data-ripple
        class="flex flex-col items-center justify-end gap-0.5 text-muted w-full py-1.5"
        @click="haptic('light')"
      >
        <span class="material-symbols-outlined text-2xl leading-none">cottage</span>
        <span class="text-[10px] font-body">生活</span>
      </router-link>
    </div>
  </nav>
</template>

<script setup>
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { auth } from '@/store'
import { haptic } from '@/utils/nativeFeel'
import { isApk } from '@/utils/serverConfig'
import { orientation } from '@/utils/orientation'

const route = useRoute()
// APK 横屏且未进入桌面断点（lg 以上由生活工作台左侧导航承担）：底栏改右侧竖栏
const rail = computed(() => isApk && orientation.landscape && orientation.compact)
// 只有获得「操作」权限才显示记一笔入口（查看权限不可写）
const canOperate = computed(() => auth.financeOperate)

const leftTabs = [
  { to: '/inventory/finance/ledger', label: '明细', icon: 'receipt_long', name: 'finance-ledger' },
  { to: '/inventory/finance/charts', label: '图表', icon: 'donut_small', name: 'finance-charts' },
]
const rightTabs = [
  { to: '/inventory/finance/plan', label: '计划', icon: 'savings', name: 'finance-plan' },
  { to: '/inventory/finance/me', label: '我的', icon: 'person', name: 'finance-me' },
]

function isActive(t) {
  return route.name === t.name
}

function fillStyle(t) {
  return isActive(t) ? { fontVariationSettings: "'FILL' 1" } : {}
}
</script>
