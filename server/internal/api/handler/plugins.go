package handler

// 插件中心：主题 / 卡片 / 功能 三类插件的统一安装与管理接口。
//
//	GET    /api/v1/plugins                    已安装插件（含清单、页面、主题、卡片、任务状态）
//	GET    /api/v1/plugins/jobs               定时任务运行状态
//	POST   /api/v1/plugins/validate           上传 zip 干跑解析（清单 + 权限 + 校验结果）
//	POST   /api/v1/plugins/install            安装 / 升级（表单字段 file、permissions）
//	GET    /api/v1/plugins/asset?id&path      包内素材
//	POST   /api/v1/plugins/{id}/enable|disable
//	DELETE /api/v1/plugins/{id}               卸载
//	GET    /api/v1/plugins/{id}/config        配置（密文只回传是否已配置）
//	PUT    /api/v1/plugins/{id}/config        保存配置（敏感字段 AES-GCM 加密）
//	POST   /api/v1/plugins/{id}/action/{name} 执行声明的动作
//
// 安全边界：安装 / 启停 / 卸载 / 写配置仅管理员；插件不执行任意代码，
// 动作由服务端代为执行：http 请求域名受清单 httpHosts 限制；通知 / AI / 只读数据
// 走服务端既有能力（按调用者或安装者身份），逐项能力都需清单声明 + 用户授权。

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"

	"github.com/go-chi/chi/v5"

	"stickykee/server/internal/auth"
	"stickykee/server/internal/ha"
	"stickykee/server/internal/plugin"
	"stickykee/server/internal/secure"
	"stickykee/server/internal/store"
)

// Plugins 插件中心 handler。
type Plugins struct {
	store  *plugin.Store
	exec   *plugin.Executor
	vault  *secure.Keyring
	notify *NotifyService
	ai     *AI
	ha     *ha.Manager
	repo   *store.InstanceRepo
	jobs   *plugin.JobRunner
}

// NewPlugins 构造插件中心；root 默认 data/plugins，vault 不可用时不接受敏感配置。
func NewPlugins(root string, vault *secure.Keyring) *Plugins {
	return &Plugins{store: plugin.NewStore(root), exec: plugin.NewExecutor(), vault: vault}
}

// SetNotify 注入通知中心（notify 动作使用）。
func (p *Plugins) SetNotify(n *NotifyService) { p.notify = n }

// SetAI 注入 AI 转发（ai 动作使用）。
func (p *Plugins) SetAI(a *AI) { p.ai = a }

// SetHA 注入 HA 管理器与实例仓储（只读数据 / 传感器发布使用）。
func (p *Plugins) SetHA(m *ha.Manager, repo *store.InstanceRepo) {
	p.ha = m
	p.repo = repo
}

// StartJobs 启动插件定时任务调度（停用的插件不执行）。
func (p *Plugins) StartJobs(ctx context.Context) {
	if p.jobs != nil {
		return
	}
	p.jobs = plugin.NewJobRunner(p.store, p.exec, func(rec plugin.Record) plugin.JobEnv {
		return plugin.JobEnv{Config: p.decryptedConfig(rec), Services: p.servicesFor(rec.Owner)}
	})
	p.jobs.Start(ctx)
}

// servicesFor 按调用者身份构造插件可用能力。
func (p *Plugins) servicesFor(user string) plugin.Services {
	return plugin.Services{
		Notify:  pluginNotifier{svc: p.notify},
		AI:      pluginAI{ai: p.ai},
		Data:    pluginData{manager: p.ha, repo: p.repo, user: user},
		Publish: pluginPublisher{manager: p.ha, user: user},
		User:    user,
	}
}

// decryptedConfig 读取插件配置并解密敏感项（只在服务端内部使用）。
func (p *Plugins) decryptedConfig(rec plugin.Record) map[string]string {
	stored, _ := p.store.LoadConfig(rec.ID)
	cfg := map[string]string{}
	for _, f := range rec.Config {
		if f.Secret {
			cfg[f.Key] = openSecret(p.vault, stored[f.Key])
		} else {
			cfg[f.Key] = stored[f.Key]
		}
	}
	return cfg
}

// List GET /api/v1/plugins
func (p *Plugins) List(w http.ResponseWriter, r *http.Request) {
	resp := map[string]any{"plugins": p.store.List(), "jobs": []plugin.JobState{}}
	if p.jobs != nil {
		resp["jobs"] = p.jobs.Status()
	}
	WriteJSON(w, http.StatusOK, resp)
}

// JobStatus GET /api/v1/plugins/jobs —— 定时任务运行状态（最近执行 / 下次执行 / 错误）。
func (p *Plugins) JobStatus(w http.ResponseWriter, r *http.Request) {
	out := []plugin.JobState{}
	if p.jobs != nil {
		out = p.jobs.Status()
	}
	WriteJSON(w, http.StatusOK, map[string]any{"jobs": out})
}

// Validate POST /api/v1/plugins/validate —— 只解析不落盘。
func (p *Plugins) Validate(w http.ResponseWriter, r *http.Request) {
	if !auth.IsAdmin(r.Context()) {
		WriteErr(w, http.StatusForbidden, "admin_required", "仅管理员可以安装插件")
		return
	}
	b, err := p.parseUpload(w, r)
	if err != nil {
		p.writeParseErr(w, err)
		return
	}
	files := make([]string, 0, len(b.Files))
	for name := range b.Files {
		files = append(files, name)
	}
	sort.Strings(files)
	risky := riskyPermissions(b.Manifest.Permissions)
	warnings := make([]string, 0, 2)
	if old, ok := p.store.Get(b.Manifest.ID); ok {
		warnings = append(warnings, fmt.Sprintf("同名插件已安装（v%s），安装后将覆盖并保留配置", old.Version))
	}
	if b.Manifest.MinServer != "" {
		warnings = append(warnings, "插件要求服务端版本 ≥ "+b.Manifest.MinServer+"，请确认当前版本满足")
	}
	checks := []map[string]any{
		{"key": "manifest", "label": "plugin.json 字段完整", "ok": true},
		{"key": "structure", "label": "包结构与路径安全", "ok": true},
		{"key": "permissions", "label": "权限声明合法", "ok": true},
		{"key": "actions", "label": "动作声明合法（http / 通知 / AI / 只读）", "ok": true},
		{"key": "screens", "label": "页面声明合法（表单 / 列表 / 详情）", "ok": true},
	}
	jobCount := 0
	if len(b.Manifest.Jobs) > 0 {
		jobCount = len(b.Manifest.Jobs)
		checks = append(checks, map[string]any{"key": "jobs", "label": "定时任务周期与传感器映射合法", "ok": true})
	}
	WriteJSON(w, http.StatusOK, map[string]any{
		"manifest":    b.Manifest,
		"sizeBytes":   b.SizeBytes,
		"fileCount":   len(b.Files),
		"files":       files,
		"hasTheme":    b.Theme != nil,
		"cardCount":   len(b.Cards),
		"jobCount":    jobCount,
		"permissions": b.Manifest.Permissions,
		"risky":       risky,
		"checks":      checks,
		"warnings":    warnings,
	})
}

// Install POST /api/v1/plugins/install
func (p *Plugins) Install(w http.ResponseWriter, r *http.Request) {
	if !auth.IsAdmin(r.Context()) {
		WriteErr(w, http.StatusForbidden, "admin_required", "仅管理员可以安装插件")
		return
	}
	b, err := p.parseUpload(w, r)
	if err != nil {
		p.writeParseErr(w, err)
		return
	}
	granted := splitPermCSV(r.FormValue("permissions"))
	missing := make([]string, 0, 2)
	for _, need := range riskyPermissions(b.Manifest.Permissions) {
		if !contains(granted, need) {
			missing = append(missing, need)
		}
	}
	if len(missing) > 0 {
		WriteErr(w, http.StatusBadRequest, "permission_required", "未确认授权："+strings.Join(missing, "、"))
		return
	}
	rec, err := p.store.Install(b, rUsername(r))
	if err != nil {
		p.writeParseErr(w, err)
		return
	}
	WriteJSON(w, http.StatusOK, map[string]any{"plugin": rec})
}

// Enable POST /api/v1/plugins/{id}/enable
func (p *Plugins) Enable(w http.ResponseWriter, r *http.Request) { p.setEnabled(w, r, true) }

// Disable POST /api/v1/plugins/{id}/disable
func (p *Plugins) Disable(w http.ResponseWriter, r *http.Request) { p.setEnabled(w, r, false) }

func (p *Plugins) setEnabled(w http.ResponseWriter, r *http.Request, on bool) {
	if !auth.IsAdmin(r.Context()) {
		WriteErr(w, http.StatusForbidden, "admin_required", "仅管理员可以启停插件")
		return
	}
	id := strings.TrimSpace(chi.URLParam(r, "id"))
	rec, err := p.store.SetEnabled(id, on)
	if err != nil {
		p.writeParseErr(w, err)
		return
	}
	WriteJSON(w, http.StatusOK, map[string]any{"plugin": rec})
}

// Delete DELETE /api/v1/plugins/{id}
func (p *Plugins) Delete(w http.ResponseWriter, r *http.Request) {
	if !auth.IsAdmin(r.Context()) {
		WriteErr(w, http.StatusForbidden, "admin_required", "仅管理员可以卸载插件")
		return
	}
	id := strings.TrimSpace(chi.URLParam(r, "id"))
	if err := p.store.Delete(id); err != nil {
		p.writeParseErr(w, err)
		return
	}
	WriteJSON(w, http.StatusOK, map[string]any{"deleted": id})
}

// GetConfig GET /api/v1/plugins/{id}/config
func (p *Plugins) GetConfig(w http.ResponseWriter, r *http.Request) {
	id := strings.TrimSpace(chi.URLParam(r, "id"))
	rec, ok := p.store.Get(id)
	if !ok {
		WriteErr(w, http.StatusNotFound, "plugin_not_found", "插件未安装："+id)
		return
	}
	stored, err := p.store.LoadConfig(id)
	if err != nil {
		WriteErr(w, http.StatusInternalServerError, "config_read_failed", "读取配置失败："+err.Error())
		return
	}
	values := map[string]string{}
	secretSet := map[string]bool{}
	for _, f := range rec.Config {
		v := stored[f.Key]
		if f.Secret {
			secretSet[f.Key] = strings.TrimSpace(v) != ""
			values[f.Key] = ""
			continue
		}
		values[f.Key] = v
	}
	WriteJSON(w, http.StatusOK, map[string]any{"values": values, "secretSet": secretSet})
}

// PutConfig PUT /api/v1/plugins/{id}/config
func (p *Plugins) PutConfig(w http.ResponseWriter, r *http.Request) {
	if !auth.IsAdmin(r.Context()) {
		WriteErr(w, http.StatusForbidden, "admin_required", "仅管理员可以修改插件配置")
		return
	}
	id := strings.TrimSpace(chi.URLParam(r, "id"))
	rec, ok := p.store.Get(id)
	if !ok {
		WriteErr(w, http.StatusNotFound, "plugin_not_found", "插件未安装："+id)
		return
	}
	var body struct {
		Values map[string]string `json:"values"`
	}
	if err := DecodeBody(r, &body); err != nil {
		WriteErr(w, http.StatusBadRequest, "invalid_body", "请求体不是合法 JSON")
		return
	}
	old, err := p.store.LoadConfig(id)
	if err != nil {
		WriteErr(w, http.StatusInternalServerError, "config_read_failed", "读取配置失败："+err.Error())
		return
	}
	next := map[string]string{}
	for _, f := range rec.Config {
		v, ok := body.Values[f.Key]
		if !ok {
			if prev, exists := old[f.Key]; exists {
				next[f.Key] = prev
			}
			continue
		}
		if f.Secret {
			// 空值表示「保持原配置」，避免前端回显密文。
			if strings.TrimSpace(v) == "" {
				if prev, exists := old[f.Key]; exists {
					next[f.Key] = prev
				}
				continue
			}
			sealed, err := sealSecret(p.vault, strings.TrimSpace(v))
			if err != nil {
				WriteErr(w, http.StatusInternalServerError, "vault_unavailable", err.Error())
				return
			}
			next[f.Key] = sealed
			continue
		}
		next[f.Key] = v
	}
	if err := p.store.SaveConfig(id, next); err != nil {
		WriteErr(w, http.StatusInternalServerError, "config_write_failed", "保存配置失败："+err.Error())
		return
	}
	WriteJSON(w, http.StatusOK, map[string]any{"saved": true})
}

// Action POST /api/v1/plugins/{id}/action/{name}
func (p *Plugins) Action(w http.ResponseWriter, r *http.Request) {
	id := strings.TrimSpace(chi.URLParam(r, "id"))
	name := strings.TrimSpace(chi.URLParam(r, "name"))
	rec, ok := p.store.Get(id)
	if !ok {
		WriteErr(w, http.StatusNotFound, "plugin_not_found", "插件未安装："+id)
		return
	}
	if !rec.Enabled {
		WriteErr(w, http.StatusConflict, "plugin_disabled", "插件已停用")
		return
	}
	var body struct {
		Input map[string]any `json:"input"`
	}
	if err := DecodeBody(r, &body); err != nil {
		WriteErr(w, http.StatusBadRequest, "invalid_body", "请求体不是合法 JSON")
		return
	}
	cfg := p.decryptedConfig(rec)
	res, err := p.exec.Run(r.Context(), rec.Manifest, cfg, name, body.Input, p.servicesFor(rUsername(r)))
	if err != nil {
		var pe *plugin.ParseError
		if errors.As(err, &pe) {
			status := http.StatusBadGateway
			switch pe.Code {
			case "permission_denied", "action_not_found":
				status = http.StatusForbidden
			case "service_unavailable":
				status = http.StatusServiceUnavailable
			}
			WriteErr(w, status, pe.Code, pe.Msg)
			return
		}
		WriteErr(w, http.StatusBadGateway, "action_failed", err.Error())
		return
	}
	WriteJSON(w, http.StatusOK, map[string]any{"result": res})
}

// Asset GET /api/v1/plugins/asset?id=..&path=assets/..
func (p *Plugins) Asset(w http.ResponseWriter, r *http.Request) {
	id := strings.TrimSpace(r.URL.Query().Get("id"))
	rel := strings.TrimSpace(r.URL.Query().Get("path"))
	full, ok := p.store.AssetPath(id, rel)
	if !ok {
		WriteErr(w, http.StatusBadRequest, "invalid_asset", "素材路径不合法")
		return
	}
	b, err := os.ReadFile(full)
	if err != nil {
		WriteErr(w, http.StatusNotFound, "asset_not_found", "素材不存在")
		return
	}
	ct := "application/octet-stream"
	switch strings.ToLower(filepath.Ext(rel)) {
	case ".png":
		ct = "image/png"
	case ".jpg", ".jpeg":
		ct = "image/jpeg"
	case ".webp":
		ct = "image/webp"
	case ".svg":
		ct = "image/svg+xml"
	case ".json":
		ct = "application/json"
	}
	w.Header().Set("Content-Type", ct)
	w.Header().Set("Content-Length", strconv.Itoa(len(b)))
	w.Header().Set("Cache-Control", "public, max-age=86400")
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(b)
}

// ---------------- 内部 ----------------

func (p *Plugins) parseUpload(w http.ResponseWriter, r *http.Request) (*plugin.Bundle, error) {
	r.Body = http.MaxBytesReader(w, r.Body, plugin.MaxPackageBytes+1<<20)
	if err := r.ParseMultipartForm(8 << 20); err != nil {
		return nil, &plugin.ParseError{Code: "invalid_upload", Msg: "上传内容不是合法的 multipart 表单"}
	}
	file, header, err := r.FormFile("file")
	if err != nil {
		return nil, &plugin.ParseError{Code: "missing_file", Msg: "缺少插件文件（表单字段 file）"}
	}
	defer file.Close()
	data, err := io.ReadAll(io.LimitReader(file, plugin.MaxPackageBytes+1))
	if err != nil {
		return nil, &plugin.ParseError{Code: "read_failed", Msg: "读取上传文件失败"}
	}
	if len(data) > plugin.MaxPackageBytes {
		return nil, &plugin.ParseError{Code: "package_too_large", Msg: "插件包不能超过 24 MB"}
	}
	name := strings.ToLower(strings.TrimSpace(header.Filename))
	if strings.HasSuffix(name, ".zip") {
		return plugin.ParseZip(data)
	}
	return plugin.ParseLegacy(name, data)
}

func (p *Plugins) writeParseErr(w http.ResponseWriter, err error) {
	var pe *plugin.ParseError
	if errors.As(err, &pe) {
		status := http.StatusBadRequest
		if pe.Code == "not_found" || pe.Code == "plugin_not_found" {
			status = http.StatusNotFound
		}
		WriteErr(w, status, pe.Code, pe.Msg)
		return
	}
	WriteErr(w, http.StatusInternalServerError, "plugin_error", err.Error())
}

// riskyPermissions 需要用户逐项确认的能力；assets / prefs 属于插件自身范围，自动授予。
func riskyPermissions(perms []string) []string {
	out := make([]string, 0, len(perms))
	for _, p := range perms {
		switch p {
		case "assets", "prefs":
			continue
		}
		out = append(out, p)
	}
	return out
}

func splitPermCSV(s string) []string {
	out := make([]string, 0, 4)
	for _, part := range strings.Split(s, ",") {
		part = strings.TrimSpace(part)
		if part != "" {
			out = append(out, part)
		}
	}
	return out
}

func contains(list []string, v string) bool {
	for _, x := range list {
		if x == v {
			return true
		}
	}
	return false
}
