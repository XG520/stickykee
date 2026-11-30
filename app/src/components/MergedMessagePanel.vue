<template>
  <Teleport to="body">
    <!-- 遮罩层 -->
    <Transition name="mp-fade">
      <div v-if="open" class="fixed inset-0 z-[75] bg-black/32 backdrop-blur-[2px]"
           @click="close" @touchmove.prevent></div>
    </Transition>
    <!-- 底部抽屉面板 -->
    <Transition name="mp-slide">
      <div
        v-if="open"
        class="fixed left-0 right-0 bottom-0 z-[80] rounded-t-3xl border-t border-border bg-surface shadow-2xl flex flex-col"
        style="height: 78dvh; max-height: 620px; padding-bottom: var(--sai-bottom)"
        @click.stop
      >
        <!-- 拖拽手柄：模拟原生 sheet -->
        <div class="flex justify-center pt-2 pb-1.5">
          <div class="w-10 h-1.5 rounded-full bg-border"></div>
        </div>

        <!-- 头部标题 + 分段切换 -->
        <div class="flex items-center gap-3 px-4 pb-3 border-b border-border shrink-0">
          <h3 class="font-headline text-on-surface font-semibold text-base flex-1">消息与通知</h3>
          <button @click="markAllRead" class="text-xs text-primary font-medium shrink-0">全部已读</button>
          <button @click="close" title="关闭" class="w-9 h-9 rounded-full hover:bg-surface-hover flex items-center justify-center text-muted shrink-0 transition-colors">
            <span class="material-symbols-outlined text-lg">close</span>
          </button>
        </div>

        <!-- 分段：会话 / 通知 -->
        <div class="flex gap-1.5 mx-4 mt-3 p-1 rounded-xl bg-surface-alt shrink-0">
          <button
            @click="tab = 'chat'"
            class="flex-1 h-8 rounded-lg text-xs flex items-center justify-center gap-1.5 transition-colors"
            :class="tab === 'chat' ? 'bg-surface text-on-surface shadow-sm font-semibold' : 'text-muted hover:text-on-surface'"
          >
            <span class="material-symbols-outlined text-sm">chat</span>
            会话
            <span v-if="imUnread > 0" class="min-w-[16px] h-4 px-1 rounded-full bg-error text-white text-[10px] font-semibold flex items-center justify-center">{{ imUnread > 99 ? '99+' : imUnread }}</span>
          </button>
          <button
            @click="tab = 'notice'"
            class="flex-1 h-8 rounded-lg text-xs flex items-center justify-center gap-1.5 transition-colors"
            :class="tab === 'notice' ? 'bg-surface text-on-surface shadow-sm font-semibold' : 'text-muted hover:text-on-surface'"
          >
            <span class="material-symbols-outlined text-sm">notifications</span>
            通知
            <span v-if="notifyCount > 0" class="min-w-[16px] h-4 px-1 rounded-full bg-error text-white text-[10px] font-semibold flex items-center justify-center">{{ notifyCount > 99 ? '99+' : notifyCount }}</span>
          </button>
        </div>

        <!-- 面板主体内容 -->
        <div class="flex-1 overflow-hidden mt-3">
          <!-- 会话列表 -->
          <div v-if="tab === 'chat'" class="h-full overflow-y-auto">
            <div v-if="convList.length" class="divide-y divide-border/50">
              <button
                v-for="c in convList" :key="c.user"
                @click="openChat(c.user)"
                class="w-full flex items-center gap-3 px-4 py-3 hover:bg-surface-hover/60 transition-colors text-left"
              >
                <span class="material-symbols-outlined text-2xl shrink-0"
                  :class="c.user === ASSISTANT ? 'text-primary' : 'text-accent'">{{ c.user === ASSISTANT ? 'smart_toy' : 'account_circle' }}</span>
                <div class="flex-1 min-w-0">
                  <div class="flex items-center gap-2">
                    <p class="text-sm font-medium text-on-surface truncate">{{ displayName(c.user) }}</p>
                    <span v-if="c.pending > 0" class="px-1.5 py-0.5 rounded-full bg-error/15 text-error text-[10px] font-semibold shrink-0">共享{{ c.pending > 9 ? '9+' : c.pending }}</span>
                  </div>
                  <p class="mt-0.5 text-xs text-muted truncate">{{ lastPreview(c) }}</p>
                </div>
                <div class="flex flex-col items-end gap-0.5 shrink-0">
                  <span v-if="c.unread > 0" class="w-5 h-5 rounded-full bg-error text-white text-[10px] font-bold flex items-center justify-center">{{ c.unread > 9 ? '9+' : c.unread }}</span>
                  <span v-else class="text-[10px] text-muted font-body">{{ fmtTime(c.last?.created_at) }}</span>
                </div>
              </button>
            </div>
            <p v-else class="px-4 py-8 text-center text-xs text-muted font-body">暂无会话</p>
          </div>

          <!-- 通知列表 -->
          <div v-else class="h-full overflow-y-auto">
            <div v-if="notes.length" class="divide-y divide-border/50">
              <div v-for="n in notes" :key="n.entity_id"
                class="flex items-start gap-3 px-4 py-3">
                <div class="w-9 h-9 rounded-lg bg-primary/15 flex items-center justify-center shrink-0">
                  <span class="material-symbols-outlined text-primary text-lg">campaign</span>
                </div>
                <div class="flex-1 min-w-0">
                  <p class="text-sm font-medium text-on-surface truncate">{{ titleOf(n) }}</p>
                  <p class="mt-0.5 text-xs text-muted leading-relaxed break-words">{{ messageOf(n) }}</p>
                  <p v-if="timeOf(n)" class="mt-1 text-[10px] text-muted font-body">{{ timeOf(n) }}</p>
                </div>
                <button @click="dismissNotice(n)" title="清除"
                  class="w-8 h-8 rounded-full hover:bg-error/10 hover:text-error text-muted flex items-center justify-center transition-colors shrink-0">
                  <span class="material-symbols-outlined text-base">delete</span>
                </button>
              </div>
            </div>
            <div v-else class="flex flex-col items-center py-10 px-6 text-center">
              <span class="material-symbols-outlined text-4xl text-muted opacity-40 mb-2">notifications_off</span>
              <p class="text-sm text-on-surface font-body">暂无系统通知</p>
              <p class="mt-1 text-xs text-muted font-body">Home Assistant 的原生通知会实时同步到这里</p>
            </div>
          </div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<script setup>
import { ref, computed, watch } from 'vue'
import api from '@/api'
import { mergedPanelOpen, mergedPanelTab, closeMessagePanel, entityList, imConversations, imUnread, store, requestEntityRefresh, bumpIm } from '@/store'
import { useDismissable } from '@/composables/useDismissable'

const open = computed(() => mergedPanelOpen.value)
const tab = computed({
  get: () => mergedPanelTab.value,
  set: (v) => { mergedPanelTab.value = v }
})
const emit = defineEmits(['openChat'])
const close = () => closeMessagePanel()
useDismissable(open, close)

// ========== 会话列表（聊天 Tab） ==========
const ASSISTANT = 'ha-assistant'
const convList = computed(() => {
  const list = Array.isArray(imConversations.value) ? imConversations.value : []
  const ex = list.find((c) => c.user === ASSISTANT)
  const rest = list.filter((c) => c.user !== ASSISTANT)
  const head = ex || { user: ASSISTANT, unread: 0, pending: 0, last: { type: 'text', content: '向助手提问：天气、设备、闲聊…' } }
  return [head, ...rest]
})

function displayName(u) { return u === ASSISTANT ? '智家助手' : u }
function lastPreview(c) {
  const l = c.last
  if (!l) return ''
  if (l.type === 'text') return l.content || ''
  if (l.type === 'image') return '[图片]'
  if (l.type === 'share') return '[仪表盘共享]'
  if (l.type === 'device') return '[设备控制]'
  return l.content || '[新消息]'
}
function fmtTime(ts) {
  if (!ts) return ''
  const d = new Date(ts)
  const now = new Date()
  if (d.toDateString() === now.toDateString()) return d.toTimeString().slice(0, 5)
  return String(ts).slice(5, 10)
}

// ========== 通知列表（通知 Tab） ==========
const notifyCount = computed(() => notes.value.length)
const notes = computed(() =>
  entityList.value.filter((e) => e && e.domain === 'persistent_notification')
)
function titleOf(n) { return String(n.attributes?.title || n.friendly_name || String(n.entity_id).split('.')[1] || '通知') }
function messageOf(n) { return String(n.attributes?.message ?? n.state ?? '') }
function timeOf(n) {
  const t = n.last_updated || n.last_changed || ''
  return t ? String(t).slice(5, 16).replace('T', ' ') : ''
}
function nid(n) { return String(n.attributes?.notification_id || String(n.entity_id).split('.')[1] || '') }

async function dismissNotice(n) {
  try {
    await api.callService(store.activeID, {
      domain: 'persistent_notification',
      service: 'dismiss',
      service_data: { notification_id: nid(n) },
    })
    requestEntityRefresh(300)
  } catch { /* 静默失败 */ }
}

// ========== 全部已读 ==========
function markAllRead() {
  // 清除 HA 通知
  notes.value.forEach(n => dismissNotice(n))
  // 刷新 IM 会话（打开时 bumpIm 已执行，会话列表自身带已读处理）
  bumpIm()
}

// ========== 打开具体会话（桥接到现有 MessageCenter） ==========
function openChat(user) {
  // 复用已有的 MessageCenter：通过 toggleIm 打开，再激活指定用户
  // 先用事件通知父层 App.vue 做桥接
  emit('openChat', user)
}
</script>

<style>
.mp-fade-enter-active, .mp-fade-leave-active { transition: opacity .2s ease; }
.mp-fade-enter-from, .mp-fade-leave-to { opacity: 0; }

.mp-slide-enter-active, .mp-slide-leave-active {
  transition: transform .32s cubic-bezier(.22,.61,.36,1);
}
.mp-slide-enter-from, .mp-slide-leave-to {
  transform: translateY(100%);
}
</style>
