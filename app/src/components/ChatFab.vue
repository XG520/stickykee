<template>
  <!-- 全屏态悬浮聊天入口：仅 APK 移动端全屏（ui.immersive=true）时显示 -->
  <button
    v-if="isApk && ui.immersive"
    @click="openMessagePanel()"
    aria-label="消息与通知，{{ totalUnread }} 条未读"
    class="fixed right-4 bottom-20 z-[60] w-14 h-14 rounded-full bg-accent text-on-accent
           flex items-center justify-center shadow-lg shadow-accent/30 border-2 border-surface
           transition-transform duration-300 hover:scale-105 active:scale-95"
    style="transform: translateY(0)"
  >
    <span class="material-symbols-outlined text-xl">chat</span>
    <!-- 未读徽标 -->
    <span
      v-if="totalUnread > 0"
      class="absolute -top-1 -right-1 min-w-[20px] h-5 px-1.5 rounded-full bg-error text-white text-[11px] font-bold flex items-center justify-center border-2 border-surface"
    >{{ totalUnread > 99 ? '99+' : totalUnread }}</span>
  </button>
</template>

<script setup>
import { computed } from 'vue'
import { ui, imUnread, entityList, openMessagePanel } from '@/store'
import { isApk } from '@/utils/serverConfig'

const notifyUnread = computed(() =>
  entityList.value.filter((e) => e && e.domain === 'persistent_notification').length
)
const totalUnread = computed(() => imUnread.value + notifyUnread.value)
</script>
