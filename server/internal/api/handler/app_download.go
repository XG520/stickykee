package handler

// 安卓原生客户端安装包发布与下载。
//
// 发布方式：把新的 APK 放进容器的 /data/release 目录（可用 SN_RELEASE_DIR 覆盖），
// 服务端会自动扫描该目录，从 APK 的 AndroidManifest.xml 里解析 versionName /
// versionCode，挑选版本最高的有效 APK 通过 /api/v1/app/info 对外发布版本号，
// 并由 /api/v1/app/download 下发。无需重建镜像或重启容器。
//
// 兼容旧方式：/data/release 中没有可用 APK 时，回退到镜像内/注入的
// SN_APK_FILE（默认 /var/apk/stickykee-native.apk）与 SN_APK_VERSION_FILE。
//
// 接口要求登录（auth 中间件，见 router），未登录请求返回 401。

import (
	"archive/zip"
	"encoding/binary"
	"errors"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"time"
	"unicode/utf16"
)

const (
	axmlChunkXML          = 0x0003
	axmlChunkStringPool   = 0x0001
	axmlChunkResourceMap  = 0x0180
	axmlChunkStartElement = 0x0102

	attrVersionCodeResID = 0x0101021b
	attrVersionNameResID = 0x0101021c

	// 只发布原生 Android 客户端，避免 /data/release 里混入旧版 WebView 壳 APK
	// 或其它版本线 APK 时被误选、导致 Web 端下载到非原生客户端。
	nativeAppPackage = "cn.stickykee.nativeapp"
)

var apkVersionsInName = regexp.MustCompile(`(?i)v?(\d+\.\d+(?:\.\d+)*)`)

// releaseAPK 是 /data/release 中选中待发布的 APK 元信息。
type releaseAPK struct {
	Path         string
	PackageName  string
	Version      string
	VersionCode  int64
	Size         int64
	ModTime      time.Time
}

// releaseDir 返回客户端 APK 发布目录。
func releaseDir() string {
	if p := strings.TrimSpace(os.Getenv("SN_RELEASE_DIR")); p != "" {
		return p
	}
	return "/data/release"
}

// appAPKPath 解析旧版 APK 文件路径；都未配置时返回空串（下载端点回 404）。
func appAPKPath() string {
	if p := strings.TrimSpace(os.Getenv("SN_APK_FILE")); p != "" {
		return p
	}
	if dir := strings.TrimSpace(os.Getenv("SN_STATIC_DIR")); dir != "" {
		return filepath.Join(dir, "downloads", "stickykee-native.apk")
	}
	return ""
}

// appAPKVersion 解析旧版 APK 版本：优先读 SN_APK_VERSION_FILE 环境变量指向的 sidecar 文件，
// 其次尝试 APK 文件同目录的 app_version.txt；都取不到时返回空串（由调用方 fallback）。
func appAPKVersion() string {
	if p := strings.TrimSpace(os.Getenv("SN_APK_VERSION_FILE")); p != "" {
		if b, err := os.ReadFile(p); err == nil {
			if v := strings.TrimSpace(string(b)); v != "" {
				return v
			}
		}
	}
	if apk := appAPKPath(); apk != "" {
		sidecar := filepath.Join(filepath.Dir(apk), "app_version.txt")
		if b, err := os.ReadFile(sidecar); err == nil {
			if v := strings.TrimSpace(string(b)); v != "" {
				return v
			}
		}
	}
	return ""
}

// scanReleaseAPK 扫描发布目录，返回版本最高的有效原生客户端 APK。
// 只看 .apk 文件且大小 > 0；解析失败、不是原生客户端包名（cn.stickykee.nativeapp）
// 或没有版本信息的文件一律跳过（避免旧 WebView 壳 APK 等高版本号非原生包被选中）。
func scanReleaseAPK(dir string) *releaseAPK {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return nil
	}
	var best *releaseAPK
	for _, entry := range entries {
		if !strings.EqualFold(filepath.Ext(entry.Name()), ".apk") {
			continue
		}
		info, err := entry.Info()
		if err != nil || !info.Mode().IsRegular() || info.Size() <= 0 {
			continue
		}
		path := filepath.Join(dir, entry.Name())
		meta, err := readAPKInfo(path)
		if err != nil || meta.PackageName != nativeAppPackage {
			continue
		}
		verName := meta.VersionName
		verCode := meta.VersionCode
		if verName == "" {
			// 极少数 APK 清单缺 versionName：用文件名里的 x.y.z 兜底。
			if m := apkVersionsInName.FindStringSubmatch(entry.Name()); len(m) == 2 {
				verName = m[1]
			}
		}
		if verName == "" && verCode <= 0 {
			continue
		}
		cand := &releaseAPK{
			Path:         path,
			PackageName:  meta.PackageName,
			Version:      verName,
			VersionCode:  verCode,
			Size:         info.Size(),
			ModTime:      info.ModTime(),
		}
		if isBetterReleaseAPK(cand, best) {
			best = cand
		}
	}
	return best
}

func isBetterReleaseAPK(a, b *releaseAPK) bool {
	if a == nil {
		return false
	}
	if b == nil {
		return true
	}
	if a.VersionCode != b.VersionCode {
		return a.VersionCode > b.VersionCode
	}
	if c := compareVersionNames(a.Version, b.Version); c != 0 {
		return c > 0
	}
	return a.ModTime.After(b.ModTime)
}

// compareVersionNames 逐段比较版本号（1.2.10 > 1.2.9），非数字段按字典序。
func compareVersionNames(a, b string) int {
	as := strings.FieldsFunc(a, func(r rune) bool { return r == '.' || r == '-' })
	bs := strings.FieldsFunc(b, func(r rune) bool { return r == '.' || r == '-' })
	n := len(as)
	if len(bs) > n {
		n = len(bs)
	}
	for i := 0; i < n; i++ {
		x, y := "0", "0"
		if i < len(as) {
			x = as[i]
		}
		if i < len(bs) {
			y = bs[i]
		}
		xn, xerr := strconv.Atoi(x)
		yn, yerr := strconv.Atoi(y)
		if xerr == nil && yerr == nil {
			if xn != yn {
				if xn > yn {
					return 1
				}
				return -1
			}
			continue
		}
		if c := strings.Compare(x, y); c != 0 {
			return c
		}
	}
	return 0
}

// resolveAPK 选择当前应对外发布的 APK：/data/release 优先，无可用包时回退旧路径。
func resolveAPK() *releaseAPK {
	if rel := scanReleaseAPK(releaseDir()); rel != nil {
		return rel
	}
	p := appAPKPath()
	if p == "" {
		return nil
	}
	st, err := os.Stat(p)
	if err != nil || st.IsDir() || st.Size() <= 0 {
		return nil
	}
	meta, err := readAPKInfo(p)
	if err != nil || meta.PackageName != nativeAppPackage {
		// 旧路径同样校验包名：不是原生客户端（例如历史遗留的 WebView 壳 APK）不发布
		return nil
	}
	ver := meta.VersionName
	if ver == "" {
		ver = appAPKVersion()
	}
	return &releaseAPK{
		Path:         p,
		PackageName:  meta.PackageName,
		Version:      ver,
		VersionCode:  meta.VersionCode,
		Size:         st.Size(),
		ModTime:      st.ModTime(),
	}
}

// AppInfo 查询安卓客户端安装包信息（需登录）：APK 版本号、下载地址与可用性。
// GET /api/v1/app/info → {version, versionCode, size, backendVersion, downloadUrl, apkAvailable}
// version 为 APK 自身版本（app-android/version.json 的 versionName），
// backendVersion 为服务端版本——两者独立，客户端更新检查只比对 version。
func AppInfo(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	pkg := resolveAPK()
	apkVersion := ""
	apkVersionCode := int64(0)
	apkSize := int64(0)
	available := false
	if pkg != nil {
		apkVersion = pkg.Version
		apkVersionCode = pkg.VersionCode
		apkSize = pkg.Size
		available = pkg.Size > 0
		if apkVersion == "" && apkVersionCode > 0 {
			apkVersion = strconv.FormatInt(apkVersionCode, 10)
		}
	}
	if apkVersion == "" {
		apkVersion = appAPKVersion()
	}
	if apkVersion == "" {
		apkVersion = Version // 没有安装包信息时退回后端版本（仅展示，客户端按 apkAvailable 过滤）
	}
	WriteJSON(w, 200, map[string]any{
		"version":        apkVersion,
		"versionCode":    apkVersionCode,
		"size":           apkSize,
		"backendVersion": Version,
		"downloadUrl":    "/api/v1/app/download",
		"apkAvailable":   available,
	})
}

// AppDownload 提供安卓客户端安装包下载（需登录）。http.ServeFile 自带 Content-Type 嗅探
// （.apk → application/vnd.android.package-archive）与 Range 断点续传支持。
func AppDownload(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	pkg := resolveAPK()
	if pkg == nil {
		WriteErr(w, 404, "not_found", "APK 未随服务端发布，请把新客户端 APK 放进 /data/release")
		return
	}
	ver := pkg.Version
	if ver == "" && pkg.VersionCode > 0 {
		ver = strconv.FormatInt(pkg.VersionCode, 10)
	}
	if ver == "" {
		ver = appAPKVersion()
	}
	if ver == "" {
		ver = Version
	}
	w.Header().Set("Content-Disposition", `attachment; filename="StickyKee-Native-`+ver+`.apk"`)
	http.ServeFile(w, r, pkg.Path)
}

// ---------------------------------------------------------------------------
// APK AndroidManifest.xml 二进制 AXML 解析
// ---------------------------------------------------------------------------

// apkManifestInfo 是 AndroidManifest.xml 中 <manifest> 标签的关键信息。
type apkManifestInfo struct {
	PackageName string
	VersionName string
	VersionCode int64
}

// readAPKInfo 从 APK 里读取 AndroidManifest.xml，解析包名与版本信息。
func readAPKInfo(path string) (apkManifestInfo, error) {
	zr, err := zip.OpenReader(path)
	if err != nil {
		return apkManifestInfo{}, err
	}
	defer zr.Close()
	for _, f := range zr.File {
		if f.Name != "AndroidManifest.xml" {
			continue
		}
		rc, err := f.Open()
		if err != nil {
			return apkManifestInfo{}, err
		}
		data, err := io.ReadAll(io.LimitReader(rc, 4<<20))
		_ = rc.Close()
		if err != nil {
			return apkManifestInfo{}, err
		}
		meta := parseManifestInfo(data)
		if meta.PackageName == "" && meta.VersionName == "" && meta.VersionCode <= 0 {
			return apkManifestInfo{}, errors.New("manifest 未包含有效信息")
		}
		return meta, nil
	}
	return apkManifestInfo{}, errors.New("APK 中缺少 AndroidManifest.xml")
}

type axmlAttr struct {
	name      string
	resID     uint32
	rawValue  uint32
	valueType uint8
	valueData uint32
}

// parseManifestInfo 解析二进制 AndroidManifest.xml，返回 <manifest> 的
// package / versionName / versionCode。解析过程全程做边界检查，坏数据不会 panic。
func parseManifestInfo(data []byte) apkManifestInfo {
	var out apkManifestInfo
	if len(data) < 8 {
		return out
	}
	if u16(data, 0) != axmlChunkXML {
		return out
	}
	headerSize := int(u16(data, 2))
	if headerSize < 8 || headerSize > len(data) {
		return out
	}
	size := len(data)
	if s := int(u32(data, 4)); s >= 8 && s <= len(data) {
		size = s
	}
	var pool []string
	var resIDs []uint32
	pos := headerSize
	for pos+8 <= size {
		chunkType := u16(data, pos)
		chunkHeaderSize := int(u16(data, pos+2))
		chunkSize := int(u32(data, pos+4))
		if chunkSize < 8 || pos+chunkSize > size {
			break
		}
		chunk := data[pos : pos+chunkSize]
		switch chunkType {
		case axmlChunkStringPool:
			pool = parseStringPool(chunk)
		case axmlChunkResourceMap:
			start := chunkHeaderSize
			if start < 8 {
				start = 8
			}
			for off := start; off+4 <= len(chunk); off += 4 {
				resIDs = append(resIDs, u32(chunk, off))
			}
		case axmlChunkStartElement:
			ext := chunkHeaderSize
			if ext+20 > len(chunk) {
				break
			}
			nameIdx := int(u32(chunk, ext+4))
			tag := poolString(pool, nameIdx)
			if tag != "" && tag != "manifest" {
				// 进入其他元素说明 manifest 已结束。
				if len(pool) > 0 {
					return out
				}
				break
			}
			if tag == "manifest" {
				attrStart := int(u16(chunk, ext+8))
				attrSize := int(u16(chunk, ext+10))
				attrCount := int(u16(chunk, ext+12))
				if attrSize < 20 {
					attrSize = 20
				}
				base := ext + attrStart
				for i := 0; i < attrCount; i++ {
					off := base + i*attrSize
					if off+20 > len(chunk) {
						break
					}
					a := axmlAttr{
						name:      poolString(pool, int(u32(chunk, off+4))),
						rawValue:  u32(chunk, off+8),
						valueType: chunk[off+15],
						valueData: u32(chunk, off+16),
					}
					if idx := int(u32(chunk, off+4)); idx >= 0 && idx < len(resIDs) {
						a.resID = resIDs[idx]
					}
					readStringAttr := func() string {
						if a.valueType == 0x03 { // TYPE_STRING
							if s := poolString(pool, int(a.valueData)); s != "" {
								return s
							}
						}
						if hasRawValue(a.rawValue) {
							return poolString(pool, int(a.rawValue))
						}
						return ""
					}
					switch {
					case a.name == "package":
						if s := readStringAttr(); s != "" {
							out.PackageName = s
						}
					case a.resID == attrVersionCodeResID || a.name == "versionCode":
						if hasRawValue(a.rawValue) {
							if n, err := strconv.ParseInt(poolString(pool, int(a.rawValue)), 10, 64); err == nil {
								out.VersionCode = n
							}
						} else {
							out.VersionCode = int64(int32(a.valueData))
						}
					case a.resID == attrVersionNameResID || a.name == "versionName":
						if s := readStringAttr(); s != "" {
							out.VersionName = s
						}
					}
				}
				return out
			}
		}
		pos += chunkSize
	}
	return out
}

func parseStringPool(chunk []byte) []string {
	if len(chunk) < 28 {
		return nil
	}
	count := int(u32(chunk, 8))
	flags := u32(chunk, 16)
	stringsStart := int(u32(chunk, 20))
	if count <= 0 || stringsStart < 0 || stringsStart >= len(chunk) {
		return nil
	}
	utf8Flag := flags&(1<<8) != 0
	headerSize := int(u16(chunk, 2))
	if headerSize < 28 || headerSize+count*4 > len(chunk) {
		return nil
	}
	out := make([]string, 0, count)
	for i := 0; i < count; i++ {
		off := int(u32(chunk, headerSize+i*4))
		p := stringsStart + off
		if p < 0 || p >= len(chunk) {
			out = append(out, "")
			continue
		}
		s, ok := decodePoolString(chunk, p, utf8Flag)
		if !ok {
			out = append(out, "")
			continue
		}
		out = append(out, s)
	}
	return out
}

func decodePoolString(chunk []byte, p int, utf8Flag bool) (string, bool) {
	if utf8Flag {
		// 先读 UTF-16 字符数（1 或 2 字节），再读 UTF-8 字节数（1 或 2 字节）。
		_, p2, ok := readPoolLen8(chunk, p)
		if !ok {
			return "", false
		}
		byteLen, p3, ok := readPoolLen8(chunk, p2)
		if !ok || p3+byteLen > len(chunk) {
			return "", false
		}
		return string(chunk[p3 : p3+byteLen]), true
	}
	p2 := p
	u := uint16(0)
	if p2+2 > len(chunk) {
		return "", false
	}
	u = binary.LittleEndian.Uint16(chunk[p2:])
	p2 += 2
	length := int(u)
	if u&0x8000 != 0 {
		if p2+2 > len(chunk) {
			return "", false
		}
		u2 := binary.LittleEndian.Uint16(chunk[p2:])
		p2 += 2
		length = int(u&0x7fff)<<16 | int(u2)
	}
	if p2+length*2 > len(chunk) {
		return "", false
	}
	units := make([]uint16, length)
	for i := 0; i < length; i++ {
		units[i] = binary.LittleEndian.Uint16(chunk[p2+i*2:])
	}
	return string(utf16.Decode(units)), true
}

func readPoolLen8(chunk []byte, p int) (int, int, bool) {
	if p >= len(chunk) {
		return 0, p, false
	}
	b := chunk[p]
	if b&0x80 != 0 {
		if p+1 >= len(chunk) {
			return 0, p, false
		}
		return int(b&0x7f)<<8 | int(chunk[p+1]), p + 2, true
	}
	return int(b), p + 1, true
}

func hasRawValue(idx uint32) bool {
	return idx != 0 && idx != 0xFFFFFFFF
}

func poolString(pool []string, idx int) string {
	if idx < 0 || idx >= len(pool) {
		return ""
	}
	return pool[idx]
}

func u16(b []byte, off int) uint16 {
	if off < 0 || off+2 > len(b) {
		return 0
	}
	return binary.LittleEndian.Uint16(b[off:])
}

func u32(b []byte, off int) uint32 {
	if off < 0 || off+4 > len(b) {
		return 0
	}
	return binary.LittleEndian.Uint32(b[off:])
}