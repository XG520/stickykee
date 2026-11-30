// 长列表增量渲染：先上屏首屏一屏，滚到底（或点「更多」）再追加。
// source 为列表 ref/computed；数据源整体替换后需调用 reset() 重新从首屏开始。
// 返回的 sentinel 用于绑定滚动哨兵元素，进入视口即自动追加一屏。

import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { growLimit, hasRemaining, initialLimit, visibleSlice } from '@/utils/incremental'

export function useChunkedRender(source, { chunk = 30, initial = 30 } = {}) {
  const limit = ref(initial)
  const total = computed(() => (Array.isArray(source.value) ? source.value.length : 0))
  const visible = computed(() => visibleSlice(source.value, limit.value))
  const hasMore = computed(() => hasRemaining(limit.value, total.value))

  function more() {
    limit.value = growLimit(limit.value, total.value, chunk)
  }

  function reset() {
    limit.value = initialLimit(total.value, initial)
  }

  // 首屏数据晚到时（先空后有），补一次初始窗口，避免 limit 停在 initial 之外。
  watch(total, (n, old) => {
    if (old === 0 && limit.value === initial) limit.value = initialLimit(n, initial)
  })

  // 滚到底自动追加：observer 挂到哨兵元素上，离开视口不影响。
  let observer = null
  const sentinel = ref(null)
  function disconnect() {
    if (observer) {
      observer.disconnect()
      observer = null
    }
  }
  watch(sentinel, (el) => {
    disconnect()
    if (!el || typeof IntersectionObserver === 'undefined') return
    observer = new IntersectionObserver((entries) => {
      if (entries.some((e) => e.isIntersecting) && hasMore.value) more()
    }, { rootMargin: '160px' })
    observer.observe(el)
  })
  onBeforeUnmount(disconnect)

  return { limit, total, visible, hasMore, more, reset, sentinel }
}
