package diag

import (
	"strings"
	"testing"
)

// 脱敏是「凭据不外发」的最后一道闸门，逐条锁定已修复过的漏网写法。
func TestRedactForAICredentials(t *testing.T) {
	cases := []struct {
		name string
		in   string
		// 必须从输出中消失的片段（凭据原文）
		secrets []string
	}{
		{
			name:    "京东 Cookie 键值对（下划线写法曾整条漏网）",
			in:      "登录失败 pt_key=AAJabc123XYZ; pt_pin=jd_user_001",
			secrets: []string{"AAJabc123XYZ", "jd_user_001"},
		},
		{
			name:    "ha_token 下划线写法曾漏网",
			in:      "配置 ha_token=abcdef123456789 后重连",
			secrets: []string{"abcdef123456789"},
		},
		{
			name:    "带 Cookie 前缀的整行",
			in:      "Cookie: pt_key=AAJabc123XYZ; pt_pin=jd_user",
			secrets: []string{"AAJabc123XYZ", "jd_user"},
		},
		{
			name:    "Authorization Bearer 头",
			in:      "Authorization: Bearer sk-abcdefghijklmnopqrst",
			secrets: []string{"sk-abcdefghijklmnopqrst"},
		},
		{
			name:    "键值对 api_key",
			in:      `{"api_key":"sk-proj-abcdefghijklmnop"}`,
			secrets: []string{"sk-proj-abcdefghijklmnop"},
		},
		{
			name:    "裸 OpenAI 密钥（无 key= 前缀）",
			in:      "我的 key 是 sk-proj-abcdefghijklmnop 帮我看看",
			secrets: []string{"sk-proj-abcdefghijklmnop"},
		},
		{
			name:    "裸 GitHub Token",
			in:      "export TOKEN=ghp_abcdefghijklmnopqrstuvwx",
			secrets: []string{"ghp_abcdefghijklmnopqrstuvwx"},
		},
		{
			name:    "裸 AWS Access Key",
			in:      "AKIAIOSFODNN7EXAMPLE 失效了",
			secrets: []string{"AKIAIOSFODNN7EXAMPLE"},
		},
		{
			name:    "password 键值对",
			in:      "password: hunter2",
			secrets: []string{"hunter2"},
		},
		{
			name:    "JWT",
			in:      "token 是 eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.abc",
			secrets: []string{"eyJhbGciOiJIUzI1NiJ9"},
		},
		{
			name:    "邮箱与手机号",
			in:      "用户 alice@example.com 电话 13800138000",
			secrets: []string{"alice@example.com", "13800138000"},
		},
		{
			name:    "IP 与 MAC",
			in:      "来自 192.168.1.23 的设备 aa:bb:cc:dd:ee:ff 离线",
			secrets: []string{"192.168.1.23", "aa:bb:cc:dd:ee:ff"},
		},
		{
			name:    "URL 路径中的账号",
			in:      "GET /api/v1/users/alice 500",
			secrets: []string{"/users/alice"},
		},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			got := RedactForAI(c.in, nil)
			for _, s := range c.secrets {
				if strings.Contains(got, s) {
					t.Fatalf("凭据未脱敏：%q 仍出现在 %q", s, got)
				}
			}
		})
	}
}

// 已知用户名（含中文）必须被屏蔽，且长账号优先匹配。
func TestRedactForAIMasksKnownNames(t *testing.T) {
	got := RedactForAI("alice 与 张三 同时登录，alice 重连失败", []string{"alice", "张三"})
	if strings.Contains(got, "alice") || strings.Contains(got, "张三") {
		t.Fatalf("已知账号未被屏蔽: %q", got)
	}
}

// 脱敏不能误伤正常业务文本：卡片生成 prompt 里的代码片段与行情数字必须原样保留。
func TestRedactForAIKeepsBenignText(t *testing.T) {
	benign := []string{
		"现价 1010.25 元/克，评分 5/7，止损 990.50",
		"localStorage.setItem('token', getToken())",
		"生成一个登录页，包含用户名与密码输入框",
	}
	for _, s := range benign {
		if got := RedactForAI(s, nil); got != s {
			t.Fatalf("正常文本被误改：\n输入 %q\n输出 %q", s, got)
		}
	}
}

// 日志入库阶段就要抹掉凭证，避免明文进数据库后再被别的路径读出去。
func TestSanitizeStripsCredentials(t *testing.T) {
	got := sanitize("api_key=sk-abcdefghijklmnop ha_token=abcdef123456 出错了")
	if strings.Contains(got, "sk-abcdefghijklmnop") || strings.Contains(got, "abcdef123456") {
		t.Fatalf("入库日志仍含凭证: %q", got)
	}
}

func TestSanitizeTruncatesLongMessage(t *testing.T) {
	got := sanitize(strings.Repeat("啊", maxMsgLen))
	if len(got) <= maxMsgLen {
		t.Fatalf("超长消息未截断: len=%d", len(got))
	}
}
