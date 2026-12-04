// 地图移动轨迹回放纯逻辑单测（抽样 / 时间插值 / 进度换算 / 时间格式化）。
// 不依赖 DOM / AMap，运行：npm test

import test from 'node:test'
import assert from 'node:assert/strict'
import {
  trackBounds, decimatePoints, samplePositionAt,
  timeAtProgress, progressAt, fmtTrackTime, toLocalInputValue, fromLocalInputValue,
} from '../src/utils/track.js'

// 构造一条从 t=0 到 t=1000 的直线轨迹（lat/lng 随时间线性增长）
function makePts(n, from = 0, to = 1000) {
  const out = []
  for (let i = 0; i < n; i++) {
    const t = n === 1 ? from : from + ((to - from) * i) / (n - 1)
    out.push({ t, lat: i * 0.1, lng: i * 0.2 })
  }
  return out
}

test('trackBounds：空与正常', () => {
  assert.deepEqual(trackBounds([]), { from: 0, to: 0, count: 0 })
  assert.deepEqual(trackBounds(null), { from: 0, to: 0, count: 0 })
  const b = trackBounds(makePts(3))
  assert.equal(b.from, 0)
  assert.equal(b.to, 1000)
  assert.equal(b.count, 3)
})

test('decimatePoints：不超过 max 时原样；超过时抽稀到 max 且保留首尾', () => {
  const pts = makePts(101)
  assert.equal(decimatePoints(pts, 200).length, 101)
  const thin = decimatePoints(pts, 11)
  assert.equal(thin.length, 11)
  assert.equal(thin[0].t, 0)
  assert.equal(thin[10].t, 1000)
  for (let i = 1; i < thin.length; i++) assert.ok(thin[i].t > thin[i - 1].t)
  // max 非法 → 空数组
  assert.deepEqual(decimatePoints(pts, 0), [])
  assert.deepEqual(decimatePoints(pts, Number.NaN), [])
  assert.deepEqual(decimatePoints(null, 10), [])
})

test('samplePositionAt：端点 / 中间插值 / 越界 / 空列', () => {
  const pts = makePts(3) // t:0,500,1000  lat:0,0.1,0.2 lng:0,0.2,0.4
  assert.deepEqual(samplePositionAt(pts, 0), { lat: 0, lng: 0 })
  assert.deepEqual(samplePositionAt(pts, 1000), { lat: 0.2, lng: 0.4 })
  // 越界取端点
  assert.deepEqual(samplePositionAt(pts, -100), { lat: 0, lng: 0 })
  assert.deepEqual(samplePositionAt(pts, 2000), { lat: 0.2, lng: 0.4 })
  // 中间点：t=250 位于第一段 [0,500] 的中点 → lat=0.05 lng=0.1
  const mid = samplePositionAt(pts, 250)
  assert.ok(Math.abs(mid.lat - 0.05) < 1e-9)
  assert.ok(Math.abs(mid.lng - 0.1) < 1e-9)
  // 空列 / 非法时间
  assert.equal(samplePositionAt([], 100), null)
  assert.equal(samplePositionAt(pts, Number.NaN), null)
})

test('timeAtProgress / progressAt：进度与时间互转，越界钳制', () => {
  const pts = makePts(3)
  assert.equal(timeAtProgress(pts, 0), 0)
  assert.equal(timeAtProgress(pts, 1), 1000)
  assert.equal(timeAtProgress(pts, 0.5), 500)
  assert.equal(timeAtProgress(pts, -1), 0) // 钳制到 0
  assert.equal(timeAtProgress(pts, 2), 1000) // 钳制到 1
  assert.equal(progressAt(pts, 0), 0)
  assert.equal(progressAt(pts, 1000), 1)
  assert.ok(Math.abs(progressAt(pts, 500) - 0.5) < 1e-9)
  assert.equal(progressAt(pts, -10), 0)
  assert.equal(progressAt(pts, 2000), 1)
  // 起止相同（单点/空）时进度恒 0
  assert.equal(progressAt(makePts(1), 5), 0)
})

test('fmtTrackTime：固定格式 MM-DD HH:mm:ss；非法返回空串', () => {
  assert.match(fmtTrackTime(1700000040000), /^\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/)
  assert.equal(fmtTrackTime(Number.NaN), '')
  assert.equal(fmtTrackTime(null), '')
})

test('toLocalInputValue / fromLocalInputValue：分钟对齐值往返一致', () => {
  const t = 1700000040000 // 秒为 0（分钟对齐），往返应精确还原
  assert.equal(fromLocalInputValue(toLocalInputValue(t)), t)
  assert.equal(toLocalInputValue(Number.NaN), '')
  assert.equal(fromLocalInputValue(''), null)
  assert.equal(fromLocalInputValue('not-a-date'), null)
})
