package handler

import (
	"archive/zip"
	"bytes"
	"encoding/binary"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
)

// buildTestManifest 构造一个最小可解析的二进制 AndroidManifest.xml（仅用于解析测试）。
func buildTestManifest(packageName, versionName string, versionCode int64) []byte {
	strs := []string{"manifest", "versionCode", "versionName", versionName, "package", packageName}
	var poolData bytes.Buffer
	offsets := make([]uint32, len(strs))
	for i, s := range strs {
		offsets[i] = uint32(poolData.Len())
		poolData.WriteByte(byte(len(s))) // utf16 字符数（测试串均为 ASCII）
		poolData.WriteByte(byte(len(s))) // utf8 字节数
		poolData.WriteString(s)
		poolData.WriteByte(0)
	}
	stringPool := new(bytes.Buffer)
	spSize := 28 + 4*len(strs) + poolData.Len()
	writeU16(stringPool, axmlChunkStringPool)
	writeU16(stringPool, 28)
	writeU32(stringPool, uint32(spSize))
	writeU32(stringPool, uint32(len(strs)))
	writeU32(stringPool, 0)
	writeU32(stringPool, 1<<8) // UTF8_FLAG
	writeU32(stringPool, uint32(28+4*len(strs)))
	writeU32(stringPool, 0)
	for _, off := range offsets {
		writeU32(stringPool, off)
	}
	stringPool.Write(poolData.Bytes())

	resIDs := []uint32{0, attrVersionCodeResID, attrVersionNameResID, 0, 0, 0}
	resourceMap := new(bytes.Buffer)
	writeU16(resourceMap, axmlChunkResourceMap)
	writeU16(resourceMap, 8)
	writeU32(resourceMap, uint32(8+4*len(resIDs)))
	for _, id := range resIDs {
		writeU32(resourceMap, id)
	}

	attr := func(nameIdx uint32, raw uint32, dataType byte, data uint32) []byte {
		b := new(bytes.Buffer)
		writeU32(b, 0xFFFFFFFF) // ns
		writeU32(b, nameIdx)
		writeU32(b, raw)
		writeU16(b, 8) // typedValue.size
		b.WriteByte(0)
		b.WriteByte(dataType)
		writeU32(b, data)
		return b.Bytes()
	}
	attrs := append(
		attr(1, 0xFFFFFFFF, 0x10, uint32(versionCode)),
		attr(2, 3, 0x03, 3)...,
	)
	attrs = append(attrs, attr(4, 5, 0x03, 5)...)
	startElem := new(bytes.Buffer)
	writeU16(startElem, axmlChunkStartElement)
	writeU16(startElem, 16)
	writeU32(startElem, uint32(16+20+len(attrs)))
	writeU32(startElem, 1)          // lineNumber
	writeU32(startElem, 0xFFFFFFFF) // comment
	writeU32(startElem, 0xFFFFFFFF) // ns
	writeU32(startElem, 0)          // tag name index -> manifest
	writeU16(startElem, 20)         // attributeStart
	writeU16(startElem, 20)         // attributeSize
	writeU16(startElem, 3)          // attributeCount
	writeU16(startElem, 0)
	writeU16(startElem, 0)
	writeU16(startElem, 0)
	startElem.Write(attrs)

	total := 8 + stringPool.Len() + resourceMap.Len() + startElem.Len()
	out := new(bytes.Buffer)
	writeU16(out, axmlChunkXML)
	writeU16(out, 8)
	writeU32(out, uint32(total))
	out.Write(stringPool.Bytes())
	out.Write(resourceMap.Bytes())
	out.Write(startElem.Bytes())
	return out.Bytes()
}

func writeU16(b *bytes.Buffer, v uint16) {
	var tmp [2]byte
	binary.LittleEndian.PutUint16(tmp[:], v)
	b.Write(tmp[:])
}

func writeU32(b *bytes.Buffer, v uint32) {
	var tmp [4]byte
	binary.LittleEndian.PutUint32(tmp[:], v)
	b.Write(tmp[:])
}

func writeTestAPK(t *testing.T, path, versionName string, versionCode int64) {
	t.Helper()
	writeTestAPKWithPackage(t, path, nativeAppPackage, versionName, versionCode)
}

func writeTestAPKWithPackage(t *testing.T, path, packageName, versionName string, versionCode int64) {
	t.Helper()
	f, err := os.Create(path)
	if err != nil {
		t.Fatal(err)
	}
	zw := zip.NewWriter(f)
	w, err := zw.Create("AndroidManifest.xml")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := w.Write(buildTestManifest(packageName, versionName, versionCode)); err != nil {
		t.Fatal(err)
	}
	if err := zw.Close(); err != nil {
		t.Fatal(err)
	}
	if err := f.Close(); err != nil {
		t.Fatal(err)
	}
}

func TestParseManifestBinaryAXML(t *testing.T) {
	meta := parseManifestInfo(buildTestManifest(nativeAppPackage, "0.0.2", 2))
	if meta.PackageName != nativeAppPackage || meta.VersionName != "0.0.2" || meta.VersionCode != 2 {
		t.Fatalf("got %+v, want package=%s versionName=0.0.2 code=2", meta, nativeAppPackage)
	}
}

func TestScanReleaseAPKPicksHighestVersion(t *testing.T) {
	dir := t.TempDir()
	writeTestAPK(t, filepath.Join(dir, "old.apk"), "0.0.1", 1)
	writeTestAPK(t, filepath.Join(dir, "new.apk"), "0.0.2", 2)
	// 旧 WebView 壳 / 其它应用的高版本号 APK：包名不匹配，必须跳过而不是被选中
	writeTestAPKWithPackage(t, filepath.Join(dir, "legacy-web.apk"), "cn.stickykee.app", "1.6.99", 9999)
	writeTestAPK(t, filepath.Join(dir, "broken.apk"), "9.9.9", 999)
	// 破坏 zip，确保扫描时被跳过而不是误选成最高版本
	if err := os.WriteFile(filepath.Join(dir, "broken.apk"), []byte("not a zip"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dir, "empty.apk"), nil, 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dir, "notes.txt"), []byte("ignore"), 0o644); err != nil {
		t.Fatal(err)
	}

	got := scanReleaseAPK(dir)
	if got == nil {
		t.Fatal("expected an apk, got nil")
	}
	if got.Version != "0.0.2" || got.VersionCode != 2 || filepath.Base(got.Path) != "new.apk" {
		t.Fatalf("got %+v, want new.apk 0.0.2 / 2", got)
	}
}

func TestScanReleaseAPKEmptyOrMissing(t *testing.T) {
	if got := scanReleaseAPK(filepath.Join(t.TempDir(), "missing")); got != nil {
		t.Fatalf("expected nil for missing dir, got %+v", got)
	}
	if got := scanReleaseAPK(t.TempDir()); got != nil {
		t.Fatalf("expected nil for empty dir, got %+v", got)
	}
}

func TestResolveAPKRejectsNonNativePackage(t *testing.T) {
	rel := t.TempDir()
	writeTestAPKWithPackage(t, filepath.Join(rel, "webview.apk"), "cn.stickykee.app", "1.6.99", 9999)
	legacy := filepath.Join(t.TempDir(), "legacy-web.apk")
	writeTestAPKWithPackage(t, legacy, "cn.stickykee.app", "1.6.98", 9998)
	t.Setenv("SN_RELEASE_DIR", rel)
	t.Setenv("SN_APK_FILE", legacy)
	if got := resolveAPK(); got != nil {
		t.Fatalf("expected non-native apk to be rejected, got %+v", got)
	}
}

func TestResolveAPKPrefersReleaseDir(t *testing.T) {
	rel := t.TempDir()
	writeTestAPK(t, filepath.Join(rel, "hot.apk"), "0.0.3", 3)
	legacy := filepath.Join(t.TempDir(), "legacy.apk")
	writeTestAPK(t, legacy, "0.0.2", 2)
	t.Setenv("SN_RELEASE_DIR", rel)
	t.Setenv("SN_APK_FILE", legacy)
	got := resolveAPK()
	if got == nil || got.Version != "0.0.3" || got.Path != filepath.Join(rel, "hot.apk") {
		t.Fatalf("got %+v, want hot.apk 0.0.3", got)
	}
}

func TestAppInfoAndDownloadFromReleaseDir(t *testing.T) {
	rel := t.TempDir()
	apkPath := filepath.Join(rel, "client-new.apk")
	writeTestAPK(t, apkPath, "0.0.2", 2)
	t.Setenv("SN_RELEASE_DIR", rel)
	t.Setenv("SN_APK_FILE", "")
	t.Setenv("SN_STATIC_DIR", "")

	rec := httptest.NewRecorder()
	AppInfo(rec, httptest.NewRequest(http.MethodGet, "/api/v1/app/info", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("info status=%d", rec.Code)
	}
	if got := rec.Header().Get("Cache-Control"); got != "no-store" {
		t.Fatalf("Cache-Control=%q", got)
	}
	var env struct {
		Data struct {
			Version      string `json:"version"`
			VersionCode  int64  `json:"versionCode"`
			APKAvailable bool   `json:"apkAvailable"`
			DownloadURL  string `json:"downloadUrl"`
			Backend      string `json:"backendVersion"`
		} `json:"data"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &env); err != nil {
		t.Fatal(err)
	}
	if env.Data.Version != "0.0.2" || env.Data.VersionCode != 2 || !env.Data.APKAvailable {
		t.Fatalf("unexpected info data: %+v", env.Data)
	}
	if env.Data.DownloadURL != "/api/v1/app/download" {
		t.Fatalf("downloadUrl=%q", env.Data.DownloadURL)
	}
	want, err := os.ReadFile(apkPath)
	if err != nil {
		t.Fatal(err)
	}
	rec2 := httptest.NewRecorder()
	AppDownload(rec2, httptest.NewRequest(http.MethodGet, "/api/v1/app/download", nil))
	if rec2.Code != http.StatusOK {
		t.Fatalf("download status=%d body=%s", rec2.Code, rec2.Body.String())
	}
	if !bytes.Equal(rec2.Body.Bytes(), want) {
		t.Fatalf("downloaded apk bytes mismatch (%d vs %d)", rec2.Body.Len(), len(want))
	}
}

func TestCompareVersionNames(t *testing.T) {
	cases := []struct {
		a, b string
		want int
	}{
		{"0.0.2", "0.0.1", 1},
		{"1.2.10", "1.2.9", 1},
		{"1.2.0", "1.2", 0},
		{"0.0.1", "0.0.2", -1},
	}
	for _, c := range cases {
		if got := compareVersionNames(c.a, c.b); got != c.want {
			t.Errorf("compare(%q,%q)=%d want %d", c.a, c.b, got, c.want)
		}
	}
}