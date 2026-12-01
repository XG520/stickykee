// 流水来源标记：自动记账相关来源在列表、图表下钻与编辑页统一展示，
// 保证同一笔记录在任何会展示它的页面都能看出出处。
const SOURCE_META = {
  notification: {
    label: '自动记账',
    icon: 'notifications_active',
    cls: 'bg-primary/10 text-primary',
    hint: '来自自动记账（微信 / 支付宝支付通知）',
  },
  import: {
    label: '账单导入',
    icon: 'upload_file',
    cls: 'bg-info/10 text-info',
    hint: '来自自动记账-官方账单 CSV 导入',
  },
  inventory: {
    label: '库存记账',
    icon: 'inventory_2',
    cls: 'bg-success/10 text-success',
    hint: '库存出入库自动生成',
  },
  shopping: {
    label: '购物记账',
    icon: 'shopping_cart',
    cls: 'bg-surface-alt text-muted',
    hint: '购物清单自动生成',
  },
}

export function txSource(tx) {
  return SOURCE_META[String((tx && tx.source) || '')] || null
}

// 是否由自动记账能力生成（非手动录入）
export function isAutoSource(tx) {
  const s = String((tx && tx.source) || '')
  return !!s && s !== 'manual'
}
