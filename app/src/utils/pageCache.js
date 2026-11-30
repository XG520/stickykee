// 页面数据缓存：进页面先用上次数据绘制（stale-while-revalidate），再后台刷新。
//
// 底层复用 snapshotCache 的 IndexedDB KV（实体快照同库），因此退出登录时的
// clearAll() 会一并清掉页面缓存，不会串用户。所有读写失败都静默降级：
// 隐私模式 / 配额不足 / 无 indexedDB 时等价于「不缓存」，不影响功能。

import { loadKV, saveKV } from './snapshotCache.js'

// 默认 TTL：5 分钟。超过则视为过期（仍可作占位，但调用方应按 miss 处理）。
export const PAGE_TTL = 5 * 60 * 1000

// 缓存信封：at 为写入时间戳，v 为数据本体。
export function cacheStamp(data, now = Date.now()) {
  return { at: now, v: data }
}

// 信封是否在有效期内。maxAge<=0 表示不限时长（只要信封合法）。
export function cacheFresh(entry, maxAge = PAGE_TTL, now = Date.now()) {
  if (!entry || typeof entry !== 'object') return false
  const at = Number(entry.at)
  if (!Number.isFinite(at) || at <= 0) return false
  // 未来时间戳（设备时钟回拨）视为损坏，避免「永不过期」的脏数据。
  if (at > now) return false
  if (maxAge > 0 && now - at > maxAge) return false
  return true
}

// 键拼接：过滤空值，段内冒号替换为下划线，避免层级歧义。
export function pageKey(...parts) {
  const seg = parts
    .filter((p) => p !== '' && p !== null && p !== undefined)
    .map((p) => String(p).replace(/:/g, '_'))
  return 'page:' + seg.join(':')
}

// 读取缓存数据；不存在或已过期返回 null。
export async function readPageCache(key, maxAge = PAGE_TTL) {
  const entry = await loadKV(key).catch(() => null)
  return cacheFresh(entry, maxAge) ? entry.v : null
}

// 写入缓存；失败静默。
// 入参常是 Vue 的响应式代理（ref/reactive 里的对象），IndexedDB 的结构化克隆
// 不能克隆 Proxy，因此先做一次 JSON 往返还原成普通对象再落库。
export async function writePageCache(key, data) {
  let plain
  try {
    plain = JSON.parse(JSON.stringify(data ?? null))
  } catch {
    return
  }
  await saveKV(key, cacheStamp(plain)).catch(() => { /* 忽略 */ })
}
