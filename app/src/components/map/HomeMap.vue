<template>
  <div class="flex flex-col h-full">
    <!-- 工具条：桌面端与卡片内嵌保持原有排布；全幅页移动端收进地图上的悬浮胶囊，避免顶部留白条 -->
    <div class="items-center justify-between mb-3" :class="flat ? 'hidden md:flex' : 'flex'">
      <div class="flex items-center gap-2 min-w-0">
        <span class="material-symbols-outlined text-primary text-xl">map</span>
        <h3 class="font-headline font-semibold text-on-background text-base truncate">{{ title }}</h3>
      </div>
      <div class="flex items-center gap-2">
        <slot name="actions">
          <MapActions
            variant="toolbar"
            :locating="locating"
            :route-open="routePanel"
            :track-open="trackPanel"
            @route="toggleRoutePanel"
            @track="toggleTrackPanel"
            @fit="fitView"
            @locate="refreshLocation"
          />
        </slot>
      </div>
    </div>

    <!-- 未配置 Key 引导 -->
    <div v-if="!configured" class="flex-1 min-h-[260px] flex flex-col items-center justify-center text-center gap-3 rounded-xl bg-surface border border-dashed border-border">
      <span class="material-symbols-outlined text-4xl text-faint">map</span>
      <div>
        <p class="text-on-surface text-sm font-medium">尚未配置高德地图 Key</p>
        <p class="text-muted text-xs mt-1 max-w-[280px]">请在「设置 → 高德地图」中填入你的高德 Web 端 Key，即可查看家的范围、家人位置并刷新定位。</p>
      </div>
      <router-link to="/settings" class="px-4 py-2 rounded-xl bg-primary hover:bg-primary-hover text-on-primary text-xs font-semibold transition-colors">
        前往设置
      </router-link>
    </div>

    <!-- 地图容器 -->
    <div v-show="configured" class="map-shell w-full overflow-hidden relative bg-surface"
      :class="flat ? '' : 'rounded-xl'"
      :style="{ height: height === 'flex' ? undefined : height, flex: height === 'flex' ? '1 1 auto' : undefined, minHeight: height === 'flex' ? 0 : undefined, opacity: diveShellOpacity }">
      <!-- 俯冲转场：直接作用在地图容器的 3D 变换（暗角/速度线已上提到 App 根节点，跨路由连续） -->
      <div ref="mapEl" class="w-full h-full" :style="diveTransformStyle"></div>
      <!-- 家图标独立层：俯冲时与地图 3D 变换解耦，保证图标不被地图 scale 拉伸 -->
      <div ref="diveIconLayer" class="dive-icon-layer"></div>

      <!-- 全幅页移动端：标题与定位状态悬浮在地图左上，替代顶部工具条（不占布局高度） -->
      <div
        v-if="flat"
        class="md:hidden absolute left-3 z-[5] flex flex-col items-start gap-1.5 max-w-[82%]"
        :style="{ top: 'calc(0.75rem + var(--sai-top, 0px))' }"
      >
        <div class="rounded-full bg-surface/92 backdrop-blur border border-border shadow-sm px-3 h-8 flex items-center gap-1.5">
          <span class="material-symbols-outlined text-primary text-[16px]">map</span>
          <span class="font-headline text-[13px] font-semibold text-on-background">{{ title }}</span>
        </div>
        <div class="max-w-full rounded-full bg-surface/85 backdrop-blur px-2.5 h-6 flex items-center gap-1 text-[10px] font-body">
          <span class="material-symbols-outlined text-[13px]" :class="statusOk ? 'text-success' : 'text-muted'">{{ statusIcon }}</span>
          <span class="text-muted truncate">{{ statusText }}</span>
        </div>
      </div>

      <!-- 路线规划面板：浮在地图上方。起点=我的位置（未定位自动定位），终点=家（默认）或地图点选；
           驾车/骑行/公交/步行四种方式，经高德 JS 插件画线并展示距离与耗时 -->
      <div v-if="configured && routePanel"
        class="absolute left-3 right-3 top-3 z-10 rounded-xl bg-surface-alt/95 backdrop-blur-md border border-border shadow-lg p-3">
        <div class="flex items-center gap-2 mb-2">
          <span class="material-symbols-outlined text-primary text-lg">route</span>
          <p class="flex-1 text-sm font-semibold text-on-surface">路线规划</p>
          <button @click="toggleRoutePanel" class="w-10 h-10 rounded-lg flex items-center justify-center text-muted hover:text-on-surface hover:bg-primary/10 transition-colors" title="收起">
            <span class="material-symbols-outlined text-lg">close</span>
          </button>
        </div>
        <div class="flex items-center gap-1.5 mb-2 flex-wrap">
          <button v-for="m in routeModes" :key="m.key" @click="setRouteMode(m.key)"
            class="h-9 px-2.5 rounded-lg text-xs flex items-center gap-1 border transition-colors"
            :class="routeMode === m.key ? 'bg-primary text-on-primary border-primary font-semibold' : 'bg-surface border-border text-muted hover:text-on-surface'">
            <span class="material-symbols-outlined text-base">{{ m.icon }}</span>{{ m.label }}
          </button>
        </div>
        <div class="flex items-center gap-1.5 text-xs text-muted mb-2 min-w-0">
          <span class="material-symbols-outlined text-base text-primary shrink-0">trip_origin</span>
          <span class="shrink-0">我的位置</span>
          <button @click="togglePickEnd" class="w-7 h-7 rounded-lg flex items-center justify-center shrink-0 transition-colors"
            :class="pickEnd ? 'text-primary bg-primary/10' : 'text-muted hover:text-on-surface hover:bg-primary/10'"
            :title="pickEnd ? '取消选点' : '在地图上点选终点'">
            <span class="material-symbols-outlined text-base">{{ pickEnd ? 'close' : 'adjust' }}</span>
          </button>
          <span class="material-symbols-outlined text-base text-amber-500 shrink-0">place</span>
          <button @click="resetEnd" class="min-w-0 truncate hover:text-on-surface transition-colors"
            :title="endPt ? '点击恢复终点为家' : '终点'">
            {{ endPt ? '地图选点（点此恢复为家）' : (homeZone?.name || '家') }}
          </button>
        </div>
        <button @click="planRoute" :disabled="routeLoading || pickEnd"
          class="w-full h-10 rounded-lg bg-primary hover:bg-primary-hover text-on-primary text-sm font-semibold transition-colors flex items-center justify-center gap-1.5 disabled:opacity-60">
          <span v-if="routeLoading" class="w-4 h-4 border-2 border-on-primary/40 border-t-on-primary rounded-full animate-spin"></span>
          <span v-else class="material-symbols-outlined text-base">navigation</span>
          {{ pickEnd ? '在地图上点击选择终点' : (routeLoading ? '规划中…' : '重新规划') }}
        </button>
        <p v-if="routeSummary" class="text-xs text-on-surface font-medium mt-2">{{ routeSummary }}</p>
        <p v-if="routeError" class="text-xs text-error mt-2 break-words">{{ routeError }}</p>
      </div>

      <!-- 轨迹回放面板：选人员+时间范围生成轨迹线；播放/暂停/快进/进度拖动/倍速；
           人员图标沿轨迹平滑移动（rAF 时间轴插值），采样点标注时间戳 -->
      <div v-if="configured && trackPanel && mapStatus === 'ready'"
        class="absolute left-3 right-3 top-3 z-10 rounded-xl bg-surface-alt/95 backdrop-blur-md border border-border shadow-lg p-3">
        <div class="flex items-center gap-2 mb-2">
          <span class="material-symbols-outlined text-primary text-lg">timeline</span>
          <p class="flex-1 text-sm font-semibold text-on-surface">轨迹回放</p>
          <button @click="toggleTrackPanel" class="w-10 h-10 rounded-lg flex items-center justify-center text-muted hover:text-on-surface hover:bg-primary/10 transition-colors" title="收起">
            <span class="material-symbols-outlined text-lg">close</span>
          </button>
        </div>
        <div class="flex items-center gap-2 flex-wrap mb-2">
          <label class="flex items-center gap-1 text-xs text-muted min-w-0">
            <span class="material-symbols-outlined text-base text-primary shrink-0">person</span>
            <select v-model="trackPerson" class="track-sel" :disabled="trackLoading">
              <option v-for="p in markers" :key="p.entity_id" :value="p.entity_id">{{ p.name }}</option>
            </select>
          </label>
          <label class="flex items-center gap-1 text-xs text-muted flex-wrap">
            <span class="material-symbols-outlined text-base text-primary shrink-0">schedule</span>
            <input type="datetime-local" v-model="trackStartInput" class="track-sel" :disabled="trackLoading">
            <span class="text-faint">~</span>
            <input type="datetime-local" v-model="trackEndInput" class="track-sel" :disabled="trackLoading">
          </label>
        </div>
        <button @click="genTrack" :disabled="trackLoading || !trackPerson"
          class="w-full h-10 rounded-lg bg-primary hover:bg-primary-hover text-on-primary text-sm font-semibold transition-colors flex items-center justify-center gap-1.5 disabled:opacity-60">
          <span v-if="trackLoading" class="w-4 h-4 border-2 border-on-primary/40 border-t-on-primary rounded-full animate-spin"></span>
          <span v-else class="material-symbols-outlined text-base">route</span>
          {{ trackLoading ? '加载轨迹中…' : '生成轨迹' }}
        </button>
        <p v-if="trackError" class="text-xs text-error mt-2 break-words">{{ trackError }}</p>

        <!-- 播放控制（生成轨迹后可用） -->
        <div v-if="trackPoints.length" class="mt-2">
          <div class="flex items-center gap-1.5 mb-1.5">
            <button @click="togglePlayback" class="track-ctl" :title="trackPlaying ? '暂停' : '播放'">
              <span class="material-symbols-outlined text-base">{{ trackPlaying ? 'pause' : 'play_arrow' }}</span>
            </button>
            <button @click="skipForward" class="track-ctl" title="快进 10%">
              <span class="material-symbols-outlined text-base">fast_forward</span>
            </button>
            <label class="flex items-center gap-1 text-xs text-muted ml-1">
              <span>倍速</span>
              <select v-model.number="trackSpeed" class="track-sel">
                <option v-for="s in trackSpeeds" :key="s" :value="s">{{ s }}x</option>
              </select>
            </label>
            <span class="ml-auto text-xs font-body text-muted tabular-nums">{{ trackNowLabel }}</span>
          </div>
          <input type="range" min="0" max="1000" :value="trackSlider" @input="onSeek" class="w-full track-range" aria-label="回放进度">
          <p class="text-[11px] text-muted mt-1">{{ trackPoints.length }} 个定位点 · {{ fmtTrackTime(trackFrom) }} ~ {{ fmtTrackTime(trackTo) }}</p>
        </div>
      </div>

      <div v-if="mapStatus !== 'ready'" class="absolute inset-0 bg-surface/80 backdrop-blur-sm flex items-center justify-center text-sm font-body text-muted p-6">
        <span v-if="mapStatus === 'loading'" class="flex items-center gap-2">
          <span class="w-4 h-4 border-2 border-primary/30 border-t-primary rounded-full animate-spin"></span> 地图加载中…
        </span>
        <div v-else-if="mapStatus === 'error'" class="flex flex-col items-center gap-3 text-center">
          <span class="material-symbols-outlined text-3xl text-error">map</span>
          <span class="text-error break-words max-w-[320px]">{{ mapError }}</span>
          <div class="flex items-center gap-2">
            <button
              class="px-3.5 py-1.5 rounded-lg bg-primary text-on-primary text-xs font-semibold"
              @click="retryMap"
            >重试</button>
            <router-link
              to="/settings"
              class="px-3.5 py-1.5 rounded-lg border border-border text-xs text-muted"
            >检查地图 Key</router-link>
          </div>
        </div>
      </div>
    </div>

    <!-- 状态栏：桌面端与卡片内嵌保持原样（全幅页移动端已并入地图左上悬浮胶囊） -->
    <div class="items-center gap-2 mt-3 text-xs font-body" :class="flat ? 'hidden md:flex' : 'flex'">
      <span class="material-symbols-outlined text-base" :class="statusOk ? 'text-success' : 'text-muted'">{{ statusIcon }}</span>
      <span class="text-muted min-w-0 break-words">{{ statusText }}</span>
    </div>

    <!-- 底部操作条（仅全幅地图页 · 移动端）：贴底承接标签栏，无留白；
         两个次级操作收成 40px 图标键，主动作占满剩余宽度，落在拇指区 -->
    <div v-if="flat" class="md:hidden shrink-0 bg-surface border-t border-border flex items-center gap-2 px-3 py-2">
      <MapActions
        variant="dock"
        :locating="locating"
        :route-open="routePanel"
        :track-open="trackPanel"
        @route="toggleRoutePanel"
        @track="toggleTrackPanel"
        @fit="fitView"
        @locate="refreshLocation"
      />
    </div>
  </div>
</template>

<script setup>
import { ref, computed, watch, onMounted, onUnmounted, onActivated } from 'vue'
import { useRouter } from 'vue-router'
import api from '@/api'
import { store, startDive, endDive, diveActive, diveFrom, setDiveOverlay, setDiveStage, deviceAssoc, refreshEntities, requestEntityRefresh } from '@/store'
import { DIVE_CONFIG, forwardFrame, backwardFrame, progressOf, cameraTransform, iconTransform } from '@/utils/diveTimeline'
import { loadAMap } from '@/utils/amap'
import { getPrefs } from '@/utils/prefs'
import { isApk } from '@/utils/serverConfig'
import { isCapDevice, locateOnly, syncCurrentLocation, locErrorMessage } from '@/utils/location'
import { wgs84ToGcj02 } from '@/utils/gcj02'
import { getDeviceId } from '@/utils/device'
import { usePersonMarkers, useZones, useEntities } from '@/composables/useLive'
import { samplePositionAt, progressAt, timeAtProgress, fmtTrackTime, toLocalInputValue, fromLocalInputValue } from '@/utils/track'
import MapActions from './MapActions.vue'

const router = useRouter()

// HA / 浏览器定位都是 WGS-84，放置到高德时转换为 GCJ-02。
const gcjPt = (lng, lat) => { const p = wgs84ToGcj02(lng, lat); return [p.lng, p.lat] }

const props = defineProps({
  title: { type: String, default: '地图定位' },
  height: { type: String, default: '320px' },
  // flat：去掉容器圆角（全幅页面用，圆角会切掉贴边的地图四角）
  flat: { type: Boolean, default: false },
})

const markers = usePersonMarkers()
const zones = useZones()
const { ensureLoaded } = useEntities()
const mapEl = ref(null)

// ========== 「本机」自我识别 ==========
// 此前地图上的「我」是一个前端临时画的蓝点（updateMyMarker），与 HA 里本设备的
// device_tracker 实体完全脱节：初始永远「等待定位」，点一次就多画一个点，且永远
// 匹配不到用户上传的头像。这里用后端设备关联结果（deviceAssoc.deviceMap[DevID]）
// 找到本机在 HA 里的 device_tracker 实体 ID，再从 markers 里取出它——它经
// usePersonMarkers 的 avatarForEntity 关联过用户头像，于是头像/位置「一屏一致」。
const selfTrackerEntityId = computed(() => {
  const devId = getDeviceId()
  return deviceAssoc.deviceMap[devId] || ''
})
// 本机对应的位置标记（含头像），没有关联到时为 null。
const selfMarker = computed(() =>
  selfTrackerEntityId.value ? markers.value.find((m) => m.entity_id === selfTrackerEntityId.value) || null : null,
)

const cfg = ref({ amap_key: '' })
const configured = computed(() => !!cfg.value.amap_key)

const mapStatus = ref('idle')
const mapError = ref('')
const locating = ref(false)

const statusText = ref('等待定位')
const statusOk = ref(true)
const statusIcon = computed(() => (statusOk.value ? 'location_on' : 'location_off'))

let map = null
let personMarks = [] // 成员标记
let homeMark = null // 家的标记
let circles = [] // 家的范围圆
let myMarker = null
const personMarkMap = new Map() // entity_id -> marker，用于增量更新
let firstFitDone = false // 首次有数据后自动 fitView 一次，之后不再自动重置缩放

async function loadConfig() {
  try {
    const { data } = await getPrefs()
    let mc = {}
    if (data?.map_config) { try { mc = JSON.parse(data.map_config) } catch {} }
    cfg.value = {
      amap_key: (mc.amap_key || '').trim(),
    }
  } catch { /* 后端离线静默 */ }
}

// 标记内容里的头像地址来自用户上传的 data URL 或 HA 图片接口，转义后再拼 HTML
const escAttr = (s) => String(s || '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]))

function avatarHTML(mk, isSelf = false) {
  // 优先「关联该实体的用户自定义头像」，其次 HA 实体图片，最后首字母兜底
  const pic = mk.avatar || (mk.picture ? api.pictureUrl(store.activeID, mk.entity_id) : '')
  const initial = (mk.name || '?').slice(0, 1)
  const bg = mk.away ? '#94a3b8' : '#22c55e'
  const img = pic ? `<img src="${escAttr(pic)}" style="position:absolute;inset:0;width:100%;height:100%;object-fit:cover" onerror="this.style.display='none'">` : ''
  // 「本机」：外圈加蓝色高亮环 + 底部小「我」标，一眼认出这台设备就是当前设备。
  const shadow = isSelf
    ? 'box-shadow:0 0 0 3px #6366f1,0 0 0 7px rgba(99,102,241,.28),0 2px 6px rgba(0,0,0,.35)'
    : 'box-shadow:0 2px 6px rgba(0,0,0,.35)'
  const selfTag = isSelf ? '<div style="position:absolute;bottom:-9px;left:50%;transform:translateX(-50%);background:#6366f1;color:#fff;font-size:9px;line-height:1;padding:1px 5px;border-radius:7px;border:1px solid #fff">我</div>' : ''
  return `<div style="width:38px;height:38px;border-radius:50%;overflow:hidden;border:2px solid #fff;background:${bg};${shadow};display:flex;align-items:center;justify-content:center;color:#fff;font-family:sans-serif;font-weight:600;font-size:16px;position:relative">${img}<span style="position:relative;z-index:0">${initial}</span>${selfTag}</div>`
}

const homeZone = computed(() => zones.value.find((z) => z.home) || zones.value[0] || null)

function fitView() {
  if (!map) return
  const all = personMarks.slice()
  if (homeMark) all.push(homeMark)
  if (myMarker) all.push(myMarker)
  if (all.length) { map.setFitView(all, false, [60, 60, 60, 60]); return }
  const hz = homeZone.value
  if (hz) { map.setCenter([hz.lng, hz.lat]); map.setZoom(13) }
}

async function initMap() {
  if (!configured.value || mapStatus.value === 'ready') return
  mapStatus.value = 'loading'
  mapError.value = ''
  try {
    const AMap = await loadAMap(cfg.value.amap_key)
    map = new AMap.Map(mapEl.value, { zoom: 12 })
    new AMap.Scale({ offset: new AMap.Pixel(10, 10) }).addTo(map)
    mapStatus.value = 'ready'
    renderHome()
    renderMarkers()
    fitView()
    // 初始化即主动拉取权威全量实体，直接渲染「当前最新实际位置」：
    // 不再被动等 WS 全量快照分片到达后才逐条刷新标记位置（旧行为显示延迟且可能偏旧）。
    ensureLatestMarkers()
  } catch (e) {
    mapStatus.value = 'error'
    mapError.value = e.message
  }
}

// 加载失败后手动/切页重试：销毁残留地图实例，重新读配置并加载 SDK
async function retryMap() {
  stopTrackPlayback()
  clearTrackLayers()
  if (map) { try { map.destroy() } catch { /* 忽略 */ } }
  map = null
  personMarkMap.forEach((m) => { try { m.remove() } catch { /* 忽略 */ } })
  personMarkMap.clear()
  personMarks = []
  circles.forEach((c) => { try { c.remove() } catch { /* 忽略 */ } })
  circles = []
  homeMark = null
  myMarker = null
  firstFitDone = false
  mapStatus.value = 'idle'
  await loadConfig()
  if (configured.value) initMap()
}

// 家的位置标记 + 范围圆（与 HA zone 一致）。
// 图标 HTML 单独抽常量：真标记与俯冲动画的图标层共用同一份，保证 1:1 视觉一致。
const HOME_MARKER_CONTENT = '<div style="background:#F59E0B;color:#fff;width:32px;height:32px;border-radius:50%;display:flex;align-items:center;justify-content:center;font-size:17px;border:2px solid #fff;box-shadow:0 2px 6px rgba(0,0,0,.3)">🏠</div>'

function renderHome() {
  if (!map || mapStatus.value !== 'ready') return
  circles.forEach((c) => { try { c.remove() } catch {} }); circles = []
  if (homeMark) { try { homeMark.remove() } catch {} homeMark = null }
  const AMap = window.AMap
  zones.value.forEach((z) => {
    const circle = new AMap.Circle({
      center: gcjPt(z.lng, z.lat),
      radius: z.radius || 100,
      strokeColor: z.home ? '#F59E0B' : '#38bdf8',
      strokeWeight: 2,
      strokeOpacity: 0.9,
      strokeStyle: 'dashed',
      fillColor: z.home ? '#F59E0B' : '#38bdf8',
      fillOpacity: 0.08,
    })
    map.add(circle)
    circles.push(circle)
  })
  if (homeZone.value) {
    const m = new AMap.Marker({
      position: gcjPt(homeZone.value.lng, homeZone.value.lat),
      title: homeZone.value.name,
      content: HOME_MARKER_CONTENT,
      anchor: 'bottom-center',
      offset: new AMap.Pixel(0, -2),
    })
    m.on('click', () => {
      statusOk.value = true
      // 兜底取值：zones 刷新瞬间 homeZone 可能短暂为空，不能因此中断后续俯冲跳转
      const hz = homeZone.value
      statusText.value = hz ? `${hz.name}（半径 ${hz.radius} 米）` : ''
      // APK 端：点击家标记 → 真·俯冲转场进入户型图（原型精确复刻）
      if (isApk) diveToFloorplan()
    })
    m.addTo(map)
    homeMark = m
  }
}

function renderMarkers() {
  if (!map || mapStatus.value !== 'ready') return
  const AMap = window.AMap
  const seen = new Set()
  const selfId = selfTrackerEntityId.value
  markers.value.forEach((mk) => {
    const isSelf = mk.entity_id === selfId
    const pos = gcjPt(mk.lng, mk.lat)
    let m = personMarkMap.get(mk.entity_id)
    if (m) {
      // 已存在：只更新位置与外观，不重建（避免标记闪烁）
      m.setPosition(pos)
      m.setContent(avatarHTML(mk, isSelf))
      m.setExtData(mk)
    } else {
      m = new AMap.Marker({
        position: pos,
        title: mk.name,
        content: avatarHTML(mk, isSelf),
        anchor: 'bottom-center',
        offset: new AMap.Pixel(0, -2),
      })
      m.setExtData(mk)
      m.on('click', () => {
        const d = m.getExtData() || mk
        statusOk.value = true
        // 状态文案来自实体 state 解析（personStateInfo），与位置展示逻辑解耦
        statusText.value = `${d.name} · ${d.stateLabel || (d.away ? '离家' : '在家')} · ${d.location}`
      })
      m.addTo(map)
      personMarkMap.set(mk.entity_id, m)
    }
    seen.add(mk.entity_id)
  })
  // 移除不再存在的成员
  for (const [id, m] of personMarkMap) {
    if (!seen.has(id)) {
      try { m.remove() } catch {}
      personMarkMap.delete(id)
    }
  }
  personMarks = Array.from(personMarkMap.values())
}

async function refreshLocation() {
  if (!configured.value) return
  locating.value = true
  statusOk.value = true
  statusText.value = '正在定位并同步…'
  try {
    // 经 HA 官方 mobile_app webhook 上报本机定位，HA 自动绑定到该注册设备的 device_tracker。
    const res = await syncCurrentLocation()
    // 上报后立刻重拉实体：HA 已把坐标写进本设备的 device_tracker，
    // selfMarker（usePersonMarkers）会经 watcher 自动更新为带头像的「本机」标记，
    // 不再像过去那样另画一个脱离实体的临时蓝点（点一次就多一个点）。
    await refreshEntities(store.activeID).catch(() => {})
    // webhook 是 HA 异步处理：POST 返回 200 时 device_tracker 可能还没写入新坐标，
    // 即时重拉常拿到「更新前」的旧值。主通道是 WS 增量（HA 处理后 ~60ms 到达），
    // 但若本机 WS 恰处半开态（收不到增量），标记就会一直停在旧位置——
    // 这里再补一次延迟重拉兜底（requestEntityRefresh 自带合并，不会重复请求）。
    requestEntityRefresh(1500)
    updateMyMarker(res.lat, res.lng, res.name || '当前设备')
    statusOk.value = true
    statusText.value = res.address ? `${res.name} 位置已同步：${res.address}` : `${res.name} 位置已同步`
  } catch (e) {
    statusOk.value = false
    statusText.value = e.message || '位置同步失败（请确认已连接 Home Assistant 并允许定位）'
  } finally {
    locating.value = false
  }
}

// 上报/同步后把镜头聚焦到本机坐标（仅更新 myGCJ 供路线规划作起点，不再创建临时标记）。
// 「本机」的真实标记由 renderMarkers 里的 selfMarker（HA device_tracker 实体）承载，
// 带用户上传的头像，二者不再是两个互相脱节的点。
function updateMyMarker(lat, lng, name) {
  myGCJ = gcjPt(lng, lat) // 同步记录 GCJ-02 坐标，供路线规划作起点
  if (!map) return
  const [gLng, gLat] = myGCJ
  // 只在「本机实体尚未关联/尚未在 markers 里」时，才临时补一个定位点，
  // 一旦 selfMarker 出现就由它接管（避免永久的第二个点）。
  if (selfMarker.value) {
    map.setZoomAndCenter(15, [gLng, gLat])
    return
  }
  const AMap = window.AMap
  if (!myMarker) {
    myMarker = new AMap.Marker({
      position: [gLng, gLat],
      content: '<div style="width:20px;height:20px;border-radius:50%;background:#6366f1;border:3px solid #fff;box-shadow:0 0 0 6px rgba(99,102,241,.25)"></div>',
      anchor: 'center',
    })
    myMarker.addTo(map)
  } else myMarker.setPosition([gLng, gLat])
  myMarker.setLabel({ content: name || '当前设备', direction: 'top' })
  map.setZoomAndCenter(15, [gLng, gLat])
}

// 首次拿到数据后自动 fitView 一次；之后用户手动缩放/拖动不被打断。
// 实时数据更新只增量刷新标记位置，不再重置视图（避免"放大后自动缩小"）。
function maybeFit() {
  if (firstFitDone) return
  if (personMarks.length || homeMark || zones.value.length) {
    fitView()
    firstFitDone = true
  }
}

// 打开/回到地图页时，主动拉一次权威全量实体状态（refreshEntities 带 replace 语义），
// 然后把每个人员标记定位到其「当前最新实际位置」并重绘、按需适配视野。
// 这样地图初始化即渲染最新位置，不依赖 WS 快照分片逐条到达的时序；
// 弱网下 refreshEntities 失败时回退到本地缓存/快照中已有的最新态，不阻塞渲染。
function ensureLatestMarkers() {
  ensureLoaded().then(() => {
    if (!map || mapStatus.value !== 'ready') return
    renderMarkers()
    maybeFit()
  })
}

// ---- 路线规划（驾车/骑行/公交/步行）：高德 JS 插件画线，起点=我的位置，终点=家/地图选点 ----
const routeModes = [
  { key: 'driving', icon: 'directions_car', label: '驾车' },
  { key: 'riding', icon: 'directions_bike', label: '骑行' },
  { key: 'transfer', icon: 'directions_bus', label: '公交' },
  { key: 'walking', icon: 'directions_walk', label: '步行' },
]
const ROUTE_PLUGINS = { driving: 'AMap.Driving', riding: 'AMap.Riding', transfer: 'AMap.Transfer', walking: 'AMap.Walking' }
const routePanel = ref(false)
const routeMode = ref('driving')
const routeLoading = ref(false)
const routeSummary = ref('')
const routeError = ref('')
const pickEnd = ref(false)
const endPt = ref(null) // {lng,lat}（GCJ-02）；null=终点为家
let routePlanner = null
let myGCJ = null // 当前设备位置（GCJ-02），updateMyMarker 时同步
let routeCity = '' // 公交规划用起点城市缓存

// ========== 移动轨迹回放 ==========
// 选择人员 + 时间范围 → 服务端拉取抽稀后的历史定位点 → 画轨迹线 + 时间戳标注点，
// 播放时单个「人员图标」标记经 rAF 在时间轴上线性插值平滑移动（不逐点重建标记，避免卡顿）。
const trackPanel = ref(false)
const trackPerson = ref('')          // 选中人员的 entity_id
const trackStartInput = ref(toLocalInputValue(Date.now() - 86400000))
const trackEndInput = ref(toLocalInputValue(Date.now()))
const trackLoading = ref(false)
const trackError = ref('')
const trackPoints = ref([])          // [{t,lat,lng}]（WGS-84，按 t 升序，服务端已抽稀）
const trackFrom = ref(0)
const trackTo = ref(0)
const trackPlaying = ref(false)
const trackSpeed = ref(5)            // 倍速（1x=整条轨迹 60s 播完）
const trackSlider = ref(0)           // 0~1000 进度
const trackNowLabel = ref('')        // 节流后的当前回放时间文案
const trackSpeeds = [1, 2, 5, 10, 20]
let trackPolyline = null             // 轨迹线
let trackLabelMarkers = []           // 时间戳标注点
let trackMovingMarker = null         // 沿轨迹移动的人员图标
let trackRaf = 0
let trackLastTs = 0
let vTime = 0                        // 当前虚拟回放时间（毫秒）
let labelLast = 0                    // 时间文案节流时间戳

const routeModeLabel = () => routeModes.find((m) => m.key === routeMode.value)?.label || ''

function fmtDist(m) {
  if (m == null) return ''
  return m < 1000 ? `${Math.round(m)} 米` : `${(m / 1000).toFixed(1)} 公里`
}

function fmtDur(s) {
  if (s == null) return ''
  const min = Math.round(s / 60)
  return min < 60 ? `${min} 分钟` : `${Math.floor(min / 60)} 小时 ${min % 60} 分钟`
}

function clearRoute() {
  if (routePlanner) { try { routePlanner.clear() } catch { /* 忽略 */ } }
  routeSummary.value = ''
  routeError.value = ''
}

function toggleRoutePanel() {
  routePanel.value = !routePanel.value
  if (routePanel.value) planRoute()
  else stopPickEnd(false) // 收起时取消选点模式，但保留已选终点
}

function stopPickEnd(clearFlag) {
  if (map) map.off('click', onMapPickEnd)
  pickEnd.value = false
  if (clearFlag) endPt.value = null
}

function onMapPickEnd(e) {
  stopPickEnd(false)
  if (!e?.lnglat) return
  endPt.value = { lng: e.lnglat.getLng(), lat: e.lnglat.getLat() }
  planRoute()
}

function togglePickEnd() {
  if (!map) return
  if (pickEnd.value) { stopPickEnd(false); return }
  pickEnd.value = true
  statusOk.value = true
  statusText.value = '请在地图上点击选择终点'
  map.on('click', onMapPickEnd)
}

function resetEnd() {
  endPt.value = null
  planRoute()
}

// 起点所在城市（公交规划必需）：Geocoder 逆地理取 city，直辖市 city 为空时退回 province。
function routeCityOf(lngLat) {
  if (routeCity) return Promise.resolve(routeCity)
  return new Promise((resolve) => {
    window.AMap.plugin('AMap.Geocoder', () => {
      try {
        new window.AMap.Geocoder().getAddress(lngLat, (status, result) => {
          if (status !== 'complete' || !result?.regeocode) return resolve('')
          const comp = result.regeocode.addressComponent || {}
          let c = comp.city
          if (Array.isArray(c) || !c) c = comp.province || ''
          routeCity = c
          resolve(c)
        })
      } catch { resolve('') }
    })
  })
}

function setRouteMode(key) {
  if (routeMode.value === key) return
  routeMode.value = key
  planRoute()
}

async function planRoute() {
  if (!map || mapStatus.value !== 'ready' || routeLoading.value || pickEnd.value) return
  const AMap = window.AMap
  // 起点：我的位置（未定位则先定位一次）。
  // APP 端原生卫星定位精度高，定位即上报 HA（对齐官方 App，device_tracker 实时更新）；
  // Web 端浏览器定位精度差（Wi-Fi 级常漂出 zone），不上报以免把在家用户误判为离家。
  if (!myGCJ) {
    try {
      const res = isCapDevice() ? await syncCurrentLocation() : await locateOnly()
      updateMyMarker(res.lat, res.lng, res.name || '当前设备')
    } catch (e) {
      routeError.value = '无法获取当前位置：' + locErrorMessage(e)
      return
    }
  }
  // 终点：地图选点（已是 GCJ-02）或家（WGS-84 需转换）
  let endGCJ = null
  if (endPt.value) endGCJ = [endPt.value.lng, endPt.value.lat]
  else if (homeZone.value) endGCJ = gcjPt(homeZone.value.lng, homeZone.value.lat)
  if (!endGCJ) {
    routeError.value = '没有可用的终点（未找到家的位置）'
    return
  }

  routeLoading.value = true
  routeError.value = ''
  routeSummary.value = ''
  clearRoute()
  try {
    const pluginName = ROUTE_PLUGINS[routeMode.value]
    await new Promise((r) => AMap.plugin(pluginName, () => r()))
    const Ctor = AMap[pluginName.split('.')[1]]
    const opts = { map }
    if (routeMode.value === 'transfer') {
      const city = await routeCityOf(myGCJ)
      if (!city) {
        routeError.value = '无法识别起点所在城市，公交规划失败'
        return
      }
      opts.city = city
    }
    routePlanner = new Ctor(opts)
    const o = new AMap.LngLat(myGCJ[0], myGCJ[1])
    const d = new AMap.LngLat(endGCJ[0], endGCJ[1])
    await new Promise((resolve) => {
      routePlanner.search(o, d, (status, result) => {
        if (status !== 'complete' || !result) {
          routeError.value = `${routeModeLabel()}路线规划失败（${result?.info || status}）`
          return resolve()
        }
        const seg = result.routes?.[0] || result.plans?.[0]
        if (!seg) {
          routeError.value = '未找到可用路线'
          return resolve()
        }
        routeSummary.value = `${fmtDist(seg.distance)} · 约 ${fmtDur(seg.time)}`
        statusOk.value = true
        statusText.value = `${routeModeLabel()}路线：${fmtDist(seg.distance)} · 约 ${fmtDur(seg.time)}`
        try { if (seg.bounds || result.bounds) map.setBounds(seg.bounds || result.bounds) } catch { /* 忽略 */ }
        resolve()
      })
    })
  } finally {
    routeLoading.value = false
  }
}

// ---------- 移动轨迹回放 ----------
function trackRate() {
  // 1x = 整条轨迹 60 秒播完；倍速在此之上叠加
  const span = trackTo.value - trackFrom.value
  if (span <= 0) return 0
  return (span / 60000) * trackSpeed.value
}

async function genTrack() {
  if (!trackPerson.value || trackLoading.value) return
  trackError.value = ''
  trackLoading.value = true
  stopTrackPlayback()
  clearTrackLayers()
  trackPoints.value = []
  const startMs = fromLocalInputValue(trackStartInput.value)
  const endMs = fromLocalInputValue(trackEndInput.value)
  try {
    const q = { entity: trackPerson.value, max_points: 1500 }
    if (startMs) q.start = Math.floor(startMs / 1000)
    if (endMs) q.end = Math.floor(endMs / 1000)
    const { data } = await api.track(store.activeID, q)
    const pts = Array.isArray(data?.points) ? data.points : []
    trackPoints.value = pts
    trackFrom.value = data?.from != null ? data.from : (pts.length ? pts[0].t : 0)
    trackTo.value = data?.to != null ? data.to : (pts.length ? pts[pts.length - 1].t : 0)
    vTime = trackFrom.value
    trackSlider.value = 0
    trackNowLabel.value = fmtTrackTime(vTime)
    if (pts.length) drawTrack()
    else trackError.value = '所选时间范围内没有可用的轨迹数据'
  } catch (e) {
    trackError.value = e.message || '轨迹加载失败'
  } finally {
    trackLoading.value = false
  }
}

function trackMarkerContent() {
  const mk = markers.value.find((x) => x.entity_id === trackPerson.value)
  return mk ? avatarHTML(mk, false) : '<div class="track-move-dot"></div>'
}

function drawTrack() {
  const AMap = window.AMap
  clearTrackLayers()
  const pts = trackPoints.value
  if (!pts.length || !map) return
  // 轨迹线（WGS-84 → GCJ-02）。单条 Polyline 承载全部点，避免逐点建对象
  const path = pts.map((p) => gcjPt(p.lng, p.lat))
  trackPolyline = new AMap.Polyline({
    map,
    path,
    strokeColor: '#6366f1',
    strokeWeight: 4,
    strokeOpacity: 0.9,
    lineJoin: 'round',
    lineCap: 'round',
  })
  // 时间戳标注点：至多 12 个采样点，避免点过多导致渲染卡顿与视觉杂乱
  const labelStep = Math.max(1, Math.floor(pts.length / 12))
  for (let i = 0; i < pts.length; i += labelStep) {
    const p = pts[i]
    const m = new AMap.Marker({
      position: gcjPt(p.lng, p.lat),
      content: `<div class="track-tst">${fmtTrackTime(p.t).slice(6)}</div>`,
      offset: new AMap.Pixel(8, -8),
    })
    m.addTo(map)
    trackLabelMarkers.push(m)
  }
  // 沿轨迹移动的人员图标（单个标记，rAF 平滑位移）
  trackMovingMarker = new AMap.Marker({
    position: path[0],
    content: trackMarkerContent(),
    anchor: 'bottom-center',
    offset: new AMap.Pixel(0, -2),
    zIndex: 200,
  })
  trackMovingMarker.addTo(map)
  // 视野适配到轨迹范围
  if (path.length > 1) { try { map.setFitView([trackPolyline], false, [60, 60, 60, 60]) } catch { /* 忽略 */ } }
}

function clearTrackLayers() {
  if (trackPolyline) { try { trackPolyline.setMap(null) } catch { /* 忽略 */ } trackPolyline = null }
  trackLabelMarkers.forEach((m) => { try { m.setMap(null) } catch { /* 忽略 */ } })
  trackLabelMarkers = []
  if (trackMovingMarker) { try { trackMovingMarker.setMap(null) } catch { /* 忽略 */ } trackMovingMarker = null }
}

function stopTrackPlayback() {
  trackPlaying.value = false
  try { cancelAnimationFrame(trackRaf) } catch { /* 忽略 */ }
  trackRaf = 0
}

function updateTrackMarker(eos = false) {
  const pos = samplePositionAt(trackPoints.value, vTime)
  if (pos && trackMovingMarker) {
    try { trackMovingMarker.setPosition(gcjPt(pos.lng, pos.lat)) } catch { /* 忽略 */ }
  }
  trackSlider.value = Math.round(progressAt(trackPoints.value, vTime) * 1000)
  // 时间文案最多 5 次/秒更新，避免每帧触发响应式重渲染
  const t = typeof performance !== 'undefined' ? performance.now() : 0
  if (eos || t - labelLast > 200) {
    labelLast = t
    trackNowLabel.value = fmtTrackTime(vTime)
  }
}

function trackTick(now) {
  if (!trackPlaying.value) return
  const dt = now - trackLastTs
  trackLastTs = now
  vTime += dt * trackRate()
  if (vTime >= trackTo.value) {
    vTime = trackTo.value
    updateTrackMarker(true)
    trackPlaying.value = false
    return
  }
  updateTrackMarker(false)
  trackRaf = requestAnimationFrame(trackTick)
}

function startPlayback() {
  if (!trackPoints.value.length) return
  if (vTime >= trackTo.value) vTime = trackFrom.value // 播完再点播放：从头重播
  trackPlaying.value = true
  trackLastTs = performance.now()
  try { cancelAnimationFrame(trackRaf) } catch { /* 忽略 */ }
  trackRaf = requestAnimationFrame(trackTick)
}

function togglePlayback() {
  if (!trackPoints.value.length) return
  if (trackPlaying.value) stopTrackPlayback()
  else startPlayback()
}

// 快进：向后跳过轨迹时长的 10%
function skipForward() {
  if (!trackPoints.value.length) return
  const span = trackTo.value - trackFrom.value
  if (span <= 0) return
  vTime = Math.min(trackTo.value, vTime + span * 0.1)
  updateTrackMarker(true)
}

// 进度拖动：按进度定位回放时间
function onSeek(e) {
  if (!trackPoints.value.length) return
  const p = Number(e.target.value) / 1000
  vTime = timeAtProgress(trackPoints.value, p)
  trackSlider.value = Number(e.target.value)
  updateTrackMarker(true)
}

function toggleTrackPanel() {
  trackPanel.value = !trackPanel.value
  if (!trackPanel.value) { stopTrackPlayback(); clearTrackLayers() }
}

const stopA = watch(markers, () => { renderMarkers(); maybeFit() }, { deep: true })
const stopB = watch(zones, () => { renderHome(); maybeFit() }, { deep: true })

// 容器尺寸变化（页面实测高度 / 旋转屏 / 安全区变化）后让高德重算尺寸，否则会留白边
function onWinResize() {
  try { map?.resize?.() } catch { /* 未初始化或已销毁 */ }
}

onUnmounted(() => {
  stopA(); stopB()
  window.removeEventListener('resize', onWinResize)
  stopTrackPlayback()
  clearTrackLayers()
  if (myMarker) { try { myMarker.remove() } catch {} }
  if (homeMark) { try { homeMark.remove() } catch {} }
  personMarkMap.forEach((m) => { try { m.remove() } catch {} })
  personMarkMap.clear()
  personMarks = []
  circles.forEach((c) => { try { c.remove() } catch {} })
  if (map) { try { map.destroy() } catch {} }
  map = null; homeMark = null; circles = []; myMarker = null; firstFitDone = false
})

onMounted(async () => {
  window.addEventListener('resize', onWinResize)
  await loadConfig()
  if (configured.value) initMap()
})

// keep-alive 缓存的页面重新激活：失败态自动重试一次；已就绪则通知地图重算尺寸
onActivated(() => {
  if (configured.value && mapStatus.value === 'error') { retryMap(); return }
  try { map?.resize?.() } catch { /* 忽略 */ }
  // 回到地图页同样直接刷新为最新实际位置（SPA 内切页不触发 visibilitychange，需在此补拉）
  if (configured.value && mapStatus.value === 'ready') ensureLatestMarkers()
  // 从户型图返回：播放反向飞回（原型 diveBackToMap）
  maybePlayDiveBack()
})

// ========== APK 3D 斜飞俯冲转场 ==========
// 所有时长/阈值/曲线都来自 @/utils/diveTimeline，这里只把数值写到 style 上，禁止二次造曲线：
//   正向 1100ms：地图绕家图标 perspective(1000px) rotateX(0→48°) rotateZ(0→-6°) scale(1→5.5)，
//                easeInCubic 越飞越快；家图标就地 1×→10× 胀满画面；82% 处路由跳转，
//                户型图以家图标为原点、从 1.18× + 8° 倾角落定到 1×（198ms），全程无暗场。
//   反向 900ms：整条时间轴反播，地图从 5.5× / 48° 收回。
// 图标用独立图层（不是地图容器子节点）：地图 scale 不会拉伸图标。
const diveState = ref({ active: false, direction: 'forward', _navigated: false })
const diveTransformStyle = ref({})
const diveShellOpacity = ref(1)
const diveIconLayer = ref(null)
let diveRaf = 0
let diveIcon = null   // { el, wrapper }
let diveOriginPct = { x: 50, y: 40 }   // 相机/户型图的 transform-origin（家图标在地图容器内的百分比）
let diveOriginPx = { x: 0, y: 0 }      // 家图标在视口中的像素中心（户型图入场用）

// 以家图标为镜头锚点：地图绕它倒下、放大，户型图也从这里推开
function computeStageGeo() {
  const shell = mapEl.value?.parentElement
  if (!shell) return
  const rect = shell.getBoundingClientRect()
  const iconRect = diveIcon ? diveIcon.el.getBoundingClientRect() : null
  const cx = iconRect ? iconRect.left + iconRect.width / 2 : rect.left + rect.width / 2
  const cy = iconRect ? iconRect.top + iconRect.height / 2 : rect.top + rect.height / 2
  diveOriginPx = { x: cx, y: cy }
  diveOriginPct = {
    x: rect.width ? ((cx - rect.left) / rect.width) * 100 : 50,
    y: rect.height ? ((cy - rect.top) / rect.height) * 100 : 50,
  }
}

function mountDiveIcon() {
  const shell = mapEl.value?.parentElement
  if (!shell || !diveIconLayer.value) return null
  let wrapper = null
  try {
    wrapper = typeof homeMark?.getContainer === 'function' ? homeMark.getContainer() : null
  } catch { wrapper = null }
  if (!wrapper) return null
  const shellRect = shell.getBoundingClientRect()
  const rect = wrapper.getBoundingClientRect()
  if (!rect.width || !rect.height) return null
  const el = document.createElement('div')
  el.innerHTML = HOME_MARKER_CONTENT
  el.style.cssText = [
    'position:absolute',
    `left:${rect.left - shellRect.left + rect.width / 2}px`,
    `top:${rect.top - shellRect.top + rect.height / 2}px`,
    'transform:translate(-50%,-50%)',
    'transform-origin:center center',
    'pointer-events:none',
    'will-change:transform',
    'z-index:66',
  ].join(';')
  diveIconLayer.value.appendChild(el)
  // 真标记隐藏（不是删除），转场结束还原，避免 AMap 重建标记引发闪烁
  try { wrapper.style.visibility = 'hidden' } catch {}
  return { el, wrapper }
}

function unmountDiveIcon() {
  if (!diveIcon) return
  try { diveIcon.el.remove() } catch {}
  try { diveIcon.wrapper.style.visibility = '' } catch {}
  diveIcon = null
}

function applyDiveCamera(frame) {
  diveTransformStyle.value = {
    transform: cameraTransform(frame.camera),
    // 绕家图标倒下 / 放大：镜头锚点就是房子本身
    transformOrigin: `${diveOriginPct.x.toFixed(2)}% ${diveOriginPct.y.toFixed(2)}%`,
    willChange: 'transform',
    transition: 'none',
  }
}

function writeDiveFrame(frame) {
  applyDiveCamera(frame)
  if (diveIcon) {
    diveIcon.el.style.transform = iconTransform(frame.icon)
  }
  setDiveOverlay(+frame.overlay.opacity.toFixed(3), +frame.overlay.streak.toFixed(3))
  // 舞台：正向不启用（opacity/hole 恒为 0）；反向用于换页握手。x/y 顺带记录家图标位置，
  // 供户型图入场时设置 transform-origin。
  const stage = frame.stage
  setDiveStage({
    opacity: +stage.opacity.toFixed(3),
    hole: +stage.hole.toFixed(3),
    x: diveOriginPx.x,
    y: diveOriginPx.y,
  })
}

function resetDiveVisuals() {
  diveTransformStyle.value = {}
  diveShellOpacity.value = 1
  unmountDiveIcon()
  setDiveOverlay(0, 0)
  diveState.value.active = false
  diveRaf = 0
}

// 正向：点击家标记 → 地图俯冲到 55% 时进入户型图
function diveToFloorplan() {
  if (!isApk || diveState.value.active) return
  if (!homeMark) return
  try { cancelAnimationFrame(diveRaf) } catch {}
  unmountDiveIcon()
  diveState.value.active = true
  diveState.value.direction = 'forward'
  diveState.value._navigated = false
  diveIcon = mountDiveIcon()
  computeStageGeo()
  diveShellOpacity.value = 1

  const cfg = DIVE_CONFIG.forward
  const startedAt = performance.now()
  const frame = (now) => {
    const p = progressOf(startedAt, now, cfg.durationMs)
    const f = forwardFrame(p)
    writeDiveFrame(f)

    // 55%：户型图开始淡入的时刻 → 路由跳转（户型图组件自己接管入场动画）
    if (p >= cfg.jumpAt && !diveState.value._navigated) {
      diveState.value._navigated = true
      startDive('map')
      router.push('/floorplan')
    }
    if (p < 1) { diveRaf = requestAnimationFrame(frame); return }
    resetDiveVisuals()
    diveState.value._navigated = false
    endDive()
  }
  diveRaf = requestAnimationFrame(frame)
}

// 反向：从户型图返回地图时由 onActivated 消费 diveActive 信号
function diveBackToMap() {
  if (!isApk) return
  // 可抢占：用户可能在正向俯冲未播完时就按了返回
  try { cancelAnimationFrame(diveRaf) } catch {}
  unmountDiveIcon()
  diveState.value.active = true
  diveState.value.direction = 'backward'
  diveIcon = mountDiveIcon()
  computeStageGeo()
  // 原型：反向开始时地图不可见，0–50% 淡入
  diveShellOpacity.value = 0

  const cfg = DIVE_CONFIG.backward
  const startedAt = performance.now()
  const frame = (now) => {
    const p = progressOf(startedAt, now, cfg.durationMs)
    const f = backwardFrame(p)
    writeDiveFrame(f)
    diveShellOpacity.value = f.map.opacity
    if (p < 1) { diveRaf = requestAnimationFrame(frame); return }
    resetDiveVisuals()
    endDive()
  }
  diveRaf = requestAnimationFrame(frame)
}

// keep-alive 重新激活时消费「从户型图返回」信号；地图未就绪则直接收尾，避免暗角常驻
function maybePlayDiveBack() {
  if (!isApk || !diveActive.value || diveFrom.value !== 'floorplan') return
  if (mapStatus.value !== 'ready' || !homeMark) { endDive(); return }
  diveBackToMap()
}
</script>

<style scoped>
/* 隐藏高德 SDK 注入的「高德地图」Logo 文字（按需求完全隐藏）。 */
.map-shell :deep(.amap-logo) {
  display: none !important;
}
/* 版权标识压低层级并缩小淡化，保留但不干扰内容。 */
.map-shell :deep(.amap-copyright) {
  z-index: 10 !important;
  opacity: 0.45;
  font-size: 10px !important;
}

/* ========== 俯冲转场图标层 ========== */
/* 独立于地图 3D 变换的图标层：与原型的 .map-markers 同构。
   不做 transition/animation，全部由 rAF 逐帧写 transform，避免与时间轴抢帧。 */
.dive-icon-layer {
  position: absolute;
  inset: 0;
  pointer-events: none;
  /* 高于全局舞台(58)与暗角(60)：俯冲后段世界压暗时，房子图标仍浮在最上层 */
  z-index: 65;
  overflow: hidden;
}

/* ========== 轨迹回放面板控件 ========== */
.track-sel {
  height: 30px;
  padding: 0 8px;
  border-radius: 8px;
  background: rgb(var(--c-surface));
  border: 1px solid rgb(var(--c-border));
  color: rgb(var(--c-on-surface));
  font-size: 12px;
  font-family: var(--font-body);
  max-width: 160px;
}
.track-sel:disabled { opacity: .6; }
.track-ctl {
  width: 34px;
  height: 34px;
  border-radius: 8px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: rgb(var(--c-surface));
  border: 1px solid rgb(var(--c-border));
  color: rgb(var(--c-on-surface));
  transition: background-color .15s ease, color .15s ease;
}
.track-ctl:hover { background: rgb(var(--c-primary) / .1); color: rgb(var(--c-primary)); }
.track-range {
  -webkit-appearance: none;
  appearance: none;
  height: 6px;
  border-radius: 9999px;
  background: rgb(var(--c-border));
  outline: none;
  cursor: pointer;
}
.track-range::-webkit-slider-thumb {
  -webkit-appearance: none;
  appearance: none;
  width: 16px;
  height: 16px;
  border-radius: 50%;
  background: rgb(var(--c-primary));
  border: 2px solid #fff;
  box-shadow: 0 1px 4px rgb(0 0 0 / .3);
  cursor: pointer;
}
.track-range::-moz-range-thumb {
  width: 16px;
  height: 16px;
  border-radius: 50%;
  background: rgb(var(--c-primary));
  border: 2px solid #fff;
  cursor: pointer;
}
/* 时间戳标注点（地图 canvas 外，DOM 内容）：小胶囊，白字半透明底 */
.track-tst {
  background: rgb(var(--c-primary) / .85);
  color: #fff;
  font-size: 10px;
  font-family: var(--font-body);
  line-height: 1;
  padding: 2px 5px;
  border-radius: 7px;
  white-space: nowrap;
  border: 1px solid #fff;
  box-shadow: 0 1px 3px rgb(0 0 0 / .3);
}
/* 无头像时的移动点兜底 */
.track-move-dot {
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: #6366f1;
  border: 3px solid #fff;
  box-shadow: 0 0 0 6px rgb(99 102 241 / .25);
}
</style>