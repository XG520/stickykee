package creator

import (
	"encoding/json"
	"html"
	"regexp"
	"strconv"
	"strings"
)

var (
	rePreviewBR        = regexp.MustCompile(`(?i)<br\s*/?>`)
	rePreviewCellEnd   = regexp.MustCompile(`(?i)</t[dh]>`)
	rePreviewBlockEnd  = regexp.MustCompile(`(?i)</(p|div|li|h[1-4]|tr|blockquote|pre|ul|ol|table)>`)
	rePreviewTag       = regexp.MustCompile(`(?s)<[^>]+>`)
	rePreviewSpaces    = regexp.MustCompile(`[ \t]+`)
	rePreviewBlank     = regexp.MustCompile(`\n{3,}`)
	rePreviewListToken = regexp.MustCompile(`(?i)<(/?)(ol|ul|li)(?:\s[^>]*)?>`)
)

type previewListState struct {
	kind string
	n    int
}

// previewListMarkers 在纯文本预览中补回列表序号/圆点，避免剥掉标签后只剩正文或列表层次丢失。
func previewListMarkers(s string) string {
	var stack []previewListState
	return rePreviewListToken.ReplaceAllStringFunc(s, func(tag string) string {
		m := rePreviewListToken.FindStringSubmatch(tag)
		closing := m[1] == "/"
		kind := strings.ToLower(m[2])
		switch kind {
		case "ol", "ul":
			if closing {
				if len(stack) > 0 {
					stack = stack[:len(stack)-1]
				}
				return tag
			}
			stack = append(stack, previewListState{kind: kind})
			return tag
		case "li":
			if closing || len(stack) == 0 {
				return tag
			}
			top := &stack[len(stack)-1]
			if top.kind == "ol" {
				top.n++
				return tag + strconv.Itoa(top.n) + ". "
			}
			return tag + "• "
		}
		return tag
	})
}

// PreviewText 把量化报告 Markdown（与发布时同一套转换结果）转成可读纯文本，
// 供发布前预览「实际要发出去的文字」，不改变任何发布内容。
func PreviewText(markdown string) string {
	raw, err := MarkdownToElements(markdown)
	if err != nil {
		return strings.TrimSpace(markdown)
	}
	var els []struct {
		Type    int    `json:"type"`
		Content string `json:"content"`
		Source  string `json:"source"`
	}
	if err := json.Unmarshal([]byte(raw), &els); err != nil {
		return strings.TrimSpace(markdown)
	}
	var b strings.Builder
	for _, el := range els {
		if el.Type == 8 {
			if el.Source != "" {
				b.WriteString("[图片] ")
				b.WriteString(el.Source)
				b.WriteString("\n\n")
			}
			continue
		}
		s := el.Content
		s = previewListMarkers(s)
		s = rePreviewBR.ReplaceAllString(s, "\n")
		s = rePreviewCellEnd.ReplaceAllString(s, " | ")
		s = rePreviewBlockEnd.ReplaceAllString(s, "\n")
		s = rePreviewTag.ReplaceAllString(s, "")
		s = html.UnescapeString(s)
		s = strings.ReplaceAll(s, "\u00a0", " ")
		var lines []string
		for _, ln := range strings.Split(s, "\n") {
			ln = strings.TrimSpace(rePreviewSpaces.ReplaceAllString(ln, " "))
			if ln != "" {
				lines = append(lines, ln)
			}
		}
		if len(lines) == 0 {
			continue
		}
		b.WriteString(strings.Join(lines, "\n"))
		b.WriteString("\n\n")
	}
	out := rePreviewBlank.ReplaceAllString(b.String(), "\n\n")
	return strings.TrimSpace(out)
}
