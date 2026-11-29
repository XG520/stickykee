<template>
  <div
    v-if="modelValue"
    class="fixed inset-0 z-[92] flex items-end sm:items-center justify-center bg-black/50 sm:p-4"
    @click.self="close"
  >
    <div
      v-swipe-close="close"
      class="w-full max-w-sm bg-surface border border-border rounded-t-2xl sm:rounded-2xl p-5 space-y-4"
    >
      <!-- 下拉把手：提示可下滑关闭（与系统底部弹层一致） -->
      <div class="sm:hidden mx-auto -mt-1 h-1 w-10 rounded-full bg-border"></div>
      <div class="flex items-center justify-between">
        <h3 class="font-headline text-lg font-semibold">选择月份</h3>
        <button class="text-muted hover:text-on-surface" aria-label="关闭" @click="close">
          <span class="material-symbols-outlined">close</span>
        </button>
      </div>

      <!-- 年份切换 -->
      <div class="flex items-center justify-center gap-1">
        <button class="mp-ic" aria-label="上一年" @click="shiftYear(-1)">
          <span class="material-symbols-outlined">chevron_left</span>
        </button>
        <span class="font-headline text-xl font-semibold tabular-nums min-w-[88px] text-center">{{ viewYear }}年</span>
        <button class="mp-ic" aria-label="下一年" @click="shiftYear(1)">
          <span class="material-symbols-outlined">chevron_right</span>
        </button>
      </div>

      <!-- 月份网格 -->
      <div class="grid grid-cols-4 gap-1.5">
        <button
          v-for="m in 12"
          :key="m"
          class="h-11 rounded-xl text-sm font-body border transition-colors"
          :class="viewYear === selYear && m === selMonth ? 'bg-primary text-on-primary border-primary' : 'border-border text-on-surface hover:bg-surface-alt'"
          @click="pick(m)"
        >{{ m }}月</button>
      </div>

      <div class="flex justify-center">
        <button class="px-4 py-2 rounded-lg text-sm text-muted font-body hover:text-on-surface" @click="pickCurrent">回到本月</button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { swipeClose as vSwipeClose } from '@/directives/swipeClose'
import { haptic, pushBackGuard } from '@/utils/nativeFeel'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  month: { type: String, default: '' },
})
const emit = defineEmits(['update:modelValue', 'picked'])

// 弹窗内浏览的年份（可与选中月份不同年，便于跨月选择）
const viewYear = ref(new Date().getFullYear())
const selYear = computed(() => Number(String(props.month || '').split('-')[0] || 0))
const selMonth = computed(() => Number(String(props.month || '').split('-')[1] || 0))

// 系统返回手势：弹层打开时优先关闭弹层
let offBack = null

watch(
  () => props.modelValue,
  (v) => {
    offBack?.()
    offBack = null
    if (v) {
      viewYear.value = Number(String(props.month || '').split('-')[0] || new Date().getFullYear())
      offBack = pushBackGuard(close)
    }
  },
)
onBeforeUnmount(() => offBack?.())

function close() {
  emit('update:modelValue', false)
}

function shiftYear(n) {
  viewYear.value += n
}

function pick(m) {
  haptic('light')
  emit('picked', `${viewYear.value}-${String(m).padStart(2, '0')}`)
  close()
}

function pickCurrent() {
  const now = new Date()
  emit('picked', `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`)
  close()
}
</script>

<style scoped>
.mp-ic {
  width: 36px;
  height: 36px;
  border-radius: 9999px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: rgb(var(--c-muted));
}
.mp-ic:hover {
  background: rgb(var(--c-surface-alt));
  color: rgb(var(--c-on-surface));
}
</style>
