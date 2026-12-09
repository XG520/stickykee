// 点击 / 滑动意图判定（classifyTap）单测：
// click 是 pointerup 后补发的，中途移动不会取消它 —— 必须按「起点位移 + 时长 + 是否被取消」
// 判定意图，滑动场景不能触发图标绑定的 click，同时轻触点击必须保持可用。

import test from 'node:test'
import assert from 'node:assert/strict'
import { classifyTap, TAP_MAX_MOVE_PX, TAP_MAX_MS, CLICK_STALE_MS } from '../src/utils/tap.js'

test('轻触：位移 3px / 120ms → 算点击', () => {
  assert.equal(classifyTap({ movePx: 3, elapsedMs: 120, cancelled: false }), true)
})

test('位移在阈值内（正好 10px）仍算点击', () => {
  assert.equal(classifyTap({ movePx: TAP_MAX_MOVE_PX, elapsedMs: 150, cancelled: false }), true)
})

test('快速滑动：位移 120px / 120ms → 不算点击', () => {
  assert.equal(classifyTap({ movePx: 120, elapsedMs: 120, cancelled: false }), false)
})

test('慢速滑动：位移 120px / 900ms → 不算点击', () => {
  assert.equal(classifyTap({ movePx: 120, elapsedMs: 900, cancelled: false }), false)
})

test('短距离滑动：位移 12px / 60ms（超过 10px 阈值）→ 不算点击', () => {
  assert.equal(classifyTap({ movePx: 12, elapsedMs: 60, cancelled: false }), false)
})

test('手势被滚动/系统打断（pointercancel）→ 不算点击', () => {
  assert.equal(classifyTap({ movePx: 2, elapsedMs: 100, cancelled: true }), false)
})

test('无手势记录（键盘触发或 JS 主动 el.click()）→ 保持原点击行为', () => {
  assert.equal(classifyTap(null), true)
})

test('补发 click 距抬起超过 stale 窗口 → 不属于本次手势，保持点击', () => {
  assert.equal(classifyTap({ movePx: 120, elapsedMs: 200, cancelled: false }, { sinceUpMs: CLICK_STALE_MS + 10 }), true)
  assert.equal(classifyTap({ movePx: 120, elapsedMs: 200, cancelled: false }, { sinceUpMs: 10 }), false)
})

test('自定义阈值：按触摸时长区分（>300ms 视为滑动/长按）', () => {
  assert.equal(classifyTap({ movePx: 3, elapsedMs: 320, cancelled: false }, { maxMs: 300 }), false)
  assert.equal(classifyTap({ movePx: 3, elapsedMs: 300, cancelled: false }, { maxMs: 300, maxMovePx: 10 }), true)
})

test('阈值常量与项目现有约定一致（10px 滑动 / 500ms 长按）', () => {
  assert.equal(TAP_MAX_MOVE_PX, 10)
  assert.equal(TAP_MAX_MS, 500)
  assert.equal(CLICK_STALE_MS, 250)
})
