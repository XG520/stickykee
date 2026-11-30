// 长列表增量渲染 + 页面缓存信封的纯函数单测（不依赖 DOM / IndexedDB）。运行：npm test
//
// 覆盖：首屏窗口、追加步进与上界、越界/非法输入、剩余判定，
// 以及缓存信封的时间戳判定（过期 / 未来时间 / 损坏条目）与键拼接。

import test from 'node:test'
import assert from 'node:assert/strict'
import { growLimit, hasRemaining, initialLimit, visibleSlice } from '../src/utils/incremental.js'
import { cacheFresh, cacheStamp, pageKey } from '../src/utils/pageCache.js'

test('initialLimit：首屏窗口不超过总量', () => {
  assert.equal(initialLimit(0, 30), 0)
  assert.equal(initialLimit(10, 30), 10)
  assert.equal(initialLimit(30, 30), 30)
  assert.equal(initialLimit(500, 30), 30)
  // 非法输入按 0 处理，步长最小为 1
  assert.equal(initialLimit(-5, 30), 0)
  assert.equal(initialLimit(Number.NaN, 30), 0)
  assert.equal(initialLimit(10, 0), 1)
})

test('growLimit：按步长追加，且不超过总量', () => {
  assert.equal(growLimit(30, 500, 30), 60)
  assert.equal(growLimit(60, 500, 30), 90)
  // 触底封顶
  assert.equal(growLimit(490, 500, 30), 500)
  // 已到底不再增长（避免死循环）
  assert.equal(growLimit(500, 500, 30), 500)
  assert.equal(growLimit(30, 25, 30), 25)
  // 步长非法时至少前进 1 条
  assert.equal(growLimit(30, 100, 0), 31)
  assert.equal(growLimit(-1, 100, 10), 10)
})

test('visibleSlice：按窗口截取，输入非法返回空数组', () => {
  const list = [1, 2, 3, 4, 5]
  assert.deepEqual(visibleSlice(list, 2), [1, 2])
  assert.deepEqual(visibleSlice(list, 0), [])
  // 窗口大于总量时原样返回
  assert.equal(visibleSlice(list, 99), list)
  assert.deepEqual(visibleSlice(null, 3), [])
  assert.deepEqual(visibleSlice({ length: 3 }, 3), [])
})

test('hasRemaining：是否还有未上屏条目', () => {
  assert.equal(hasRemaining(30, 31), true)
  assert.equal(hasRemaining(30, 30), false)
  assert.equal(hasRemaining(0, 0), false)
  assert.equal(hasRemaining(Number.NaN, 10), true)
})

test('cacheStamp / cacheFresh：有效期判定', () => {
  const now = 1_700_000_000_000
  const entry = cacheStamp({ items: [1] }, now)
  assert.equal(entry.at, now)
  assert.deepEqual(entry.v, { items: [1] })
  assert.equal(cacheFresh(entry, 60_000, now), true)
  assert.equal(cacheFresh(entry, 60_000, now + 60_000), true)
  assert.equal(cacheFresh(entry, 60_000, now + 60_001), false)
  // maxAge<=0：不限时长
  assert.equal(cacheFresh(entry, 0, now + 999_999_999), true)
  // 未来时间戳（时钟回拨）/ 损坏条目一律视为不可用
  assert.equal(cacheFresh(entry, 60_000, now - 1), false)
  assert.equal(cacheFresh(null, 60_000, now), false)
  assert.equal(cacheFresh({}, 60_000, now), false)
  assert.equal(cacheFresh({ at: 'x', v: 1 }, 60_000, now), false)
  assert.equal(cacheFresh({ at: 0, v: 1 }, 60_000, now), false)
})

test('pageKey：拼接键并过滤空值', () => {
  assert.equal(pageKey('ledger', 2, '2026-03'), 'page:ledger:2:2026-03')
  assert.equal(pageKey('stock', '', null, undefined, 0), 'page:stock:0')
  // 段内冒号替换为下划线，保证层级可解析
  assert.equal(pageKey('a:b', 'c'), 'page:a_b:c')
})
