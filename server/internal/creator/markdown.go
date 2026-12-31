package creator

import (
	"encoding/json"
	"bytes"
	"regexp"
	"strings"
)

// 把量化报告 Markdown 转成创作者中心文章正文。
//
// 正文载体是 elementList：JSON 字符串，元素 {type, content}，type=2 表示
// HTML 文本块（content 含完整块标签，如 <p>…</p>），与编辑器 getContent 的
// 输出形态一致（前端抓包实证）。
//
// 支持报告实际用到的 Markdown 子集：
//   - # / ## / ### 标题（映射 h1~h3）
//   - - 无序列表（含两级缩进）
//   - > 引用
//   - | 表格（转为逐行文本段，保证任意渲染器/编辑器都不丢内容）
//   - **加粗** 与 `行内代码`
//
// 刻意不用 <table>/<img> 等富标签：上游对正文标签的支持面未知，
// 纯文本降级在任何渲染器下都保真。

var (
	reBold  = regexp.MustCompile(`\*\*([^*]+)\*\*`)
	// 行内代码：成对反引号包裹（用 \x60 显式书写，避免与字符串引号混淆）
	reCode  = regexp.MustCompile("\x60([^\x60]+)\x60")
	reTable = regexp.MustCompile(`^\s*\|.*\|\s*$`)
)

// MarkdownToElements 生成 elementList（JSON 字符串）。
func MarkdownToElements(markdown string) (string, error) {
	type element struct {
		Type    int    `json:"type"`
		Content string `json:"content"`
	}
	blocks := markdownToBlocks(markdown)
	elements := make([]element, 0, len(blocks))
	for _, b := range blocks {
		elements = append(elements, element{Type: 2, Content: b})
	}
	var buf bytes.Buffer
	enc := json.NewEncoder(&buf)
	enc.SetEscapeHTML(false)
	if err := enc.Encode(elements); err != nil {
		return "", err
	}
	// Encoder 会追加换行，elementList 作为请求体内嵌 JSON 字符串时不应带尾换行。
	return strings.TrimSuffix(buf.String(), "\n"), nil
}

// markdownToBlocks 逐块解析，返回 HTML 块列表。
func markdownToBlocks(md string) []string {
	lines := strings.Split(strings.ReplaceAll(md, "\r\n", "\n"), "\n")
	var blocks []string
	i := 0
	for i < len(lines) {
		line := lines[i]
		trimmed := strings.TrimSpace(line)
		if trimmed == "" {
			i++
			continue
		}
		// 表格：连续的 | 行
		if reTable.MatchString(line) {
			var rows []string
			for i < len(lines) && reTable.MatchString(lines[i]) {
				rows = append(rows, strings.TrimSpace(lines[i]))
				i++
			}
			if html := tableToHTML(rows); html != "" {
				blocks = append(blocks, html)
			}
			continue
		}
		// 引用
		if strings.HasPrefix(trimmed, ">") {
			var quote []string
			for i < len(lines) && strings.HasPrefix(strings.TrimSpace(lines[i]), ">") {
				quote = append(quote, strings.TrimSpace(strings.TrimPrefix(strings.TrimSpace(lines[i]), ">")))
				i++
			}
			blocks = append(blocks, "<blockquote><p>"+strings.Join(inlineHTML(quote), "<br/>")+"</p></blockquote>")
			continue
		}
		// 无序列表（- 开头，2 空格一级缩进）
		if strings.HasPrefix(trimmed, "- ") {
			var items []listIndent
			for i < len(lines) {
				t := strings.TrimSpace(lines[i])
				if t == "" || !strings.HasPrefix(t, "- ") {
					break
				}
				indent := len(lines[i]) - len(strings.TrimLeft(lines[i], " "))
				items = append(items, listIndent{depth: indent / 2, text: strings.TrimPrefix(t, "- ")})
				i++
			}
			if html := listToHTML(items); html != "" {
				blocks = append(blocks, html)
			}
			continue
		}
		// 标题
		switch {
		case strings.HasPrefix(trimmed, "#### "):
			blocks = append(blocks, "<h3>"+inline(strings.TrimPrefix(trimmed, "#### "))+"</h3>")
			i++
		case strings.HasPrefix(trimmed, "### "):
			blocks = append(blocks, "<h3>"+inline(strings.TrimPrefix(trimmed, "### "))+"</h3>")
			i++
		case strings.HasPrefix(trimmed, "## "):
			blocks = append(blocks, "<h2>"+inline(strings.TrimPrefix(trimmed, "## "))+"</h2>")
			i++
		case strings.HasPrefix(trimmed, "# "):
			blocks = append(blocks, "<h1>"+inline(strings.TrimPrefix(trimmed, "# "))+"</h1>")
			i++
		default:
			// 普通段落：连续非空行合并为一个 <p>
			var para []string
			for i < len(lines) {
				t := strings.TrimSpace(lines[i])
				if t == "" {
					break
				}
				if strings.HasPrefix(t, "- ") || strings.HasPrefix(t, ">") ||
					strings.HasPrefix(t, "#") || reTable.MatchString(lines[i]) {
					break
				}
				para = append(para, t)
				i++
			}
			if len(para) > 0 {
				blocks = append(blocks, "<p>"+strings.Join(inlineHTML(para), "<br/>")+"</p>")
			}
		}
	}
	return blocks
}

type listIndent struct {
	depth int
	text  string
}

// listToHTML 渲染无序列表（最多两级嵌套，用栈跟踪每级未闭合的 <li>）。
func listToHTML(items []listIndent) string {
	var sb strings.Builder
	sb.WriteString("<ul>")
	depth := 0
	liOpen := []bool{false} // 每级当前 <li> 是否未闭合
	closeLi := func(level int) {
		if level < len(liOpen) && liOpen[level] {
			sb.WriteString("</li>")
			liOpen[level] = false
		}
	}
	for _, it := range items {
		if it.depth > depth {
			if it.depth-depth == 1 {
				sb.WriteString("<ul>")
				depth++
				liOpen = append(liOpen, false)
			} else {
				it.depth = depth // 更深的缩进平铺到当前层
			}
		} else if it.depth < depth {
			for depth > it.depth {
				closeLi(depth)
				sb.WriteString("</ul>")
				liOpen = liOpen[:len(liOpen)-1]
				depth--
			}
		}
		closeLi(depth)
		sb.WriteString("<li>" + inline(it.text))
		liOpen[depth] = true
	}
	closeLi(depth)
	for depth > 0 {
		sb.WriteString("</ul>")
		depth--
	}
	sb.WriteString("</ul>")
	return sb.String()
}

// tableToHTML 把 Markdown 表格转为逐行文本段（表头加粗），不依赖 <table> 标签。
func tableToHTML(rows []string) string {
	if len(rows) == 0 {
		return ""
	}
	splitRow := func(r string) []string {
		r = strings.TrimPrefix(strings.TrimSuffix(strings.TrimSpace(r), "|"), "|")
		cells := strings.Split(r, "|")
		out := make([]string, 0, len(cells))
		for _, c := range cells {
			out = append(out, strings.TrimSpace(c))
		}
		return out
	}
	header := splitRow(rows[0])
	// 第二行通常是分隔行（|---|---|）：识别后跳过
	start := 1
	if len(rows) > 1 {
		sep := splitRow(rows[1])
		isSep := len(sep) > 0
		for _, c := range sep {
			if !isDashRow(c) {
				isSep = false
				break
			}
		}
		if isSep {
			start = 2
		}
	}
	var sb strings.Builder
	sb.WriteString("<p><strong>")
	sb.WriteString(strings.Join(inlineHTML(header), " ｜ "))
	sb.WriteString("</strong></p>")
	for _, r := range rows[start:] {
		cells := splitRow(r)
		sb.WriteString("<p>")
		sb.WriteString(strings.Join(inlineHTML(cells), " ｜ "))
		sb.WriteString("</p>")
	}
	return sb.String()
}

func isDashRow(c string) bool {
	if c == "" {
		return false
	}
	for _, r := range c {
		if r != '-' && r != ':' {
			return false
		}
	}
	return true
}

// inlineHTML 行内格式：先转义 HTML 特殊字符，再还原 **加粗** 与 `代码`。
func inlineHTML(texts []string) []string {
	out := make([]string, len(texts))
	for i, t := range texts {
		s := escapeHTML(t)
		s = reBold.ReplaceAllString(s, "<strong>$1</strong>")
		s = reCode.ReplaceAllString(s, "<code>$1</code>")
		out[i] = s
	}
	return out
}

// inline 单行版行内格式。
func inline(s string) string { return inlineHTML([]string{s})[0] }

func escapeHTML(s string) string {
	s = strings.ReplaceAll(s, "&", "&amp;")
	s = strings.ReplaceAll(s, "<", "&lt;")
	s = strings.ReplaceAll(s, ">", "&gt;")
	return s
}
