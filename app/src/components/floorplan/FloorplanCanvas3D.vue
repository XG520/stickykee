<!-- 户型图 3D 编辑/展示画布：three.js 动态 import（独立 chunk，不进首屏）。
     - 展示：墙体/地面/房间/家具/设备图标/可布置灯光
     - 编辑：点击选中、拖拽移动家具/设备/墙/房间/灯光、拖拽环形手柄旋转家具、
       画墙/房间/地板、在墙上放门窗、点地放灯、右键菜单、Shift 多选
     - OrbitControls 左键旋转视角；按到可编辑对象时暂停 controls 进入拖拽
     - 已锁定对象不可拖动：在其上左键按住拖动 = 旋转视角（轻点仍可选中）
     - 设备图标：CSS2DRenderer 叠 DOM（DeviceIconRenderer 原样可用） -->
<template>
  <div ref="holder" data-fp-canvas class="fp-3d w-full h-full relative">
    <!-- CAD 风格方位罗盘（编辑态左上角）：随视角旋转实时指示 X/Z 方向 -->
    <div v-if="editMode" class="absolute top-2 left-2 z-20 pointer-events-none select-none" aria-hidden="true" title="视角方位">
      <svg viewBox="-30 -30 60 60" class="w-14 h-14 drop-shadow-sm">
        <circle cx="0" cy="0" r="26" fill="rgba(20,24,28,0.28)" stroke="rgba(148,163,184,0.35)" stroke-width="1" />
        <line v-for="a in compassAxes" :key="a.label" x1="0" y1="0" :x2="a.x" :y2="a.y"
          :stroke="a.color" stroke-width="1.8" stroke-linecap="round" />
        <text v-for="a in compassAxes" :key="a.label + 't'" :x="a.lx" :y="a.ly" :fill="a.color"
          font-size="8" font-weight="700" text-anchor="middle" dominant-baseline="middle">{{ a.label }}</text>
        <circle cx="0" cy="0" r="1.6" fill="#cbd5e1" />
      </svg>
    </div>
    <!-- 视角 / 出图悬浮工具条（右上） -->
    <div v-if="editMode" class="absolute top-2 right-2 z-10 flex items-center gap-1 rounded-lg border border-border bg-surface/90 backdrop-blur px-1 py-1 shadow-md">
      <button v-for="b in viewBtns" :key="b.kind"
        class="flex items-center justify-center w-7 h-7 rounded-md text-muted hover:bg-primary/10 hover:text-primary transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
        :title="b.title" :aria-label="b.title" :aria-pressed="false"
        @click="b.kind === 'shot' ? onCapture() : b.kind === 'model' ? onExportModel() : setViewPreset(b.kind)">
        <span class="material-symbols-outlined text-lg" aria-hidden="true">{{ b.icon }}</span>
      </button>
      <span class="w-px h-5 bg-border/70 mx-0.5" aria-hidden="true"></span>
      <button type="button"
        class="flex items-center justify-center w-7 h-7 rounded-md transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40 disabled:opacity-40 disabled:cursor-not-allowed"
        :class="motionPreview ? 'bg-primary/15 text-primary' : 'text-muted hover:bg-primary/10 hover:text-primary'"
        :title="motionPreview ? '暂停模型动作' : '播放模型动作'"
        :aria-label="motionPreview ? '暂停模型动作' : '播放模型动作'"
        :aria-pressed="motionPreview" :disabled="!hasAnimatedFurniture"
        @click="motionPreview = !motionPreview">
        <span class="material-symbols-outlined text-lg" aria-hidden="true">{{ motionPreview ? 'pause' : 'play_arrow' }}</span>
      </button>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, watch, onMounted, onBeforeUnmount, nextTick, createApp } from 'vue'
import DeviceIconRenderer from './DeviceIconRenderer.vue'
import { wallVisibleSegments, pointAlong, FURNITURE_CATALOG, LEGACY_FURNITURE_MODEL_CATALOG_IDS, catalogColor, PART_LABELS } from '@/utils/floorplanDoc'
import { buildFloorplanFurniture } from '@/utils/floorplanFurniture3D'
import { isTap } from '@/utils/tap'

const props = defineProps({
  canvas: { type: Object, required: true },
  floor: { type: Object, required: true },
  items: { type: Array, default: () => [] },   // [{ dev, entity, name }]
  lightStates: { type: Array, default: () => [] }, // [{ lightId, entityId, on, brightness, color }]
  editMode: { type: Boolean, default: false },
  tool: { type: String, default: '' },             // '' | wall | room | floor | door | window | light
  selectedFurnitureId: { type: String, default: '' },
  selectedWallId: { type: String, default: '' },
  selectedRoomId: { type: String, default: '' },
  selectedFloorId: { type: String, default: '' },
  selectedLightId: { type: String, default: '' },
  selectedDeviceId: { type: String, default: '' },
  selectedOpeningId: { type: String, default: '' },
  // 多选键集合（≥2 时整体拖动）
  multiKeys: { type: Array, default: () => [] },
  // 吸附开关：端点 / 角度（由父组件浮层控制）
  snaps: { type: Object, default: () => ({ endpoint: true, angle: true }) },
})
const emit = defineEmits([
  'device-click', 'device-moved', 'furniture-click', 'furniture-moved', 'furniture-parts',
  'blank-click', 'wall-click', 'wall-moved', 'room-click', 'room-moved', 'floor-click',
  'wall-done', 'room-done', 'floor-done', 'opening-place',
  'opening-click', 'opening-moved',
  'light-click', 'light-place', 'light-moved',
  'marquee-select', 'context-menu', 'edit-begin', 'draft-change',
  'toggle-lock',
])

const holder = ref(null)
// CAD 风格罗盘：把世界 +X / +Z 投影到屏幕，随相机旋转实时更新
const compassAxes = ref([
  { label: 'X', color: '#e5484d', x: 17, y: 0, lx: 23, ly: 0 },
  { label: 'Z', color: '#3b82f6', x: 0, y: 17, lx: 0, ly: 23 },
])
const motionPreview = ref(false)
const hasAnimatedFurniture = computed(() => (props.floor.furniture || []).some((fu) => fu.animation && fu.animation !== 'none'))
watch(hasAnimatedFurniture, (hasMotion) => { if (!hasMotion) motionPreview.value = false })

// three 相关句柄（动态 import 后填充）
let THREE = null, renderer = null, labelRenderer = null, scene = null, camera = null, controls = null
let OBJLoaderCtor = null, MTLLoaderCtor = null, GLTFLoaderCtor = null
let raf = 0
let motionClock = 0
let previousFrameAt = 0
let buildToken = 0   // 每次 buildScene 递增，丢弃过期异步加载结果
let ambientLight = null, dirLight = null
let placedLightsGroup = null, lightGlowTexture = null
const placedLightNodes = []
const iconApps = []   // 每个设备图标一个迷你 Vue app（挂到 CSS2DObject 的 DOM 上）
const furnitureNodes = []   // [{ fu, root }] 供编辑态射线拾取家具
const deviceNodes = []      // [{ id, obj }] 设备 CSS2D 对象，供位置实时同步
const raycaster = { enabled: false, downX: 0, downY: 0 }
let rebuildTimer = null     // 家具增删/尺寸变化 → 防抖全量重建
let archGroup = null        // 建筑结构层：地面/房间色块/墙体/门窗（编辑时只重建此组）
let furnitureGroup = null   // 家具层（开源 glTF、旧 OBJ 与手作模型，架构重建不受影响）
let openingPickGroup = null // 门窗拾取盒（只用于射线拾取，不参与渲染显示）
let openingHighlight = null // 选中门窗的高亮线框
let gridLines = null        // 编辑网格（网格吸附开启时显示）
let worldAxes = null        // 世界坐标原点指示（编辑态：0,0,0 与 X/Z 轴，可拖动改位置）
let originPick = null       // 原点拖动拾取球（透明，仅编辑态可拖）
let modelRotateRing = null  // 整体旋转手柄（编辑态未选中对象时显示的环形轨道）
const worldAxesLabels = []  // 原点坐标 / 轴标签的 CSS2D 元素，卸载时需移除
let archTimer = null        // 墙/门/窗/房间变化 → 防抖重建架构层
let archToken = 0           // 架构重建代际，丢弃过期的底图异步加载
const bgCache = { key: '', tex: null }  // 背景底图纹理缓存（dataUrl 不变则复用，避免反复 decode）
const furnitureTextureCache = new Map()
const furnitureBumpCache = new Map()

function cachedFurnitureTexture(preset) {
  if (!preset || preset === 'original') return null
  if (!furnitureTextureCache.has(preset)) furnitureTextureCache.set(preset, proceduralFurnitureTexture(preset))
  return furnitureTextureCache.get(preset)
}
function cachedFurnitureBump(preset) {
  if (!preset || preset === 'original') return null
  if (!furnitureBumpCache.has(preset)) furnitureBumpCache.set(preset, proceduralBumpTexture(preset, 256))
  return furnitureBumpCache.get(preset)
}
function isCachedFurnitureTexture(texture) {
  return [...furnitureTextureCache.values(), ...furnitureBumpCache.values()].includes(texture)
}

// 文档坐标 → 场景坐标：以画布中心为原点，y 向上
function toScene(x, y) {
  return { x: x - props.canvas.w / 2, z: y - props.canvas.h / 2 }
}

let bgGradient = null
// 原生内嵌时由 APK 主题指定的舞台底色（空串表示仍用户型文档里的 lighting.backgroundColor）
let themeBgOverride = ''
function shadeHex(hex, factor) {
  const raw = /^#[0-9a-f]{6}$/i.test(hex || '') ? hex.slice(1) : 'cbc8be'
  const channels = [0, 2, 4].map((i) => Math.round(parseInt(raw.slice(i, i + 2), 16) * factor))
  return '#' + channels.map((v) => v.toString(16).padStart(2, '0')).join('')
}
function applyRenderBackground(backgroundColor = props.floor.lighting?.backgroundColor) {
  if (!scene || !THREE) return
  // 低亮度渐变跟随昼夜色调，但避免浅色背景压过户型模型。
  const src = themeBgOverride || backgroundColor
  const topColor = /^#[0-9a-f]{6}$/i.test(src || '') ? src : '#cbc8be'
  const c = document.createElement('canvas')
  c.width = 4; c.height = 256
  const ctx = c.getContext('2d')
  const grad = ctx.createLinearGradient(0, 0, 0, 256)
  grad.addColorStop(0, topColor)
  grad.addColorStop(1, shadeHex(topColor, 0.86))
  ctx.fillStyle = grad
  ctx.fillRect(0, 0, 4, 256)
  if (bgGradient) bgGradient.dispose()
  bgGradient = new THREE.CanvasTexture(c)
  bgGradient.colorSpace = THREE.SRGBColorSpace
  scene.background = bgGradient
}

// 程序化地板纹理（木条拼板：逐板明暗/色相变化 + 木纹 + 错缝，CanvasTexture）
// 程序化地板纹理（preset：wood 直铺 / herringbone 人字拼 / cementtile 花砖 / terrazzo 水磨石 / carpet 地毯）
// 颜色微调：hex + 明暗偏移（-100~100），用于地砖批次色差。
function shadeColor(hex, amt) {
  const n = parseInt(hex.replace('#', ''), 16)
  let r = (n >> 16) + amt, g = ((n >> 8) & 0xff) + amt, b = (n & 0xff) + amt
  r = Math.max(0, Math.min(255, r)); g = Math.max(0, Math.min(255, g)); b = Math.max(0, Math.min(255, b))
  return `rgb(${r},${g},${b})`
}

function proceduralFloorTexture(preset = 'wood') {
  const c = document.createElement('canvas')
  c.width = c.height = 512
  const ctx = c.getContext('2d')
  const rnd = (a, b) => a + Math.random() * (b - a)

  if (preset === 'herringbone') {
    // 人字拼：45° 双方向短木板对拼（经典 chevron）
    ctx.fillStyle = '#a67d52'; ctx.fillRect(0, 0, 512, 512)
    const BL = 120, BW = 22
    const plank = (cx, cy, ang) => {
      ctx.save(); ctx.translate(cx, cy); ctx.rotate(ang)
      ctx.fillStyle = `hsl(${28 + Math.random() * 8}, ${24 + Math.random() * 10}%, ${50 + Math.random() * 12}%)`
      ctx.fillRect(-BL / 2, -BW / 2, BL, BW)
      for (let g = 0; g < 4; g++) {
        ctx.strokeStyle = `rgba(70,48,26,${rnd(0.04, 0.1)})`
        const gy = -BW / 2 + rnd(3, BW - 3)
        ctx.beginPath(); ctx.moveTo(-BL / 2 + 4, gy); ctx.lineTo(BL / 2 - 4, gy + rnd(-2, 2)); ctx.stroke()
      }
      ctx.restore()
    }
    for (let row = -4, y = -60; y < 600; y += 80, row++) {
      for (let col = -4, x = -60; x < 600; x += 80, col++) {
        plank(x, y, Math.PI / 4)
        plank(x + 40, y + 40, -Math.PI / 4)
      }
    }
  } else if (preset === 'cementtile') {
    // 花砖：每格彩色对称拼花（复古四叶纹）
    const TS = 128
    for (let ty = 0; ty < 4; ty++) {
      for (let tx = 0; tx < 4; tx++) {
        const x = tx * TS, y = ty * TS
        const palettes = [['#f3ead9', '#2f6f7a'], ['#f5ede0', '#b5533c'], ['#efe9dd', '#56704a'], ['#f2eada', '#8a6aa0']]
        const [bg, fg] = palettes[(tx + ty) % palettes.length]
        ctx.fillStyle = bg; ctx.fillRect(x, y, TS, TS)
        ctx.fillStyle = fg
        for (const [sx, sy] of [[1, 1], [-1, 1], [1, -1], [-1, -1]]) {
          ctx.beginPath()
          ctx.arc(x + TS / 2 + sx * 26, y + TS / 2 + sy * 26, 30, 0, Math.PI * 2)
          ctx.fill()
        }
        ctx.fillStyle = bg
        ctx.beginPath(); ctx.arc(x + TS / 2, y + TS / 2, 14, 0, Math.PI * 2); ctx.fill()
      }
    }
  } else if (preset === 'terrazzo') {
    // 水磨石：浅灰水泥底 + 多彩不规则碎石
    ctx.fillStyle = '#d9d4cb'; ctx.fillRect(0, 0, 512, 512)
    const chipColors = ['#f2f0ea', '#8a8f96', '#c97b54', '#5e8a86', '#b9a98f', '#3d424a']
    for (let i = 0; i < 900; i++) {
      ctx.fillStyle = chipColors[Math.floor(Math.random() * chipColors.length)]
      const r = rnd(1.5, 5)
      ctx.save(); ctx.translate(rnd(0, 512), rnd(0, 512)); ctx.rotate(rnd(0, Math.PI))
      ctx.beginPath()
      ctx.moveTo(r, 0); ctx.lineTo(r * rnd(0.4, 1), r * rnd(0.4, 1)); ctx.lineTo(-r * rnd(0.4, 1), r * rnd(0.4, 1)); ctx.lineTo(-r, 0)
      ctx.lineTo(-r * rnd(0.4, 1), -r * rnd(0.4, 1)); ctx.lineTo(r * rnd(0.4, 1), -r * rnd(0.4, 1)); ctx.closePath(); ctx.fill()
      ctx.restore()
    }
  } else if (preset === 'carpet') {
    // 地毯：暖灰底 + 密集纤维噪声 + 细编织纹
    ctx.fillStyle = '#b3aaa0'; ctx.fillRect(0, 0, 512, 512)
    for (let i = 0; i < 9000; i++) {
      const dark = Math.random() < 0.5
      ctx.fillStyle = dark ? `rgba(60,52,44,${rnd(0.03, 0.09)})` : `rgba(255,250,240,${rnd(0.03, 0.08)})`
      ctx.fillRect(rnd(0, 512), rnd(0, 512), rnd(1, 3), rnd(1, 3))
    }
    for (let y = 0; y < 512; y += 6) {
      ctx.strokeStyle = 'rgba(255,255,255,0.05)'; ctx.beginPath(); ctx.moveTo(0, y); ctx.lineTo(512, y); ctx.stroke()
    }
  } else if (preset.startsWith('tile800')) {
    // 800×800mm 地砖：一张 512 纹理 tile 画 3×3=9 块砖 → 每块 512/3 ≈ 170px
    // 配合 FLOOR_TEX_UNIT=240（覆盖 240cm），每块砖正好 240/3 = 80cm。
    // 5 种底色变体：爵士白 / 浅灰抛光 / 深灰仿古 / 米黄抛釉 / 咖啡棕
    const variants = {
      tile800white:  { base: '#f2f0ec', vein: 'rgba(180,175,168,0.35)', grout: '#c8c4bc', gloss: 0.55 },
      tile800gray:   { base: '#c9cccf', vein: 'rgba(140,145,150,0.30)', grout: '#a8acb0', gloss: 0.7 },
      tile800dark:   { base: '#5a5e64', vein: 'rgba(30,32,36,0.40)',   grout: '#3a3d42', gloss: 0.25 },
      tile800beige:  { base: '#e8dcc8', vein: 'rgba(180,160,130,0.35)',grout: '#c0b49e', gloss: 0.5 },
      tile800coffee: { base: '#6e5540', vein: 'rgba(80,55,35,0.45)',   grout: '#4a3828', gloss: 0.4 },
    }
    const v = variants[preset] || variants.tile800white
    const T = 512 / 3   // 单块砖像素
    // 砖缝底色
    ctx.fillStyle = v.grout
    ctx.fillRect(0, 0, 512, 512)
    for (let ty = 0; ty < 3; ty++) {
      for (let tx = 0; tx < 3; tx++) {
        const x = tx * T + 2, y = ty * T + 2
        const w = T - 4
        // 砖面底色（每块砖微差，模拟批次色差）
        const shade = rnd(-6, 6)
        ctx.fillStyle = shadeColor(v.base, shade)
        ctx.fillRect(x, y, w, w)
        // 自然石纹（爵士白/浅灰/米黄：淡大理石纹；深灰/咖啡：细颗粒仿古面）
        if (preset === 'tile800white' || preset === 'tile800beige') {
          // 大理石纹：2-3 条飘逸曲线
          for (let i = 0; i < 3; i++) {
            ctx.strokeStyle = v.vein
            ctx.lineWidth = rnd(0.8, 1.6)
            ctx.beginPath()
            const sx = x + rnd(0, w), sy = y + rnd(0, w)
            ctx.moveTo(sx, sy)
            ctx.bezierCurveTo(
              sx + rnd(-w, w), sy + rnd(-w, w),
              sx + rnd(-w, w), sy + rnd(-w, w),
              sx + rnd(-w, w), sy + rnd(-w, w))
            ctx.stroke()
          }
        } else {
          // 仿古/颗粒面：随机细密点
          for (let i = 0; i < 120; i++) {
            ctx.fillStyle = Math.random() < 0.5 ? 'rgba(0,0,0,0.08)' : 'rgba(255,255,255,0.06)'
            ctx.fillRect(x + rnd(0, w), y + rnd(0, w), 1, 1)
          }
        }
      }
    }
  } else {
    const PLANK_H = 64   // 板条高度
    const PLANK_W = 256  // 板条长度（错缝排列）
    for (let row = 0; row < 512 / PLANK_H; row++) {
      const y = row * PLANK_H
      const shift = (row % 2) * (PLANK_W / 2)   // 奇偶行错缝
      for (let x = -PLANK_W; x < 512 + PLANK_W; x += PLANK_W) {
        // 每块板随机明暗与暖度
        const l = 52 + Math.random() * 14       // 明度 52-66%
        const warm = Math.random() * 8
        ctx.fillStyle = `hsl(${28 + warm}, ${22 + Math.random() * 10}%, ${l}%)`
        ctx.fillRect(x + shift, y, PLANK_W, PLANK_H)
        // 木纹细线
        for (let g = 0; g < 5; g++) {
          ctx.strokeStyle = `rgba(60,42,24,${0.05 + Math.random() * 0.07})`
          ctx.lineWidth = 1
          const gy = y + 6 + Math.random() * (PLANK_H - 12)
          ctx.beginPath()
          ctx.moveTo(x + shift, gy)
          ctx.bezierCurveTo(x + shift + PLANK_W * 0.3, gy + (Math.random() - 0.5) * 6,
            x + shift + PLANK_W * 0.7, gy + (Math.random() - 0.5) * 6, x + shift + PLANK_W, gy)
          ctx.stroke()
        }
        // 板端接缝
        ctx.fillStyle = 'rgba(0,0,0,0.18)'
        ctx.fillRect(x + shift, y, 1.5, PLANK_H)
      }
      // 板间横缝
      ctx.fillStyle = 'rgba(0,0,0,0.22)'
      ctx.fillRect(0, y, 512, 2)
    }
  }

  const t = new THREE.CanvasTexture(c)
  t.colorSpace = THREE.SRGBColorSpace
  t.wrapS = t.wrapT = THREE.RepeatWrapping
  t.anisotropy = 8
  if (preset === 'wood') t.repeat.set(3, 3)
  return t
}

// 程序化墙面纹理（preset：paint 乳胶漆 / wallpaper 壁纸 / brick 文化砖 / woodpanel 木饰面 / concrete 清水混凝土）
function proceduralWallTexture(preset) {
  const c = document.createElement('canvas')
  c.width = c.height = 512
  const ctx = c.getContext('2d')
  const rnd = (a, b) => a + Math.random() * (b - a)
  switch (preset) {
    case 'wallpaper': {
      // 暖白底 + 竖条纹 + 菱形暗纹
      ctx.fillStyle = '#ece8df'; ctx.fillRect(0, 0, 512, 512)
      for (let x = 0; x < 512; x += 32) {
        ctx.fillStyle = 'rgba(190,182,168,0.35)'
        ctx.fillRect(x, 0, 14, 512)
        ctx.fillStyle = 'rgba(255,255,255,0.5)'
        ctx.fillRect(x + 14, 0, 3, 512)
      }
      ctx.strokeStyle = 'rgba(160,150,135,0.18)'
      ctx.lineWidth = 1
      for (let y = 24; y < 512; y += 48) {
        for (let x = 16; x < 512; x += 48) {
          ctx.beginPath(); ctx.moveTo(x, y - 6); ctx.lineTo(x + 6, y); ctx.lineTo(x, y + 6); ctx.lineTo(x - 6, y); ctx.closePath(); ctx.stroke()
        }
      }
      break
    }
    case 'brick': {
      // 文化砖：错缝砖块 + 灰缝底
      ctx.fillStyle = '#b9b3a8'; ctx.fillRect(0, 0, 512, 512)
      const BH = 42, BW = 128, G = 5
      for (let row = 0, y = 0; y < 512 + BH; y += BH + G, row++) {
        const off = row % 2 ? BW / 2 : 0
        for (let x = -BW; x < 512 + BW; x += BW + G) {
          ctx.fillStyle = `hsl(${18 + Math.random() * 14}, ${26 + Math.random() * 10}%, ${52 + Math.random() * 14}%)`
          ctx.fillRect(x + off, y, BW, BH)
          for (let i = 0; i < 40; i++) {
            ctx.fillStyle = `rgba(0,0,0,${rnd(0.02, 0.07)})`
            ctx.fillRect(x + off + rnd(0, BW), y + rnd(0, BH), 2, 2)
          }
        }
      }
      break
    }
    case 'stone': {
      // 文化石：大小不一的不规则石板错落叠放 + 深色勾缝
      ctx.fillStyle = '#6f6a62'; ctx.fillRect(0, 0, 512, 512)
      for (let y = 0; y < 512; ) {
        const rowH = rnd(46, 80)
        let x = rnd(-30, 0)
        while (x < 512) {
          const sw = rnd(50, 130)
          const g = Math.random() < 0.5
          ctx.fillStyle = `hsl(${28 + rnd(-8, 14)}, ${g ? 6 : 14}%, ${42 + rnd(-10, 16)}%)`
          ctx.fillRect(x + 4, y + 4, sw - 8, rowH - 8)
          for (let i = 0; i < 18; i++) {
            ctx.fillStyle = `rgba(0,0,0,${rnd(0.02, 0.08)})`
            ctx.fillRect(x + rnd(6, sw - 6), y + rnd(6, rowH - 6), 2, 2)
          }
          x += sw
        }
        y += rowH
      }
      break
    }
    case 'woodpanel': {
      // 竖向木饰面板：板条 + 竖向木纹
      ctx.fillStyle = '#a9845e'; ctx.fillRect(0, 0, 512, 512)
      const PW = 64
      for (let x = 0; x < 512; x += PW) {
        ctx.fillStyle = `hsl(${28 + Math.random() * 8}, ${34 + Math.random() * 8}%, ${44 + Math.random() * 12}%)`
        ctx.fillRect(x + 1, 0, PW - 2, 512)
        for (let i = 0; i < 26; i++) {
          ctx.strokeStyle = `rgba(80,50,25,${rnd(0.04, 0.12)})`
          ctx.lineWidth = 1 + Math.random()
          const gx = x + rnd(4, PW - 4)
          ctx.beginPath(); ctx.moveTo(gx, 0)
          ctx.bezierCurveTo(gx + rnd(-5, 5), 170, gx + rnd(-5, 5), 340, gx + rnd(-3, 3), 512)
          ctx.stroke()
        }
        ctx.fillStyle = 'rgba(0,0,0,0.28)'
        ctx.fillRect(x, 0, 1.6, 512)
      }
      break
    }
    case 'concrete': {
      // 清水混凝土：灰底 + 骨料 + 明暗瑕疵 + 模板分缝
      ctx.fillStyle = '#b5b1aa'; ctx.fillRect(0, 0, 512, 512)
      for (let i = 0; i < 5000; i++) {
        const l = Math.random() < 0.5 ? 0 : 255
        ctx.fillStyle = `rgba(${l},${l},${l},${rnd(0.015, 0.05)})`
        ctx.fillRect(rnd(0, 512), rnd(0, 512), 2, 2)
      }
      for (let i = 0; i < 14; i++) {
        const g = ctx.createRadialGradient(rnd(0, 512), rnd(0, 512), 10, rnd(0, 512), rnd(0, 512), rnd(120, 260))
        g.addColorStop(0, 'rgba(0,0,0,0.05)'); g.addColorStop(1, 'rgba(0,0,0,0)')
        ctx.fillStyle = g; ctx.fillRect(0, 0, 512, 512)
      }
      ctx.strokeStyle = 'rgba(90,85,80,0.35)'; ctx.lineWidth = 2
      ctx.strokeRect(4, 4, 504, 504)
      break
    }
    case 'wainscot': {
      // 护墙板：上部浅色墙面 + 下部米白凹凸板 + 腰线分隔
      ctx.fillStyle = '#e9e5dc'; ctx.fillRect(0, 0, 512, 512)
      const WAIST = 188
      ctx.fillStyle = '#f4f1e9'; ctx.fillRect(0, WAIST, 512, 512 - WAIST)
      // 下部竖向凸框
      for (let x = 0; x < 512; x += 64) {
        ctx.strokeStyle = 'rgba(150,142,128,0.5)'; ctx.lineWidth = 2
        ctx.strokeRect(x + 8, WAIST + 12, 48, 512 - WAIST - 24)
      }
      // 腰线（深色凸起）
      ctx.fillStyle = '#cfc7b6'; ctx.fillRect(0, WAIST - 6, 512, 8)
      ctx.fillStyle = 'rgba(0,0,0,0.12)'; ctx.fillRect(0, WAIST + 2, 512, 2)
      break
    }
    case 'diatom': {
      // 硅藻泥：暖米底 + 大颗粒松软凹凸质感
      ctx.fillStyle = '#e5dfd2'; ctx.fillRect(0, 0, 512, 512)
      for (let i = 0; i < 6000; i++) {
        const l = Math.random() < 0.5 ? 0 : 255
        ctx.fillStyle = `rgba(${l},${l},${l},${rnd(0.02, 0.06)})`
        const r = rnd(1, 3)
        ctx.fillRect(rnd(0, 512), rnd(0, 512), r, r)
      }
      // 抹刀弧形抹痕
      for (let i = 0; i < 22; i++) {
        ctx.strokeStyle = `rgba(255,255,255,${rnd(0.03, 0.08)})`
        ctx.lineWidth = rnd(4, 9)
        ctx.beginPath()
        const x = rnd(-50, 512), y = rnd(0, 512)
        ctx.arc(x, y, rnd(30, 80), rnd(0, 3), rnd(0.3, 1.2))
        ctx.stroke()
      }
      break
    }
    default: {
      // paint：暖灰底色 + 粉刷颗粒 + 细微石膏纹路
      ctx.fillStyle = '#e7e3da'
      ctx.fillRect(0, 0, 512, 512)
      // 随机粉刷纹理（极轻微，避免白墙发花）
      for (let i = 0; i < 2500; i++) {
        const l = Math.random() < 0.5 ? 0 : 255
        ctx.fillStyle = `rgba(${l},${l},${l},${0.01 + Math.random() * 0.02})`
        ctx.fillRect(Math.random() * 512, Math.random() * 512, 2, 2)
      }
      // 细微石膏滚子横痕
      for (let y = 0; y < 512; y += 18) {
        const off = (Math.random() - 0.5) * 2
        ctx.strokeStyle = `rgba(255,255,255,${0.02 + Math.random() * 0.03})`
        ctx.lineWidth = 1
        ctx.beginPath(); ctx.moveTo(0, y + off); ctx.lineTo(512, y + off); ctx.stroke()
      }
      break
    }
  }
  const t = new THREE.CanvasTexture(c)
  t.colorSpace = THREE.SRGBColorSpace
  t.wrapS = t.wrapT = THREE.RepeatWrapping
  return t
}

// ---- 程序化 bump（灰度高度）贴图：图案坐标与颜色贴图严格一致。
// size：地板木条/墙面=512；家具/其余地板=256。返回线性空间纹理（高度数据不做 sRGB） ----
function proceduralBumpTexture(preset, size = 256) {
  const c = document.createElement('canvas')
  c.width = c.height = size
  const ctx = c.getContext('2d')
  const rnd = (a, b) => a + Math.random() * (b - a)
  const noise = (n, amp) => {
    for (let i = 0; i < n; i++) {
      const g = Math.max(0, Math.min(255, 128 + rnd(-amp, amp)))
      ctx.fillStyle = `rgb(${g},${g},${g})`
      ctx.fillRect(rnd(0, size), rnd(0, size), 2, 2)
    }
  }
  ctx.fillStyle = '#808080'; ctx.fillRect(0, 0, size, size)
  switch (preset) {
    // ===== 地板专用木条（与 proceduralFloorTexture 同几何：PLANK_H=64 PLANK_W=256 错缝） =====
    case 'floorwood': {
      noise(1200, 10)
      for (let row = 0; row < size; row += 64) {
        ctx.fillStyle = '#5a5a5a'; ctx.fillRect(0, row, size, 2)         // 板间横缝
        const shift = ((row / 64) % 2) * 128
        for (let x = -256; x < size + 256; x += 256) {
          ctx.fillStyle = '#666'; ctx.fillRect(x + shift, row, 1.5, 64)  // 板端接缝
        }
      }
      break
    }
    case 'wood':
      noise(900, 8)
      for (let y = 0; y < size; y += 4) {
        ctx.fillStyle = `rgba(0,0,0,${rnd(0.04, 0.1)})`
        ctx.fillRect(0, y, size, 1)
      }
      break
    case 'fabric':
      noise(4000, 9)
      break
    case 'metal':
      for (let y = 0; y < size; y += 2) {
        const g = 128 + rnd(-8, 8)
        ctx.fillStyle = `rgb(${g},${g},${g})`; ctx.fillRect(0, y, size, 1)
      }
      break
    case 'marble':
      noise(500, 6)
      for (let i = 0; i < 55; i++) {
        const g = Math.round(rnd(70, 105))
        ctx.strokeStyle = `rgb(${g},${g},${g})`
        ctx.lineWidth = 1 + Math.random() * 2
        ctx.beginPath()
        let x = rnd(0, size), y = rnd(0, size)
        ctx.moveTo(x, y)
        for (let k = 0; k < 4; k++) { x += rnd(-40, 40); y += rnd(-20, 20); ctx.lineTo(x, y) }
        ctx.stroke()
      }
      break
    case 'leather':
      noise(2500, 11)
      break
    case 'tile': {
      const TS = size === 256 ? 64 : 128
      ctx.fillStyle = '#8a8a8a'                      // 砖面略高
      for (let y = 0; y < size; y += TS) {
        for (let x = 0; x < size; x += TS) ctx.fillRect(x + 2, y + 2, TS - 4, TS - 4)
      }
      break                                          // 底色保持 128 → 勾缝凹槽
    }
    case 'concrete':
      noise(4000, 14)
      ctx.fillStyle = '#666'; ctx.fillRect(size / 2 - 0.5, 0, 1, size); ctx.fillRect(0, size / 2 - 0.5, size, 1)
      break
    case 'glass':
      noise(160, 2)
      break
    case 'ceramic':
      noise(700, 4)
      break
    case 'velvet':
      for (let x = 0; x < size; x += 3) {
        const g = Math.round(128 + 14 * Math.sin(x / 5))
        ctx.fillStyle = `rgb(${g},${g},${g})`; ctx.fillRect(x, 0, 1.5, size)
      }
      break
    case 'linen':
      for (let i = 0; i < size; i += 5) {
        ctx.fillStyle = '#8c8c8c'; ctx.fillRect(0, i, size, 2)
        ctx.fillStyle = '#747474'; ctx.fillRect(i, 0, 2, size)
      }
      break
    case 'stone':
      noise(5000, 18)
      for (let i = 0; i < 16; i++) {
        ctx.strokeStyle = '#5a5a5a'; ctx.lineWidth = 1 + Math.random() * 2
        ctx.beginPath()
        let x = rnd(0, size), y = rnd(0, size)
        ctx.moveTo(x, y)
        for (let k = 0; k < 5; k++) { x += rnd(-26, 26); y += rnd(-26, 26); ctx.lineTo(x, y) }
        ctx.stroke()
      }
      break
    case 'bamboo':
      for (let x = 0; x < size; x += 26) {
        ctx.fillStyle = '#5f5f5f'; ctx.fillRect(x, 0, 3, size)
        ctx.fillStyle = '#9a9a9a'; ctx.fillRect(x + 3, 0, 17, size)
      }
      for (let y = 0; y < size; y += 74) { ctx.fillStyle = '#505050'; ctx.fillRect(0, y, size, 3) }
      break
    case 'walnut':
    case 'oak':
      for (let y = 0; y < size; y += 5) {
        ctx.fillStyle = `rgb(${Math.round(rnd(110, 150))},${Math.round(rnd(110, 150))},${Math.round(rnd(110, 150))})`
        ctx.fillRect(0, y, size, 2)
      }
      for (let i = 0; i < 200; i++) {
        ctx.fillStyle = 'rgba(60,60,60,0.25)'
        ctx.fillRect(rnd(0, size), rnd(0, size), rnd(8, 30), 1)
      }
      break
    case 'terrazzo':
      noise(900, 6)
      for (let i = 0; i < 160; i++) {
        ctx.fillStyle = Math.random() < 0.5 ? '#9a9a9a' : '#e0e0e0'
        ctx.beginPath(); ctx.arc(rnd(0, size), rnd(0, size), rnd(2, 5), 0, Math.PI * 2); ctx.fill()
      }
      break
    case 'brick': {
      const bh = Math.round(size / 8)
      const bw = Math.round(size / 4)
      ctx.fillStyle = '#606060'; ctx.fillRect(0, 0, size, size)
      for (let row = 0; row < 8; row++) {
        const offset = row % 2 ? -bw / 2 : 0
        for (let col = -1; col < 5; col++) {
          ctx.fillStyle = '#9a9a9a'
          ctx.fillRect(col * bw + offset + 2, row * bh + 2, bw - 4, bh - 4)
        }
      }
      break
    }
    case 'brass':
    case 'chrome':
      for (let i = 0; i < 600; i++) {
        ctx.fillStyle = `rgba(255,255,255,${rnd(0.05, 0.16)})`
        ctx.fillRect(0, rnd(0, size), size, 1)
      }
      noise(300, 2)
      break
    case 'wool':
      for (let i = 0; i < 1200; i++) {
        ctx.strokeStyle = `rgba(${Math.round(rnd(90, 180))},${Math.round(rnd(90, 180))},${Math.round(rnd(90, 180))},0.35)`
        ctx.lineWidth = 1
        ctx.beginPath()
        ctx.arc(rnd(0, size), rnd(0, size), rnd(2, 6), rnd(0, 6), rnd(3, 6))
        ctx.stroke()
      }
      break
    case 'suede':
      noise(4000, 12)
      for (let i = 0; i < 40; i++) {
        ctx.fillStyle = `rgba(120,120,120,${rnd(0.05, 0.12)})`
        ctx.beginPath(); ctx.arc(rnd(0, size), rnd(0, size), rnd(20, 60), 0, Math.PI * 2); ctx.fill()
      }
      break
    case 'cork':
      noise(5200, 18)
      for (let i = 0; i < 500; i++) {
        ctx.fillStyle = Math.random() < 0.5 ? '#4a4a4a' : '#d0d0d0'
        ctx.beginPath(); ctx.arc(rnd(0, size), rnd(0, size), rnd(1.5, 4), 0, Math.PI * 2); ctx.fill()
      }
      break
    case 'acrylic':
      noise(240, 2)
      break
    // ===== 墙面（512，与 proceduralWallTexture 同几何） =====
    case 'paint':
      noise(1500, 3)
      break
    case 'wallpaper':
      for (let x = 0; x < size; x += 32) {
        ctx.fillStyle = '#9a9a9a'; ctx.fillRect(x, 0, 14, size)         // 凸条
        ctx.fillStyle = '#a8a8a8'; ctx.fillRect(x, 0, 2, size)
      }
      break
    case 'brick': {
      ctx.fillStyle = '#5c5c5c'; ctx.fillRect(0, 0, size, size)         // 灰缝低
      const BH = 42, BW = 128, G = 5
      for (let row = 0, y = 0; y < size + BH; y += BH + G, row++) {
        const off = row % 2 ? BW / 2 : 0
        for (let x = -BW; x < size + BW; x += BW + G) {
          ctx.fillStyle = '#8c8c8c'; ctx.fillRect(x + off, y, BW, BH)  // 砖块高
        }
      }
      break
    }
    case 'woodpanel':
      for (let x = 0; x < size; x += 64) {
        ctx.fillStyle = '#868686'; ctx.fillRect(x + 2, 0, 62, size)    // 板面
        ctx.fillStyle = '#4d4d4d'; ctx.fillRect(x, 0, 2, size)        // 板缝
        for (let i = 0; i < 10; i++) {
          ctx.strokeStyle = `rgba(0,0,0,${rnd(0.04, 0.1)})`
          const gx = x + rnd(6, 60)
          ctx.beginPath(); ctx.moveTo(gx, 0); ctx.lineTo(gx + rnd(-4, 4), size); ctx.stroke()
        }
      }
      break
    // ===== 新增地板 =====
    case 'herringbone': {
      noise(800, 7)
      ctx.strokeStyle = '#5c5c5c'; ctx.lineWidth = 3
      for (let i = -size; i < size * 2; i += 80) {
        ctx.beginPath(); ctx.moveTo(i, 0); ctx.lineTo(i + size, size); ctx.stroke()
        ctx.beginPath(); ctx.moveTo(i + size, 0); ctx.lineTo(i, size); ctx.stroke()
      }
      break
    }
    case 'terrazzo':
      noise(400, 5)
      for (let i = 0; i < 700; i++) {
        const g = Math.round(rnd(95, 165))
        ctx.fillStyle = `rgb(${g},${g},${g})`
        const r = rnd(1.5, 4.5)
        ctx.fillRect(rnd(0, size), rnd(0, size), r, r)
      }
      break
    case 'carpet':
      for (let i = 0; i < 7000; i++) {
        const g = Math.round(128 + rnd(-16, 16))
        ctx.fillStyle = `rgb(${g},${g},${g})`
        ctx.fillRect(rnd(0, size), rnd(0, size), rnd(1, 3), rnd(1, 3))
      }
      break
    // ===== 新增墙面 =====
    case 'stone':
      ctx.fillStyle = '#5a5a5a'; ctx.fillRect(0, 0, size, size)   // 勾缝
      for (let y = 0; y < size; ) {
        const rowH = rnd(46, 80)
        let x = rnd(-30, 0)
        while (x < size) {
          const sw = rnd(50, 130)
          const g = Math.round(rnd(120, 150))
          ctx.fillStyle = `rgb(${g},${g},${g})`
          ctx.fillRect(x + 4, y + 4, sw - 8, rowH - 8)
          x += sw
        }
        y += rowH
      }
      break
    case 'wainscot': {
      const WAIST = Math.round(size * 188 / 512)
      ctx.fillStyle = '#8a8a8a'; ctx.fillRect(0, WAIST, size, size - WAIST)
      const cw = size * 64 / 512
      for (let x = 0; x < size; x += cw) {
        ctx.strokeStyle = '#6a6a6a'; ctx.lineWidth = 3
        ctx.strokeRect(x + size * 8 / 512, WAIST + size * 12 / 512, cw - size * 16 / 512, size - WAIST - size * 24 / 512)
      }
      ctx.fillStyle = '#b0b0b0'; ctx.fillRect(0, WAIST - size * 6 / 512, size, size * 8 / 512)
      break
    }
    case 'diatom':
      for (let i = 0; i < 5000; i++) {
        const g = Math.round(128 + rnd(-18, 18))
        ctx.fillStyle = `rgb(${g},${g},${g})`
        const r = rnd(1, 3.5)
        ctx.fillRect(rnd(0, size), rnd(0, size), r, r)
      }
      break
    case 'rattan':
      ctx.lineWidth = 4
      for (let i = -size; i < size * 2; i += size * 20 / 256) {
        ctx.strokeStyle = '#6e6e6e'
        ctx.beginPath(); ctx.moveTo(i, 0); ctx.lineTo(i + size, size); ctx.stroke()
        ctx.strokeStyle = '#a0a0a0'
        ctx.beginPath(); ctx.moveTo(i + size, 0); ctx.lineTo(i, size); ctx.stroke()
      }
      break
    default:
      return null
  }
  const t = new THREE.CanvasTexture(c)
  t.wrapS = t.wrapT = THREE.RepeatWrapping
  return t
}

// ---- 墙体 PBR 材质：按墙面预设分级（用户 wallColor 叠加调色，白色=保留纹理原色） ----
function makeWallMaterial(preset, colorHex) {
  const color = new THREE.Color(colorHex || '#ffffff')
  const maxAniso = renderer ? renderer.capabilities.getMaxAnisotropy() : 8
  const common = { color, metalness: 0 }
  switch (preset) {
    case 'wallpaper': {
      const tex = proceduralWallTexture('wallpaper'); tex.anisotropy = maxAniso
      return new THREE.MeshStandardMaterial({ ...common, map: tex, bumpMap: proceduralBumpTexture('wallpaper', 512), bumpScale: 0.4, roughness: 0.85, envMapIntensity: 0.45 })
    }
    case 'brick': {
      const tex = proceduralWallTexture('brick'); tex.anisotropy = maxAniso
      return new THREE.MeshStandardMaterial({ ...common, map: tex, bumpMap: proceduralBumpTexture('brick', 512), bumpScale: 2.2, roughness: 0.95, envMapIntensity: 0.4 })
    }
    case 'woodpanel': {
      const tex = proceduralWallTexture('woodpanel'); tex.anisotropy = maxAniso
      return new THREE.MeshPhysicalMaterial({ ...common, map: tex, bumpMap: proceduralBumpTexture('woodpanel', 512), bumpScale: 0.8, roughness: 0.55, clearcoat: 0.3, clearcoatRoughness: 0.4, envMapIntensity: 0.65 })
    }
    case 'stone': {
      const tex = proceduralWallTexture('stone'); tex.anisotropy = maxAniso
      return new THREE.MeshStandardMaterial({ ...common, map: tex, bumpMap: proceduralBumpTexture('stone', 512), bumpScale: 2.4, roughness: 0.97, envMapIntensity: 0.35 })
    }
    case 'wainscot': {
      const tex = proceduralWallTexture('wainscot'); tex.anisotropy = maxAniso
      return new THREE.MeshPhysicalMaterial({ ...common, map: tex, bumpMap: proceduralBumpTexture('wainscot', 512), bumpScale: 0.9, roughness: 0.6, clearcoat: 0.2, clearcoatRoughness: 0.5, envMapIntensity: 0.6 })
    }
    case 'diatom': {
      const tex = proceduralWallTexture('diatom'); tex.anisotropy = maxAniso
      return new THREE.MeshStandardMaterial({ ...common, map: tex, bumpMap: proceduralBumpTexture('diatom', 512), bumpScale: 1.4, roughness: 0.95, envMapIntensity: 0.35 })
    }
    case 'concrete': {
      const tex = proceduralWallTexture('concrete'); tex.anisotropy = maxAniso
      return new THREE.MeshStandardMaterial({ ...common, map: tex, bumpMap: proceduralBumpTexture('concrete', 512), bumpScale: 1.1, roughness: 0.92, envMapIntensity: 0.35 })
    }
    default: {
      const tex = proceduralWallTexture('paint'); tex.anisotropy = maxAniso
      return new THREE.MeshStandardMaterial({ ...common, map: tex, bumpMap: proceduralBumpTexture('paint', 512), bumpScale: 0.2, roughness: 0.9, envMapIntensity: 0.35 })
    }
  }
}

// 每 80 场景单位（≈2.7m）平铺一次墙面纹理
const WALL_TEX_UNIT = 80

// BoxGeometry UV 按世界尺寸缩放（面顺序：±x 侧面 / ±y 顶底 / ±z 前后），
// 使共享纹理按固定米数平铺——避免长墙拉伸、也无需逐墙克隆纹理
function scaleBoxUV(geo, len, h, t, unit) {
  const uv = geo.attributes.uv
  const su = len / unit, sv = h / unit, st = t / unit
  for (let i = 0; i < uv.count; i++) {
    const u = uv.getX(i), v = uv.getY(i)
    if (i < 8) uv.setXY(i, u * st, v * sv)
    else if (i < 16) uv.setXY(i, u * su, v * st)
    else uv.setXY(i, u * su, v * sv)
  }
  uv.needsUpdate = true
}

// 每 240 场景单位（8m）归一化一次地板 UV：配合纹理内部 repeat，
// 木地板板宽 ≈8cm、瓷砖格 ≈0.5m，接近真实铺装尺度
const FLOOR_TEX_UNIT = 240

// 多边形材质 UV 以轮廓局部原点为基准，整体移动时纹理随模型移动。
function scaleShapeUV(geo, unit, originX = 0, originY = 0) {
  const uv = geo.attributes.uv
  for (let i = 0; i < uv.count; i++) {
    uv.setXY(i, (uv.getX(i) - originX) / unit, (uv.getY(i) - originY) / unit)
  }
  uv.needsUpdate = true
}

// 程序化家具纹理（按预设 key 生成 CanvasTexture，避免外部图片依赖）
function proceduralFurnitureTexture(preset) {
  if (!preset) return null
  const c = document.createElement('canvas')
  c.width = c.height = 256
  const ctx = c.getContext('2d')
  const rnd = (a, b) => a + Math.random() * (b - a)
  switch (preset) {
    case 'wood':
      ctx.fillStyle = '#b0895c'; ctx.fillRect(0, 0, 256, 256)
      for (let y = 0; y < 256; y += 4) {
        ctx.fillStyle = `rgba(${60 + Math.random() * 30},${40 + Math.random() * 20},${20 + Math.random() * 15},0.18)`
        ctx.fillRect(0, y, 256, 2 + Math.random() * 3)
      }
      break
    case 'fabric':
      ctx.fillStyle = '#c8c2b8'; ctx.fillRect(0, 0, 256, 256)
      for (let i = 0; i < 4000; i++) {
        ctx.fillStyle = `rgba(0,0,0,${rnd(0.02, 0.06)})`
        ctx.fillRect(rnd(0, 256), rnd(0, 256), 2, 2)
      }
      break
    case 'metal':
      ctx.fillStyle = '#b8bcc2'; ctx.fillRect(0, 0, 256, 256)
      for (let y = 0; y < 256; y += 2) {
        ctx.fillStyle = `rgba(255,255,255,${rnd(0.02, 0.08)})`
        ctx.fillRect(0, y, 256, 1)
      }
      break
    case 'marble':
      ctx.fillStyle = '#d8d4cc'; ctx.fillRect(0, 0, 256, 256)
      for (let i = 0; i < 60; i++) {
        ctx.strokeStyle = `rgba(120,120,120,${rnd(0.05, 0.14)})`
        ctx.lineWidth = 1 + Math.random() * 2
        ctx.beginPath()
        let x = rnd(0, 256), y = rnd(0, 256)
        ctx.moveTo(x, y)
        for (let k = 0; k < 4; k++) { x += rnd(-40, 40); y += rnd(-20, 20); ctx.lineTo(x, y) }
        ctx.stroke()
      }
      break
    case 'leather':
      ctx.fillStyle = '#8f6344'; ctx.fillRect(0, 0, 256, 256)
      for (let i = 0; i < 2500; i++) {
        ctx.fillStyle = `rgba(0,0,0,${rnd(0.02, 0.07)})`
        ctx.fillRect(rnd(0, 256), rnd(0, 256), 2, 2)
      }
      break
    case 'rattan': {
      // 藤编：交叉斜纹编织网格
      ctx.fillStyle = '#c2a878'; ctx.fillRect(0, 0, 256, 256)
      ctx.lineWidth = 4
      for (let i = -256; i < 512; i += 20) {
        ctx.strokeStyle = `rgba(110,86,50,${0.35 + Math.random() * 0.15})`
        ctx.beginPath(); ctx.moveTo(i, 0); ctx.lineTo(i + 256, 256); ctx.stroke()
        ctx.strokeStyle = `rgba(230,205,160,${0.3 + Math.random() * 0.15})`
        ctx.beginPath(); ctx.moveTo(i + 256, 0); ctx.lineTo(i, 256); ctx.stroke()
      }
      break
    }
    case 'tile': {
      // 瓷砖：浅色底 + 深色网格缝
      ctx.fillStyle = '#e8e4dc'; ctx.fillRect(0, 0, 256, 256)
      const TS = 64
      for (let y = 0; y < 256; y += TS) {
        for (let x = 0; x < 256; x += TS) {
          const l = 88 + Math.random() * 6
          ctx.fillStyle = `hsl(${40 + Math.random() * 10}, 8%, ${l}%)`
          ctx.fillRect(x + 1, y + 1, TS - 2, TS - 2)
        }
      }
      ctx.strokeStyle = 'rgba(120,110,100,0.5)'
      ctx.lineWidth = 1.5
      for (let i = 0; i <= 256; i += TS) {
        ctx.beginPath(); ctx.moveTo(i, 0); ctx.lineTo(i, 256); ctx.stroke()
        ctx.beginPath(); ctx.moveTo(0, i); ctx.lineTo(256, i); ctx.stroke()
      }
      break
    }
    case 'concrete': {
      ctx.fillStyle = '#9e9a94'; ctx.fillRect(0, 0, 256, 256)
      for (let i = 0; i < 4000; i++) {
        const l = Math.random() < 0.5 ? 0 : 255
        ctx.fillStyle = `rgba(${l},${l},${l},${rnd(0.02, 0.05)})`
        ctx.fillRect(rnd(0, 256), rnd(0, 256), 2, 2)
      }
      // 收缩缝
      ctx.strokeStyle = 'rgba(80,75,70,0.4)'
      ctx.lineWidth = 1
      ctx.beginPath(); ctx.moveTo(128, 0); ctx.lineTo(128, 256); ctx.stroke()
      ctx.beginPath(); ctx.moveTo(0, 128); ctx.lineTo(256, 128); ctx.stroke()
      break
    }
    case 'glass': {
      // 玻璃：冷调浅青 + 斜向高光条
      ctx.fillStyle = '#cfe0e4'; ctx.fillRect(0, 0, 256, 256)
      for (let i = -256; i < 512; i += 44) {
        ctx.strokeStyle = `rgba(255,255,255,${rnd(0.18, 0.34)})`
        ctx.lineWidth = rnd(3, 9)
        ctx.beginPath(); ctx.moveTo(i, 0); ctx.lineTo(i + 190, 256); ctx.stroke()
      }
      break
    }
    case 'ceramic': {
      // 釉面陶瓷：温白底 + 细腻颗粒 + 釉色斑
      ctx.fillStyle = '#f2efe7'; ctx.fillRect(0, 0, 256, 256)
      for (let i = 0; i < 1200; i++) {
        ctx.fillStyle = `rgba(120,118,110,${rnd(0.02, 0.06)})`
        ctx.fillRect(rnd(0, 256), rnd(0, 256), 1.5, 1.5)
      }
      for (let i = 0; i < 12; i++) {
        ctx.fillStyle = `rgba(190,185,172,${rnd(0.05, 0.12)})`
        ctx.beginPath(); ctx.arc(rnd(0, 256), rnd(0, 256), rnd(6, 22), 0, Math.PI * 2); ctx.fill()
      }
      break
    }
    case 'velvet': {
      // 丝绒：深底色 + 纵向绒条光泽
      ctx.fillStyle = '#7c5f78'; ctx.fillRect(0, 0, 256, 256)
      for (let x = 0; x < 256; x += 3) {
        const a = 0.05 + 0.1 * Math.abs(Math.sin(x / 22))
        ctx.fillStyle = `rgba(255,255,255,${a})`
        ctx.fillRect(x, 0, 1.6, 256)
      }
      for (let i = 0; i < 1600; i++) {
        ctx.fillStyle = `rgba(0,0,0,${rnd(0.02, 0.05)})`
        ctx.fillRect(rnd(0, 256), rnd(0, 256), 2, 2)
      }
      break
    }
    case 'linen': {
      // 亚麻：经纬交织的粗细线
      ctx.fillStyle = '#cbbfa8'; ctx.fillRect(0, 0, 256, 256)
      for (let i = 0; i < 256; i += 5) {
        ctx.fillStyle = `rgba(255,255,255,${rnd(0.06, 0.14)})`
        ctx.fillRect(0, i, 256, 2)
        ctx.fillStyle = `rgba(90,76,58,${rnd(0.05, 0.1)})`
        ctx.fillRect(i, 0, 2, 256)
      }
      break
    }
    case 'stone': {
      // 天然石材：灰底 + 颗粒 + 天然裂纹
      ctx.fillStyle = '#a29d95'; ctx.fillRect(0, 0, 256, 256)
      for (let i = 0; i < 5000; i++) {
        const g = Math.random() < 0.5 ? 60 : 235
        ctx.fillStyle = `rgba(${g},${g},${g},${rnd(0.02, 0.07)})`
        ctx.fillRect(rnd(0, 256), rnd(0, 256), 2, 2)
      }
      for (let i = 0; i < 18; i++) {
        ctx.strokeStyle = `rgba(70,66,60,${rnd(0.1, 0.24)})`
        ctx.lineWidth = rnd(0.8, 2.2)
        ctx.beginPath()
        let x = rnd(0, 256), y = rnd(0, 256)
        ctx.moveTo(x, y)
        for (let k = 0; k < 5; k++) { x += rnd(-26, 26); y += rnd(-26, 26); ctx.lineTo(x, y) }
        ctx.stroke()
      }
      break
    }
    case 'bamboo': {
      // 竹材：竖向竹节条纹
      ctx.fillStyle = '#c7a86a'; ctx.fillRect(0, 0, 256, 256)
      for (let x = 0; x < 256; x += 26) {
        ctx.fillStyle = `rgba(255,255,255,${rnd(0.05, 0.12)})`
        ctx.fillRect(x + 3, 0, 17, 256)
        ctx.fillStyle = 'rgba(96,74,40,0.34)'
        ctx.fillRect(x, 0, 2.4, 256)
      }
      for (let y = 0; y < 256; y += 74) {
        ctx.fillStyle = 'rgba(90,68,36,0.4)'
        ctx.fillRect(0, y, 256, 2)
      }
      break
    }
    case 'walnut': {
      // 深胡桃木：深棕底 + 浅色山形木纹 + 结疤
      ctx.fillStyle = '#6b4a32'; ctx.fillRect(0, 0, 256, 256)
      for (let i = 0; i < 26; i++) {
        ctx.strokeStyle = `rgba(226,190,152,${rnd(0.08, 0.22)})`
        ctx.lineWidth = rnd(1, 3.2)
        ctx.beginPath()
        const y = rnd(0, 256)
        ctx.moveTo(0, y)
        for (let x = 0; x <= 256; x += 32) ctx.lineTo(x, y + Math.sin((x + i * 24) / 26) * rnd(3, 9))
        ctx.stroke()
      }
      for (let i = 0; i < 3; i++) {
        ctx.strokeStyle = 'rgba(62,40,26,0.5)'
        ctx.lineWidth = 2
        ctx.beginPath(); ctx.ellipse(rnd(20, 236), rnd(20, 236), rnd(3, 7), rnd(8, 16), rnd(0, 3), 0, Math.PI * 2); ctx.stroke()
      }
      break
    }
    case 'oak': {
      // 白橡木：浅底细直纹
      ctx.fillStyle = '#d8bf98'; ctx.fillRect(0, 0, 256, 256)
      for (let y = 0; y < 256; y += 4) {
        ctx.fillStyle = `rgba(150,116,76,${rnd(0.03, 0.1)})`
        ctx.fillRect(0, y, 256, rnd(0.8, 2))
      }
      for (let i = 0; i < 40; i++) {
        ctx.strokeStyle = `rgba(122,92,58,${rnd(0.05, 0.14)})`
        ctx.lineWidth = 1
        ctx.beginPath()
        const y = rnd(0, 256)
        ctx.moveTo(0, y); ctx.bezierCurveTo(86, y - 6, 170, y + 6, 256, y)
        ctx.stroke()
      }
      break
    }
    case 'terrazzo': {
      // 水磨石：暖白底 + 彩色石粒
      ctx.fillStyle = '#e6e2d8'; ctx.fillRect(0, 0, 256, 256)
      const chips = ['#8f8a80', '#b9a892', '#7d8b84', '#c07a5e', '#6f7f96', '#d6c9ae']
      for (let i = 0; i < 420; i++) {
        ctx.fillStyle = chips[Math.floor(rnd(0, chips.length))]
        ctx.globalAlpha = rnd(0.35, 0.8)
        const x = rnd(0, 256), y = rnd(0, 256), s = rnd(1.5, 6)
        ctx.beginPath(); ctx.ellipse(x, y, s, s * rnd(0.5, 1), rnd(0, 3), 0, Math.PI * 2); ctx.fill()
      }
      ctx.globalAlpha = 1
      break
    }
    case 'brick': {
      // 砖纹：错缝砖块 + 浅灰勾缝
      ctx.fillStyle = '#d9c7b4'; ctx.fillRect(0, 0, 256, 256)
      const bh = 32, bw = 64
      for (let row = 0; row < 8; row++) {
        const offset = row % 2 ? -bw / 2 : 0
        for (let col = -1; col < 5; col++) {
          const x = col * bw + offset + 2, y = row * bh + 2
          ctx.fillStyle = `rgb(${Math.round(rnd(150, 185))},${Math.round(rnd(88, 112))},${Math.round(rnd(70, 88))})`
          ctx.fillRect(x, y, bw - 4, bh - 4)
        }
      }
      break
    }
    case 'brass': {
      // 黄铜：暖金底 + 横向拉丝
      ctx.fillStyle = '#b58b3f'; ctx.fillRect(0, 0, 256, 256)
      const grad = ctx.createLinearGradient(0, 0, 0, 256)
      grad.addColorStop(0, 'rgba(255,232,170,0.28)')
      grad.addColorStop(0.5, 'rgba(120,84,28,0.18)')
      grad.addColorStop(1, 'rgba(255,238,190,0.24)')
      ctx.fillStyle = grad; ctx.fillRect(0, 0, 256, 256)
      for (let i = 0; i < 800; i++) {
        ctx.fillStyle = `rgba(255,244,210,${rnd(0.03, 0.12)})`
        ctx.fillRect(0, rnd(0, 256), 256, rnd(0.5, 1.4))
      }
      break
    }
    case 'chrome': {
      // 镀铬：冷银底 + 竖向高光带
      const g2 = ctx.createLinearGradient(0, 0, 256, 0)
      g2.addColorStop(0, '#aeb6bd'); g2.addColorStop(0.35, '#eef2f5')
      g2.addColorStop(0.55, '#c3cad1'); g2.addColorStop(0.8, '#f6f9fb'); g2.addColorStop(1, '#a8b0b8')
      ctx.fillStyle = g2; ctx.fillRect(0, 0, 256, 256)
      for (let i = 0; i < 260; i++) {
        ctx.fillStyle = `rgba(255,255,255,${rnd(0.05, 0.16)})`
        ctx.fillRect(rnd(0, 256), 0, rnd(0.5, 1.6), 256)
      }
      break
    }
    case 'wool': {
      // 羊毛：暖灰底 + 卷曲绒圈
      ctx.fillStyle = '#cfc7b6'; ctx.fillRect(0, 0, 256, 256)
      for (let i = 0; i < 1600; i++) {
        ctx.strokeStyle = `rgba(${Math.round(rnd(150, 200))},${Math.round(rnd(142, 190))},${Math.round(rnd(128, 172))},0.5)`
        ctx.lineWidth = 1
        ctx.beginPath()
        const x = rnd(0, 256), y = rnd(0, 256), r = rnd(1.5, 4)
        ctx.arc(x, y, r, rnd(0, 6), rnd(3, 6))
        ctx.stroke()
      }
      break
    }
    case 'suede': {
      // 翻毛皮：哑光驼色 + 绒面明暗斑
      ctx.fillStyle = '#8d6e5a'; ctx.fillRect(0, 0, 256, 256)
      for (let i = 0; i < 40; i++) {
        ctx.fillStyle = `rgba(${Math.round(rnd(150, 190))},${Math.round(rnd(118, 150))},${Math.round(rnd(98, 126))},0.1)`
        ctx.beginPath(); ctx.arc(rnd(0, 256), rnd(0, 256), rnd(14, 46), 0, Math.PI * 2); ctx.fill()
      }
      for (let i = 0; i < 3000; i++) {
        ctx.fillStyle = `rgba(60,42,32,${rnd(0.02, 0.06)})`
        ctx.fillRect(rnd(0, 256), rnd(0, 256), 1.5, 1.5)
      }
      break
    }
    case 'cork': {
      // 软木：暖棕底 + 深浅木栓颗粒
      ctx.fillStyle = '#c9a878'; ctx.fillRect(0, 0, 256, 256)
      for (let i = 0; i < 2600; i++) {
        const dark = Math.random() < 0.55
        ctx.fillStyle = dark ? `rgba(120,88,52,${rnd(0.15, 0.4)})` : `rgba(240,220,180,${rnd(0.15, 0.4)})`
        const x = rnd(0, 256), y = rnd(0, 256), s = rnd(1, 3.4)
        ctx.beginPath(); ctx.ellipse(x, y, s, s * rnd(0.6, 1), rnd(0, 3), 0, Math.PI * 2); ctx.fill()
      }
      break
    }
    case 'acrylic': {
      // 亚克力：柔和浅色 + 斜向柔光
      ctx.fillStyle = '#dfe9ec'; ctx.fillRect(0, 0, 256, 256)
      for (let i = -256; i < 512; i += 60) {
        const g3 = ctx.createLinearGradient(i, 0, i + 60, 256)
        g3.addColorStop(0, 'rgba(255,255,255,0)')
        g3.addColorStop(0.5, `rgba(255,255,255,${rnd(0.1, 0.2)})`)
        g3.addColorStop(1, 'rgba(255,255,255,0)')
        ctx.fillStyle = g3
        ctx.beginPath(); ctx.moveTo(i, 0); ctx.lineTo(i + 34, 0); ctx.lineTo(i + 290, 256); ctx.lineTo(i + 256, 256); ctx.fill()
      }
      break
    }
    case 'stainless': {
      // 拉丝不锈钢：冷亮银底 + 横向渐变 + 细密竖向拉丝
      const gS = ctx.createLinearGradient(0, 0, 256, 0)
      gS.addColorStop(0, '#c7ccd2'); gS.addColorStop(0.5, '#e8ecef'); gS.addColorStop(1, '#c2c8cf')
      ctx.fillStyle = gS; ctx.fillRect(0, 0, 256, 256)
      for (let i = 0; i < 1400; i++) {
        const g = Math.random() < 0.5 ? 255 : 90
        ctx.fillStyle = `rgba(${g},${g},${g},${rnd(0.02, 0.07)})`
        ctx.fillRect(rnd(0, 256), 0, rnd(0.4, 1.2), 256)
      }
      break
    }
    case 'copper': {
      // 铜：暖铜底 + 冷暖渐变 + 横向细拉丝 + 氧化斑点
      ctx.fillStyle = '#b0714a'; ctx.fillRect(0, 0, 256, 256)
      const gC = ctx.createLinearGradient(0, 0, 0, 256)
      gC.addColorStop(0, 'rgba(255,196,140,0.3)')
      gC.addColorStop(0.55, 'rgba(120,58,28,0.22)')
      gC.addColorStop(1, 'rgba(255,206,150,0.22)')
      ctx.fillStyle = gC; ctx.fillRect(0, 0, 256, 256)
      for (let i = 0; i < 900; i++) {
        ctx.fillStyle = `rgba(255,226,180,${rnd(0.03, 0.1)})`
        ctx.fillRect(0, rnd(0, 256), 256, rnd(0.4, 1.2))
      }
      for (let i = 0; i < 26; i++) {
        ctx.fillStyle = `rgba(96,52,26,${rnd(0.06, 0.16)})`
        ctx.beginPath(); ctx.arc(rnd(0, 256), rnd(0, 256), rnd(4, 16), 0, Math.PI * 2); ctx.fill()
      }
      break
    }
    case 'gold': {
      // 金色：金底 + 高光渐变 + 细拉丝
      const gG = ctx.createLinearGradient(0, 0, 256, 256)
      gG.addColorStop(0, '#d9b25f'); gG.addColorStop(0.45, '#f0d489')
      gG.addColorStop(0.7, '#c99b45'); gG.addColorStop(1, '#e8c878')
      ctx.fillStyle = gG; ctx.fillRect(0, 0, 256, 256)
      for (let i = 0; i < 1100; i++) {
        const light = Math.random() < 0.6
        ctx.fillStyle = light ? `rgba(255,244,200,${rnd(0.03, 0.12)})` : `rgba(150,108,40,${rnd(0.03, 0.1)})`
        ctx.fillRect(rnd(0, 256), 0, rnd(0.4, 1.2), 256)
      }
      break
    }
    case 'blackmetal': {
      // 哑光黑金属：炭黑底 + 细腻颗粒 + 微弱竖向拉丝
      ctx.fillStyle = '#26282b'; ctx.fillRect(0, 0, 256, 256)
      for (let i = 0; i < 3200; i++) {
        const g = Math.random() < 0.5 ? 40 : 90
        ctx.fillStyle = `rgba(${g},${g},${g},${rnd(0.03, 0.08)})`
        ctx.fillRect(rnd(0, 256), rnd(0, 256), 1.6, 1.6)
      }
      for (let i = 0; i < 500; i++) {
        ctx.fillStyle = `rgba(255,255,255,${rnd(0.01, 0.04)})`
        ctx.fillRect(rnd(0, 256), 0, rnd(0.4, 1), 256)
      }
      break
    }
    case 'carpaint': {
      // 汽车漆面：中性低饱和底漆（由材质 color 相乘染色，支持任意漆色）
      // + 铝粉细粒 + 清漆斜向高光带
      ctx.fillStyle = '#d9d7d3'; ctx.fillRect(0, 0, 256, 256)
      const gP = ctx.createLinearGradient(0, 0, 0, 256)
      gP.addColorStop(0, 'rgba(255,255,255,0.25)')
      gP.addColorStop(0.5, 'rgba(40,40,40,0.16)')
      gP.addColorStop(1, 'rgba(255,255,255,0.18)')
      ctx.fillStyle = gP; ctx.fillRect(0, 0, 256, 256)
      for (let i = 0; i < 4200; i++) {
        const light = Math.random() < 0.5
        ctx.fillStyle = light ? `rgba(255,255,255,${rnd(0.05, 0.16)})` : `rgba(30,30,30,${rnd(0.05, 0.16)})`
        ctx.fillRect(rnd(0, 256), rnd(0, 256), rnd(0.6, 1.6), rnd(0.6, 1.6))
      }
      for (let i = -256; i < 512; i += 90) {
        const gs = ctx.createLinearGradient(i, 0, i + 90, 256)
        gs.addColorStop(0, 'rgba(255,255,255,0)')
        gs.addColorStop(0.5, `rgba(255,255,255,${rnd(0.05, 0.12)})`)
        gs.addColorStop(1, 'rgba(255,255,255,0)')
        ctx.fillStyle = gs
        ctx.fillRect(i, 0, 90, 256)
      }
      break
    }
    default:
      return null
  }
  const t = new THREE.CanvasTexture(c)
  t.colorSpace = THREE.SRGBColorSpace
  t.wrapS = t.wrapT = THREE.RepeatWrapping
  return t
}

// ---- 地板 PBR 材质（酷家乐质感）：clearcoat 模拟木地板漆面 / 大理石瓷砖釉面 ----
// 纹理图颜色已烘焙，color 用白色相乘保留原色（用户自定义 floorColor 时叠加调色）

// 800×800 地砖：真实大理石/石材纹理（CC0 来自 ambientCG）+ 砖缝线合成。
// 贴图尺寸 1024，UV 平铺 80cm/块；砖缝线通过 Canvas 在贴图边缘画一条细缝。
const tile800TextureCache = new Map()   // preset -> CanvasTexture
const tile800BumpCache = new Map()

// 砖缝线配色（与 5 种底色匹配的缝色）
const TILE800_GROUT = {
  tile800white: '#c8c4bc',
  tile800gray: '#a8acb0',
  tile800dark: '#2a2c30',
  tile800beige: '#c0b49e',
  tile800coffee: '#4a3828',
}

// 异步加载真实大理石贴图 → Canvas 合成砖缝线 → 返回 CanvasTexture（可重复平铺）
async function loadTile800Texture(preset) {
  if (tile800TextureCache.has(preset)) return tile800TextureCache.get(preset)
  const url = `/textures/floor/${preset}.jpg`
  const img = await new THREE.TextureLoader().loadAsync(url).catch(() => null)
  if (!img) return null
  // 用 Canvas 把贴图缩放到 512，并在边缘画砖缝线（模拟 800×800 地砖的缝）
  const size = 512
  const c = document.createElement('canvas')
  c.width = c.height = size
  const ctx = c.getContext('2d')
  // 贴图画满（边缘外扩 4px 防止 UV 平铺时露白边）
  ctx.drawImage(img.image, -4, -4, size + 8, size + 8)
  // 砖缝线：四边各画 2px 缝
  const grout = TILE800_GROUT[preset] || '#c8c4bc'
  ctx.fillStyle = grout
  ctx.fillRect(0, 0, size, 2)             // 顶边
  ctx.fillRect(0, size - 2, size, 2)       // 底边
  ctx.fillRect(0, 0, 2, size)             // 左边
  ctx.fillRect(size - 2, 0, 2, size)       // 右边
  // 生成 CanvasTexture（一张图 = 一块 80cm 砖，wrapS/T 重复平铺）
  const tex = new THREE.CanvasTexture(c)
  tex.colorSpace = THREE.SRGBColorSpace
  tex.wrapS = tex.wrapT = THREE.RepeatWrapping
  tex.anisotropy = renderer ? renderer.capabilities.getMaxAnisotropy() : 8
  tile800TextureCache.set(preset, tex)
  // bumpMap：砖缝凹凸（细线）
  const bc = document.createElement('canvas')
  bc.width = bc.height = size
  const bctx = bc.getContext('2d')
  bctx.fillStyle = '#808080'   // 中性灰（无凹凸）
  bctx.fillRect(0, 0, size, size)
  bctx.fillStyle = '#000000'   // 缝为凹（黑）
  bctx.fillRect(0, 0, size, 2)
  bctx.fillRect(0, size - 2, size, 2)
  bctx.fillRect(0, 0, 2, size)
  bctx.fillRect(size - 2, 0, 2, size)
  const bump = new THREE.CanvasTexture(bc)
  bump.wrapS = bump.wrapT = THREE.RepeatWrapping
  tile800BumpCache.set(preset, bump)
  return tex
}

function makeFloorMaterial(preset, colorHex) {
  const userTint = colorHex || '#ffffff'
  const color = new THREE.Color(userTint)
  const maxAniso = renderer ? renderer.capabilities.getMaxAnisotropy() : 8
  switch (preset) {
    case 'wood': {
      const tex = proceduralFloorTexture()         // 精细木条拼板（优于家具纹理）
      tex.anisotropy = maxAniso
      const bump = proceduralBumpTexture('floorwood', 512)
      bump.repeat.copy(tex.repeat)
      return new THREE.MeshPhysicalMaterial({
        color, map: tex, bumpMap: bump, bumpScale: 0.9,
        roughness: 0.5, metalness: 0,
        clearcoat: 0.35, clearcoatRoughness: 0.45,
        envMapIntensity: 0.7,
      })
    }
    case 'marble': {
      const tex = proceduralFurnitureTexture('marble')
      tex.repeat.set(1.5, 1.5); tex.anisotropy = maxAniso
      const bump = proceduralBumpTexture('marble', 256); bump.repeat.copy(tex.repeat)
      return new THREE.MeshPhysicalMaterial({
        color, map: tex, bumpMap: bump, bumpScale: 0.4,
        roughness: 0.2, metalness: 0,
        clearcoat: 0.8, clearcoatRoughness: 0.18,
        envMapIntensity: 0.9,
      })
    }
    case 'tile': {
      const tex = proceduralFurnitureTexture('tile')
      tex.repeat.set(4, 4); tex.anisotropy = maxAniso
      const bump = proceduralBumpTexture('tile', 256); bump.repeat.copy(tex.repeat)
      return new THREE.MeshPhysicalMaterial({
        color, map: tex, bumpMap: bump, bumpScale: 1.6,
        roughness: 0.16, metalness: 0,
        clearcoat: 0.65, clearcoatRoughness: 0.15,
        envMapIntensity: 0.85,
      })
    }
    case 'concrete': {
      const tex = proceduralFurnitureTexture('concrete')
      tex.repeat.set(1.5, 1.5); tex.anisotropy = maxAniso
      const bump = proceduralBumpTexture('concrete', 256); bump.repeat.copy(tex.repeat)
      return new THREE.MeshStandardMaterial({
        color, map: tex, bumpMap: bump, bumpScale: 1.0,
        roughness: 0.88, metalness: 0,
        envMapIntensity: 0.4,
      })
    }
    case 'herringbone': {
      const tex = proceduralFloorTexture('herringbone'); tex.anisotropy = maxAniso
      const bump = proceduralBumpTexture('herringbone', 512); bump.repeat.copy(tex.repeat)
      return new THREE.MeshPhysicalMaterial({
        color, map: tex, bumpMap: bump, bumpScale: 0.8,
        roughness: 0.48, metalness: 0,
        clearcoat: 0.35, clearcoatRoughness: 0.4,
        envMapIntensity: 0.7,
      })
    }
    case 'cementtile': {
      const tex = proceduralFloorTexture('cementtile'); tex.anisotropy = maxAniso
      const bump = proceduralBumpTexture('tile', 512); bump.repeat.copy(tex.repeat)
      return new THREE.MeshPhysicalMaterial({
        color, map: tex, bumpMap: bump, bumpScale: 0.7,
        roughness: 0.3, metalness: 0,
        clearcoat: 0.55, clearcoatRoughness: 0.25,
        envMapIntensity: 0.8,
      })
    }
    // ---- 800×800mm 地砖（5 种底色变体，真实大理石贴图 + 砖缝线）----
    // 贴图在 loadTile800Texture 异步加载（首次进入 3D 预览时触发），
    // 未加载完成时先回退灰色纯色，加载完成后 buildArchitecture 重建即可看到真实贴图。
    case 'tile800white': {
      const tex = tile800TextureCache.get('tile800white')
      const bump = tile800BumpCache.get('tile800white')
      if (!tex) return new THREE.MeshStandardMaterial({ color: new THREE.Color('#f2f0ec'), roughness: 0.3 })
      if (bump) bump.repeat.copy(tex.repeat)
      return new THREE.MeshPhysicalMaterial({
        color, map: tex, bumpMap: bump || null, bumpScale: 1.2,
        roughness: 0.18, metalness: 0,
        clearcoat: 0.7, clearcoatRoughness: 0.12,
        envMapIntensity: 0.85,
      })
    }
    case 'tile800gray': {
      const tex = tile800TextureCache.get('tile800gray')
      const bump = tile800BumpCache.get('tile800gray')
      if (!tex) return new THREE.MeshStandardMaterial({ color: new THREE.Color('#c9cccf'), roughness: 0.2 })
      if (bump) bump.repeat.copy(tex.repeat)
      return new THREE.MeshPhysicalMaterial({
        color, map: tex, bumpMap: bump || null, bumpScale: 1.0,
        roughness: 0.12, metalness: 0,
        clearcoat: 0.85, clearcoatRoughness: 0.08,
        envMapIntensity: 0.95,
      })
    }
    case 'tile800dark': {
      const tex = tile800TextureCache.get('tile800dark')
      const bump = tile800BumpCache.get('tile800dark')
      if (!tex) return new THREE.MeshStandardMaterial({ color: new THREE.Color('#5a5e64'), roughness: 0.85 })
      if (bump) bump.repeat.copy(tex.repeat)
      return new THREE.MeshStandardMaterial({
        color, map: tex, bumpMap: bump || null, bumpScale: 2.2,
        roughness: 0.85, metalness: 0,
        envMapIntensity: 0.35,
      })
    }
    case 'tile800beige': {
      const tex = tile800TextureCache.get('tile800beige')
      const bump = tile800BumpCache.get('tile800beige')
      if (!tex) return new THREE.MeshStandardMaterial({ color: new THREE.Color('#e8dcc8'), roughness: 0.3 })
      if (bump) bump.repeat.copy(tex.repeat)
      return new THREE.MeshPhysicalMaterial({
        color, map: tex, bumpMap: bump || null, bumpScale: 1.1,
        roughness: 0.22, metalness: 0,
        clearcoat: 0.65, clearcoatRoughness: 0.18,
        envMapIntensity: 0.8,
      })
    }
    case 'tile800coffee': {
      const tex = tile800TextureCache.get('tile800coffee')
      const bump = tile800BumpCache.get('tile800coffee')
      if (!tex) return new THREE.MeshStandardMaterial({ color: new THREE.Color('#6e5540'), roughness: 0.4 })
      if (bump) bump.repeat.copy(tex.repeat)
      return new THREE.MeshPhysicalMaterial({
        color, map: tex, bumpMap: bump || null, bumpScale: 1.4,
        roughness: 0.35, metalness: 0,
        clearcoat: 0.5, clearcoatRoughness: 0.25,
        envMapIntensity: 0.7,
      })
    }
    case 'terrazzo': {
      const tex = proceduralFloorTexture('terrazzo'); tex.anisotropy = maxAniso
      const bump = proceduralBumpTexture('terrazzo', 512); bump.repeat.copy(tex.repeat)
      return new THREE.MeshPhysicalMaterial({
        color, map: tex, bumpMap: bump, bumpScale: 0.9,
        roughness: 0.4, metalness: 0,
        clearcoat: 0.3, clearcoatRoughness: 0.35,
        envMapIntensity: 0.7,
      })
    }
    case 'carpet': {
      const tex = proceduralFloorTexture('carpet'); tex.anisotropy = maxAniso
      const bump = proceduralBumpTexture('carpet', 512); bump.repeat.copy(tex.repeat)
      return new THREE.MeshStandardMaterial({
        color, map: tex, bumpMap: bump, bumpScale: 1.2,
        roughness: 0.98, metalness: 0,
        envMapIntensity: 0.4,
      })
    }
    default:
      return new THREE.MeshStandardMaterial({
        color: new THREE.Color(colorHex || '#8a7a64'),
        roughness: 0.8, metalness: 0, envMapIntensity: 0.5,
      })
  }
}

// 初始视角：与 2D 一致地框住整块画布地面（canvas.w × canvas.h），
// 使背景底图/地面在 2D 与 3D 下的显示大小保持一致。
// 取景缩放：原生内嵌（WebView 窄竖屏舞台）时把相机拉近一点，模型不至于缩在中间
let fitScale = 1
// 只算不落：fit 之后相机该在哪（不做实际赋值，供缓动补间用）
function fitCameraPosition() {
  const W = props.canvas.w, H = props.canvas.h
  const radius = Math.hypot(W, H) / 2
  const vFov = (camera.fov * Math.PI) / 180
  const aspect = camera.aspect || 1
  const hFov = 2 * Math.atan(Math.tan(vFov / 2) * aspect)
  const dist = (radius / Math.sin(Math.min(vFov, hFov) / 2)) * fitScale
  const pitch = 50 * Math.PI / 180
  return new THREE.Vector3(0, dist * Math.sin(pitch), dist * Math.cos(pitch))
}

// 相机补间：原生壳里舞台高度连续变化时，取景跟着平滑过渡，而不是一帧切过去
let camTweenRaf = 0
function animateCameraTo(pos, target, ms = 320) {
  if (!camera || !controls || !pos) return
  const from = camera.position.clone()
  const fromTarget = controls.target.clone()
  const toTarget = target ? target.clone() : controls.target.clone()
  const t0 = performance.now()
  if (camTweenRaf) cancelAnimationFrame(camTweenRaf)
  const ease = (k) => (k < 0.5 ? 2 * k * k : 1 - Math.pow(-2 * k + 2, 2) / 2)
  const step = () => {
    const k = Math.min(1, (performance.now() - t0) / ms)
    const e = ease(k)
    camera.position.lerpVectors(from, pos, e)
    controls.target.lerpVectors(fromTarget, toTarget, e)
    camera.lookAt(controls.target)
    controls.update()
    camTweenRaf = k < 1 ? requestAnimationFrame(step) : 0
  }
  step()
}

function fitCamera() {
  if (!camera) return
  camera.position.copy(fitCameraPosition())
  // 轨道中心必须先归零：否则 recenter 会以旧的（聚焦过的）target 为准，
  // 相机被平移 + lookAt 到偏心的目标，模型会斜着跑偏。
  if (controls) controls.target.set(0, 0, 0)
  camera.lookAt(0, 0, 0)
  recenterFitVertical()
}

// 取景后纵向居中：户型是「躺着的宽扁体」，而舞台在手机上是很高的竖条，
// 只按包围球算距离会让模型贴在画面上半部分、下方留一大片空。
// 这里把模型实际投影的上下边界量出来，沿相机屏幕向上的方向平移相机+目标，
// 让模型在可视高度里正中（迭代两次就收敛）。
let fitBoxCache = null
function contentBox() {
  if (fitBoxCache && !fitBoxCache.isEmpty()) return fitBoxCache
  if (!THREE || !scene) return null
  const box = new THREE.Box3()
  for (const g of [archGroup, furnitureGroup]) {
    if (g && g.visible) box.expandByObject(g)
  }
  if (box.isEmpty()) return null
  fitBoxCache = box
  return box
}
function recenterFitVertical() {
  if (!camera || !controls || !THREE) return
  const box = contentBox()
  if (!box) return
  const corners = []
  for (const x of [box.min.x, box.max.x]) {
    for (const y of [box.min.y, box.max.y]) {
      for (const z of [box.min.z, box.max.z]) corners.push(new THREE.Vector3(x, y, z))
    }
  }
  const up = new THREE.Vector3()
  const p = new THREE.Vector3()
  for (let i = 0; i < 2; i++) {
    camera.updateMatrixWorld(true)
    camera.updateProjectionMatrix()
    let minY = Infinity
    let maxY = -Infinity
    for (const c of corners) {
      p.copy(c).project(camera)
      if (p.y < minY) minY = p.y
      if (p.y > maxY) maxY = p.y
    }
    const mid = (minY + maxY) / 2 // -1 底 / +1 顶
    if (!Number.isFinite(mid) || Math.abs(mid) < 0.006) break
    const dist = camera.position.distanceTo(controls.target)
    const worldPerNdc = dist * Math.tan((camera.fov * Math.PI) / 360)
    // 屏幕上方 = 相机局部 up；相机往上挪 → 画面内容往下走
    up.set(0, 1, 0).applyQuaternion(camera.quaternion).normalize()
    const shift = (-mid * worldPerNdc) / 2
    camera.position.addScaledVector(up, shift)
    controls.target.addScaledVector(up, shift)
    camera.lookAt(controls.target)
  }
  controls.update()
}

// ---- 相机视角预设（酷家乐式）：kind = top 鸟瞰 / eye 人视透视 / front 立面 / reset 重置 ----
function viewDistance() {
  const W = props.canvas.w, H = props.canvas.h
  const radius = Math.hypot(W, H) / 2
  const vFov = camera.fov * Math.PI / 180
  const aspect = camera.aspect || 1
  const hFov = 2 * Math.atan(Math.tan(vFov / 2) * aspect)
  return radius / Math.sin(Math.min(vFov, hFov) / 2)
}
function setViewPreset(kind) {
  if (!camera || !controls) return
  const dist = viewDistance()
  const target = controls.target.clone()
  target.y = 0
  if (kind === 'reset') {
    controls.target.set(0, 0, 0)
    fitCamera()
    controls.update()
    updateCompass()
    return
  }
  if (kind === 'top') {
    // 鸟瞰：高俯角（约 65°）
    camera.position.set(target.x, dist * 0.91, target.z + dist * 0.42)
  } else if (kind === 'eye') {
    // 人视透视：低俯角（约 22°），目标点贴近地面
    camera.position.set(target.x, dist * 0.38, target.z + dist * 0.93)
  } else if (kind === 'front') {
    // 立面：人眼高度（≈1.6m=160）正看，目标点同样抬高
    camera.position.set(target.x, 160, target.z + dist)
    target.y = 140
  }
  controls.target.copy(target)
  controls.update()
  updateCompass()
}

// 罗盘：把世界 X/Z 轴投影到相机屏幕空间，得到屏幕方向与透视缩短长度
function updateCompass() {
  if (!camera || !THREE) return
  camera.updateMatrixWorld()
  const inv = camera.matrixWorld.clone().invert()   // 不依赖渲染帧的 matrixWorldInverse，避免慢一帧
  const dir = (x, z) => {
    const v = new THREE.Vector3(x, 0, z).transformDirection(inv)   // 已归一化
    const mag = Math.min(1, Math.hypot(v.x, v.y))                  // 俯视=1，侧视→0
    const len = 5 + 17 * mag
    const ang = Math.atan2(-v.y, v.x)                              // 屏幕 y 向下
    const px = Math.cos(ang) * len
    const py = Math.sin(ang) * len
    return { x: px, y: py, lx: px * 1.32, ly: py * 1.32 }
  }
  const ex = dir(1, 0)
  const ez = dir(0, 1)
  compassAxes.value = [
    { label: 'X', color: '#e5484d', ...ex },
    { label: 'Z', color: '#3b82f6', ...ez },
  ]
}

// ---- 渲染出图：临时提升绘图缓冲分辨率渲染一帧 → PNG 下载（仅 WebGL 画面，不含 DOM 设备图标） ----
const capturing = ref(false)
function onCapture() {
  if (capturing.value || !renderer || !holder.value) return
  capturing.value = true
  const SCALE = 2
  const w = holder.value.clientWidth, h = holder.value.clientHeight
  const oldPR = renderer.getPixelRatio()
  renderer.setPixelRatio(oldPR * SCALE)
  renderer.setSize(w, h, false)          // 更新缓冲，不改画布 CSS 尺寸
  renderer.render(scene, camera)
  const url = renderer.domElement.toDataURL('image/png')
  renderer.setPixelRatio(oldPR)
  renderer.setSize(w, h, false)
  const a = document.createElement('a')
  a.href = url
  a.download = `${props.floor.name || 'floorplan'}-3d.png`
  document.body.appendChild(a); a.click(); a.remove()
  setTimeout(() => capturing.value = false, 500)
}

// ---- 导出 3D 模型：把当前楼层可见的模型内容（墙体/房间/地板/门窗 + 家具 + 灯光）
//      克隆成独立节点树，用 GLTFExporter 导出为二进制 .glb（可被 Blender 等打开）。
//      只导出模型内容，排除网格线/坐标轴/编辑手柄/草稿/尺寸标注等辅助对象；
//      克隆节点与材质，避免导出过程污染正在渲染的原场景。
const exportingModel = ref(false)
async function onExportModel() {
  if (exportingModel.value || !THREE) return
  const members = [archGroup, furnitureGroup, placedLightsGroup].filter(Boolean)
  if (!members.length) return
  exportingModel.value = true
  try {
    const { GLTFExporter } = await import('three/examples/jsm/exporters/GLTFExporter.js')
    const exportRoot = new THREE.Group()
    exportRoot.name = props.floor.name || 'floorplan'
    members.forEach((g) => exportRoot.add(g.clone(true)))
    // 清理不适合导出的对象：CSS2D 文字标签不是 3D 几何；环境贴图无法被导出器序列化。
    // 材质先 clone 再改，避免把共享材质上的 envMap 清空而影响原场景。
    const drop = []
    exportRoot.traverse((o) => {
      if (o.isCSS2DObject) { drop.push(o); return }
      if (o.material) {
        const src = Array.isArray(o.material) ? o.material : [o.material]
        const cloned = src.map((m) => {
          if (!m) return m
          const c = m.clone()
          if (c.envMap) c.envMap = null
          return c
        })
        o.material = Array.isArray(o.material) ? cloned : cloned[0]
      }
    })
    drop.forEach((o) => o.parent && o.parent.remove(o))
    exportRoot.updateMatrixWorld(true)
    const exporter = new GLTFExporter()
    const buffer = await new Promise((resolve, reject) => {
      exporter.parse(exportRoot, (res) => resolve(res), (err) => reject(err), { binary: true })
    })
    if (!(buffer instanceof ArrayBuffer)) throw new Error('导出结果为空')
    const blob = new Blob([buffer], { type: 'model/gltf-binary' })
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = `${props.floor.name || 'floorplan'}-3d.glb`
    document.body.appendChild(a); a.click(); a.remove()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
  } catch (e) {
    console.error('[floorplan] 导出 3D 模型失败', e)
  } finally {
    setTimeout(() => exportingModel.value = false, 500)
  }
}

// 供父组件使用：屏幕坐标 → 文档坐标（家具/设备拖入定位）；zoomToFit 复位视角；
// focusOn 把视角平移到指定文档坐标；appendDraftSegment 接收厘米与可选角度
defineExpose({
  clientToPlan: (clientX, clientY) => planPoint(clientX, clientY),
  zoomToFit: () => setViewPreset('reset'),
  focusOn: (x, y) => focusOn(x, y),
  appendDraftSegment: (lenCm, angleDeg) => appendDraftSegment(lenCm, angleDeg),
  finishDraft: () => finishDraft(),
  // 撤销草稿最后一点（画墙/房间/地板多段编辑时回退一段）。
  // 剩最后一点时清空草稿（等同取消本次绘制）。返回当前剩余点数，供 UI 更新。
  undoDraftPoint: () => {
    if (!draft.points.length) return 0
    draft.points.pop()
    updateDraftVisual()
    return draft.points.length
  },
  clearDraft: () => clearDraft(),
  // ---- 原生内嵌（?embed=1）用 ----
  // 设备图标的屏幕位置（相对画布左上，CSS px），原生浮标据此对齐；
  // 元素不可见（被裁掉/未就位）时不返回，原生那边自然就不画浮标。
  projectDeviceAnchors: () => {
    if (!holder.value || !camera) return []
    const rect = holder.value.getBoundingClientRect()
    const out = []
    for (const n of deviceNodes) {
      const el = n.obj && n.obj.element
      if (!el || el.style.display === 'none' || el.style.visibility === 'hidden') continue
      const r = el.getBoundingClientRect()
      if (!r.width || !r.height) continue
      const x = r.left + r.width / 2 - rect.left
      const y = r.top + r.height / 2 - rect.top
      if (x < -60 || y < -60 || x > rect.width + 60 || y > rect.height + 60) continue
      out.push({ id: n.id, x: Math.round(x * 10) / 10, y: Math.round(y * 10) / 10, s: Math.round(Math.max(28, r.width)) })
    }
    return out
  },
  holdWidth: () => (holder.value ? holder.value.getBoundingClientRect().width : 0),
  // 原生 APK 主题色 → 舞台底色（空串恢复户型文档里的渲染背景）
  setSceneBg: (hex) => {
    themeBgOverride = /^#[0-9a-f]{6}$/i.test(hex || '') ? hex : ''
    applyRenderBackground()
  },
  setFitScale: (v) => {
    fitScale = Number(v) > 0 ? Number(v) : 1
    if (camera && controls) {
      fitCamera()
      controls.update()
    }
  },
  // 内嵌壳里可视带高度逐帧变化时用：立刻把相机贴到当前尺寸的最合适取景（不做补间）。
  // 逐帧直贴才是连续的（每帧尺寸都不同，做补间会一直在追一个移动的目标，反而滞后）。
  fitNow: () => {
    if (!camera || !controls) return
    fitCamera()
    controls.update()
    updateCompass()
  },
  // 平面/三维：平面=近正俯视（相机拉到目标点正上方），三维=复位默认斜俯视
  // 内嵌壳里舞台高度会随底部面板收起/展开连续变化，这里用缓动补间代替硬切，
  // 观感上就是相机平滑地推近/拉远，不会一顿一顿地跳。
  setPlanMode: (on) => {
    if (!camera || !controls) return
    const dist = viewDistance()
    const t = controls.target.clone()
    t.y = 0
    const to = on
      ? new THREE.Vector3(t.x, dist * 1.6 * fitScale, t.z + dist * 0.015 * fitScale)
      : fitCameraPosition()
    animateCameraTo(to, on ? t : new THREE.Vector3(0, 0, 0))
    updateCompass()
  },
  focusDevice: (id) => {
    const dev = (props.floor.devices || []).find((d) => d.id === id)
    if (dev) focusOn(dev.x, dev.y)
  },
})

// 视角聚焦到文档坐标：相机与轨道中心同步平移，保持当前俯角与距离
function focusOn(x, y) {
  if (!camera || !controls || !THREE) return
  const sp = toScene(x, y)
  const target = new THREE.Vector3(sp.x, 0, sp.z)
  const delta = target.clone().sub(controls.target)
  controls.target.add(delta)
  camera.position.add(delta)
  controls.update()
}

const viewBtns = [
  { kind: 'top', icon: 'map', title: '鸟瞰视图' },
  { kind: 'eye', icon: 'photo_camera', title: '人视透视' },
  { kind: 'front', icon: 'wall', title: '立面视图' },
  { kind: 'reset', icon: 'center_focus_strong', title: '重置视角' },
  { kind: 'shot', icon: 'image', title: '导出渲染图 PNG（2x 高清）' },
  { kind: 'model', icon: 'view_in_ar', title: '导出 3D 模型 GLB（墙体/家具/灯光）' },
]

async function init() {
  const [three, orbit, css2d, objloader, mtlloader, gltfloader, roomEnvMod] = await Promise.all([
    import('three'),
    import('three/examples/jsm/controls/OrbitControls.js'),
    import('three/examples/jsm/renderers/CSS2DRenderer.js'),
    import('three/examples/jsm/loaders/OBJLoader.js'),
    import('three/examples/jsm/loaders/MTLLoader.js'),
    import('three/examples/jsm/loaders/GLTFLoader.js'),
    import('three/examples/jsm/environments/RoomEnvironment.js'),
  ])
  THREE = three
  CSS2DObjectCtor = css2d.CSS2DObject
  OBJLoaderCtor = objloader.OBJLoader
  MTLLoaderCtor = mtlloader.MTLLoader
  GLTFLoaderCtor = gltfloader.GLTFLoader
  const el = holder.value
  if (!el) return

  scene = new THREE.Scene()
  applyRenderBackground(props.floor.lighting?.backgroundColor)

  const w = el.clientWidth || 600
  const h = el.clientHeight || 400
  camera = new THREE.PerspectiveCamera(50, w / h, 1, 8000)
  fitCamera()

  renderer = new THREE.WebGLRenderer({ antialias: true })
  renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2))
  renderer.setSize(w, h)
  renderer.shadowMap.enabled = true
  renderer.shadowMap.type = THREE.PCFSoftShadowMap

  // ---- IBL 环境光照（酷家乐式真实感核心）：RoomEnvironment 经 PMREM 预滤波，
  // 所有 PBR 材质按 roughness 获得分级柔和反射；scene.environment 无需逐材质挂 envMap ----
  const pmrem = new THREE.PMREMGenerator(renderer)
  const roomEnv = new roomEnvMod.RoomEnvironment()
  scene.environment = pmrem.fromScene(roomEnv, 0.04).texture
  pmrem.dispose()

  // r186 物理光照：IBL + 直射光 + ACES；较低曝光保留材质与灯池的明暗层次。
  renderer.outputColorSpace = THREE.SRGBColorSpace
  renderer.toneMapping = THREE.ACESFilmicToneMapping
  renderer.toneMappingExposure = 0.95
  el.appendChild(renderer.domElement)

  // CSS2D 层：设备图标 DOM 叠加
  labelRenderer = new css2d.CSS2DRenderer()
  labelRenderer.setSize(w, h)
  Object.assign(labelRenderer.domElement.style, { position: 'absolute', top: '0', left: '0', pointerEvents: 'none' })
  el.appendChild(labelRenderer.domElement)

  controls = new orbit.OrbitControls(camera, renderer.domElement)
  controls.target.set(0, 0, 0)
  controls.maxPolarAngle = Math.PI / 2 - 0.05  // 防穿地
  controls.minDistance = 80
  controls.maxDistance = Math.max(props.canvas.w, props.canvas.h) * 3
  controls.enableDamping = true
  controls.addEventListener('change', updateCompass)   // 视角旋转/缩放时同步方位罗盘

  // 编辑交互：监听挂在 holder 的 capture 阶段（先于画布上的 OrbitControls），
  // 命中可编辑对象时 stopPropagation 并临时关闭 controls，避免拖拽同时旋转视角。
  // 悬浮按钮等非画布目标直接放行。
  floorPlane = new THREE.Plane(new THREE.Vector3(0, 1, 0), 0)
  const holderEl = holder.value
  holderEl.addEventListener('pointerdown', onEditorPointerDown, true)
  holderEl.addEventListener('pointerup', onEditorPointerUp, true)
  holderEl.addEventListener('pointermove', onEditorHover, true)
  holderEl.addEventListener('dblclick', onEditorDblClick, true)
  holderEl.addEventListener('contextmenu', onCanvasContextMenu, true)
  window.addEventListener('keydown', onEditorKeydown)
  // 平移：capture 阶段先于 OrbitControls 拦截中键 / Alt+左键 / 查看态空白左键，
  // 平移期间临时禁用 controls，避免 dolly/旋转冲突
  renderer.domElement.addEventListener('pointerdown', onViewPointerDown, true)
  renderer.domElement.addEventListener('pointerup', onViewPointerUp, true)

  // 架构层 / 家具层：整层重建，互不影响
  archGroup = new THREE.Group()
  furnitureGroup = new THREE.Group()
  placedLightsGroup = new THREE.Group()
  openingPickGroup = new THREE.Group()
  scene.add(archGroup)
  scene.add(furnitureGroup)
  scene.add(placedLightsGroup)
  scene.add(openingPickGroup)
  ensureGrid()
  updateGrid()
  ensureWorldAxes()
  updateWorldAxes()
  updateCompass()
  ensureModelRotateRing()
  updateModelRotateRing()

  buildScene()

  const ro = new ResizeObserver(onResize)
  ro.observe(el)
  resizeObs = ro

  const loop = (frameAt) => {
    const delta = previousFrameAt ? Math.min(0.05, (frameAt - previousFrameAt) / 1000) : 0
    previousFrameAt = frameAt
    motionClock += delta
    updateFurnitureMotion(motionClock)
    controls.update()
    renderer.render(scene, camera)
    labelRenderer.render(scene, camera)
    raf = requestAnimationFrame(loop)
  }
  raf = requestAnimationFrame(loop)
}

let resizeObs = null
function onResize() {
  const el = holder.value
  if (!el || !renderer) return
  const w = el.clientWidth, h = el.clientHeight
  if (!w || !h) return
  camera.aspect = w / h
  camera.updateProjectionMatrix()
  renderer.setSize(w, h)
  labelRenderer.setSize(w, h)
}

// 按楼层 lighting 参数更新光照：环境光 + 半球光（地面反照） + 平行光（阴影/立体感）。
// 半球光让天花板偏冷白、地面反射暖棕，自然过渡，无需环境贴图。
let hemiLight = null
function applyLighting() {
  if (!scene || !THREE) return
  const L = props.floor.lighting || {}
  const environment = Math.max(0, Math.min(1.5, Number(L.environment ?? 0.55)))
  scene.environmentIntensity = environment

  if (!ambientLight) {
    ambientLight = new THREE.AmbientLight(0xffffff, 1)
    scene.add(ambientLight)
  }
  // C4D 风格：AmbientLight 只做最低限度的死黑兜底（0.25），
  // 不再"整体洗白"暗部 → 材质颜色更纯净、明暗层次由主光+半球光+IBL 决定。
  ambientLight.intensity = L.ambient != null ? L.ambient : 0.25
  // 环境光色只影响环境光（模拟天光/环境色温），不再染色主光。
  ambientLight.color.set(L.color || '#ffffff')

  // 半球光：天光（冷白）+ 地光（暖棕），模拟房间自然反射
  if (!hemiLight) {
    hemiLight = new THREE.HemisphereLight(0xfff4e0, 0x5a4a38, 1)
    scene.add(hemiLight)
  }
  // 半球光的天光色跟随环境光色（环境色温），地光保持暖棕不动。
  hemiLight.color.set(L.color || '#fff4e0')
  hemiLight.groundColor.set('#5a4a38').lerp(new THREE.Color('#302b2a'), 0.68)
  // C4D 风格：半球光承担更多"环境反弹"角色（0.15 + 环境项），替代被调低的 AmbientLight
  hemiLight.intensity = 0.15 + environment * 0.32

  if (!dirLight) {
    dirLight = new THREE.DirectionalLight(0xffffff, 1)
    scene.add(dirLight.target)
    dirLight.shadow.mapSize.set(2048, 2048)   // 高清阴影
    const sc = dirLight.shadow.camera
    sc.left = -props.canvas.w; sc.right = props.canvas.w
    sc.top = props.canvas.h; sc.bottom = -props.canvas.h
    sc.near = 1; sc.far = props.canvas.h * 4
    dirLight.shadow.bias = -0.0003
    dirLight.shadow.normalBias = 0.6          // 抑制斜面阴影痤疮
    dirLight.shadow.radius = 4                // PCFSoft 边缘柔化
    scene.add(dirLight)
  }
  const azimuth = ((L.azimuth != null ? L.azimuth : 45) * Math.PI) / 180
  const elevation = (Math.max(12, Math.min(80, L.elevation != null ? L.elevation : 55)) * Math.PI) / 180
  const lightDistance = Math.max(props.canvas.w, props.canvas.h) * 1.25
  const horizontal = Math.cos(elevation) * lightDistance
  dirLight.position.set(Math.sin(azimuth) * horizontal, Math.sin(elevation) * lightDistance, Math.cos(azimuth) * horizontal)
  dirLight.target.position.set(0, 0, 0)
  // C4D 风格：主光从 3.4 降到 2.2，高光更柔和、亮部不易过曝；
  // 亮度补偿交给半球光（天光/地光）+ IBL 环境反射，不再靠主光硬打。
  dirLight.intensity = L.dir != null ? L.dir : 2.2
  // 主光：70% 纯白 + 30% 环境光色混合。
  // 既保留白天/黄昏/夜晚的氛围（暖色主光=阳光偏暖），
  // 又不让材质被严重染色（避免大理石/木纹本色偏色）。
  const mainLightColor = new THREE.Color('#ffffff')
  if (L.color) mainLightColor.lerp(new THREE.Color(L.color), 0.3)
  dirLight.color.copy(mainLightColor)
  dirLight.castShadow = L.shadow !== false
}

// 可编辑灯光：真实 PointLight 负责照亮材质，半透明径向平面负责呈现参考图里的柔和灯池。
function ensureLightGlowTexture() {
  if (lightGlowTexture || !THREE) return lightGlowTexture
  const canvas = document.createElement('canvas')
  canvas.width = canvas.height = 256
  const ctx = canvas.getContext('2d')
  const gradient = ctx.createRadialGradient(128, 128, 0, 128, 128, 128)
  gradient.addColorStop(0, 'rgba(255,255,255,0.82)')
  gradient.addColorStop(0.2, 'rgba(255,255,255,0.55)')
  gradient.addColorStop(0.62, 'rgba(255,255,255,0.12)')
  gradient.addColorStop(1, 'rgba(255,255,255,0)')
  ctx.fillStyle = gradient
  ctx.fillRect(0, 0, 256, 256)
  lightGlowTexture = new THREE.CanvasTexture(canvas)
  return lightGlowTexture
}
function clearPlacedLights() {
  if (placedLightsGroup) {
    for (const node of placedLightNodes) {
      placedLightsGroup.remove(node.root)
      node.glow.geometry.dispose()
      node.glow.material.dispose()
      node.bulb.geometry.dispose()
      node.bulb.material.dispose()
      node.strip.geometry.dispose()
      node.strip.material.dispose()
    }
  }
  placedLightNodes.length = 0
}
function createPlacedLightNode(light) {
  const root = new THREE.Group()
  const type = light.type || 'ceiling'
  const count = type === 'strip' || type === 'area' ? 5 : 1
  const sources = []
  if (type === 'spot') {
    const spot = new THREE.SpotLight(light.color || '#ffd59a', 1, 1, Math.PI / 7, 0.75, 2)
    spot.castShadow = false
    spot.target.position.set(0, 0, 0)
    root.add(spot, spot.target)
    sources.push(spot)
  } else {
    for (let i = 0; i < count; i++) {
      const point = new THREE.PointLight(light.color || '#ffd59a', 1, 1, 2)
      point.castShadow = false
      root.add(point)
      sources.push(point)
    }
  }
  const bulb = new THREE.Mesh(
    new THREE.SphereGeometry(2.8, 12, 8),
    new THREE.MeshBasicMaterial({ color: light.color || '#ffd59a', toneMapped: false }),
  )
  const strip = new THREE.Mesh(
    new THREE.BoxGeometry(1, 1, 1),
    new THREE.MeshBasicMaterial({ color: light.color || '#ffd59a', toneMapped: false }),
  )
  const glow = new THREE.Mesh(
    new THREE.PlaneGeometry(1, 1),
    new THREE.MeshBasicMaterial({
      color: light.color || '#ffd59a', map: ensureLightGlowTexture(), transparent: true,
      opacity: 0.25, blending: THREE.AdditiveBlending, depthWrite: false,
      side: THREE.DoubleSide, toneMapped: false,
    }),
  )
  glow.rotation.x = -Math.PI / 2
  glow.position.y = 0.9
  root.add(bulb, strip, glow)
  root.userData.lightId = light.id   // 3D 编辑拾取用
  placedLightsGroup.add(root)
  const node = { id: light.id, type, root, sources, bulb, strip, glow }
  updatePlacedLightNode(node, light)
  placedLightNodes.push(node)
  return node
}
function updatePlacedLightNode(node, light) {
  const p = toScene(light.x, light.y)
  const live = props.lightStates.find((state) => state.lightId === light.id)
  const color = live?.color || light.color || '#ffd59a'
  const intensity = Math.max(0.2, Number(light.intensity) || 1) * (live?.brightness || 1)
  const range = Math.max(2, Number(light.range) || 6)
  const height = Math.max(1.8, Number(light.height) || 2.6) * 100   // 米 → 场景单位（1 单位 = 1cm）
  const type = light.type || 'ceiling'
  const rotation = (Number(light.rotation) || 0) * Math.PI / 180
  node.root.position.set(p.x, 0, p.z)
  node.root.rotation.y = rotation
  const spread = Math.min(range * 10, 90)
  const length = Math.max(1, Number(light.length) || 4) * 40
  const offsets = type === 'area'
    ? [[0, 0], [spread, 0], [-spread, 0], [0, spread], [0, -spread]]
    : type === 'strip'
      ? node.sources.map((_, i) => [((i / Math.max(1, node.sources.length - 1)) - 0.5) * length, 0])
      : [[0, 0]]
  const powerScale = type === 'area' ? 0.28 : type === 'strip' ? 0.27 : type === 'spot' ? 1.2 : 1
  // 光照距离（厘米）：必须覆盖「灯高 + 水平照亮半径」，否则地面/墙面落在 distance 截断之外
  // 完全收不到光（旧值 range*40 默认仅 240cm，比 2.6m 灯高还小，这正是"亮度不够"的主因）。
  const reach = Math.hypot(height, range * 70) * (type === 'area' ? 1.35 : 1)
  node.sources.forEach((source, i) => {
    const offset = offsets[i] || [0, 0]
    source.position.set(offset[0], height, offset[1])
    source.color.set(color)
    // three r165+ 已强制物理光照：PointLight 亮度单位为坎德拉，衰减 1/d²（场景 1 单位 = 1cm）。
    // 2.6m 处旧值 9500 只能提供 ~0.14 照度，几乎不可见；提升到 42000 并配合上面的距离覆盖。
    source.intensity = intensity * 80000 * powerScale
    source.distance = reach
    if (source.isSpotLight) source.angle = Math.PI / 7
  })
  node.bulb.position.set(0, height, 0)
  node.bulb.material.color.set(color)
  node.strip.position.set(0, height, 0)
  node.strip.scale.set(length, 2.5, 5)
  node.strip.material.color.set(color)
  node.glow.material.color.set(color)
  // 灯池（地面柔光）透明度：随亮度增强，上限提高到 0.55，让亮度提升在视觉上更明显。
  node.glow.material.opacity = Math.min(0.55, (type === 'area' ? 0.24 : 0.2) + intensity * 0.13)
  const glowSize = type === 'area' ? range * 82 : type === 'strip' ? length * 1.25 : range * (type === 'spot' ? 34 : 54)
  node.glow.scale.set(glowSize, type === 'strip' ? 48 : glowSize, 1)
  const enabled = light.enabled !== false && live?.on !== false
  node.sources.forEach((source) => { source.visible = enabled })
  node.bulb.visible = enabled && type !== 'strip'
  node.strip.visible = enabled && type === 'strip'
  node.glow.visible = enabled
}
function syncPlacedLights() {
  if (!placedLightsGroup || !THREE) return
  const list = props.floor.lights || []
  if (list.length !== placedLightNodes.length || list.some((light, i) => light.id !== placedLightNodes[i]?.id || (light.type || 'ceiling') !== placedLightNodes[i]?.type)) {
    clearPlacedLights()
    for (const light of list) createPlacedLightNode(light)
    return
  }
  for (let i = 0; i < list.length; i++) updatePlacedLightNode(placedLightNodes[i], list[i])
  updateMoveHandle()
  updateSelectionDims()
}

// 动作只在用户主动预览时播放；保存的是家具动作预设，预览开关本身不写入户型。
function updateFurnitureMotion(time) {
  if (!furnitureNodes.length) return
  for (const node of furnitureNodes) {
    const fu = node.fu
    const mode = motionPreview.value ? (fu.animation || 'none') : 'none'
    const phase = node.motionPhase || 0
    let y = node.basePosition.y
    let rotation = node.baseRotationY
    if (mode === 'turntable') rotation += time * 0.22
    else if (mode === 'float') y += Math.sin(time * 1.2 + phase) * 2.2
    else if (mode === 'sway') rotation += Math.sin(time * 0.9 + phase) * 0.06
    node.root.position.set(node.basePosition.x, y, node.basePosition.z)
    node.root.rotation.y = rotation
    node.root.scale.copy(node.baseScale)
  }
}

// ================= 3D 编辑引擎 =================
// 坐标：以画布中心为原点（toScene）；反解射线与 y=0 平面交点 → 文档坐标。
let floorPlane = null        // THREE.Plane(y=0)，init 后创建
let rotateHandle = null      // 选中家具的环形旋转手柄（半径 1，按家具尺寸缩放）
let draftGroup = null        // 绘制中的折线/节点
let draftPreview = null      // 鼠标位置（吸附后）的下一落点，用于橡皮筋与尺寸
let draftSnap = ''           // 当前吸附类型：端点 / 角度
let dimGroup = null          // 尺寸标注层（绘制尺寸 + 选中墙/地板尺寸）
let draftLabel = null        // 绘制时的尺寸标签（CSS2DObject）
let moveHandle = null        // 选中对象的轴向移动手柄（C4D 式 X/Z 箭头）
let hudLabel = null          // 拖动时的数值 HUD（坐标 / 尺寸 / 角度）
let editDrag = null          // 当前拖拽会话
let suppressIconClick = false // 拖拽设备后吞掉一次图标 click
const draft = { tool: '', points: [] }
const EDIT_COLOR = 0x12c2b5
const HANDLE_COLOR = 0xf5a623
const SNAP_RADIUS = 14       // 端点吸附半径（厘米）
const ANGLE_STEP = Math.PI / 12  // 角度吸附步长 15°
const DIM_CLASS = 'rounded-md border border-info/60 bg-background/90 px-1.5 py-0.5 text-[11px] font-body font-medium text-info shadow-md backdrop-blur-sm whitespace-nowrap'
const SNAP_CLASS = 'rounded-md border border-primary/60 bg-primary/15 px-1.5 py-0.5 text-[10px] font-body text-primary shadow-md backdrop-blur-sm whitespace-nowrap'
const HUD_CLASS = 'rounded-md border border-primary/70 bg-background/95 px-2 py-1 text-[11px] font-body font-medium text-primary shadow-lg backdrop-blur-sm whitespace-nowrap tabular-nums'

// 吸附开关（父级浮层控制）
function snapOn(kind) { return (props.snaps || {})[kind] !== false }
// 网格步进（厘米）：吸附关闭时返回 0（不做取整）
function activeGrid() { return snapOn('grid') ? (Number(props.canvas.grid) || 0) : 0 }
// 单个坐标按网格取整
function snapCoord(v) {
  const g = activeGrid()
  return g > 0 ? Math.round(v / g) * g : v
}

// ---------- 编辑网格（仅编辑态 + 网格吸附开启时显示） ----------
function ensureGrid() {
  if (!THREE || !scene) return
  if (gridLines) {
    scene.remove(gridLines)
    gridLines.geometry?.dispose()
    gridLines.material?.dispose()
  }
  const { w, h } = props.canvas
  const step = Math.max(10, Number(props.canvas.grid) || 50)
  const hw = w / 2, hh = h / 2
  const pos = []
  const line = (x1, z1, x2, z2) => pos.push(x1, 0, z1, x2, 0, z2)
  for (let x = -hw; x <= hw + 0.01; x += step) line(x, -hh, x, hh)
  for (let z = -hh; z <= hh + 0.01; z += step) line(-hw, z, hw, z)
  const geo = new THREE.BufferGeometry()
  geo.setAttribute('position', new THREE.Float32BufferAttribute(pos, 3))
  const mat = new THREE.LineBasicMaterial({ color: 0x8a97a3, transparent: true, opacity: 0.16, depthWrite: false, toneMapped: false })
  gridLines = new THREE.LineSegments(geo, mat)
  gridLines.position.y = 0.6    // 略高于地板，避免与地面 z-fighting
  gridLines.renderOrder = 1
  gridLines.visible = false
  scene.add(gridLines)
}
function updateGrid() {
  if (!gridLines) return
  gridLines.visible = Boolean(props.editMode && snapOn('grid'))
}

// ---------- 世界坐标原点指示（编辑态显示 0,0,0 与 X/Z 轴） ----------
// 文档坐标 (0,0) = 画布左上角 = 场景 (-w/2, -h/2)，原点处画短轴 + 标签。
function ensureWorldAxes() {
  if (worldAxes || !THREE || !scene) return
  worldAxes = new THREE.Group()
  const L = 56
  const addAxis = (color, dir) => {
    const pts = dir === 'x'
      ? [new THREE.Vector3(-L, 0, 0), new THREE.Vector3(L, 0, 0)]
      : [new THREE.Vector3(0, 0, -L), new THREE.Vector3(0, 0, L)]
    const line = new THREE.Line(
      new THREE.BufferGeometry().setFromPoints(pts),
      new THREE.LineBasicMaterial({ color, depthTest: false, transparent: true, opacity: 0.95, toneMapped: false }),
    )
    line.renderOrder = 998
    const cone = new THREE.Mesh(
      new THREE.ConeGeometry(3.4, 10, 12),
      new THREE.MeshBasicMaterial({ color, depthTest: false, toneMapped: false }),
    )
    cone.renderOrder = 998
    if (dir === 'x') { cone.position.set(L, 0, 0); cone.rotation.z = -Math.PI / 2 }
    else { cone.position.set(0, 0, L); cone.rotation.x = Math.PI / 2 }
    worldAxes.add(line, cone)
  }
  addAxis(0xe5484d, 'x')
  addAxis(0x3b82f6, 'z')
  const dot = new THREE.Mesh(
    new THREE.SphereGeometry(2.4, 12, 10),
    new THREE.MeshBasicMaterial({ color: 0xffffff, depthTest: false, toneMapped: false }),
  )
  dot.renderOrder = 999
  worldAxes.add(dot)
  // 轴标签与原点坐标（CSS2D 文本）
  const addText = (text, color, pos, size = 10) => {
    if (!CSS2DObjectCtor) return
    const el = document.createElement('div')
    el.textContent = text
    el.style.cssText = `color:${color};font:600 ${size}px/1 ui-monospace,SFMono-Regular,Menlo,monospace;text-shadow:0 1px 3px rgba(0,0,0,.7);pointer-events:none;white-space:nowrap`
    const obj = new CSS2DObjectCtor(el)
    obj.position.copy(pos)
    worldAxes.add(obj)
    worldAxesLabels.push({ obj, el })
  }
  addText('X', '#ff6b6b', new THREE.Vector3(L + 9, 0, 0))
  addText('Z', '#6ea8fe', new THREE.Vector3(0, 0, L + 9))
  addText('0,0,0', '#ffffff', new THREE.Vector3(0, 13, 0), 11)
  // 透明拾取球：拖动原点改变坐标系 0 点位置（仅编辑态）
  originPick = new THREE.Mesh(
    new THREE.SphereGeometry(16, 10, 8),
    new THREE.MeshBasicMaterial({ transparent: true, opacity: 0, depthWrite: false }),
  )
  originPick.renderOrder = 999
  originPick.userData.originPick = true
  worldAxes.add(originPick)
  worldAxes.visible = false
  scene.add(worldAxes)
}

function updateWorldAxes() {
  if (!worldAxes) return
  worldAxes.visible = Boolean(props.editMode)
  if (!worldAxes.visible) return
  const o = props.canvas.origin || { x: 0, y: 0 }
  const sp = toScene(o.x, o.y)
  worldAxes.position.set(sp.x, 1.2, sp.z)
}

function disposeWorldAxes() {
  if (!worldAxes) return
  if (worldAxes.parent) worldAxes.parent.remove(worldAxes)
  worldAxes.traverse((o) => { if (o.isMesh || o.isLine) disposeMesh(o) })
  for (const { el } of worldAxesLabels) if (el.parentNode) el.parentNode.removeChild(el)
  worldAxesLabels.length = 0
  worldAxes = null
  originPick = null
}

// ---------- 整体旋转手柄（C4D 式环形轨道，未选中对象时出现） ----------
function floorDocBounds() {
  const f = props.floor
  const xs = [], ys = []
  const eat = (p) => { xs.push(p[0]); ys.push(p[1]) }
  for (const w of f.walls || []) for (const p of w.pts || []) eat(p)
  for (const r of f.rooms || []) for (const p of r.poly || []) eat(p)
  for (const p of f.floorPoly || []) eat(p)
  for (const o of f.furniture || []) { xs.push(o.x); ys.push(o.y) }
  for (const o of f.lights || []) { xs.push(o.x); ys.push(o.y) }
  for (const o of f.devices || []) { xs.push(o.x); ys.push(o.y) }
  if (!xs.length) return null
  const minX = Math.min(...xs), maxX = Math.max(...xs)
  const minY = Math.min(...ys), maxY = Math.max(...ys)
  return { minX, minY, maxX, maxY, cx: (minX + maxX) / 2, cy: (minY + maxY) / 2 }
}

function ensureModelRotateRing() {
  if (modelRotateRing || !THREE || !scene) return
  modelRotateRing = new THREE.Mesh(
    new THREE.RingGeometry(0.985, 1, 96),
    new THREE.MeshBasicMaterial({ color: 0x22d3ee, transparent: true, opacity: 0.85, side: THREE.DoubleSide, depthTest: false, toneMapped: false }),
  )
  modelRotateRing.rotation.x = -Math.PI / 2
  modelRotateRing.renderOrder = 997
  modelRotateRing.visible = false
  scene.add(modelRotateRing)
}

function updateModelRotateRing() {
  if (!modelRotateRing) return
  const hasSel = Boolean(props.selectedFurnitureId || props.selectedWallId || props.selectedFloorId
    || props.selectedRoomId || props.selectedLightId || props.selectedOpeningId || props.multiKeys.length)
  const b = floorDocBounds()
  modelRotateRing.visible = Boolean(props.editMode && !props.tool && !hasSel && b)
  if (!modelRotateRing.visible) return
  const sp = toScene(b.cx, b.cy)
  const r = Math.max(90, Math.hypot(b.maxX - b.minX, b.maxY - b.minY) / 2 + 26)
  modelRotateRing.position.set(sp.x, 2, sp.z)
  modelRotateRing.scale.set(r, r, 1)
}

function disposeModelRotateRing() {
  if (!modelRotateRing) return
  if (modelRotateRing.parent) modelRotateRing.parent.remove(modelRotateRing)
  modelRotateRing.geometry.dispose()
  modelRotateRing.material.dispose()
  modelRotateRing = null
}

// 旋转快照：记录整层几何原始坐标，拖动按绝对角度重算，避免累计误差
function modelRotateSnapshot(cx, cy) {
  const f = props.floor
  return {
    cx, cy,
    walls: (f.walls || []).map((w) => ({ o: w, pts: (w.pts || []).map((p) => [p[0], p[1]]) })),
    rooms: (f.rooms || []).map((r) => ({ o: r, pts: (r.poly || []).map((p) => [p[0], p[1]]) })),
    floorPoly: f.floorPoly ? f.floorPoly.map((p) => [p[0], p[1]]) : null,
    furniture: (f.furniture || []).map((o) => ({ o, x: o.x, y: o.y, rot: Number(o.rotation) || 0 })),
    lights: (f.lights || []).map((o) => ({ o, x: o.x, y: o.y, rot: Number(o.rotation) || 0 })),
    devices: (f.devices || []).map((o) => ({ o, x: o.x, y: o.y })),
  }
}

function applyModelRotation(snap, deg) {
  const rad = (deg * Math.PI) / 180
  const cos = Math.cos(rad), sin = Math.sin(rad)
  const rot = (x, y) => [
    Math.round(snap.cx + (x - snap.cx) * cos - (y - snap.cy) * sin),
    Math.round(snap.cy + (x - snap.cx) * sin + (y - snap.cy) * cos),
  ]
  for (const it of snap.walls) it.o.pts = it.pts.map((p) => rot(p[0], p[1]))
  for (const it of snap.rooms) it.o.poly = it.pts.map((p) => rot(p[0], p[1]))
  if (snap.floorPoly) props.floor.floorPoly = snap.floorPoly.map((p) => rot(p[0], p[1]))
  for (const it of snap.furniture) {
    const [x, y] = rot(it.x, it.y)
    it.o.x = x; it.o.y = y
    it.o.rotation = Math.round((((it.rot + deg) % 360) + 360) % 360)
    syncEditablePosition('furniture', it.o)
  }
  for (const it of snap.lights) {
    const [x, y] = rot(it.x, it.y)
    it.o.x = x; it.o.y = y
    if (it.o.rotation != null) it.o.rotation = Math.round((((it.rot + deg) % 360) + 360) % 360)
    syncEditablePosition('light', it.o)
  }
  for (const it of snap.devices) {
    const [x, y] = rot(it.x, it.y)
    it.o.x = x; it.o.y = y
    syncEditablePosition('device', it.o)
  }
}

// 可吸附点：既有墙端点 / 房间顶点 / 地板顶点（可跳过自身，供拖拽吸附）
function snapCandidates(skipKind = '', skipObj = null) {
  const out = []
  for (const w of props.floor.walls || []) {
    if (skipKind === 'wall' && w === skipObj) continue
    for (const q of w.pts || []) out.push(q)
  }
  for (const r of props.floor.rooms || []) {
    if (skipKind === 'room' && r === skipObj) continue
    for (const q of r.poly || []) out.push(q)
  }
  if (skipKind !== 'floor') for (const q of props.floor.floorPoly || []) out.push(q)
  return out
}

// 绘制落点吸附：端点 > 角度（15° 步进）
function snapDraftPoint(p, last) {
  const x = p.x, y = p.y
  // 1) 端点吸附（含首点闭合与已有几何顶点）
  if (snapOn('endpoint')) {
    const cands = snapCandidates()
    const firstPt = draft.points[0]
    if (firstPt && draft.points.length >= (draft.tool === 'wall' ? 2 : 3)) cands.push(firstPt)
    let best = null, bestD = SNAP_RADIUS
    for (const q of cands) {
      const d = Math.hypot(q[0] - x, q[1] - y)
      if (d < bestD) { bestD = d; best = q }
    }
    if (best) return { x: best[0], y: best[1], snap: '端点' }
  }
  // 2) 角度吸附：相对上一落点吸附到 15° 的整数倍
  if (last && snapOn('angle')) {
    const dx = x - last[0], dy = y - last[1]
    const len = Math.hypot(dx, dy)
    if (len > 2) {
      const angle = Math.atan2(dy, dx)
      const snapped = Math.round(angle / ANGLE_STEP) * ANGLE_STEP
      const diff = Math.abs(((angle - snapped + Math.PI * 3) % (Math.PI * 2)) - Math.PI)
      if (diff <= (7 * Math.PI) / 180) {
        return {
          x: last[0] + Math.cos(snapped) * len,
          y: last[1] + Math.sin(snapped) * len,
          snap: '角度',
        }
      }
    }
  }
  // 3) 网格吸附
  const grid = activeGrid()
  if (grid > 0) {
    return {
      x: clampValue(Math.round(x / grid) * grid, 0, props.canvas.w),
      y: clampValue(Math.round(y / grid) * grid, 0, props.canvas.h),
      snap: '网格',
    }
  }
  return { x, y, snap: '' }
}

// 拖拽吸附：先按网格取整，再把被拖对象的顶点吸到其他几何的端点上
function snapDragDelta(origin, kind, obj, dx, dy) {
  const grid = activeGrid()
  if (grid > 0) {
    dx = Math.round(dx / grid) * grid
    dy = Math.round(dy / grid) * grid
  }
  if (!snapOn('endpoint')) return [dx, dy]
  const cands = snapCandidates(kind === 'wall' ? 'wall' : kind === 'room' ? 'room' : 'floor', obj)
  let best = null
  for (const q of origin) {
    const px = q[0] + dx, py = q[1] + dy
    for (const c of cands) {
      const d = Math.hypot(c[0] - px, c[1] - py)
      if (d <= SNAP_RADIUS && (!best || d < best.d)) best = { d, ex: c[0] - px, ey: c[1] - py }
    }
  }
  return best ? [dx + best.ex, dy + best.ey] : [dx, dy]
}

function planPoint(clientX, clientY) {
  if (!renderer || !camera || !THREE || !floorPlane) return null
  const rect = renderer.domElement.getBoundingClientRect()
  if (!rect.width || !rect.height) return null
  const ndc = new THREE.Vector2(
    ((clientX - rect.left) / rect.width) * 2 - 1,
    -((clientY - rect.top) / rect.height) * 2 + 1,
  )
  const ray = new THREE.Raycaster()
  ray.setFromCamera(ndc, camera)
  const hit = new THREE.Vector3()
  if (!ray.ray.intersectPlane(floorPlane, hit)) return null
  return { x: hit.x + props.canvas.w / 2, y: hit.z + props.canvas.h / 2 }
}

function clampValue(v, min, max) { return Math.max(min, Math.min(max, v)) }
// ---------- 拾取：旋转手柄 → 家具 → 灯具 → 墙 / 房间 ----------
function raycastEditable(clientX, clientY) {
  if (!renderer || !camera || !THREE) return null
  const rect = renderer.domElement.getBoundingClientRect()
  if (!rect.width || !rect.height) return null
  const ndc = new THREE.Vector2(
    ((clientX - rect.left) / rect.width) * 2 - 1,
    -((clientY - rect.top) / rect.height) * 2 + 1,
  )
  const ray = new THREE.Raycaster()
  ray.setFromCamera(ndc, camera)
  // 轴向手柄优先：命中箭头则进入单轴拖动
  if (moveHandle && moveHandle.visible) {
    const mHit = ray.intersectObject(moveHandle, true)[0]
    if (mHit && mHit.object.userData.axis) return { type: 'move', axis: mHit.object.userData.axis }
  }
  if (rotateHandle && rotateHandle.visible && ray.intersectObject(rotateHandle, true).length) {
    return { type: 'rotate' }
  }
  const fHits = ray.intersectObjects(furnitureNodes.map((n) => n.root), true)
  if (fHits.length) {
    let cur = fHits[0].object
    while (cur && !cur.userData.furnitureId) cur = cur.parent
    const node = furnitureNodes.find((n) => n.fu.id === cur?.userData.furnitureId)
    if (node) return { type: 'furniture', node }
  }
  const lHits = ray.intersectObjects(placedLightNodes.map((n) => n.root), true)
  if (lHits.length) {
    let cur = lHits[0].object
    while (cur && !cur.userData.lightId) cur = cur.parent
    const light = (props.floor.lights || []).find((l) => l.id === cur?.userData.lightId)
    if (light) return { type: 'light', light }
  }
  // 坐标系原点：编辑态可直接拖动三轴改 0 点
  if (props.editMode && originPick && originPick.parent?.visible) {
    if (ray.intersectObject(originPick, false).length) return { type: 'origin' }
  }
  // 整体旋转手柄：环形轨道（未选中对象时出现）
  if (props.editMode && modelRotateRing && modelRotateRing.visible) {
    if (ray.intersectObject(modelRotateRing, false).length) return { type: 'model-rotate' }
  }
  // 门窗拾取优先于墙体：点洞口即选中门窗
  if (openingPickGroup && openingPickGroup.children.length) {
    const oHits = ray.intersectObjects(openingPickGroup.children, false)
    if (oHits.length) {
      const opening = (props.floor.openings || []).find((o) => o.id === oHits[0].object.userData.openingId)
      if (opening) return { type: 'opening', opening }
    }
  }
  if (archGroup) {
    const aHits = ray.intersectObjects(archGroup.children, true)
    for (const h of aHits) {
      let cur = h.object
      while (cur) {
        if (cur.userData.roomId) {
          const room = (props.floor.rooms || []).find((r) => r.id === cur.userData.roomId)
          if (room) return { type: 'room', room }
        }
        if (cur.userData.wallId) {
          const wall = (props.floor.walls || []).find((w) => w.id === cur.userData.wallId)
          if (wall) return { type: 'wall', wall }
        }
        cur = cur.parent
      }
    }
  }
  // 地板轮廓或默认整画布地面：命中地板内部即可选中（房间/墙体优先）
  const fp = props.floor.floorPoly && props.floor.floorPoly.length >= 3
    ? props.floor.floorPoly
    : props.floor.floorEnabled !== false
      ? [[0, 0], [props.canvas.w, 0], [props.canvas.w, props.canvas.h], [0, props.canvas.h]]
      : null
  if (fp && fp.length >= 3) {
    const p = planPoint(clientX, clientY)
    if (p && pointInPoly(p.x, p.y, fp)) return { type: 'floor', floor: props.floor }
  }
  return null
}

// 射线与平面交点是否落在多边形内（地板选中判定）
function pointInPoly(x, y, poly) {
  let inside = false
  for (let i = 0, j = poly.length - 1; i < poly.length; j = i++) {
    const xi = poly[i][0], yi = poly[i][1], xj = poly[j][0], yj = poly[j][1]
    if (((yi > y) !== (yj > y)) && (x < ((xj - xi) * (y - yi)) / (yj - yi) + xi)) inside = !inside
  }
  return inside
}

// 查看态只关心房间：忽略墙体遮挡，扫描命中里第一个房间
function raycastRoom(clientX, clientY) {
  if (!renderer || !camera || !THREE || !archGroup) return null
  const rect = renderer.domElement.getBoundingClientRect()
  const ndc = new THREE.Vector2(
    ((clientX - rect.left) / rect.width) * 2 - 1,
    -((clientY - rect.top) / rect.height) * 2 + 1,
  )
  const ray = new THREE.Raycaster()
  ray.setFromCamera(ndc, camera)
  for (const h of ray.intersectObjects(archGroup.children, true)) {
    let cur = h.object
    while (cur) {
      if (cur.userData.roomId) return (props.floor.rooms || []).find((r) => r.id === cur.userData.roomId) || null
      cur = cur.parent
    }
  }
  return null
}

function pickKey(hit) {  if (!hit) return ''
  if (hit.type === 'furniture') return 'furniture:' + hit.node.fu.id
  if (hit.type === 'light') return 'light:' + hit.light.id
  if (hit.type === 'room') return 'room:' + hit.room.id
  if (hit.type === 'wall') return 'wall:' + hit.wall.id
  if (hit.type === 'opening') return 'opening:' + hit.opening.id
  if (hit.type === 'floor') return 'floor:' + hit.floor.id
  return ''
}

// 点附近最近的墙（门/窗放置用），返回墙 id 与沿折线偏移（厘米）
function nearestWallAt(x, y, maxDist = 60) {
  let best = null
  for (const w of props.floor.walls || []) {
    const pts = w.pts || []
    let acc = 0
    for (let i = 0; i + 1 < pts.length; i++) {
      const a = pts[i], b = pts[i + 1]
      const dx = b[0] - a[0], dy = b[1] - a[1]
      const len = Math.hypot(dx, dy)
      if (len < 1e-6) continue
      let t = ((x - a[0]) * dx + (y - a[1]) * dy) / (len * len)
      t = Math.max(0, Math.min(1, t))
      const px = a[0] + dx * t, py = a[1] + dy * t
      const d = Math.hypot(x - px, y - py)
      if (d <= maxDist && (!best || d < best.d)) best = { wallId: w.id, offset: acc + t * len, d }
      acc += len
    }
  }
  return best
}

// 点到指定墙折线的投影：返回沿墙偏移（厘米）与到墙距离（门窗拖动用）
function offsetAlongWall(pts, x, y) {
  let acc = 0
  let best = { offset: 0, d: Infinity }
  for (let i = 0; i + 1 < pts.length; i++) {
    const a = pts[i], b = pts[i + 1]
    const dx = b[0] - a[0], dy = b[1] - a[1]
    const len = Math.hypot(dx, dy)
    if (len < 1e-6) continue
    let t = ((x - a[0]) * dx + (y - a[1]) * dy) / (len * len)
    t = Math.max(0, Math.min(1, t))
    const d = Math.hypot(x - (a[0] + dx * t), y - (a[1] + dy * t))
    if (d < best.d) best = { offset: acc + t * len, d }
    acc += len
  }
  return best
}

function wallLength(pts) {
  let total = 0
  for (let i = 0; i + 1 < pts.length; i++) total += Math.hypot(pts[i + 1][0] - pts[i][0], pts[i + 1][1] - pts[i][1])
  return total
}

// ---------- 拖拽 ----------
// 多选整组拖动：收集每个选中对象的原始位置，拖动时统一平移
function collectGroupItems(keys) {
  const f = props.floor
  const items = []
  for (const k of keys) {
    const [t, id] = String(k).split(':')
    if (t === 'furniture') {
      const o = (f.furniture || []).find((x) => x.id === id)
      if (o) items.push({ t, o, x: o.x, y: o.y })
    } else if (t === 'light') {
      const o = (f.lights || []).find((x) => x.id === id)
      if (o) items.push({ t, o, x: o.x, y: o.y })
    } else if (t === 'device') {
      const o = (f.devices || []).find((x) => x.id === id)
      if (o) items.push({ t, o, x: o.x, y: o.y })
    } else if (t === 'wall') {
      const o = (f.walls || []).find((x) => x.id === id)
      if (o) items.push({ t, o, pts: (o.pts || []).map((p) => [p[0], p[1]]) })
    } else if (t === 'room') {
      const o = (f.rooms || []).find((x) => x.id === id)
      if (o) items.push({ t, o, pts: (o.poly || []).map((p) => [p[0], p[1]]) })
    } else if (t === 'floor') {
      if (f.floorPoly) items.push({ t, pts: f.floorPoly.map((p) => [p[0], p[1]]) })
    } else if (t === 'opening') {
      const o = (f.openings || []).find((x) => x.id === id)
      const w = o ? (f.walls || []).find((x) => x.id === o.wallId) : null
      if (o && w) items.push({ t, o, wall: w, offset: o.offset || 0 })
    }
  }
  return items
}

function startEditDrag(hit, p) {
  // 命中多选中的任一对象 → 整组拖动（不必逐个搬）
  const hitKey = pickKey(hit)
  if (props.multiKeys.length >= 2 && props.multiKeys.includes(hitKey)) {
    // 已锁定对象（家具/灯光/设备/门窗/墙/房间/地板）不参与整组拖动
    const items = collectGroupItems(props.multiKeys).filter((it) => {
      if (it.o && it.o.locked) return false
      if (it.t === 'floor' && props.floor.locked) return false
      return true
    })
    if (items.length) {
      editDrag = { kind: 'group', items, startX: p.x, startY: p.y, moved: false }
      return true
    }
  }
  if (!hit || !p) return false
  if (hit.type === 'furniture') {
    const fu = hit.node.fu
    if (fu.locked) return false   // 已锁定：不可拖动
    editDrag = { kind: 'furniture', node: hit.node, fu, offX: p.x - fu.x, offY: p.y - fu.y, moved: false }
  } else if (hit.type === 'rotate') {
    const node = furnitureNodes.find((n) => n.fu.id === props.selectedFurnitureId)
    if (!node || node.fu.locked) return false   // 已锁定：不可旋转
    editDrag = {
      kind: 'rotate', node, fu: node.fu,
      rotation0: node.fu.rotation || 0,
      angle0: Math.atan2(p.y - node.fu.y, p.x - node.fu.x),
      moved: false,
    }
  } else if (hit.type === 'move') {
    const sel = selectedEditable()
    if (!sel || sel.obj?.locked) return false   // 已锁定：不可平移
    editDrag = {
      kind: 'move', axis: hit.axis, target: sel,
      startX: p.x, startY: p.y, x0: sel.obj.x, y0: sel.obj.y, moved: false,
    }
  } else if (hit.type === 'light') {
    if (hit.light.locked) return false   // 已锁定：不可拖动
    editDrag = { kind: 'light', light: hit.light, offX: p.x - hit.light.x, offY: p.y - hit.light.y, moved: false }
  } else if (hit.type === 'opening') {
    if (hit.opening.locked) return false   // 已锁定：不可拖动
    const wall = (props.floor.walls || []).find((w) => w.id === hit.opening.wallId)
    if (!wall) return false
    const pts = wall.pts || []
    const grab = offsetAlongWall(pts, p.x, p.y).offset
    editDrag = {
      kind: 'opening', opening: hit.opening, wall, total: wallLength(pts),
      grabDelta: grab - (hit.opening.offset || 0), moved: false,
    }
  } else if (hit.type === 'origin') {
    const o = props.canvas.origin || { x: 0, y: 0 }
    editDrag = { kind: 'origin', x0: o.x, y0: o.y, startX: p.x, startY: p.y, moved: false }
  } else if (hit.type === 'model-rotate') {
    const b = floorDocBounds()
    if (b) {
      editDrag = {
        kind: 'model-rotate', snap: modelRotateSnapshot(b.cx, b.cy),
        startAngle: Math.atan2(p.y - b.cy, p.x - b.cx), moved: false,
      }
    }
  } else if (hit.type === 'wall' || hit.type === 'room' || hit.type === 'floor') {
    const obj = hit.type === 'wall' ? hit.wall : hit.type === 'room' ? hit.room : hit.floor
    if (hit.type === 'floor' ? props.floor.locked : obj.locked) return false   // 已锁定：不可拖动
    const key = hit.type === 'wall' ? 'pts' : hit.type === 'room' ? 'poly' : 'floorPoly'
    editDrag = { kind: hit.type, obj, key, origin: (obj[key] || []).map((q) => [q[0], q[1]]), startX: p.x, startY: p.y, moved: false }
  } else {
    return false
  }
  if (controls) controls.enabled = false
  window.addEventListener('pointermove', onEditPointerMove, { passive: false })
  window.addEventListener('pointerup', onEditPointerUp, { once: true })
  return true
}

function markMoved(d) {
  if (d.moved) return
  d.moved = true
  emit('edit-begin')   // 首次实际位移前记录历史快照，支持撤销
}

function onEditPointerMove(e) {
  if (!editDrag) return
  const p = planPoint(e.clientX, e.clientY)
  if (!p) return
  e.preventDefault()
  const d = editDrag
  if (d.kind === 'group') {
    const dx = snapCoord(p.x - d.startX)
    const dy = snapCoord(p.y - d.startY)
    if (dx || dy) markMoved(d)
    for (const it of d.items) {
      if (it.t === 'furniture' || it.t === 'light' || it.t === 'device') {
        it.o.x = it.x + dx
        it.o.y = it.y + dy
        syncEditablePosition(it.t, it.o)
      } else if (it.t === 'opening') {
        // 门窗沿墙方向跟随位移
        const pts = it.wall.pts || []
        const a = pts[0], b = pts[pts.length - 1]
        const len = Math.hypot(b[0] - a[0], b[1] - a[1]) || 1
        const along = (dx * (b[0] - a[0]) + dy * (b[1] - a[1])) / len
        it.o.offset = Math.round(clampValue(it.offset + along, 0, Math.max(0, wallLength(pts) - (it.o.width || 0))))
      } else if (it.t === 'floor') {
        props.floor.floorPoly = it.pts.map((q) => [q[0] + dx, q[1] + dy])
      } else {
        const key = it.t === 'wall' ? 'pts' : 'poly'
        it.o[key] = it.pts.map((q) => [q[0] + dx, q[1] + dy])
      }
    }
    updateSelectionDims()
    updateMoveHandle()
    const sp = toScene(p.x, p.y)
    showHud(`移动 ΔX ${(dx / 100).toFixed(2)} · ΔY ${(dy / 100).toFixed(2)} m · ${d.items.length} 个对象`, sp.x, 0, sp.z, 30)
  } else if (d.kind === 'furniture') {
    const fu = d.fu
    const nx = snapCoord(p.x - d.offX)
    const ny = snapCoord(p.y - d.offY)
    if (nx !== fu.x || ny !== fu.y) markMoved(d)
    fu.x = nx
    fu.y = ny
    const sp = toScene(nx, ny)
    d.node.basePosition.x = sp.x
    d.node.basePosition.z = sp.z
    if (!raf) d.node.root.position.set(sp.x, d.node.basePosition.y, sp.z)
    updateRotateHandle()
    updateMoveHandle()
    showHud(`X ${Math.round(nx)} · Y ${Math.round(ny)} cm`, sp.x, 0, sp.z)
  } else if (d.kind === 'move') {
    const rawX = d.axis === 'x' ? p.x - d.startX : 0
    const rawY = d.axis === 'z' ? p.y - d.startY : 0
    const obj = d.target.obj
    const nx = snapCoord(d.x0 + rawX)
    const ny = snapCoord(d.y0 + rawY)
    if (nx !== obj.x || ny !== obj.y) markMoved(d)
    obj.x = nx
    obj.y = ny
    syncEditablePosition(d.target.kind, obj)
    updateMoveHandle()
    const sp = toScene(nx, ny)
    showHud(`${d.axis.toUpperCase()} ${Math.round(d.axis === 'x' ? nx : ny)} cm · X ${Math.round(nx)} · Y ${Math.round(ny)}`, sp.x, 0, sp.z)
  } else if (d.kind === 'rotate') {
    const angle = Math.atan2(p.y - d.fu.y, p.x - d.fu.x)
    let deg = d.rotation0 + ((angle - d.angle0) * 180) / Math.PI
    deg = ((deg % 360) + 360) % 360
    const nextRot = Math.round(deg)
    if (nextRot !== d.fu.rotation) markMoved(d)
    d.fu.rotation = nextRot
    d.node.baseRotationY = (d.fu.rotation * Math.PI) / 180
    if (!raf) d.node.root.rotation.y = d.node.baseRotationY
    updateRotateHandle()
    const sp = toScene(d.fu.x, d.fu.y)
    showHud(`旋转 ${Math.round(d.fu.rotation)}°`, sp.x, 0, sp.z)
  } else if (d.kind === 'light') {
    const nx = snapCoord(p.x - d.offX)
    const ny = snapCoord(p.y - d.offY)
    if (nx !== d.light.x || ny !== d.light.y) markMoved(d)
    d.light.x = nx
    d.light.y = ny
    const node = placedLightNodes.find((n) => n.id === d.light.id)
    if (node) {
      const sp = toScene(nx, ny)
      node.root.position.x = sp.x
      node.root.position.z = sp.z
    }
    updateMoveHandle()
    const sp = toScene(nx, ny)
    showHud(`X ${Math.round(nx)} · Y ${Math.round(ny)} cm`, sp.x, 0, sp.z)
  } else if (d.kind === 'device') {
    const nx = snapCoord(p.x - d.offX)
    const ny = snapCoord(p.y - d.offY)
    if (nx !== d.dev.x || ny !== d.dev.y) markMoved(d)
    d.dev.x = nx
    d.dev.y = ny
    if (d.node) {
      const sp = toScene(nx, ny)
      d.node.obj.position.x = sp.x
      d.node.obj.position.z = sp.z
    }
    updateMoveHandle()
    const sp = toScene(nx, ny)
    showHud(`X ${Math.round(nx)} · Y ${Math.round(ny)} cm`, sp.x, 0, sp.z)
  } else if (d.kind === 'model-rotate') {
    const a = Math.atan2(p.y - d.snap.cy, p.x - d.snap.cx)
    const raw = ((a - d.startAngle) * 180) / Math.PI
    const snapAngle = snapOn('angle')
    const deg = snapAngle ? Math.round(raw / 15) * 15 : Math.round(raw)
    if (deg !== 0) markMoved(d)
    applyModelRotation(d.snap, deg)
    updateSelectionDims()
    updateMoveHandle()
    const sp = toScene(p.x, p.y)
    showHud(`整体旋转 ${deg}°${snapAngle ? ' · 15° 吸附' : ''} · 松手完成`, sp.x, 0, sp.z, 30)
  } else if (d.kind === 'origin') {
    const nx = clampValue(snapCoord(d.x0 + (p.x - d.startX)), 0, props.canvas.w)
    const ny = clampValue(snapCoord(d.y0 + (p.y - d.startY)), 0, props.canvas.h)
    if (!props.canvas.origin) props.canvas.origin = { x: 0, y: 0 }
    if (nx !== props.canvas.origin.x || ny !== props.canvas.origin.y) markMoved(d)
    props.canvas.origin.x = Math.round(nx)
    props.canvas.origin.y = Math.round(ny)
    updateWorldAxes()
    const sp = toScene(nx, ny)
    showHud(`原点 X ${Math.round(nx)} · Y ${Math.round(ny)} cm`, sp.x, 0, sp.z, 26)
  } else if (d.kind === 'opening') {
    const pts = d.wall.pts || []
    const width = Math.min(d.opening.width || 90, d.total)
    const raw = offsetAlongWall(pts, p.x, p.y).offset - d.grabDelta
    let next = snapCoord(raw)
    // 端点吸附：离墙端 15cm 内自动靠齐（门贴墙角常见需求）
    if (snapOn('endpoint')) {
      if (next < 15) next = 0
      else if (d.total - next - width < 15) next = Math.max(0, d.total - width)
    }
    next = clampValue(next, 0, Math.max(0, d.total - width))
    if (Math.abs(next - (d.opening.offset || 0)) > 0.5) markMoved(d)
    d.opening.offset = Math.round(next)
    updateOpeningHighlight()
    const mid = pointAlong(pts, next + width / 2)
    const sp = toScene(mid[0], mid[1])
    showHud(`${d.opening.kind === 'door' ? '门' : '窗'} · 离墙 ${(next / 100).toFixed(2)} m · 宽 ${Math.round(width)} cm`, sp.x, 0, sp.z, 130)
  } else if (d.kind === 'wall' || d.kind === 'room' || d.kind === 'floor') {
    const rawDx = p.x - d.startX, rawDy = p.y - d.startY
    // 按真实指针位移移动轮廓，再尝试端点吸附
    const [snapDx, snapDy] = snapDragDelta(d.origin, d.kind, d.obj, rawDx, rawDy)
    const [dx, dy] = [snapDx, snapDy]
    if (dx || dy) markMoved(d)
    d.obj[d.key] = d.origin.map((q) => [q[0] + dx, q[1] + dy])
    updateSelectionDims()
    const c = d.origin.length
      ? [d.origin.reduce((s, q) => s + q[0], 0) / d.origin.length, d.origin.reduce((s, q) => s + q[1], 0) / d.origin.length]
      : [0, 0]
    const sp = toScene(c[0] + dx, c[1] + dy)
    showHud(`ΔX ${(dx / 100).toFixed(2)} · ΔY ${(dy / 100).toFixed(2)} m`, sp.x, 0, sp.z, 24)
  }
  updateSelectionDims()
}

function onEditPointerUp() {
  window.removeEventListener('pointermove', onEditPointerMove)
  hideHud()
  const d = editDrag
  editDrag = null
  if (controls) controls.enabled = true
  if (!d) return
  if (d.kind === 'group') {
    updateSelectionDims()
  } else if (d.kind === 'furniture') {
    if (d.moved) emit('furniture-moved', d.fu)
    else emit('furniture-click', d.fu)
  } else if (d.kind === 'rotate') {
    if (d.moved) emit('furniture-moved', d.fu)
  } else if (d.kind === 'move') {
    if (d.moved) {
      const k = d.target.kind
      if (k === 'furniture') emit('furniture-moved', d.target.obj)
      else if (k === 'light') emit('light-moved', d.target.obj)
      else emit('device-moved', d.target.obj)
    }
  } else if (d.kind === 'light') {
    if (d.moved) emit('light-moved', d.light)
    else emit('light-click', d.light)
  } else if (d.kind === 'model-rotate') {
    updateModelRotateRing()
  } else if (d.kind === 'origin') {
    updateWorldAxes()
  } else if (d.kind === 'opening') {
    if (d.moved) emit('opening-moved', d.opening)
    else emit('opening-click', d.opening)
  } else if (d.kind === 'device') {
    if (d.moved) {
      suppressIconClick = true
      setTimeout(() => { suppressIconClick = false }, 350)
      emit('device-moved', d.dev)
    }
  } else if (d.kind === 'wall') {
    if (d.moved) emit('wall-moved', d.obj)
    else emit('wall-click', d.obj)
  } else if (d.kind === 'room') {
    if (d.moved) emit('room-moved', d.obj)
    else emit('room-click', d.obj)
  } else if (d.kind === 'floor') {
    if (d.moved) emit('floor-moved', d.obj)
    else emit('floor-click', d.obj)
  }
  updateMoveHandle()
  updateOpeningHighlight()
  updateSelectionDims()
}

// 设备图标按下即进入拖拽（图标是 DOM 叠加层，不经过画布射线）
function startDeviceDrag(dev, e) {
  if (!props.editMode || !e || e.button !== 0) return
  if (dev.locked) return   // 已锁定：不可拖动
  const p = planPoint(e.clientX, e.clientY)
  if (!p) return
  e.stopPropagation()
  editDrag = {
    kind: 'device', dev, node: deviceNodes.find((n) => n.id === dev.id),
    offX: p.x - dev.x, offY: p.y - dev.y, moved: false,
  }
  if (controls) controls.enabled = false
  window.addEventListener('pointermove', onEditPointerMove, { passive: false })
  window.addEventListener('pointerup', onEditPointerUp, { once: true })
}

// ---------- 绘制：墙 / 房间 / 地板 ----------
function isDrawTool(t) { return t === 'wall' || t === 'room' || t === 'floor' }

function ensureDimGroup() {
  if (dimGroup || !THREE || !scene) return
  dimGroup = new THREE.Group()
  scene.add(dimGroup)
}

// 尺寸标签（CSS2D 文本），className 决定外观
function makeLabel(className) {
  const el = document.createElement('div')
  el.className = className
  const obj = new CSS2DObjectCtor(el)
  return { obj, el }
}

function ensureDraftLabel() {
  if (draftLabel || !dimGroup || !CSS2DObjectCtor) return
  draftLabel = makeLabel(DIM_CLASS)
  draftLabel.obj.visible = false
  dimGroup.add(draftLabel.obj)
}

// 草稿尺寸信息回传父组件（按键去重，避免指针每帧都触发父级重渲染）
let lastDraftEmit = ''
function emitDraftInfo(segLen, angle) {
  const pts = draft.points
  let total = 0
  for (let i = 0; i + 1 < pts.length; i++) total += Math.hypot(pts[i + 1][0] - pts[i][0], pts[i + 1][1] - pts[i][1])
  const payload = {
    active: pts.length > 0,
    count: pts.length,
    segLen: Math.round(segLen || 0),
    angle: Math.round(angle || 0),
    total: Math.round(total),
    snap: draftSnap,
    tool: draft.tool,
  }
  const key = [payload.active, payload.count, payload.segLen, payload.angle, payload.total, payload.snap].join('|')
  if (key === lastDraftEmit) return
  lastDraftEmit = key
  emit('draft-change', payload)
}

function updateDraftVisual() {
  if (!THREE || !scene) return
  ensureDimGroup()
  ensureDraftLabel()
  if (!draftGroup) {
    draftGroup = new THREE.Group()
    scene.add(draftGroup)
  }
  for (const c of [...draftGroup.children]) {
    draftGroup.remove(c)
    c.geometry?.dispose()
    c.material?.dispose()
  }
  const pts = draft.points
  if (!pts.length) {
    if (draftLabel) draftLabel.obj.visible = false
    emitDraftInfo(0, 0)
    return
  }
  const vs = pts.map((q) => {
    const s = toScene(q[0], q[1])
    return new THREE.Vector3(s.x, 2, s.z)
  })
  if (vs.length >= 2) {
    const line = new THREE.Line(
      new THREE.BufferGeometry().setFromPoints(vs),
      new THREE.LineBasicMaterial({ color: EDIT_COLOR, depthTest: false, transparent: true }),
    )
    line.renderOrder = 900
    draftGroup.add(line)
  }
  for (const v of vs) {
    const dot = new THREE.Mesh(
      new THREE.SphereGeometry(3, 10, 8),
      new THREE.MeshBasicMaterial({ color: EDIT_COLOR, depthTest: false }),
    )
    dot.position.copy(v)
    dot.renderOrder = 901
    draftGroup.add(dot)
  }
  // 橡皮筋 + 实时尺寸：最后一个落点 → 当前吸附点
  const last = pts[pts.length - 1]
  let segLen = 0, segAngle = 0
  if (draftPreview) {
    const a = toScene(last[0], last[1])
    const b = toScene(draftPreview.x, draftPreview.y)
    const dash = new THREE.Line(
      new THREE.BufferGeometry().setFromPoints([
        new THREE.Vector3(a.x, 2, a.z), new THREE.Vector3(b.x, 2, b.z),
      ]),
      new THREE.LineDashedMaterial({ color: EDIT_COLOR, dashSize: 8, gapSize: 6, depthTest: false, transparent: true }),
    )
    dash.computeLineDistances()
    dash.renderOrder = 902
    draftGroup.add(dash)
    const ghost = new THREE.Mesh(
      new THREE.SphereGeometry(3.5, 10, 8),
      new THREE.MeshBasicMaterial({ color: 0xffffff, depthTest: false }),
    )
    ghost.position.set(b.x, 2, b.z)
    ghost.renderOrder = 903
    draftGroup.add(ghost)
    segLen = Math.hypot(draftPreview.x - last[0], draftPreview.y - last[1])
    segAngle = (Math.atan2(draftPreview.y - last[1], draftPreview.x - last[0]) * 180) / Math.PI
    if (segAngle < 0) segAngle += 360
    if (draftLabel) {
      draftLabel.el.textContent = `${(segLen / 100).toFixed(2)} m · ${Math.round(segAngle)}°${draftSnap ? ' · ' + draftSnap : ''}`
      draftLabel.obj.position.set((a.x + b.x) / 2, 26, (a.z + b.z) / 2)
      draftLabel.obj.visible = true
    }
  } else if (draftLabel) {
    draftLabel.obj.visible = false
  }
  emitDraftInfo(segLen, segAngle)
}

function clearDraft() {
  draft.tool = ''
  draft.points = []
  draftPreview = null
  draftSnap = ''
  lastDraftEmit = ''
  updateDraftVisual()
}

// 按指定长度与可选角度落点；空角度时沿当前指针方向延伸。
function appendDraftSegment(lenCm, angleDeg = null) {
  if (!props.editMode || !isDrawTool(draft.tool) || !draft.points.length) return false
  const len = Math.max(1, Number(lenCm) || 0)
  const pts = draft.points
  const last = pts[pts.length - 1]
  let angle = 0
  if (angleDeg !== null && angleDeg !== undefined && Number.isFinite(Number(angleDeg))) {
    angle = ((Number(angleDeg) % 360) + 360) % 360 * Math.PI / 180
  } else if (draftPreview) {
    angle = Math.atan2(draftPreview.y - last[1], draftPreview.x - last[0])
  } else if (pts.length >= 2) {
    angle = Math.atan2(last[1] - pts[pts.length - 2][1], last[0] - pts[pts.length - 2][0])
  }
  pts.push([
    last[0] + Math.cos(angle) * len,
    last[1] + Math.sin(angle) * len,
  ])
  draftPreview = null
  draftSnap = ''
  updateDraftVisual()
  return true
}

// 选中墙体逐段标注长度；选中地板标注面积/周长
function polyArea(pts) {
  let a = 0
  for (let i = 0, j = pts.length - 1; i < pts.length; j = i++) {
    a += pts[j][0] * pts[i][1] - pts[i][0] * pts[j][1]
  }
  return a / 2
}
function polyPerimeter(pts) {
  let p = 0
  for (let i = 0; i < pts.length; i++) {
    const a = pts[i], b = pts[(i + 1) % pts.length]
    p += Math.hypot(b[0] - a[0], b[1] - a[1])
  }
  return p
}
function updateSelectionDims() {
  ensureDimGroup()
  if (!dimGroup || !CSS2DObjectCtor) return
  for (const c of [...dimGroup.children]) {
    if (draftLabel && c === draftLabel.obj) continue
    dimGroup.remove(c)
    if (c.isCSS2DObject && c.element?.parentNode) c.element.parentNode.removeChild(c.element)
  }
  if (!props.editMode) return
  const f = props.floor

  // 选中墙体：每段标注长度；锁定按钮并入离墙中点最近的那段，形成「🔒 3.50 m」
  const wall = (f.walls || []).find((w) => w.id === props.selectedWallId)
  if (wall && (wall.pts || []).length >= 2) {
    const segs = []
    let total = 0
    for (let i = 0; i + 1 < wall.pts.length; i++) {
      const a = wall.pts[i], b = wall.pts[i + 1]
      segs.push({ a, b, len: Math.hypot(b[0] - a[0], b[1] - a[1]) })
      total += segs[segs.length - 1].len
    }
    const mid = pointAlong(wall.pts, total / 2)
    let lockIdx = 0, best = Infinity
    segs.forEach((s, i) => {
      const d = Math.hypot((s.a[0] + s.b[0]) / 2 - mid[0], (s.a[1] + s.b[1]) / 2 - mid[1])
      if (d < best) { best = d; lockIdx = i }
    })
    segs.forEach((s, i) => {
      if (s.len < 1) return
      const text = (s.len / 100).toFixed(2) + ' m'
      const el = i === lockIdx ? dimChipEl('wall', wall, text) : dimTextEl(text)
      const m = toScene((s.a[0] + s.b[0]) / 2, (s.a[1] + s.b[1]) / 2)
      addDimEl(el, m.x, Math.max(20, (Number(wall.h) || 2.8) * 55), m.z)
    })
  }

  // 选中地板：面积 + 周长，锁定按钮并排
  const poly = f.floorPoly
  if (props.selectedFloorId && poly && poly.length >= 3) {
    const area = Math.abs(polyArea(poly)) / 10000
    const perimeter = polyPerimeter(poly) / 100
    const c = [poly.reduce((s, q) => s + q[0], 0) / poly.length, poly.reduce((s, q) => s + q[1], 0) / poly.length]
    const s = toScene(c[0], c[1])
    addDimEl(dimChipEl('floor', f, `${area.toFixed(2)} ㎡ · 周长 ${perimeter.toFixed(2)} m`), s.x, 14, s.z)
  }

  // 选中房间：面积标注 + 锁定
  const room = (f.rooms || []).find((r) => r.id === props.selectedRoomId)
  if (room && (room.poly || []).length >= 3) {
    const area = Math.abs(polyArea(room.poly)) / 10000
    const c = [room.poly.reduce((s, q) => s + q[0], 0) / room.poly.length, room.poly.reduce((s, q) => s + q[1], 0) / room.poly.length]
    const s = toScene(c[0], c[1])
    addDimEl(dimChipEl('room', room, `${area.toFixed(2)} ㎡`), s.x, 22, s.z)
  }

  // 选中家具：宽×深 + 锁定（位于模型顶部）
  const fu = (f.furniture || []).find((x) => x.id === props.selectedFurnitureId)
  if (fu) {
    const sp = toScene(fu.x, fu.y)
    const text = `${((Number(fu.w) || 60) / 100).toFixed(2)} × ${((Number(fu.d) || 60) / 100).toFixed(2)} m`
    addDimEl(dimChipEl('furniture', fu, text), sp.x, (Number(fu.elev) || 0) + (Number(fu.h) || 80) + 16, sp.z)
  }

  // 选中灯光：安装高度 + 锁定（位于灯具上方）
  const light = (f.lights || []).find((l) => l.id === props.selectedLightId)
  if (light) {
    const h = Math.max(1.8, Number(light.height) || 2.6)
    const sp = toScene(light.x, light.y)
    addDimEl(dimChipEl('light', light, `离地 ${h.toFixed(2)} m`), sp.x, h * 100 + 18, sp.z)
  }

  // 选中设备：设备名 + 锁定（位于图标上方）
  const device = (f.devices || []).find((d) => d.id === props.selectedDeviceId)
  if (device) {
    const sp = toScene(device.x, device.y)
    addDimEl(dimChipEl('device', device, device.name || ''), sp.x, 190, sp.z)
  }

  // 选中门窗：宽×高 + 锁定（位于洞口中心）
  const opening = (f.openings || []).find((o) => o.id === props.selectedOpeningId)
  if (opening) {
    const owall = (f.walls || []).find((w) => w.id === opening.wallId)
    if (owall && (owall.pts || []).length) {
      const w = Number(opening.width) || 90
      const h = Number(opening.height) || 200
      const p = pointAlong(owall.pts, (Number(opening.offset) || 0) + w / 2)
      const sp = toScene(p[0], p[1])
      addDimEl(dimChipEl('opening', opening, `${(w / 100).toFixed(2)} × ${(h / 100).toFixed(2)} m`), sp.x, Math.max(40, h * 0.55), sp.z)
    }
  }
}

function finishDraft() {
  const pts = draft.points.map((q) => [q[0], q[1]])
  while (pts.length > 1 && Math.hypot(pts[pts.length - 1][0] - pts[pts.length - 2][0], pts[pts.length - 1][1] - pts[pts.length - 2][1]) < 1) pts.pop()
  const t = draft.tool
  clearDraft()
  if (t === 'wall' && pts.length >= 2) emit('wall-done', pts)
  else if (t === 'room' && pts.length >= 3) emit('room-done', pts)
  else if (t === 'floor' && pts.length >= 3) emit('floor-done', pts)
}

// ---------- 旋转手柄 ----------
function ensureRotateHandle() {
  if (rotateHandle || !THREE || !scene) return
  rotateHandle = new THREE.Group()
  const mat = new THREE.MeshBasicMaterial({ color: HANDLE_COLOR, depthTest: false, transparent: true, opacity: 0.95, toneMapped: false })
  const ring = new THREE.Mesh(new THREE.TorusGeometry(1, 0.022, 8, 64), mat)
  ring.rotation.x = -Math.PI / 2
  ring.renderOrder = 990
  const knob = new THREE.Mesh(new THREE.SphereGeometry(0.05, 12, 10), mat)
  knob.renderOrder = 991
  rotateHandle.add(ring, knob)
  rotateHandle.visible = false
  scene.add(rotateHandle)
}

function updateRotateHandle() {
  if (!rotateHandle) return
  const node = furnitureNodes.find((n) => n.fu.id === props.selectedFurnitureId)
  const show = Boolean(node && props.editMode)
  rotateHandle.visible = show
  if (!show) return
  const fu = node.fu
  const sp = toScene(fu.x, fu.y)
  const radius = Math.max(26, Math.max(fu.w || 60, fu.d || 60) * 0.5 + 12)
  rotateHandle.scale.setScalar(radius)
  rotateHandle.position.set(sp.x, (Number(fu.elev) || 0) + (fu.h || 80) + 14, sp.z)
  const knob = rotateHandle.children[1]
  if (knob) {
    const a = ((fu.rotation || 0) * Math.PI) / 180
    knob.position.set(Math.cos(a), 0, -Math.sin(a))
  }
}

// ---------- 轴向移动手柄（C4D 风格 X 红 / Z 蓝）：沿单轴拖动选中对象 ----------
function selectedEditable() {
  const node = furnitureNodes.find((n) => n.fu.id === props.selectedFurnitureId)
  if (node) return { kind: 'furniture', obj: node.fu }
  const light = (props.floor.lights || []).find((l) => l.id === props.selectedLightId)
  if (light) return { kind: 'light', obj: light }
  const device = (props.floor.devices || []).find((d) => d.id === props.selectedDeviceId)
  if (device) return { kind: 'device', obj: device }
  return null
}

// 把美术对象的最新坐标同步到 3D 节点（家具/灯光/设备图标）
function syncEditablePosition(kind, obj) {
  const sp = toScene(obj.x, obj.y)
  if (kind === 'furniture') {
    const node = furnitureNodes.find((n) => n.fu.id === obj.id)
    if (node) {
      node.basePosition.x = sp.x
      node.basePosition.z = sp.z
      if (!raf) node.root.position.set(sp.x, node.basePosition.y, sp.z)
    }
    updateRotateHandle()
  } else if (kind === 'light') {
    const node = placedLightNodes.find((n) => n.id === obj.id)
    if (node) { node.root.position.x = sp.x; node.root.position.z = sp.z }
  } else if (kind === 'device') {
    const node = deviceNodes.find((n) => n.id === obj.id)
    if (node) node.obj.position.set(sp.x, 160, sp.z)
  }
}

function ensureMoveHandle() {
  if (moveHandle || !THREE || !scene) return
  moveHandle = new THREE.Group()
  const arrow = (color, axis) => {
    const mat = new THREE.MeshBasicMaterial({ color, depthTest: false, transparent: true, opacity: 0.95, toneMapped: false })
    const g = new THREE.Group()
    const shaft = new THREE.Mesh(new THREE.CylinderGeometry(0.03, 0.03, 0.72, 8), mat)
    shaft.position.y = 0.36
    const tip = new THREE.Mesh(new THREE.ConeGeometry(0.09, 0.24, 12), mat)
    tip.position.y = 0.84
    g.add(shaft, tip)
    if (axis === 'x') g.rotation.z = -Math.PI / 2
    else g.rotation.x = Math.PI / 2
    g.traverse((o) => { o.renderOrder = 995; o.userData.axis = axis })
    return g
  }
  moveHandle.add(arrow(0xe5484d, 'x'), arrow(0x3b82f6, 'z'))
  const dot = new THREE.Mesh(
    new THREE.SphereGeometry(0.055, 12, 10),
    new THREE.MeshBasicMaterial({ color: 0xffffff, depthTest: false, toneMapped: false }),
  )
  dot.renderOrder = 996
  dot.userData.axis = ''
  moveHandle.add(dot)
  moveHandle.visible = false
  scene.add(moveHandle)
}

function updateMoveHandle() {
  if (!moveHandle) return
  const sel = selectedEditable()
  const show = Boolean(sel && props.editMode && !props.tool)
  moveHandle.visible = show
  if (!show) return
  const sp = toScene(sel.obj.x, sel.obj.y)
  moveHandle.position.set(sp.x, 6, sp.z)
  moveHandle.scale.setScalar(56)
}

// ---------- 拖动 HUD：坐标 / 尺寸 / 角度 ----------
function ensureHud() {
  if (hudLabel || !scene || !CSS2DObjectCtor) return
  hudLabel = makeLabel(HUD_CLASS)
  hudLabel.obj.visible = false
  scene.add(hudLabel.obj)
}
function showHud(text, x, y, z, height = 34) {
  ensureHud()
  if (!hudLabel) return
  hudLabel.el.textContent = text
  hudLabel.obj.position.set(x, height, z)
  hudLabel.obj.visible = true
}
function hideHud() {
  if (hudLabel) hudLabel.obj.visible = false
}

// ---------- 画布指针（capture 阶段先于 OrbitControls） ----------
function onEditorPointerDown(e) {
  if (!renderer || e.target !== renderer.domElement) return
  raycaster.downX = e.clientX
  raycaster.downY = e.clientY
  if (!props.editMode || e.button !== 0 || e.altKey) return   // Alt+左键留给平移
  if (isDrawTool(props.tool)) {
    const p = planPoint(e.clientX, e.clientY)
    if (!p) return
    e.stopPropagation()
    if (draft.tool !== props.tool) { draft.tool = props.tool; draft.points = []; }
    // 落点吸附：端点 > 角度（与悬浮预览一致）
    const s = snapDraftPoint(p, draft.points[draft.points.length - 1])
    const x = s.x, y = s.y
    draftSnap = s.snap
    const first = draft.points[0]
    // 点回起点：墙体需要显式追加起点生成最后一段；房间/地板由多边形自动闭合。
    if (first && draft.points.length >= (props.tool === 'wall' ? 2 : 3)
      && Math.hypot(first[0] - x, first[1] - y) * 1 < 20) {
      if (props.tool === 'wall') {
        const last = draft.points[draft.points.length - 1]
        if (Math.hypot(first[0] - last[0], first[1] - last[1]) >= 1) {
          draft.points.push([first[0], first[1]])
        }
      }
      finishDraft()
      return
    }
    if (!draft.points.length) { emit('edit-begin') }
    draft.points.push([x, y])
    draftPreview = null
    updateDraftVisual()
    return
  }
  const p = planPoint(e.clientX, e.clientY)
  if (!p) return
  if (props.tool) return    // 门/窗/灯在 pointerup 放置，避免旋转视角时误放
  const hit = raycastEditable(e.clientX, e.clientY)
  if (!hit) return          // 空白交给 OrbitControls 旋转视角
  const hitKey = pickKey(hit)
  const inGroup = props.multiKeys.length >= 2 && props.multiKeys.includes(hitKey)
  // 已锁定对象不可拖动：不在多选组且未按 Shift 时不拦截指针，
  // 让左键按住拖动交给 OrbitControls 旋转视角（原地轻点仍可选中，见 onEditorPointerUp）
  if (isHitLocked(hit) && !e.shiftKey && !inGroup) return
  e.stopPropagation()
  if (e.shiftKey) {
    if (hitKey) emit('marquee-select', { keys: [hitKey], additive: true })
    return
  }
  startEditDrag(hit, p)
}

// 空白点击：未按到对象且未拖动（视角旋转的轻点）→ 取消选中；查看态点房间高亮
function onEditorPointerUp(e) {
  if (!renderer || e.target !== renderer.domElement) return
  if (e.button !== 0) return
  const moved = Math.hypot(e.clientX - raycaster.downX, e.clientY - raycaster.downY) > (e.pointerType === 'touch' ? 12 : 5)
  if (!props.editMode) {
    if (moved) return
    const room = raycastRoom(e.clientX, e.clientY)
    if (room) emit('room-click', room)
    else emit('blank-click')
    return
  }
  if (editDrag) return
  if (isDrawTool(props.tool)) return
  if (props.tool === 'door' || props.tool === 'window') {
    if (moved) return
    const p = planPoint(e.clientX, e.clientY)
    if (!p) return
    const hit = nearestWallAt(p.x, p.y, 60)
    if (hit) {
      // 放置时也按网格吸附 + 端点吸附，避免放置偏差
      const wall = (props.floor.walls || []).find((w) => w.id === hit.wallId)
      const total = wall ? wallLength(wall.pts || []) : 0
      const width = props.tool === 'door' ? 90 : 120   // 默认门 90cm / 窗 120cm
      let offset = snapCoord(hit.offset)
      // 端点吸附：离墙端 15cm 内自动靠齐（门贴墙角常见需求）
      if (snapOn('endpoint')) {
        if (offset < 15) offset = 0
        else if (total - offset - width < 15) offset = Math.max(0, total - width)
      }
      offset = clampValue(offset, 0, Math.max(0, total - width))
      emit('opening-place', { wallId: hit.wallId, offset, kind: props.tool })
    }
    return
  }
  if (props.tool === 'light') {
    if (moved) return
    const p = planPoint(e.clientX, e.clientY)
    if (p) emit('light-place', { x: p.x, y: p.y })
    return
  }
  if (moved) return
  const hit = raycastEditable(e.clientX, e.clientY)
  if (!hit) { emit('blank-click'); return }
  // 已锁定对象：startEditDrag 会拒绝拖动，但轻点仍要能选中（否则无法解锁/查看属性）
  if (isHitLocked(hit)) emitHitClick(hit)
}

// 命中对象是否已锁定（锁定只禁止拖动，不影响选中）
function isHitLocked(hit) {
  if (!hit) return false
  if (hit.type === 'furniture') return !!hit.node?.fu?.locked
  if (hit.type === 'light') return !!hit.light?.locked
  if (hit.type === 'opening') return !!hit.opening?.locked
  if (hit.type === 'wall') return !!hit.wall?.locked
  if (hit.type === 'room') return !!hit.room?.locked
  if (hit.type === 'floor') return !!props.floor.locked
  return false
}

// 轻点已锁定对象 → 发出对应选中事件（与拖动结束时的点击分支保持一致）
function emitHitClick(hit) {
  if (hit.type === 'furniture') emit('furniture-click', hit.node.fu)
  else if (hit.type === 'light') emit('light-click', hit.light)
  else if (hit.type === 'opening') emit('opening-click', hit.opening)
  else if (hit.type === 'wall') emit('wall-click', hit.wall)
  else if (hit.type === 'room') emit('room-click', hit.room)
  else if (hit.type === 'floor') emit('floor-click', hit.floor)
}

function onEditorDblClick(e) {
  if (!renderer || e.target !== renderer.domElement) return
  if (!props.editMode) return
  if (!draft.points.length) return
  e.preventDefault()
  finishDraft()
}

function onEditorKeydown(e) {
  if (!props.editMode || !draft.points.length) return
  const tag = e.target?.tagName
  if (tag === 'INPUT' || tag === 'TEXTAREA' || e.target?.isContentEditable) return
  if (e.key === 'Enter') { e.preventDefault(); finishDraft() }
  else if (e.key === 'Escape') { e.preventDefault(); clearDraft() }
  // Backspace / Delete：撤销最后一个草稿点（多段墙/房间回退一段）。
  // 剩最后一点时清空草稿（等同取消本次绘制）。
  else if (e.key === 'Backspace' || e.key === 'Delete') {
    e.preventDefault()
    draft.points.pop()
    if (!draft.points.length) { clearDraft() }
    else updateDraftVisual()
  }
}

// 绘制中移动指针：吸附预览点 → 橡皮筋与实时尺寸标签
function onEditorHover(e) {
  if (!props.editMode || !isDrawTool(props.tool) || !draft.points.length) return
  if (!renderer || e.target !== renderer.domElement) return
  const p = planPoint(e.clientX, e.clientY)
  if (!p) return
  const s = snapDraftPoint(p, draft.points[draft.points.length - 1])
  const same = draftPreview && Math.abs(s.x - draftPreview.x) < 0.01
    && Math.abs(s.y - draftPreview.y) < 0.01 && s.snap === draftSnap
  draftPreview = { x: s.x, y: s.y }
  draftSnap = s.snap
  if (!same) updateDraftVisual()
}

function onCanvasContextMenu(e) {
  if (!renderer || e.target !== renderer.domElement) return
  if (!props.editMode) return
  e.preventDefault()
  const hit = raycastEditable(e.clientX, e.clientY)
  emit('context-menu', { x: e.clientX, y: e.clientY, key: pickKey(hit) })
}

// ---- 视图平移（capture 拦截，避免与 OrbitControls 冲突） ----
let viewPan = null
function onViewPointerDown(e) {
  // 平移仅保留中键 / Alt+左键；左键恢复 OrbitControls 旋转
  const byKey = e.button === 1 || (e.button === 0 && e.altKey)
  if (!byKey) return
  e.stopPropagation()
  if (controls) controls.enabled = false
  viewPan = { x: e.clientX, y: e.clientY }
  window.addEventListener('pointermove', onViewPointerMove)
}
function onViewPointerMove(e) {
  if (!viewPan || !camera || !controls || !THREE) return
  const dx = e.clientX - viewPan.x, dy = e.clientY - viewPan.y
  viewPan.x = e.clientX; viewPan.y = e.clientY
  // 像素 → 世界单位：目标平面处每像素跨度
  const el = renderer.domElement
  const dist = camera.position.distanceTo(controls.target)
  const unit = (2 * dist * Math.tan((camera.fov * Math.PI / 180) / 2)) / el.clientHeight
  const right = new THREE.Vector3().setFromMatrixColumn(camera.matrixWorld, 0)
  const up = new THREE.Vector3().setFromMatrixColumn(camera.matrixWorld, 1)
  const shift = right.multiplyScalar(-dx * unit).add(up.multiplyScalar(dy * unit))
  camera.position.add(shift)
  controls.target.add(shift)
}
function onViewPointerUp() {
  if (!viewPan) return
  viewPan = null
  window.removeEventListener('pointermove', onViewPointerMove)
  if (controls) controls.enabled = true
}

// 更新选中家具的高亮（编辑态；避免整场景重建）
// 注：不再给选中家具叠加自发光（emissive）高光——那会污染材质颜色，影响调色编辑。
// 选中反馈由属性面板与旋转/平移手柄承担，家具本身保持原材质颜色。

// 释放单个 mesh 的几何与材质（共享缓存纹理 bgTex 不释放）
function disposeMesh(o, bgTex) {
  if (o.geometry) o.geometry.dispose()
  const mats = new Set([
    ...(Array.isArray(o.material) ? o.material : [o.material]),
    ...(o.userData.floorplanOriginalMaterials || []),
  ].filter(Boolean))
  const textures = new Set()
  for (const m of mats) {
    for (const key of ['map', 'alphaMap', 'aoMap', 'bumpMap', 'normalMap', 'displacementMap', 'emissiveMap', 'lightMap', 'metalnessMap', 'roughnessMap']) {
      const texture = m[key]
      if (texture && texture !== bgTex && !isCachedFurnitureTexture(texture)) textures.add(texture)
    }
    m.dispose()
  }
  for (const texture of textures) texture.dispose()
  delete o.userData.floorplanOriginalMaterials
}

// 只清空建筑结构层（地面/房间色块/墙/门窗），家具与设备图标不动
function clearArch() {
  if (!archGroup) return
  const drop = []
  // 包含线段与点对象，确保建筑辅助几何也能被正确释放。
  archGroup.traverse((o) => { if (o.isMesh || o.isLine || o.isLineSegments || o.isPoints) drop.push(o) })
  for (const o of drop) {
    o.parent.remove(o)
    disposeMesh(o, bgCache.tex)
  }
}

// 门窗拾取盒随架构层一起重建
function clearOpeningPicks() {
  if (!openingPickGroup) return
  for (const c of [...openingPickGroup.children]) {
    openingPickGroup.remove(c)
    c.geometry?.dispose()
    c.material?.dispose()
  }
}

// 选中门窗的高亮线框（独立对象，跟随洞口位置/尺寸）
function updateOpeningHighlight() {
  if (!scene || !THREE) return
  if (openingHighlight) {
    scene.remove(openingHighlight)
    openingHighlight.geometry?.dispose()
    openingHighlight.material?.dispose()
    openingHighlight = null
  }
  if (!props.editMode || !props.selectedOpeningId) return
  const o = (props.floor.openings || []).find((x) => x.id === props.selectedOpeningId)
  if (!o) return
  const wall = (props.floor.walls || []).find((w) => w.id === o.wallId)
  const pts = wall?.pts || []
  if (pts.length < 2) return
  const a = pointAlong(pts, o.offset || 0)
  const b = pointAlong(pts, (o.offset || 0) + (o.width || 0))
  const A = toScene(a[0], a[1]), B = toScene(b[0], b[1])
  const H = (wall.h || 2.8) * 100
  const T = Math.max(4, (wall.t || 0.12) * 100)
  const len = Math.max(6, Math.hypot(B.x - A.x, B.z - A.z))
  const box = new THREE.BoxGeometry(len + 6, H + 6, T + 18)
  const geo = new THREE.EdgesGeometry(box)
  box.dispose()
  const mat = new THREE.LineBasicMaterial({ color: EDIT_COLOR, depthTest: false, transparent: true, toneMapped: false })
  openingHighlight = new THREE.LineSegments(geo, mat)
  openingHighlight.position.set((A.x + B.x) / 2, H / 2, (A.z + B.z) / 2)
  openingHighlight.rotation.y = -Math.atan2(B.z - A.z, B.x - A.x)
  openingHighlight.renderOrder = 997
  scene.add(openingHighlight)
}

// 清空场景内容（楼层切换时重建）
function clearScene() {
  if (!scene) return
  clearPlacedLights()
  editDrag = null
  if (controls) controls.enabled = true
  // 编辑辅助对象（旋转手柄 / 轴向手柄 / 绘制草稿 / 尺寸标注 / HUD / 门窗高亮）不在各图层内，需单独回收
  for (const aux of [rotateHandle, moveHandle, draftGroup, dimGroup, openingHighlight]) {
    if (!aux) continue
    if (aux.parent) aux.parent.remove(aux)
    aux.traverse((o) => { if (o.isMesh || o.isLine || o.isLineSegments) disposeMesh(o) })
    if (aux.isLine || aux.isLineSegments) disposeMesh(aux)
  }
  rotateHandle = null
  moveHandle = null
  openingHighlight = null
  // 网格与门窗拾取组常驻场景（只清内容/隐藏），避免重建场景时丢失引用
  clearOpeningPicks()
  if (gridLines) gridLines.visible = false
  // 原点坐标轴含 CSS2D 标签，直接销毁，buildScene 末尾会重新创建
  disposeWorldAxes()
  disposeModelRotateRing()
  // 尺寸标注层里的锁按钮/标注是 CSS2D DOM，需手动摘除
  if (dimGroup) for (const c of [...dimGroup.children]) {
    if (c.element?.parentNode) c.element.parentNode.removeChild(c.element)
  }
  if (hudLabel) {
    if (hudLabel.obj.parent) hudLabel.obj.parent.remove(hudLabel.obj)
    if (hudLabel.el?.parentNode) hudLabel.el.parentNode.removeChild(hudLabel.el)
    hudLabel = null
  }
  draftGroup = null
  dimGroup = null
  draftLabel = null
  draftPreview = null
  draftSnap = ''
  draft.tool = ''
  draft.points = []
  lastDraftEmit = ''
  for (const app of iconApps) { try { app.unmount() } catch {} }
  iconApps.length = 0
  furnitureNodes.length = 0
  deviceNodes.length = 0
  const drop = []
  scene.traverse((o) => { if (o.isMesh || o.isCSS2DObject) drop.push(o) })
  for (const o of drop) {
    if (o.parent) o.parent.remove(o)
    if (o.isMesh) disposeMesh(o)
  }
  bgCache.key = ''
  bgCache.tex = null
}

// 递归释放家具模型子树资源（几何体 / 材质 / 贴图），用于过期异步结果回退。
function disposeObject(root) {
  if (!root) return
  root.traverse((o) => {
    if (o.geometry) o.geometry.dispose()
    if (o.material) {
      const mats = Array.isArray(o.material) ? o.material : [o.material]
      for (const m of mats) { if (m.map) m.map.dispose(); m.dispose() }
    }
  })
}

function furnitureModelPath(model) {
  return typeof model?.gltf === 'string' && model.gltf.trim()
    ? model.gltf.trim()
    : typeof model?.obj === 'string' && model.obj.trim()
      ? model.obj.trim()
      : ''
}

function furnitureModelKey(model) {
  // dataURL（内嵌模型）体积可达数 MB：用「长度+首尾片段」做稳定摘要，
  // 避免拖动家具时每次 syncFurniture 对全量字符串 trim/比较而卡顿。
  const short = (v) => {
    if (typeof v !== 'string') return ''
    if (v.startsWith('data:')) return `data:${v.length}:${v.slice(0, 24)}:${v.slice(-24)}`
    return v.trim()
  }
  const path = short(model?.gltf) || short(model?.obj)
  return path ? `${path}|${short(model?.mtl)}` : ''
}

// 加载家具 glTF 或 OBJ/MTL。模型与依赖贴图均随应用静态打包。
// 模型加载失败时会回退到对应手作家具。
async function loadFurnitureModel(model) {
  if (model?.gltf) {
    if (!GLTFLoaderCtor) return null
    try {
      const gltf = await new GLTFLoaderCtor().loadAsync(model.gltf)
      const raw = gltf.scene || gltf.scenes?.[0] || null
      if (raw) raw.userData.floorplanAnimations = gltf.animations || []
      return raw
    } catch (e) {
      console.error('[floorplan-3d] glTF 加载失败：', model.gltf, e)
      return null
    }
  }
  if (!model?.obj || !OBJLoaderCtor) return null
  const objLoader = new OBJLoaderCtor()
  if (model.mtl && MTLLoaderCtor) {
    try {
      const matLoader = new MTLLoaderCtor()
      const materials = await matLoader.loadAsync(model.mtl)
      if (materials) {
        // map_Kd 等相对纹理路径按 mtl 所在目录解析
        materials.baseUrl = model.mtl.slice(0, model.mtl.lastIndexOf('/') + 1)
        if (materials.preload) materials.preload()
        objLoader.setMaterials(materials)
      }
    } catch (e) {
      // MTL 失败时仍尝试加载无材质 OBJ
      console.warn('[floorplan-3d] MTL 加载失败，回退无材质 OBJ：', model.mtl, e)
    }
  }
  try {
    return await objLoader.loadAsync(model.obj)
  } catch (e) {
    console.error('[floorplan-3d] OBJ 加载失败：', model.obj, e)
    return null
  }
}

// 内置家具几何由 floorplanFurniture3D.js 统一搭建。

// 手作家具按部件分别着色，保留软包、木作、陶瓷与金属之间的材质层次。
const HANDMADE_PART_COLORS = {
  primary: '#aa8d6b', front: '#977654', top: '#c1a27c', wood: '#75583c',
  trim: '#4d3b2b', upholstery: '#a9917a', cushion: '#d0bda8', linen: '#eee4d6',
  mattress: '#e9e4dc', accent: '#bd9360', metal: '#89847c', ceramic: '#efeee9',
  glass: '#253940', dark: '#272b2c', screen: '#75bbca', rubber: '#363636',
  back: '#664a34', water: '#9ebdc4', bookMark: '#d7bd85',
  leaf: '#65805f', soil: '#514637', shade: '#e8dcc4', rug: '#a68b76', emitter: '#ffe3a8',
}
const HANDMADE_MODEL_PALETTES = {
  sofa: { upholstery: '#857565', cushion: '#b9aa98', linen: '#d6c9b9', accent: '#9b7955', wood: '#514338' },
  coffee_table: { primary: '#b79265', top: '#c3a179', wood: '#76583b', metal: '#685c50' },
  tv_stand: { primary: '#80664c', front: '#9a7c5c', top: '#b3926e', wood: '#594735' },
  bed: { primary: '#806148', wood: '#704f36', upholstery: '#ae9b87', cushion: '#e3d8ca', linen: '#ddd3c6', mattress: '#f0ece5', accent: '#b69367' },
  wardrobe: { primary: '#977754', front: '#a48661', top: '#b08d68', wood: '#72573c', trim: '#d1b993' },
  nightstand: { primary: '#967757', front: '#b08d65', top: '#c1a27c', wood: '#604831' },
  dining_table: { primary: '#9b744e', top: '#bc9567', wood: '#79583a', accent: '#d4b488' },
  chair: { primary: '#795b3f', wood: '#75563a', upholstery: '#b49b7e', cushion: '#d1bda2' },
  counter: { primary: '#88745d', front: '#a18d75', top: '#ddd9d0', wood: '#75614b', metal: '#8b8b86' },
  fridge: { primary: '#e7e7e2', front: '#f3f2ed', ceramic: '#e8e9e6', metal: '#777d80' },
  desk: { primary: '#8a6b4b', front: '#a1805a', top: '#bd9b72', wood: '#684c34', accent: '#d4c0a0' },
  bookshelf: { primary: '#795638', front: '#886444', top: '#a37e56', wood: '#69492f', back: '#63472f' },
  bathtub: { primary: '#e7e6df', ceramic: '#f3f2ed', water: '#a9c5c9', metal: '#93877a' },
  toilet: { primary: '#edede8', ceramic: '#f5f4ef', metal: '#a49d90' },
  washer: { primary: '#e3e4e1', front: '#f0f1ee', ceramic: '#e7e8e5', metal: '#81898a', screen: '#63aeba' },
  sectional_sofa: { upholstery: '#857565', cushion: '#b9aa98', wood: '#514338' },
  armchair: { upholstery: '#857565', cushion: '#b9aa98', wood: '#514338' },
  sofa_loveseat: { upholstery: '#857565', cushion: '#b9aa98', wood: '#514338' },
  ottoman: { upholstery: '#927e69', cushion: '#c9b7a1', wood: '#584638' },
  television: { screen: '#293e49', dark: '#181b1d', metal: '#4b5052' },
  monitor: { screen: '#293e49', dark: '#181b1d', metal: '#4b5052' },
  single_bed: { primary: '#806148', wood: '#704f36', upholstery: '#ae9b87', cushion: '#e3d8ca', linen: '#ddd3c6', mattress: '#f0ece5', accent: '#b69367' },
  crib: { primary: '#d9c5a4', wood: '#b6966e', trim: '#e5d7c0', mattress: '#f0ece5' },
  vanity: { primary: '#967757', front: '#b08d65', top: '#c1a27c', glass: '#9eaeb0' },
  dresser: { primary: '#967757', front: '#b08d65', top: '#c1a27c', wood: '#604831' },
  upholstered_chair: { primary: '#795b3f', wood: '#75563a', upholstery: '#b49b7e', cushion: '#d1bda2' },
  bar_stool: { primary: '#795b3f', wood: '#75563a', upholstery: '#b49b7e', cushion: '#d1bda2' },
  bench: { primary: '#9b744e', top: '#bc9567', wood: '#79583a' },
  upper_cabinet: { primary: '#977754', front: '#a48661', top: '#b08d68', wood: '#72573c' },
  oven: { primary: '#34383a', front: '#686d6f', metal: '#92999b', glass: '#202a2d' },
  microwave: { primary: '#e3e4e1', front: '#f0f1ee', ceramic: '#e7e8e5', metal: '#81898a', glass: '#263337' },
  cooktop: { glass: '#242729', dark: '#111315', metal: '#817d76', accent: '#b07e49' },
  kitchen_sink: { metal: '#9a9d9c', dark: '#343a3b', water: '#9ebdc4' },
  dishwasher: { primary: '#e7e8e5', front: '#f3f3ef', metal: '#898d8c' },
  range_hood: { primary: '#bfc1bf', metal: '#a4a8a7', dark: '#555a5a' },
  bathroom_vanity: { primary: '#88745d', front: '#a18d75', top: '#ddd9d0', wood: '#75614b' },
  shower: { primary: '#d8d9d7', glass: '#b7d1d5', metal: '#969b99', water: '#a9c5c9' },
  mirror: { primary: '#5b4b3e', wood: '#5b4b3e', glass: '#aab8bb', metal: '#9a9c98' },
  towel_rack: { metal: '#999a96', linen: '#eee4d6' },
  office_chair: { primary: '#353a3e', upholstery: '#454a4d', metal: '#6d7375', rubber: '#292a2b' },
  file_cabinet: { primary: '#777d80', front: '#909698', top: '#a2a6a4', metal: '#777d80' },
  plant: { leaf: '#64815f', ceramic: '#b89a7b', soil: '#514637' },
  floor_lamp: { shade: '#e8dcc4', metal: '#817b70', accent: '#d6bd8a', emitter: '#ffe3a8' },
  table_lamp: { shade: '#e8dcc4', metal: '#817b70', accent: '#d6bd8a', emitter: '#ffe3a8' },
  rug: { rug: '#a68b76', accent: '#786452', trim: '#d0b99e' },
  shoe_cabinet: { primary: '#967757', front: '#b08d65', top: '#c1a27c', wood: '#604831', metal: '#8b8b86' },
  recliner: { upholstery: '#8d7767', cushion: '#bfae9a', accent: '#a8865f', wood: '#594735', metal: '#7c7b76' },
  display_cabinet: { primary: '#8a6b4b', front: '#a1805a', top: '#bd9b72', wood: '#684c34', accent: '#c9b394', glass: '#a9c2c6', trim: '#5d4630' },
  daybed: { primary: '#c9b18c', wood: '#a5845d', mattress: '#f0ece5', linen: '#e5dccb', cushion: '#d8c8b2', accent: '#b69367', front: '#b99a72' },
  bench_end: { wood: '#8a6a48', cushion: '#c9b7a1', trim: '#d0b99e' },
  sideboard: { primary: '#967757', front: '#b08d65', top: '#c1a27c', wood: '#604831', dark: '#3a3630', metal: '#8b8b86', ceramic: '#efeee9' },
  round_dining_table: { top: '#bc9567', wood: '#7d5c3d', metal: '#7f7a72' },
  kitchen_island: { primary: '#8a7259', front: '#a48b6e', top: '#dedad1', wood: '#6f5843', metal: '#8b8b86', ceramic: '#efeee9' },
  l_desk: { primary: '#8a6b4b', front: '#a1805a', top: '#bd9b72', wood: '#684c34', metal: '#7a7f80' },
  wall_art: { wood: '#8d6b45', accent: '#c7a97f', trim: '#e0cdae' },
  plant_small: { leaf: '#64815f', ceramic: '#b89a7b', soil: '#514637' },
  folding_screen: { wood: '#8a6a48', linen: '#ded2bb', trim: '#cbb492' },
  bean_bag: { upholstery: '#b7a58f', cushion: '#cfc0ab', accent: '#a8865f', dark: '#3a3630' },
  corner_shelf: { primary: '#8a6b4b', wood: '#9b7a54', metal: '#5c5c58', ceramic: '#efeee9', accent: '#c9b394' },
  bunk_bed: { primary: '#b08d65', wood: '#a5845d', mattress: '#f0ece5', metal: '#7c7b76' },
  makeup_stool: { wood: '#8a6a48', cushion: '#c9b7a1' },
  wine_rack: { primary: '#6b4a32', wood: '#6b4a32', glass: '#9fb8a8', dark: '#2f2b26', trim: '#c9b394' },
  round_stool: { wood: '#8a6a48', cushion: '#d0bfa6', metal: '#7f7a72' },
  bar_counter: { primary: '#7a5a3f', front: '#96765a', top: '#c1a27c', wood: '#6f5843', metal: '#8b8b86' },
  spice_rack: { wood: '#a5845d', ceramic: '#efeee9', accent: '#c07a5e' },
  laundry_basket: { linen: '#cbbfa8', trim: '#a9957a', cushion: '#e3d8c6', accent: '#b7a58f' },
  towel_ladder: { wood: '#8a6a48', linen: '#ded2bb' },
  standing_desk: { primary: '#c9cbcc', top: '#d8d9d7', metal: '#9aa0a4', dark: '#3a3630' },
  printer_cabinet: { primary: '#8a6b4b', front: '#a1805a', top: '#bd9b72', wood: '#684c34', dark: '#2f2b26' },
  floor_vase: { ceramic: '#e6e1d6', trim: '#c9a06a', wood: '#8a6a48' },
  pendant_lamp: { metal: '#8b8b86', shade: '#d6bd8a', emitter: '#fff3d0' },
  wall_clock: { wood: '#8a6b4b', ceramic: '#f2efe7', dark: '#2f2b26' },
  aquarium: { wood: '#6f5843', glass: '#a9c2c6', soil: '#514637', water: '#9dc6cc', leaf: '#64815f', emitter: '#fff3d0' },
  // ---- 家电：白色机身 + 冷调金属件（区别于木质家具的暖配色）----
  air_conditioner: { primary: '#eef0f1', front: '#f5f6f7', ceramic: '#eef0f1', metal: '#9aa0a4', trim: '#c9cdd0', dark: '#3a3d40', screen: '#7ec8d8' },
  electric_fan: { metal: '#8d9296', ceramic: '#d8d9d7', dark: '#2c2f31', accent: '#4b5052' },
  air_purifier: { ceramic: '#f2f3f2', dark: '#2e3234', screen: '#7ec8d8' },
  humidifier: { ceramic: '#eef0f1', glass: '#a9ccd2', dark: '#333739', water: '#a9cfd4' },
  clothes_dryer: { primary: '#e7e8e5', front: '#f2f3f0', ceramic: '#e7e8e5', metal: '#898d8c', dark: '#2f3335', screen: '#63aeba', accent: '#c9884e' },
  water_heater: { ceramic: '#eef0f1', metal: '#9aa0a4', dark: '#3a3d3f', accent: '#c96a3f' },
  water_purifier: { ceramic: '#f0f1ef', glass: '#a9cdd2', dark: '#33373a', metal: '#8d9296', screen: '#7ec8d8' },
  electric_kettle: { metal: '#b8bcc0', dark: '#2c2f31', accent: '#c96a3f' },
  rice_cooker: { ceramic: '#ece9e2', metal: '#b0b4b6', dark: '#2c2f31' },
  coffee_machine: { dark: '#23262a', front: '#3a3f42', glass: '#8fb9c2', metal: '#c2c6c9', ceramic: '#efeee9', accent: '#c9884e', screen: '#7ec8d8' },
}
const HANDMADE_DEFAULT_TEXTURES = {
  sofa: 'fabric', coffee_table: 'wood', tv_stand: 'wood', bed: 'fabric',
  wardrobe: 'wood', nightstand: 'wood', dining_table: 'wood', chair: 'wood',
  counter: 'marble', fridge: 'metal', desk: 'wood', bookshelf: 'wood',
  bathtub: 'tile', toilet: 'tile', washer: 'metal',
  sofa_loveseat: 'fabric', sectional_sofa: 'fabric', armchair: 'fabric', ottoman: 'leather',
  round_coffee_table: 'wood', side_table: 'wood', console_table: 'wood', television: 'metal',
  single_bed: 'fabric', dresser: 'wood', crib: 'wood', vanity: 'wood',
  upholstered_chair: 'fabric', bar_stool: 'wood', bench: 'wood', upper_cabinet: 'wood',
  oven: 'metal', microwave: 'metal', cooktop: 'metal', kitchen_sink: 'metal',
  dishwasher: 'metal', range_hood: 'metal', bathroom_vanity: 'marble',
  shower: 'tile', mirror: 'metal', towel_rack: 'metal', office_chair: 'leather',
  file_cabinet: 'metal', monitor: 'metal', plant: 'rattan', floor_lamp: 'fabric',
  table_lamp: 'fabric', rug: 'fabric',
  shoe_cabinet: 'wood', recliner: 'leather', display_cabinet: 'wood',
  daybed: 'fabric', bench_end: 'fabric', sideboard: 'wood',
  round_dining_table: 'wood', kitchen_island: 'marble', l_desk: 'wood',
  wall_art: 'wood', plant_small: 'rattan', folding_screen: 'linen',
  bean_bag: 'fabric', corner_shelf: 'wood', bunk_bed: 'wood', makeup_stool: 'leather',
  wine_rack: 'walnut', round_stool: 'wood', bar_counter: 'walnut', spice_rack: 'wood',
  laundry_basket: 'linen', towel_ladder: 'wood', standing_desk: 'metal',
  printer_cabinet: 'wood', floor_vase: 'ceramic', pendant_lamp: 'brass',
  wall_clock: 'wood', aquarium: 'wood',
  air_conditioner: 'acrylic', electric_fan: 'metal', air_purifier: 'acrylic',
  humidifier: 'acrylic', clothes_dryer: 'metal', water_heater: 'metal',
  water_purifier: 'metal', electric_kettle: 'metal', rice_cooker: 'ceramic',
  coffee_machine: 'metal',
}
// 高金属度纹理预设：选中后自动提升 metalness 与反射强度，呈现金属质感
const METAL_TEXTURE_PRESETS = ['metal', 'stainless', 'chrome', 'brass', 'gold', 'copper', 'blackmetal']
// 漆面纹理预设：完整清漆层高光泽（汽车漆面效果）
const PAINT_TEXTURE_PRESETS = ['carpaint']
const HANDMADE_COLORABLE_PARTS = new Set([
  'primary', 'front', 'top', 'wood', 'upholstery', 'cushion', 'linen',
  'mattress', 'accent', 'ceramic', 'back', 'leaf', 'shade', 'rug', 'emitter',
])
const HANDMADE_TEXTURELESS_PARTS = new Set([
  'trim', 'metal', 'glass', 'dark', 'screen', 'rubber', 'water', 'bookMark', 'leaf', 'soil', 'emitter',
])

function applyHandmadeFurnitureMaterial(root, fu, meshes, partOverrides = {}) {
  const palette = { ...HANDMADE_PART_COLORS, ...(HANDMADE_MODEL_PALETTES[fu.catalogId] || {}) }
  const pickedColor = new THREE.Color(fu.color || '#ffffff')
  const savedDefault = new THREE.Color(catalogColor(fu.catalogId) || '#ffffff')
  const customColor = pickedColor.getHexString() !== savedDefault.getHexString()
  const baseTexture = fu.texture && fu.texture !== 'original'
    ? fu.texture
    : HANDMADE_DEFAULT_TEXTURES[fu.catalogId] || 'wood'
  const materials = new Map()
  const roles = []

  for (const mesh of meshes) {
    const role = mesh.userData.floorplanPart || 'primary'
    if (!roles.includes(role)) roles.push(role)
    const ov = partOverrides[role] || null
    // 分部位材质：显式指定的纹理优先于整体纹理，颜色优先于整体配色。
    const explicitTexture = Boolean(ov && ov.texture && ov.texture !== 'original')
    const texture = explicitTexture ? ov.texture : baseTexture
    const map = cachedFurnitureTexture(texture)
    const bump = cachedFurnitureBump(texture)
    const colorHex = (ov && ov.color) || mesh.userData.floorplanPartColor || palette[role] || palette.primary
    const key = [role, colorHex, texture, customColor ? pickedColor.getHexString() : '', fu.metalness, fu.roughness].join('|')
    let material = materials.get(key)
    if (!material) {
      const paintTexture = PAINT_TEXTURE_PRESETS.includes(texture)
      const color = new THREE.Color(colorHex)
      if (!(ov && ov.color) && customColor && HANDMADE_COLORABLE_PARTS.has(role)) {
        color.lerp(pickedColor, role === 'wood' || role === 'back' ? 0.42 : 0.78)
      }
      // 汽车漆面：用户漆色直接作为底漆主色，不与部位默认色混合（避免漆色发脏）
      if (paintTexture && customColor) color.copy(pickedColor)
      const textured = explicitTexture || (!HANDMADE_TEXTURELESS_PARTS.has(role) && role.indexOf('book') !== 0)
      const metalTexture = METAL_TEXTURE_PRESETS.includes(texture)
      const defaultMetalness = role === 'metal' ? 0.92 : role === 'glass' ? 0.18
        : metalTexture ? 0.85 : paintTexture ? 0.5 : 0.025
      const defaultRoughness = role === 'metal' ? 0.22 : role === 'glass' ? 0.16
        : role === 'ceramic' ? 0.24 : role === 'upholstery' || role === 'cushion' || role === 'linen' ? 0.9
          : texture === 'marble' ? 0.25 : texture === 'wood' ? 0.52
            : metalTexture ? 0.3 : paintTexture ? 0.32 : 0.72
      const metalness = role === 'metal' ? Math.max(defaultMetalness, fu.metalness || 0) : (fu.metalness !== 0.05 ? fu.metalness : defaultMetalness)
      const roughness = fu.roughness !== 0.7 ? fu.roughness : defaultRoughness
      const physical = role === 'upholstery' || role === 'cushion' || role === 'linen'
        || role === 'metal' || metalTexture || paintTexture
        || texture === 'leather' || texture === 'marble' || texture === 'velvet' || texture === 'glass'
      const Ctor = physical ? THREE.MeshPhysicalMaterial : THREE.MeshStandardMaterial
      const options = {
        color,
        map: textured ? map : null,
        bumpMap: textured ? bump : null,
        bumpScale: textured ? 0.18 : 0,
        metalness, roughness, envMapIntensity: role === 'metal' || metalTexture ? 1.2 : paintTexture ? 1.3 : 0.65,
      }
      if (texture === 'glass') {
        options.transparent = true
        options.opacity = 0.44
        options.roughness = 0.06
        options.envMapIntensity = 1.5
        options.clearcoat = 1
        options.clearcoatRoughness = 0.05
      }
      // 玻璃部件（鱼缸缸体、酒柜酒瓶等）默认带透光，不依赖整体纹理
      if (role === 'glass') {
        options.transparent = true
        options.opacity = 0.38
        options.roughness = 0.1
        options.metalness = 0.12
        options.envMapIntensity = 1.3
      }
      if (texture === 'velvet') {
        options.sheen = 0.9
        options.sheenRoughness = 0.38
        options.sheenColor = color.clone().multiplyScalar(1.15)
      }
      // 金属件/金属纹理：清漆层提升镜面反射层次
      if (role === 'metal' || metalTexture) {
        options.clearcoat = role === 'metal' ? 0.25 : 0.18
        options.clearcoatRoughness = 0.3
      } else if (paintTexture) {
        // 汽车漆面：完整清漆层，高光泽镜面
        options.clearcoat = 1
        options.clearcoatRoughness = 0.06
      }
      if (role === 'screen' || role === 'emitter') {
        options.color = new THREE.Color(colorHex)
        options.emissive = new THREE.Color(colorHex)
        options.emissiveIntensity = role === 'emitter' ? 0.7 : 0.42
        options.roughness = 0.28
      }
      if (role === 'upholstery' || role === 'cushion' || role === 'linen') {
        options.sheen = texture === 'velvet' ? 0.9 : 0.32
        options.sheenRoughness = texture === 'velvet' ? 0.38 : 0.86
        options.sheenColor = color.clone().multiplyScalar(1.12)
      }
      if ((role === 'wood' || role === 'top' || role === 'front') && !metalTexture && !paintTexture) {
        options.clearcoat = texture === 'wood' ? 0.18 : 0.04
        options.clearcoatRoughness = 0.42
      }
      material = new Ctor(options)
      material.userData.floorplanManaged = true
      materials.set(key, material)
    }
    mesh.material = material
  }
  root.userData.floorplanManagedMaterials = [...materials.values()]
  root.userData.floorplanParts = roles.map((role) => ({ key: role, label: PART_LABELS[role] || role }))
}

// 按纹理预设生成家具材质（PBR 分级：漆面木质 clearcoat / 金属高金属度 / 玻璃透光 / 丝绒 sheen）
function makeFurnitureTextureMaterial(texture, colorHex, metalness, roughness) {
  const map = cachedFurnitureTexture(texture)
  let m = metalness != null ? metalness : 0.05
  let r = roughness != null ? roughness : 0.7
  let envInt = 0.7
  let pbr = {}                      // MeshPhysicalMaterial 附加参数
  switch (texture) {
    case 'wood':
      r = roughness != null ? roughness : 0.5
      pbr = { clearcoat: 0.25, clearcoatRoughness: 0.4 }
      break
    case 'fabric':
      m = 0; r = 0.95; envInt = 0.45
      break
    case 'metal':
      m = 0.85; r = 0.35; envInt = 1.1
      break
    case 'marble':
      r = roughness != null ? roughness : 0.25
      envInt = 0.95
      pbr = { clearcoat: 0.6, clearcoatRoughness: 0.2 }
      break
    case 'leather':
      r = 0.7; envInt = 0.6
      pbr = { sheen: 0.4, sheenRoughness: 0.5, sheenColor: new THREE.Color('#ffffff') }
      break
    case 'rattan':
      m = 0; r = 0.82; envInt = 0.5
      break
    case 'glass':
      m = 0.08; r = 0.06; envInt = 1.5
      pbr = { transparent: true, opacity: 0.42, clearcoat: 1, clearcoatRoughness: 0.05 }
      break
    case 'ceramic':
      m = 0.02; r = 0.18; envInt = 1.05
      pbr = { clearcoat: 0.9, clearcoatRoughness: 0.12 }
      break
    case 'velvet':
      m = 0; r = 0.86; envInt = 0.5
      pbr = { sheen: 0.9, sheenRoughness: 0.38, sheenColor: new THREE.Color('#ffffff') }
      break
    case 'linen':
      m = 0; r = 0.92; envInt = 0.45
      break
    case 'stone':
      m = 0; r = 0.82; envInt = 0.55
      break
    case 'bamboo':
      m = 0; r = 0.45; envInt = 0.6
      pbr = { clearcoat: 0.3, clearcoatRoughness: 0.35 }
      break
    case 'walnut':
      r = 0.42; envInt = 0.75
      pbr = { clearcoat: 0.2, clearcoatRoughness: 0.4 }
      break
    case 'oak':
      r = 0.5; envInt = 0.7
      pbr = { clearcoat: 0.22, clearcoatRoughness: 0.42 }
      break
    case 'terrazzo':
      r = 0.35; envInt = 0.9
      pbr = { clearcoat: 0.5, clearcoatRoughness: 0.2 }
      break
    case 'brick':
      m = 0; r = 0.88; envInt = 0.5
      break
    case 'brass':
      m = 0.9; r = 0.3; envInt = 1.15
      pbr = { clearcoat: 0.3, clearcoatRoughness: 0.3 }
      break
    case 'chrome':
      m = 1; r = 0.08; envInt = 1.45
      break
    case 'wool':
      m = 0; r = 0.96; envInt = 0.4
      pbr = { sheen: 0.8, sheenRoughness: 0.5, sheenColor: new THREE.Color('#ffffff') }
      break
    case 'suede':
      m = 0; r = 0.8; envInt = 0.5
      pbr = { sheen: 0.55, sheenRoughness: 0.6, sheenColor: new THREE.Color('#ffffff') }
      break
    case 'cork':
      m = 0; r = 0.9; envInt = 0.45
      break
    case 'acrylic':
      m = 0.05; r = 0.1; envInt = 1.25
      pbr = { clearcoat: 1, clearcoatRoughness: 0.06 }
      break
    case 'stainless':
      m = 0.95; r = 0.26; envInt = 1.2
      pbr = { clearcoat: 0.25, clearcoatRoughness: 0.3 }
      break
    case 'copper':
      m = 0.92; r = 0.32; envInt = 1.1
      pbr = { clearcoat: 0.2, clearcoatRoughness: 0.3 }
      break
    case 'gold':
      m = 0.95; r = 0.26; envInt = 1.3
      pbr = { clearcoat: 0.3, clearcoatRoughness: 0.25 }
      break
    case 'blackmetal':
      m = 0.85; r = 0.55; envInt = 0.85
      break
    case 'carpaint':
      // 汽车漆面：底漆中金属度 + 完整清漆层高光泽
      m = 0.55; r = 0.32; envInt = 1.3
      pbr = { clearcoat: 1, clearcoatRoughness: 0.06 }
      break
  }
  const Ctor = pbr.clearcoat != null || pbr.sheen != null ? THREE.MeshPhysicalMaterial : THREE.MeshStandardMaterial
  // 微凹凸：木纹/织物/拉丝/皮革等表面细节（bumpScale 按材质分级）
  const bump = cachedFurnitureBump(texture)
  const bumpScale = {
    wood: 0.7, fabric: 0.5, metal: 0.3, marble: 0.35, leather: 0.8, tile: 1.2, concrete: 0.8,
    glass: 0.05, ceramic: 0.14, velvet: 0.45, linen: 0.5, stone: 0.9, bamboo: 0.5,
    walnut: 0.55, oak: 0.5, terrazzo: 0.3, brick: 1.3, brass: 0.2, chrome: 0.08,
    wool: 0.6, suede: 0.5, cork: 0.8, acrylic: 0.06,
    stainless: 0.25, copper: 0.25, gold: 0.2, blackmetal: 0.3, carpaint: 0.12,
  }[texture]
  const material = new Ctor({
    map,
    color: new THREE.Color(colorHex || '#8A8986'),
    metalness: m,
    roughness: r,
    envMapIntensity: envInt,
    bumpMap: bump,
    bumpScale: bumpScale != null ? bumpScale : 0.4,
    ...pbr,
  })
  material.userData.floorplanManaged = true
  return material
}

// 统一应用家具材质参数（颜色/金属度/粗糙度/贴图纹理）到 glTF、OBJ 或手作部件。
// 模型自带贴图（MTL map_Kd）作为默认贴图，用户选纹理预设时覆盖；
// 按预设给出 PBR 分级：漆面木质 clearcoat / 金属高金属度 / 织物高粗糙 / 皮革 sheen。
function applyFurnitureMaterial(root, fu) {
  const meshes = []
  const oldManagedMaterials = new Set()
  root.traverse((o) => {
    if (!o.isMesh) return
    meshes.push(o)
    const current = Array.isArray(o.material) ? o.material : [o.material]
    if (!o.userData.floorplanOriginalMaterials) {
      o.userData.floorplanOriginalMaterials = current.map((m) => m ? m.clone() : null)
    }
    for (const m of current) {
      if (m && m.userData && m.userData.floorplanManaged) oldManagedMaterials.add(m)
    }
  })
  for (const m of oldManagedMaterials) m.dispose()

  const partOverrides = fu.parts && typeof fu.parts === 'object' ? fu.parts : {}

  // 统一应用家具透明度（fu.opacity，1=不透明）：在内置/外部两个分支之后统一遍历所有 mesh。
  // 必须在材质创建完之后执行，否则 transparent 标志会被新材质覆盖。
  const applyOpacity = () => {
    const op = fu.opacity != null ? Number(fu.opacity) : 1
    if (op >= 1) return
    root.traverse((o) => {
      if (!o.isMesh) return
      const mats = Array.isArray(o.material) ? o.material : [o.material]
      for (const m of mats) {
        if (!m) continue
        m.transparent = true
        m.opacity = op
        m.depthWrite = false   // 半透明统一关闭深度写，避免遮挡排序异常
        m.needsUpdate = true
      }
    })
  }

  if (root.userData.floorplanProcedural) {
    applyHandmadeFurnitureMaterial(root, fu, meshes, partOverrides)
    applyOpacity()
    return
  }

  // 外部模型：部位标识取网格名称（无名时用序号），供分部位材质覆盖使用。
  const partKeys = meshes.map((o, i) => (o.name || '').trim() || `part${i + 1}`)
  const listed = []
  const seen = new Set()
  meshes.forEach((o, i) => {
    const key = partKeys[i]
    if (seen.has(key)) return
    seen.add(key)
    listed.push({ key, label: (o.name || '').trim() || `部件 ${i + 1}` })
  })
  // 单网格且无命名的模型（含占位方块）没有可区分的部位，不暴露分部位编辑。
  const singleUnnamed = meshes.length === 1 && !(meshes[0].name || '').trim()
  root.userData.floorplanParts = singleUnnamed ? [] : listed

  const baseTexture = fu.texture || 'original'
  const texCache = new Map()
  const texturedMaterial = (texture, colorHex) => {
    const k = `${texture}|${colorHex}`
    if (!texCache.has(k)) texCache.set(k, makeFurnitureTextureMaterial(texture, colorHex, fu.metalness, fu.roughness))
    return texCache.get(k)
  }

  meshes.forEach((o, i) => {
    const ov = partOverrides[partKeys[i]] || null
    const texture = ov && ov.texture ? ov.texture : baseTexture
    const colorHex = (ov && ov.color) || fu.color || '#ffffff'
    if (texture === 'original') {
      const tint = new THREE.Color(colorHex)
      const originals = o.userData.floorplanOriginalMaterials || [null]
      const materials = originals.map((source) => {
        const color = source && source.color ? source.color.clone().multiply(tint) : tint.clone()
        const material = new THREE.MeshStandardMaterial({
          name: source && source.name ? source.name : '',
          color,
          map: source && source.map ? source.map : null,
          alphaMap: source && source.alphaMap ? source.alphaMap : null,
          aoMap: source && source.aoMap ? source.aoMap : null,
          bumpMap: source && source.bumpMap ? source.bumpMap : null,
          bumpScale: source && source.bumpScale != null ? source.bumpScale : 1,
          normalMap: source && source.normalMap ? source.normalMap : null,
          displacementMap: source && source.displacementMap ? source.displacementMap : null,
          emissive: source && source.emissive ? source.emissive.clone() : new THREE.Color('#000000'),
          emissiveMap: source && source.emissiveMap ? source.emissiveMap : null,
          lightMap: source && source.lightMap ? source.lightMap : null,
          metalnessMap: source && source.metalnessMap ? source.metalnessMap : null,
          roughnessMap: source && source.roughnessMap ? source.roughnessMap : null,
          transparent: source ? source.transparent : false,
          opacity: source && source.opacity != null ? source.opacity : 1,
          alphaTest: source && source.alphaTest ? source.alphaTest : 0,
          side: source ? source.side : THREE.FrontSide,
          metalness: fu.metalness != null ? fu.metalness : 0.05,
          roughness: fu.roughness != null ? fu.roughness : 0.7,
          envMapIntensity: 0.7,
        })
        material.userData.floorplanManaged = true
        return material
      })
      o.material = materials.length > 1 ? materials : materials[0]
    } else {
      o.material = texturedMaterial(texture, colorHex)
    }
  })

  // 外部模型分支的 opacity 统一应用（内置手作模型在上面分支已调用）。
  applyOpacity()
}

// ---- 建筑结构层：地面 / 房间色块 / 墙体（按洞口断开）/ 门窗立体 ----
async function buildArchitecture() {
  if (!scene || !archGroup || !THREE) return
  fitBoxCache = null // 结构变了，取景居中用的包围盒要重算
  const gen = ++archToken
  clearArch()
  clearOpeningPicks()
  const f = props.floor

  // ---- tile800 真实大理石贴图预加载（异步），加载完成后重建架构层 ----
  // UV 单位：tile800 每张贴图 = 80cm（一块 800×800 地砖），其余地板仍用 240cm。
  const floorTex = f.floorTexture || 'wood'
  const isTile800 = floorTex.startsWith('tile800')
  if (isTile800 && !tile800TextureCache.has(floorTex)) {
    loadTile800Texture(floorTex).then((tex) => {
      if (gen !== archToken) return
      if (tex) buildArchitecture()   // 加载完成 → 重建（用真实贴图）
    })
  }
  // 房间地板也可能用 tile800，一并预加载
  for (const r of f.rooms || []) {
    if (r.floorTexture && r.floorTexture.startsWith('tile800') && !tile800TextureCache.has(r.floorTexture)) {
      loadTile800Texture(r.floorTexture).then((tex) => {
        if (gen !== archToken) return
        if (tex) buildArchitecture()
      })
    }
  }
  if (gen !== archToken) return

  // ---- 地面：编辑和预览共用实际地板材质，不再用深色阴影底板 ----
  let bgTex = null
  const bgUrl = f.bg && f.bg.dataUrl ? f.bg.dataUrl : ''
  if (bgUrl) {
    if (bgCache.key === bgUrl && bgCache.tex) bgTex = bgCache.tex
    else {
      bgTex = await new THREE.TextureLoader().loadAsync(bgUrl).catch(() => null)
      if (gen !== archToken) return
      if (bgTex) { bgCache.key = bgUrl; bgCache.tex = bgTex }
    }
  }
  if (gen !== archToken) return
  // 默认地板铺满画布；用户绘制 floorPoly 后裁切为自定义形状。
  const fp = f.floorPoly && f.floorPoly.length >= 3
    ? f.floorPoly
    : [[0, 0], [props.canvas.w, 0], [props.canvas.w, props.canvas.h], [0, props.canvas.h]]
  if (f.floorEnabled !== false && fp.length >= 3) {
    const groundMat = makeFloorMaterial(f.floorTexture || 'wood', f.floorColor)
    const floorShapePoints = fp.map((p) => new THREE.Vector2(p[0] - props.canvas.w / 2, -(p[1] - props.canvas.h / 2)))
    const shape = new THREE.Shape(floorShapePoints)
    const rawThickness = Number(f.floorThickness)
    const thickness = Number.isFinite(rawThickness) ? Math.max(0.1, Math.min(100, rawThickness)) : 10
    const groundGeo = new THREE.ExtrudeGeometry(shape, { depth: thickness, bevelEnabled: false, curveSegments: 1 })
    // 地面顶面保持在 y=0，厚度向下延伸，墙体和室内标高不受影响。
    groundGeo.translate(0, 0, -thickness)
    scaleShapeUV(groundGeo, isTile800 ? 80 : FLOOR_TEX_UNIT, floorShapePoints[0].x, floorShapePoints[0].y)
    const edgeColor = new THREE.Color(f.floorColor || '#b1a690').multiplyScalar(0.72)
    const edgeMat = new THREE.MeshStandardMaterial({ color: edgeColor, roughness: 0.78, metalness: 0, envMapIntensity: 0.4 })
    const ground = new THREE.Mesh(groundGeo, [groundMat, edgeMat])
    ground.rotation.x = -Math.PI / 2
    ground.receiveShadow = true
    archGroup.add(ground)
  }

  // ---- 房间地板：每个房间多边形独立铺装（房间纹理优先，未设纹理用房间色块纯色） ----
  // 编辑模式下跳过房间色块地板，避免多种房间颜色干扰绘制；预览模式才铺装。
  if (!props.editMode) for (const r of f.rooms) {
    const poly = r.poly
    if (!poly || poly.length < 3) continue
    const roomShapePoints = poly.map((p) => new THREE.Vector2(p[0] - props.canvas.w / 2, -(p[1] - props.canvas.h / 2)))
    const shape = new THREE.Shape(roomShapePoints)
    const geo = new THREE.ShapeGeometry(shape)
    scaleShapeUV(geo, (r.floorTexture || '').startsWith('tile800') ? 80 : FLOOR_TEX_UNIT, roomShapePoints[0].x, roomShapePoints[0].y)
    const mat = r.floorTexture && r.floorTexture !== 'solid'
      ? makeFloorMaterial(r.floorTexture, r.floorColor || '#ffffff')
      : new THREE.MeshStandardMaterial({ color: new THREE.Color(r.floorColor || r.color), roughness: 0.8, metalness: 0, envMapIntensity: 0.5 })
    const mesh = new THREE.Mesh(geo, mat)
    mesh.rotation.x = -Math.PI / 2
    mesh.position.y = 0.4   // 略高于整体地面，避免 z-fighting
    mesh.receiveShadow = true
    mesh.userData.roomId = r.id   // 3D 编辑拾取用
    archGroup.add(mesh)
  }

  // ---- 墙体：按门窗洞口断开逐段 Box + 门窗立体（墙面材质按楼层预设） ----
  const wallMat = makeWallMaterial(f.wallTexture || 'paint', f.wallColor)
  wallMat.opacity = Math.max(0.08, Math.min(1, Number(f.wallOpacity ?? 0.34)))
  wallMat.transparent = wallMat.opacity < 0.999
  wallMat.depthWrite = !wallMat.transparent
  wallMat.needsUpdate = true
  const doorTex = proceduralFurnitureTexture('wood')
  const doorBump = proceduralBumpTexture('wood', 256)
  // 玻璃：必须用普通 alpha 透明（transparent + opacity），不能开 transmission。
  // 原因：three.js 对 transmission>0 的材质走独立透射 pass，只采样不透明物体，
  // 导致透过窗户看不到玻璃后面的半透明墙/半透明家具（表现为"直接穿透"）。
  const glassMat = new THREE.MeshPhysicalMaterial({
    color: 0xcfeaff, transparent: true, opacity: 0.24,
    roughness: 0.03, metalness: 0,
    specularIntensity: 1.0,
    envMapIntensity: 1.3,
    depthWrite: false,
  })
  const frameMat = new THREE.MeshStandardMaterial({ color: 0x878c93, roughness: 0.35, metalness: 0.85, envMapIntensity: 1.0 })   // 铝合金窗框
  const metalMat = new THREE.MeshStandardMaterial({ color: 0x333a44, roughness: 0.32, metalness: 0.72, envMapIntensity: 1.0 })   // 防盗门/五金
  const trackMat = new THREE.MeshStandardMaterial({ color: 0xa7afb8, roughness: 0.42, metalness: 0.6, envMapIntensity: 0.9 })    // 推拉/吊轨轨道

  // 每个门窗洞口可独立设置门扇材质/颜色、框色与玻璃色
  function openingMaterials(o) {
    const tex = o.panelTexture || (o.kind === 'door' ? (o.style === 'security' ? 'metal' : o.style === 'sliding' ? 'glass' : 'wood') : 'aluminum')
    const tint = o.panelColor || ''
    let glass = glassMat
    if (o.glassColor) {
      glass = glassMat.clone()
      glass.color = new THREE.Color(o.glassColor)
    }
    let leaf
    if (tex === 'glass') {
      leaf = glass
    } else if (tex === 'metal') {
      leaf = new THREE.MeshStandardMaterial({ color: tint || 0x333a44, roughness: 0.35, metalness: 0.7, envMapIntensity: 1 })
    } else if (tex === 'white' || tex === 'black') {
      leaf = new THREE.MeshStandardMaterial({ color: tint || (tex === 'white' ? 0xf2efe9 : 0x2b2b2e), roughness: 0.52, metalness: 0.06, envMapIntensity: 0.6 })
    } else {
      leaf = new THREE.MeshPhysicalMaterial({
        map: doorTex, bumpMap: doorBump, bumpScale: 0.5,
        color: tint || (tex === 'walnut' ? 0x6b4a2f : 0x9a7b52),
        roughness: 0.45, metalness: 0.05, clearcoat: 0.3, envMapIntensity: 0.75,
      })
    }
    const frameColor = o.frameColor || (o.kind === 'door'
      ? (tex === 'metal' ? 0x333a44 : tex === 'white' ? 0xe8e4dc : tex === 'black' ? 0x2b2b2e : 0x9a7b52)
      : 0x878c93)
    const frame = new THREE.MeshStandardMaterial({ color: frameColor, roughness: 0.45, metalness: o.kind === 'window' ? 0.6 : 0.1, envMapIntensity: 0.8 })
    const trim = new THREE.MeshStandardMaterial({ color: new THREE.Color(frameColor).multiplyScalar(0.72), roughness: 0.52, metalness: 0.05, envMapIntensity: 0.6 })
    return { leaf, frame, trim, glass }
  }
  const skirtMat = new THREE.MeshStandardMaterial({ color: 0x6e6258, roughness: 0.55, metalness: 0.05, envMapIntensity: 0.6 })   // 踢脚线
  const SKIRT_H = 8.7   // 踢脚线高（≈8.7cm，1 单位 = 1cm）

  // 在两个画布点之间（a/b）放置一段墙体/门窗盒体
  // pickWallId：当前正在构建的墙，用于 3D 拾取时反查所属墙
  // extendStart / extendEnd：两端沿墙方向的延长量（场景单位=cm）。默认 T/2，
  // 让两墙相交处自然搭接；斜角拐角处由调用方按夹角精确计算，避免突出耳朵/缺口。
  let pickWallId = ''
  const addBox = (a, b, y0, y1, mat, thickness, extendStart, extendEnd) => {
    const A = toScene(a[0], a[1]), B = toScene(b[0], b[1])
    let ax = A.x, az = A.z, bx = B.x, bz = B.z
    const dx = B.x - A.x, dz = B.z - A.z
    const len = Math.hypot(dx, dz)
    if (len < 0.5) {
      if (y1 <= y0) return
      const geo = new THREE.BoxGeometry(len, y1 - y0, thickness)
      scaleBoxUV(geo, len, y1 - y0, thickness, WALL_TEX_UNIT)
      const box = new THREE.Mesh(geo, mat)
      box.position.set((A.x + B.x) / 2, (y0 + y1) / 2, (A.z + B.z) / 2)
      box.castShadow = true; box.receiveShadow = true
      if (pickWallId) box.userData.wallId = pickWallId
      archGroup.add(box)
      return
    }
    const ux = dx / len, uz = dz / len
    const es = extendStart ?? thickness / 2
    const ee = extendEnd ?? thickness / 2
    ax -= ux * es; az -= uz * es
    bx += ux * ee; bz += uz * ee
    const rlen = Math.hypot(bx - ax, bz - az)
    if (rlen < 1 || y1 <= y0) return
    const geo = new THREE.BoxGeometry(rlen, y1 - y0, thickness)
    scaleBoxUV(geo, rlen, y1 - y0, thickness, WALL_TEX_UNIT)
    const box = new THREE.Mesh(geo, mat)
    box.position.set((ax + bx) / 2, (y0 + y1) / 2, (az + bz) / 2)
    box.rotation.y = -Math.atan2(bz - az, bx - ax)
    box.castShadow = true
    box.receiveShadow = true
    if (pickWallId) box.userData.wallId = pickWallId
    archGroup.add(box)
  }

  // 在墙线上一点 p 处放置竖向框柱（门套/窗框），截面 fw(沿墙) × t+2(垂直墙)
  const addPost = (p, y0, y1, mat, fw, dirAng, t) => {
    if (y1 <= y0) return
    const P = toScene(p[0], p[1])
    const post = new THREE.Mesh(new THREE.BoxGeometry(fw, y1 - y0, t + 2), mat)
    post.position.set(P.x, (y0 + y1) / 2, P.z)
    post.rotation.y = dirAng
    post.castShadow = true
    post.receiveShadow = true
    if (pickWallId) post.userData.wallId = pickWallId
    archGroup.add(post)
  }

  for (const wall of f.walls) {
    pickWallId = wall.id
    const pts = wall.pts || []
    if (pts.length < 2) continue
    const H = (wall.h || 2.8) * 100   // 米 → 场景单位（1 单位 = 1cm，与画布水平尺度一致）
    const T = Math.max(4, (wall.t || 0.12) * 100)
    const wallOpenings = (f.openings || []).filter((o) => o.wallId === wall.id)

    // 计算折线顶点处相邻两段的夹角，用于决定该端点的延长量。
    // 直角 (90°)：延长 T/2（自然搭接）；锐角 (<90°)：缩短延长避免外侧突出耳朵；
    // 直线 (180°)：不延长（同方向墙自然连续）。
    // 返回值：每个顶点索引 i 对应的延长量（两端共用，因为该顶点处两段都用同一个值）。
    const vertexExtend = (idx) => {
      if (idx <= 0 || idx >= pts.length - 1) return T / 2   // 端点（首/末）：默认延长
      const a = pts[idx - 1], v = pts[idx], b = pts[idx + 1]
      const u1x = v[0] - a[0], u1y = v[1] - a[1]
      const u2x = b[0] - v[0], u2y = b[1] - v[1]
      const l1 = Math.hypot(u1x, u1y), l2 = Math.hypot(u2x, u2y)
      if (l1 < 1e-6 || l2 < 1e-6) return T / 2
      const cosA = (u1x * u2x + u1y * u2y) / (l1 * l2)
      const angleDeg = Math.acos(Math.max(-1, Math.min(1, cosA))) * 180 / Math.PI
      // angleDeg: 内角（相邻两段的夹角）。90°=直角，180°=直线，<90°=锐角
      if (angleDeg >= 150) return 0                          // 近似直线：不延长
      if (angleDeg >= 70 && angleDeg <= 110) return T / 2     // 直角：标准延长
      // 斜角：按比例缩减延长量（越接近直线越短，越接近锐角越短）
      // 公式：延长 = T/2 * sin(内角)，保证外角不突出
      const rad = angleDeg * Math.PI / 180
      return (T / 2) * Math.sin(rad)
    }

    // 判断点 p 是否是折线上的原始顶点（允许延长）还是洞口切开点（不允许延长）。
    // 通过距离容差匹配：p 与 pts[idx] 距离 < 0.5 视为顶点。
    const nearestVertexIdx = (p) => {
      let best = -1, bestD = 0.5
      for (let i = 0; i < pts.length; i++) {
        const d = Math.hypot(p[0] - pts[i][0], p[1] - pts[i][1])
        if (d < bestD) { bestD = d; best = i }
      }
      return best
    }

    // 主墙（全高，洞口处断开）+ 墙根踢脚线（凸出墙两侧）
    for (const sub of wallVisibleSegments(pts, wallOpenings)) {
      for (let i = 0; i < sub.length - 1; i++) {
        const p0 = sub[i], p1 = sub[i + 1]
        // 端点延长量：仅当该端点是折线原始顶点时才延长；洞口切开点不延长。
        const v0 = nearestVertexIdx(p0)
        const v1 = nearestVertexIdx(p1)
        const es = v0 >= 0 ? vertexExtend(v0) : 0   // 起点延长量
        const ee = v1 >= 0 ? vertexExtend(v1) : 0   // 终点延长量
        addBox(p0, p1, 0, H, wallMat, T, es, ee)
        addBox(p0, p1, 0, SKIRT_H, skirtMat, T + 2, es, ee)
      }
    }

    // 门窗立体（按样式渲染：单开/双开/推拉/吊轨/防盗门，平开/落地/飘窗/推拉/固定窗）
    for (const o of wallOpenings) {
      const w = o.width || 0
      const p0 = pointAlong(pts, o.offset || 0)
      const p1 = pointAlong(pts, (o.offset || 0) + w)
      const A = toScene(p0[0], p0[1]), B = toScene(p1[0], p1[1])
      const dirAng = -Math.atan2(B.z - A.z, B.x - A.x)
      const len = Math.max(1, Math.hypot(B.x - A.x, B.z - A.z))
      const ux = (B.x - A.x) / len, uz = (B.z - A.z) / len
      const nx = -uz, nz = ux                        // 墙面法线（场景坐标）
      const mid = pointAlong(pts, (o.offset || 0) + w / 2)
      const C = toScene(mid[0], mid[1])
      const style = o.style || (o.kind === 'door' ? 'single' : 'casement')

      // 沿墙宽 width、高 h0~h1、厚 depth 的板件；offset 沿法线，along 沿墙
      const addPanel = (width, h0, h1, depth, mat, offset = 0, along = 0) => {
        if (h1 <= h0 || width < 1) return null
        const m = new THREE.Mesh(new THREE.BoxGeometry(width, h1 - h0, depth), mat)
        m.position.set(C.x + ux * along + nx * offset, (h0 + h1) / 2, C.z + uz * along + nz * offset)
        m.rotation.y = dirAng
        m.castShadow = true
        m.receiveShadow = true
        archGroup.add(m)
        return m
      }
      // 玻璃扇：玻璃 + 四边框（推拉门/窗共用，可指定玻璃与框材质）
      const addGlassLeaf = (width, h0, h1, depth, offset, along, gm = glassMat, fm = frameMat) => {
        addPanel(width - 6, h0 + 4, h1 - 4, depth * 0.55, gm, offset, along)
        addPanel(width, h0, h0 + 4, depth, fm, offset, along)
        addPanel(width, h1 - 4, h1, depth, fm, offset, along)
        addPanel(4, h0, h1, depth, fm, offset, along - width / 2 + 2)
        addPanel(4, h0, h1, depth, fm, offset, along + width / 2 - 2)
      }
      // 开闭参数：open 0~1；swing 合页左右；flip 内外开
      const open = Math.max(0, Math.min(1, Number(o.open) || 0))
      const swingRight = o.swing === 'right'
      const flip = o.flip === -1 ? -1 : 1
      // 以合页为轴的扇组：局部 x 沿墙、z 沿法线；开门时整扇旋转（angle 由开度/方向决定）
      const makeSwingLeaf = (hingeAlong, angle) => {
        const g = new THREE.Group()
        g.position.set(C.x + ux * hingeAlong, 0, C.z + uz * hingeAlong)
        g.rotation.y = dirAng + angle
        archGroup.add(g)
        const place = (width, h0, h1, depth, mat, offset = 0, along = 0) => {
          if (h1 <= h0 || width < 1) return
          const m = new THREE.Mesh(new THREE.BoxGeometry(width, h1 - h0, depth), mat)
          m.position.set(along, (h0 + h1) / 2, offset)
          m.castShadow = true
          m.receiveShadow = true
          g.add(m)
        }
        place.group = g
        return place
      }

      if (o.kind === 'door') {
        const doorH = Math.min(H, o.height || 200)
        const { leaf: leafMat, frame: frameM, trim: trimM, glass: glassM } = openingMaterials(o)
        // 门套：左右门柱 + 门头（略厚于门扇），底部门槛石
        addPost(p0, 0, doorH, frameM, 3.5, dirAng, T + 1)
        addPost(p1, 0, doorH, frameM, 3.5, dirAng, T + 1)
        addBox(p0, p1, doorH - 3, doorH, frameM, T + 2, 0, 0)
        addBox(p0, p1, doorH, H, wallMat, T, 0, 0)   // 门楣
        addPanel(len + 8, 0, 2.5, T + 10, trackMat, 0)   // 门槛石

        // 在指定 place 函数里画一扇门（门板 + 线脚/加强筋 + 执手锁 + 合页），随扇组整体旋转
        const paintLeaf = (place, width, center, height, handleSide, security = false) => {
          const depth = security ? T * 0.5 : T * 0.35
          place(width, 2, height - 1, depth, leafMat, 0, center)
          if (security) {
            place(width - 14, 8, 30, depth + 2.5, trackMat, 0, center)      // 防踢板
            place(width - 12, 62, 68, depth + 2, trackMat, 0, center)       // 加强筋
            place(width - 12, 124, 130, depth + 2, trackMat, 0, center)
            place(width - 20, 76, 116, depth + 1.5, trimM, 0, center)       // 中部装钣
          } else {
            for (const [y0, y1] of [[height * 0.52, height * 0.82], [height * 0.12, height * 0.42]]) {
              place(width - 24, y0, y1, depth + 1.6, trimM, 0, center)
              place(Math.max(6, width - 32), y0 + 4, y1 - 4, depth + 3.6, leafMat, 0, center)
            }
          }
          const off = depth / 2 + 1.3
          const handleAlong = center + handleSide * (width / 2 - 12)
          place(4, 92, 102, 2.6, metalMat, off, handleAlong)               // 执手底座
          place(12, 95, 99, 2.6, metalMat, off, handleAlong - handleSide * 6) // 执手横杆
          place(2, 84, 89, 2, metalMat, off, handleAlong)                  // 锁孔
          const hingeAlong = center - handleSide * (width / 2 - 5)
          for (const y of [height * 0.18, height * 0.5, height * 0.82]) {
            place(2.6, y - 4, y + 4, 3, metalMat, T * 0.2, hingeAlong)
            place(1.6, y - 1.6, y + 1.6, 3.6, metalMat, T * 0.2, hingeAlong)
          }
        }

        if (style === 'double') {
          const leafW = len / 2 - 1
          const angle = open * (Math.PI / 2) * flip
          // 左扇合页在左端、右扇合页在右端，对开
          paintLeaf(makeSwingLeaf(-len / 2, -angle), leafW, leafW / 2, doorH, 1)
          paintLeaf(makeSwingLeaf(len / 2, angle), leafW, -leafW / 2, doorH, -1)
        } else if (style === 'sliding') {
          const direction = swingRight ? 1 : -1
          const slide = open * len * 0.8 * direction
          addGlassLeaf(len / 2 + 2, 2, doorH - 2, T * 0.32, T * 0.2, direction * (len / 4 - 1), glassM, frameM)                 // 后扇固定
          addGlassLeaf(len / 2 + 2, 2, doorH - 2, T * 0.32, -T * 0.2, -direction * (len / 4 - 1) + slide, glassM, frameM)   // 前扇滑动
          addPanel(len + 8, doorH, doorH + 7, T + 6, trackMat, 0)   // 上轨
          addPanel(len + 6, 0, 2, T + 6, trackMat, 0)               // 下轨
          addPanel(3, 42, 118, 3, metalMat, -T * 0.2 - 2.5, -direction * 6 + slide)
          addPanel(3, 42, 118, 3, metalMat, T * 0.2 + 2.5, direction * 6)
        } else if (style === 'hanging') {
          const slide = open * len * 0.9 * (swingRight ? 1 : -1)
          const L = len - 4
          addPanel(L, 8, doorH - 2, T * 0.35, leafMat, T * 0.55, slide)
          addPanel(L, 12, 22, T * 0.35 + 3, trimM, T * 0.55, slide)              // 下横档
          addPanel(L, doorH - 20, doorH - 10, T * 0.35 + 3, trimM, T * 0.55, slide) // 上横档
          // 谷仓门式 X 斜撑（绕门法线旋转）
          const diag = Math.hypot(L - 12, doorH - 40)
          for (const s of [-1, 1]) {
            const brace = new THREE.Mesh(new THREE.BoxGeometry(diag, 6, T * 0.35 + 3), trimM)
            brace.position.set(C.x + ux * slide + nx * (T * 0.55), (doorH + 4) / 2, C.z + uz * slide + nz * (T * 0.55))
            brace.rotation.y = dirAng
            brace.rotateZ(s * Math.atan2(doorH - 40, L - 12))
            brace.castShadow = true
            archGroup.add(brace)
          }
          addPanel(len + 14, doorH + 1, doorH + 9, 8, trackMat, T * 0.55)       // 吊轨（固定）
          for (const s of [-1, 1]) addPanel(7, doorH + 1, doorH + 8, 5, metalMat, T * 0.55, s * (L / 2 - 10) + slide)   // 吊轮挂件
          addPanel(3, 46, 116, 3, metalMat, T * 0.55 + 3, L / 2 - 8 + slide)    // 竖向拉手
        } else {
          // 单开门 / 防盗门：合页可选左右，内外开由 flip 决定，开度 0~90°
          const angle = open * (Math.PI / 2) * flip * (swingRight ? 1 : -1)
          const place = makeSwingLeaf(swingRight ? len / 2 : -len / 2, angle)
          paintLeaf(place, len, swingRight ? -len / 2 : len / 2, doorH, swingRight ? -1 : 1, style === 'security')
          if (style === 'security') {
            // 猫眼（在扇组内，随门扇一起转动）
            const eye = new THREE.Mesh(new THREE.CylinderGeometry(1.8, 1.8, 3, 12), metalMat)
            eye.position.set(swingRight ? -len / 2 : len / 2, doorH - 42, T * 0.5 / 2 + 2)
            eye.rotation.x = Math.PI / 2
            place.group.add(eye)
          }
        }
      } else {
        const { frame: frameM, glass: glassM } = openingMaterials(o)
        const winH = o.height || 130
        const floorLevel = style === 'floor'
        const bay = style === 'bay'
        let sill, top
        if (floorLevel) { sill = 3; top = H - 3 }
        else if (bay) { sill = 45; top = Math.min(H - 6, sill + winH) }
        else { sill = Math.max(H * 0.15, (H - winH) / 2); top = Math.min(H, sill + winH) }
        addBox(p0, p1, 0, sill, wallMat, T, 0, 0)    // 窗台
        addBox(p0, p1, top, H, wallMat, T, 0, 0)     // 窗楣

        if (bay) {
          // 飘窗：外挑窗台板/顶板 + 正面玻璃 + 两侧玻璃（固定扇）
          const depth = 32
          addPanel(len + 8, sill - 2, sill + 4, depth + T + 6, frameM, depth / 2)
          addPanel(len + 8, top - 4, top + 2, depth + T + 6, frameM, depth / 2)
          addPanel(len, sill + 4, top - 4, T * 0.3, glassM, depth)
          addPanel(len + 6, sill, sill + 4, T * 0.5, frameM, depth)
          addPanel(len + 6, top - 4, top, T * 0.5, frameM, depth)
          addPanel(5, sill, top, T * 0.5, frameM, depth, -len / 2)
          addPanel(5, sill, top, T * 0.5, frameM, depth, len / 2)
          for (const s of [-1, 1]) {
            const g = new THREE.Mesh(new THREE.BoxGeometry(depth, top - sill - 6, T * 0.3), glassM)
            g.position.set(
              C.x + ux * (s * len / 2) + nx * (depth / 2),
              (sill + top) / 2,
              C.z + uz * (s * len / 2) + nz * (depth / 2),
            )
            g.rotation.y = dirAng + Math.PI / 2
            archGroup.add(g)
          }
        } else if (style === 'sliding') {
          const direction = swingRight ? 1 : -1
          const slide = open * len * 0.45 * direction
          addGlassLeaf(len / 2 + 2, sill, top, T * 0.3, T * 0.18, direction * (len / 4 - 1), glassM, frameM)                 // 固定扇
          addGlassLeaf(len / 2 + 2, sill, top, T * 0.3, -T * 0.18, -direction * (len / 4 - 1) + slide, glassM, frameM)   // 活动扇
          addPanel(len + 4, top - 4, top, T + 4, trackMat, 0)
        } else if (style === 'fixed') {
          addPanel(len, sill + 3, top - 3, T * 0.3, glassM, 0)
          addPanel(len, sill, sill + 3, T, frameM, 0)
          addPanel(len, top - 3, top, T, frameM, 0)
          addPanel(4, sill, top, T, frameM, 0, -len / 2 + 2)
          addPanel(4, sill, top, T, frameM, 0, len / 2 - 2)
        } else if (floorLevel) {
          // 落地窗：整面玻璃 + 分格竖梃（固定扇，不可开）
          addPanel(len, sill + 2, top - 2, T * 0.3, glassM, 0)
          addPost(p0, sill, top, frameM, 3, dirAng, T)
          addPost(p1, sill, top, frameM, 3, dirAng, T)
          addPanel(len, sill, sill + 3, T, frameM, 0)
          addPanel(len, top - 3, top, T, frameM, 0)
          const div = Math.max(2, Math.round(len / 100))
          for (let i = 1; i < div; i++) {
            const pm = pointAlong(pts, (o.offset || 0) + (w * i) / div)
            addPost(pm, sill, top, frameM, 3, dirAng, T)
          }
        } else {
          // 平开窗：外框固定，内扇可绕合页打开（开度 0~60°，方向由 swing/flip 决定）
          addPost(p0, sill, top, frameM, 3, dirAng, T)
          addPost(p1, sill, top, frameM, 3, dirAng, T)
          addPanel(len, sill, sill + 3, T, frameM, 0)
          addPanel(len, top - 3, top, T, frameM, 0)
          const angle = open * (Math.PI / 3) * flip * (swingRight ? 1 : -1)
          const place = makeSwingLeaf(swingRight ? len / 2 : -len / 2, angle)
          const center = swingRight ? -len / 2 : len / 2
          place(len - 6, sill + 4, top - 4, T * 0.3, glassM, 0, center)
          place(len - 6, sill + 2, sill + 5, T * 0.4, frameM, 0, center)
          place(len - 6, top - 5, top - 2, T * 0.4, frameM, 0, center)
          place(4, sill + 2, top - 2, T * 0.4, frameM, 0, center - len / 2 + 5)
          place(4, sill + 2, top - 2, T * 0.4, frameM, 0, center + len / 2 - 5)
          place(len - 6, (sill + top) / 2 - 1.5, (sill + top) / 2 + 1.5, T * 0.4, frameM, 0, center)
        }
      }
      // 透明拾取盒：洞口位置整墙高、略厚，方便鼠标点选与拖动门窗
      const pickLen = Math.max(6, len)
      const pick = new THREE.Mesh(
        new THREE.BoxGeometry(pickLen, H, T + 12),
        new THREE.MeshBasicMaterial({ transparent: true, opacity: 0, depthWrite: false }),
      )
      pick.position.set(C.x, H / 2, C.z)
      pick.rotation.y = dirAng
      pick.userData.openingId = o.id
      openingPickGroup?.add(pick)
    }
  }
  pickWallId = ''
  updateOpeningHighlight()
}

async function buildScene() {
  if (!scene) return
  const gen = ++buildToken
  builtFloorId = props.floor.id
  motionPreview.value = false
  try {
  clearScene()
  const f = props.floor
  applyLighting()
  applyRenderBackground(f.lighting?.backgroundColor)

  // 建筑结构（地面/房间/墙/门窗）
  await buildArchitecture()
  // gen 已过期：本代结果被丢弃，解除画布隐藏（由更新的代际负责重建内容）
  if (gen !== buildToken) {
    if (holder.value) holder.value.style.visibility = ''
    return
  }
  syncPlacedLights()

  // ---- 家具：目录开源 glTF 优先，保留自定义 OBJ/glTF 与手作几何回退 ----
  for (const fu of (f.furniture || [])) {
    if (gen !== buildToken) return
    const w = Math.max(4, fu.w || 60)
    const d = Math.max(4, fu.d || 60)
    const hh = Math.max(fu.catalogId === 'rug' ? 0.8 : 4, fu.h || 80)   // 厘米 → 场景单位（1 单位 = 1cm，与宽/深同尺度）
    const elevY = Math.max(0, Number(fu.elev) || 0)                     // 离地高度（厘米）
    const p = toScene(fu.x, fu.y)
    let root = null

    const currentModelPath = furnitureModelPath(fu.model)
    const catalogItem = FURNITURE_CATALOG.find((item) => item.id === fu.catalogId)
      || FURNITURE_CATALOG.find((item) => currentModelPath && furnitureModelPath(item.model) === currentModelPath)
      || FURNITURE_CATALOG.find((item) => LEGACY_FURNITURE_MODEL_CATALOG_IDS[currentModelPath] === item.id)
      || FURNITURE_CATALOG.find((item) => item.name === fu.name)
    const furnitureType = catalogItem?.id || fu.catalogId
    const catalogAsset = catalogItem?.model || null
    if (catalogItem && fu.catalogId !== catalogItem.id) fu.catalogId = catalogItem.id
    // 旧户型把内置 OBJ 路径保存在实例中。目录替换为 glTF 后，自动切到新内置模型；
    // models/furniture/custom 下的用户路径仍作为自定义覆盖保留。
    const isLegacyBundledObj = Object.prototype.hasOwnProperty.call(LEGACY_FURNITURE_MODEL_CATALOG_IDS, currentModelPath)
    const catalogModelPath = furnitureModelPath(catalogAsset)
    const hasCustomModel = currentModelPath && currentModelPath !== catalogModelPath && !isLegacyBundledObj
    const modelToLoad = hasCustomModel ? fu.model : (catalogAsset?.gltf ? catalogAsset : null)
    if (furnitureModelPath(modelToLoad)) {
      const raw = await loadFurnitureModel(modelToLoad).catch(() => null)
      if (gen !== buildToken) { disposeObject(raw); if (holder.value) holder.value.style.visibility = ''; return }
      if (raw) {
        // 按编辑器尺寸归一化三个轴并落地居中，确保不同来源的模型不会以原始单位
        // 或轴向差异撑满画布；包装 Group 单独承载旋转，避免偏心旋转。
        const wrap = new THREE.Group()
        wrap.add(raw)
        const bb = new THREE.Box3().setFromObject(raw)
        const size = new THREE.Vector3(); bb.getSize(size)
        if (modelToLoad?.gltf) {
          raw.scale.set(
            size.x > 1e-6 ? w / size.x : 1,
            size.y > 1e-6 ? hh / size.y : 1,
            size.z > 1e-6 ? d / size.z : 1,
          )
        } else {
          const scale = Math.min(
            size.x > 0 ? w / size.x : 1,
            size.y > 0 ? hh / size.y : 1,
            size.z > 0 ? d / size.z : 1,
          )
          raw.scale.setScalar(scale)
        }
        const bb2 = new THREE.Box3().setFromObject(raw)
        const center = new THREE.Vector3(); bb2.getCenter(center)
        raw.position.set(-center.x, -bb2.min.y, -center.z)
        raw.traverse((o) => { if (o.isMesh) { o.castShadow = true; o.receiveShadow = true } })
        wrap.rotation.y = (fu.rotation || 0) * Math.PI / 180
        wrap.position.set(p.x, elevY, p.z)
        furnitureGroup.add(wrap)
        root = wrap
      }
    }

    if (!root) {
      // 未配置外部模型的目录家具使用精修手作模型；只有未知类型才回退基础占位。
      const pm = buildFloorplanFurniture(THREE, furnitureType, w, hh, d)
      if (pm) {
        const wrap = new THREE.Group()
        wrap.userData.floorplanProcedural = true
        wrap.add(pm)
        wrap.rotation.y = (fu.rotation || 0) * Math.PI / 180
        wrap.position.set(p.x, elevY, p.z)
        furnitureGroup.add(wrap)
        root = wrap
      } else {
        const box = new THREE.Mesh(new THREE.BoxGeometry(w, hh, d), null)
        box.position.set(p.x, elevY + hh / 2, p.z)
        box.rotation.y = (fu.rotation || 0) * Math.PI / 180
        box.castShadow = true
        box.receiveShadow = true
        furnitureGroup.add(box)
        root = box
      }
    }

    // 统一应用材质参数（颜色/金属度/粗糙度/贴图），并标记供编辑态射线拾取
    applyFurnitureMaterial(root, fu)
    root.userData.furnitureId = fu.id
    furnitureNodes.push({
      fu, root, w: fu.w, d: fu.d, h: fu.h,
      basePosition: root.position.clone(), baseRotationY: root.rotation.y, baseScale: root.scale.clone(),
      motionPhase: furnitureNodes.length * 1.618,
      matKey: [fu.color, fu.metalness, fu.roughness, fu.texture, fu.opacity ?? 1, JSON.stringify(fu.parts || {})].join('|'),
      modelKey: furnitureModelKey(fu.model),
    })
  }

  updateSelectionDims()
  emitFurnitureParts()
  ensureRotateHandle()
  ensureMoveHandle()
  updateRotateHandle()
  updateMoveHandle()
  updateGrid()
  ensureWorldAxes()
  updateWorldAxes()
  updateCompass()
  ensureModelRotateRing()
  updateModelRotateRing()

  // 楼层切换触发的重建已完成（gen 未过期）：解除画布隐藏，避免空窗帧闪现旧地板
  if (holder.value && holder.value.style.visibility === 'hidden') holder.value.style.visibility = ''

  // ---- 设备图标：CSS2DObject + 迷你 Vue app ----
  const sorted = [...props.items].sort((a, b) => a.dev.y - b.dev.y)
  sorted.forEach((it, idx) => {
    const div = document.createElement('div')
    div.style.pointerEvents = 'auto'
    div.style.cursor = 'pointer'
    div.style.zIndex = String(idx + 1)
    const app = createApp(DeviceIconRenderer, {
      device: it.dev,
      entity: it.entity,
      size: Math.max(28, it.dev.size * 0.8),
      onClick: (ev) => {
        if (suppressIconClick) { suppressIconClick = false; return }
        // 查看态没有拖拽分支：滑过图标补发的 click 必须按轻触口径判定，否则滑动就打开设备抽屉
        if (!isTap(ev)) return
        emit('device-click', it.dev)
      },
      onPointerdown: (ev) => startDeviceDrag(it.dev, ev),
      onContextmenu: (ev) => {
        ev.preventDefault()
        ev.stopPropagation()
        emit('context-menu', { x: ev.clientX, y: ev.clientY, key: 'device:' + it.dev.id })
      },
    })
    app.mount(div)
    iconApps.push(app)
    const p = toScene(it.dev.x, it.dev.y)
    const obj = new (css2dRef())(div)
    obj.position.set(p.x, 160, p.z)   // 图标悬浮到人眼高度上方（≈1.6m+）
    scene.add(obj)
    deviceNodes.push({ id: it.dev.id, obj })
  })
  } finally {
    // 任何分支（正常完成 / gen 过期返回 / 异常抛出）都必须保证画布恢复可见，
    // 否则 holder 永久留在 hidden → 用户看到一片空白。
    if (holder.value && holder.value.style.visibility === 'hidden') {
      holder.value.style.visibility = ''
    }
  }
}

// CSS2DObject 构造器引用（动态 import 后保存）
let CSS2DObjectCtor = null
function css2dRef() { return CSS2DObjectCtor }

// 家具增删/尺寸变化 → 防抖全量重建（避免拖拽/滑动期间频繁重载模型）
function scheduleRebuild() {
  if (rebuildTimer) return
  rebuildTimer = setTimeout(() => { rebuildTimer = null; if (scene) { buildScene(); updateModelRotateRing() } }, 160)
}

// 墙/门/窗/房间变化 → 防抖只重建架构层（不触碰家具模型与设备图标）
// 拖动门窗时缩短防抖间隔，让洞口跟随更跟手
function scheduleArchRebuild() {
  if (archTimer) return
  archTimer = setTimeout(() => {
    archTimer = null
    buildArchitecture()
    updateSelectionDims()
    if (editDrag?.kind !== 'model-rotate') updateModelRotateRing()
  }, editDrag?.kind === 'opening' ? 60 : 120)
}

// 把每件家具的可用部位回传编辑面板（手作模型按部件角色，外部模型按网格名）
function emitFurnitureParts() {
  const map = {}
  for (const node of furnitureNodes) {
    const parts = node.root.userData.floorplanParts
    if (parts && parts.length) map[node.fu.id] = parts
  }
  emit('furniture-parts', map)
}

// ---- 锁定按钮 + 尺寸标注：只跟随当前选中对象显示 ----
// 编辑态给选中对象生成一个「锁按钮 + 尺寸」组合块（统一放进 dimGroup），
// 未选中对象不显示锁按钮，避免画布被大量图标占满。

const LOCK_LABELS = { furniture: '模型', light: '灯光', device: '设备', opening: '门窗', wall: '墙体', room: '房间', floor: '地板' }

function lockLabel(kind) { return LOCK_LABELS[kind] || '对象' }

function applyLockBtn(btn, target, kind) {
  const locked = !!target?.locked
  const label = lockLabel(kind)
  btn.textContent = locked ? 'lock' : 'lock_open'
  btn.title = locked ? `已锁定${label}（点击解锁）` : `点击锁定${label}`
  btn.setAttribute('aria-label', btn.title)
  btn.style.cssText = 'pointer-events:auto;cursor:pointer;width:22px;height:22px;border-radius:6px;border:1px solid rgba(255,255,255,.65);background:rgba(15,23,42,.72);color:#fff;display:flex;align-items:center;justify-content:center;font-size:14px;line-height:1;font-family:"Material Symbols Outlined";backdrop-filter:blur(4px);box-shadow:0 1px 4px rgba(0,0,0,.4);'
}

// 锁定按钮：点击切换该对象的 locked 字段，并阻止冒泡避免触发画布选中/拖动
function makeLockBtn(kind, target) {
  const btn = document.createElement('button')
  btn.type = 'button'
  applyLockBtn(btn, target, kind)
  btn.addEventListener('pointerdown', (ev) => ev.stopPropagation())
  btn.addEventListener('click', (ev) => {
    ev.stopPropagation()
    emit('toggle-lock', { kind, id: target.id })
  })
  return btn
}

// 纯尺寸文本（与锁定按钮同款外观）
function dimTextEl(text) {
  const span = document.createElement('span')
  span.className = DIM_CLASS
  span.textContent = text
  return span
}

// 「锁按钮 + 尺寸」组合块：锁定按钮与标注显示在同一行
function dimChipEl(kind, target, text) {
  const wrap = document.createElement('div')
  wrap.className = 'flex items-center gap-1 select-none'
  wrap.appendChild(makeLockBtn(kind, target))
  if (text) wrap.appendChild(dimTextEl(text))
  return wrap
}

// 把 CSS2D 元素放到尺寸标注层
function addDimEl(el, x, y, z) {
  const obj = new CSS2DObjectCtor(el)
  obj.position.set(x, y, z)
  dimGroup.add(obj)
  return obj
}


function syncFurniture() {
  if (!scene || !THREE) return
  const list = props.floor.furniture || []
  const ids = new Set(list.map((x) => x.id))
  if (ids.size !== furnitureNodes.length || furnitureNodes.some((n) => !ids.has(n.fu.id))) {
    scheduleRebuild(); return
  }
  for (const fu of list) {
    const node = furnitureNodes.find((n) => n.fu.id === fu.id)
    if (!node) continue
    node.fu = fu
    const p = toScene(fu.x, fu.y)
    node.basePosition.set(p.x, Math.max(0, Number(fu.elev) || 0), p.z)
    node.baseRotationY = (fu.rotation || 0) * Math.PI / 180
    node.root.position.copy(node.basePosition)
    node.root.rotation.y = node.baseRotationY
    const mKey = furnitureModelKey(fu.model)
    if (node.w !== fu.w || node.d !== fu.d || node.h !== fu.h || node.modelKey !== mKey) { scheduleRebuild(); return }
    const key = [fu.color, fu.metalness, fu.roughness, fu.texture, fu.opacity ?? 1, JSON.stringify(fu.parts || {})].join('|')
    if (node.matKey !== key) {
      node.matKey = key
      applyFurnitureMaterial(node.root, fu)
    }
  }
  updateSelectionDims()
  updateRotateHandle()
  updateMoveHandle()
}

// 设备位置变化 → 实时同步 CSS2D 图标位置（y 固定 26，避免重建标签）
function syncDevices() {
  if (!scene) return
  const byId = new Map(deviceNodes.map((n) => [n.id, n]))
  for (const it of props.items) {
    const node = byId.get(it.dev.id)
    if (!node) continue
    const p = toScene(it.dev.x, it.dev.y)
    node.obj.position.set(p.x, 160, p.z)
  }
  updateSelectionDims()
}

onMounted(async () => {
  await nextTick()
  await init()
})

// 楼层切换 → 重建场景内容：先隐藏画布，等新场景（含地板）异步构建完成再显示，
// 避免 clearScene 与 await buildArchitecture 之间的空窗帧闪现旧地板。
// 注意：只在「楼层 id 变化」时隐藏；同一楼层的增删/撤销只做常规重建，避免白屏闪烁。
let builtFloorId = ''
watch(() => props.floor.id, (id) => {
  if (!scene || id === builtFloorId) return
  // 隐藏放在 rAF 里：先让浏览器把 visibility:hidden 应用到下一帧的 paint，
  // 再由 buildScene 同步 clearScene，避免旧地板 GPU 帧缓存残留一帧。
  requestAnimationFrame(() => {
    if (holder.value) holder.value.style.visibility = 'hidden'
    // 兜底：3 秒后若 buildScene 异常未解除隐藏，强制恢复，避免画布永久空白
    setTimeout(() => {
      if (holder.value && holder.value.style.visibility === 'hidden') {
        holder.value.style.visibility = ''
      }
    }, 3000)
  })
  buildScene()
})

// 设备数量变化（增删设备）→ 需要重建图标；位置变化走 syncDevices 轻量同步
watch(() => props.items.length, (n, o) => {
  if (scene && n !== o) buildScene()
})

// 墙体 / 门窗洞口 / 房间 / 地板（形状/颜色/材质）变化 → 防抖只重建架构层（编辑态 3D 实时预览）
watch(() => [props.floor.walls, props.floor.openings, props.floor.rooms, props.floor.floorPoly, props.floor.floorEnabled, props.floor.floorThickness, props.floor.floorColor, props.floor.floorTexture, props.floor.wallColor, props.floor.wallTexture, props.floor.wallOpacity], scheduleArchRebuild, { deep: true })

// 背景底图（图片/透明度）变化 → 重建架构层，纹理走缓存不重新 decode
watch(() => props.floor.bg, scheduleArchRebuild, { deep: true })

// 设备位置（2D 拖拽）变化 → 实时同步 CSS2D 图标位置
watch(() => props.items, syncDevices, { deep: true })

// 家具（位置/材质/增删）变化 → 轻量同步或防抖重建
watch(() => props.floor.furniture, syncFurniture, { deep: true })

// 设备/地板锁定状态变化 → 刷新「锁 + 尺寸」块的图标
watch(() => props.floor.devices, () => { if (scene) updateSelectionDims() }, { deep: true })
watch(() => props.floor.locked, () => { if (scene) updateSelectionDims() })

// 选中家具/灯光/设备/门窗变化 → 更新 3D 高亮、旋转手柄与轴向手柄，并刷新「锁 + 尺寸」块
watch(() => [props.selectedFurnitureId, props.selectedLightId, props.selectedDeviceId, props.selectedOpeningId], () => {
  if (!scene) return
  updateRotateHandle()
  updateMoveHandle()
  updateOpeningHighlight()
  updateSelectionDims()
})

// 选中墙体 / 房间 / 地板或编辑态切换 → 刷新尺寸标注与锁定按钮
watch(() => [props.selectedWallId, props.selectedRoomId, props.selectedFloorId, props.editMode], () => {
  if (scene) updateSelectionDims()
})

// 墙体形状 / 地板轮廓变化（含拖拽） → 尺寸标注跟随
watch(() => props.floor.walls, () => { if (scene) updateSelectionDims() }, { deep: true })
watch(() => props.floor.floorPoly, () => { if (scene) updateSelectionDims() }, { deep: true })

// 工具切换 → 清空草稿；相机始终可缩放/平移（绘制时左键被拦截，不会误旋转）
watch(() => props.tool, (t) => {
  if (draft.tool && draft.tool !== t) clearDraft()
  if (controls) controls.enabled = true
  updateMoveHandle()
})

// 查看/编辑切换 → 手柄与草稿可见性
watch(() => props.editMode, (v) => {
  if (!v) clearDraft()
  updateRotateHandle()
  updateMoveHandle()
  updateGrid()
  updateOpeningHighlight()
  updateWorldAxes()
  scheduleArchRebuild()
})

// 吸附开关（网格开关同时控制网格显示）与画布尺寸/网格步进 → 重建网格
watch(() => props.snaps, () => { if (scene) updateGrid() }, { deep: true })
// 画布尺寸/网格步进 → 重建网格与坐标轴；尺寸变化同时重建架构（地面按画布铺满）
watch(() => `${props.canvas.w}|${props.canvas.h}|${props.canvas.grid}|${props.floor.id}`, () => {
  if (!scene) return
  ensureGrid()
  updateGrid()
  updateWorldAxes()
  scheduleArchRebuild()
})
// 坐标系原点（数字输入或拖动）变化 → 同步三轴位置
watch(() => props.canvas.origin, () => { if (scene) updateWorldAxes() }, { deep: true })
// 整体旋转手柄：选中对象/切换工具/多选时更新显隐与半径
watch(() => [props.editMode, props.tool, props.floor.id, props.multiKeys.length,
  props.selectedFurnitureId, props.selectedWallId, props.selectedFloorId,
  props.selectedRoomId, props.selectedLightId, props.selectedOpeningId], () => {
  if (scene) updateModelRotateRing()
})

// 光照参数变化 → 实时更新灯光（不重建场景）
watch(() => props.floor.lighting, () => { if (scene) applyLighting() }, { deep: true })
watch(() => [props.floor.id, props.floor.lighting?.backgroundColor], ([, color]) => { if (scene) applyRenderBackground(color) })

// 灯具位置/参数实时同步，不重建建筑和家具。
watch(() => props.floor.lights, syncPlacedLights, { deep: true })
watch(() => props.lightStates, syncPlacedLights, { deep: true })

onBeforeUnmount(() => {
  cancelAnimationFrame(raf)
  if (resizeObs) { resizeObs.disconnect(); resizeObs = null }
  clearScene()
  // 常驻辅助对象（网格 / 门窗拾取组）在卸载时单独释放
  if (gridLines) {
    if (gridLines.parent) gridLines.parent.remove(gridLines)
    gridLines.geometry?.dispose()
    gridLines.material?.dispose()
    gridLines = null
  }
  if (openingPickGroup) {
    clearOpeningPicks()
    if (openingPickGroup.parent) openingPickGroup.parent.remove(openingPickGroup)
    openingPickGroup = null
  }
  disposeWorldAxes()
  disposeModelRotateRing()
  if (lightGlowTexture) { lightGlowTexture.dispose(); lightGlowTexture = null }
  for (const texture of new Set([...furnitureTextureCache.values(), ...furnitureBumpCache.values()])) texture?.dispose()
  furnitureTextureCache.clear()
  furnitureBumpCache.clear()
  if (scene) {
    if (scene.environment) scene.environment.dispose()
    if (bgGradient) { bgGradient.dispose(); bgGradient = null }
  }
  if (controls) controls.dispose()
  const holderEl = holder.value
  if (holderEl) {
    holderEl.removeEventListener('pointerdown', onEditorPointerDown, true)
    holderEl.removeEventListener('pointerup', onEditorPointerUp, true)
    holderEl.removeEventListener('pointermove', onEditorHover, true)
    holderEl.removeEventListener('dblclick', onEditorDblClick, true)
    holderEl.removeEventListener('contextmenu', onCanvasContextMenu, true)
  }
  window.removeEventListener('keydown', onEditorKeydown)
  window.removeEventListener('pointermove', onEditPointerMove)
  if (renderer) {
    renderer.domElement.removeEventListener('pointerdown', onViewPointerDown, true)
    renderer.domElement.removeEventListener('pointerup', onViewPointerUp, true)
    window.removeEventListener('pointermove', onViewPointerMove)
    renderer.dispose()
    renderer.domElement.remove()
  }
  if (labelRenderer) labelRenderer.domElement.remove()
  if (rebuildTimer) { clearTimeout(rebuildTimer); rebuildTimer = null }
  if (archTimer) { clearTimeout(archTimer); archTimer = null }
  archGroup = null
  furnitureGroup = null
  placedLightsGroup = null
  scene = null
})
</script>
