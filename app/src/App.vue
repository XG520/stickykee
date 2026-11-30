<template>
  <!-- 根容器不设不透明白底：底色由 body 兜底（默认主题）或主题背景装饰层（body::before 固定层）提供 -->
  <div class="min-h-screen text-on-background">
    <!-- 公开页（登录/注册）：无顶部导航与应用外壳 -->
    <router-view v-if="isPublic" v-slot="{ Component, route }">
      <transition name="fade" appear>
        <component :is="Component" :key="route.fullPath" />
      </transition>
    </router-view>

    <!-- 应用外壳（登录后）：登录态探测完成且已登录前不渲染，避免闪现首页 -->
    <template v-else-if="auth.checked && auth.user">
      <!-- ========== 顶部栏 ==========
           APK 移动端：完全移除顶栏（品牌/全屏/通知/聊天/退出），所有入口下沉到底栏；
           Web 端：保持原样（TheHeader + TheNavBar 双行顶栏）。
           沉浸/全屏模式：两端都折叠顶栏。 -->
      <template v-if="!ui.immersive && !isApk">
        <TheHeader />

        <!-- 桌面端顶部导航（手机端整个容器隐藏，避免留出 pt-4 空档） -->
        <div class="hidden md:block max-w-screen-2xl mx-auto px-6 pt-4">
          <TheNavBar />
        </div>
      </template>

      <!-- ========== 沉浸/全屏模式退出入口 ==========
           Web 端：保留原鼠标感应退出按钮（右上角，悬停 3 秒显示）；
           APK 移动端：改用双指捏合手势退出，无需按钮（顶部仅显示 3 秒提示）。 -->
      <div v-if="ui.immersive && !isApk" class="fixed top-0 right-0 z-[100] p-3" @mouseenter="exitEnter" @mouseleave="exitLeave">
        <div class="transition-all duration-500"
          :class="exitShow ? 'opacity-100 translate-y-0' : 'opacity-0 pointer-events-none -translate-y-2'">
          <button @click="toggleFullscreen" title="退出全屏（可再按 Esc）"
            class="px-3 py-2 rounded-lg bg-surface/90 backdrop-blur border border-border shadow-lg text-sm font-semibold text-on-surface hover:border-primary/40 transition-colors flex items-center gap-1.5">
            <span class="material-symbols-outlined text-base">fullscreen_exit</span> 退出全屏
          </button>
        </div>
      </div>

      <!-- APK 全屏态顶部提示：3 秒后自动淡出 -->
      <Transition name="fs-hint">
        <div v-if="ui.immersive && isApk && showFsHint"
          class="fixed top-3 left-1/2 -translate-x-1/2 z-[100] flex items-center gap-1.5 px-3 py-1.5 rounded-full bg-black/70 text-white text-[11px] backdrop-blur-sm pointer-events-none">
          <span class="material-symbols-outlined text-sm">open_in_full</span>
          双指捏合退出全屏
        </div>
      </Transition>

      <!-- 主内容：宽度与顶部导航保持一致。
           不加 <transition>：切换时同步卸载旧页再挂载新页。若包 transition，
           旧首页 DOM 会滞留至少一帧，而期间 CodeCard 已移除动态注入的 <style>，
           表现为「闪现无样式的首页」；同步交换还能避免新旧重型页同帧挂载掉帧。
           keep-alive 缓存首页与地图页：仪表盘卡片数多（含地图卡）、地图页含高德
           实例（重建需重新拉 SDK 与全部瓦片），移动端切走再切回秒回，
           HA 实时数据仍经 store 推送保持新鲜。 -->
      <main class="max-w-screen-2xl mx-auto px-4 sm:px-6 pt-3 md:pt-5 pb-10"
            :class="{ 'pt-0': isApk }"
            @pointerdown="onRootPointerDown"
            @pointermove="onRootPointerMove"
            @pointerup="onRootPointerUp"
            @pointercancel="onRootPointerUp">
        <router-view v-slot="{ Component }">
          <keep-alive include="HomeView,MapView">
            <component :is="Component" />
          </keep-alive>
        </router-view>
      </main>

      <!-- ========== APK 专用组件 ==========
           ChatFab + MergedMessagePanel 只在 APK 移动端挂载；Web 端不受影响。 -->
      <ChatFab v-if="isApk" />
      <MergedMessagePanel v-if="isApk" @open-chat="onOpenChat" />

      <!-- 移动端底部 Tab（沉浸模式 / 首页仪表盘编辑态折叠：编辑操作栏在同一位置，避免互相遮挡）。
           账本子应用使用自己的 5 位底栏，此处按路由隐藏，避免同屏出现两个底栏。
           外包 transition：进出时向下滑出/滑入，避免突兀消失。
           注意：MobileTabBar 内部已区分 APK vs Web 的 items 配置。 -->
      <transition name="hc-slide-up">
        <MobileTabBar v-if="!ui.dashEditing && !hideGlobalTab" />
      </transition>

      <!-- 全局设备抽屉：概览卡/统计卡/房间概览点击后按条件过滤展示设备（store.deviceDrawer 驱动） -->
      <DeviceDrawer />

      <!-- 全局语音通话覆盖层（来电/通话中界面，WebRTC mesh） -->
      <CallOverlay />

      <!-- APK 版本更新提示弹窗：启动时检测到新版本自动弹出 -->
      <transition name="hc-modal">
        <div v-if="apkUpdate" class="fixed inset-0 z-[90] flex items-center justify-center bg-black/40 backdrop-blur-sm px-4">
          <div class="w-full max-w-sm rounded-2xl bg-surface border border-border shadow-2xl p-6 text-center">
            <span class="material-symbols-outlined text-4xl text-primary mb-2" aria-hidden="true">system_update</span>
            <h3 class="text-lg font-semibold text-on-surface mb-1">发现新版本</h3>
            <p class="text-sm text-muted mb-4">v{{ apkUpdate.version }} 已发布，更新以获得最新功能与修复。</p>
            <div v-if="apkDownloading" class="mb-4">
              <div class="h-2 rounded-full bg-surface-alt overflow-hidden">
                <div class="h-full bg-primary transition-all duration-200" :style="{ width: apkPct + '%' }"></div>
              </div>
              <p class="text-xs text-muted mt-1.5">下载中 {{ apkPct }}%</p>
            </div>
            <div v-else class="flex gap-2">
              <button @click="dismissApkUpdate" class="flex-1 h-11 rounded-xl bg-surface-alt border border-border text-muted text-sm font-medium hover:text-on-surface transition-colors">稍后</button>
              <button @click="startApkUpdate" class="flex-1 h-11 rounded-xl bg-primary text-on-primary text-sm font-semibold shadow-sm hover:opacity-90 transition-opacity">立即更新</button>
            </div>
          </div>
        </div>
      </transition>
    </template>

    <!-- APK 服务器地址簿抽屉：登录页（公开页）与登录后都可用，Web 端不渲染 -->
    <ServerManagerSheet />

    <!-- 全局确认弹窗：替代 window.confirm，保证与主题化弹窗样式一致 -->
    <UiConfirm />

    <!-- ========== APK 俯冲转场动画 overlay ==========
         地图 → 户型图：正向俯冲（暗角从中心向外扩散，缩放+淡入户型图）；
         户型图 → 地图：反向飞回（暗角收缩，缩放+淡入地图）。
         由 store.diveActive 驱动，HomeMap 的家标记点击 / FloorplanView 的返回按钮触发。 -->
    <Transition name="dive">
      <div v-if="isApk && diveActive"
        class="fixed inset-0 z-[200] pointer-events-none overflow-hidden"
        :class="diveFrom === 'map' ? 'dive-forward' : 'dive-backward'">
        <!-- 中心爆发的暗角 + 速度线 -->
        <div class="dive-vignette"></div>
        <div class="dive-streaks"></div>
      </div>
    </Transition>
  </div>
</template>

<script setup>
import { computed, ref, watch, onMounted, onBeforeUnmount } from 'vue'
import { useRoute } from 'vue-router'
import TheHeader from '@/components/TheHeader.vue'
import TheNavBar from '@/components/TheNavBar.vue'
import MobileTabBar from '@/components/MobileTabBar.vue'
import MergedMessagePanel from '@/components/MergedMessagePanel.vue'
import ChatFab from '@/components/ChatFab.vue'
import DeviceDrawer from '@/components/DeviceDrawer.vue'
import CallOverlay from '@/components/CallOverlay.vue'
import ServerManagerSheet from '@/components/ServerManagerSheet.vue'
import UiConfirm from '@/components/ui/UiConfirm.vue'
import { auth, loadInstances, ui, applyBrandDisplay, imOpen, openIm, diveActive, diveFrom, startDive, endDive } from '@/store'
import { useFullscreen } from '@/composables/useFullscreen'
import { useDismissable } from '@/composables/useDismissable'
import { useAutoHide } from '@/composables/useAutoHide'
import { checkApkUpdate, downloadAndInstallApk } from '@/utils/appUpdate'
import { startFrontendUpdateGuard } from '@/utils/frontendUpdate'
import { isApk } from '@/utils/serverConfig'

// APK 更新提示：登录后自动检测一次（每会话），发现新版本弹窗提示一键更新
const apkUpdate = ref(null) // { version } 或 null
const apkDownloading = ref(false)
const apkPct = ref(0)
function dismissApkUpdate() { apkUpdate.value = null }
// 系统返回手势：更新弹窗打开时按返回键先关闭弹窗，而不是退出应用
useDismissable(() => !!apkUpdate.value, dismissApkUpdate)
function startApkUpdate() {
  if (apkDownloading.value) return
  apkDownloading.value = true
  apkPct.value = 0
  downloadAndInstallApk(
    (pct) => { apkPct.value = pct },
    () => { apkDownloading.value = false; apkPct.value = 100; apkUpdate.value = null },
    (msg) => { apkDownloading.value = false; console.warn('[appUpdate]', msg) },
  )
}
import { applyTheme, resolveTheme, loadAppearanceFromCache, applyFontSize, applyIconStyle, applyBgFx } from '@/themes'
import { startAutoSync, stopAutoSync } from '@/utils/autoSync'
import { startProximityScreenWake } from '@/utils/sensors'
import { getPrefs } from '@/utils/prefs'

const route = useRoute()
const isPublic = computed(() => !!route.meta.public)
// 账本子应用（/inventory/finance/*）自带 5 位底栏，隐藏全局底栏。
const hideGlobalTab = computed(() => route.path.startsWith('/inventory/finance') || !!route.meta.hideGlobalTab)
let stopProx = null // 人接近自动亮屏的停止函数
const { toggle: toggleFullscreen, enter: enterFullscreen, exit: exitFullscreen } = useFullscreen()
const { visible: exitShow, enter: exitEnter, leave: exitLeave } = useAutoHide(3000)

// APK 全屏态 3 秒提示
const showFsHint = ref(false)
let fsHintTimer = null
function showApkFsHint() {
  if (!isApk) return
  showFsHint.value = true
  clearTimeout(fsHintTimer)
  fsHintTimer = setTimeout(() => showFsHint.value = false, 3000)
}

// 从后端恢复外观权威值（登录成功后 / 已登录刷新时调用）：主题 + 字体大小 + 图标风格，
// 结果由各 apply* 函数写回本地缓存。后端离线或未登录时静默失败，保留本地缓存外观。
async function restoreTheme() {
  try {
    const { data } = await getPrefs()
    const r = resolveTheme(data && data.theme)
    applyTheme(r.themeKey, r.themeKey === 'custom' && r.colors ? r.colors : r.customHex)
    if (data && data.font) applyFontSize(data.font)
    if (data && data.icons) applyIconStyle(data.icons)
    if (data && data.bgfx) {
      try {
        const b = JSON.parse(data.bgfx)
        if (b && b.effect) applyBgFx(b.effect, b.strength)
      } catch { /* 忽略坏配置 */ }
    }
    if (data && data.site_display) {
      try { applyBrandDisplay(JSON.parse(data.site_display)) } catch { /* 忽略坏配置 */ }
    }
  } catch { /* 无会话/离线：保持本地缓存外观 */ }
}
// 用户自定义模板：从 prefs 加载并热注入 cardDefaults，让「添加卡片」面板立即出现。
// 与 restoreTheme 并行，结果独立（模板失败不影响其他启动流程）。
async function restoreTemplates() {
  try {
    const mod = await import('@/composables/useCustomTemplates')
    await mod.loadTemplates()
  } catch { /* 离线 / prefs 暂不可达：模板在下次登录后再恢复 */ }
}

// 登录态变化：登录成功 → 加载实例 + 恢复后端主题；
// 退出登录 → 回到登录页并恢复本地缓存主题。
watch(
  () => auth.user,
  (u) => {
    if (u) {
      loadInstances()
      restoreTheme()
      restoreTemplates()
      // 登录后常驻自动同步：自动定位 + 自动上传传感器（无需手动）
      startAutoSync()
      // 人接近自动亮屏（依赖环境光阴影 + 屏幕唤醒锁，不支持时返回 null）
      stopProx = startProximityScreenWake()
      // APK：登录后自动检测版本，发现新版本弹窗提示更新（每会话只检测一次）
      checkApkUpdate().then((info) => { if (info?.available) apkUpdate.value = { version: info.version } })
    } else {
      stopAutoSync() // 登出/无会话时停止自动同步
      if (stopProx) { stopProx(); stopProx = null } // 释放屏幕唤醒锁
      loadAppearanceFromCache()
    }
  },
  { immediate: true },
)

// APK 空间俯冲转场：统一拦截 /floorplan ↔ /map 的路由跳转
// 正向（HomeMap 家标记点击 → floorplan）由 HomeMap 主动触发 startDive('map') 并 setTimeout endDive()
// 反向（底栏空间 Tab / 浏览器 back 从 floorplan 回 map）没有主动触发点，靠 watch 兜底
watch(
  () => route.fullPath,
  (to, from) => {
    if (!isApk) return
    if (from === '/floorplan' && to === '/map') {
      // 反向飞回：户型图 → 地图
      startDive('floorplan')
      setTimeout(() => endDive(), 650)
    }
  }
)

// 启动时先应用本地缓存外观（防闪烁），已登录刷新时再异步对齐后端权威值。
onMounted(() => {
  loadAppearanceFromCache()
  restoreTheme()
  restoreTemplates()
  // 前端有新构建时自动整页刷新，避免 APK 长期停留在旧页面。
  startFrontendUpdateGuard()
})

// ============== APK 双指捏合/张开水势 → 全屏切换 ==============
const pointers = new Map()
let startDist = 0
let pinching = false
let lastSwitchAt = 0
const MIN_SWITCH_INTERVAL = 600  // ms，防止快速抖动

function dist() {
  const [a, b] = [...pointers.values()]
  return Math.hypot(a.x - b.x, a.y - b.y)
}

function onRootPointerDown(e) {
  if (!isApk) return
  pointers.set(e.pointerId, { x: e.clientX, y: e.clientY })
  if (pointers.size === 2) {
    startDist = dist()
    pinching = true
  }
}
function onRootPointerMove(e) {
  if (!isApk) return
  if (!pointers.has(e.pointerId)) return
  pointers.set(e.pointerId, { x: e.clientX, y: e.clientY })
  if (!pinching || pointers.size < 2 || !startDist) return
  const ratio = dist() / startDist
  const now = Date.now()
  if (now - lastSwitchAt < MIN_SWITCH_INTERVAL) return

  if (ratio >= 1.3) {
    // 张开 → 进入全屏
    pinching = false
    lastSwitchAt = now
    enterFullscreen()
    showApkFsHint()
    try { navigator.vibrate && navigator.vibrate(10) } catch {}
  } else if (ratio <= 0.77) {
    // 捏合 → 退出全屏
    pinching = false
    lastSwitchAt = now
    exitFullscreen()
    try { navigator.vibrate && navigator.vibrate(10) } catch {}
  }
}
function onRootPointerUp(e) {
  if (!isApk) return
  pointers.delete(e.pointerId)
  if (pointers.size < 2) { pinching = false; startDist = 0 }
}

onBeforeUnmount(() => {
  clearTimeout(fsHintTimer)
})

// ============== 聊天面板桥接（APK 合并面板 → 原 MessageCenter） ==============
function onOpenChat(user) {
  // 合并面板点击会话后，复用已有的 MessageCenter 打开完整聊天界面
  openIm()
  // 触发 MessageCenter 内部逻辑由其自身管理（已监听 imOpen ref）
}
</script>

<style>
/* 全屏退出提示动画 */
.fs-hint-enter-active, .fs-hint-leave-active { transition: opacity .25s ease, transform .25s ease; }
.fs-hint-enter-from { opacity: 0; transform: translate(-50%, -8px); }
.fs-hint-leave-to { opacity: 0; transform: translate(-50%, -8px); }

/* ========== APK 俯冲转场 ========== */
/* Vue transition 钩子：进出都用 dive 动画时长 650ms */
.dive-enter-active, .dive-leave-active {
  transition: opacity .3s ease;
}
.dive-enter-from, .dive-leave-to { opacity: 0; }

/* 暗角层：radial-gradient 从中心向外暗 */
.dive-vignette {
  position: absolute; inset: 0;
  background: radial-gradient(circle at 50% 40%, transparent 20%, rgba(0,0,0,.55) 60%, rgba(0,0,0,.85) 100%);
  transform-origin: 50% 40%;
}
/* 速度线层：纵向条纹 */
.dive-streaks {
  position: absolute; inset: 0;
  background: repeating-linear-gradient(0deg, transparent 0 10px, rgba(255,255,255,.025) 10px 11px);
  opacity: 0;
}

/* 正向俯冲（地图 → 户型图）：中心快速放大，暗角扩散，速度线出现 */
.dive-forward .dive-vignette {
  animation: diveVignetteIn .65s cubic-bezier(.22,.61,.36,1) forwards;
}
.dive-forward .dive-streaks {
  animation: diveStreaksIn .5s ease-out .1s forwards;
}

/* 反向飞回（户型图 → 地图）：反向播放 */
.dive-backward .dive-vignette {
  animation: diveVignetteOut .65s cubic-bezier(.22,.61,.36,1) forwards;
}
.dive-backward .dive-streaks {
  animation: diveStreaksOut .5s ease-in forwards;
}

@keyframes diveVignetteIn {
  0%   { transform: scale(.15); opacity: 0; }
  40%  { transform: scale(1.2); opacity: 1; }
  100% { transform: scale(1); opacity: 0; }
}
@keyframes diveStreaksIn {
  0%   { opacity: 0; }
  30%  { opacity: 1; }
  100% { opacity: 0; }
}
@keyframes diveVignetteOut {
  0%   { transform: scale(1); opacity: 0; }
  40%  { transform: scale(1.3); opacity: 1; }
  100% { transform: scale(.1); opacity: 0; }
}
@keyframes diveStreaksOut {
  0%   { opacity: 0; }
  50%  { opacity: .8; }
  100% { opacity: 0; }
}
</style>
