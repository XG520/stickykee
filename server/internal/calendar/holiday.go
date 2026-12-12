// Package calendar 提供中国法定节假日 / 调休日历。
//
// 数据源为国务院办公厅每年 11 月发布的《关于 XXXX 年部分节假日安排的通知》，
// 逐条录入放假区间与「某日上班」的调休补班日——只靠星期几判断会把春节、国庆
// 和调休周末算错，所以必须用官方年历表。
//
// 时区固定按北京时间（UTC+8）判断，避免服务器跑在 UTC 时每天 08:00 前把日期算成前一天。
package calendar

import (
	"fmt"
	"sort"
	"time"
)

// cst 北京时间固定偏移：中国不实行夏令时，用 FixedZone 比 LoadLocation 更稳（不依赖 tzdata）。
var cst = time.FixedZone("CST", 8*60*60)

// 判断类型（Info.Kind 的取值，同时用于 HA 实体属性展示）。
const (
	KindHoliday = "法定节假日" // 官方放假区间内
	KindWeekend = "周末"    // 常规周末
	KindMakeup  = "调休上班"  // 周末被调为工作日
	KindWorkday = "工作日"   // 常规工作日
)

// block 一段连续放假区间（闭区间，含首尾）。
type block struct {
	name       string // 节日名
	start, end string // 2026-01-01 形式
}

// holidayBlocks 官方放假区间。新增年份时按通知原文逐条追加即可。
var holidayBlocks = []block{
	// ---- 2026（国办发明电〔2025〕7号，2025-11-04 发布）----
	{"元旦", "2026-01-01", "2026-01-03"},
	{"春节", "2026-02-15", "2026-02-23"},
	{"清明节", "2026-04-04", "2026-04-06"},
	{"劳动节", "2026-05-01", "2026-05-05"},
	{"端午节", "2026-06-19", "2026-06-21"},
	{"中秋节", "2026-09-25", "2026-09-27"},
	{"国庆节", "2026-10-01", "2026-10-07"},
	// ---- 2027（国办发明电〔2026〕10号，2026-11-05 发布）----
	{"元旦", "2027-01-01", "2027-01-03"},
	{"春节", "2027-02-05", "2027-02-13"},
	{"清明节", "2027-04-03", "2027-04-05"},
	{"劳动节", "2027-05-01", "2027-05-05"},
	{"端午节", "2027-06-09", "2027-06-09"},
	{"中秋节", "2027-09-15", "2027-09-15"},
	{"国庆节", "2027-10-01", "2027-10-07"},
}

// makeupDays 调休上班日：日期 → 该日调换的是哪个节日的假期。
// 优先级高于周末判断：这类日期虽然落在周六/周日，但实际要上班。
var makeupDays = map[string]string{
	// 2026
	"2026-01-04": "元旦",
	"2026-02-14": "春节",
	"2026-02-28": "春节",
	"2026-05-09": "劳动节",
	"2026-09-20": "国庆节",
	"2026-10-10": "国庆节",
	// 2027
	"2027-01-31": "春节",
	"2027-02-14": "春节",
	"2027-05-08": "劳动节",
	"2027-09-26": "国庆节",
	"2027-10-09": "国庆节",
}

// coveredYears 已录入官方安排的年份；不在其中的年份退回「周末规则」并显式标注。
var coveredYears = map[int]bool{2026: true, 2027: true}

// Info 某一天的中国节假日判定结果。
type Info struct {
	Date       string `json:"date"`      // 2026-12-12
	Weekday    string `json:"weekday"`   // 星期六
	Holiday    bool   `json:"holiday"`   // true=休假，false=上班
	Kind       string `json:"kind"`      // 法定节假日 / 周末 / 调休上班 / 工作日
	Name       string `json:"name"`      // 节日名（工作日为空）
	Note       string `json:"note"`      // 一句话说明
	DayNo      int    `json:"day_no"`    // 假期第几天（1 起；非假期为 0）
	DayCount   int    `json:"day_count"` // 本次假期总天数
	NextName   string `json:"next_name"`
	NextDate   string `json:"next_date"`
	NextInDays int    `json:"next_in_days"`
	Covered    bool   `json:"covered"` // 该年份是否有官方安排数据
}

var weekdays = [...]string{"星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六"}

// Now 返回北京时间下的「今天」（零点）。
func Now() time.Time {
	n := time.Now().In(cst)
	return time.Date(n.Year(), n.Month(), n.Day(), 0, 0, 0, 0, cst)
}

// Today 等价于 Lookup(Now())。
func Today() Info { return Lookup(Now()) }

// Lookup 判断给定时刻所在自然日（按北京时间）是否休假，以及它属于哪段假期。
// 判断优先级：调休上班 > 官方放假区间 > 周末 > 工作日。
func Lookup(t time.Time) Info {
	d := time.Date(t.In(cst).Year(), t.In(cst).Month(), t.In(cst).Day(), 0, 0, 0, 0, cst)
	key := d.Format("2006-01-02")

	info := Info{
		Date:    key,
		Weekday: weekdays[int(d.Weekday())],
		Covered: coveredYears[d.Year()],
	}

	// 1. 调休上班：周末被调成工作日
	if name, ok := makeupDays[key]; ok {
		info.Holiday = false
		info.Kind = KindMakeup
		info.Name = name
		info.Note = fmt.Sprintf("调休上班（补「%s」假期的调休）", name)
		info.NextName, info.NextDate, info.NextInDays = nextHoliday(d)
		return info
	}

	// 2. 官方放假区间
	if blk, ok := blockAt(d); ok {
		start, _ := time.ParseInLocation("2006-01-02", blk.start, cst)
		end, _ := time.ParseInLocation("2006-01-02", blk.end, cst)
		total := int(end.Sub(start).Hours()/24) + 1
		dayNo := int(d.Sub(start).Hours()/24) + 1
		info.Holiday = true
		info.Kind = KindHoliday
		info.Name = blk.name
		info.DayNo = dayNo
		info.DayCount = total
		if total > 1 {
			info.Note = fmt.Sprintf("%s假期第 %d 天，共 %d 天", blk.name, dayNo, total)
		} else {
			info.Note = fmt.Sprintf("%s放假", blk.name)
		}
		info.NextName, info.NextDate, info.NextInDays = nextHoliday(d)
		return info
	}

	// 3. 常规周末
	if d.Weekday() == time.Saturday || d.Weekday() == time.Sunday {
		info.Holiday = true
		info.Kind = KindWeekend
		info.Note = "周末休息"
		info.NextName, info.NextDate, info.NextInDays = nextHoliday(d)
		return info
	}

	// 4. 常规工作日
	info.Kind = KindWorkday
	if info.Covered {
		info.Note = "正常工作日"
	} else {
		info.Note = fmt.Sprintf("%d 年放假安排尚未录入，按周末规则判断", d.Year())
	}
	info.NextName, info.NextDate, info.NextInDays = nextHoliday(d)
	return info
}

// blockAt 返回覆盖该日的放假区间。
func blockAt(d time.Time) (block, bool) {
	for _, b := range holidayBlocks {
		start, err1 := time.ParseInLocation("2006-01-02", b.start, cst)
		end, err2 := time.ParseInLocation("2006-01-02", b.end, cst)
		if err1 != nil || err2 != nil {
			continue
		}
		if !d.Before(start) && !d.After(end) {
			return b, true
		}
	}
	return block{}, false
}

// nextHoliday 找今天之后（不含今天）最近的一段官方假期，返回名称、起始日与相隔天数。
func nextHoliday(d time.Time) (name, date string, inDays int) {
	type cand struct {
		name  string
		start time.Time
	}
	list := make([]cand, 0, len(holidayBlocks))
	for _, b := range holidayBlocks {
		start, err := time.ParseInLocation("2006-01-02", b.start, cst)
		if err != nil || !start.After(d) {
			continue
		}
		list = append(list, cand{b.name, start})
	}
	if len(list) == 0 {
		return "", "", 0
	}
	sort.Slice(list, func(i, j int) bool { return list[i].start.Before(list[j].start) })
	return list[0].name, list[0].start.Format("2006-01-02"), int(list[0].start.Sub(d).Hours() / 24)
}

// Covered 返回某年是否有官方放假安排数据（设置页/接口可用来说明数据覆盖范围）。
func Covered(year int) bool { return coveredYears[year] }
