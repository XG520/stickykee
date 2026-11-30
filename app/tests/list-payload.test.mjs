// 列表返回结构归一化单测：「最近账目」等列表在 0 条 / 少量 / 大量 / 异常结构下都要渲染正确。
// 运行：npm test

import test from 'node:test'
import assert from 'node:assert/strict'
import { pageItems } from '../src/utils/listPayload.js'

const tx = (i) => ({ id: i, type: 'expense', amount: 100 * i })

test('pageItems：分页结构 { items, total } 取 items', () => {
  const payload = { items: [tx(1), tx(2)], total: 2, page: 1, page_size: 5 }
  assert.deepEqual(pageItems(payload), [tx(1), tx(2)])
  assert.deepEqual(pageItems(payload, 1), [tx(1)])
})

test('pageItems：裸数组兼容', () => {
  assert.deepEqual(pageItems([tx(1)]), [tx(1)])
})

test('pageItems：0 条与异常结构返回空数组', () => {
  assert.deepEqual(pageItems({ items: [], total: 0 }), [])
  assert.deepEqual(pageItems(null), [])
  assert.deepEqual(pageItems(undefined), [])
  assert.deepEqual(pageItems({}), [])
  assert.deepEqual(pageItems({ items: null, total: 0 }), [])
  assert.deepEqual(pageItems('oops'), [])
})

test('pageItems：大量数据只截取首页条数', () => {
  const many = Array.from({ length: 500 }, (_, i) => tx(i + 1))
  const top = pageItems({ items: many, total: 500 }, 5)
  assert.equal(top.length, 5)
  assert.equal(top[0].id, 1)
  // 不传 limit 时完整返回（供需要全量的缓存场景）
  assert.equal(pageItems({ items: many, total: 500 }).length, 500)
})
