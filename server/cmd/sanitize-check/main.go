// sanitize-check 提交前脱敏自检工具。
//
// 仓库是公开的，账单 / 凭据 / 设备令牌一旦提交就等同于公开。
// 本工具扫描 git 跟踪的文本文件，命中订单号、身份证、手机号、令牌等模式时非零退出，
// 用于 local pre-commit 钩子或 CI 拦一道闸。
//
// 用法：
//
//	go run ./cmd/sanitize-check               # 扫描 git 跟踪的文件
//	go run ./cmd/sanitize-check -all          # 连同工作区未跟踪文件一起扫
//	go run ./cmd/sanitize-check -allow x.csv  # 额外放行某路径（可重复）
//
// 说明：mock 样例统一带 MOCK / EXAMPLE 标记，命中这些标记的行会跳过，
// 所以脱敏样例文件可以正常入库。
package main

import (
	"bytes"
	"flag"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strings"
)

type rule struct {
	name string
	re   *regexp.Regexp
}

var rules = []rule{
	{"身份证号", regexp.MustCompile(`\b\d{17}[\dXx]\b`)},
	{"银行卡/长数字串(15-24位)", regexp.MustCompile(`\b\d{15,24}\b`)},
	{"手机号", regexp.MustCompile(`\b1[3-9]\d{9}\b`)},
	{"Bearer 令牌", regexp.MustCompile(`Bearer\s+[A-Za-z0-9._\-]{20,}`)},
	{"OpenAI 风格密钥", regexp.MustCompile(`\bsk-[A-Za-z0-9]{16,}`)},
	{"GitHub 令牌", regexp.MustCompile(`\bgh[pousr]_[A-Za-z0-9]{20,}`)},
	{"云厂商 AccessKey", regexp.MustCompile(`\b(?:AKID|LTAI|AKIA)[0-9A-Za-z]{12,}`)},
	{"私钥", regexp.MustCompile(`BEGIN (?:RSA |EC |OPENSSH |PGP )?PRIVATE KEY`)},
	// 京东登录态：真实的 pt_key 值是 40+ 位随机串，模板写法（pt_key=${pk} / pt_key=...）不会命中。
	{"京东 Cookie(pt_key)", regexp.MustCompile(`pt_key=\s*[A-Za-z0-9_\-]{16,}`)},
	{"京东设备指纹", regexp.MustCompile(`3AB9D23F7A4B3C9B=\s*[A-Za-z0-9\-]{16,}`)},
	// 无线 ADB 服务名形如 adb-<随机串>-<随机串>._adb-tls-connect._tcp，泄露即可直连他人设备。
	{"无线调试服务名", regexp.MustCompile(`adb-[a-z0-9]{6,}-[A-Za-z0-9_\-]{4,}`)},
	// 邮箱：顶级域必须是≥2 位纯字母，避免把 npm 的「包名@版本」(vue@3.5.47) 当成邮箱。
	{"邮箱地址", regexp.MustCompile(`[\w.+\-]+@[\w\-]+(?:\.[\w\-]+)*\.[a-zA-Z]{2,6}\b`)},
}

// allowPatterns 行内出现这些片段时视为模板 / 占位，不做判定：
// 覆盖 pt_key=${pk}、threeAB9D23F7A4B3C9B=...</...>、adb-**** 这类写法。
var allowPatterns = []*regexp.Regexp{
	regexp.MustCompile(`\$\{`),
	regexp.MustCompile(`<\s*[^>]{1,20}\s*>`),
	regexp.MustCompile(`\.\.\.`),
}

// 命中行里出现这些标记就视为 mock，跳过。
var mockMarkers = []string{"MOCK", "EXAMPLE", "REDACTED", "<订单号>", "<手机号>", "xxx"}

var skipDirs = []string{"node_modules", "build", ".git", "dist", ".gradle", "vendor"}

// 第三方静态资源（3D 模型 / 图标 / 地图数据）里数字极多，且与用户数据无关，整目录跳过。
var skipPrefixes = []string{
	"app/public/",
	"app/dist/",
	"release/",
	"docs/prototype-screens/",
}

var extraAllow = map[string]bool{}

func main() {
	all := flag.Bool("all", false, "连同未跟踪的工作区文件一起扫描")
	allow := flag.String("allow", "", "额外放行的路径前缀，多个用逗号分隔")
	flag.Parse()
	if *allow != "" {
		for _, p := range strings.Split(*allow, ",") {
			if p = strings.TrimSpace(p); p != "" {
				extraAllow[p] = true
			}
		}
	}

	files, err := listFiles(*all)
	if err != nil {
		fmt.Fprintf(os.Stderr, "收集文件失败：%v\n", err)
		os.Exit(2)
	}
	hits := 0
	for _, f := range files {
		if skipFile(f) {
			continue
		}
		data, err := os.ReadFile(f)
		if err != nil || len(data) == 0 || len(data) > 4<<20 || bytes.IndexByte(data, 0) >= 0 {
			continue
		}
		hits += scanFile(f, string(data))
	}
	if hits > 0 {
		fmt.Printf("\n发现 %d 处疑似敏感数据，已阻止提交。\n", hits)
		fmt.Println("处理方式：把真实值换成 MOCK 样例，或在行内加 MOCK / EXAMPLE 标记；确属误报可加 -allow。")
		os.Exit(1)
	}
	fmt.Printf("脱敏检查通过（扫描 %d 个文件）。\n", len(files))
}

func listFiles(all bool) ([]string, error) {
	root, err := repoRoot()
	if err != nil {
		return nil, err
	}
	args := []string{"-C", root, "ls-files", "-z"}
	if all {
		args = []string{"-C", root, "ls-files", "-z", "--cached", "--others", "--exclude-standard"}
	}
	cmd := exec.Command("git", args...)
	out, err := cmd.Output()
	if err != nil {
		return nil, err
	}
	parts := strings.Split(string(out), "\x00")
	files := make([]string, 0, len(parts))
	for _, p := range parts {
		if p != "" {
			files = append(files, filepath.Join(root, p))
		}
	}
	return files, nil
}

// repoRoot 支持在 server/ 子目录里直接 `go run ./cmd/sanitize-check`。
func repoRoot() (string, error) {
	out, err := exec.Command("git", "rev-parse", "--show-toplevel").Output()
	if err != nil {
		return "", err
	}
	return strings.TrimSpace(string(out)), nil
}

func skipFile(path string) bool {
	clean := filepath.ToSlash(path)
	for _, d := range skipDirs {
		if strings.Contains(clean, "/"+d+"/") {
			return true
		}
	}
	for _, p := range skipPrefixes {
		if strings.Contains(clean, "/"+strings.TrimSuffix(p, "/")+"/") {
			return true
		}
	}
	// 锁文件里全是「包名@版本」，不含用户数据，扫了只有噪声。
	switch {
	case strings.HasSuffix(clean, "pnpm-lock.yaml"),
		strings.HasSuffix(clean, "package-lock.json"),
		strings.HasSuffix(clean, "yarn.lock"),
		strings.HasSuffix(clean, "go.sum"):
		return true
	}
	for p := range extraAllow {
		if strings.Contains(clean, "/"+p) || strings.HasPrefix(clean, p) {
			return true
		}
	}
	switch strings.ToLower(filepath.Ext(clean)) {
	case ".png", ".jpg", ".jpeg", ".gif", ".webp", ".ico", ".apk", ".jar", ".zip", ".gz", ".mp4", ".woff", ".woff2", ".ttf", ".db":
		return true
	}
	return false
}

func scanFile(path, content string) int {
	display := path
	if cwd, err := os.Getwd(); err == nil {
		if rel, err := filepath.Rel(cwd, path); err == nil {
			display = filepath.ToSlash(rel)
		}
	}
	hits := 0
	for i, line := range strings.Split(content, "\n") {
		if isMockLine(line) {
			continue
		}
		for _, r := range rules {
			idx := r.re.FindStringIndex(line)
			if idx == nil {
				continue
			}
			loc := line[idx[0]:idx[1]]
			if noiseNumber(loc) || (isAllDigits(loc) && isDecimalPart(line, idx[0], idx[1])) {
				continue
			}
			fmt.Printf("%s:%d  [%s] %s\n", display, i+1, r.name, mask(loc))
			hits++
			break // 一行只报一次，避免订单号被身份证规则重复计
		}
	}
	return hits
}

func isMockLine(line string) bool {
	for _, m := range mockMarkers {
		if strings.Contains(line, m) {
			return true
		}
	}
	for _, re := range allowPatterns {
		if re.MatchString(line) {
			return true
		}
	}
	return false
}

// isAllDigits 判断片段是否全为数字（只有数字才可能落在浮点小数位上）。
func isAllDigits(s string) bool {
	if s == "" {
		return false
	}
	for i := 0; i < len(s); i++ {
		if s[i] < '0' || s[i] > '9' {
			return false
		}
	}
	return true
}

// isDecimalPart 判断命中片段是不是浮点数的小数部分（3D 模型、坐标表里满屏都是），
// 例如 0.7722345678901234 里的长数字串不是银行卡。
func isDecimalPart(line string, start, end int) bool {
	if start > 0 && line[start-1] == '.' {
		return true
	}
	if end < len(line) && line[end] == '.' {
		return true
	}
	return false
}

// noiseNumber 过滤明显不是敏感数据的数字：
//
//	· 全同字符（测试里的 99999999999999999999）
//	· 时间戳形态（13/16/19 位且以 1 开头的 Unix 时间）
func noiseNumber(s string) bool {
	if s == "" {
		return false
	}
	allNum := true
	first := s[0]
	same := true
	for i := 0; i < len(s); i++ {
		if s[i] < '0' || s[i] > '9' {
			allNum = false
		}
		if s[i] != first {
			same = false
		}
	}
	if !allNum {
		return false
	}
	if same {
		return true
	}
	if first == '1' && (len(s) == 13 || len(s) == 16 || len(s) == 19) {
		return true
	}
	return false
}

// mask 只暴露首尾，避免检查输出本身又成为新的泄露源。
func mask(s string) string {
	r := []rune(s)
	if len(r) <= 8 {
		return strings.Repeat("*", len(r))
	}
	return string(r[:4]) + strings.Repeat("*", len(r)-8) + string(r[len(r)-4:])
}
