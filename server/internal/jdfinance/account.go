package jdfinance

import (
	"context"
	"encoding/json"
	"math"
	"strings"
	"time"
)

// Profile 用户基础信息（来自资产汇总接口与商品信息接口）。
type Profile struct {
	Jrid        string `json:"jrid"`         // 京东账号标识（如 jd_xxxx），非密码类信息
	GoldAccount string `json:"gold_account"` // 积存金账户号
	ProductSku  string `json:"product_sku"`  // 标的代码
	ProductName string `json:"product_name"` // 标的名（如「民生积存金」）
}

// Assets 账户资产汇总。
type Assets struct {
	TotalGram          float64 `json:"total_gram"`           // 累计持仓克重
	AvailableGram      float64 `json:"available_gram"`       // 可用克重
	FrozenGram         float64 `json:"frozen_gram"`          // 冻结克重
	AvgCostPrice       float64 `json:"avg_cost_price"`       // 持仓成本均价
	TotalBuyGram       float64 `json:"total_buy_gram"`       // 累计买入克重
	TotalBuyAmount     float64 `json:"total_buy_amount"`     // 累计买入金额
	TotalSellGram      float64 `json:"total_sell_gram"`      // 累计卖出克重
	TotalSellAmount    float64 `json:"total_sell_amount"`    // 累计卖出金额
	TotalIncome        float64 `json:"total_income"`         // 累计收益
	TotalInterestGram  float64 `json:"total_interest_gram"`  // 累计利息克重
	BuyUnConfirmGram   float64 `json:"buy_unconfirm_gram"`   // 待确认买入克重
	BuyUnConfirmAmount float64 `json:"buy_unconfirm_amount"` // 待确认买入金额
	CreateTime         int64   `json:"create_time"`          // 开户时间（毫秒）
	LastUpdate         int64   `json:"last_update"`          // 上游最后更新时间（毫秒）
}

// Price 实时金价。
type Price struct {
	BuyPrice       float64 `json:"buy_price"`
	SellPrice      float64 `json:"sell_price"`
	YesterdayPrice float64 `json:"yesterday_price"`
	UpDownAmount   float64 `json:"up_down_amount"`
	UpDownRate     string  `json:"up_down_rate"`
	Time           int64   `json:"time"`
}

// Holding 单笔持仓。
type Holding struct {
	OrderID string `json:"order_id"`
	// OrderType 上游订单类型：1=普通买入，3=定期/计划攒金，5=赠送。
	OrderType string  `json:"order_type,omitempty"`
	BuyPrice  float64 `json:"buy_price"`
	// Gram 当前剩余克重（对应上游 totalGram）；部分赎回后小于 OrderGram。
	Gram float64 `json:"gram"`
	// OrderGram 该笔原始买入克重（上游 orderGram），仅用于对照，不参与持仓合计。
	OrderGram     float64 `json:"order_gram,omitempty"`
	AvailableGram float64 `json:"available_gram"`
	HoldDays      string  `json:"hold_days"`
	CreateTime    string  `json:"create_time"`
	CumulativePnL float64 `json:"cumulative_pnl"`
}

// Snapshot 一次拉取得到的账户全量快照。
type Snapshot struct {
	Profile
	Assets   Assets    `json:"assets"`
	Price    Price     `json:"price"`
	Holdings []Holding `json:"holdings"`
	// Trades 最近成交（买入/卖出逐笔）。持仓接口不返回整笔卖完的订单，
	// 卖出流水只能从交易记录接口取，故单独列出。
	Trades []Trade `json:"trades,omitempty"`
	// 由最新价与持仓成本推算的市值 / 浮动盈亏（仅展示，不构成交易建议）
	MarketValue     float64  `json:"market_value"`
	FloatingPnL     float64  `json:"floating_pnl"`
	FloatingPnLRate float64  `json:"floating_pnl_rate"`
	Warnings        []string `json:"warnings,omitempty"`
	FetchedAt       int64    `json:"fetched_at"`
}

// 上游接口路径（均来自抓包样本）。
const (
	pathHoldingStat = "/gw2/generic/hj/h5/m/getHoldingStat"
	pathAssetList   = "/gw2/generic/CfGoldWeb/h5/m/cfQuerySingleAssetList"
	pathLatestPrice = "/gw2/generic/hj/h5/m/cfGetLatestPriceInfo"
	pathIndexData   = "/gw2/generic/jrm/newh5/m/indexData"
	// pathUserMobile 登录态对应的京东账号手机号（脱敏返回，如 132****7758）。
	pathUserMobile = "/gw2/generic/hj/h5/m/getUserMobile"
)

// Mobile 读取当前登录态对应的京东账号手机号（上游已脱敏）。
//
// 用途：登录态有效但账号没开通积存金时，用它告诉用户「现在是哪个账号」，
// 避免把「登录错账号」误判成「登录失败」。取不到就返回空串，不影响主流程。
func (c *Client) Mobile(ctx context.Context, cookie string) string {
	raw, err := c.call(ctx, cookie, pathUserMobile, map[string]any{"productSku": c.productSku}, "账号手机号")
	if err != nil {
		return ""
	}
	wrapper := decodeObject(raw)
	if v := str(wrapper, "datas"); v != "" {
		return v
	}
	return str(obj(wrapper, "data"), "datas")
}

// accountNotOpened 判断上游失败是否为「该京东账号没有积存金账户」。
//
// 上游实证：errorCode=100000 + errorMessage=账户信息不存在或未开户找不到记录；
// isOpenAcc 则直接返回 datas=0。这类失败与凭证本身无关，不能当成 "凭证失效"。
func accountNotOpened(code, msg string) bool {
	if code == "100000" {
		return true
	}
	for _, kw := range []string{"未开户", "账户信息不存在", "开户", "找不到记录"} {
		if strings.Contains(msg, kw) {
			return true
		}
	}
	return false
}

// Fetch 拉取账户全量数据。
//
// 资产汇总（含账号标识）作为凭证有效性探针：它失败即整次失败，
// 持仓明细 / 金价 / 标的信息属于增强数据，失败时降级为 warning，
// 保证「凭证可用即能读到账户」这一主路径不被次要接口抖动打断。
func (c *Client) Fetch(ctx context.Context, cookie string) (*Snapshot, error) {
	snap, err := c.fetchStat(ctx, cookie)
	if err != nil {
		return nil, err
	}

	// 持仓明细
	if holdings, err := c.fetchHoldings(ctx, cookie); err != nil {
		if IsCredentialError(err) {
			return nil, err
		}
		snap.Warnings = append(snap.Warnings, "持仓明细获取失败："+err.Error())
	} else {
		snap.Holdings = holdings
	}

	// 交易流水（买入/卖出逐笔，含整笔卖完的卖出记录）
	if trades, err := c.fetchTrades(ctx, cookie, tradeFetchPages); err != nil {
		if IsCredentialError(err) {
			return nil, err
		}
		snap.Warnings = append(snap.Warnings, "交易流水获取失败："+err.Error())
	} else {
		snap.Trades = trades
	}

	// 实时金价
	if price, err := c.fetchPrice(ctx, cookie); err != nil {
		if IsCredentialError(err) {
			return nil, err
		}
		snap.Warnings = append(snap.Warnings, "实时金价获取失败："+err.Error())
	} else {
		snap.Price = price
	}

	// 标的名（商品信息）
	if name, err := c.fetchProductName(ctx, cookie); err == nil {
		snap.ProductName = name
	} else if !IsCredentialError(err) {
		snap.Warnings = append(snap.Warnings, "标的信息获取失败："+err.Error())
	}

	snap.computeValuation()
	return snap, nil
}

// Summary 只拉资产汇总与基础信息（1 次请求），供量化分析等轻量场景复用。
// 不含持仓明细与实时金价，调用方自行决定是否需要补充。
func (c *Client) Summary(ctx context.Context, cookie string) (*Snapshot, error) {
	return c.fetchStat(ctx, cookie)
}

// jridKeys 账号标识的候选键名，兼容上游字段改名。
var jridKeys = []string{"jrid", "jrId", "jrIdStr", "userPin", "userId"}

// fetchStat 拉资产汇总，同时充当凭证有效性探针。
func (c *Client) fetchStat(ctx context.Context, cookie string) (*Snapshot, error) {
	if err := ValidateCookie(cookie); err != nil {
		return nil, err
	}
	snap := &Snapshot{FetchedAt: time.Now().UnixMilli()}

	// 请求参数严格对齐抓包（jd/[2505]）：资产汇总只传 productSku，不带 eid；
	// 只有金价接口（[2507]）才带 eid。
	raw, err := c.call(ctx, cookie, pathHoldingStat, map[string]any{"productSku": c.productSku}, "账户资产")
	if err != nil {
		return nil, err
	}
	wrapper := decodeObject(raw)
	// 抓包实证的 getHoldingStat 结构（jd/[2505] 样本）：
	//   resultData = { datas: { jrid, goldAccount, totalGram, ... }, requestSucc: true, status: "..." }
	// 它既没有 code/message/data 包裹层，账号字段还埋在 datas 下，
	// 这就是「永远取不到 jrid」的真正原因。
	// 少数同类接口是 { code, message, data }，两种形态都兼容。
	if wrapper == nil {
		return nil, upstreamError("京东金融「账户资产」响应格式异常")
	}
	if v, ok := wrapper["requestSucc"].(bool); ok && !v {
		// 上游把原因放在 errorMessage / errorCode（实证：{"errorCode":"100000",
		// "errorMessage":"账户信息不存在或未开户找不到记录","status":"FAIL"}），
		// 只读 status 会退化成「FAIL」这种无法排查的文案。
		errMsg := firstStr(wrapper, "errorMessage", "statusText", "status", "resultMsg", "message")
		errCode := firstStr(wrapper, "errorCode")
		if errMsg == "" {
			errMsg = "上游未给出原因"
		}
		// 登录态有效但该账号没开积存金：单独归类，并回填当前登录的手机号，
		// 让用户能一眼看出「登错账号」而不是「登录失败」。
		if accountNotOpened(errCode, errMsg) {
			hint := "当前登录的京东账号尚未开通积存金"
			if mobile := c.Mobile(ctx, cookie); mobile != "" {
				hint = "当前登录的京东账号（" + mobile + "）尚未开通积存金"
			}
			return nil, &Error{
				Status:  400,
				Code:    CodeAccountNotOpened,
				Message: hint + "，请换用已开通积存金的账号登录（上游：" + errMsg + "）",
			}
		}
		if looksLikeAuthFailure(errMsg) {
			return nil, credentialError("京东金融凭证已失效：" + errMsg)
		}
		detail := errMsg
		if errCode != "" {
			detail += "（code=" + errCode + "）"
		}
		return nil, upstreamError("京东金融「账户资产」未成功（requestSucc=false）：" + detail)
	}
	if code := str(wrapper, "code"); code != "" && code != "00000000" {
		msg := str(wrapper, "message")
		if msg == "" {
			msg = code
		}
		if looksLikeAuthFailure(msg) {
			return nil, credentialError("京东金融凭证已失效：" + msg)
		}
		return nil, upstreamError("京东金融「账户资产」返回异常：" + msg)
	}
	stat := obj(wrapper, "datas") // getHoldingStat 实际形态
	if stat == nil {
		stat = obj(wrapper, "data") // {code,message,data} 形态
	}
	if stat == nil {
		// 兼容 resultData 直接就是资产对象的响应格式。
		stat = wrapper
	}
	// 账号标识不一定在最外层：有的响应把账户信息放在 data.account / data.userInfo /
	// data.list[0] 下。把嵌套的标量字段摊平后再读，兼容任意包裹深度。
	stat = mergeObjects(stat)
	jrid := firstStr(stat, jridKeys...)
	if jrid == "" {
		// 兜底通道：indexData 的 datas.goldStockStat 同样带全量资产与 jrid
		// （抓包 jd/[2408] 证实）。getHoldingStat 结构变化时用它顶上，避免整个功能瘫掉。
		if alt, altErr := c.statFromIndex(ctx, cookie); altErr == nil {
			return alt, nil
		}
		// 附上嵌套键路径（不含值），便于下一次直接看出字段漂移，不必再抓包。
		return nil, credentialError("京东金融未返回账户标识（jrid）：Cookie 可能已失效、该账号未开通积存金、" +
			"或上游字段已调整。响应字段路径：" + deepPaths(wrapper, 3))
	}

	applyStat(snap, stat, jrid, c.productSku)
	return snap, nil
}

// applyStat 把摊平后的资产对象写进快照。
func applyStat(snap *Snapshot, stat map[string]any, jrid, defaultSku string) {
	snap.Profile = Profile{
		Jrid:        jrid,
		GoldAccount: str(stat, "goldAccount"),
		ProductSku:  fallbackSku(str(stat, "productSku"), defaultSku),
	}
	snap.Assets = Assets{
		TotalGram:          num(stat, "totalGram"),
		AvailableGram:      num(stat, "availableGram"),
		FrozenGram:         num(stat, "frozenGram"),
		AvgCostPrice:       num(stat, "avgCostPrice"),
		TotalBuyGram:       num(stat, "totalBuyGram"),
		TotalBuyAmount:     num(stat, "totalBuyAmount"),
		TotalSellGram:      num(stat, "totalSellGram"),
		TotalSellAmount:    num(stat, "totalSellAmount"),
		TotalIncome:        num(stat, "totalIncome"),
		TotalInterestGram:  num(stat, "totalInterestGram"),
		BuyUnConfirmGram:   num(stat, "buyUnConfirmGram"),
		BuyUnConfirmAmount: num(stat, "buyUnConfirmAmount"),
		CreateTime:         uptime(stat, "createTime"),
		LastUpdate:         uptime(stat, "lastUpdate"),
	}
}

// statFromIndex 备用资产汇总：走 indexData，从 datas.goldStockStat 取资产，
// 缺 jrid 时再看 datas.accInfoRes。结构与 getHoldingStat 的 datas 完全一致。
func (c *Client) statFromIndex(ctx context.Context, cookie string) (*Snapshot, error) {
	raw, err := c.call(ctx, cookie, pathIndexData, nil, "标的资讯")
	if err != nil {
		return nil, err
	}
	wrapper := decodeObject(raw)
	if wrapper == nil {
		return nil, upstreamError("京东金融「标的资讯」响应格式异常")
	}
	datas := obj(wrapper, "datas")
	if datas == nil {
		return nil, upstreamError("京东金融「标的资讯」未返回数据")
	}
	stat := obj(datas, "goldStockStat")
	if stat == nil {
		stat = datas
	}
	stat = mergeObjects(stat)
	jrid := firstStr(stat, jridKeys...)
	if jrid == "" {
		if acc := obj(datas, "accInfoRes"); acc != nil {
			jrid = firstStr(acc, jridKeys...)
		}
	}
	if jrid == "" {
		return nil, upstreamError("京东金融「标的资讯」未返回账户标识")
	}
	snap := &Snapshot{FetchedAt: time.Now().UnixMilli()}
	applyStat(snap, stat, jrid, c.productSku)
	return snap, nil
}

// Verify 仅验证凭证是否可用（不拉全量数据）。
func (c *Client) Verify(ctx context.Context, cookie string) (*Snapshot, error) {
	return c.Fetch(ctx, cookie)
}

// fetchHoldings 持仓明细（自动翻页，直到取满 totalCount）。
//
// 字段口径（抓包实证）：
//   - orderGram  = 该笔原始买入克重
//   - totalGram  = 当前剩余克重（部分赎回后小于 orderGram，如 orderGram=5、totalGram=2）
//   - availableGram = 可用克重（冻结时小于 totalGram）
//
// 因此持仓克重取 totalGram；orderGram 只作缺失时的回退，否则会把已卖出的部分重复计入。
func (c *Client) fetchHoldings(ctx context.Context, cookie string) ([]Holding, error) {
	const pageSize = 50
	const maxPages = 10 // 500 笔上限，防御上游 totalCount 异常导致死循环

	out := make([]Holding, 0, pageSize)
	total := -1
	for page := 1; page <= maxPages; page++ {
		raw, err := c.call(ctx, cookie, pathAssetList, map[string]any{
			"sortType":   "0",
			"sortOrder":  "0",
			"productSku": c.productSku,
			"pageIndex":  page,
			"pageSize":   pageSize,
			"queryTime":  "",
		}, "持仓明细")
		if err != nil {
			return nil, err
		}
		wrapper := decodeObject(raw)
		if code := str(wrapper, "code"); code != "" && code != "00000000" {
			msg := str(wrapper, "message")
			if msg == "" {
				msg = code
			}
			if looksLikeAuthFailure(msg) {
				return nil, credentialError("京东金融凭证已失效：" + msg)
			}
			return nil, upstreamError("京东金融「持仓明细」返回异常：" + msg)
		}
		data := obj(wrapper, "data")
		if data == nil {
			break
		}
		if v := intOf(data, "totalCount"); v > 0 {
			total = v
		}
		items := list(data, "holdingList")
		for _, it := range items {
			m, ok := it.(map[string]any)
			if !ok {
				continue
			}
			gram := num(m, "totalGram")
			if gram <= 0 && m["totalGram"] == nil {
				gram = num(m, "orderGram")
			}
			out = append(out, Holding{
				OrderID:       str(m, "orderId"),
				OrderType:     str(m, "orderType"),
				BuyPrice:      num(m, "buyPrice"),
				Gram:          gram,
				OrderGram:     num(m, "orderGram"),
				AvailableGram: num(m, "availableGram"),
				HoldDays:      str(m, "holdDays"),
				CreateTime:    str(m, "createTime"),
				CumulativePnL: num(m, "cumulativePAndL"),
			})
		}
		if len(items) == 0 {
			break
		}
		if total >= 0 && len(out) >= total {
			break
		}
		if total < 0 && len(items) < pageSize {
			break
		}
	}
	return out, nil
}

// LatestPrice 拉取京东积存金实时报价（公开给监控等后台任务复用）。
func (c *Client) LatestPrice(ctx context.Context, cookie string) (Price, error) {
	return c.fetchPrice(ctx, cookie)
}

// fetchPrice 实时金价。上游要求携带 eid（设备指纹），它本身就是 Cookie 的一部分，
// 因此从用户填写的 Cookie 中提取，不额外硬编码。
func (c *Client) fetchPrice(ctx context.Context, cookie string) (Price, error) {
	reqData := map[string]any{"productSku": c.productSku}
	if eid := cookieValue(cookie, "3AB9D23F7A4B3C9B"); eid != "" {
		reqData["eid"] = eid
	}
	raw, err := c.call(ctx, cookie, pathLatestPrice, reqData, "实时金价")
	if err != nil {
		return Price{}, err
	}
	wrapper := decodeObject(raw)
	if code := str(wrapper, "code"); code != "" && code != "00000000" {
		msg := str(wrapper, "message")
		if msg == "" {
			msg = code
		}
		if looksLikeAuthFailure(msg) {
			return Price{}, credentialError("京东金融凭证已失效：" + msg)
		}
		return Price{}, upstreamError("京东金融「实时金价」返回异常：" + msg)
	}
	data := obj(wrapper, "data")
	if data == nil {
		return Price{}, upstreamError("京东金融「实时金价」响应格式异常")
	}
	return Price{
		BuyPrice:       num(data, "buyPrice"),
		SellPrice:      num(data, "sellPrice"),
		YesterdayPrice: num(data, "yesterdayPrice"),
		UpDownAmount:   num(data, "upAndDownAmt"),
		UpDownRate:     str(data, "upAndDownRate"),
		Time:           uptime(data, "time"),
	}, nil
}

// fetchProductName 标的名称（indexData 接口）。
func (c *Client) fetchProductName(ctx context.Context, cookie string) (string, error) {
	raw, err := c.call(ctx, cookie, pathIndexData, nil, "标的资讯")
	if err != nil {
		return "", err
	}
	top := decodeObject(raw)
	datas := obj(top, "datas")
	info := obj(datas, "goldProductInfo")
	name := str(info, "productName")
	if name == "" {
		return "", upstreamError("京东金融「标的资讯」未返回标的名")
	}
	return name, nil
}

// computeValuation 用最新价推算市值与浮动盈亏。
func (s *Snapshot) computeValuation() {
	price := s.Price.SellPrice
	if price <= 0 {
		price = s.Price.BuyPrice
	}
	if s.Assets.TotalGram <= 0 || price <= 0 {
		return
	}
	s.MarketValue = round2(s.Assets.TotalGram * price)
	cost := s.Assets.TotalGram * s.Assets.AvgCostPrice
	if cost > 0 {
		s.FloatingPnL = round2(s.MarketValue - cost)
		s.FloatingPnLRate = round2(s.FloatingPnL / cost * 100)
	}
}

func round2(v float64) float64 {
	return math.Round(v*100) / 100
}

func fallbackSku(sku, def string) string {
	if sku == "" {
		return def
	}
	return sku
}

// decodeObject 把 resultData 解析为对象；格式不符时返回 nil。
func decodeObject(raw json.RawMessage) map[string]any {
	if len(raw) == 0 || string(raw) == "null" {
		return nil
	}
	var m map[string]any
	if err := json.Unmarshal(raw, &m); err != nil {
		return nil
	}
	return m
}
