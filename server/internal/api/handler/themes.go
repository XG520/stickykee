package handler

// 在线主题目录（要求③「在线主题资源的获取与安装」）。
//
// 设计口径与客户端 common/theme/ThemeSpec.kt、ThemeApi.kt 严格对齐：
//  - 目录 GET /api/v1/themes/catalog → {themes:[ThemeSpec...], catalogVersion, updatedAt}
//  - 主题包 GET /api/v1/themes/{id}/package → 单个 ThemeSpec 的 JSON 文本（清单式，非 envelope）
//  - 资源 GET /api/v1/themes/asset?path=... → 包内资源字节（server/data/themes/ 下，防穿越）
//
// 主题包为「清单式 JSON」：壁纸优先用内置程序化 preset（零资源、零下载、切换即时），
// 因此内置在线主题全部无需二进制资源即可完整生效；asset 端点 reserved 给第三方
// 带图片的主题包。目录里的 checksum 用 FNV-1a 64（与客户端 ThemeChecksum 同算法），
// 对「不含 checksum 字段」的包文本计算，下载后由客户端校验完整性。

import (
	"encoding/json"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"

	"github.com/go-chi/chi/v5"
)

// themeSpec 是客户端 ThemeSpec 的服务端镜像；字段名即 JSON key，缺失字段由客户端默认值补齐。
// 只列目录/包需要的字段，未列出的维度（font/motion/bgfx/icon 等）按需在 spec 里给出。
type themeSpec struct {
	ID             string            `json:"id"`
	Name           string            `json:"name"`
	Author         string            `json:"author"`
	Version        int               `json:"version"`
	SpecVersion    int               `json:"specVersion"`
	MinSpecVersion int               `json:"minSpecVersion"`
	Category       string            `json:"category"`
	Hot            bool              `json:"hot"`
	Mode           string            `json:"mode"`
	Accent         string            `json:"accent"`
	Colors         map[string]string `json:"colors,omitempty"`
	Icon           *themeIcon        `json:"icon,omitempty"`
	Font           *themeFont        `json:"font,omitempty"`
	Motion         *themeMotion      `json:"motion,omitempty"`
	Bgfx           *themeBgfx        `json:"bgfx,omitempty"`
	Wallpaper      *themeWallpaper   `json:"wallpaper,omitempty"`
	Widget         *themeWidget      `json:"widget,omitempty"`
	IconPack       *themeIconPack    `json:"iconPack,omitempty"`
	Summary        string            `json:"summary,omitempty"`
	Tags           []string          `json:"tags,omitempty"`
	Downloads      int64             `json:"downloads,omitempty"`
	Rating         float64           `json:"rating,omitempty"`
	UpdatedAt      string            `json:"updatedAt,omitempty"`
	Cover          string            `json:"cover,omitempty"`
	Previews       []string          `json:"previews,omitempty"`
	SizeBytes      int64             `json:"sizeBytes,omitempty"`
	Checksum       string            `json:"checksum,omitempty"`
	DownloadURL    string            `json:"downloadUrl,omitempty"`
}

type themeIcon struct {
	Shape  string  `json:"shape"`
	Radius int     `json:"radius"`
	Scale  float64 `json:"scale"`
	Label  string  `json:"label"`
}
type themeFont struct {
	Family string  `json:"family"`
	Scale  float64 `json:"scale"`
}
type themeMotion struct {
	Scale  float64 `json:"scale"`
	Easing string  `json:"easing"`
}
type themeBgfx struct {
	Effect   string `json:"effect"`
	Strength int    `json:"strength"`
}
type themeWallpaper struct {
	Mode    string `json:"mode"`
	Ref     string `json:"ref,omitempty"`
	Preset  string `json:"preset,omitempty"`
	Color   string `json:"color,omitempty"`
	Overlay int    `json:"overlay,omitempty"`
	Blur    int    `json:"blur,omitempty"`
}
type themeWidget struct {
	Bg          string  `json:"bg,omitempty"`
	Text        string  `json:"text,omitempty"`
	Accent      string  `json:"accent,omitempty"`
	RadiusScale float64 `json:"radiusScale,omitempty"`
	Density     string  `json:"density,omitempty"`
	Layout      string  `json:"layout,omitempty"`
}
type themeIconPack struct {
	ID         string            `json:"id,omitempty"`
	GlyphStyle string            `json:"glyphStyle,omitempty"`
	Tint       string            `json:"tint,omitempty"`
	Overrides  map[string]string `json:"overrides,omitempty"`
}

// Themes 在线主题 handler（无外部依赖，目录为代码内置常量，便于离线/容器部署）。
type Themes struct{ root string }

// NewThemes 构造；root 为主题资源目录（默认 server/data/themes）。
func NewThemes(root string) *Themes {
	if strings.TrimSpace(root) == "" {
		root = "data/themes"
	}
	return &Themes{root: root}
}

const themeCatalogVersion = 1
const themeCatalogUpdatedAt = "2026-12-11"

// builtIn 返回「包文本基准」主题（checksum/downloadUrl/sizeBytes 留空，由 catalog 补齐）。
func builtInThemePackages() []themeSpec {
	return []themeSpec{
		{
			ID: "aurora-night", Name: "极光之夜", Author: "官方设计", Version: 3,
			SpecVersion: 1, MinSpecVersion: 1, Category: "深色", Hot: true,
			Mode: "dark", Accent: "violet",
			Colors: map[string]string{
				"bgBase": "#0E1424", "bgGlass1": "#161F35", "bgGlass2": "#161F35",
				"cardBg": "#18223A", "flatBackground": "#0E1424", "textHi": "#EEF2FF",
			},
			Icon:      &themeIcon{Shape: "squircle", Radius: 16, Scale: 1.0, Label: "below"},
			Motion:    &themeMotion{Scale: 1.0, Easing: "emphasized"},
			Wallpaper: &themeWallpaper{Mode: "preset", Preset: "aurora", Overlay: 18},
			Widget:    &themeWidget{Bg: "#1C2942", Text: "#EEF2FF", Accent: "#A78BFA", RadiusScale: 1.2, Density: "relaxed", Layout: "auto"},
			IconPack:  &themeIconPack{ID: "aurora-pack", GlyphStyle: "rounded"},
			Summary:   "深空靛蓝与极光渐变，桌面小组件与图标同步变色",
			Tags:      []string{"极光", "深色", "渐变"},
			Downloads: 128460, Rating: 4.8, UpdatedAt: "2026-12-11",
			Cover:     "preview/aurora-night.webp",
		},
		{
			ID: "paper-morning", Name: "纸感晨光", Author: "官方设计", Version: 2,
			SpecVersion: 1, MinSpecVersion: 1, Category: "浅色", Hot: true,
			Mode: "light", Accent: "gold",
			Colors: map[string]string{"bgBase": "#F6F1E7", "cardBg": "#FFFDF7", "textHi": "#2A2419"},
			Icon:      &themeIcon{Shape: "rounded", Radius: 18, Scale: 1.0, Label: "below"},
			Font:      &themeFont{Family: "serif", Scale: 1.05},
			Wallpaper: &themeWallpaper{Mode: "preset", Preset: "paper", Overlay: 8},
			Widget:    &themeWidget{Bg: "#FFF8E8", Text: "#3A2F1C", Accent: "#A84C08", RadiusScale: 0.8, Density: "relaxed", Layout: "stack"},
			Summary:   "低对比纸纹与书卷衬线，长时间阅读也舒适",
			Tags:      []string{"纸感", "护眼", "衬线"},
			Downloads: 96520, Rating: 4.7, UpdatedAt: "2026-12-08",
			Cover:     "preview/paper-morning.webp",
		},
		{
			ID: "grid-tech", Name: "几何网格", Author: "社区作者", Version: 4,
			SpecVersion: 1, MinSpecVersion: 1, Category: "科技", Hot: true,
			Mode: "dark", Accent: "blue",
			Colors: map[string]string{"bgBase": "#0B0F14", "cardBg": "#121821", "hairlineHi": "#2A3646"},
			Icon:      &themeIcon{Shape: "square", Radius: 6, Scale: 0.95, Label: "below"},
			Motion:    &themeMotion{Scale: 0.8, Easing: "standard"},
			Wallpaper: &themeWallpaper{Mode: "preset", Preset: "grid", Overlay: 12},
			Widget:    &themeWidget{Bg: "#101821", Text: "#DCE8FA", Accent: "#5B8DEF", RadiusScale: 0.6, Density: "compact", Layout: "row"},
			IconPack:  &themeIconPack{ID: "grid-pack", GlyphStyle: "filled", Overrides: map[string]string{"light": "#5B8DEF", "switch": "#9C82E8"}},
			Summary:   "精密网格底纹 + 直角图标 + 紧凑小组件",
			Tags:      []string{"科技", "几何", "紧凑"},
			Downloads: 74310, Rating: 4.6, UpdatedAt: "2026-12-10",
			Cover:     "preview/grid-tech.webp",
		},
		{
			ID: "dusk-warm", Name: "暮色暖调", Author: "官方设计", Version: 1,
			SpecVersion: 1, MinSpecVersion: 1, Category: "推荐", Hot: false,
			Mode: "light", Accent: "orange",
			Wallpaper: &themeWallpaper{Mode: "preset", Preset: "dusk", Overlay: 22},
			Widget:    &themeWidget{Bg: "#F6DCC4", Text: "#3A2114", Accent: "#B05A1B", RadiusScale: 1.4, Density: "standard", Layout: "stack"},
			Summary:   "日落渐变铺满全局，文字自动叠加可读遮罩",
			Tags:      []string{"暖色", "渐变", "日落"},
			Downloads: 41280, Rating: 4.5, UpdatedAt: "2026-12-05",
			Cover:     "preview/dusk-warm.webp",
		},
		{
			ID: "waves-ocean", Name: "海浪节拍", Author: "社区作者", Version: 2,
			SpecVersion: 1, MinSpecVersion: 1, Category: "自然", Hot: false,
			Mode: "dark", Accent: "jade",
			Wallpaper: &themeWallpaper{Mode: "preset", Preset: "waves", Overlay: 10},
			Widget:    &themeWidget{Bg: "#122A2C", Text: "#E4F6F2", Accent: "#5EC4B0", RadiusScale: 1.0, Density: "standard", Layout: "auto"},
			IconPack:  &themeIconPack{ID: "waves-pack", Tint: "#5EC4B0"},
			Summary:   "波纹背景与青碧统一染色，图标全套换色",
			Tags:      []string{"海洋", "波浪", "统一染色"},
			Downloads: 33740, Rating: 4.4, UpdatedAt: "2026-11-28",
			Cover:     "preview/waves-ocean.webp",
		},
		{
			ID: "forest-quiet", Name: "苔原静谧", Author: "官方设计", Version: 2,
			SpecVersion: 1, MinSpecVersion: 1, Category: "自然", Hot: false,
			Mode: "light", Accent: "green",
			Colors: map[string]string{"bgBase": "#F1F5EF", "cardBg": "#FFFFFF", "textHi": "#16241A", "divider": "#DDE7DC"},
			Icon:   &themeIcon{Shape: "circle", Radius: 22, Scale: 1.0, Label: "below"},
			Motion: &themeMotion{Scale: 1.4, Easing: "decelerate"},
			Summary: "纯配色主题：无背景图，圆形图标与柔和动效",
			Tags:    []string{"自然", "纯配色", "圆形图标"},
			Downloads: 28910, Rating: 4.3, UpdatedAt: "2026-11-20",
			Cover: "preview/forest-quiet.webp",
		},
	}
}

// packageJSON 生成主题包文本（checksum 字段留空），目录 checksum 即针对该文本计算。
func packageJSON(s themeSpec) []byte {
	copySpec := s
	copySpec.Checksum = ""
	copySpec.DownloadURL = ""
	copySpec.SizeBytes = 0
	b, err := json.Marshal(copySpec)
	if err != nil {
		return []byte("{}")
	}
	return b
}

// fnv1a64 与客户端 ThemeChecksum.of 完全一致（UTF-8 字节流，FNV-1a 64）。
func fnv1a64(s string) string {
	const offset = uint64(0xcbf29ce484222325)
	const prime = uint64(0x100000001b3)
	h := offset
	for i := 0; i < len(s); i++ {
		h ^= uint64(s[i])
		h *= prime
	}
	return fmt.Sprintf("%016x", h)
}

// Catalog GET /api/v1/themes/catalog —— 在线目录（含 checksum / downloadUrl / sizeBytes）。
func (t *Themes) Catalog(w http.ResponseWriter, r *http.Request) {
	base := builtInThemePackages()
	themes := make([]themeSpec, 0, len(base))
	for _, s := range base {
		pkg := packageJSON(s)
		s.Checksum = fnv1a64(string(pkg))
		s.DownloadURL = "/api/v1/themes/" + s.ID + "/package"
		s.SizeBytes = int64(len(pkg))
		themes = append(themes, s)
	}
	WriteJSON(w, http.StatusOK, map[string]any{
		"themes":         themes,
		"catalogVersion": themeCatalogVersion,
		"updatedAt":      themeCatalogUpdatedAt,
	})
}

// Package GET /api/v1/themes/{id}/package —— 返回主题包 JSON 文本（裸 JSON，非 envelope）。
func (t *Themes) Package(w http.ResponseWriter, r *http.Request) {
	id := strings.TrimSpace(chi.URLParam(r, "id"))
	for _, s := range builtInThemePackages() {
		if s.ID == id {
			w.Header().Set("Content-Type", "application/json; charset=utf-8")
			w.Header().Set("Cache-Control", "public, max-age=300")
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write(packageJSON(s))
			return
		}
	}
	WriteErr(w, http.StatusNotFound, "theme_not_found", "主题不存在："+id)
}

// Asset GET /api/v1/themes/asset?path=preview/cover.webp —— 包内资源字节。
// 只允许白名单目录 + 合法文件名（与客户端 ThemeManifest.isValidResourcePath 同口径），
// 资源目录默认 server/data/themes；未放置文件时返回 404（内置 preset 主题不依赖此端点）。
func (t *Themes) Asset(w http.ResponseWriter, r *http.Request) {
	raw := strings.TrimSpace(r.URL.Query().Get("path"))
	p := filepath.ToSlash(filepath.Clean("/" + raw))
	p = strings.TrimPrefix(p, "/")
	allowed := []string{"wallpaper/", "icons/", "widgets/", "preview/", "fonts/"}
	ok := false
	for _, d := range allowed {
		if strings.HasPrefix(p, d) {
			ok = true
			break
		}
	}
	if !ok || strings.Contains(p, "..") || strings.Contains(p, ":") {
		WriteErr(w, http.StatusBadRequest, "invalid_asset_path", "资源路径不合法")
		return
	}
	full := filepath.Join(t.root, filepath.FromSlash(p))
	b, err := os.ReadFile(full)
	if err != nil {
		WriteErr(w, http.StatusNotFound, "asset_not_found", "资源不存在")
		return
	}
	ct := "application/octet-stream"
	switch strings.ToLower(filepath.Ext(p)) {
	case ".webp":
		ct = "image/webp"
	case ".png":
		ct = "image/png"
	case ".jpg", ".jpeg":
		ct = "image/jpeg"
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
