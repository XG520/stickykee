// Command creator-probe 只读探针：用已保存的京东金融凭据验证京东金融创作者中心 API。
//
// 用途（一次性验证，验证完可删除）：
//  1. 从 server/data/stickykee.db 的 user_prefs 表读取 jd_finance 凭据（AES-256-GCM 解密）；
//  2. 携带该 Cookie 只读调用 gcp.jr.jd.com 创作者中心账号接口；
//  3. 只打印状态码、账号摘要与凭据指纹，绝不打印 Cookie 原文。
package main

import (
	"context"
	"database/sql"
	"encoding/json"
	"fmt"
	"net/http"
	"os"
	"strings"
	"time"

	_ "modernc.org/sqlite"

	"stickykee/server/internal/secure"
)

type cred struct {
	V       int    `json:"v"`
	Cipher  string `json:"ct"`
	Cookie  string `json:"cookie"`
	SavedAt int64  `json:"saved_at"`
}

func main() {
	dataDir := `D:\trae-server\stickykee\server\data`
	os.Setenv(secure.DataKeyFileEnv, dataDir+`\.data_key`)

	k, err := secure.LoadOrCreateKeyring()
	if err != nil {
		fatal(err)
	}
	fmt.Println("keyring:", k.Source())

	db, err := sql.Open("sqlite", "file:"+dataDir+`/stickykee.db?mode=ro`)
	if err != nil {
		fatal(err)
	}
	defer db.Close()

	rows, err := db.Query(`SELECT username, value FROM user_prefs WHERE key = 'jd_finance'`)
	if err != nil {
		fatal(err)
	}
	defer rows.Close()

	found := false
	for rows.Next() {
		found = true
		var username, value string
		if err := rows.Scan(&username, &value); err != nil {
			fatal(err)
		}
		var c cred
		if err := json.Unmarshal([]byte(value), &c); err != nil {
			fmt.Printf("[%s] 凭据解析失败: %v\n", username, err)
			continue
		}
		cookie := ""
		if c.Cipher != "" {
			cookie, err = k.OpenText(c.Cipher)
			if err != nil {
				fmt.Printf("[%s] 解密失败: %v\n", username, err)
				continue
			}
		} else {
			cookie = c.Cookie
		}
		fmt.Printf("[%s] v=%d saved_at=%s fp=%s cookieLen=%d keys=%s\n",
			username, c.V, time.UnixMilli(c.SavedAt).Format("2006-01-02 15:04"),
			secure.SecretFingerprint(cookie), len(cookie), cookieKeys(cookie))

		// 只读验证：创作者中心账号接口
		getAccount(cookie, nil)
	}
	if !found {
		fmt.Println("user_prefs 中没有 jd_finance 凭据")
		return
	}
}

// cookieKeys 只返回 Cookie 中的键名（不含值），用于确认会话 Cookie 是否齐全。
func cookieKeys(cookie string) string {
	var names []string
	for _, part := range strings.Split(cookie, ";") {
		part = strings.TrimSpace(part)
		if part == "" {
			continue
		}
		i := strings.Index(part, "=")
		if i > 0 {
			names = append(names, part[:i])
		} else {
			names = append(names, part)
		}
	}
	return strings.Join(names, ",")
}

func getAccount(cookie string, extra map[string]string) {
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet,
		"https://gcp.jr.jd.com/creatorservice/account/current/account", nil)
	if err != nil {
		fatal(err)
	}
	req.Header.Set("Cookie", cookie)
	req.Header.Set("Accept", "application/json, text/plain, */*")
	req.Header.Set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
	req.Header.Set("Referer", "https://creator.jr.jd.com/")
	req.Header.Set("Origin", "https://creator.jr.jd.com")
	for kk, vv := range extra {
		req.Header.Set(kk, vv)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		fmt.Println("  GET account 失败:", err)
		return
	}
	defer resp.Body.Close()
	buf := make([]byte, 2048)
	n, _ := resp.Body.Read(buf)
	body := string(buf[:n])
	if len(body) > 400 {
		body = body[:400] + "…"
	}
	fmt.Printf("  GET account → %s\n  body: %s\n", resp.Status, body)
}

func fatal(err error) {
	fmt.Fprintln(os.Stderr, "fatal:", err)
	os.Exit(1)
}
