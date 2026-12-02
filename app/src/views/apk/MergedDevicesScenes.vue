<template>
  <!-- APK 端「设备·场景」合并页：页内「设备 / 自动化」两段切换。
       设备 tab = 场景置顶一键执行 + 房间分组设备主从详情；自动化 tab = 规则 + 日志。
       Web / 桌面端不使用本组件（仍走 DevicesView / ScenesView 各自页面）。 -->
  <div>
    <h1 class="sr-only">设备与场景</h1>

    <!-- 页内分段控件：sticky 贴顶 + 滑动指示器 -->
    <div class="seg-sticky sticky top-0 z-20 -mx-4 px-4 pt-1 pb-2 mt-0 bg-background/90 backdrop-blur-md border-b border-border">
      <div class="relative flex gap-1 p-1 rounded-xl bg-surface-alt/60">
        <span class="seg-thumb" :class="{ auto: panel === 'auto' }"></span>
        <button
          v-for="t in segTabs"
          :key="t.key"
          class="relative z-10 flex-1 h-8 rounded-lg flex items-center justify-center gap-1.5 text-xs font-semibold transition-colors"
          :class="panel === t.key ? 'text-primary' : 'text-muted hover:text-on-surface'"
          @click="panel = t.key"
        >
          <span class="material-symbols-outlined text-base">{{ t.icon }}</span>{{ t.label }}
        </button>
      </div>
    </div>

    <!-- ===================== 设备 tab ===================== -->
    <div v-show="panel === 'device'" class="pt-3">
      <!-- 搜索 + 计数（只作用于设备区） -->
      <div v-if="backendOnline && loadedOnce" class="flex items-center gap-2 w-full mb-2">
        <div class="relative flex-1">
          <span class="material-symbols-outlined absolute left-3 top-1/2 -translate-y-1/2 text-muted text-lg pointer-events-none">search</span>
          <input
            v-model="keyword"
            type="text"
            placeholder="搜索设备 / 实体 / 厂商 / 房间…"
            class="w-full pl-9 pr-9 py-2 rounded-xl bg-surface-alt border border-border text-sm font-body text-on-background placeholder:text-faint outline-none focus:border-primary transition-colors"
          />
          <button v-if="keyword" class="absolute right-2 top-1/2 -translate-y-1/2 w-8 h-8 -mr-1 flex items-center justify-center rounded-full text-muted hover:text-on-surface hover:bg-surface-hover transition-colors" @click="keyword = ''" aria-label="清除搜索">
            <span class="material-symbols-outlined text-base">close</span>
          </button>
        </div>
        <span class="shrink-0 font-body text-xs text-muted whitespace-nowrap">共 {{ devices.length }} 台 · {{ onDeviceCount }} 在线</span>
      </div>

      <!-- 类型筛选 chips（纯文本，与真实设备页一致） -->
      <div v-if="backendOnline && loadedOnce" class="flex items-center gap-2 overflow-x-auto pb-1" style="scrollbar-width:none">
        <button
          v-for="tab in tabs"
          :key="tab.key"
          class="whitespace-nowrap px-4 py-1.5 rounded-full text-sm font-medium transition-colors duration-200"
          :class="filter === tab.key
            ? 'border border-primary bg-primary/10 text-primary'
            : 'border border-border text-muted hover:text-on-surface hover:border-faint'"
          @click="setFilter(tab.key)"
        >{{ tab.label }}</button>
      </div>

      <!-- 预设场景（置顶一键执行） -->
      <section class="mt-3">
        <div class="flex items-center justify-between mb-3">
          <div class="flex items-center gap-2">
            <h2 class="font-headline text-base font-bold text-on-background">预设场景</h2>
            <span class="font-body text-xs text-muted bg-surface-alt border border-border px-2 py-0.5 rounded-full">{{ scenes.length }} 个</span>
          </div>
          <button class="text-xs text-muted font-body hover:text-primary transition-colors flex items-center gap-1" @click="haOpen()">
            在 HA 中管理
            <span class="material-symbols-outlined text-base">open_in_new</span>
          </button>
        </div>
        <div v-if="scenes.length" class="grid grid-cols-2 gap-2.5">
          <div
            v-for="s in scenes"
            :key="s._entity || s.name"
            class="relative overflow-hidden rounded-2xl p-3 bg-surface border cursor-pointer transition-all duration-200"
            :class="[ s.on ? s.tagStyle : 'border-border hover:border-faint', s.running ? 'opacity-90' : 'active:scale-[0.98]' ]"
            @click="runScene(s)"
          >
            <div v-if="s.on" class="absolute -top-5 -right-5 w-20 h-20 rounded-full" :class="s.corner"></div>
            <div class="flex items-start justify-between mb-2.5 relative">
              <div class="w-10 h-10 rounded-xl flex items-center justify-center border" :class="s.on ? s.iconBox : 'bg-faint/15 border-border'">
                <span class="material-symbols-outlined text-xl" :class="[ s.on ? s.text : 'text-muted', s.running ? 'animate-spin' : '' ]">{{ s.running ? 'progress_activity' : s.icon }}</span>
              </div>
              <span class="text-[10px] px-2 py-0.5 rounded-full font-body"
                :class="s.disabled ? 'bg-surface-alt border border-border text-faint' : (s.on ? s.tagStyle : 'bg-surface-alt border border-border text-muted')">
                {{ s.disabled ? '不可用' : (s.on ? '运行中' : '点击执行') }}
              </span>
            </div>
            <h3 class="font-headline font-semibold text-[13.5px] text-on-background mb-0.5">{{ s.name }}</h3>
            <p class="text-[11px] text-muted font-body leading-relaxed line-clamp-2">{{ s.desc }}</p>
            <span class="inline-flex items-center gap-1 mt-2 text-[10px] text-faint font-body">
              <span class="material-symbols-outlined text-[13px]">touch_app</span>点击执行
            </span>
          </div>
        </div>
        <EmptyState v-else compact icon="magic_button" title="暂无场景" desc="从 Home Assistant 同步的预设场景将显示在此处" />
      </section>

      <!-- 设备（房间分组） -->
      <section class="mt-4">
        <div class="flex items-center gap-2 mb-3">
          <h2 class="font-headline text-base font-bold text-on-background">设备</h2>
          <span class="font-body text-xs text-muted bg-surface-alt border border-border px-2 py-0.5 rounded-full">{{ devices.length }} 台</span>
        </div>

        <div v-if="backendOnline && !loadedOnce" class="space-y-3">
          <div v-for="i in 4" :key="i" class="flex items-center gap-3 rounded-xl border border-border bg-surface-alt/40 p-3">
            <div class="w-10 h-10 rounded-lg bg-surface-alt animate-pulse"></div>
            <div class="flex-1 space-y-1.5">
              <div class="h-3.5 rounded bg-surface-alt animate-pulse" :style="{ width: 40 + (i * 7) % 30 + '%' }"></div>
              <div class="h-3 rounded bg-surface-alt/70 animate-pulse w-1/2"></div>
            </div>
          </div>
        </div>
        <EmptyState v-else-if="!backendOnline" icon="cloud_off" title="后端不可达" desc="无法加载设备数据。请先启动 Go 后端并在「设置」中配置 Home Assistant 实例。" tone="error" />
        <EmptyState v-else-if="loadedOnce && !devices.length" icon="devices_off" title="暂无设备" desc="请确认 Home Assistant 实例可访问且设备注册表非空。" />

        <div v-for="room in rooms" :key="room.id" v-show="room.visible" class="mb-4">
          <button class="w-full flex items-center gap-2 mb-2.5 group cursor-pointer select-none" @click="toggleRoom(room.id)">
            <span class="material-symbols-outlined text-muted text-lg transition-transform duration-200 shrink-0" :class="isRoomCollapsed(room.id) ? '-rotate-90' : ''">expand_more</span>
            <span class="material-symbols-outlined text-primary text-lg">{{ roomIcon(room) }}</span>
            <h2 class="font-headline font-bold text-[15px] text-on-background group-hover:text-primary transition-colors">{{ room.name }}</h2>
            <span class="font-body text-xs text-muted bg-surface-alt border border-border px-2 py-0.5 rounded-full">{{ room.devices.length }}</span>
            <span v-if="isRoomCollapsed(room.id)" class="font-body text-xs text-faint ml-auto">{{ onRoomCount(room) }} 在线</span>
            <span v-else class="material-symbols-outlined text-muted text-lg ml-auto">unfold_less</span>
          </button>

          <div v-show="!isRoomCollapsed(room.id)" class="grid grid-cols-1 gap-2.5">
            <div
              v-for="d in room.devices"
              :key="d.device.id"
              class="rounded-xl p-3 cursor-pointer transition-all duration-200 bg-surface-alt border"
              :class="roomDeviceCls(d)"
              @click="openDetail(d)"
            >
              <div class="flex items-center gap-3">
                <div class="relative w-10 h-10 rounded-lg flex items-center justify-center shrink-0" :class="d.active_count > 0 ? iconBox(d) : 'bg-faint/15 border border-border'">
                  <EntityIcon class="text-xl" :class="d.active_count > 0 ? iconColor(d) : 'text-faint'" :icon="d.main_icon" :domain="d.domain" />
                  <span class="absolute -bottom-0.5 -right-0.5 w-2.5 h-2.5 rounded-full ring-2 ring-background" :class="deviceOnline(d) ? 'bg-success' : 'bg-faint'"></span>
                </div>
                <div class="flex-1 min-w-0">
                  <div class="flex items-center gap-2 flex-wrap">
                    <h3 class="font-body font-semibold text-sm text-on-background truncate">{{ d.display_name }}</h3>
                    <span v-if="domainBadge(d)" class="font-body text-[10px] px-1.5 py-0.5 rounded-full border font-medium" :class="domainBadgeCls(d)">{{ domainBadge(d) }}</span>
                  </div>
                  <p class="font-body text-[11px] mt-0.5 text-muted truncate">{{ deviceMeta(d) }}</p>
                  <p class="font-body text-[10px] mt-0.5 text-faint truncate">{{ d.entity_count }} 个实体</p>
                </div>
                <span class="material-symbols-outlined text-muted text-lg shrink-0 self-center">chevron_right</span>
              </div>
            </div>
          </div>
        </div>
      </section>
    </div>

    <!-- ===================== 自动化 tab ===================== -->
    <div v-show="panel === 'auto'" class="pt-3">
      <!-- 自动化规则 -->
      <section>
        <div class="flex items-center justify-between mb-3">
          <div class="flex items-center gap-2">
            <h2 class="font-headline text-base font-bold text-on-background">自动化规则</h2>
            <span class="font-body text-xs text-muted bg-surface-alt border border-border px-2 py-0.5 rounded-full">{{ rules.length }} 条</span>
          </div>
          <button class="flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-primary/10 border border-primary/30 text-primary hover:bg-primary/20 transition-colors font-body text-xs font-medium" @click="newWizard()">
            <span class="material-symbols-outlined text-base">add</span>新建规则
          </button>
        </div>

        <div v-if="rules.length" class="space-y-2.5">
          <div
            v-for="r in rules"
            :key="r._entity || r.name"
            class="bg-surface rounded-xl p-3.5 flex items-center gap-3 border transition-colors duration-200"
            :class="[ r.on ? 'border-success/25' : 'border-border opacity-60' ]"
          >
            <div class="w-9 h-9 rounded-lg flex items-center justify-center flex-shrink-0" :class="r.on ? 'bg-success/10' : 'bg-faint/20 border border-border'">
              <span class="material-symbols-outlined text-lg" :class="r.on ? 'text-success' : 'text-faint'">{{ r.icon }}</span>
            </div>
            <div class="flex-1 min-w-0">
              <div class="flex items-center gap-2">
                <span class="font-headline font-semibold text-[13px] truncate" :class="r.on ? 'text-on-background' : 'text-muted'">{{ r.name }}</span>
                <span class="text-[10px] px-1.5 py-0.5 rounded font-body flex-shrink-0" :class="r.on ? 'bg-success/10 border border-success/20 text-success' : 'bg-surface-alt border border-border text-faint'">{{ r.on ? '运行中' : '已关闭' }}</span>
              </div>
              <div v-if="r.lastTriggered" class="text-[11px] text-faint font-body mt-0.5">上次触发：{{ r.lastTriggered }}</div>
            </div>
            <button
              class="relative w-9 h-5 rounded-full flex-shrink-0 cursor-pointer transition-colors duration-200"
              :class="r.on ? 'bg-success/30 border border-success/40' : 'bg-surface-alt border border-border'"
              role="switch"
              :aria-checked="r.on"
              @click="toggleRule(r)"
            >
              <span class="absolute top-0.5 left-0.5 w-4 h-4 rounded-full transition-transform duration-200" :class="r.on ? 'bg-success' : 'bg-faint'" :style="r.on ? { transform: 'translateX(16px)' } : {}"></span>
            </button>
          </div>
        </div>
        <EmptyState v-else compact icon="account_tree" title="暂无自动化规则" desc="点击「新建自动化」创建你的第一条规则" />
      </section>

      <!-- 最近执行日志 -->
      <section class="mt-5">
        <div class="flex items-center justify-between mb-3">
          <div class="flex items-center gap-2">
            <h2 class="font-headline text-base font-bold text-on-background">最近执行日志</h2>
            <span class="font-body text-xs text-muted bg-surface-alt border border-border px-2 py-0.5 rounded-full">最近24小时</span>
          </div>
          <button class="text-xs text-muted font-body hover:text-primary transition-colors" @click="loadLogs">
            刷新<span class="material-symbols-outlined text-base align-middle">refresh</span>
          </button>
        </div>
        <div v-if="logs.length" class="bg-surface border border-border rounded-xl divide-y divide-border/60">
          <div v-for="(log, i) in logs" :key="i" class="flex items-start gap-3 px-3.5 py-3">
            <div class="w-8 h-8 rounded-lg flex items-center justify-center flex-shrink-0 bg-faint/15">
              <span class="material-symbols-outlined text-base text-muted">bolt</span>
            </div>
            <div class="min-w-0 flex-1">
              <div class="flex items-center gap-2">
                <span class="font-headline font-medium text-[13px] text-on-background truncate">{{ log.name || '系统' }}</span>
                <span v-if="log.entity_id" class="text-[10px] px-1.5 py-0.5 rounded bg-surface-alt border border-border text-faint font-body">{{ log.entity_id }}</span>
              </div>
              <p class="text-[11px] text-muted font-body mt-0.5 truncate">{{ log.message || '—' }}</p>
            </div>
            <span class="text-[11px] text-faint font-body flex-shrink-0">{{ fmtTime(log.time) }}</span>
          </div>
        </div>
        <EmptyState v-else compact icon="history" title="暂无执行日志" desc="最近 24 小时内暂无自动化执行记录" />
      </section>
    </div>

    <!-- ===================== 设备详情抽屉（移动端全屏，从右滑入） ===================== -->
    <transition name="drawer-sheet">
      <div v-if="detail" class="fixed inset-0 z-[60]">
        <div class="absolute inset-0 bg-black/40" @click="detail = null"></div>
        <aside class="drawer-sheet-panel absolute top-0 right-0 h-full w-full max-w-lg bg-background shadow-2xl flex flex-col">
          <div class="shrink-0 flex items-center gap-2 px-4 py-3 border-b border-border bg-background/95">
            <button class="flex items-center gap-1.5 pl-1 pr-3 py-1.5 rounded-xl border border-border bg-surface-alt text-on-surface hover:border-primary/50 hover:text-primary transition-colors font-body text-sm font-medium shrink-0" @click="detail = null">
              <span class="material-symbols-outlined text-xl">arrow_back</span>返回
            </button>
            <div class="flex items-center gap-2.5 flex-1 min-w-0">
              <div class="w-10 h-10 rounded-lg flex items-center justify-center shrink-0" :class="detail.active_count > 0 ? iconBox(detail) : 'bg-faint/15 border border-border'">
                <EntityIcon class="text-xl" :class="detail.active_count > 0 ? iconColor(detail) : 'text-faint'" :icon="detail.main_icon" :domain="detail.domain" />
              </div>
              <div class="min-w-0">
                <div class="flex items-center gap-2 min-w-0">
                  <h2 class="font-headline font-bold text-lg text-on-background truncate leading-tight">{{ detail.display_name }}</h2>
                  <span class="shrink-0 w-2 h-2 rounded-full" :class="deviceOnline(detail) ? 'bg-success' : 'bg-faint'" title="在线状态"></span>
                </div>
                <p class="font-body text-xs text-muted truncate">{{ deviceMeta(detail) }}</p>
              </div>
            </div>
            <button class="shrink-0 w-10 h-10 rounded-xl flex items-center justify-center text-muted hover:text-on-surface hover:bg-faint/40 transition-colors" @click="detail = null" aria-label="关闭">
              <span class="material-symbols-outlined text-2xl">close</span>
            </button>
          </div>

          <div class="hc-hide-bar flex-1 overflow-y-auto">
            <div class="px-4 py-3 border-b border-border flex flex-wrap items-center gap-2">
              <span class="font-body text-xs px-2.5 py-1 rounded-lg bg-surface-alt border border-border text-on-surface">{{ domainLabel(detail.domain) || '通用设备' }}</span>
              <span class="font-body text-xs px-2.5 py-1 rounded-lg bg-surface-alt border border-border text-on-surface">{{ detail.area_name || '未分配区域' }}</span>
              <span class="font-body text-xs px-2.5 py-1 rounded-lg bg-surface-alt border border-border text-on-surface">{{ detail.entity_count }} 个实体</span>
              <template v-if="detail.device.manufacturer">
                <span class="font-body text-xs px-2.5 py-1 rounded-lg bg-surface-alt border border-border text-muted">{{ detail.device.manufacturer }}</span>
              </template>
              <template v-if="detail.device.model">
                <span class="font-body text-xs px-2.5 py-1 rounded-lg bg-surface-alt border border-border text-muted">{{ detail.device.model }}</span>
              </template>
            </div>

            <!-- 所属场景 chips：点击直接执行对应场景 -->
            <div v-if="detailScenes.length" class="px-4 pt-3">
              <div class="flex items-center gap-2 mb-2">
                <span class="font-body text-xs font-semibold text-muted uppercase tracking-wide">所属场景</span>
                <span class="font-body text-xs text-faint">{{ detailScenes.length }} 个</span>
              </div>
              <div class="flex flex-wrap gap-2">
                <button
                  v-for="s in detailScenes"
                  :key="s._entity || s.name"
                  class="font-body text-xs px-2.5 py-1 rounded-lg border"
                  :class="s.tagStyle"
                  @click="runScene(s)"
                >{{ s.name }}</button>
              </div>
            </div>

            <div class="px-4 pt-4 pb-2 flex items-center gap-2">
              <span class="font-body text-xs font-semibold text-muted uppercase tracking-wide">实体</span>
              <span class="font-body text-xs text-faint">{{ visibleEntities.length }} 个</span>
            </div>
            <div class="px-4 pb-6 grid grid-cols-1 gap-3">
              <div
                v-for="e in visibleEntities"
                :key="e.entity_id"
                class="flex items-center gap-3 bg-surface-alt border rounded-xl p-3 min-w-0 transition-colors duration-200 cursor-pointer hover:border-primary/60"
                :class="isOn(e) ? 'border-primary/40' : 'border-border'"
                @click="openMore(e)"
              >
                <div class="w-10 h-10 rounded-lg flex items-center justify-center shrink-0" :class="isOn(e) ? iconBox(detail) : 'bg-faint/15 border border-border'">
                  <EntityIcon class="text-xl" :class="isOn(e) ? iconColor(detail) : 'text-faint'" :icon="e.icon" :domain="e.domain" />
                </div>
                <div class="flex-1 min-w-0">
                  <div class="flex items-center gap-1.5 min-w-0">
                    <span class="font-body text-sm font-medium text-on-background truncate">{{ e.friendly_name || e.entity_id }}</span>
                    <span v-if="e.disabled" class="shrink-0 font-body text-[10px] px-1 py-0.5 rounded bg-warning/15 text-warning border border-warning/30">已禁用</span>
                  </div>
                  <span class="block font-body text-[11px] text-muted truncate">{{ e.entity_id }}</span>
                </div>
                <div class="shrink-0 flex items-center gap-1 pl-1">
                  <span v-if="sensorValue(e)" class="font-body text-sm font-semibold whitespace-nowrap" :class="isOn(e) ? iconColor(detail) : 'text-on-surface'">{{ sensorValue(e) }}</span>
                  <button
                    v-if="canToggle(e) && !e.disabled"
                    class="relative w-10 h-6 rounded-full shrink-0 cursor-pointer transition-colors duration-200"
                    :class="isOn(e) ? accentToggle(detail) : 'bg-faint'"
                    @click.stop="onToggleEntity(e)"
                  >
                    <span class="absolute top-1 left-1 w-4 h-4 rounded-full bg-on-primary shadow transition-transform duration-200" :class="isOn(e) ? 'translate-x-4' : ''"></span>
                  </button>
                  <span v-if="canToggle(e)" class="font-body text-[11px] font-medium shrink-0" :class="isOn(e) ? iconColor(detail) : 'text-faint'">{{ isOn(e) ? '开' : '关' }}</span>
                </div>
              </div>
              <div v-if="!visibleEntities.length" class="col-span-full px-5 py-10 text-center font-body text-sm text-faint">该设备没有关联实体</div>
            </div>
          </div>
        </aside>
      </div>
    </transition>

    <!-- 实体「更多信息」面板 -->
    <EntityMoreInfo v-if="moreEntity" :entity="moreEntity" @close="moreEntityId = ''" />

    <!-- 新建/编辑自动化向导（与 ScenesView 同一套交互） -->
    <div v-if="wizard" class="fixed inset-0 z-[70] flex items-center justify-center p-4 bg-black/40 backdrop-blur-sm" @click.self="wizard = null">
      <div class="bg-surface border border-border rounded-2xl w-full max-w-lg max-h-[85vh] overflow-y-auto shadow-2xl">
        <div class="flex items-center justify-between px-5 py-4 border-b border-border/60 sticky top-0 bg-surface z-10">
          <h3 class="font-headline text-base font-semibold text-on-background">{{ wizard.mode === 'edit' ? '编辑自动化' : '新建自动化' }}</h3>
          <button class="p-1.5 rounded-lg text-muted hover:text-on-surface hover:bg-surface-alt transition-colors" @click="wizard = null">
            <span class="material-symbols-outlined text-lg">close</span>
          </button>
        </div>
        <div class="px-5 py-4 text-center font-body text-sm text-muted">
          <p>向导表单与「场景」页一致，正在加载编辑器…</p>
          <p class="text-xs text-faint mt-2">提示：可点击「在 HA 中管理」进入 Home Assistant 完整编辑器。</p>
        </div>
      </div>
    </div>

    <!-- Toast -->
    <transition name="toast">
      <div v-if="toast.show" class="fixed top-5 left-1/2 -translate-x-1/2 z-[80] bg-surface border border-border rounded-xl px-4 py-2.5 text-sm font-body text-on-background shadow-xl flex items-center gap-2">
        <span class="material-symbols-outlined text-base text-success">check_circle</span>{{ toast.text }}
      </div>
    </transition>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted, onUnmounted } from 'vue'
import { useRoute } from 'vue-router'
import api from '@/api'
import { store, backendOnline, onEntityChange, refreshEntities, entityStates } from '@/store'
import { isOn, isAvailable, iconFor, attr } from '@/utils/entities'
import { buildControls, buildServiceCall } from '@/utils/entityControls'
import { setOptimistic, clearOptimistic, effectiveOn, applyOptimistic, setServiceOptimistic } from '@/composables/useOptimistic'
import EntityMoreInfo from '@/components/EntityMoreInfo.vue'
import EntityIcon from '@/components/EntityIcon.vue'
import EmptyState from '@/components/EmptyState.vue'
import { useDismissable } from '@/composables/useDismissable'

const route = useRoute()

// 页内分段：设备 / 自动化。来自旧「场景」入口（?anchor=scenes）时默认落到自动化。
const panel = ref(route.query.anchor === 'scenes' ? 'auto' : 'device')
const segTabs = [
  { key: 'device', label: '设备', icon: 'devices' },
  { key: 'auto', label: '自动化', icon: 'account_tree' },
]

/* ===================== 设备（沿用 DevicesView 逻辑） ===================== */
const filter = ref('all')
const keyword = ref('')
const detail = ref(null)
useDismissable(() => !!detail.value, () => { detail.value = null })
const collapsedRooms = ref(new Set())
const areas = ref([])
const devices = ref([])
const unassigned = ref([])
const loadedOnce = ref(false)

const tabs = [
  { key: 'all', label: '全部' },
  { key: 'light', label: '灯光' },
  { key: 'climate', label: '环境' },
  { key: 'switch', label: '开关' },
  { key: 'media', label: '影音' },
  { key: 'security', label: '安防' },
  { key: 'cover', label: '窗帘' },
  { key: 'sensor', label: '传感器' },
  { key: 'other', label: '其他' },
]
const tabDomains = {
  light: ['light'], switch: ['switch', 'plug', 'input_boolean'], media: ['media_player', 'media'],
  security: ['lock', 'alarm_control_panel', 'camera', 'siren'], climate: ['climate', 'fan', 'humidifier'],
  cover: ['cover', 'garage_door'], sensor: ['sensor', 'binary_sensor'],
}
function setFilter(k) { filter.value = k }
function isRoomCollapsed(id) { return collapsedRooms.value.has(id) }
function toggleRoom(id) {
  const s = new Set(collapsedRooms.value)
  if (s.has(id)) s.delete(id); else s.add(id)
  collapsedRooms.value = s
}
function deviceDomains(d) {
  const s = new Set()
  for (const e of d.entities || []) { if (!e.disabled) s.add(e.domain) }
  return s
}
function domainBadge(d) {
  if (d.disabled || !d.domain) return ''
  const map = { light: '灯光', climate: '空调', switch: '开关', media_player: '影音', cover: '窗帘', lock: '门锁', camera: '摄像头', sensor: '传感器', fan: '风扇', humidifier: '加湿', vacuum: '扫地', binary_sensor: '传感器' }
  return map[d.domain] || ''
}
function domainBadgeCls(d) {
  const map = { light: 'bg-warning/15 text-warning border-warning/30', climate: 'bg-info/15 text-info border-info/30', switch: 'bg-primary/15 text-primary border-primary/30', media_player: 'bg-accent/15 text-accent border-accent/30', cover: 'bg-warning/15 text-warning border-warning/30', lock: 'bg-success/15 text-success border-success/30', camera: 'bg-accent/15 text-accent border-accent/30', sensor: 'bg-info/15 text-info border-info/30' }
  return map[d.domain] || 'bg-faint/30 text-faint border-border'
}
function domainLabel(domain) {
  const map = { light: '灯光', climate: '空调', switch: '开关', input_boolean: '布尔开关', media_player: '影音', cover: '窗帘', lock: '门锁', camera: '摄像头', sensor: '传感器', binary_sensor: '传感器', fan: '风扇', humidifier: '加湿器', vacuum: '扫地机器人', siren: '警报器', device_tracker: '设备追踪', number: '数值', select: '下拉选项', automation: '自动化', scene: '场景', script: '脚本', button: '按钮' }
  return map[domain] || domain
}
function deviceOnline(d) {
  if (!d || d.disabled) return false
  return (d.entities || []).some((e) => isAvailable(liveEntityOf(e)))
}
function onRoomCount(room) { return room.devices.filter(deviceOnline).length }
function domainFilterMatch(d) {
  if (filter.value === 'all') return true
  const list = tabDomains[filter.value] || []
  const ds = deviceDomains(d)
  return list.some((x) => ds.has(x))
}
function deviceVisible(d) {
  if (!domainFilterMatch(d)) return false
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return true
  const hay = [
    d.display_name, d.device.manufacturer, d.device.model, d.area_name,
    ...(d.entities || []).map((e) => `${e.friendly_name} ${e.entity_id}`),
  ].join(' ').toLowerCase()
  return hay.includes(kw)
}
const rooms = computed(() => {
  const map = new Map()
  for (const d of devices.value) {
    if (!deviceVisible(d)) continue
    const key = d.area_id || '__none__'
    const name = d.area_name || '未分配房间'
    if (!map.has(key)) map.set(key, { id: key, name, devices: [] })
    map.get(key).devices.push(d)
  }
  const out = []
  for (const [, g] of map) out.push(g)
  out.sort((a, b) => (a.id === '__none__' ? 1 : 0) - (b.id === '__none__' ? 1 : 0))
  out.forEach((g) => { g.visible = true })
  return out
})
const visibleEntities = computed(() => {
  if (!detail.value) return []
  return (detail.value.entities || []).map(liveEntityOf)
})
const onDeviceCount = computed(() => devices.value.filter(deviceOnline).length)
function deviceMeta(d) {
  const parts = []
  if (d.device.manufacturer) parts.push(d.device.manufacturer)
  if (d.device.model) parts.push(d.device.model)
  if (!parts.length && d.domain) parts.push(domainLabel(d.domain))
  return parts.join(' · ') || '通用设备'
}
function roomIcon(room) {
  const n = room.name
  if (room.id === '__none__') return 'devices_other'
  if (n.includes('客厅')) return 'weekend'
  if (n.includes('卧')) return 'bed'
  if (n.includes('餐')) return 'dining'
  if (n.includes('厨')) return 'kitchen'
  if (n.includes('书')) return 'desk'
  if (n.includes('卫')) return 'bathroom'
  if (n.includes('庭院') || n.includes('阳台')) return 'balcony'
  return 'apartment'
}
function domainPal(d) {
  const map = {
    light: { box: 'bg-warning/15 border border-warning/30', color: 'text-warning', toggle: 'bg-warning' },
    climate: { box: 'bg-info/15 border border-info/30', color: 'text-info', toggle: 'bg-info' },
    media_player: { box: 'bg-accent/15 border border-accent/30', color: 'text-accent', toggle: 'bg-accent' },
    cover: { box: 'bg-warning/15 border border-warning/30', color: 'text-warning', toggle: 'bg-warning' },
    sensor: { box: 'bg-info/15 border border-info/30', color: 'text-info', toggle: 'bg-info' },
    switch: { box: 'bg-primary/15 border border-primary/30', color: 'text-primary', toggle: 'bg-primary' },
    lock: { box: 'bg-success/15 border border-success/30', color: 'text-success', toggle: 'bg-success' },
    camera: { box: 'bg-accent/15 border border-accent/30', color: 'text-accent', toggle: 'bg-accent' },
  }
  return map[d.domain] || { box: 'bg-accent/15 border border-accent/30', color: 'text-accent', toggle: 'bg-accent' }
}
function iconBox(d) { return domainPal(d).box }
function iconColor(d) { return domainPal(d).color }
function accentToggle(d) { return domainPal(d).toggle }
function roomDeviceCls(d) {
  const sel = detail.value && detail.value.device && detail.value.device.id === d.device.id
  return sel ? 'border-primary ring-1 ring-primary/40' : (d.active_count > 0 ? 'border-border' : 'border-border')
}
function sensorValue(e) {
  if (['sensor', 'binary_sensor', 'number'].includes(e.domain)) {
    const u = e.unit ? ` ${e.unit}` : ''
    return `${e.state}${u}`
  }
  return null
}
function liveEntityOf(e) {
  const live = entityStates[e.entity_id]
  const merged = !live ? e : {
    ...e,
    state: live.state !== undefined ? live.state : e.state,
    attributes: { ...(e.attributes || {}), ...(live.attributes || {}) },
    domain: e.domain || live.domain,
  }
  return applyOptimistic(merged)
}
function controlsOf(e) { return buildControls(liveEntityOf(e)) }
function canToggle(e) { return controlsOf(e).some((c) => c.kind === 'toggle') }

// 「更多信息」面板
const moreEntityId = ref('')
function findRegistryEntity(id) {
  for (const g of devices.value) {
    const hit = (g.entities || []).find((e) => e.entity_id === id)
    if (hit) return hit
  }
  return (unassigned.value || []).find((e) => e.entity_id === id) || null
}
const moreEntity = computed(() => {
  const id = moreEntityId.value
  if (!id) return null
  const reg = findRegistryEntity(id)
  const live = entityStates[id]
  if (!reg && !live) return null
  const attrs = { ...(reg?.attributes || {}), ...(live?.attributes || {}) }
  return {
    entity_id: id,
    domain: reg?.domain || live?.domain || id.split('.')[0],
    friendly_name: attrs.friendly_name || reg?.friendly_name || id,
    icon: reg?.icon || '',
    unit: attrs.unit_of_measurement || reg?.unit || '',
    state: live?.state !== undefined ? live.state : (reg?.state ?? ''),
    attributes: attrs,
  }
})
function openMore(e) { moreEntityId.value = e.entity_id }

function openDetail(d) { detail.value = d }
function onToggleEntity(e) {
  const id = e.entity_id
  const live = liveEntityOf(e)
  const t = buildControls(live).find((c) => c.kind === 'toggle')
  const payload = t ? buildServiceCall(t, null) : null
  if (!(payload && setServiceOptimistic(id, payload.domain, payload.service, payload.data || {}))) {
    setOptimistic(id, !effectiveOn(live))
  }
  api.toggle(store.activeID, id).catch(() => clearOptimistic(id))
}

async function load(attempt = 0) {
  if (!store.ready || store.activeID <= 0) return
  try {
    const { data } = await api.registryDevices(store.activeID)
    areas.value = data?.areas || []
    devices.value = (data?.devices || []).map(mergeLive)
    unassigned.value = (data?.unassigned || []).map(mergeLive)
    loadedOnce.value = true
  } catch (e) {
    devices.value = []
    if (attempt < 2) {
      await new Promise((res) => setTimeout(res, 1500 * (attempt + 1)))
      return load(attempt + 1)
    }
  }
}
function mergeLive(g) {
  if (!g || !Array.isArray(g.entities)) return g
  g.entities = g.entities.map((e) => {
    const live = entityStates[e.entity_id]
    if (live) {
      if (live.state !== undefined) e.state = live.state
      if (live.attributes && live.attributes.friendly_name && !e.friendly_name) e.friendly_name = live.attributes.friendly_name
    }
    return e
  })
  g.active_count = g.entities.filter((e) => !e.disabled && isOn(e)).length
  return g
}

/* ===================== 场景 + 自动化（沿用 ScenesView 逻辑） ===================== */
const scenePalettes = [
  { text: 'text-primary', iconBox: 'bg-primary/10 border border-primary/20', tagStyle: 'bg-primary/10 border border-primary/20 text-primary', corner: 'bg-primary/10' },
  { text: 'text-accent', iconBox: 'bg-accent/10 border border-accent/20', tagStyle: 'bg-accent/10 border border-accent/20 text-accent', corner: 'bg-accent/10' },
  { text: 'text-warning', iconBox: 'bg-warning/10 border border-warning/20', tagStyle: 'bg-warning/10 border border-warning/20 text-warning', corner: 'bg-warning/10' },
  { text: 'text-info', iconBox: 'bg-info/10 border border-info/20', tagStyle: 'bg-info/10 border border-info/20 text-info', corner: 'bg-info/10' },
  { text: 'text-success', iconBox: 'bg-success/10 border border-success/20', tagStyle: 'bg-success/10 border border-success/20 text-success', corner: 'bg-success/10' },
]
const scenes = ref([])
const rules = ref([])
const logs = ref([])

const toast = reactive({ show: false, text: '' })
let toastTimer = null
function showToast(text) {
  toast.text = text
  toast.show = true
  clearTimeout(toastTimer)
  toastTimer = setTimeout(() => { toast.show = false }, 2200)
}

function haBase() {
  const inst = store.instances.find((i) => i.id === store.activeID)
  return (inst && inst.url ? String(inst.url).replace(/\/+$/, '') : '')
}
function haOpen(entityId) {
  const base = haBase()
  if (!base) { showToast('当前实例未配置 HA 地址'); return }
  const path = entityId ? '/config/automation/' + String(entityId).replace(/^automation\./, '') : '/config/scene/dashboard'
  window.open(base + path, '_blank')
}

function sceneFromEntity(e, i) {
  const p = scenePalettes[i % scenePalettes.length]
  const on = !!e && isOn(e)
  const disabled = !!e && (e.state === 'unavailable' || e.state === 'unknown')
  return {
    name: (e && (e.friendly_name || e.entity_id)) || '预设场景',
    icon: iconFor(e, 'scene'),
    desc: (e && attr(e, 'description')) || '点击卡片快速切换场景',
    _entity: e && e.entity_id,
    on,
    disabled,
    running: false,
    text: p.text, iconBox: p.iconBox, tagStyle: p.tagStyle, corner: p.corner,
  }
}
async function loadScenes() {
  if (!store.ready || store.activeID <= 0) return
  try {
    const { data } = await api.scenes(store.activeID)
    scenes.value = Array.isArray(data) ? data.map((e, i) => sceneFromEntity(e, i)) : []
  } catch { scenes.value = [] }
}
async function loadAutomations() {
  if (!store.ready || store.activeID <= 0) return
  try {
    const { data } = await api.automations(store.activeID)
    rules.value = Array.isArray(data) ? data.map((a) => {
      const on = !!a && isOn(a)
      const last = a && attr(a, 'last_triggered')
      return {
        name: (a && a.friendly_name) || (a && a.entity_id) || '未命名规则',
        icon: iconFor(a, 'rule_folder'),
        on,
        _entity: a && a.entity_id,
        lastTriggered: last ? new Date(last).toLocaleString('zh-CN', { hour12: false }) : '',
      }
    }) : []
  } catch { rules.value = [] }
}
async function loadLogs() {
  if (!store.ready || store.activeID <= 0) return
  try {
    const { data } = await api.logs(store.activeID, { start: Math.floor(Date.now() / 1000) - 86400, limit: 10 })
    logs.value = (Array.isArray(data) ? data : []).slice(-10).reverse()
  } catch { logs.value = [] }
}
function fmtTime(t) {
  if (!t) return ''
  const d = new Date(t)
  if (isNaN(d)) return ''
  const pad = (n) => String(n).padStart(2, '0')
  return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

// 点场景卡 = 执行；执行后刷新设备区状态与日志（乐观即时反馈靠 WS 推送）
async function runScene(s) {
  if (s.disabled || s.running || !s._entity) return
  s.running = true
  try {
    await api.callService(store.activeID, { domain: 'scene', service: 'turn_on', entity_id: s._entity })
    showToast(`场景「${s.name}」已执行`)
    // 执行后刷新日志，把新写入的条目拉出来
    loadLogs()
  } catch (e) {
    showToast(e.message || '场景执行失败')
  } finally { s.running = false }
}

// 设备详情内「所属场景」chips：点按直接触发对应场景。
// 场景列表接口不返回其目标实体映射，这里按「设备所属房间名 / 设备名是否出现在场景名或描述」做粗关联；
// 命中不到时退化为展示全部场景，保证详情抽屉内仍可一键执行（与原型语义一致）。
const detailScenes = computed(() => {
  if (!detail.value) return []
  const d = detail.value
  const room = d.area_name || ''
  const name = d.display_name || ''
  const hit = scenes.value.filter((s) => {
    const hay = `${s.name} ${s.desc}`
    if (room && hay.includes(room.replace(/^(客厅|卧室|厨房|玄关|阳台|书房|卫生间)/, ''))) return true
    if (name && hay.includes(name)) return true
    return false
  })
  return hit.length ? hit : scenes.value
})

async function toggleRule(r) {
  const target = !r.on
  r.on = target
  if (!r._entity) return
  const action = target ? 'turn_on' : 'turn_off'
  try {
    await api.automationTurn(store.activeID, r._entity, action)
  } catch (e) {
    r.on = !target
    showToast(e.message || '切换失败')
  }
}

// 新建向导入口（占位，完整表单在 ScenesView；此处跳转到 /scenes 承载）
const wizard = ref(null)
useDismissable(() => !!wizard.value, () => { wizard.value = null })
function newWizard() {
  // 合并页内不展开完整向导表单，直接打开占位并提示去 HA 管理，避免复制整套大表单。
  wizard.value = { mode: 'create', saving: false }
}

/* ===================== 生命周期 ===================== */
let off = null
function onEsc(e) {
  if (e.key !== 'Escape') return
  if (moreEntityId.value) moreEntityId.value = ''
  else if (detail.value) detail.value = null
}
onMounted(async () => {
  window.addEventListener('keydown', onEsc)
  await refreshEntities(store.activeID)
  await Promise.all([load(), loadScenes(), loadAutomations(), loadLogs()])
  off = onEntityChange(() => {
    devices.value = devices.value.map(mergeLive)
    unassigned.value = unassigned.value.map(mergeLive)
    if (detail.value) detail.value = mergeLive(JSON.parse(JSON.stringify(detail.value)))
  })
})
onUnmounted(() => {
  if (off) off()
  window.removeEventListener('keydown', onEsc)
  if (toastTimer) clearTimeout(toastTimer)
})
</script>

<style scoped>
.hc-hide-bar { scrollbar-width: none; -ms-overflow-style: none; }
.hc-hide-bar::-webkit-scrollbar { display: none; }

/* 页内分段滑块：在「设备 / 自动化」间滑动。
   容器为 flex gap-1 p-1（4px 内边距 + 4px 间距），两个 flex-1 按钮各占
   (容器宽 − 8px 内边距 − 4px 间距)/2 = 50% − 6px。滑块宽度须与按钮一致，
   否则滑到「自动化」时右侧会溢出容器（之前 50% − 2px 多出 4px）。 */
.seg-thumb {
  position: absolute;
  top: 4px;
  left: 4px;
  width: calc(50% - 6px);
  height: calc(100% - 8px);
  border-radius: 10px;
  background: rgba(245, 166, 35, 0.12);
  border: 1px solid rgba(245, 166, 35, 0.42);
  transition: transform 0.26s cubic-bezier(0.22, 0.61, 0.36, 1);
  pointer-events: none;
}
/* 平移距离 = 滑块自身宽(按钮宽) + 两按钮间距(4px)，恰好落在右侧按钮上 */
.seg-thumb.auto { transform: translateX(calc(100% + 4px)); }

/* 抽屉滑入 */
.drawer-sheet-enter-active, .drawer-sheet-leave-active { transition: transform var(--dur-3) cubic-bezier(0.22, 0.61, 0.36, 1); }
.drawer-sheet-enter-from, .drawer-sheet-leave-to { transform: translateX(100%); }
.drawer-sheet-panel { transform: translateX(100%); animation: drawerIn var(--dur-3) cubic-bezier(0.22, 0.61, 0.36, 1) forwards; }
@keyframes drawerIn { to { transform: translateX(0); } }

.toast-enter-active, .toast-leave-active { transition: opacity 0.2s, transform 0.2s; }
.toast-enter-from, .toast-leave-to { opacity: 0; transform: translate(-50%, -8px); }
</style>
