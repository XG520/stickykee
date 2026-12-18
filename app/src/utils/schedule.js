// 日程工具：偏好键 schedules 存 JSON 数组；服务端按当天日程覆盖 holiday 传感器。
// 与生日配置一致：/prefs 通道只收字符串，因此这里统一读写 JSON 字符串。

export function readSchedules(raw) {
  if (Array.isArray(raw)) return normalizeSchedules(raw)
  if (typeof raw === 'string' && raw.trim()) {
    try {
      return normalizeSchedules(JSON.parse(raw))
    } catch {
      return []
    }
  }
  return []
}

export function normalizeSchedules(list) {
  if (!Array.isArray(list)) return []
  const out = []
  for (const item of list) {
    const date = String(item.date || '').trim()
    const title = cleanText(String(item.title || ''), 80)
    if (!/^\d{4}-\d{2}-\d{2}$/.test(date) || !title) continue
    const d = new Date(`${date}T00:00:00`)
    if (Number.isNaN(d.getTime())) continue
    out.push({
      id: cleanText(String(item.id || `${Date.now()}-${Math.random()}`), 40),
      date,
      start: normalizeTime(String(item.start || '')),
      end: normalizeTime(String(item.end || '')),
      title,
      note: cleanText(String(item.note || ''), 120),
      kind: String(item.kind || 'other'),
    })
  }
  out.sort((a, b) => a.start.localeCompare(b.start) || a.title.localeCompare(b.title))
  return out
}

export function scheduleKey(date) {
  return typeof date === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(date) ? date : null
}

export function scheduleKindText(kind) {
  switch (String(kind || '')) {
    case 'work': return '工作'
    case 'off': return '休假'
    default: return '其他'
  }
}

export function formatScheduleTime(item) {
  if (!item.start) return ''
  return item.end ? `${item.start}-${item.end}` : item.start
}

function normalizeTime(raw) {
  return /^\d{2}:\d{2}$/.test(raw) ? raw : ''
}

function cleanText(raw, max) {
  const text = raw.replace(/[\x00-\x08\x0B\x0C\x0E-\x1F]/g, '').trim()
  return text.length <= max ? text : text.slice(0, max)
}
