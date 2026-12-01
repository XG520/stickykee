<template>
  <!-- 全幅地图：无卡片边框，负边距抵消 main 的内边距，铺满头部与底部 Tab 之间的整个区域。
       高度由脚本按「视口 - 容器顶边 - 底栏实际高度」实测，避免不同终端（有/无顶栏、
       有无安全区、沉浸模式下底栏收起）沿用固定 calc 时底部留白或溢出。 -->
  <div
    ref="pageEl"
    class="-mx-6 -mt-3 md:-mt-5 -mb-10 flex flex-col h-[calc(100dvh-126px)] md:h-[calc(100dvh-140px)]"
    :style="pageStyle"
  >
    <h1 class="sr-only">地图定位</h1>
    <HomeMap height="flex" flat />
  </div>
</template>

<script setup>
import { nextTick, onActivated, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ui } from '@/store'
import HomeMap from '@/components/map/HomeMap.vue'
import { orientation } from '@/utils/orientation'

// 命名供 <keep-alive include> 缓存：切走再切回地图不重新加载
defineOptions({ name: 'MapView' })

const pageEl = ref(null)
const pageStyle = ref({})

let raf = 0
let lastHeight = 0

function measure() {
  const el = pageEl.value
  if (!el) return
  const rect = el.getBoundingClientRect()
  const tab = document.querySelector('[data-hc-tabbar]')
  let height = 0
  if (tab && tab.offsetHeight > 0) {
    if (tab.dataset.hcTabbar === 'rail') {
      // APK 横屏：底栏是右侧竖栏，不占底部高度，地图直接贴到可视视口底部
      const vh = window.visualViewport?.height || window.innerHeight
      height = Math.round(vh - rect.top - 14)
    } else {
      // 用「地图顶边 → 标签栏顶边」的实际屏幕距离，而不是 innerHeight 相减：
      // 部分 Android WebView 的 innerHeight 与实际可视高度不一致，会多减出一截留白。
      height = Math.round(tab.getBoundingClientRect().top - rect.top)
    }
  } else {
    // 无底栏（桌面端 / 沉浸收起）：贴到可视视口底部，留 14px 呼吸位
    const vh = window.visualViewport?.height || window.innerHeight
    height = Math.round(vh - rect.top - 14)
  }
  height = Math.max(280, height)
  if (height === lastHeight) return
  lastHeight = height
  pageStyle.value = { height: height + 'px' }
  // 容器尺寸变了：高德不会自动跟随容器高度，通知地图重算（监听在 HomeMap 内）
  nextTick(() => window.dispatchEvent(new Event('resize')))
}

function schedule() {
  cancelAnimationFrame(raf)
  raf = requestAnimationFrame(measure)
}

// 底栏收起/展开有 300ms 过渡：过渡结束后再贴合一次，避免量到中间态
let settleTimer = 0
function settle() {
  schedule()
  clearTimeout(settleTimer)
  settleTimer = setTimeout(measure, 360)
}

// 沉浸模式、仪表盘编辑态、横竖屏切换都会改变可用高度
watch([() => ui.immersive, () => ui.dashEditing, () => orientation.landscape], settle)

onMounted(() => {
  measure()
  window.addEventListener('resize', schedule)
  window.addEventListener('orientationchange', schedule)
})
// keep-alive 切回：底栏显隐/安全区可能变化，重新贴合
onActivated(schedule)
onBeforeUnmount(() => {
  cancelAnimationFrame(raf)
  clearTimeout(settleTimer)
  window.removeEventListener('resize', schedule)
  window.removeEventListener('orientationchange', schedule)
})
</script>
