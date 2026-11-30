// 列表接口返回结构归一化。
//
// 后端分页接口统一返回 { items, total }（见 store.FinTransactionPage），
// 但历史调用方与部分接口仍可能直接返回数组；统一在这里兜底，
// 避免把对象当数组塞进列表 ref 后「有数据却渲染不出」。

export function pageItems(payload, limit = 0) {
  let list = []
  if (Array.isArray(payload)) list = payload
  else if (payload && Array.isArray(payload.items)) list = payload.items
  const n = Math.max(0, Number(limit) || 0)
  return n > 0 ? list.slice(0, n) : list
}
