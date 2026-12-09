<template>
  <!-- 竖屏：底部横向标签栏；APK 横屏：改为屏幕右侧竖向栏，避免 md 断点把底栏隐藏 -->
  <nav
    :data-hc-tabbar="rail ? 'rail' : 'bottom'"
    class="fixed z-50 bg-surface/95 backdrop-blur-md border-border transition-transform duration-300"
    :class="[
      rail
        ? 'top-0 right-0 bottom-0 left-auto w-16 border-l flex flex-col'
        : 'md:hidden bottom-0 left-0 right-0 border-t',
      (ui.immersive || spaceAnimating) ? (rail ? 'translate-x-full' : 'translate-y-full') : '',
    ]"
    :style="rail
      ? { paddingTop: 'var(--sai-top)', paddingRight: 'var(--sai-right)', paddingBottom: 'var(--sai-bottom)' }
      : { paddingBottom: 'var(--sai-bottom)' }"
  >
    <div :class="rail ? 'flex-1 min-h-0 overflow-y-auto' : 'max-w-lg mx-auto overflow-x-auto'" style="scrollbar-width: none">
      <div :class="rail ? 'flex flex-col items-center gap-0.5 py-1' : 'flex items-center justify-around h-16 min-w-full'">
        <button
          v-for="item in items"
          :key="item.key"
          @click="handleClick(item, $event)"
          :class="[
            'relative flex flex-col items-center gap-0.5 shrink-0 bg-transparent border-0 cursor-pointer',
            rail ? 'w-full py-1' : 'px-3 py-1.5',
            isActive(item) ? 'text-primary' : 'text-muted hover:text-on-surface transition-colors'
          ]"
        >
          <span
            class="material-symbols-outlined inline-flex items-center justify-center w-6 h-6 text-2xl leading-none"
            :style="fillStyle(item)"
          >{{ item.icon }}</span>
          <span class="font-body" :class="[rail ? 'text-[10px] leading-none' : 'text-xs', isActive(item) ? 'font-medium' : '']">{{ item.label }}</span>
          <!-- 徽标：APK 消息页签显示未读数 -->
          <span
            v-if="item.showBadge && item.badge > 0"
            class="absolute top-0 right-1 min-w-[16px] h-4 px-1 rounded-full bg-error text-white text-[10px] font-semibold flex items-center justify-center"
          >{{ item.badge > 99 ? '99+' : item.badge }}</span>
        </button>
      </div>
    </div>
  </nav>
</template>

<script setup>
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ui, imUnread, entityList, openIm } from '@/store'
import { haptic } from '@/utils/nativeFeel'
import { isTap } from '@/utils/tap'
import { isApk } from '@/utils/serverConfig'
import { orientation } from '@/utils/orientation'

const route = useRoute()
const router = useRouter()

// APK 横屏：底栏改为右侧竖栏（md:hidden 会在横屏宽度下隐藏底栏，必须切换布局）
const rail = computed(() => isApk && orientation.landscape)

// 空间动画进行中（地图→户型图俯冲）：锁定底栏防重入
const spaceAnimating = ref(false)

// 通知未读数（persistent_notification 实体数量，APK 合并消息面板用）
const notifyUnread = computed(() =>
  entityList.value.filter((e) => e && e.domain === 'persistent_notification').length
)
const totalUnread = computed(() => imUnread.value + notifyUnread.value)

// ===== 底栏 items：APK 用新设计（空间+消息），Web 保持原样 =====
const items = computed(() => {
  if (isApk) {
    // APK 6 项：首页/空间/设备·场景/消息/生活/设置
    // 「设备」与「场景」已合并为「设备·场景」（图标 = 设备 + 星光）；
    // 旧「场景」入口重定向到 /devices?anchor=scenes，落到合并页的「自动化」分段。
    return [
      { key: 'home',    to: '/',         icon: 'home',         label: '首页' },
      { key: 'space',   to: '/map',      icon: 'apartment',    label: '空间' },
      { key: 'devices', to: '/devices',  icon: 'devices',      label: '设备·场景' },
      { key: 'message', to: null,        icon: 'chat',         label: '消息',
        showBadge: true, badge: totalUnread.value, isMessage: true },
      { key: 'life',    to: '/inventory',icon: 'cottage',      label: '生活' },
      { key: 'settings',to: '/settings', icon: 'settings',     label: '设置' },
    ]
  } else {
    // Web 移动端保持原样 7 项：首页/地图/户型图/设备/生活/场景/设置
    return [
      { key: 'home',    to: '/',         icon: 'home',         label: '首页' },
      { key: 'map',     to: '/map',      icon: 'map',          label: '地图' },
      { key: 'floorplan',to: '/floorplan',icon: 'apartment',   label: '户型图' },
      { key: 'devices', to: '/devices',  icon: 'devices',      label: '设备' },
      { key: 'life',    to: '/inventory',icon: 'cottage',      label: '生活' },
      { key: 'scenes',  to: '/scenes',   icon: 'magic_button', label: '场景' },
      { key: 'settings',to: '/settings', icon: 'settings',     label: '设置' },
    ]
  }
})

function isActive(item) {
  if (item.isMessage) return false
  if (item.key === 'home')    return route.path === '/'
  if (item.key === 'space')   return route.path === '/map' || route.path === '/floorplan'
  if (item.key === 'life')    return route.path === '/inventory' || route.path.startsWith('/inventory/')
  return item.to === route.path
}

function fillStyle(item) {
  return isActive(item) ? { fontVariationSettings: "'FILL' 1" } : {}
}

function handleClick(item, e) {
  // 滑过页签补发的 click 不算点击（只有轻触才切页）
  if (!isTap(e)) return
  haptic('light')
  if (isApk && item.isMessage) {
    openIm()
    return
  }
  if (item.to) router.push(item.to)
}
</script>
