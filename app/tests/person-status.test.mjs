// 人员业务状态解析（personStateInfo）单测：
// 状态必须只由实体 state 决定，与地图位置展示逻辑解耦；
// 地图人员标记与人员信息卡共用同一解析器，口径永不漂移。

import test from 'node:test'
import assert from 'node:assert/strict'
import { personStateInfo } from '../src/utils/entities.js'

test('home → 在家', () => {
  assert.deepEqual(personStateInfo('home'), { home: true, away: false, label: '在家' })
})

test('not_home / away → 离家', () => {
  assert.deepEqual(personStateInfo('not_home'), { home: false, away: true, label: '离家' })
  assert.deepEqual(personStateInfo('away'), { home: false, away: true, label: '离家' })
})

test('未知态（unknown/unavailable/none/空/null）→ 中性（非在家也非离家）', () => {
  assert.deepEqual(personStateInfo('unknown'), { home: false, away: false, label: 'unknown' })
  assert.deepEqual(personStateInfo('unavailable'), { home: false, away: false, label: 'unavailable' })
  assert.deepEqual(personStateInfo('none'), { home: false, away: false, label: 'none' })
  assert.deepEqual(personStateInfo(''), { home: false, away: false, label: '未知' })
  assert.deepEqual(personStateInfo(null), { home: false, away: false, label: '未知' })
  assert.deepEqual(personStateInfo(undefined), { home: false, away: false, label: '未知' })
})

test('大小写不敏感', () => {
  assert.equal(personStateInfo('HOME').home, true)
  assert.equal(personStateInfo('Not_Home').away, true)
})
