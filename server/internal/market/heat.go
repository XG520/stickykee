package market

import (
	"context"
	"math"
	"net/url"
	"sort"
	"sync"
	"time"
)

const (
	heatKeep           = 48 * time.Hour
	heatSampleInterval = 10 * time.Second
	heatKlineInterval  = 30 * time.Second
	maxHeatStates      = 8
)

// HeatDepth 最近一次订单簿覆盖范围（仅用于说明热力图可视范围）。
type HeatDepth struct {
	T    int64   `json:"t"`
	Low  float64 `json:"lo"`
	High float64 `json:"hi"`
}

// HeatColumn 一个时间列：Cells 每项 [格子序号, 带符号平均挂单量]，正=买盘为主，负=卖盘为主。
type HeatColumn struct {
	T     int64        `json:"t"`
	Cells [][2]float64 `json:"c"`
}

// HeatPayload 挂单热力图 + 成交量分布响应。
type HeatPayload struct {
	Symbol        string         `json:"symbol"`
	Bin           float64        `json:"bin"`
	ColumnSec     int            `json:"column_sec"`
	WindowMinutes int            `json:"window_minutes"`
	StartedAtMs   int64          `json:"started_at_ms"`
	LastDepth     *HeatDepth     `json:"last_depth,omitempty"`
	Error         string         `json:"error,omitempty"`
	Columns       []HeatColumn   `json:"columns"`
	Profile       *VolumeProfile `json:"profile,omitempty"`
	ObservedAtMs  int64          `json:"observed_at_ms"`
}

type heatCell [3]float64 // [bidQtySum, askQtySum, samples]

type heatState struct {
	symbol       string
	stop         chan struct{}
	lastUsed     int64
	mu           sync.Mutex
	bin          float64
	minutes      map[int64]map[int]heatCell
	k1           map[int64]Candle
	needBackfill bool
	startedAtMs  int64
	lastDepth    *HeatDepth
	err          string
}

// HeatStore 按品种懒启动采集器：挂单热力图从首次访问该品种开始攒，成交量分布回填 72h 1m K 线。
type HeatStore struct {
	svc    *Service
	mu     sync.Mutex
	states map[string]*heatState
}

func NewHeatStore(svc *Service) *HeatStore {
	return &HeatStore{svc: svc, states: make(map[string]*heatState)}
}

func (h *HeatStore) ensure(symbol string, price float64) *heatState {
	h.mu.Lock()
	defer h.mu.Unlock()
	if st, ok := h.states[symbol]; ok {
		st.lastUsed = time.Now().UnixMilli()
		return st
	}
	if len(h.states) >= maxHeatStates {
		oldestKey := ""
		oldest := int64(math.MaxInt64)
		for k, st := range h.states {
			if st.lastUsed < oldest {
				oldest = st.lastUsed
				oldestKey = k
			}
		}
		if oldestKey != "" {
			close(h.states[oldestKey].stop)
			delete(h.states, oldestKey)
		}
	}
	bin := 0.0
	if price > 0 {
		bin = NiceBin(price)
	}
	st := &heatState{
		symbol:       symbol,
		stop:         make(chan struct{}),
		lastUsed:     time.Now().UnixMilli(),
		bin:          bin,
		minutes:      make(map[int64]map[int]heatCell),
		k1:           make(map[int64]Candle),
		needBackfill: true,
		startedAtMs:  time.Now().UnixMilli(),
	}
	h.states[symbol] = st
	go h.depthLoop(st)
	go h.klineLoop(st)
	return st
}

func (h *HeatStore) depthLoop(st *heatState) {
	h.sampleDepth(st)
	ticker := time.NewTicker(heatSampleInterval)
	defer ticker.Stop()
	for {
		select {
		case <-st.stop:
			return
		case <-ticker.C:
			h.sampleDepth(st)
		}
	}
}

func parseDepthLevels(rows []any) [][2]float64 {
	out := make([][2]float64, 0, len(rows))
	for _, r := range rows {
		pair := arrVal(r)
		if len(pair) < 2 {
			continue
		}
		p := floatOr0(pair[0])
		q := floatOr0(pair[1])
		if p > 0 && q >= 0 {
			out = append(out, [2]float64{p, q})
		}
	}
	return out
}

func (h *HeatStore) sampleDepth(st *heatState) {
	ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
	defer cancel()
	q := url.Values{"symbol": {st.symbol}, "limit": {"1000"}}
	v, err := h.svc.getJSONAny(ctx, h.svc.fapiBase, "/fapi/v1/depth", q)
	if err != nil {
		st.mu.Lock()
		st.err = "挂单数据取不到：" + err.Error()
		st.mu.Unlock()
		return
	}
	m := mapVal(v)
	if m == nil {
		return
	}
	bids := parseDepthLevels(arrVal(m["bids"]))
	asks := parseDepthLevels(arrVal(m["asks"]))
	if len(bids) == 0 || len(asks) == 0 {
		return
	}
	st.mu.Lock()
	defer st.mu.Unlock()
	if st.bin <= 0 {
		st.bin = NiceBin((bids[0][0] + asks[0][0]) / 2)
		if st.bin <= 0 {
			st.bin = 1
		}
	}
	b := st.bin
	// 最外层格子只覆盖了部分档位，丢弃以免低估挂单量（与上游算法一致）。
	first := binFloor(bids[len(bids)-1][0], b) + 1
	last := binFloor(asks[len(asks)-1][0], b) - 1
	if last < first {
		return
	}
	bidQ := make(map[int]float64)
	askQ := make(map[int]float64)
	for _, lv := range bids {
		if lv[1] > 0 {
			bidQ[binFloor(lv[0], b)] += lv[1]
		}
	}
	for _, lv := range asks {
		if lv[1] > 0 {
			askQ[binFloor(lv[0], b)] += lv[1]
		}
	}
	minute := time.Now().Unix() / 60 * 60
	row := st.minutes[minute]
	if row == nil {
		row = make(map[int]heatCell)
		st.minutes[minute] = row
	}
	for i := first; i <= last; i++ {
		cell := row[i]
		cell[0] += bidQ[i]
		cell[1] += askQ[i]
		cell[2]++
		row[i] = cell
	}
	st.lastDepth = &HeatDepth{T: time.Now().Unix(), Low: bids[len(bids)-1][0], High: asks[len(asks)-1][0]}
	st.err = ""
}

func (h *HeatStore) klineLoop(st *heatState) {
	for {
		st.mu.Lock()
		need := st.needBackfill
		st.mu.Unlock()
		if need {
			h.backfill1m(st)
		} else {
			h.refresh1m(st)
		}
		select {
		case <-st.stop:
			return
		case <-time.After(heatKlineInterval):
		}
	}
}

func (h *HeatStore) backfill1m(st *heatState) {
	want := vpHours * 60
	got := make(map[int64]Candle)
	endMs := int64(0)
	nowMs := time.Now().UnixMilli()
	for iter := 0; iter < 6 && len(got) < want; iter++ {
		ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		raw, err := h.svc.fetchKlinesRaw(ctx, st.symbol, "1m", 1500, endMs)
		cancel()
		if err != nil {
			st.mu.Lock()
			st.err = "成交量数据取不到：" + err.Error()
			st.mu.Unlock()
			return
		}
		if len(raw) == 0 {
			break
		}
		closed, _ := decodeKlines(raw, 0, nowMs)
		for _, b := range closed {
			got[b.T] = b
		}
		endMs = int64Val(raw[0][0]) - 1
		if len(raw) < 1500 {
			break
		}
	}
	st.mu.Lock()
	for t, b := range got {
		st.k1[t] = b
	}
	if len(got) > 0 {
		st.needBackfill = false
		st.err = ""
	}
	st.mu.Unlock()
}

func (h *HeatStore) refresh1m(st *heatState) {
	st.mu.Lock()
	newest := int64(0)
	for t := range st.k1 {
		if t > newest {
			newest = t
		}
	}
	st.mu.Unlock()
	nowSec := time.Now().Unix()
	gap := 5
	if newest > 0 {
		gap = int((nowSec-newest)/60) + 2
	}
	if gap < 5 {
		gap = 5
	}
	if gap > 1000 {
		gap = 1000
	}
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	raw, err := h.svc.fetchKlinesRaw(ctx, st.symbol, "1m", gap, 0)
	cancel()
	if err != nil {
		st.mu.Lock()
		st.err = "成交量数据取不到：" + err.Error()
		st.mu.Unlock()
		return
	}
	closed, _ := decodeKlines(raw, 0, time.Now().UnixMilli())
	cutBar := nowSec - int64(vpHours*3600) - 120
	cutHeat := nowSec - int64(heatKeep/time.Second)
	cutMin := cutHeat / 60 * 60
	st.mu.Lock()
	for _, b := range closed {
		st.k1[b.T] = b
	}
	for t := range st.k1 {
		if t < cutBar {
			delete(st.k1, t)
		}
	}
	for m := range st.minutes {
		if m < cutMin {
			delete(st.minutes, m)
		}
	}
	st.mu.Unlock()
}

// GetHeat 返回最近 windowMinutes 的挂单热力图列与 72h 成交量分布。
func (s *Service) GetHeat(ctx context.Context, symbol string, columnSec, windowMinutes int) (*HeatPayload, error) {
	sym, err := NormalizeSymbol(symbol)
	if err != nil {
		return nil, err
	}
	if columnSec <= 0 {
		columnSec = 60
	}
	if columnSec < 30 {
		columnSec = 30
	}
	if columnSec > 3600 {
		columnSec = 3600
	}
	if windowMinutes <= 0 {
		windowMinutes = 120
	}
	if windowMinutes > 480 {
		windowMinutes = 480
	}
	price := 0.0
	if p, err := s.GetPrice(ctx, sym); err == nil {
		price = p
	}
	st := s.heat.ensure(sym, price)
	now := time.Now()
	nowSec := now.Unix()
	since := nowSec - int64(windowMinutes*60)

	st.mu.Lock()
	bin := st.bin
	started := st.startedAtMs
	errText := st.err
	var lastDepth *HeatDepth
	if st.lastDepth != nil {
		d := *st.lastDepth
		lastDepth = &d
	}
	agg := make(map[int64]map[int]heatCell)
	for m, row := range st.minutes {
		if m < since {
			continue
		}
		cs := m / int64(columnSec) * int64(columnSec)
		tgt := agg[cs]
		if tgt == nil {
			tgt = make(map[int]heatCell)
			agg[cs] = tgt
		}
		for i, cell := range row {
			t := tgt[i]
			t[0] += cell[0]
			t[1] += cell[1]
			t[2] += cell[2]
			tgt[i] = t
		}
	}
	bars := make([]Candle, 0, len(st.k1))
	cut := nowSec - int64(vpHours*3600)
	for t, b := range st.k1 {
		if t >= cut {
			bars = append(bars, b)
		}
	}
	st.mu.Unlock()

	sort.Slice(bars, func(i, j int) bool { return bars[i].T < bars[j].T })
	profile := BuildVolumeProfile(bars, bin, vpHours)
	if bin <= 0 && profile != nil {
		bin = profile.Bin
	}
	keys := make([]int64, 0, len(agg))
	for cs := range agg {
		keys = append(keys, cs)
	}
	sort.Slice(keys, func(i, j int) bool { return keys[i] < keys[j] })
	columns := make([]HeatColumn, 0, len(keys))
	for _, cs := range keys {
		row := agg[cs]
		idxs := make([]int, 0, len(row))
		for i := range row {
			idxs = append(idxs, i)
		}
		sort.Ints(idxs)
		cells := make([][2]float64, 0, len(idxs))
		for _, i := range idxs {
			cell := row[i]
			if cell[2] <= 0 {
				continue
			}
			bAvg := cell[0] / cell[2]
			aAvg := cell[1] / cell[2]
			tot := bAvg + aAvg
			if tot <= 0 {
				continue
			}
			signed := math.Round(tot*1000) / 1000
			if bAvg < aAvg {
				signed = -signed
			}
			cells = append(cells, [2]float64{float64(i), signed})
		}
		if len(cells) > 0 {
			columns = append(columns, HeatColumn{T: cs, Cells: cells})
		}
	}
	return &HeatPayload{
		Symbol:        sym,
		Bin:           bin,
		ColumnSec:     columnSec,
		WindowMinutes: windowMinutes,
		StartedAtMs:   started,
		LastDepth:     lastDepth,
		Error:         errText,
		Columns:       columns,
		Profile:       profile,
		ObservedAtMs:  now.UnixMilli(),
	}, nil
}
