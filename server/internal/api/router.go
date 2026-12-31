package api

import (
	"context"
	"encoding/json"
	"fmt"
	"log"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"time"

	"stickykee/server/internal/auth"
	"stickykee/server/internal/call"
	"stickykee/server/internal/diag"
	"stickykee/server/internal/ha"
	"stickykee/server/internal/hub"
	"stickykee/server/internal/market"
	"stickykee/server/internal/secure"
	"stickykee/server/internal/store"

	"github.com/go-chi/chi/v5"
	"github.com/go-chi/chi/v5/middleware"

	"stickykee/server/internal/api/handler"
	"stickykee/server/internal/icons"
)

// Router 组装全部 HTTP 路由。uploadDir 为聊天图片存储根目录（空串禁用图片功能）。
func Router(repo *store.InstanceRepo, userRepo *store.UserRepo, userPrefs *store.UserPrefs, msgRepo *store.MessageRepo, logRepo *store.LogRepo, iconRepo *store.IconRepo, invRepo *store.InventoryRepo, finRepo *store.FinanceRepo, bandRepo *store.BandRepo, hb *hub.Hub, manager *ha.Manager, authOpt auth.Option, uploadDir string) http.Handler {
	r := chi.NewRouter()
	r.Use(middleware.RequestID)
	r.Use(middleware.RealIP)
	// 日志格式化器做了 token 脱敏：WebSocket 无法带 Header，会话 token 只能走 query，
	// chi 默认 Logger 会把完整 RequestURI（含 ?token=...）写进日志，等于把登录令牌
	// 落到容器 stdout 与反向代理访问日志里。这里对 token / secret / key 等敏感参数打码，其余格式不变。
	r.Use(middleware.RequestLogger(redactingLogFormatter{
		inner: &middleware.DefaultLogFormatter{Logger: log.New(os.Stdout, "", log.LstdFlags)},
	}))
	r.Use(middleware.Recoverer)
	// 诊断开关：无会话时仅为一次原子判断，不做任何日志记录。
	r.Use(diagRecorder)
	// /ws 是常驻长连接，不能套 60s 超时（见 timeoutExceptWS）。
	r.Use(timeoutExceptWS(60 * time.Second))

	// 传输压缩：实体全量 JSON 体积最大，gzip 后通常只剩两三成，首屏收益最明显。
	// 放在 etagJSON 之外层，先算好 ETag / 再压缩输出；图片与 WebSocket 升级不受影响。
	r.Use(middleware.Compress(5, "application/json", "text/plain", "text/html", "text/css", "application/javascript", "image/svg+xml"))
	// 条件请求：GET JSON 命中 If-None-Match 时回 304，重复访问不再传正文。
	r.Use(etagJSON)

	// 健康探针（跳过鉴权）。healthz 附加 CORS 头：WebView / 本地调试源（http://localhost 源）
	// 需要跨源读取版本号展示；接口无敏感数据。
	health := handler.Health{}
	r.Get("/healthz", handler.PublicCORS(health.Healthz))
	r.Get("/readyz", health.Readyz)

	// 结构图标资源（公开：静态资源、浏览器 <img> 无法携带鉴权头）。
	// 列表：/api/v1/icons 与 /api/v1/icons/；单图标：/api/v1/icons/{name}.svg
	r.Get("/api/v1/icons", http.HandlerFunc(icons.ListHandler))
	r.Get("/api/v1/icons/", http.HandlerFunc(icons.ListHandler))
	r.Get("/api/v1/icons/{name}", http.HandlerFunc(icons.Handler))

	// 聊天图片（公开读取：同 <img> 鉴权限制；安全性依赖上传时生成的
	// 128-bit 随机文件名不可枚举，读取路径限定在 uploads 目录内防穿越）。
	// 会话密钥存储（进程内存）+ ECDH 握手 handler
	keyStore := secure.NewStore()
	cryptoHandler, err := handler.NewCrypto(keyStore)
	if err != nil {
		panic(err)
	}

	im := handler.NewIm(msgRepo, userPrefs, userRepo, hb, keyStore, manager, uploadDir, authOpt.Authenticate)
	r.Get("/api/v1/im-files/", im.ImageFiles)
	r.Get("/api/v1/im-files/*", im.ImageFiles)

	// 资源 handlers
	authHandler := handler.NewAuth(userRepo, userPrefs)
	instances := handler.NewInstances(repo, manager, hb)
	entities := handler.NewEntities(manager, userPrefs)
	services := handler.NewServices(manager)
	// 服务器虚拟设备：生日 / 记账 / 库存 / 计划等后端发布的实体统一注册到同一台
	// HA 设备（同一条 mobile_app webhook），避免各模块各自注册互相轮换 webhook。
	serverDev := handler.NewServerDevice(repo, userPrefs)
	// 账号级生日（存取 + HA 传感器同步）：prefs 写入回调与管理员接口都依赖它
	birthdays := handler.NewBirthdays(manager, repo, userPrefs, userRepo, serverDev)
	prefs := handler.NewPrefs(repo, userPrefs, manager, hb, birthdays)
	// 静态数据加密密钥环：AI api_key 与平台 Cookie 共用同一把 AES-256-GCM 密钥，
	// 数据库里不出现明文凭据。装载失败时相关写入会明确报错，绝不退化为明文存储。
	vault, vaultErr := secure.LoadOrCreateKeyring()
	if vaultErr != nil {
		log.Printf("[secure] 静态数据加密密钥装载失败，AI API Key / 京东金融凭据保存将被拒绝: %v", vaultErr)
	} else {
		log.Printf("[secure] 静态数据加密已启用（密钥来源: %s）", vault.Source())
	}
	prefs.SetVault(vault)
	userPrefs.SetVault(vault) // ha_token 等凭据类偏好键在 Get/Set 内部透明加解密
	ai := handler.NewAI(userPrefs, repo, vault)
	// 微信测试号模板消息推送：配置存全局 prefs（secret / 推送密钥加密落库）。
	// 对外 /wxsend 兼容外部脚本直接调用（直接带 appid/secret 或使用服务端配置 + 密钥/管理员令牌），
	// /detail 为消息详情页（公开：微信内打开链接不带登录态，消息 ID 为随机串不可枚举）。
	wxPush := handler.NewWeChatPush(repo, vault, authOpt)
	// 统一通知渠道：微信（复用 wxPush 配置）/ 企业微信 / 钉钉 / QQ / 邮件，
	// 同时承担 HA persistent_notification 新增事件的转发（渠道开关在设置页控制）。
	notifySvc := handler.NewNotifyService(repo, vault, wxPush)
	if manager != nil {
		manager.SetNotificationHook(notifySvc.ForwardHA)
	}
	r.Get("/wxsend", wxPush.WXSend)
	r.Post("/wxsend", wxPush.WXSend)
	r.Get("/detail", wxPush.Detail)
	// 挂单报告后端持久化目录：优先 SN_CACHE_DIR，否则跟随数据目录（uploadDir 的上一级/cache）。
	// 上传目录通常就是 <dataDir>/uploads；为空（未配置数据目录）时退回内存缓存不落盘。
	obCacheDir := strings.TrimSpace(os.Getenv("SN_CACHE_DIR"))
	if obCacheDir == "" && uploadDir != "" {
		obCacheDir = filepath.Join(filepath.Dir(uploadDir), "cache")
	}
	market.ConfigureOrderBookCacheDir(obCacheDir)
	// 实盘看盘：数字资产公开行情代理 + 现有 AI 配置做盘面分析（不涉及下单/仓位）。
	marketSvc := market.NewService()
	marketHandler := handler.NewMarketHandler(marketSvc, ai)
	// 积存金后端智能监控：复用同一套量化决策，全局轮询 HA 实体并在关键节点经 HA 通知提醒。
	goldMonitor := handler.NewGoldMonitor(marketSvc, manager, repo, userRepo, userPrefs)
	goldMonitor.SetWeChatPush(wxPush) // 可选：告警同步推送微信模板消息（配置 notify_monitor 开启）
	goldMonitor.SetNotify(notifySvc)  // 可选：告警同步推送到其它已启用通知渠道
	// AI 诊断：默认关闭；开启后收集日志，到期后台自动生成报告。
	diagnostics := handler.NewDiagnostics(diag.Default(), ai, userRepo)
	diagnostics.StartTicker(context.Background())
	// 运行日志：30 天保留，支持按级别/来源/时间段筛选并交给 AI 分析。
	logsHandler := handler.NewLogs(logRepo, ai, userRepo)
	logsHandler.StartRetention(context.Background())
	users := handler.NewUsers(userRepo, userPrefs, manager, hb)
	// 在线主题商店：目录 / 主题包 / 资源（要求③），资源根目录由 SN_THEME_DIR 指定。
	themes := handler.NewThemes(os.Getenv("SN_THEME_DIR"))
	// 插件中心：主题 / 卡片 / 功能三类插件的统一安装与管理（本地 zip 上传），
	// 安装目录由 SN_PLUGIN_DIR 指定；功能插件的动作由服务端代为执行，
	// 通知 / AI / 只读实体数据复用本进程既有能力，定时任务由后台调度器驱动。
	plugins := handler.NewPlugins(os.Getenv("SN_PLUGIN_DIR"), vault)
	plugins.SetNotify(notifySvc)
	plugins.SetAI(ai)
	plugins.SetHA(manager, repo)
	plugins.StartJobs(context.Background())
	// 语音通话：内存房间 + 事件推送 + 语音帧 WS 中继（8080 媒体中继，不经 P2P）。
	// push 回调供房间超时清理时向全员推送 ended 事件（如无人接听自动结束）。
	callManager := call.NewManager(func(user string, ev map[string]any) {
		if msg, err := json.Marshal(ev); err == nil {
			hb.BroadcastUser(user, msg)
		}
	}, hb.BroadcastUserBinary)
	ws := handler.NewWS(manager, userPrefs, nil, authOpt.Authenticate, callManager.AudioRoute, callManager)
	agg := handler.NewAggregate(manager, userPrefs)
	automation := handler.NewAutomation(manager)
	devices := handler.NewDevices(repo, userPrefs, manager)
	registrations := handler.NewRegisteredEntities(manager, iconRepo)
	sensors := handler.NewSensors(manager, repo, userPrefs)
	band := handler.NewBand(repo, bandRepo, userPrefs, manager, sensors)
	sensors.SetBand(band)
	calendar := handler.NewCalendar(manager)
	// Location 复用 sensors 的 mobile_app 注册与 webhook 探测能力，使
	// device_tracker 实体经官方 update_location 命令自动绑定到注册设备。
	location := handler.NewLocation(manager, sensors)
	media := handler.NewMedia(manager)
	// 库存 / 食品库：本地 SQLite 存储 + HA 总数/临期传感器同步
	inventorySync := handler.NewInventorySync(manager, repo, userRepo, userPrefs, invRepo, serverDev)
	inventory := handler.NewInventory(invRepo, finRepo, repo, inventorySync, ai, uploadDir, authOpt.Authenticate)
	inventory.SetVault(vault) // 解密 barcode_config 中加密落库的第三方凭据
	// 库存图片（公开读取，安全性同聊天图片：128-bit 随机文件名不可枚举 + 目录内路径校验）
	r.Get("/api/v1/inventory-files/", inventory.ImageFiles)
	r.Get("/api/v1/inventory-files/*", inventory.ImageFiles)
	// 账本：本地 SQLite 存储 + HA 收支/预算/资产传感器同步
	financeSync := handler.NewFinanceSync(manager, userRepo, userPrefs, finRepo, serverDev)
	finance := handler.NewFinance(finRepo, repo, financeSync, ai)
	// 平台账户：凭证由用户在设置页自行填写（按账号隔离），保存即校验、即生效。
	// 凭据落库前统一用 AES-256-GCM 加密（复用上方同一密钥环），
	// 密钥不可用时 handler 会拒绝保存，绝不退化为明文存储。
	jdFinance := handler.NewJDFinance(userPrefs, vault)
	jdFinance.SetVaultError(vaultErr)
	// 公开行情（期市速览 / 内外盘价差 / 黄金 ETF）：只用免登录公开数据源，不读用户凭据
	marketData := handler.NewMarketData()
	// 把平台实盘数据接入量化分析链路（看盘量化决策 + 后端积存金监控）：
	// 未配置凭证时该维度自动缺席，原有分析链路不受影响。
	marketHandler.SetJDSource(jdFinance)
	goldMonitor.SetJDSource(jdFinance)
	goldMonitor.SetHub(hb)
	// 量化请求会把「含持仓/成本的输入」回灌给监控器，让后台定时分析与 App 同源。
	marketHandler.SetMonitor(goldMonitor)

	// 语音通话：内存房间 + 信令事件推送（媒体经 /ws 二进制中继，不经 P2P）。
	callHandler := handler.NewCall(callManager, hb, userRepo)

	r.Route("/api/v1", func(r chi.Router) {
		// 认证：status/register/login 公开，me/logout/change-password 需登录。
		r.Route("/auth", func(r chi.Router) {
			r.Get("/status", authHandler.Status)
			r.Post("/register", authHandler.Register)
			r.Post("/login", authHandler.Login)
			r.Group(func(pr chi.Router) {
				pr.Use(auth.Middleware(authOpt))
				pr.Get("/me", authHandler.Me)
				pr.Post("/logout", func(w http.ResponseWriter, r *http.Request) {
					authHandler.Logout(w, r)
					cryptoHandler.Drop(r)
				})
				pr.Post("/change-password", authHandler.ChangePassword)
			})
		})

		// WebSocket：浏览器无法携带 Header，改用 query token 自行鉴权。
		r.Get("/ws", ws.ServeHTTP)

		// 加密：公钥公开下发（公钥本就可公开）；握手需登录，在下方鉴权组内。
		r.Get("/crypto/pubkey", cryptoHandler.PubKey)

		// 系统显示名称 / 图标：公开读取（登录页/启动页展示用）；修改需管理员。
		r.Get("/site-name", prefs.SiteName)
		r.Get("/site-icon", prefs.SiteIcon)

		// 以下接口均要求登录（Group 创建独立子路由，先注册中间件再注册路由）。
		r.Group(func(r chi.Router) {
			r.Use(auth.Middleware(authOpt))
			r.Route("/instances", func(r chi.Router) {
				r.Get("/", instances.List)
				r.Post("/", instances.Create)
				r.Route("/{id}", func(r chi.Router) {
					r.Put("/", instances.Update)
					r.Delete("/", instances.Delete)
					r.Post("/switch", instances.Switch)
					r.Get("/status", instances.Status)
					r.Post("/location", location.Update)
					r.Get("/picture", media.Picture)
					r.Get("/entities", entities.List)
					r.Route("/entities/{entityID}", func(r chi.Router) {
						r.Get("/", entities.Get)
						r.Post("/toggle", entities.Toggle)
					})
					r.Post("/services", services.Call)
					r.Get("/services", services.List)
					r.Get("/scenes", agg.Scenes)
					r.Get("/automations", agg.Automations)
					r.Route("/automations/{entityID}", func(r chi.Router) {
						// 具体路径注册在前，避免被 {action} 通配拦截。
						r.Get("/config", automation.Config)
						r.Put("/", automation.Update)
						r.Delete("/", automation.Delete)
						r.Post("/{action}", agg.AutomationTurn)
					})
					r.Post("/automations", automation.Create)
					r.Get("/history", agg.History)
					r.Get("/history/track", agg.Track)
					r.Get("/statistics", agg.Statistics)
					r.Get("/statistics/sum", agg.SumStatistics)
					r.Get("/logs", agg.Logs)
					r.Get("/calendars", calendar.List)
					r.Get("/calendar/events", calendar.Events)
					r.Post("/calendar/events", calendar.Create)
					r.Delete("/calendar/events", calendar.Delete)
					r.Post("/sensors/report", sensors.Report)
					// 手环数据处理与 HA 集成：持久化（单条/批量、幂等）→ 自动注册/状态同步 → 查询与重试
					r.Route("/band", func(r chi.Router) {
						r.Post("/records", band.Ingest)
						r.Get("/records", band.ListRecords)
						r.Get("/metrics", band.ListMetrics)
						r.Get("/devices", band.ListDevices)
						r.Get("/sync-logs", band.ListSyncLogs)
						r.Get("/definitions", band.Definitions)
						r.Put("/devices/{band_device_id}", band.UpdateDevice)
						r.Post("/devices/{band_device_id}/sync", band.Sync)
					})
					r.Get("/registry/devices", registrations.List)
					r.Put("/registry/entities/{entityID}/icon", registrations.UpdateIcon)
				})
			})
			r.Get("/sensors/definitions", sensors.Definitions)
			r.Get("/prefs", prefs.Get)
			r.Put("/prefs", prefs.Put)
			r.Post("/ai/chat", ai.Chat)
			r.Post("/ai/test", ai.Test)
			// 微信测试号模板消息推送：配置（凭据只回传是否已配置）与管理员发送/测试
			r.Route("/wechat", func(r chi.Router) {
				r.Get("/config", wxPush.Config)
				r.Put("/config", wxPush.UpdateConfig)
				r.Post("/send", wxPush.SendAPI)
				r.Post("/test", wxPush.TestAPI)
			})
			// 统一通知渠道：微信/企业微信/钉钉/QQ/邮件 开关与配置、测试、手动发送
			r.Route("/notify", func(r chi.Router) {
				r.Get("/config", notifySvc.Config)
				r.Put("/config", notifySvc.UpdateConfig)
				r.Post("/send", notifySvc.SendAPI)
				r.Post("/test", notifySvc.TestAPI)
			})
			// 看盘数据与分析（只做行情分析与提醒，不含任何交易执行）
			r.Route("/market", func(r chi.Router) {
				r.Get("/symbols", marketHandler.Symbols)
				r.Get("/bars", marketHandler.Bars)
				r.Get("/state", marketHandler.State)
				r.Get("/price", marketHandler.Price)
				r.Get("/gold/quote", marketHandler.GoldQuote)
				r.Get("/heat", marketHandler.Heat)
				r.Post("/ai/analyze", marketHandler.AIAnalyze)
				r.Get("/ai/status", marketHandler.AIStatus)
				r.Post("/quant/gold", marketHandler.QuantGold)
				// 定时分析快照：后台已算好的最新结论，App 拿它秒开、并按秒级轮询刷新
				r.Get("/quant/gold/snapshot", goldMonitor.QuantSnapshot)
				// 积存金后端监控（全局，不按账号隔离；仅分析提醒，不自动下单）
				r.Get("/monitor", goldMonitor.Status)
				r.Put("/monitor", goldMonitor.Update)
				r.Post("/monitor/refresh", goldMonitor.Refresh)
				r.Post("/monitor/test", goldMonitor.TestNotify)
			})
			// 平台账户：凭证由用户在设置页填写，保存时即时校验；
			// 凭据按账号隔离保存在 user_prefs，接口不回传凭据明文。
			r.Route("/jd", func(r chi.Router) {
				r.Get("/status", jdFinance.Status)
				r.Get("/account", jdFinance.Account)
				r.Get("/trades", jdFinance.Trades)
				r.Get("/history", jdFinance.History)
				// 公开行情：期市速览 + 交易/挂单时段 + 内外盘价差（免登录，不读凭据）
				r.Get("/market", marketData.Overview)
				r.Get("/spread", marketData.Spread)
				// 挂单报告：全市场按价格档的买卖挂单分布（免登录）
				r.Get("/orderbook", marketData.OrderBook)
			r.Put("/config", jdFinance.Save)
			r.Post("/verify", jdFinance.Verify)
			r.Delete("/config", jdFinance.Clear)
		})
		// 创作者中心：把量化分析报告发布为文章。使用独立保存的创作者中心 Cookie
		// （创作者中心 Web/API 域名 登录态，与平台凭据分开）；
		// 正文来自服务端最近一次量化报告，发布前在 Web 端预览确认。
		creatorHandler := handler.NewCreator(userPrefs, vault, goldMonitor, ai)
		r.Route("/creator", func(r chi.Router) {
			r.Get("/status", creatorHandler.Status)
			r.Put("/config", creatorHandler.SaveConfig)
			r.Delete("/config", creatorHandler.ClearConfig)
			r.Post("/preview", creatorHandler.Preview)
			r.Post("/publish", creatorHandler.Publish)
			r.Get("/articles", creatorHandler.Articles)
			// 手机端创作中心：动态 / 视频 / AI 润色与生成
			r.Post("/dynamic", creatorHandler.PublishDynamic)
			r.Post("/video/publish", creatorHandler.PublishVideo)
			r.Post("/ai/compose", creatorHandler.AICompose)
		})
		// 场内黄金 ETF 行情（公开数据源，供量化做积存金 vs ETF 对比）
			r.Get("/market/etf", marketData.ETF)
			// AI 诊断（handler 内部校验管理员）
			r.Post("/diagnostics/start", diagnostics.Start)
			r.Post("/diagnostics/stop", diagnostics.Stop)
			r.Get("/diagnostics/status", diagnostics.Status)
			r.Get("/diagnostics/logs", diagnostics.Logs)
			r.Post("/diagnostics/logs", diagnostics.ClientLogs)
			r.Get("/diagnostics/report", diagnostics.Report)
			// 运行日志（handler 内部校验管理员）
			r.Get("/logs", logsHandler.List)
			r.Get("/logs/analysis", logsHandler.AnalysisStatus)
			r.Post("/logs/analysis", logsHandler.AnalysisStart)
			r.Put("/site-name", prefs.PutSiteName)
			r.Put("/site-icon", prefs.PutSiteIcon)
			r.Put("/site-icon/image", prefs.PutSiteIconImage)

			// App 安装包：需登录（防外链盗刷下载）；前端经 fetch 携带令牌取流保存。
			r.Get("/app/info", handler.AppInfo)
			r.Get("/app/download", handler.AppDownload)
			// 在线主题商店（要求③）：目录、主题包清单、资源。均需登录，与主题商店页一致。
			r.Route("/themes", func(r chi.Router) {
				r.Get("/catalog", themes.Catalog)
				r.Get("/asset", themes.Asset)
				r.Get("/{id}/package", themes.Package)
			})
			// 插件中心：列表 / 上传解析 / 安装 / 启停 / 卸载 / 配置 / 动作。
			// 安装类接口在 handler 内部校验管理员，配置写入同样限管理员。
			r.Route("/plugins", func(r chi.Router) {
				r.Get("/", plugins.List)
				r.Get("/jobs", plugins.JobStatus)
				r.Post("/validate", plugins.Validate)
				r.Post("/install", plugins.Install)
				r.Get("/asset", plugins.Asset)
				r.Post("/{id}/enable", plugins.Enable)
				r.Post("/{id}/disable", plugins.Disable)
				r.Delete("/{id}", plugins.Delete)
				r.Get("/{id}/config", plugins.GetConfig)
				r.Put("/{id}/config", plugins.PutConfig)
				r.Post("/{id}/action/{name}", plugins.Action)
			})
			r.Get("/devices", devices.List)
			r.Post("/devices", devices.Register)
			r.Put("/devices/{device_id}", devices.Rename)
			r.Delete("/devices/{device_id}", devices.Delete)

			// 库存 / 食品库（P1：位置、物品、批次、流水、统计）
			r.Route("/inventory", func(r chi.Router) {
				r.Get("/locations", inventory.ListLocations)
				r.Get("/categories", inventory.ListCategories)
				r.Post("/locations", inventory.CreateLocation)
				r.Put("/locations/{id}", inventory.UpdateLocation)
				r.Delete("/locations/{id}", inventory.DeleteLocation)

				r.Get("/items", inventory.ListItems)
				r.Post("/items", inventory.CreateItem)
				r.Get("/items/{id}", inventory.GetItem)
				r.Put("/items/{id}", inventory.UpdateItem)
				r.Delete("/items/{id}", inventory.DeleteItem)
				r.Post("/items/{id}/image", inventory.UploadItemImage)
				r.Post("/items/{id}/batches", inventory.AddBatch)

				r.Post("/batches/{id}/consume", inventory.ConsumeBatch)
				r.Post("/batches/{id}/discard", inventory.DiscardBatch)
				r.Post("/batches/{id}/move", inventory.MoveBatch)
				r.Post("/batches/{id}/open", inventory.OpenBatch)

				r.Get("/stats", inventory.Stats)
				r.Get("/logs", inventory.Logs)
				r.Post("/stocktake", inventory.Stocktake)
				r.Get("/export", inventory.Export)

				// 购物清单
				r.Get("/shopping-list", inventory.ListShopping)
				r.Post("/shopping-list", inventory.AddShopping)
				r.Put("/shopping-list/{id}", inventory.UpdateShopping)
				r.Post("/shopping-list/{id}/check", inventory.CheckShopping)
				r.Post("/shopping-list/{id}/purchase", inventory.PurchaseShopping)
				r.Delete("/shopping-list/{id}", inventory.DeleteShopping)
				r.Post("/items/{id}/to-shopping", inventory.ItemToShopping)
				r.Post("/items/{id}/consume", inventory.ConsumeItem)

				// 条码与识图
				r.Get("/barcodes/{code}", inventory.GetBarcode)
				r.Get("/barcodes/{code}/product", inventory.LookupBarcodeProduct)
				r.Post("/barcodes", inventory.BindBarcode)
				r.Post("/recognize", inventory.Recognize)
			})

			// 账本（P1：账户、分类、流水、转账、本月概览）
			// 权限：查看类接口要求 finance_view，写操作要求 finance_operate；
			// 管理员恒有全部权限，普通用户默认无权限（须管理员在用户管理中授权）。
			r.Route("/finance", func(r chi.Router) {
				r.Group(func(r chi.Router) {
					r.Use(handler.RequireFinance(userPrefs, false))
					r.Get("/accounts", finance.ListAccounts)
					r.Get("/categories", finance.ListCategories)
					r.Get("/transactions", finance.ListTransactions)
					r.Get("/notes/suggestions", finance.SuggestNotes)
					r.Get("/stats", finance.Stats)
					r.Get("/budgets", finance.ListBudgets)
					r.Get("/trend", finance.Trend)
					r.Get("/export", finance.Export)
					r.Get("/gold/holdings", finance.GoldHoldings)
					r.Get("/reports", finance.ListReports)
					r.Post("/reports/preview", finance.ReportPreview)
					r.Post("/reports/data", finance.ReportDataPreview)
					r.Post("/reports/transactions", finance.ReportTransactionsFilter)
					r.Get("/reports/{id}", finance.GetReport)
					r.Get("/reports/{id}/transactions", finance.ReportTransactions)
					r.Get("/reports/{id}/export", finance.ReportExport)
					r.Get("/recurring", finance.ListRecurring)
				})
				r.Group(func(r chi.Router) {
					r.Use(handler.RequireFinance(userPrefs, true))
					r.Post("/accounts", finance.CreateAccount)
					r.Put("/accounts/{id}", finance.UpdateAccount)
					r.Delete("/accounts/{id}", finance.DeleteAccount)

					r.Post("/categories", finance.CreateCategory)
					r.Put("/categories/{id}", finance.UpdateCategory)
					r.Delete("/categories/{id}", finance.DeleteCategory)
					r.Post("/categories/{id}/migrate", finance.MigrateCategory)

					r.Post("/transactions", finance.CreateTransaction)
					r.Put("/transactions/{id}", finance.UpdateTransaction)
					r.Delete("/transactions/{id}", finance.DeleteTransaction)
					r.Post("/transactions/{id}/restore", finance.RestoreTransaction)

					r.Post("/transfer", finance.CreateTransfer)
					r.Put("/budgets", finance.SetBudgets)

					// 报表：保存/删除 + 明细/CSV 导出在查看组内
					r.Post("/reports", finance.CreateReport)
					r.Delete("/reports/{id}", finance.DeleteReport)

					r.Post("/recurring", finance.CreateRecurring)
					r.Put("/recurring/{id}", finance.UpdateRecurring)
					r.Delete("/recurring/{id}", finance.DeleteRecurring)

					r.Post("/recognize", finance.Recognize)

					// 自动记账：安卓通知监听（准实时）+ 官方账单 CSV 导入（非实时）
					r.Post("/notification", finance.Notification)
					r.Post("/import", finance.Import)
				})
			})

			// 用户间消息 & 仪表盘共享（全部登录可见，action 端做归属校验）
			r.Post("/crypto/handshake", cryptoHandler.Handshake)
			r.Get("/messages/conversations", im.Conversations)
			r.Get("/messages/contacts", im.Contacts)
			r.Get("/messages/assistant/tts", im.AssistantTTS)
			r.Get("/messages/assistant/agents", im.ListAgents)
			r.Get("/messages/tts/services", im.ListTTS)
			r.Get("/messages/{user}", im.History)
			r.Post("/messages/{user}", im.SendText)
			r.Post("/messages/{user}/share", im.SendShare)
			r.Post("/messages/{user}/device", im.SendDevice)
			r.Post("/messages/{user}/image", im.SendImage)
			r.Post("/messages/{user}/audio", im.SendAudio)
			r.Post("/messages/{user}/read", im.MarkRead)
			r.Post("/messages/{id}/accept", im.Accept)
			r.Post("/messages/{id}/decline", im.Decline)
			r.Post("/messages/{id}/recall", im.Recall)

			// 语音通话信令（一对一/多人 mesh）
			r.Route("/call", func(r chi.Router) {
				r.Post("/start", callHandler.Start)
				r.Post("/signal", callHandler.Signal)
				r.Post("/join", callHandler.Join)
				r.Post("/leave", callHandler.Leave)
				r.Post("/reject", callHandler.Reject)
			})

			// 用户管理（仅管理员可用，handler 内部校验）
			r.Route("/users", func(r chi.Router) {
				r.Get("/", users.List)
				// 公开资料（头像 + 地图关联实体）：全部登录用户可读，供消息头像与地图标记使用
				r.Get("/profiles", users.Profiles)
				// 当前用户自助改头像 / 地图关联实体（不要求管理员）
				r.Put("/me", users.UpdateSelf)
				// 自动关联当前账号生成的 device_tracker（登录后 / 传感器上报后触发）
				r.Post("/me/associate-device", users.AssociateDevice)
				r.Post("/", users.Create)
				r.Put("/{username}", users.Update)
				r.Put("/{username}/map", users.SetMapPolicy)
				r.Put("/{username}/ha", users.SetHAToken)
				// 记账模块授权：管理员按用户分配查看/操作权限
				r.Put("/{username}/finance", users.SetFinancePerm)
				// 账号级生日：管理员代设（数组）；保存后服务端立即同步该账号 HA 生日传感器
				r.Get("/{username}/birthdays", birthdays.GetFor)
				r.Put("/{username}/birthdays", birthdays.SetFor)
				r.Delete("/{username}", users.Delete)
			})
		})
	})

	// 生日倒计时随日期跨天推进：每小时校正一次全部账号的 HA 生日传感器状态。
	go birthdays.StartTicker(context.Background())
	// 库存传感器每小时全量同步（兼作 HA 重启后的自愈兜底）。
	go inventorySync.StartTicker(context.Background())
	// 账本传感器每小时全量同步。
	go financeSync.StartTicker(context.Background())
	// 积存金后端监控轮询（配置启用后才访问 HA，不按账号隔离）。
	go goldMonitor.Start(context.Background())
	// 挂单报告后台保活：启动即拉 + 每 2 分钟刷新，拉到新快照就覆盖后端持久化缓存，
	// 实时接口偶发失败时量化分析与 App 挂单页都能回退到后端保存的最近快照。
	market.StartOrderBookKeeper(context.Background())

	return r
}

// wsPath 前端实时通道路径。
const wsPath = "/api/v1/ws"

// redactingLogFormatter 包装 chi 默认日志格式化器，把 URL 查询串里的敏感参数打码。
// 仅在确实含敏感参数时克隆请求，其余请求走原路径，格式与默认日志完全一致。
type redactingLogFormatter struct{ inner middleware.LogFormatter }

func (f redactingLogFormatter) NewLogEntry(r *http.Request) middleware.LogEntry {
	uri := r.RequestURI
	if !strings.Contains(uri, "token=") && !strings.Contains(uri, "secret=") && !strings.Contains(uri, "key=") {
		return f.inner.NewLogEntry(r)
	}
	rr := r.Clone(r.Context())
	if rr.URL != nil {
		u := *rr.URL
		u.RawQuery = redactTokenQuery(u.RawQuery)
		rr.URL = &u
		rr.RequestURI = u.RequestURI()
	}
	return f.inner.NewLogEntry(rr)
}

// redactTokenQuery 把查询串中的 token / secret / key 等敏感参数值替换为 redacted；
// 解析失败时整串丢弃（宁可不记录）。
func redactTokenQuery(rawQuery string) string {
	if rawQuery == "" {
		return ""
	}
	q, err := url.ParseQuery(rawQuery)
	if err != nil {
		return ""
	}
	for k := range q {
		switch strings.ToLower(k) {
		case "token", "access_token", "secret", "key", "push_key":
			q.Set(k, "redacted")
		}
	}
	return q.Encode()
}

// timeoutExceptWS 给普通请求套请求超时，跳过 WebSocket 长连接。
// chi 的 Timeout 在 handler 返回时若已超过时限会补写 504：对 /ws 而言 handler
// 要等到客户端断开才返回，于是每条正常的长连接在关闭时都会向已 hijack 的连接
// 补写 504（同时触发 "WriteHeader on hijacked connection" 警告），把日志与监控
// 污染成「504 阻塞数十分钟」的假故障。另外 60s 后取消请求 ctx 也与长连接语义冲突。
func timeoutExceptWS(d time.Duration) func(http.Handler) http.Handler {
	timed := middleware.Timeout(d)
	return func(next http.Handler) http.Handler {
		nextTimed := timed(next)
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			if r.URL.Path == wsPath {
				next.ServeHTTP(w, r)
				return
			}
			nextTimed.ServeHTTP(w, r)
		})
	}
}

// diagRecorder 记录 4xx/5xx 与慢请求到运行日志，避免正常请求产生噪声。
func diagRecorder(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		// /ws 是连接期间一直阻塞的长连接，耗时与状态码都没有参考意义，不记。
		if r.URL.Path == wsPath {
			next.ServeHTTP(w, r)
			return
		}
		ww := middleware.NewWrapResponseWriter(w, r.ProtoMajor)
		start := time.Now()
		next.ServeHTTP(ww, r)
		dur := time.Since(start)
		status := ww.Status()
		// 只记录失败与慢请求，正常请求不进入日志，避免噪声与无谓写库。
		if status < 400 && dur <= 1500*time.Millisecond {
			return
		}
		level := "INFO"
		if status >= 500 {
			level = "ERROR"
		} else if status >= 400 {
			level = "WARN"
		}
		msg := fmt.Sprintf("%s %s -> %d (%dms)", r.Method, r.URL.Path, status, dur.Milliseconds())
		// 持久化日志始终写入；诊断会话开启时再叠加实时日志。
		diag.Record("http", level, msg)
		if diag.Default().Active() {
			diag.Default().AppendServer("http", level, msg)
		}
	})
}
