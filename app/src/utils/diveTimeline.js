// 空间俯冲转场时间轴（纯函数，无 DOM 依赖，便于单测与调参）。
//
// 视觉方向：3D 斜飞俯冲 —— 地图平面朝镜头倒下、带侧倾，镜头加速推进；
// 家图标就地胀满，户型图从家图标位置、以同一倾角推开，全程没有暗场/黑幕。
// 组件只把这里算出的数值写到 style 上，禁止在组件里另写曲线。
//
// 正向 1100ms：
//   0–82%   地图 perspective(1000px) rotateX(0→48°) rotateZ(0→-6°) scale(1→5.5)，
//           缓动 easeInCubic（越飞越快）；家图标 scale(1→10) 同曲线；
//   82%     路由跳转（此时地图已放大 5.5 倍并被家图标占据画面中心）；
//   82%–100% 户型图以家图标为 transform-origin，1.18× + 8° 倾角落定到 1× + 0°。
// 反向 900ms：上面整条时间轴反着播，地图从 5.5×/48° 收回。
//   反向额外有一个 180ms 握手段（原型外补偿）：户型图先淡出，避免换页露底。

/** 缓入缓出三次曲线 */
export const easeInOutCubic = (t) => (t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2)

/** 缓出三次曲线 */
export const easeOutCubic = (t) => 1 - Math.pow(1 - t, 3)

/** 缓入三次曲线：俯冲加速感 */
export const easeInCubic = (t) => t * t * t

/** 截断到 0–1 */
export const clamp01 = (v) => Math.min(1, Math.max(0, v))

/** 与 easeOutCubic 等价的 CSS 缓动函数 */
export const EASE_OUT_CUBIC_CSS = 'cubic-bezier(0.215, 0.61, 0.355, 1)'

/**
 * 全部可调参数：改观感只改这里。
 */
export const DIVE_CONFIG = {
  forward: {
    durationMs: 1100,
    jumpAt: 0.82, // 家图标胀满画面的时刻 → 路由跳转
    camera: {
      perspective: 1000,
      tiltToDeg: 48, // 地图平面朝镜头倒下
      rollToDeg: -6, // 轻微侧倾，制造斜飞方向感
      zoomFrom: 1,
      zoomTo: 5.5,
    },
    icon: {
      scaleFrom: 1,
      scaleTo: 10, // 就地胀满（不做位移，镜头以它为中心推进）
      scaleCurve: 'in', // 与相机同曲线，越到后段涨得越快
    },
    overlay: { opacity: 0.25, streak: 0.35 }, // 只保留极轻的暗角/速度线，不做黑场
    floorplan: {
      fadeStart: 0.82,
      fadeSpan: 0.18, // 198ms 落定
      scaleFrom: 1.18,
      scaleTo: 1,
      tiltFromDeg: 8, // 与地图倾角衔接，避免换页后瞬间站直
    },
    stage: { baseRadius: 120 }, // 正向不使用暗场（保留字段供反向/兼容）
  },
  backward: {
    durationMs: 900,
    exitMs: 180, // 换页前握手：户型图先淡出，防止露底
    camera: {
      perspective: 1000,
      tiltFromDeg: 48,
      rollFromDeg: -6,
      zoomFrom: 5.5,
      zoomTo: 1,
    },
    icon: { scaleFrom: 10, scaleTo: 1 },
    overlay: { opacity: 0.25, streak: 0.35 },
    map: { fadeSpan: 0.5 },
    floorplan: {
      fadeStart: 0.35,
      fadeSpan: 0.55,
      scaleFrom: 1,
      scaleTo: 1.18,
    },
  },
}

/** 速度线 / 暗角脉冲：0 → 峰值(50%) → 0 */
export function pulseAt(p) {
  return p < 0.5 ? p / 0.5 : 1 - (p - 0.5) / 0.5
}

const lerp = (from, to, t) => from + (to - from) * t

/**
 * 正向俯冲单帧。
 * @param {number} p 归一化进度 0–1
 * @param {object} [cfg] 覆盖 DIVE_CONFIG.forward 的部分字段
 */
export function forwardFrame(p, cfg = DIVE_CONFIG.forward) {
  const q = clamp01(p)
  const cam = easeInCubic(q) // 加速俯冲
  const iconT = easeInCubic(clamp01(q / cfg.jumpAt))
  const floorT = easeOutCubic(clamp01((q - cfg.floorplan.fadeStart) / cfg.floorplan.fadeSpan))
  const pulse = pulseAt(q)
  return {
    p: q,
    cam,
    camera: {
      perspective: cfg.camera.perspective,
      rotateXDeg: lerp(0, cfg.camera.tiltToDeg, cam),
      rotateZDeg: lerp(0, cfg.camera.rollToDeg, cam),
      scale: lerp(cfg.camera.zoomFrom, cfg.camera.zoomTo, cam),
    },
    icon: {
      scale: lerp(cfg.icon.scaleFrom, cfg.icon.scaleTo, iconT),
    },
    overlay: {
      opacity: cfg.overlay.opacity * pulse,
      streak: cfg.overlay.streak * pulse,
    },
    // 正向无暗场：交给家图标胀满 + 户型图落定完成交接
    stage: { opacity: 0, hole: 0 },
    floorplan: {
      opacity: 1,
      scale: lerp(cfg.floorplan.scaleFrom, cfg.floorplan.scaleTo, floorT),
      rotateXDeg: cfg.floorplan.tiltFromDeg * (1 - floorT),
    },
    map: { opacity: 1 },
    done: q >= 1,
  }
}

/**
 * 反向飞回单帧（整条时间轴反播）。
 * @param {number} p 归一化进度 0–1
 * @param {object} [cfg] 覆盖 DIVE_CONFIG.backward
 */
export function backwardFrame(p, cfg = DIVE_CONFIG.backward) {
  const q = clamp01(p)
  const cam = easeOutCubic(q) // 收回时减速
  const iconT = easeOutCubic(q)
  const mapIn = easeOutCubic(clamp01(q / cfg.map.fadeSpan))
  const floorOut = easeOutCubic(clamp01((q - cfg.floorplan.fadeStart) / cfg.floorplan.fadeSpan))
  const pulse = pulseAt(q)
  return {
    p: q,
    cam,
    camera: {
      perspective: cfg.camera.perspective,
      rotateXDeg: lerp(cfg.camera.tiltFromDeg, 0, cam),
      rotateZDeg: lerp(cfg.camera.rollFromDeg, 0, cam),
      scale: lerp(cfg.camera.zoomFrom, cfg.camera.zoomTo, cam),
    },
    icon: {
      scale: lerp(cfg.icon.scaleFrom, cfg.icon.scaleTo, iconT),
    },
    overlay: {
      opacity: cfg.overlay.opacity * pulse,
      streak: cfg.overlay.streak * pulse,
    },
    // 反向保留暗场握手：起点不透明，随地图淡入退场（换页瞬间不露底）
    stage: { opacity: 1 - mapIn, hole: 0 },
    floorplan: {
      opacity: 1 - floorOut,
      scale: lerp(cfg.floorplan.scaleFrom, cfg.floorplan.scaleTo, floorOut),
      rotateXDeg: 0,
    },
    map: { opacity: mapIn },
    done: q >= 1,
  }
}

/** 按方向取帧 */
export function diveFrame(direction, p, config = DIVE_CONFIG) {
  return direction === 'backward' ? backwardFrame(p, config.backward) : forwardFrame(p, config.forward)
}

/** 相机层的 CSS transform（地图容器直接用） */
export function cameraTransform(camera) {
  return `perspective(${camera.perspective}px) rotateX(${camera.rotateXDeg.toFixed(3)}deg) rotateZ(${camera.rotateZDeg.toFixed(3)}deg) scale(${camera.scale.toFixed(4)})`
}

/** 家图标层 transform：以自身中心缩放（不再位移） */
export function iconTransform(icon) {
  return `translate(-50%,-50%) scale(${icon.scale.toFixed(4)})`
}

/** 户型图入场 transform：以家图标位置为原点，带倾角落定 */
export function floorplanTransform(frame) {
  const { perspective } = DIVE_CONFIG.forward.camera
  return `perspective(${perspective}px) rotateX(${frame.rotateXDeg.toFixed(3)}deg) scale(${frame.scale.toFixed(4)})`
}

/** 由毫秒时间差求归一化进度 */
export function progressOf(startedAt, now, durationMs) {
  if (!durationMs) return 1
  return clamp01((now - startedAt) / durationMs)
}
