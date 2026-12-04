// 户型图文档模型与工具函数。
// 文档结构（存 user_prefs 的 floorplan_doc key，JSON 字符串）：
// {
//   version, canvas: {w, h, grid},
//   floors: [{
//     id, name, bg: {dataUrl, opacity}, lights: [{id,name,type,x,y,color,intensity,range,height,length,rotation,entityId,enabled}], wallOpacity,
//     walls: [{id, pts, h, t}],                       // h 墙高(米) t 墙厚(米)
//     openings: [{id, wallId, offset, width, height, kind: door|window, style, name,
//                 open, swing, flip, panelTexture, panelColor, frameColor, glassColor}],  // 门窗洞口
//     furniture: [{id, catalogId, category, name, x, y, w, d, h, rotation, icon, color, texture, animation, model, elev, parts}],
//       // 普通家具；animation 为 3D 预览动作；elev 为离地高度（厘米）；parts 为分部位材质覆盖 { 部位: {texture, color} }
//     rooms: [{id, name, area, poly, color}],
//     devices: [{id, deviceId, entityId, x, y, size, roomId,
//                icon: {kind: material|image|code, name, dataUrl, code: {html, css, js}},
//                stateMap: {on: {color, icon}, off: {color, icon}} }]
//   }]
// }

// 设备主实体：优先可控域（灯/空调/窗帘/开关/风扇），其次任意未禁用实体。
// 传感器等只读设备也展示，开关代理到主实体失败时静默回滚。
export const PRIMARY_DOMAINS = ['light', 'climate', 'cover', 'fan', 'switch', 'plug', 'media_player', 'lock']

export function mainEntityOf(d) {
  const list = (d.entities || []).filter((e) => !e.disabled)
  if (!list.length) return null
  for (const dom of PRIMARY_DOMAINS) {
    const hit = list.find((e) => e.domain === dom)
    if (hit) return hit
  }
  return list[0]
}

let seq = 0
export function uid(prefix = 'id') {
  seq = (seq + 1) % 1e6
  return `${prefix}-${Date.now().toString(36)}${seq.toString(36)}`
}

export function snap(v, grid = 20) {
  if (!grid || grid <= 1) return Math.round(v)
  return Math.round(v / grid) * grid
}

export function clamp(v, min, max) {
  return Math.min(max, Math.max(min, v))
}

// 旧版随包 OBJ 路径映射：升级到 glTF 后迁移旧户型，并区分用户自定义路径。
export const LEGACY_FURNITURE_MODEL_CATALOG_IDS = Object.freeze({
  'models/furniture/sofa/sofa1.obj': 'sofa',
  'models/furniture/coffee_table/tableBasse.obj': 'coffee_table',
  'models/furniture/tv_stand/TVCenter.obj': 'tv_stand',
  'models/furniture/bed/lettoCiliegio.obj': 'bed',
  'models/furniture/wardrobe/armoireLotus.obj': 'wardrobe',
  'models/furniture/nightstand/meubleChevet.obj': 'nightstand',
  'models/furniture/dining_table/table2.obj': 'dining_table',
  'models/furniture/chair/chair.obj': 'chair',
  'models/furniture/counter/kitchenIsland.obj': 'counter',
  'models/furniture/fridge/frigo.obj': 'fridge',
  'models/furniture/desk/scrivania160W.obj': 'desk',
  'models/furniture/bookshelf/bookcase.obj': 'bookshelf',
  'models/furniture/bathtub/bathtub_jet_system.obj': 'bathtub',
  'models/furniture/toilet/toilet_hang_round.obj': 'toilet',
  'models/furniture/washer/washer_dryer.obj': 'washer',
})

export function defaultFloor(name = '一层') {
  // IBL 环境光照提供环境填充，直射光只需塑造阴影立体感
  return { id: uid('f'), name, bg: { dataUrl: '', opacity: 0.6 }, walls: [], openings: [], furniture: [], rooms: [], devices: [], lights: [], lighting: { ambient: 0.25, dir: 2.2, environment: 0.55, backgroundColor: '#cbc8be', color: '#ffffff', shadow: true, azimuth: 45, elevation: 55 }, floorPoly: null, floorEnabled: true, floorThickness: 10, floorColor: '', floorTexture: 'wood', wallColor: '', wallTexture: 'paint', wallOpacity: 0.34 }
}

export function defaultDoc() {
  return { version: 1, canvas: { w: 1000, h: 800, grid: 20, origin: { x: 0, y: 0 } }, floors: [defaultFloor('一层')] }
}

// 解析后端返回的文档 JSON；损坏/缺失时回退默认文档。
export function parseDoc(raw) {
  try {
    const doc = typeof raw === 'string' ? JSON.parse(raw) : raw
    if (!doc || !Array.isArray(doc.floors) || !doc.floors.length) return defaultDoc()
    if (!doc.canvas || !doc.canvas.w) doc.canvas = { w: 1000, h: 800, grid: 20 }
    // 参考原点（厘米）：默认画布左上角；编辑态可拖动三轴改变位置，仅作参考不改对象坐标
    const origin = doc.canvas.origin || {}
    doc.canvas.origin = {
      x: clamp(Number(origin.x) || 0, 0, doc.canvas.w),
      y: clamp(Number(origin.y) || 0, 0, doc.canvas.h),
    }
    for (const f of doc.floors) {
      f.bg = f.bg || { dataUrl: '', opacity: 0.6 }
      f.lighting = { ambient: 0.25, dir: 2.2, environment: 0.55, backgroundColor: '#cbc8be', color: '#ffffff', shadow: true, azimuth: 45, elevation: 55, ...(f.lighting || {}) }
      if (f.lighting.azimuth == null) f.lighting.azimuth = 45
      if (f.lighting.elevation == null) f.lighting.elevation = 55
      if (f.lighting.environment == null || !Number.isFinite(Number(f.lighting.environment))) f.lighting.environment = 0.55
      f.lighting.environment = clamp(Number(f.lighting.environment), 0, 1.5)
      if (typeof f.lighting.backgroundColor !== 'string' || !/^#[0-9a-f]{6}$/i.test(f.lighting.backgroundColor)) f.lighting.backgroundColor = '#cbc8be'
      // 迁移无 IBL 时代的高环境光旧默认（会洗平阴影、无对比度）
      if ((f.lighting.ambient === 2.2 && f.lighting.dir === 3.0)
        || (f.lighting.ambient === 1.0 && f.lighting.dir === 3.4)) {
        f.lighting.ambient = 0.25; f.lighting.dir = 2.2
      }
      f.walls = Array.isArray(f.walls) ? f.walls : []
      f.openings = Array.isArray(f.openings) ? f.openings : []
      f.furniture = Array.isArray(f.furniture) ? f.furniture : []
      f.rooms = Array.isArray(f.rooms) ? f.rooms : []
      f.lights = Array.isArray(f.lights) ? f.lights : []
      if (f.wallOpacity == null || !Number.isFinite(Number(f.wallOpacity))) f.wallOpacity = 0.34
      f.wallOpacity = clamp(Number(f.wallOpacity), 0.08, 1)
      // 地板多边形：null = 用整个画布；数组 = 自定义形状
      if (f.floorPoly === undefined) f.floorPoly = null
      if (f.floorEnabled == null) f.floorEnabled = true
      else f.floorEnabled = f.floorEnabled !== false
      if (f.floorThickness == null || !Number.isFinite(Number(f.floorThickness))) f.floorThickness = 10
      f.floorThickness = clamp(Number(f.floorThickness), 0.1, 100)
      if (f.floorColor == null) f.floorColor = ''
      if (f.floorTexture == null) f.floorTexture = 'wood'
      else if (f.floorTexture === '') f.floorTexture = 'solid'
      // 墙面材质（3D 渲染）：wallColor 空 = 白墙原色；wallTexture 默认乳胶漆
      if (f.wallColor == null) f.wallColor = ''
      if (f.wallTexture == null) f.wallTexture = 'paint'
      // 房间字段归一化：补齐地板材质字段
      for (const r of f.rooms) {
        if (!r.id) r.id = uid('r')
        r.name = r.name || '房间'
        r.color = r.color || '#F5A623'
        if (r.floorColor == null) r.floorColor = ''   // 空 = 用 r.color 渲染
        if (r.floorTexture == null || r.floorTexture === '') r.floorTexture = f.floorTexture === 'solid' ? 'solid' : (f.floorTexture || 'wood')
      }
      f.devices = Array.isArray(f.devices) ? f.devices : []
      // 墙体字段归一化：id 供洞口引用，h/t 默认 2.8m/0.12m
      for (const w of f.walls) {
        if (!w.id) w.id = uid('w')
        if (w.h == null) w.h = 2.8
        if (w.t == null) w.t = 0.12
      }
      // 门窗洞口字段归一化
      for (const o of f.openings) {
        if (!o.id) o.id = uid('o')
        o.kind = o.kind === 'window' ? 'window' : 'door'
        // 旧数据没有 style：门回退单开门，窗回退平开窗
        if (!o.style || !openingSpec(o.kind, o.style)) o.style = o.kind === 'door' ? 'single' : 'casement'
        if (o.width == null) o.width = o.kind === 'door' ? 90 : 120
        if (o.height == null) o.height = o.kind === 'door' ? 200 : 130
        if (o.offset == null) o.offset = 0
        const spec = openingSpec(o.kind, o.style)
        o.name = o.name || spec.name
        // 开闭状态（0 关 ~ 1 全开）、合页方向与内外开；材质可独立设置
        o.open = clamp(Number(o.open) || 0, 0, 1)
        o.swing = o.swing === 'right' ? 'right' : 'left'
        o.flip = o.flip === -1 ? -1 : 1
        o.panelTexture = o.panelTexture || spec.texture || (o.kind === 'door' ? 'wood' : 'aluminum')
        o.panelColor = o.panelColor || ''
        o.frameColor = o.frameColor || ''
        o.glassColor = o.glassColor || ''
      }
      // 家具字段归一化
      for (const fu of f.furniture) {
        if (!fu.id) fu.id = uid('fr')
        if (!fu.catalogId && LEGACY_FURNITURE_MODEL_CATALOG_IDS[fu.model?.obj]) {
          fu.catalogId = LEGACY_FURNITURE_MODEL_CATALOG_IDS[fu.model.obj]
        }
        fu.rotation = fu.rotation || 0
        if (fu.w == null) fu.w = 60
        if (fu.d == null) fu.d = 60
        if (fu.h == null) fu.h = 80
        // 材质/渲染字段（未持久化的旧文档补齐默认值）
        // 兼容旧 OBJ 文档与新 glTF 文档；默认 OBJ 升级到目录的 glTF。
        const catalogAsset = catalogModel(fu.catalogId)
        const hadSavedModelPath = Boolean(fu.model?.obj || fu.model?.gltf)
        const legacyDefaultModelId = LEGACY_FURNITURE_MODEL_CATALOG_IDS[fu.model?.obj]
        const migratedToGltf = Boolean(catalogAsset?.gltf && legacyDefaultModelId === fu.catalogId)
        fu.model = migratedToGltf
          ? catalogAsset
          : (fu.model && (fu.model.obj || fu.model.gltf)) ? fu.model : catalogAsset
        if (fu.color == null) fu.color = catalogColor(fu.catalogId) || '#8A8986'
        if (fu.metalness == null) fu.metalness = 0.05
        if (fu.roughness == null) fu.roughness = 0.7
        // 内置模型切换到 glTF 后，旧目录默认的程序纹理不应覆盖模型自身贴图。
        if (catalogAsset?.gltf
          && (migratedToGltf || !hadSavedModelPath)
          && fu.texture === CATALOG_TEXTURE_DEFAULTS[fu.catalogId]) fu.texture = 'original'
        // 旧文档的空纹理预设迁移为适合该家具的默认设计材质。
        if (fu.texture == null || fu.texture === '') fu.texture = defaultFurnitureTexture(fu.catalogId, catalogAsset)
        if (!['none', 'turntable', 'float', 'sway'].includes(fu.animation)) fu.animation = 'none'
        // 离地高度（厘米）：0 为落地，可用于吊柜、电视、装饰画等悬空摆放。
        fu.elev = clamp(Number.isFinite(Number(fu.elev)) ? Number(fu.elev) : 0, 0, 300)
        // 透明度：1 为不透明，0.1~0.9 为半透明，用于透视查看内部布局。
        fu.opacity = clamp(Number.isFinite(Number(fu.opacity)) ? Number(fu.opacity) : 1, 0.1, 1)
        // 分部位材质覆盖：{ 部位key: { texture, color } }，未设置的部位沿用整体材质。
        if (!fu.parts || typeof fu.parts !== 'object' || Array.isArray(fu.parts)) fu.parts = {}
        for (const [key, val] of Object.entries(fu.parts)) {
          if (!val || typeof val !== 'object' || Array.isArray(val)) { delete fu.parts[key]; continue }
          if (val.texture === 'original' || val.texture === '') delete val.texture
          if (typeof val.texture !== 'string') delete val.texture
          if (typeof val.color !== 'string' || !val.color) delete val.color
          if (!val.texture && !val.color) delete fu.parts[key]
        }
      }
      // 可布置灯光：坐标以画布为单位，range 使用米，height 为离地高度（米）。
      for (const light of f.lights) {
        if (!light.id) light.id = uid('light')
        light.name = light.name || '吊灯'
        light.color = light.color || '#ffd59a'
        if (!['ceiling', 'spot', 'strip', 'area'].includes(light.type)) light.type = 'ceiling'
        light.x = Number.isFinite(Number(light.x)) ? Number(light.x) : doc.canvas.w / 2
        light.y = Number.isFinite(Number(light.y)) ? Number(light.y) : doc.canvas.h / 2
        light.intensity = clamp(Number.isFinite(Number(light.intensity)) ? Number(light.intensity) : 1, 0.2, 2.5)
        light.range = clamp(Number.isFinite(Number(light.range)) ? Number(light.range) : 6, 2, 12)
        light.height = clamp(Number.isFinite(Number(light.height)) ? Number(light.height) : 2.6, 1.8, 3.8)
        light.length = clamp(Number.isFinite(Number(light.length)) ? Number(light.length) : 4, 1, 12)
        const rotation = Number(light.rotation)
        light.rotation = Number.isFinite(rotation) ? ((rotation % 360) + 360) % 360 : 0
        if (typeof light.entityId !== 'string') light.entityId = ''
        if (light.enabled == null) light.enabled = true
      }
      // 设备字段归一化：补齐 icon/stateMap 缺失字段，避免旧文档触发 undefined 访问
      for (const d of f.devices) {
        d.size = d.size || 44
        d.icon = d.icon || { kind: 'material', name: 'widgets', dataUrl: '', code: { html: '', css: '', js: '' } }
        d.icon.code = d.icon.code || { html: '', css: '', js: '' }
        d.stateMap = d.stateMap || {}
        d.stateMap.on = d.stateMap.on || { color: '#F5A623', icon: '' }
        d.stateMap.off = d.stateMap.off || { color: '#8A8986', icon: '' }
      }
    }
    return doc
  } catch {
    return defaultDoc()
  }
}

// 由注册表设备生成一个放置项（默认 material 图标，按域取字形）。
export function placementFromDevice(regDevice, x, y, domainGlyph) {
  const me = mainEntityOf(regDevice)
  const domain = regDevice.domain || (me && me.domain) || 'switch'
  return {
    id: uid('dev'),
    deviceId: regDevice.device && regDevice.device.id ? String(regDevice.device.id) : '',
    entityId: me ? me.entity_id : '',
    x, y, size: 44, roomId: '',
    icon: { kind: 'material', name: (domainGlyph && domainGlyph[domain]) || 'widgets', dataUrl: '', code: { html: '', css: '', js: '' } },
    stateMap: { on: { color: '#F5A623', icon: '' }, off: { color: '#8A8986', icon: '' } },
  }
}

// 图片压缩为 dataURL：长边 ≤ maxDim，JPEG 质量 quality；超限返回 null。
export function compressImage(file, maxDim = 1600, quality = 0.8, maxBytes = 500 * 1024) {
  return new Promise((resolve) => {
    const url = URL.createObjectURL(file)
    const img = new Image()
    img.onload = () => {
      try {
        const scale = Math.min(1, maxDim / Math.max(img.width, img.height))
        const w = Math.max(1, Math.round(img.width * scale))
        const h = Math.max(1, Math.round(img.height * scale))
        const cv = document.createElement('canvas')
        cv.width = w
        cv.height = h
        cv.getContext('2d').drawImage(img, 0, 0, w, h)
        let out = cv.toDataURL('image/jpeg', quality)
        // 仍超限则降质重试一次
        if (out.length > maxBytes * 1.37) out = cv.toDataURL('image/jpeg', 0.55)
        resolve(out.length > maxBytes * 1.37 ? null : out)
      } catch {
        resolve(null)
      } finally {
        URL.revokeObjectURL(url)
      }
    }
    img.onerror = () => {
      URL.revokeObjectURL(url)
      resolve(null)
    }
    img.src = url
  })
}

// 内置图标候选（设备图标选择器用）
export const ICON_CHOICES = [
  'lightbulb', 'light', 'ceiling_light', 'table_lamp', 'wall_lamp', 'light_group',
  'thermostat', 'ac_unit', 'mode_fan', 'air', 'humidity_percentage',
  'curtains', 'blinds', 'door_front', 'door_open', 'window',
  'power', 'power_outlet', 'switch', 'toggle_on', 'cable',
  'tv', 'speaker', 'speaker_group', 'videocam', 'camera',
  'lock', 'lock_open', 'shield', 'sensor_occupied', 'sensors',
  'robot', 'vacuum', 'yard', 'water_drop', 'faucet',
  'microwave', 'oven_gen', 'dishwasher_gen', 'refrigerator', 'kettle',
  'mode_cool', 'mode_heat', 'mode_fan', 'mode_night', 'wb_sunny',
]

// 门窗样式目录（墙上洞口使用；尺寸为画布单位，与 device.size≈44 同尺度）
// 每种样式带默认宽高，放置时按当前选中的样式落洞口；已有门窗可在属性面板里切换样式。
export const OPENING_STYLES = {
  door: [
    { style: 'single', name: '单开门', icon: 'door_front', width: 90, height: 200, texture: 'wood' },
    { style: 'double', name: '双开门', icon: 'door_sliding', width: 160, height: 210, texture: 'wood' },
    { style: 'sliding', name: '推拉门', icon: 'door_sliding', width: 180, height: 220, texture: 'glass' },
    { style: 'hanging', name: '吊轨门', icon: 'door_sliding', width: 120, height: 220, texture: 'wood' },
    { style: 'security', name: '防盗门', icon: 'door_front', width: 100, height: 210, texture: 'metal' },
  ],
  window: [
    { style: 'casement', name: '平开窗', icon: 'window', width: 120, height: 130, texture: 'aluminum' },
    { style: 'floor', name: '落地窗', icon: 'window', width: 200, height: 260, texture: 'aluminum' },
    { style: 'bay', name: '飘窗', icon: 'window', width: 180, height: 150, texture: 'aluminum' },
    { style: 'sliding', name: '推拉窗', icon: 'window', width: 150, height: 140, texture: 'aluminum' },
    { style: 'fixed', name: '固定窗', icon: 'window', width: 160, height: 160, texture: 'aluminum' },
  ],
}
// 按 kind + style 取规格；找不到时回退到该类型第一种样式
export function openingSpec(kind, style) {
  const list = OPENING_STYLES[kind] || OPENING_STYLES.door
  return list.find((s) => s.style === style) || list[0]
}

// 布置型灯光：固定灯具、聚光、线性灯带与大范围环境光。
export const LIGHT_TYPE_PRESETS = [
  { key: 'ceiling', name: '吊灯 / 吸顶灯' },
  { key: 'spot', name: '射灯' },
  { key: 'strip', name: '灯带' },
  { key: 'area', name: '大范围光源' },
]

// 家具分类与目录（普通家具，非智能设备；拖放/缩放/旋转）
export const FURNITURE_CATEGORIES = [
  { key: 'living', name: '客厅', icon: 'weekend' },
  { key: 'bedroom', name: '卧室', icon: 'bed' },
  { key: 'dining', name: '餐厅', icon: 'table_restaurant' },
  { key: 'kitchen', name: '厨房', icon: 'kitchen' },
  { key: 'appliance', name: '家电', icon: 'bolt' },
  { key: 'bath', name: '卫浴', icon: 'bathtub' },
  { key: 'office', name: '书房', icon: 'desk' },
  { key: 'decor', name: '灯饰与装饰', icon: 'light' },
]

// 家具目录优先使用随应用打包的开源 glTF 模型；未覆盖的类型继续使用手作几何。
// 自定义 glTF/OBJ/MTL 与贴图放置于 app/public/models/furniture/custom/，路径相对 public 根。
// 例：model: { gltf: 'models/furniture/custom/sofa.gltf' } 或 { obj: 'models/furniture/custom/sofa.obj' }
//
// 随包保留的旧版 OBJ 资源版权署名（资源来自 Sweet Home 3D 免费 3D 模型库；须保留作者署名）：
//   - 绝大多数模型采用 Free Art License 或 CC-BY 3.0 双许可证（二选一），
//     作者署名嵌入各模型 .obj/.mtl 头部的注释中（如 sofa1、bookcase © 2010 Peter Smolik）。
//   - tableBasse（tableBasse.obj）© Etienne Gerard，Licence Art Libre（FAL 1.3）。
//   - counter、desk、litParents、armoire 原模型头部缺失许可注释，已替换为同库其他模型：
//     kitchenIsland（Pencilart）、scrivania160W（LucaPresidente）、lettoCiliegio（LucaPresidente）、
//     armoireLotus（Gael Bettinelli），许可条件同上（FAL + CC-BY 3.0 双选）。
// 来源：https://www.sweethome3d.com/free-3d-models/
export const FURNITURE_CATALOG = [
  { id: 'sofa', category: 'living', name: '沙发', icon: 'weekend', w: 180, d: 90, h: 80, color: '#ffffff', model: { gltf: 'models/opensource/polyhaven/sofa_02/1k/sofa_02_1k.gltf' } },
  { id: 'sofa_loveseat', category: 'living', name: '双人沙发', icon: 'weekend', w: 150, d: 88, h: 82, color: '#ffffff', model: { gltf: 'models/opensource/polyhaven/Sofa_01/1k/Sofa_01_1k.gltf' } },
  { id: 'sectional_sofa', category: 'living', name: 'L形转角沙发', icon: 'weekend', w: 230, d: 155, h: 86, color: '#ffffff', model: { obj: '' } },
  { id: 'armchair', category: 'living', name: '单人休闲椅', icon: 'chair', w: 88, d: 86, h: 82, color: '#ffffff', model: { gltf: 'models/opensource/polyhaven/modern_arm_chair_01/1k/modern_arm_chair_01_1k.gltf' } },
  { id: 'ottoman', category: 'living', name: '脚踏凳', icon: 'weekend', w: 70, d: 55, h: 42, color: '#ffffff', model: { gltf: 'models/opensource/polyhaven/Ottoman_01/1k/Ottoman_01_1k.gltf' } },
  { id: 'coffee_table', category: 'living', name: '茶几', icon: 'table_bar', w: 100, d: 60, h: 45, color: '#b0895c', model: { gltf: 'models/opensource/polyhaven/modern_coffee_table_01/1k/modern_coffee_table_01_1k.gltf' } },
  { id: 'round_coffee_table', category: 'living', name: '圆形茶几', icon: 'table_bar', w: 78, d: 78, h: 42, color: '#b0895c', model: { gltf: 'models/opensource/polyhaven/coffee_table_round_01/1k/coffee_table_round_01_1k.gltf' } },
  { id: 'side_table', category: 'living', name: '边几', icon: 'table', w: 48, d: 48, h: 55, color: '#b0895c', model: { gltf: 'models/opensource/polyhaven/side_table_01/1k/side_table_01_1k.gltf' } },
  { id: 'console_table', category: 'living', name: '玄关桌', icon: 'table', w: 120, d: 35, h: 78, color: '#b0895c', model: { gltf: 'models/opensource/polyhaven/ClassicConsole_01/1k/ClassicConsole_01_1k.gltf' } },
  { id: 'tv_stand', category: 'living', name: '电视柜', icon: 'tv', w: 160, d: 40, h: 50, color: '#ffffff', model: { gltf: 'models/opensource/polyhaven/modern_wooden_cabinet/1k/modern_wooden_cabinet_1k.gltf' } },
  { id: 'television', category: 'living', name: '电视', icon: 'tv', w: 125, d: 12, h: 76, color: '#252a2d', model: { obj: '' } },
  { id: 'wall_tv', category: 'living', name: '壁挂电视', icon: 'tv', w: 122, d: 6, h: 69, color: '#252a2d', model: { obj: '' } },
  { id: 'shoe_cabinet', category: 'living', name: '鞋柜', icon: 'shelves', w: 100, d: 35, h: 110, color: '#ffffff', model: { obj: '' } },
  { id: 'recliner', category: 'living', name: '躺椅', icon: 'chair', w: 80, d: 95, h: 95, color: '#ffffff', model: { obj: '' } },
  { id: 'display_cabinet', category: 'living', name: '展示柜', icon: 'shelves', w: 90, d: 40, h: 190, color: '#ffffff', model: { obj: '' } },
  { id: 'bean_bag', category: 'living', name: '懒人沙发', icon: 'chair', w: 80, d: 80, h: 75, color: '#c9b7a1', model: { obj: '' } },
  { id: 'corner_shelf', category: 'living', name: '转角置物架', icon: 'shelves', w: 90, d: 90, h: 180, color: '#a08060', model: { obj: '' } },
  { id: 'air_conditioner', category: 'appliance', name: '壁挂空调', icon: 'ac_unit', w: 90, d: 26, h: 30, color: '#ffffff', elev: 185, model: { obj: '' } },
  { id: 'electric_fan', category: 'appliance', name: '落地电风扇', icon: 'air', w: 42, d: 42, h: 110, color: '#d8d9d7', model: { obj: '' } },
  { id: 'air_purifier', category: 'appliance', name: '空气净化器', icon: 'air_purifier', w: 30, d: 30, h: 85, color: '#ffffff', model: { obj: '' } },
  { id: 'humidifier', category: 'appliance', name: '加湿器', icon: 'water_drop', w: 28, d: 28, h: 32, color: '#cfe0e4', model: { obj: '' } },
  { id: 'bed', category: 'bedroom', name: '双人床', icon: 'bed', w: 180, d: 200, h: 60, color: '#e8e2d8', model: { gltf: 'models/opensource/polyhaven/GothicBed_01/1k/GothicBed_01_1k.gltf' } },
  { id: 'single_bed', category: 'bedroom', name: '单人床', icon: 'bed', w: 105, d: 200, h: 56, color: '#e8e2d8', model: { obj: '' } },
  { id: 'wardrobe', category: 'bedroom', name: '衣柜', icon: 'door_sliding', w: 180, d: 56, h: 220, color: '#a08060', model: { obj: 'models/furniture/wardrobe/armoireLotus.obj', mtl: 'models/furniture/wardrobe/armoireLotus.mtl' } },
  { id: 'nightstand', category: 'bedroom', name: '床头柜', icon: 'table', w: 45, d: 40, h: 50, color: '#ffffff', model: { gltf: 'models/opensource/polyhaven/ClassicNightstand_01/1k/ClassicNightstand_01_1k.gltf' } },
  { id: 'dresser', category: 'bedroom', name: '五斗柜', icon: 'dresser', w: 100, d: 48, h: 105, color: '#a08060', model: { gltf: 'models/opensource/polyhaven/drawer_cabinet/1k/drawer_cabinet_1k.gltf' } },
  { id: 'crib', category: 'bedroom', name: '婴儿床', icon: 'crib', w: 130, d: 72, h: 100, color: '#e8e2d8', model: { obj: '' } },
  { id: 'vanity', category: 'bedroom', name: '梳妆台', icon: 'dresser', w: 110, d: 45, h: 78, color: '#a08060', model: { obj: '' } },
  { id: 'daybed', category: 'bedroom', name: '榻榻米床', icon: 'bed', w: 200, d: 120, h: 45, color: '#e8e2d8', model: { obj: '' } },
  { id: 'bench_end', category: 'bedroom', name: '床尾凳', icon: 'weekend', w: 120, d: 40, h: 45, color: '#c9a06a', model: { obj: '' } },
  { id: 'bunk_bed', category: 'bedroom', name: '上下铺', icon: 'bed', w: 100, d: 200, h: 170, color: '#e8e2d8', model: { obj: '' } },
  { id: 'makeup_stool', category: 'bedroom', name: '梳妆凳', icon: 'chair_alt', w: 45, d: 45, h: 48, color: '#c9a06a', model: { obj: '' } },
  { id: 'dining_table', category: 'dining', name: '餐桌', icon: 'table_restaurant', w: 140, d: 80, h: 75, color: '#b0895c', model: { obj: 'models/furniture/dining_table/table2.obj' } },
  { id: 'chair', category: 'dining', name: '餐椅', icon: 'chair', w: 45, d: 50, h: 90, color: '#c9a06a', model: { gltf: 'models/opensource/polyhaven/dining_chair_02/1k/dining_chair_02_1k.gltf' } },
  { id: 'upholstered_chair', category: 'dining', name: '软包餐椅', icon: 'chair', w: 50, d: 55, h: 88, color: '#c9a06a', model: { gltf: 'models/opensource/polyhaven/mid_century_lounge_chair/1k/mid_century_lounge_chair_1k.gltf' } },
  { id: 'bar_stool', category: 'dining', name: '吧台椅', icon: 'chair_alt', w: 42, d: 42, h: 105, color: '#b0895c', model: { gltf: 'models/opensource/polyhaven/bar_chair_round_01/1k/bar_chair_round_01_1k.gltf' } },
  { id: 'bench', category: 'dining', name: '长凳', icon: 'weekend', w: 120, d: 38, h: 46, color: '#b0895c', model: { gltf: 'models/opensource/polyhaven/painted_wooden_bench/1k/painted_wooden_bench_1k.gltf' } },
  { id: 'sideboard', category: 'dining', name: '餐边柜', icon: 'countertops', w: 140, d: 45, h: 85, color: '#a08060', model: { obj: '' } },
  { id: 'round_dining_table', category: 'dining', name: '圆餐桌', icon: 'table_restaurant', w: 120, d: 120, h: 75, color: '#b0895c', model: { obj: '' } },
  { id: 'wine_rack', category: 'dining', name: '酒架', icon: 'wine_bar', w: 80, d: 35, h: 120, color: '#604831', model: { obj: '' } },
  { id: 'round_stool', category: 'dining', name: '圆凳', icon: 'chair_alt', w: 40, d: 40, h: 45, color: '#b0895c', model: { obj: '' } },
  { id: 'counter', category: 'kitchen', name: '橱柜', icon: 'countertops', w: 120, d: 60, h: 85, color: '#ffffff', model: { obj: 'models/furniture/counter/kitchenIsland.obj', mtl: 'models/furniture/counter/kitchenIsland.mtl' } },
  { id: 'kitchen_island', category: 'kitchen', name: '中岛台', icon: 'countertops', w: 160, d: 90, h: 90, color: '#ffffff', model: { obj: '' } },
  { id: 'upper_cabinet', category: 'kitchen', name: '吊柜', icon: 'kitchen', w: 120, d: 38, h: 75, color: '#ffffff', model: { obj: '' } },
  { id: 'fridge', category: 'appliance', name: '冰箱', icon: 'kitchen', w: 70, d: 70, h: 180, color: '#ffffff', model: { obj: 'models/furniture/fridge/frigo.obj', mtl: 'models/furniture/fridge/frigo.mtl' } },
  { id: 'oven', category: 'appliance', name: '嵌入式烤箱', icon: 'oven_gen', w: 60, d: 58, h: 60, color: '#252a2d', model: { obj: '' } },
  { id: 'microwave', category: 'appliance', name: '微波炉', icon: 'microwave', w: 52, d: 42, h: 32, color: '#d8d9d7', model: { obj: '' } },
  { id: 'cooktop', category: 'appliance', name: '燃气灶', icon: 'countertops', w: 72, d: 52, h: 12, color: '#252a2d', model: { obj: '' } },
  { id: 'kitchen_sink', category: 'kitchen', name: '厨房水槽', icon: 'water', w: 80, d: 55, h: 20, color: '#d8d9d7', model: { obj: '' } },
  { id: 'dishwasher', category: 'appliance', name: '洗碗机', icon: 'kitchen', w: 60, d: 60, h: 85, color: '#d8d9d7', model: { obj: '' } },
  { id: 'range_hood', category: 'appliance', name: '抽油烟机', icon: 'air', w: 90, d: 48, h: 55, color: '#d8d9d7', model: { obj: '' } },
  { id: 'bar_counter', category: 'kitchen', name: '吧台', icon: 'countertops', w: 140, d: 50, h: 105, color: '#a08060', model: { obj: '' } },
  { id: 'spice_rack', category: 'kitchen', name: '调料架', icon: 'kitchen', w: 50, d: 20, h: 60, color: '#a08060', elev: 110, model: { obj: '' } },
  { id: 'water_purifier', category: 'appliance', name: '净水器', icon: 'water_purifier', w: 35, d: 50, h: 95, color: '#ffffff', model: { obj: '' } },
  { id: 'electric_kettle', category: 'appliance', name: '电热水壶', icon: 'kettle', w: 20, d: 22, h: 25, color: '#89847c', model: { obj: '' } },
  { id: 'rice_cooker', category: 'appliance', name: '电饭煲', icon: 'kitchen_set', w: 28, d: 28, h: 28, color: '#d8d9d7', model: { obj: '' } },
  { id: 'coffee_machine', category: 'appliance', name: '意式咖啡机', icon: 'coffee', w: 35, d: 40, h: 45, color: '#252a2d', model: { obj: '' } },
  { id: 'desk', category: 'office', name: '书桌', icon: 'desk', w: 120, d: 60, h: 75, color: '#ffffff', model: { gltf: 'models/opensource/polyhaven/metal_office_desk/1k/metal_office_desk_1k.gltf' } },
  { id: 'l_desk', category: 'office', name: 'L形书桌', icon: 'desk', w: 160, d: 140, h: 75, color: '#ffffff', model: { obj: '' } },
  { id: 'standing_desk', category: 'office', name: '升降桌', icon: 'desk', w: 140, d: 70, h: 75, color: '#d8d9d7', model: { obj: '' } },
  { id: 'printer_cabinet', category: 'office', name: '打印柜', icon: 'print', w: 60, d: 50, h: 70, color: '#a08060', model: { obj: '' } },
  { id: 'bookshelf', category: 'office', name: '书架', icon: 'shelves', w: 90, d: 30, h: 200, color: '#ffffff', model: { gltf: 'models/opensource/polyhaven/steel_frame_shelves_01/1k/steel_frame_shelves_01_1k.gltf' } },
  { id: 'office_chair', category: 'office', name: '办公椅', icon: 'chair', w: 62, d: 62, h: 112, color: '#30343a', model: { obj: '' } },
  { id: 'file_cabinet', category: 'office', name: '文件柜', icon: 'inventory_2', w: 76, d: 48, h: 115, color: '#89847c', model: { obj: '' } },
  { id: 'monitor', category: 'office', name: '电脑显示器', icon: 'desktop_windows', w: 62, d: 18, h: 48, color: '#252a2d', model: { obj: '' } },
  { id: 'desktop_pc', category: 'office', name: '台式电脑主机', icon: 'desktop_windows', w: 22, d: 48, h: 45, color: '#252a2d', model: { obj: '' } },
  { id: 'pc_speaker', category: 'office', name: 'PC 音箱', icon: 'speaker', w: 12, d: 16, h: 22, color: '#252a2d', model: { obj: '' } },
  { id: 'robot_vacuum', category: 'appliance', name: '小米扫地机器人', icon: 'room_service', w: 35, d: 35, h: 10, color: '#f5f5f5', model: { obj: '' } },
  { id: 'robot_base', category: 'appliance', name: '扫地机器人基站', icon: 'ev_station', w: 35, d: 40, h: 40, color: '#f5f5f5', model: { obj: '' } },
  { id: 'fridge_double', category: 'appliance', name: '双开门冰箱', icon: 'kitchen', w: 90, d: 70, h: 180, color: '#ffffff', model: { obj: '' } },
  { id: 'plant', category: 'decor', name: '落地绿植', icon: 'potted_plant', w: 48, d: 48, h: 120, color: '#73866a', model: { obj: '' } },
  { id: 'floor_lamp', category: 'decor', name: '落地灯', icon: 'floor_lamp', w: 38, d: 38, h: 165, color: '#d6bd8a', model: { obj: '' } },
  { id: 'table_lamp', category: 'decor', name: '台灯', icon: 'light', w: 30, d: 30, h: 48, color: '#d6bd8a', model: { gltf: 'models/opensource/polyhaven/desk_lamp_arm_01/1k/desk_lamp_arm_01_1k.gltf' } },
  { id: 'rug', category: 'decor', name: '地毯', icon: 'texture', w: 180, d: 130, h: 3, color: '#aa8b70', model: { obj: '' } },
  { id: 'wall_art', category: 'decor', name: '装饰画', icon: 'image', w: 100, d: 6, h: 70, color: '#c9a06a', model: { obj: '' } },
  { id: 'plant_small', category: 'decor', name: '桌面绿植', icon: 'potted_plant', w: 26, d: 26, h: 45, color: '#73866a', model: { obj: '' } },
  { id: 'folding_screen', category: 'decor', name: '屏风', icon: 'view_sidebar', w: 160, d: 20, h: 180, color: '#a08060', model: { obj: '' } },
  { id: 'floor_vase', category: 'decor', name: '落地花瓶', icon: 'local_florist', w: 30, d: 30, h: 90, color: '#d8d9d7', model: { obj: '' } },
  { id: 'pendant_lamp', category: 'decor', name: '吊灯', icon: 'light', w: 40, d: 40, h: 45, color: '#d6bd8a', elev: 200, model: { obj: '' } },
  { id: 'wall_clock', category: 'decor', name: '挂钟', icon: 'schedule', w: 60, d: 6, h: 60, color: '#a08060', elev: 170, model: { obj: '' } },
  { id: 'aquarium', category: 'decor', name: '鱼缸', icon: 'water', w: 100, d: 45, h: 60, color: '#cfe0e4', model: { obj: '' } },
  { id: 'bathtub', category: 'bath', name: '浴缸', icon: 'bathtub', w: 80, d: 170, h: 60, color: '#ffffff', model: { obj: 'models/furniture/bathtub/bathtub_jet_system.obj', mtl: 'models/furniture/bathtub/bathtub_jet_system.mtl' } },
  { id: 'toilet', category: 'bath', name: '马桶', icon: 'wc', w: 40, d: 70, h: 70, color: '#ffffff', model: { obj: 'models/furniture/toilet/toilet_hang_round.obj', mtl: 'models/furniture/toilet/toilet_hang_round.mtl' } },
  { id: 'washer', category: 'appliance', name: '洗衣机', icon: 'local_laundry_service', w: 60, d: 60, h: 85, color: '#ffffff', model: { obj: 'models/furniture/washer/washer_dryer.obj', mtl: 'models/furniture/washer/washer_dryer.mtl' } },
  { id: 'clothes_dryer', category: 'appliance', name: '烘干机', icon: 'dry', w: 60, d: 60, h: 85, color: '#d8d9d7', model: { obj: '' } },
  { id: 'water_heater', category: 'appliance', name: '电热水器', icon: 'heating', w: 45, d: 50, h: 75, color: '#e8e2d8', elev: 185, model: { obj: '' } },
  { id: 'bathroom_vanity', category: 'bath', name: '浴室柜', icon: 'countertops', w: 90, d: 52, h: 82, color: '#ffffff', model: { obj: '' } },
  { id: 'shower', category: 'bath', name: '淋浴房', icon: 'shower', w: 90, d: 90, h: 210, color: '#d8d9d7', model: { obj: '' } },
  { id: 'mirror', category: 'bath', name: '立镜', icon: 'mirror', w: 70, d: 8, h: 110, color: '#d8d9d7', model: { obj: '' } },
  { id: 'towel_rack', category: 'bath', name: '毛巾架', icon: 'dry_cleaning', w: 60, d: 12, h: 35, color: '#89847c', model: { obj: '' } },
  { id: 'laundry_basket', category: 'bath', name: '洗衣篮', icon: 'local_laundry_service', w: 50, d: 40, h: 55, color: '#cbbfa8', model: { obj: '' } },
  { id: 'towel_ladder', category: 'bath', name: '毛巾梯', icon: 'dry_cleaning', w: 55, d: 12, h: 160, color: '#a08060', model: { obj: '' } },
  { id: 'sofa_chesterfield', category: 'living', name: '轻奢拉扣沙发', icon: 'weekend', w: 210, d: 95, h: 82, color: '#725346', model: { obj: '' } },
  { id: 'chaise_lounge', category: 'living', name: '贵妃椅', icon: 'chair', w: 78, d: 155, h: 82, color: '#9a8776', model: { obj: '' } },
  { id: 'bed_storage', category: 'bedroom', name: '高箱储物床', icon: 'bed', w: 180, d: 200, h: 62, color: '#d8cfc2', model: { obj: '' } },
  { id: 'wardrobe_sliding', category: 'bedroom', name: '推拉门衣柜', icon: 'door_sliding', w: 200, d: 60, h: 220, color: '#b6aa99', model: { obj: '' } },
  { id: 'dining_table_marble', category: 'dining', name: '大理石餐桌', icon: 'table_restaurant', w: 160, d: 90, h: 75, color: '#d8d5cf', model: { obj: '' } },
  { id: 'dining_table_extendable', category: 'dining', name: '伸缩餐桌', icon: 'table_restaurant', w: 180, d: 90, h: 75, color: '#b0895c', model: { obj: '' } },
  { id: 'kitchen_cart', category: 'kitchen', name: '厨房推车', icon: 'countertops', w: 90, d: 50, h: 90, color: '#a08060', model: { obj: '' } },
  { id: 'desk_double', category: 'office', name: '双人书桌', icon: 'desk', w: 180, d: 70, h: 75, color: '#b0895c', model: { obj: '' } },
  { id: 'bookshelf_ladder', category: 'office', name: '梯形书架', icon: 'shelves', w: 70, d: 40, h: 180, color: '#8b6f52', model: { obj: '' } },
  { id: 'bathtub_freestanding', category: 'bath', name: '独立浴缸', icon: 'bathtub', w: 85, d: 175, h: 65, color: '#ffffff', model: { obj: '' } },
  { id: 'mirror_cabinet', category: 'bath', name: '浴室镜柜', icon: 'mirror', w: 80, d: 18, h: 70, color: '#d8d9d7', elev: 120, model: { obj: '' } },
  { id: 'floor_lamp_arc', category: 'decor', name: '弧形落地灯', icon: 'floor_lamp', w: 110, d: 45, h: 180, color: '#b89b5e', model: { obj: '' } },
  { id: 'pendant_lamp_globe', category: 'decor', name: '球形吊灯', icon: 'light', w: 42, d: 42, h: 70, color: '#e4d7b5', elev: 200, model: { obj: '' } },
  { id: 'plant_cactus', category: 'decor', name: '仙人掌', icon: 'potted_plant', w: 45, d: 45, h: 110, color: '#66856a', model: { obj: '' } },
]

// 按目录 id 反查模型路径（旧文档家具未存 model 时回填）
export function catalogModel(catalogId) {
  const item = FURNITURE_CATALOG.find((c) => c.id === catalogId)
  return (item && item.model) || null
}

// 按目录 id 反查默认材质主色（旧文档家具未存 color 时回填）
export function catalogColor(catalogId) {
  const item = FURNITURE_CATALOG.find((c) => c.id === catalogId)
  return (item && item.color) || null
}

// 家具 3D 贴图/纹理预设（程序化生成，无需外部图片）
export const TEXTURE_PRESETS = [
  { key: 'original', name: '默认设计材质' },
  { key: 'wood', name: '木纹' },
  { key: 'fabric', name: '布纹' },
  { key: 'metal', name: '金属拉丝' },
  { key: 'stainless', name: '拉丝不锈钢' },
  { key: 'copper', name: '铜' },
  { key: 'gold', name: '金色' },
  { key: 'blackmetal', name: '哑光黑金属' },
  { key: 'carpaint', name: '汽车漆面' },
  { key: 'marble', name: '大理石' },
  { key: 'leather', name: '皮革' },
  { key: 'rattan', name: '藤编' },
  { key: 'tile', name: '细纹瓷面' },
  { key: 'concrete', name: '水泥肌理' },
  { key: 'glass', name: '玻璃' },
  { key: 'ceramic', name: '釉面陶瓷' },
  { key: 'velvet', name: '丝绒' },
  { key: 'linen', name: '亚麻' },
  { key: 'stone', name: '天然石材' },
  { key: 'bamboo', name: '竹材' },
  { key: 'walnut', name: '深胡桃木' },
  { key: 'oak', name: '白橡木' },
  { key: 'terrazzo', name: '水磨石' },
  { key: 'brick', name: '砖纹' },
  { key: 'brass', name: '黄铜' },
  { key: 'chrome', name: '镀铬' },
  { key: 'wool', name: '羊毛' },
  { key: 'suede', name: '翻毛皮' },
  { key: 'cork', name: '软木' },
  { key: 'acrylic', name: '亚克力' },
]

// 家具部位中文名（手作模型按部件分工，3D 预览会回传可用部位）
export const PART_LABELS = {
  primary: '主体', front: '柜门/面板', top: '台面', back: '靠背', wood: '木作',
  upholstery: '软包', cushion: '坐垫', linen: '布艺', mattress: '床垫', accent: '点缀件',
  ceramic: '陶瓷件', leaf: '叶面', shade: '灯罩', rug: '毯面', emitter: '灯罩发光面',
  trim: '封边线条', metal: '金属五金', glass: '玻璃件', dark: '深色件', screen: '屏幕',
  rubber: '橡胶件', water: '水面', soil: '盆土', bookMark: '书脊',
}

export const ANIMATION_PRESETS = [
  { key: 'none', name: '静止' },
  { key: 'turntable', name: '缓慢旋转' },
  { key: 'float', name: '轻微浮动' },
  { key: 'sway', name: '轻轻摆动' },
]

const CATALOG_TEXTURE_DEFAULTS = {
  sofa: 'fabric', coffee_table: 'wood', tv_stand: 'wood', bed: 'fabric',
  wardrobe: 'wood', nightstand: 'wood', dining_table: 'wood', chair: 'wood',
  counter: 'marble', fridge: 'metal', desk: 'wood', bookshelf: 'wood',
  bathtub: 'tile', toilet: 'tile', washer: 'metal',
  sofa_loveseat: 'fabric', sectional_sofa: 'fabric', armchair: 'fabric', ottoman: 'leather',
  round_coffee_table: 'wood', side_table: 'wood', console_table: 'wood', television: 'metal', wall_tv: 'metal',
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
  wine_rack: 'wood', round_stool: 'wood', bar_counter: 'wood', spice_rack: 'wood',
  laundry_basket: 'linen', towel_ladder: 'wood', standing_desk: 'metal',
  printer_cabinet: 'wood', floor_vase: 'ceramic', pendant_lamp: 'metal',
  wall_clock: 'wood', aquarium: 'wood',
  air_conditioner: 'acrylic', electric_fan: 'metal', air_purifier: 'acrylic',
  humidifier: 'acrylic', clothes_dryer: 'metal', water_heater: 'metal',
  water_purifier: 'metal', electric_kettle: 'metal', rice_cooker: 'ceramic',
  coffee_machine: 'metal',
}
function defaultFurnitureTexture(catalogId, model = null) {
  if (model?.gltf) return 'original'
  return CATALOG_TEXTURE_DEFAULTS[catalogId] || 'wood'
}

// 房间地板纹理预设（3D 渲染用，与家具纹理共享 key 空间）
export const FLOOR_TEXTURE_PRESETS = [
  { key: 'solid', name: '纯色' },
  { key: 'wood', name: '木地板' },
  { key: 'herringbone', name: '人字拼木' },
  { key: 'marble', name: '大理石' },
  { key: 'tile', name: '瓷砖' },
  { key: 'tile800white', name: '800 爵士白' },
  { key: 'tile800gray', name: '800 浅灰抛光' },
  { key: 'tile800dark', name: '800 深灰仿古' },
  { key: 'tile800beige', name: '800 米黄抛釉' },
  { key: 'tile800coffee', name: '800 咖啡棕' },
  { key: 'cementtile', name: '花砖' },
  { key: 'terrazzo', name: '水磨石' },
  { key: 'carpet', name: '地毯' },
  { key: 'concrete', name: '水泥' },
]

// 墙面材质预设（3D 渲染用）
export const WALL_TEXTURE_PRESETS = [
  { key: 'paint', name: '乳胶漆' },
  { key: 'wallpaper', name: '壁纸' },
  { key: 'brick', name: '文化砖' },
  { key: 'stone', name: '文化石' },
  { key: 'woodpanel', name: '木饰面' },
  { key: 'wainscot', name: '护墙板' },
  { key: 'diatom', name: '硅藻泥' },
  { key: 'concrete', name: '清水混凝土' },
]

// 由家具目录项生成一个放置实例
export function furnitureFromCatalog(item, x, y) {
  return {
    id: uid('fr'),
    catalogId: item.id, category: item.category, name: item.name,
    x, y, w: item.w, d: item.d, h: item.h, rotation: 0,
    icon: item.icon, color: item.color || '#8A8986',
    metalness: 0.05, roughness: 0.7, texture: defaultFurnitureTexture(item.id, item.model), animation: 'none',
    elev: Number(item.elev) || 0, parts: {},
    model: item.model || null,
  }
}

// ---- 户型图导入 / 导出（整图与选区两套） ----
// 导出整图：画布设置 + 全部楼层（含家具/墙/房间/灯光等完整字段）。
export function exportFloorplanDoc(doc) {
  return {
    kind: 'stickykee.floorplan',
    version: 1,
    exportedAt: Date.now(),
    canvas: doc.canvas,
    floors: doc.floors,
  }
}

// 导出选区（小模型片段）：只导出当前楼层被选中的对象；
// 相对坐标锚定到选区包围盒中心，导入时按锚点落位，避免位置跳变。
// keys: ['furniture:<id>' | 'wall:<id>' | 'light:<id>' | 'room:<id>' | 'device:<id>']
export function exportFloorplanSelection(floor, keys) {
  const keySet = new Set(keys || [])
  const pick = (list, prefix) => (list || []).filter((o) => keySet.has(`${prefix}:${o.id}`))
  const furniture = pick(floor.furniture, 'furniture').map((o) => ({ ...o }))
  const walls = pick(floor.walls, 'wall').map((o) => ({ ...o }))
  const lights = pick(floor.lights, 'light').map((o) => ({ ...o }))
  const devices = pick(floor.devices, 'device').map((o) => ({ ...o }))
  const rooms = pick(floor.rooms, 'room').map((o) => ({ ...o }))
  // 门窗挂在墙体上：随被选中的墙一起复制，粘回去时重映射 wallId
  const wallIds = new Set(walls.map((w) => w.id))
  const openings = (floor.openings || []).filter((o) => wallIds.has(o.wallId)).map((o) => ({ ...o }))

  // 计算包围盒中心作为锚点（画布坐标），用于导入时的相对偏移
  let minX = Infinity, minY = Infinity, maxX = -Infinity, maxY = -Infinity
  for (const f of furniture) { minX = Math.min(minX, f.x); maxX = Math.max(maxX, f.x); minY = Math.min(minY, f.y); maxY = Math.max(maxY, f.y) }
  for (const l of lights) { minX = Math.min(minX, l.x); maxX = Math.max(maxX, l.x); minY = Math.min(minY, l.y); maxY = Math.max(maxY, l.y) }
  for (const d of devices) { minX = Math.min(minX, d.x); maxX = Math.max(maxX, d.x); minY = Math.min(minY, d.y); maxY = Math.max(maxY, d.y) }
  for (const w of walls) for (const p of (w.pts || [])) { minX = Math.min(minX, p[0]); maxX = Math.max(maxX, p[0]); minY = Math.min(minY, p[1]); maxY = Math.max(maxY, p[1]) }
  for (const r of rooms) for (const p of (r.poly || [])) { minX = Math.min(minX, p[0]); maxX = Math.max(maxX, p[0]); minY = Math.min(minY, p[1]); maxY = Math.max(maxY, p[1]) }
  const anchor = Number.isFinite(minX) ? { x: (minX + maxX) / 2, y: (minY + maxY) / 2 } : { x: 0, y: 0 }

  return {
    kind: 'stickykee.floorplan-selection',
    version: 1,
    exportedAt: Date.now(),
    anchor,
    floor: {
      name: floor.name || '',
      furniture, walls, lights, devices, rooms, openings,
    },
  }
}

// 校验并解析导入的 JSON 文本；不合法返回 null。
export function parseFloorplanImport(text) {
  try {
    const data = JSON.parse(text)
    if (!data || typeof data !== 'object') return null
    if (data.kind === 'stickykee.floorplan' && Array.isArray(data.floors)) return data
    if (data.kind === 'stickykee.floorplan-selection' && data.floor && Array.isArray(data.floor.furniture)) return data
    // 兼容：直接是旧的整图结构（有 floors 数组）
    if (Array.isArray(data.floors) && data.canvas) return data
    return null
  } catch {
    return null
  }
}

// 将导入的选区对象按锚点偏移后落到目标楼层；为每个对象分配新 id，
// 并把墙体关联的门窗洞口一并复制（保持墙面结构完整）。
// target: 目标 floor 对象；pos: 落点画布坐标。
export function importFloorplanSelection(floor, selection, pos) {
  const deltaX = (pos?.x || 0) - (selection.anchor?.x || 0)
  const deltaY = (pos?.y || 0) - (selection.anchor?.y || 0)
  const placed = { furniture: [], walls: [], lights: [], devices: [], rooms: [] }

  for (const fu of selection.floor.furniture || []) {
    const c = JSON.parse(JSON.stringify(fu))
    c.id = uid('fr'); c.x = (fu.x || 0) + deltaX; c.y = (fu.y || 0) + deltaY
    floor.furniture.push(c); placed.furniture.push(c)
  }
  const wallIdMap = new Map()
  for (const w of selection.floor.walls || []) {
    const c = JSON.parse(JSON.stringify(w))
    c.id = uid('w')
    wallIdMap.set(w.id, c.id)
    c.pts = (w.pts || []).map((p) => [p[0] + deltaX, p[1] + deltaY])
    floor.walls.push(c); placed.walls.push(c)
  }
  // 连带洞口：按 wallId 重映射到新墙体
  for (const o of (selection.floor.openings || [])) {
    const newWallId = wallIdMap.get(o.wallId)
    if (!newWallId) continue
    const c = JSON.parse(JSON.stringify(o))
    c.id = uid('o'); c.wallId = newWallId
    floor.openings.push(c)
  }
  for (const l of selection.floor.lights || []) {
    const c = JSON.parse(JSON.stringify(l))
    c.id = uid('light'); c.x = (l.x || 0) + deltaX; c.y = (l.y || 0) + deltaY
    floor.lights.push(c); placed.lights.push(c)
  }
  for (const d of selection.floor.devices || []) {
    const c = JSON.parse(JSON.stringify(d))
    c.id = uid('d'); c.x = (d.x || 0) + deltaX; c.y = (d.y || 0) + deltaY
    floor.devices.push(c); placed.devices.push(c)
  }
  for (const r of selection.floor.rooms || []) {
    const c = JSON.parse(JSON.stringify(r))
    c.id = uid('r')
    c.poly = (r.poly || []).map((p) => [p[0] + deltaX, p[1] + deltaY])
    floor.rooms.push(c); placed.rooms.push(c)
  }
  return placed
}

// ---- 墙体端点吸附（Sweet Home 3D 级别画墙辅助） ----
// 点到线段最近点（投影，钳制在 [0,1]）
function pointOnSegment(p, a, b) {
  const dx = b[0] - a[0], dy = b[1] - a[1]
  const len2 = dx * dx + dy * dy
  if (len2 === 0) return { x: a[0], y: a[1] }
  let t = ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / len2
  t = Math.max(0, Math.min(1, t))
  return { x: a[0] + t * dx, y: a[1] + t * dy }
}

// 将新墙的每个端点吸附到既有墙的端点（L 形）或墙段上的投影点（T 形），
// 并在首尾点接近时自动闭合。返回吸附后的折点（已去重；连续重复点剔除）。
export function snapWallPts(pts, walls, threshold = 10) {
  if (!pts || pts.length < 2) return pts.slice()
  const wallList = walls || []
  const endCands = []
  const segs = []
  for (const w of wallList) {
    const ps = w.pts || []
    for (const p of ps) endCands.push([p[0], p[1]])
    for (let i = 0; i + 1 < ps.length; i++) segs.push([ps[i], ps[i + 1]])
  }
  const result = pts.map((p) => {
    let best = null, bestD = threshold
    for (const c of endCands) {
      const d = Math.hypot(c[0] - p[0], c[1] - p[1])
      if (d <= bestD) { bestD = d; best = [c[0], c[1]] }
    }
    for (const [a, b] of segs) {
      const pr = pointOnSegment(p, a, b)
      const d = Math.hypot(pr.x - p[0], pr.y - p[1])
      if (d <= bestD) { bestD = d; best = [pr.x, pr.y] }
    }
    return best || [p[0], p[1]]
  })
  // 自动闭合：首尾点接近则合并为同一点
  if (result.length > 2) {
    const a = result[0], b = result[result.length - 1]
    if (Math.hypot(a[0] - b[0], a[1] - b[1]) <= threshold) result[result.length - 1] = [a[0], a[1]]
  }
  // 剔除连续重复点
  const dedup = [result[0]]
  for (let i = 1; i < result.length; i++) {
    const a = dedup[dedup.length - 1], b = result[i]
    if (Math.hypot(a[0] - b[0], a[1] - b[1]) > 0.5) dedup.push(b)
  }
  return dedup
}

// ---- 折线几何（门窗洞口用） ----
export const PLAN_SCALE = 40   // 画布单位 / 米（与 2D strokeW 的 t*40 尺度一致）

// 多边形面积（绝对值，鞋带公式）
export function polygonArea(poly) {
  if (!poly || poly.length < 3) return 0
  let s = 0
  for (let i = 0, j = poly.length - 1; i < poly.length; j = i++) {
    s += poly[j][0] * poly[i][1] - poly[i][0] * poly[j][1]
  }
  return Math.abs(s) / 2
}

export function polylineLength(pts) {
  let acc = 0
  for (let i = 0; i < pts.length - 1; i++) {
    acc += Math.hypot(pts[i + 1][0] - pts[i][0], pts[i + 1][1] - pts[i][1])
  }
  return acc
}

// 折线上距离 d 处的点（d 沿折线累计弧长）
export function pointAlong(pts, d) {
  if (!pts || !pts.length) return [0, 0]
  let acc = 0
  for (let i = 0; i < pts.length - 1; i++) {
    const a = pts[i], b = pts[i + 1]
    const dx = b[0] - a[0], dy = b[1] - a[1]
    const seg = Math.hypot(dx, dy)
    if (d <= acc + seg) {
      const t = seg > 1e-6 ? (d - acc) / seg : 0
      return [a[0] + dx * t, a[1] + dy * t]
    }
    acc += seg
  }
  return [pts[pts.length - 1][0], pts[pts.length - 1][1]]
}

// 折线上 [s,e] 距离区间的点串（含起止投影点与中间顶点）
function rangePoints(pts, s, e) {
  const res = [pointAlong(pts, s)]
  let acc = 0
  for (let i = 0; i < pts.length - 1; i++) {
    const b = pts[i + 1]
    const seg = Math.hypot(pts[i + 1][0] - pts[i][0], pts[i + 1][1] - pts[i][1])
    const next = acc + seg
    if (next > s && next < e) res.push(b)
    acc = next
  }
  res.push(pointAlong(pts, e))
  return res
}

// 将墙体按洞口（opening.offset + opening.width 沿折线）断开，
// 返回可见墙段（每段为点串数组）。
export function wallVisibleSegments(pts, openings) {
  if (!pts || pts.length < 2) return []
  const total = polylineLength(pts)
  const intervals = (openings || [])
    .map((o) => {
      const s = clamp(o.offset || 0, 0, total)
      const e = clamp(s + (o.width || 0), s, total)
      return [s, e]
    })
    .filter(([s, e]) => e - s > 0.5)
    .sort((a, b) => a[0] - b[0])
  const ranges = []
  let cur = 0
  for (const [s, e] of intervals) {
    if (s > cur) ranges.push([cur, s])
    if (e > cur) cur = e
  }
  if (cur < total) ranges.push([cur, total])
  return ranges.map(([s, e]) => rangePoints(pts, s, e))
}
