// 俯冲转场时间轴单测（纯函数，不依赖 DOM）。运行：npm test
//
// 覆盖：缓动、正/反向端点与关键节点、加速曲线、无黑场约束、
// 反向暗场互补、越界截断、参数覆盖、transform 输出格式。

import test from 'node:test'
import assert from 'node:assert/strict'
import {
  DIVE_CONFIG,
  clamp01,
  diveFrame,
  easeInCubic,
  easeInOutCubic,
  easeOutCubic,
  forwardFrame,
  backwardFrame,
  cameraTransform,
  iconTransform,
  floorplanTransform,
  progressOf,
  pulseAt,
} from '../src/utils/diveTimeline.js'

const EPS = 1e-9
const close = (actual, expected, msg) => {
  assert.ok(Math.abs(actual - expected) < EPS, `${msg || ''} 期望 ${expected}，实际 ${actual}`)
}

test('缓动函数：端点与中点', () => {
  close(easeInOutCubic(0), 0)
  close(easeInOutCubic(0.5), 0.5)
  close(easeInOutCubic(1), 1)
  close(easeOutCubic(0), 0)
  close(easeOutCubic(1), 1)
  assert.ok(easeOutCubic(0.25) > 0.25)
  // 俯冲用缓入：前段慢、后段快
  close(easeInCubic(0.5), 0.125)
  assert.ok(easeInCubic(0.75) < 0.75, '缓入：中段慢于线性')
})

test('clamp01 与脉冲', () => {
  assert.equal(clamp01(-3), 0)
  assert.equal(clamp01(9), 1)
  close(pulseAt(0), 0)
  close(pulseAt(0.5), 1)
  close(pulseAt(1), 0)
  close(pulseAt(0.25), 0.5)
})

test('正向端点：原始地图 → 房子撑满 5.5× / 48° 侧倾', () => {
  const a = forwardFrame(0)
  close(a.camera.scale, 1)
  close(a.camera.rotateXDeg, 0)
  close(a.camera.rotateZDeg, 0)
  close(a.icon.scale, 1)
  close(a.overlay.opacity, 0)
  close(a.stage.opacity, 0)
  close(a.floorplan.rotateXDeg, DIVE_CONFIG.forward.floorplan.tiltFromDeg)

  const b = forwardFrame(1)
  close(b.camera.scale, 5.5)
  close(b.camera.rotateXDeg, 48)
  close(b.camera.rotateZDeg, -6)
  close(b.icon.scale, 10)
  close(b.floorplan.scale, 1)
  close(b.floorplan.rotateXDeg, 0)
  close(b.floorplan.opacity, 1)
  close(b.overlay.opacity, 0)
  assert.equal(b.done, true)
})

test('正向：缓入加速（前段慢、后段快），不是匀速也不是缓出', () => {
  const mid = forwardFrame(0.5)
  close(mid.cam, easeInCubic(0.5))
  close(mid.camera.scale, 1 + 4.5 * easeInCubic(0.5))
  assert.ok(forwardFrame(0.9).camera.scale - forwardFrame(0.8).camera.scale >
    forwardFrame(0.2).camera.scale - forwardFrame(0.1).camera.scale, '后段增量更大')
})

test('正向：跳转点家图标已胀满，地图处于加速中段', () => {
  const cfg = DIVE_CONFIG.forward
  const f = forwardFrame(cfg.jumpAt)
  const camAtJump = easeInCubic(cfg.jumpAt)
  close(f.icon.scale, 10, '跳转时图标 10×')
  close(f.camera.scale, 1 + 4.5 * camAtJump, '跳转时地图缩放')
  close(f.camera.rotateXDeg, 48 * camAtJump, '跳转时倾角')
  assert.ok(f.camera.scale > 3 && f.camera.scale < 4, '跳转发生在中段，留出落定余量')
})

test('正向：全程无暗场（不出现黑幕/圆形遮罩）', () => {
  for (let i = 0; i <= 100; i++) {
    const f = forwardFrame(i / 100)
    close(f.stage.opacity, 0, `stage 应恒为 0 @${i}%`)
    close(f.stage.hole, 0, `hole 应恒为 0 @${i}%`)
  }
})

test('正向：相机倾角与缩放单调推进，无回弹', () => {
  let prevScale = 0
  let prevTilt = -1
  for (let i = 0; i <= 100; i++) {
    const f = forwardFrame(i / 100)
    assert.ok(f.camera.scale >= prevScale - EPS, `scale 单调 @${i}%`)
    assert.ok(f.camera.rotateXDeg >= prevTilt - EPS, `tilt 单调 @${i}%`)
    prevScale = f.camera.scale
    prevTilt = f.camera.rotateXDeg
  }
})

test('正向：户型图 82% 后才开始落定，198ms 内 1.18×→1×', () => {
  const cfg = DIVE_CONFIG.forward.floorplan
  close(forwardFrame(cfg.fadeStart).floorplan.scale, cfg.scaleFrom, '跳转起点未缩放')
  close(forwardFrame(1).floorplan.scale, cfg.scaleTo)
  close(forwardFrame(1).floorplan.rotateXDeg, 0)
  const entryMs = Math.round(DIVE_CONFIG.forward.durationMs * cfg.fadeSpan)
  assert.equal(entryMs, 198)
})

test('反向端点：从 5.5×/48° 收回原始地图，图标 10×→1×', () => {
  const a = backwardFrame(0)
  close(a.camera.scale, 5.5)
  close(a.camera.rotateXDeg, 48)
  close(a.camera.rotateZDeg, -6)
  close(a.icon.scale, 10)
  close(a.map.opacity, 0)
  close(a.stage.opacity, 1)
  close(a.floorplan.scale, 1)

  const b = backwardFrame(1)
  close(b.camera.scale, 1)
  close(b.camera.rotateXDeg, 0)
  close(b.camera.rotateZDeg, 0)
  close(b.icon.scale, 1)
  close(b.map.opacity, 1)
  close(b.stage.opacity, 0)
  close(b.floorplan.scale, 1.18)
  assert.equal(b.done, true)
})

test('反向：暗场与地图始终互补（换页不露底）', () => {
  for (let i = 0; i <= 100; i++) {
    const f = backwardFrame(i / 100)
    close(f.stage.opacity + f.map.opacity, 1, `互补 @${i}%`)
  }
})

test('反向：起步与正向终点的相机状态一致（无跳变）', () => {
  const endOfForward = forwardFrame(1)
  const startOfBack = backwardFrame(0)
  close(startOfBack.camera.scale, endOfForward.camera.scale)
  close(startOfBack.camera.rotateXDeg, endOfForward.camera.rotateXDeg)
  close(startOfBack.icon.scale, endOfForward.icon.scale)
})

test('越界进度按端点截断', () => {
  close(forwardFrame(-2).camera.scale, 1)
  close(forwardFrame(7).camera.scale, 5.5)
  close(backwardFrame(-1).camera.scale, 5.5)
  close(backwardFrame(2).camera.scale, 1)
})

test('diveFrame 按方向分发', () => {
  close(diveFrame('forward', 1).camera.scale, 5.5)
  close(diveFrame('backward', 1).camera.scale, 1)
})

test('参数覆盖：可调参接口生效', () => {
  const cfg = { ...DIVE_CONFIG.forward, camera: { ...DIVE_CONFIG.forward.camera, zoomTo: 3 } }
  close(forwardFrame(1, cfg).camera.scale, 3)
  const cfg2 = { ...DIVE_CONFIG.forward, icon: { ...DIVE_CONFIG.forward.icon, scaleTo: 6 } }
  close(forwardFrame(1, cfg2).icon.scale, 6)
})

test('transform 输出格式稳定', () => {
  const cam = cameraTransform({ perspective: 1000, rotateXDeg: 48, rotateZDeg: -6, scale: 5.5 })
  assert.equal(cam, 'perspective(1000px) rotateX(48.000deg) rotateZ(-6.000deg) scale(5.5000)')
  assert.equal(iconTransform({ scale: 10 }), 'translate(-50%,-50%) scale(10.0000)')
  const fp = floorplanTransform({ rotateXDeg: 8, scale: 1.18 })
  assert.equal(fp, 'perspective(1000px) rotateX(8.000deg) scale(1.1800)')
})

test('progressOf：毫秒推进与截断', () => {
  assert.equal(progressOf(1000, 1000, 1100), 0)
  close(progressOf(1000, 1550, 1100), 0.5)
  assert.equal(progressOf(1000, 3000, 1100), 1)
  assert.equal(progressOf(1000, 2000, 0), 1)
})

test('时长常量：正向 1100ms / 反向 900ms / 握手 180ms', () => {
  assert.equal(DIVE_CONFIG.forward.durationMs, 1100)
  assert.equal(DIVE_CONFIG.backward.durationMs, 900)
  assert.equal(DIVE_CONFIG.forward.jumpAt, 0.82)
  assert.equal(DIVE_CONFIG.backward.exitMs, 180)
})
