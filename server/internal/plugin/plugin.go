// Package plugin 提供「主题 / 卡片 / 功能」三类插件的统一定义、校验、安装与执行。
//
// 设计口径：
//   - 一个插件包 = zip（根 plugin.json + 可选 theme.json / cards/*.card.json / assets/）；
//   - 插件不执行任意代码：功能插件只能调用清单声明的能力，由服务端 Executor 代为执行；
//   - 安装目录 <root>/<id>，索引 <root>/plugins.json，配置 <root>/_config/<id>.json；
//   - 升级（同 id 覆盖）保留配置，卸载时一并清理。
package plugin

import (
	"archive/zip"
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"sync"
	"time"
)

// SchemaVersion 当前插件清单 schema。
const SchemaVersion = 1

// 包大小与数量上限（防 zip 炸弹与超大包）。
const (
	MaxPackageBytes = 24 << 20
	MaxFileBytes    = 8 << 20
	MaxFiles        = 200
	MaxManifestSize = 256 << 10
)

// ConfigField 功能插件在设置页展示的配置项。
// type：text / password / textarea / number / select / switch。
// secret=true 时值加密落库，接口只回传「是否已配置」。
type ConfigField struct {
	Key         string   `json:"key"`
	Label       string   `json:"label"`
	Type        string   `json:"type"`
	Placeholder string   `json:"placeholder,omitempty"`
	Help        string   `json:"help,omitempty"`
	Default     string   `json:"default,omitempty"`
	Options     []string `json:"options,omitempty"`
	Required    bool     `json:"required,omitempty"`
	Secret      bool     `json:"secret,omitempty"`
}

// Action 服务端代为执行的 HTTP 动作；url/headers/body 支持
// {{config.key}} 与 {{input.key}} 模板占位。
type Action struct {
	Method  string            `json:"method"`
	URL     string            `json:"url"`
	Headers map[string]string `json:"headers,omitempty"`
	Body    json.RawMessage   `json:"body,omitempty"`
	Timeout int               `json:"timeout,omitempty"`
}

// ScreenField 声明式页面里的表单字段。
type ScreenField struct {
	Key         string   `json:"key"`
	Label       string   `json:"label"`
	Type        string   `json:"type"`
	Placeholder string   `json:"placeholder,omitempty"`
	Default     string   `json:"default,omitempty"`
	Options     []string `json:"options,omitempty"`
	Required    bool     `json:"required,omitempty"`
	MaxLines    int      `json:"maxLines,omitempty"`
}

// ResultSpec 动作返回值如何展示：type=text|markdown|json，path 为取值路径
// （如 choices.0.message.content），取不到时用 empty 兜底。
type ResultSpec struct {
	Type  string `json:"type,omitempty"`
	Path  string `json:"path,omitempty"`
	Empty string `json:"empty,omitempty"`
}

// Screen 一个由清单声明的页面（v1 只支持表单页）。
type Screen struct {
	ID          string        `json:"id"`
	Title       string        `json:"title"`
	Type        string        `json:"type"`
	Description string        `json:"description,omitempty"`
	Fields      []ScreenField `json:"fields,omitempty"`
	Action      string        `json:"action"`
	SubmitLabel string        `json:"submitLabel,omitempty"`
	Result      ResultSpec    `json:"result,omitempty"`
}

// Entry 插件在设置页/首页暴露的入口。
type Entry struct {
	Label  string `json:"label"`
	Screen string `json:"screen"`
	Icon   string `json:"icon,omitempty"`
}

// Manifest 统一插件清单（plugin.json）。
type Manifest struct {
	Schema      int               `json:"schema"`
	ID          string            `json:"id"`
	Type        string            `json:"type"`
	Name        string            `json:"name"`
	Version     string            `json:"version"`
	Author      string            `json:"author,omitempty"`
	Description string            `json:"description,omitempty"`
	Icon        string            `json:"icon,omitempty"`
	Permissions []string          `json:"permissions,omitempty"`
	HTTPHosts   []string          `json:"httpHosts,omitempty"`
	MinServer   string            `json:"minServer,omitempty"`
	Config      []ConfigField     `json:"config,omitempty"`
	Actions     map[string]Action `json:"actions,omitempty"`
	Screens     []Screen          `json:"screens,omitempty"`
	Entries     []Entry           `json:"entries,omitempty"`
}

// Record 已安装插件的索引记录（对外 JSON 即插件列表项）。
type Record struct {
	Manifest
	Enabled     bool              `json:"enabled"`
	InstalledAt string            `json:"installedAt"`
	SizeBytes   int64             `json:"sizeBytes"`
	Files       []string          `json:"files,omitempty"`
	Theme       json.RawMessage   `json:"theme,omitempty"`
	Cards       []json.RawMessage `json:"cards,omitempty"`
	Legacy      bool              `json:"legacy,omitempty"`
}

// Bundle 解析后的插件包（尚未落盘）。
type Bundle struct {
	Manifest  Manifest
	Files     map[string][]byte
	Theme     json.RawMessage
	Cards     []json.RawMessage
	SizeBytes int64
	Legacy    bool
}

var (
	idRe      = regexp.MustCompile(`^[a-z0-9][a-z0-9._-]{1,63}$`)
	verRe     = regexp.MustCompile(`^[0-9]+\.[0-9]+\.[0-9]+([-+][A-Za-z0-9._-]+)?$`)
	relRe     = regexp.MustCompile(`^[A-Za-z0-9_][A-Za-z0-9_./-]{0,159}$`)
	keyRe     = regexp.MustCompile(`^[A-Za-z][A-Za-z0-9_]{0,39}$`)
	hostRe    = regexp.MustCompile(`^(\*\.)?[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+(:\d{1,5})?$`)
	allowedTy = map[string]bool{"theme": true, "card": true, "feature": true, "bundle": true}
	allowedPm = map[string]bool{
		"http": true, "notify": true, "ai": true,
		"ha.service": true, "entities.publish": true,
		"assets": true, "prefs": true,
	}
	allowedMethod = map[string]bool{"GET": true, "POST": true, "PUT": true, "DELETE": true}
	allowedField  = map[string]bool{"text": true, "password": true, "textarea": true, "number": true, "select": true, "switch": true}
	allowedResult = map[string]bool{"": true, "text": true, "markdown": true, "json": true}
)

// ParseError 携带机器可读错误码，便于前端做针对性提示。
type ParseError struct {
	Code string
	Msg  string
}

func (e *ParseError) Error() string { return e.Msg }

func perr(code, format string, args ...any) error {
	return &ParseError{Code: code, Msg: fmt.Sprintf(format, args...)}
}

// ParseZip 解析插件 zip（不落盘）。root 可以是 zip 根目录，也可以是单一顶层目录。
func ParseZip(data []byte) (*Bundle, error) {
	if len(data) > MaxPackageBytes {
		return nil, perr("package_too_large", "插件包不能超过 %d MB", MaxPackageBytes>>20)
	}
	zr, err := zip.NewReader(bytes.NewReader(data), int64(len(data)))
	if err != nil {
		return nil, perr("invalid_zip", "不是合法的 zip 文件：%v", err)
	}
	names := make([]string, 0, len(zr.File))
	for _, f := range zr.File {
		n := filepath.ToSlash(strings.TrimSpace(f.Name))
		if n == "" || strings.HasSuffix(n, "/") {
			continue
		}
		names = append(names, n)
	}
	root, ok := packageRoot(names)
	if !ok {
		return nil, perr("missing_manifest", "包内缺少 plugin.json")
	}

	b := &Bundle{Files: map[string][]byte{}}
	var manifestRaw []byte
	count := 0
	for _, f := range zr.File {
		n := filepath.ToSlash(strings.TrimSpace(f.Name))
		if n == "" || strings.HasSuffix(n, "/") {
			continue
		}
		if !strings.HasPrefix(n, root) {
			continue
		}
		rel := strings.TrimPrefix(n, root)
		if _, ok := safeRel(rel); !ok {
			return nil, perr("invalid_path", "包内路径不合法：%s", rel)
		}
		if f.UncompressedSize64 > MaxFileBytes {
			return nil, perr("file_too_large", "单个文件不能超过 %d MB：%s", MaxFileBytes>>20, rel)
		}
		rc, err := f.Open()
		if err != nil {
			return nil, perr("read_failed", "读取 %s 失败：%v", rel, err)
		}
		content, err := io.ReadAll(io.LimitReader(rc, MaxFileBytes+1))
		_ = rc.Close()
		if err != nil {
			return nil, perr("read_failed", "读取 %s 失败：%v", rel, err)
		}
		if len(content) > MaxFileBytes {
			return nil, perr("file_too_large", "单个文件不能超过 %d MB：%s", MaxFileBytes>>20, rel)
		}
		count++
		if count > MaxFiles {
			return nil, perr("too_many_files", "包内文件不能超过 %d 个", MaxFiles)
		}
		b.SizeBytes += int64(len(content))
		if b.SizeBytes > MaxPackageBytes {
			return nil, perr("package_too_large", "解压后不能超过 %d MB", MaxPackageBytes>>20)
		}
		if rel == "plugin.json" {
			if len(content) > MaxManifestSize {
				return nil, perr("manifest_too_large", "plugin.json 不能超过 256 KB")
			}
			manifestRaw = content
		}
		b.Files[rel] = content
	}
	if manifestRaw == nil {
		return nil, perr("missing_manifest", "包内缺少 plugin.json")
	}
	var m Manifest
	if err := json.Unmarshal(manifestRaw, &m); err != nil {
		return nil, perr("invalid_manifest", "plugin.json 不是合法 JSON：%v", err)
	}
	if err := validateManifest(&m); err != nil {
		return nil, err
	}
	b.Manifest = m

	if raw, ok := b.Files["theme.json"]; ok {
		var probe map[string]any
		if err := json.Unmarshal(raw, &probe); err != nil {
			return nil, perr("invalid_theme", "theme.json 不是合法 JSON 对象")
		}
		b.Theme = json.RawMessage(raw)
	}
	for name, raw := range b.Files {
		if !strings.HasPrefix(name, "cards/") || !strings.HasSuffix(name, ".json") {
			continue
		}
		var probe map[string]any
		if err := json.Unmarshal(raw, &probe); err != nil {
			return nil, perr("invalid_card", "%s 不是合法 JSON 对象", name)
		}
		b.Cards = append(b.Cards, json.RawMessage(raw))
	}
	sort.Slice(b.Cards, func(i, j int) bool { return bytes.Compare(b.Cards[i], b.Cards[j]) < 0 })

	switch m.Type {
	case "theme":
		if b.Theme == nil {
			return nil, perr("missing_theme", "主题插件缺少 theme.json")
		}
	case "card":
		if len(b.Cards) == 0 {
			return nil, perr("missing_card", "卡片插件缺少 cards/*.card.json")
		}
	case "bundle":
		if b.Theme == nil && len(b.Cards) == 0 && len(m.Actions) == 0 && len(m.Screens) == 0 {
			return nil, perr("empty_bundle", "bundle 至少需要主题 / 卡片 / 功能之一")
		}
	}
	return b, nil
}

// ParseLegacy 兼容旧的 .theme.json / .card.json 单文件导入。
func ParseLegacy(name string, data []byte) (*Bundle, error) {
	if len(data) > MaxPackageBytes {
		return nil, perr("package_too_large", "插件文件过大")
	}
	var probe map[string]any
	if err := json.Unmarshal(data, &probe); err != nil {
		return nil, perr("invalid_json", "不是合法 JSON 文件：%v", err)
	}
	lower := strings.ToLower(strings.TrimSpace(name))
	typ := "theme"
	if strings.HasSuffix(lower, ".card.json") || strings.TrimSuffix(lower, ".json") == "card" {
		typ = "card"
	}
	id := sanitizeID(fmt.Sprint(probe["id"]))
	if id == "" {
		base := strings.TrimSuffix(filepath.Base(lower), ".json")
		base = strings.TrimSuffix(base, ".theme")
		base = strings.TrimSuffix(base, ".card")
		id = sanitizeID(base)
	}
	if id == "" {
		return nil, perr("missing_id", "文件里没有可用的 id，也没有可推断的文件名")
	}
	nameStr := strings.TrimSpace(fmt.Sprint(probe["name"]))
	if nameStr == "" {
		nameStr = id
	}
	m := Manifest{
		Schema: SchemaVersion, ID: id, Type: typ, Name: nameStr,
		Version: "1.0.0", Author: strings.TrimSpace(fmt.Sprint(probe["author"])),
		Permissions: []string{"assets"},
	}
	if typ == "card" {
		m.Type = "card"
		m.Icon = "widgets"
	} else {
		m.Icon = "palette"
	}
	b := &Bundle{Manifest: m, Files: map[string][]byte{}, SizeBytes: int64(len(data)), Legacy: true}
	if typ == "theme" {
		b.Theme = json.RawMessage(data)
		b.Files["theme.json"] = data
	} else {
		b.Cards = []json.RawMessage{json.RawMessage(data)}
		b.Files["cards/"+id+".card.json"] = data
	}
	return b, nil
}

func validateManifest(m *Manifest) error {
	if m.Schema == 0 {
		m.Schema = SchemaVersion
	}
	if m.Schema != SchemaVersion {
		return perr("unsupported_schema", "不支持的清单版本：%d（当前 %d）", m.Schema, SchemaVersion)
	}
	m.ID = strings.TrimSpace(strings.ToLower(m.ID))
	if !idRe.MatchString(m.ID) {
		return perr("invalid_id", "插件 id 不合法：%q（小写字母/数字/._-，2–64 位）", m.ID)
	}
	m.Type = strings.TrimSpace(strings.ToLower(m.Type))
	if !allowedTy[m.Type] {
		return perr("invalid_type", "插件类型必须是 theme / card / feature / bundle")
	}
	m.Name = strings.TrimSpace(m.Name)
	if m.Name == "" {
		return perr("missing_name", "缺少插件名称 name")
	}
	m.Version = strings.TrimSpace(m.Version)
	if m.Version == "" {
		m.Version = "1.0.0"
	}
	if !verRe.MatchString(m.Version) {
		return perr("invalid_version", "版本号不合法：%q（示例 1.0.0）", m.Version)
	}
	for _, p := range m.Permissions {
		if !allowedPm[p] {
			return perr("invalid_permission", "不支持的权限：%s", p)
		}
	}
	for _, h := range m.HTTPHosts {
		if !hostRe.MatchString(strings.ToLower(strings.TrimSpace(h))) {
			return perr("invalid_host", "httpHosts 不合法：%s", h)
		}
	}
	if len(m.Actions) > 0 {
		hasHTTP := false
		for _, p := range m.Permissions {
			if p == "http" {
				hasHTTP = true
			}
		}
		if !hasHTTP {
			return perr("missing_permission", "声明了 actions 但没有申请 http 权限")
		}
		if len(m.HTTPHosts) == 0 {
			return perr("missing_hosts", "声明了 actions 但 httpHosts 为空")
		}
	}
	if len(m.Actions) > 20 {
		return perr("too_many_actions", "动作不能超过 20 个")
	}
	for name, a := range m.Actions {
		if !keyRe.MatchString(name) {
			return perr("invalid_action", "动作名不合法：%s", name)
		}
		a.Method = strings.ToUpper(strings.TrimSpace(a.Method))
		if a.Method == "" {
			a.Method = "GET"
		}
		if !allowedMethod[a.Method] {
			return perr("invalid_method", "动作 %s 的方法不支持：%s", name, a.Method)
		}
		u, err := url.Parse(strings.TrimSpace(a.URL))
		if err != nil || u.Scheme != "https" || u.Host == "" {
			return perr("invalid_url", "动作 %s 的 url 必须是 https 绝对地址", name)
		}
		if !hostAllowed(u.Host, m.HTTPHosts) {
			return perr("host_not_allowed", "动作 %s 的域名 %s 未在 httpHosts 声明", name, u.Host)
		}
		if len(a.Body) > 64<<10 {
			return perr("body_too_large", "动作 %s 的 body 不能超过 64 KB", name)
		}
		m.Actions[name] = a
	}
	for _, f := range m.Config {
		if !keyRe.MatchString(f.Key) {
			return perr("invalid_config_key", "配置项 key 不合法：%s", f.Key)
		}
		if !allowedField[f.Type] {
			return perr("invalid_config_type", "配置项 %s 的类型不支持：%s", f.Key, f.Type)
		}
		if f.Type == "select" && len(f.Options) == 0 {
			return perr("invalid_config_options", "配置项 %s 是 select 但没有 options", f.Key)
		}
	}
	if len(m.Screens) > 20 {
		return perr("too_many_screens", "页面不能超过 20 个")
	}
	for i := range m.Screens {
		s := &m.Screens[i]
		if !keyRe.MatchString(s.ID) {
			return perr("invalid_screen", "页面 id 不合法：%s", s.ID)
		}
		if s.Type == "" {
			s.Type = "form"
		}
		if s.Type != "form" {
			return perr("invalid_screen_type", "页面 %s 的类型暂不支持：%s", s.ID, s.Type)
		}
		if s.Title == "" {
			s.Title = m.Name
		}
		if _, ok := m.Actions[s.Action]; !ok {
			return perr("missing_action", "页面 %s 引用了不存在的动作：%s", s.ID, s.Action)
		}
		if !allowedResult[s.Result.Type] {
			return perr("invalid_result", "页面 %s 的结果类型不支持：%s", s.ID, s.Result.Type)
		}
		if len(s.Fields) > 30 {
			return perr("too_many_fields", "页面 %s 的字段不能超过 30 个", s.ID)
		}
		for _, f := range s.Fields {
			if !keyRe.MatchString(f.Key) {
				return perr("invalid_field", "页面 %s 的字段 key 不合法：%s", s.ID, f.Key)
			}
			if !allowedField[f.Type] {
				return perr("invalid_field_type", "字段 %s 的类型不支持：%s", f.Key, f.Type)
			}
			if f.Type == "select" && len(f.Options) == 0 {
				return perr("invalid_field_options", "字段 %s 是 select 但没有 options", f.Key)
			}
		}
	}
	for _, e := range m.Entries {
		if strings.TrimSpace(e.Label) == "" {
			return perr("invalid_entry", "入口缺少 label")
		}
		found := false
		for _, s := range m.Screens {
			if s.ID == e.Screen {
				found = true
			}
		}
		if !found {
			return perr("invalid_entry", "入口 %s 指向不存在的页面：%s", e.Label, e.Screen)
		}
	}
	return nil
}

func packageRoot(names []string) (string, bool) {
	for _, n := range names {
		if n == "plugin.json" {
			return "", true
		}
	}
	dirs := map[string]bool{}
	for _, n := range names {
		if strings.HasSuffix(n, "/plugin.json") {
			d := strings.TrimSuffix(n, "plugin.json")
			dirs[d] = true
		}
	}
	if len(dirs) == 1 {
		for d := range dirs {
			return d, true
		}
	}
	return "", false
}

func safeRel(name string) (string, bool) {
	n := strings.TrimPrefix(filepath.ToSlash(strings.TrimSpace(name)), "/")
	if n == "" || strings.Contains(n, "..") || strings.Contains(n, ":") || strings.HasPrefix(n, ".") {
		return "", false
	}
	if !relRe.MatchString(n) {
		return "", false
	}
	return n, true
}

func sanitizeID(s string) string {
	s = strings.ToLower(strings.TrimSpace(s))
	var b strings.Builder
	for _, r := range s {
		switch {
		case r >= 'a' && r <= 'z', r >= '0' && r <= '9', r == '-', r == '_', r == '.':
			b.WriteRune(r)
		case r == ' ':
			b.WriteRune('-')
		}
	}
	out := strings.Trim(b.String(), ".-_")
	if len(out) > 64 {
		out = out[:64]
	}
	if !idRe.MatchString(out) {
		return ""
	}
	return out
}

func hostAllowed(host string, allow []string) bool {
	host = strings.ToLower(strings.TrimSpace(host))
	for _, h := range allow {
		h = strings.ToLower(strings.TrimSpace(h))
		if h == host {
			return true
		}
		if strings.HasPrefix(h, "*.") && strings.HasSuffix(host, h[1:]) {
			return true
		}
	}
	return false
}

// ---------------- Store ----------------

// Store 插件安装库（索引 + 目录）。
type Store struct {
	root    string
	mu      sync.RWMutex
	records []Record
}

type indexFile struct {
	Schema  int      `json:"schema"`
	Plugins []Record `json:"plugins"`
}

// NewStore 打开（或初始化）插件库；root 为空时使用 data/plugins。
func NewStore(root string) *Store {
	root = strings.TrimSpace(root)
	if root == "" {
		root = filepath.Join("data", "plugins")
	}
	s := &Store{root: root}
	s.load()
	return s
}

// Root 返回插件库根目录。
func (s *Store) Root() string { return s.root }

func (s *Store) indexPath() string { return filepath.Join(s.root, "plugins.json") }

func (s *Store) configPath(id string) string {
	return filepath.Join(s.root, "_config", id+".json")
}

func (s *Store) dirOf(id string) string { return filepath.Join(s.root, id) }

func (s *Store) load() {
	raw, err := os.ReadFile(s.indexPath())
	if err != nil {
		return
	}
	var idx indexFile
	if json.Unmarshal(raw, &idx) != nil {
		return
	}
	s.records = idx.Plugins
}

func (s *Store) saveLocked() error {
	if err := os.MkdirAll(s.root, 0o755); err != nil {
		return err
	}
	raw, err := json.MarshalIndent(indexFile{Schema: SchemaVersion, Plugins: s.records}, "", "  ")
	if err != nil {
		return err
	}
	tmp := s.indexPath() + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o644); err != nil {
		return err
	}
	return os.Rename(tmp, s.indexPath())
}

// List 返回已安装插件（按安装时间倒序）。
func (s *Store) List() []Record {
	s.mu.RLock()
	defer s.mu.RUnlock()
	out := make([]Record, len(s.records))
	copy(out, s.records)
	sort.SliceStable(out, func(i, j int) bool {
		if out[i].Type != out[j].Type {
			return typeRank(out[i].Type) < typeRank(out[j].Type)
		}
		return out[i].InstalledAt > out[j].InstalledAt
	})
	for i := range out {
		out[i].Files = nil
	}
	return out
}

func typeRank(t string) int {
	switch t {
	case "feature":
		return 0
	case "card":
		return 1
	case "theme":
		return 2
	default:
		return 3
	}
}

// Get 按 id 取插件。
func (s *Store) Get(id string) (Record, bool) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	for _, r := range s.records {
		if r.ID == id {
			return r, true
		}
	}
	return Record{}, false
}

// Install 安装（或升级）解析后的插件包；同 id 会保留配置并覆盖文件。
func (s *Store) Install(b *Bundle) (Record, error) {
	s.mu.Lock()
	defer s.mu.Unlock()

	dir := s.dirOf(b.Manifest.ID)
	tmp := dir + ".tmp"
	if err := os.RemoveAll(tmp); err != nil {
		return Record{}, err
	}
	if err := os.MkdirAll(tmp, 0o755); err != nil {
		return Record{}, err
	}
	files := make([]string, 0, len(b.Files))
	for rel, content := range b.Files {
		safe, ok := safeRel(rel)
		if !ok {
			_ = os.RemoveAll(tmp)
			return Record{}, perr("invalid_path", "路径不合法：%s", rel)
		}
		full := filepath.Join(tmp, filepath.FromSlash(safe))
		if err := os.MkdirAll(filepath.Dir(full), 0o755); err != nil {
			_ = os.RemoveAll(tmp)
			return Record{}, err
		}
		if err := os.WriteFile(full, content, 0o644); err != nil {
			_ = os.RemoveAll(tmp)
			return Record{}, err
		}
		files = append(files, safe)
	}
	if b.Manifest.Type == "bundle" || b.Manifest.Type == "feature" {
		raw, _ := json.MarshalIndent(b.Manifest, "", "  ")
		if err := os.WriteFile(filepath.Join(tmp, "plugin.json"), raw, 0o644); err != nil {
			_ = os.RemoveAll(tmp)
			return Record{}, err
		}
	}
	if err := os.RemoveAll(dir); err != nil {
		_ = os.RemoveAll(tmp)
		return Record{}, err
	}
	if err := os.Rename(tmp, dir); err != nil {
		_ = os.RemoveAll(tmp)
		return Record{}, err
	}
	sort.Strings(files)
	rec := Record{
		Manifest:    b.Manifest,
		Enabled:     true,
		InstalledAt: time.Now().Format(time.RFC3339),
		SizeBytes:   b.SizeBytes,
		Files:       files,
		Theme:       b.Theme,
		Cards:       b.Cards,
		Legacy:      b.Legacy,
	}
	replaced := false
	for i := range s.records {
		if s.records[i].ID == rec.ID {
			s.records[i] = rec
			replaced = true
			break
		}
	}
	if !replaced {
		s.records = append(s.records, rec)
	}
	if err := s.saveLocked(); err != nil {
		return Record{}, err
	}
	return rec, nil
}

// SetEnabled 启用/停用插件（停用后入口隐藏、动作拒绝执行）。
func (s *Store) SetEnabled(id string, on bool) (Record, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	for i := range s.records {
		if s.records[i].ID != id {
			continue
		}
		s.records[i].Enabled = on
		if err := s.saveLocked(); err != nil {
			return Record{}, err
		}
		return s.records[i], nil
	}
	return Record{}, perr("not_found", "插件未安装：%s", id)
}

// Delete 卸载插件并清理配置目录。
func (s *Store) Delete(id string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	idx := -1
	for i := range s.records {
		if s.records[i].ID == id {
			idx = i
			break
		}
	}
	if idx < 0 {
		return perr("not_found", "插件未安装：%s", id)
	}
	if err := os.RemoveAll(s.dirOf(id)); err != nil {
		return err
	}
	_ = os.Remove(s.configPath(id))
	s.records = append(s.records[:idx], s.records[idx+1:]...)
	return s.saveLocked()
}

// LoadConfig 读取插件配置（密文原样返回，由 handler 解密）。
func (s *Store) LoadConfig(id string) (map[string]string, error) {
	raw, err := os.ReadFile(s.configPath(id))
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return map[string]string{}, nil
		}
		return nil, err
	}
	var values map[string]string
	if err := json.Unmarshal(raw, &values); err != nil {
		return nil, err
	}
	if values == nil {
		values = map[string]string{}
	}
	return values, nil
}

// SaveConfig 写入插件配置（整体覆盖）。
func (s *Store) SaveConfig(id string, values map[string]string) error {
	if _, ok := s.Get(id); !ok {
		return perr("not_found", "插件未安装：%s", id)
	}
	if err := os.MkdirAll(filepath.Join(s.root, "_config"), 0o755); err != nil {
		return err
	}
	raw, err := json.MarshalIndent(values, "", "  ")
	if err != nil {
		return err
	}
	tmp := s.configPath(id) + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, s.configPath(id))
}

// AssetPath 返回包内资源的绝对路径（只允许 assets/ 前缀，防目录穿越）。
func (s *Store) AssetPath(id, rel string) (string, bool) {
	rec, ok := s.Get(id)
	if !ok {
		return "", false
	}
	rel = filepath.ToSlash(strings.TrimSpace(rel))
	if !strings.HasPrefix(rel, "assets/") {
		return "", false
	}
	safe, ok := safeRel(rel)
	if !ok {
		return "", false
	}
	base := s.dirOf(rec.ID)
	full := filepath.Join(base, filepath.FromSlash(safe))
	if !strings.HasPrefix(full, base) {
		return "", false
	}
	return full, true
}
