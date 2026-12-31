package creator

import (
	"encoding/json"
	"html"
	"regexp"
	"strings"
)

var (
	rePreviewBR       = regexp.MustCompile(`(?i)<br\s*/?>`)
	rePreviewCellEnd  = regexp.MustCompile(`(?i)</t[dh]>`)
	rePreviewBlockEnd = regexp.MustCompile(`(?i)</(p|div|li|h[1-4]|tr|blockquote|pre|ul|ol|table)>`)
	rePreviewTag      = regexp.MustCompile(`(?s)<[^>]+>`)
	rePreviewSpaces   = regexp.MustCompile(`[ \t]+`)
	rePreviewBlank    = regexp.MustCompile(`\n{3,}`)
)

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
