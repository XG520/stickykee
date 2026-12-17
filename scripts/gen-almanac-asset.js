#!/usr/bin/env node
/**
 * 生成原生日历卡片使用的离线农历/黄历数据资源：app-android/app/src/main/assets/almanac.bin
 *
 * 数据源：web 端日历卡同款 lunar-javascript（覆盖 1901-01-01 ~ 2101-12-31）。
 * 每天一条定长 37 字节记录，长文本（宜忌/吉神/彭祖/九星等）去重后放入字符串池。
 *
 * 用法：node scripts/gen-almanac-asset.js
 */
const fs = require('fs')
const path = require('path')
const { Solar } = require(path.join(__dirname, '../app/node_modules/lunar-javascript'))

const START = { y: 1901, m: 1, d: 1 }
const END = { y: 2101, m: 12, d: 31 }
const OUT = path.join(__dirname, '../app-android/app/src/main/assets/almanac.bin')

const GAN = '甲乙丙丁戊己庚辛壬癸'
const ZHI = '子丑寅卯辰巳午未申酉戌亥'
const SX = ['鼠', '牛', '虎', '兔', '龙', '蛇', '马', '羊', '猴', '鸡', '狗', '猪']
const JIAZI = []
for (let i = 0; i < 60; i++) JIAZI.push(GAN[i % 10] + ZHI[i % 12])

const pool = []
const poolMap = new Map()
function sid(s) {
  if (s === null || s === undefined) return 0xffff
  const key = String(s)
  let id = poolMap.get(key)
  if (id === undefined) {
    id = pool.length
    pool.push(key)
    poolMap.set(key, id)
  }
  return id
}

const utc = (y, m, d) => Date.UTC(y, m - 1, d) / 86400000
const startDay = utc(START.y, START.m, START.d)
const endDay = utc(END.y, END.m, END.d)
const count = endDay - startDay + 1

const recSize = 37
const buf = Buffer.alloc(count * recSize)

let idx = 0
for (let t = startDay; t <= endDay; t++) {
  const dt = new Date(t * 86400000)
  const y = dt.getUTCFullYear()
  const m = dt.getUTCMonth() + 1
  const d = dt.getUTCDate()
  const s = Solar.fromYmd(y, m, d)
  const l = s.getLunar()

  const jq = l.getCurrentJieQi() ? l.getCurrentJieQi().getName() : null
  const festCell = ([...l.getFestivals(), ...s.getFestivals(), ...s.getOtherFestivals()].filter(Boolean)[0]) || null
  const festDetail = ([...s.getFestivals(), ...s.getOtherFestivals(), ...l.getFestivals()].filter(Boolean)[0]) || null
  const yGz = JIAZI.indexOf(l.getYearInGanZhi())
  const mGz = JIAZI.indexOf(l.getMonthInGanZhi())
  const dGz = JIAZI.indexOf(l.getDayInGanZhi())
  const sx = SX.indexOf(l.getYearShengXiao())
  const chong = l.getDayChongDesc ? l.getDayChongDesc() : ''
  const sha = l.getDaySha ? `煞${l.getDaySha()}` : ''
  const chongSha = chong ? `${chong} ${sha}` : ''
  const pengZu = [l.getPengZuGan(), l.getPengZuZhi()].filter(Boolean).join('；')
  const nineStarObj = l.getDayNineStar ? l.getDayNineStar() : null
  const nineStar = nineStarObj ? (nineStarObj.toFullString ? nineStarObj.toFullString() : String(nineStarObj)) : ''

  const o = idx * recSize
  buf.writeInt8(l.getMonth(), o)               // 0: 农历月（负=闰月）
  buf.writeInt8(l.getDay(), o + 1)             // 1: 农历日
  buf.writeUInt16LE(sid(jq), o + 2)            // 2: 节气（当天）
  buf.writeUInt16LE(sid(festCell), o + 4)      // 4: 格子节日水印
  buf.writeUInt16LE(sid(festDetail), o + 6)    // 6: 详情节日
  buf.writeUInt8(yGz, o + 8)                   // 8: 年干支索引
  buf.writeUInt8(mGz, o + 9)                   // 9: 月干支索引
  buf.writeUInt8(dGz, o + 10)                  // 10: 日干支索引
  buf.writeUInt8(sx, o + 11)                   // 11: 生肖
  buf.writeUInt16LE(sid(l.getDayNaYin()), o + 12)       // 12: 五行（纳音）
  buf.writeUInt16LE(sid(chongSha), o + 14)              // 14: 冲煞
  buf.writeUInt16LE(sid(l.getXiu()), o + 16)            // 16: 星宿
  buf.writeUInt8(sid(l.getXiuLuck()), o + 18)           // 18: 星宿吉凶
  buf.writeUInt16LE(sid(l.getDayPositionXiDesc()), o + 19) // 19: 喜神方位
  buf.writeUInt16LE(sid(l.getDayPositionCaiDesc()), o + 21) // 21: 财神方位
  buf.writeUInt16LE(sid(l.getDayPositionFuDesc()), o + 23)  // 23: 福神方位
  buf.writeUInt16LE(sid(l.getDayYi().join('、')), o + 25)   // 25: 宜
  buf.writeUInt16LE(sid(l.getDayJi().join('、')), o + 27)   // 27: 忌
  buf.writeUInt16LE(sid(l.getDayJiShen().join('、')), o + 29) // 29: 吉神
  buf.writeUInt16LE(sid(l.getDayXiongSha().join('、')), o + 31) // 31: 凶煞
  buf.writeUInt16LE(sid(pengZu), o + 33)                // 33: 彭祖百忌
  buf.writeUInt16LE(sid(nineStar), o + 35)              // 35: 九星
  idx++
}

// 字符串池（UTF-8）
const poolChunks = []
for (const s of pool) {
  const b = Buffer.from(s, 'utf8')
  const head = Buffer.alloc(2)
  head.writeUInt16LE(b.length, 0)
  poolChunks.push(head, b)
}
const poolBuf = Buffer.concat(poolChunks)

const header = Buffer.alloc(16)
header.write('SKA1', 0, 4, 'ascii')
header.writeInt32LE(startDay, 4)
header.writeInt32LE(count, 8)
header.writeInt32LE(pool.length, 12)

fs.mkdirSync(path.dirname(OUT), { recursive: true })
fs.writeFileSync(OUT, Buffer.concat([header, poolBuf, buf]))
console.log(`generated ${OUT}`)
console.log(`days=${count} recSize=${recSize} records=${buf.length}B pool=${pool.length} strings=${poolBuf.length}B total=${header.length + poolBuf.length + buf.length}B`)