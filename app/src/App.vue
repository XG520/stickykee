<template>
  <!-- 根容器不设不透明白底：底色由 body 兜底（默认主题）或主题背景装饰层（body::before 固定层）提供 -->
  <div class="min-h-screen text-on-background"
    :style="railPad ? { paddingRight: 'calc(64px + var(--sai-right))', paddingLeft: 'var(--sai-left)' } : null">
    <!-- 状态栏遮罩：APK 沉浸式下状态栏是透明悬浮层，页面滚动时内容会穿到状态栏后面，
         这里用主题背景+模糊盖住状态栏区域，滚动内容不再露在系统图标下方 -->
    <div class="hc-statusbar-scrim"></div>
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
      <template v-if="!ui.immersive && !isApk && !embedMode">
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
      <main :class="embedMode
              ? 'w-full h-[100dvh] p-0 m-0 overflow-hidden bg-transparent'
              : 'max-w-screen-2xl mx-auto px-4 sm:px-6 pt-3 md:pt-5 pb-0 md:pb-10'">
        <router-view v-slot="{ Component }">
          <keep-alive include="HomeView,MapView">
            <component :is="Component" />
          </keep-alive>
        </router-view>
      </main>

      <!-- ========== APK 专用组件 ==========
           ChatFab + 消息中心只在 APK 移动端挂载；Web 端不受影响。 -->
      <ChatFab v-if="isApk && !embedMode" />
      <!-- 消息中心：Teleport 到 body，仅打开时显示；两端共用，不依赖顶栏是否存在 -->
      <MessageCenter v-if="!embedMode" />

      <!-- 移动端底部 Tab（沉浸模式 / 首页仪表盘编辑态折叠：编辑操作栏在同一位置，避免互相遮挡）。
           账本子应用使用自己的 5 位底栏，此处按路由隐藏，避免同屏出现两个底栏。
           外包 transition：进出时向下滑出/滑入，避免突兀消失。
           注意：MobileTabBar 内部已区分 APK vs Web 的 items 配置。 -->
      <transition name="hc-slide-up">
        <MobileTabBar v-if="!ui.dashEditing && !hideGlobalTab && !embedMode" />
      </transition>

      <!-- 全局设备抽屉：概览卡/统计卡/房间概览点击后按条件过滤展示设备（store.deviceDrawer 驱动） -->
      <DeviceDrawer v-if="!embedMode" />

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

      <!-- 首次配置/新手引导：登录后按需自动弹出（新用户或尚未完成 HA 配置），可跳过并在设置/首页重新打开 -->
      <OnboardingWizard v-if="!embedMode" />
    </template>

    <!-- 俯冲转场全局遮罩：挂在根节点，跨路由保持连续（地图页卸载后仍覆盖过渡缝隙） -->
    <div class="dive-veil" :style="{ opacity: diveOverlay.opacity, '--streak': diveOverlay.streak }"></div>

    <!-- 俯冲舞台：仅反向握手使用（户型图淡出 → 整块暗场接住 → 地图淡入），正向不再压暗 -->
    <div v-if="diveStage.active" class="dive-stage"
      :style="{ opacity: diveStage.opacity, transition: diveStage.transitionMs ? `opacity ${diveStage.transitionMs}ms ease-in` : 'none' }"></div>

    <!-- APK 服务器地址簿抽屉：登录页（公开页）与登录后都可用，Web 端不渲染 -->
    <ServerManagerSheet />

    <!-- 全局确认弹窗：替代 window.confirm，保证与主题化弹窗样式一致 -->
    <UiConfirm />
  </div>
</template>

<script setup>
import { computed, ref, watch, onMounted, onBeforeUnmount } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import TheHeader from '@/components/TheHeader.vue'
import TheNavBar from '@/components/TheNavBar.vue'
import MobileTabBar from '@/components/MobileTabBar.vue'
import ChatFab from '@/components/ChatFab.vue'
import MessageCenter from '@/components/MessageCenter.vue'
import DeviceDrawer from '@/components/DeviceDrawer.vue'
import CallOverlay from '@/components/CallOverlay.vue'
import ServerManagerSheet from '@/components/ServerManagerSheet.vue'
import UiConfirm from '@/components/ui/UiConfirm.vue'
import OnboardingWizard from '@/components/OnboardingWizard.vue'
import { auth, loadInstances, ui, applyBrandDisplay, imOpen, openIm, startDive, endDive, diveOverlay, diveStage, diveExit, startDiveExit, startDeviceAssociation, stopDeviceAssociation, refreshUserProfiles } from '@/store'
import { DIVE_CONFIG } from '@/utils/diveTimeline'
import { useFullscreen } from '@/composables/useFullscreen'
import { useDismissable } from '@/composables/useDismissable'
import { useAutoHide } from '@/composables/useAutoHide'
import { checkApkUpdate, downloadAndInstallApk } from '@/utils/appUpdate'
import { startFrontendUpdateGuard } from '@/utils/frontendUpdate'
import { isApk } from '@/utils/serverConfig'
import { orientation, startOrientationWatch } from '@/utils/orientation'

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
const router = useRouter()
let diveBackTimer = 0
let profilesTimer = 0
const isPublic = computed(() => !!route.meta.public)
// 账本子应用（/inventory/finance/*）自带 5 位底栏，隐藏全局底栏。
const hideGlobalTab = computed(() => route.path.startsWith('/inventory/finance') || !!route.meta.hideGlobalTab)

/**
 * 原生内嵌态（`?embed=1`）：只保留页面内容，去掉应用外壳与所有全局浮层。
 * 原生 APK 的户型图页用 WebView 承载 3D 模型，头部/面板/浮标都在原生侧，
 * 这里多渲染任何一个底栏/抽屉都会和原生 UI 打架。
 */
const embedMode = computed(() => route.query.embed === '1')
// APK 横屏：全局底栏 / 账本底栏都改为右侧竖栏，页面内容让出右侧宽度（沉浸模式与编辑态底栏收起时不占位）
const financeTabRail = computed(() => isApk && orientation.landscape && orientation.compact
  && route.path.startsWith('/inventory/finance'))
const globalTabRail = computed(() => isApk && orientation.landscape && !hideGlobalTab.value && !ui.dashEditing)
const railPad = computed(() => !!auth.user && !ui.immersive && (globalTabRail.value || financeTabRail.value))
// 双指捏合/张开切全屏只对首页与户型图开放：
// 地图页的双指手势属于高德地图缩放，不能被外层全屏手势截走（地图也不需要全屏）。
const gestureFsPages = ['home', 'floorplan']
const gestureFsAllowed = computed(() => gestureFsPages.includes(String(route.name)))
let stopProx = null // 人接近自动亮屏的停止函数
const { toggle: toggleFullscreen, enter: enterFullscreen, exit: exitFullscreen } = useFullscreen()
const { visible: exitShow, enter: exitEnter, leave: exitLeave } = useAutoHide(3000)

// 沉浸/全屏时底栏收起：body 不再预留底部高度，否则全屏下滚到底仍有一段空白
watch(() => ui.immersive, (v) => {
  document.body.classList.toggle('hc-no-bottombar', !!v)
}, { immediate: true })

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
      // 登录后自动关联当前账号生成的 device_tracker（失败自动重试，不阻塞页面）
      startDeviceAssociation()
      // 头像/设备关联可能由服务端补偿更新，定期拉取用户资料保证地图与人员信息卡及时刷新
      if (profilesTimer) clearInterval(profilesTimer)
      profilesTimer = setInterval(refreshUserProfiles, 60 * 1000)
      // 人接近自动亮屏（依赖环境光阴影 + 屏幕唤醒锁，不支持时返回 null）
      stopProx = startProximityScreenWake()
      // APK：登录后自动检测版本，发现新版本弹窗提示更新（每会话只检测一次）
      checkApkUpdate().then((info) => { if (info?.available) apkUpdate.value = { version: info.version } })
    } else {
      stopAutoSync() // 登出/无会话时停止自动同步
      stopDeviceAssociation()
      if (profilesTimer) { clearInterval(profilesTimer); profilesTimer = 0 }
      if (stopProx) { stopProx(); stopProx = null } // 释放屏幕唤醒锁
      loadAppearanceFromCache()
    }
  },
  { immediate: true },
)

// APK 空间俯冲转场：在导航完成前打标，地图页 onActivated 才能第一时间接管并隐藏首帧。
// 正向（家标记点击 → 户型图）由 HomeMap 在时间轴 82% 处主动 startDive('map')；
// 反向（底栏空间 Tab / 系统返回：户型图 → 地图）在这里补两件事：
//   1) 先让户型图淡出到俯冲舞台（原型外新增的握手段，避免换页瞬间露出空背景）；
//   2) 等待握手完成再放行导航，由地图页从舞台后淡入。
router.beforeEach(async (to, from) => {
  if (!isApk) return
  if (from.path !== '/floorplan' || to.path !== '/map') return
  if (!diveExit.value) {
    startDiveExit()
    await new Promise((r) => setTimeout(r, DIVE_CONFIG.backward.exitMs))
  }
  startDive('floorplan')
  // 兜底：地图页未挂载/未消费信号时自动收尾，避免暗角常驻
  clearTimeout(diveBackTimer)
  diveBackTimer = setTimeout(() => endDive(), DIVE_CONFIG.backward.durationMs + DIVE_CONFIG.backward.exitMs + 300)
})

// 启动时先应用本地缓存外观（防闪烁），已登录刷新时再异步对齐后端权威值。
onMounted(() => {
  startOrientationWatch()
  loadAppearanceFromCache()
  restoreTheme()
  restoreTemplates()
  // 前端有新构建时自动整页刷新，避免 APK 长期停留在旧页面。
  startFrontendUpdateGuard()
})

// ============== APK 双指捏合/张开水势 → 全屏切换 ==============
// 监听 window 捕获阶段的 touch 事件，而不是 main 上的 pointer 事件：
// 户型图画布、仪表盘卡片内部会 stopPropagation，且页面滚动会让浏览器发出
// pointercancel，冒泡到 main 的 pointer 逻辑经常收不到第二个手指，手势失效。
let touchStartDist = 0
let pinching = false
let lastSwitchAt = 0
const MIN_SWITCH_INTERVAL = 600  // ms，防止快速抖动

function twoFingerDist(touches) {
  const [a, b] = touches
  return Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY)
}

function onPinchStart(e) {
  if (!isApk || !gestureFsAllowed.value) return
  if (e.touches.length === 2) {
    touchStartDist = twoFingerDist(e.touches)
    pinching = true
  }
}

function onPinchMove(e) {
  if (!isApk || !gestureFsAllowed.value || !pinching) return
  if (e.touches.length !== 2 || !touchStartDist) return
  // 双指期间屏蔽页面滚动/缩放，避免手势被浏览器接管后中断
  e.preventDefault()
  const now = Date.now()
  if (now - lastSwitchAt < MIN_SWITCH_INTERVAL) return
  const ratio = twoFingerDist(e.touches) / touchStartDist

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

function onPinchEnd(e) {
  if (e.touches.length < 2) { pinching = false; touchStartDist = 0 }
}

onMounted(() => {
  window.addEventListener('touchstart', onPinchStart, { capture: true, passive: true })
  window.addEventListener('touchmove', onPinchMove, { capture: true, passive: false })
  window.addEventListener('touchend', onPinchEnd, { capture: true, passive: true })
  window.addEventListener('touchcancel', onPinchEnd, { capture: true, passive: true })
})

// 换页时清掉手势残留；离开首页/户型图则退出全屏，
// 否则在 APK 上会停在没有捏合退出入口的页面里（地图页已不接手势）。
// 同时统一清掉「生活概览」残留的 hc-fit-view 类（body overflow:hidden），
// 防止切到其他页面后文档级滚动失效、内容被底栏遮挡。
watch(() => route.name, (name) => {
  pinching = false
  touchStartDist = 0
  if (isApk && !gestureFsPages.includes(String(name)) && ui.immersive) exitFullscreen()
  if (isApk) {
    document.body.classList.remove('hc-fit-view')
    document.documentElement.classList.remove('hc-fit-view')
  }
})

onBeforeUnmount(() => {
  clearTimeout(fsHintTimer)
  document.body.classList.remove('hc-no-bottombar')
  window.removeEventListener('touchstart', onPinchStart, { capture: true })
  window.removeEventListener('touchmove', onPinchMove, { capture: true })
  window.removeEventListener('touchend', onPinchEnd, { capture: true })
  window.removeEventListener('touchcancel', onPinchEnd, { capture: true })
})
</script>

<style>
/* 全屏退出提示动画 */
.fs-hint-enter-active, .fs-hint-leave-active { transition: opacity .25s ease, transform .25s ease; }
.fs-hint-enter-from { opacity: 0; transform: translate(-50%, -8px); }
.fs-hint-leave-to { opacity: 0; transform: translate(-50%, -8px); }

/* ========== APK 俯冲转场 ========== */
/* 俯冲转场全局遮罩（跨路由连续）：参数与原型 .dive-overlay 完全一致。
   逐帧数值由 HomeMap 的 rAF 写入 store.diveOverlay，这里只负责渲染。 */
.dive-veil {
  position: fixed;
  inset: 0;
  z-index: 60;                 /* 高于内容与底栏，低于弹窗（z-90+） */
  pointer-events: none;
  opacity: 0;
  will-change: opacity;
  background: radial-gradient(130% 95% at 50% 26%, transparent 42%, rgba(10,10,14,.42) 100%);
}
.dive-veil::after {
  content: '';
  position: absolute;
  inset: 0;
  opacity: var(--streak, 0);
  background: repeating-linear-gradient(0deg, transparent 0 7px, rgba(10,10,14,.05) 7px 9px);
}

/* 俯冲舞台：仅用于反向换页握手，整块暗场随地图淡入退场。正向俯冲不使用（无黑场）。 */
.dive-stage {
  position: fixed;
  inset: 0;
  z-index: 58;                 /* 内容与底栏之上、暗角速度线之下 */
  pointer-events: none;
  background: #0b0b0f;
  will-change: opacity;
}
</style>
