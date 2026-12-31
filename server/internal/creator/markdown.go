package creator

import (
	"encoding/json"
	"regexp"
	"strconv"
	"strings"
)

// 把量化报告 Markdown 转成创作者中心文章正文（elementList）。
//
// 兼容性契约（2026-12-31 反编译官方编辑器序列化函数 vA + 详情页渲染器 handleHTML 实证）：
//   - elementList 元素：{type:2, content:HTML 片段} 文本块；{type:8, source, property} 图片；
//   - 正文按 raw innerHTML 渲染（无净化），故颜色/对齐等原生 HTML 片段可安全通过；
//   - 官方规范化形态：h1/h2 裸标签；对齐为块级内联样式 text-align；
//     列表 <ul class=" list-paddingleft-2"><li><p>…</p></li></ul>（嵌套列表在父 li 内）；
//     引用 <blockquote><p>…</p></blockquote>；代码块 <pre><code>…</code></pre>；
//     文本节点空白字符 → &nbsp;；表格保留 <table>（渲染器自动包 div.myTableClass 加样式）；
//   - 颜色：字体 <span style="color: #xxx">，背景 background-color 样式；
//   - 链接 <a href>；图片独立为 type 8 元素。
//
// 支持的 Markdown 子集 + 扩展：
//   - # ~ #### 标题（h1~h3，#### 降为 h3）
//   - - / * 无序列表、1. 有序列表（两级缩进嵌套）
//   - > 引用、``` 围栏代码块、| 表格、--- 分隔线
//   - **加粗**、*斜体*、`行内代码`、[链接](url)、![图片](url)
//   - 原生 HTML 片段（整块与行内）原样保留，实现颜色/对齐等富格式

var (
	reHeading        = regexp.MustCompile(`^(#{1,4})\s+(.*)$`)
	rePreviewHeading = regexp.MustCompile(`^([一二三四五六七八九十百]+)、(.+)$`)
	reBullet         = regexp.MustCompile(`^(\s*)(?:[-*])\s+(.*)$`)
	rePreviewBullet  = regexp.MustCompile(`^(\s*)•\s+(.*)$`)
	reNumbered       = regexp.MustCompile(`^(\s*)(\d+)[.)]\s+(.*)$`)
	reQuote          = regexp.MustCompile(`^>\s?(.*)$`)
	reTableLine      = regexp.MustCompile(`^\s*\|.*\|\s*$`)
	reFence          = regexp.MustCompile("^\\s*```")
	reHR             = regexp.MustCompile(`^\s*(-{3,}|\*{3,}|_{3,})\s*$`)
	reTableSep       = regexp.MustCompile(`^:?-{3,}:?$`)

	reHTMLTag  = regexp.MustCompile(`</?[a-zA-Z][a-zA-Z0-9]*(?:\s[^<>]*)?/?>`)
	reBold     = regexp.MustCompile(`\*\*([^*]+)\*\*`)
	reItalic   = regexp.MustCompile(`\*([^*]+)\*`)
	reCodeSpan = regexp.MustCompile("`([^`]+)`")
	reLink     = regexp.MustCompile(`\[([^\]]+)\]\((https?://[^)\s]+)\)`)
	reImage    = regexp.MustCompile(`!\[([^\]]*)\]\((https?://[^)\s]+)\)`)
	reSpace    = regexp.MustCompile(`[ \t]`)

	reTagOpen  = regexp.MustCompile(`(?i)<([a-zA-Z][a-zA-Z0-9]*)((?:\s[^<>]*)?)>`)
	reTagClose = regexp.MustCompile(`(?i)</([a-zA-Z][a-zA-Z0-9]*)[^<>]*>`)
)

// voidTags 空元素（不产生未闭合标签）。
var voidTags = map[string]bool{
	"img": true, "br": true, "hr": true, "input": true, "meta": true,
	"link": true, "area": true, "base": true, "col": true, "embed": true,
	"source": true, "track": true, "wbr": true,
}

// MarkdownToElements 生成 elementList（JSON 字符串）。
func MarkdownToElements(markdown string) (string, error) {
	blocks := markdownToBlocks(markdown)
	var sb strings.Builder
	sb.WriteByte('[')
	for i, b := range blocks {
		if i > 0 {
			sb.WriteByte(',')
		}
		switch b.typ {
		case 8:
			// 图片元素：{type:8, source, property}（property 官方恒为空串）
			src, err := json.Marshal(b.source)
			if err != nil {
				return "", err
			}
			sb.WriteString(`{"type":8,"source":` + string(src) + `,"property":""}`)
		default:
			content, err := json.Marshal(b.html)
			if err != nil {
				return "", err
			}
			sb.WriteString(`{"type":2,"content":` + string(content) + `}`)
		}
	}
	sb.WriteByte(']')
	return sb.String(), nil
}

// block 一个正文块：typ=2 文本块（html），typ=8 图片（source）。
type block struct {
	typ    int
	html   string
	source string
}

// markdownToBlocks 逐块解析 Markdown，返回正文块序列（下标循环，表格/引用等
// 多行结构整体消费）。
func markdownToBlocks(md string) []block {
	lines := strings.Split(strings.ReplaceAll(md, "\r\n", "\n"), "\n")
	var blocks []block
	var para []string
	list := &listBuilder{}
	inFence := false
	var code []string
	inRaw := false
	var raw []string
	rawBalance := 0

	flushPara := func() {
		if len(para) == 0 {
			return
		}
		parts := make([]string, 0, len(para))
		for _, ln := range para {
			parts = append(parts, inline(ln))
		}
		blocks = append(blocks, block{typ: 2, html: "<p>" + strings.Join(parts, "<br>") + "</p>"})
		para = nil
	}
	flushRaw := func() {
		if !inRaw {
			return
		}
		blocks = append(blocks, block{typ: 2, html: strings.Join(raw, "\n")})
		raw = nil
		inRaw = false
		rawBalance = 0
	}

	for i := 0; i < len(lines); i++ {
		line := lines[i]
		trimmed := strings.TrimSpace(line)

		// 围栏代码块
		if reFence.MatchString(line) {
			if inFence {
				blocks = append(blocks, block{typ: 2, html: "<pre><code>" + escapeHTML(strings.Join(code, "\n")) + "</code></pre>"})
				code = nil
				inFence = false
			} else {
				flushPara()
				list.flush(&blocks)
				flushRaw()
				inFence = true
			}
			continue
		}
		if inFence {
			code = append(code, line)
			continue
		}

		// 原生 HTML 块：从以 < 开头的行开始，按标签配对平衡收集
		if !inRaw && strings.HasPrefix(trimmed, "<") {
			flushPara()
			list.flush(&blocks)
			inRaw = true
			raw = []string{line}
			rawBalance = tagBalance(line)
			for i < len(lines)-1 && rawBalance > 0 {
				i++
				raw = append(raw, lines[i])
				rawBalance += tagBalance(lines[i])
			}
			flushRaw()
			continue
		}

		if trimmed == "" {
			flushPara()
			// 松散列表：列表项之间允许多个空行；只有下一个非空行不是列表项时才闭合当前列表。
			if list.state == 0 || !nextNonBlankIsList(lines, i+1) {
				list.flush(&blocks)
			}
			continue
		}

		// 分隔线
		if reHR.MatchString(line) {
			flushPara()
			list.flush(&blocks)
			blocks = append(blocks, block{typ: 2, html: "<hr>"})
			continue
		}

		// 标题
		if m := reHeading.FindStringSubmatch(trimmed); m != nil {
			flushPara()
			list.flush(&blocks)
			level := len(m[1])
			if level > 3 {
				level = 3
			}
			tag := "h" + strconv.Itoa(level)
			blocks = append(blocks, block{typ: 2, html: "<" + tag + ">" + inline(m[2]) + "</" + tag + ">"})
			continue
		}
		// 从发布预览文本编辑而来的正文没有 Markdown 标题标记：识别报告章节标题（如「一、结论速览」）。
		if m := rePreviewHeading.FindStringSubmatch(trimmed); m != nil && len([]rune(trimmed)) <= 40 {
			flushPara()
			list.flush(&blocks)
			blocks = append(blocks, block{typ: 2, html: "<h2>" + inline(m[1]+"、"+m[2]) + "</h2>"})
			continue
		}

		// 表格：整体收集连续的管道行
		if isTableLine(line) {
			flushPara()
			list.flush(&blocks)
			tableLines := []string{line}
			for i < len(lines)-1 && isTableLine(lines[i+1]) {
				i++
				tableLines = append(tableLines, lines[i])
			}
			blocks = append(blocks, block{typ: 2, html: tableHTML(tableLines)})
			continue
		}

		// 引用：整体收集连续的 > 行
		if strings.HasPrefix(trimmed, ">") {
			flushPara()
			list.flush(&blocks)
			var quote []string
			for i < len(lines) {
				qm := reQuote.FindStringSubmatch(lines[i])
				if qm == nil {
					break
				}
				quote = append(quote, inline(qm[1]))
				if i < len(lines)-1 {
					i++
				}
			}
			var b strings.Builder
			b.WriteString("<blockquote>")
			for _, q := range quote {
				b.WriteString("<p>" + q + "</p>")
			}
			b.WriteString("</blockquote>")
			blocks = append(blocks, block{typ: 2, html: b.String()})
			continue
		}

		// 列表
		var itemText, itemKind string
		var itemLevel int
		if m := reBullet.FindStringSubmatch(line); m != nil {
			itemKind = "ul"
			itemLevel = indentLevel(m[1])
			itemText = m[2]
		} else if m := rePreviewBullet.FindStringSubmatch(line); m != nil {
			itemKind = "ul"
			itemLevel = indentLevel(m[1])
			itemText = m[2]
		} else if m := reNumbered.FindStringSubmatch(line); m != nil {
			itemKind = "ol"
			itemLevel = indentLevel(m[1])
			// reNumbered 有 3 个捕获组：缩进、序号、正文；序号只用于识别列表，正文在 m[3]。
			itemText = m[3]
		}
		if itemKind != "" {
			flushPara()
			list.add(&blocks, itemKind, itemLevel, itemText)
			continue
		}

		// 图片行（整行仅一个图片 → type 8 元素；行内图片拆分段落）
		if im := reImage.FindStringSubmatchIndex(line); im != nil {
			fm := reImage.FindStringSubmatch(line[im[0]:im[1]])
			url := fm[2]
			pre := line[:im[0]]
			post := line[im[1]:]
			if strings.TrimSpace(pre) != "" {
				para = append(para, pre)
			}
			flushPara()
			list.flush(&blocks)
			blocks = append(blocks, block{typ: 8, source: url})
			if strings.TrimSpace(post) != "" {
				para = append(para, post)
			}
			continue
		}

		// 普通段落行
		if list.state > 0 {
			list.flush(&blocks)
		}
		para = append(para, line)
	}

	if inFence && len(code) > 0 {
		blocks = append(blocks, block{typ: 2, html: "<pre><code>" + escapeHTML(strings.Join(code, "\n")) + "</code></pre>"})
	}
	flushRaw()
	flushPara()
	list.flush(&blocks)
	return blocks
}

// indentLevel 缩进层级（0/1）：>=2 个空格（制表符按 2 空格）视为第二级。
func indentLevel(indent string) int {
	s := strings.ReplaceAll(indent, "\t", "  ")
	if len(s) >= 2 {
		return 1
	}
	return 0
}

// isTableLine 判断一行是否为管道表格行：标准 Markdown 行（首尾都有 |），
// 或由发布预览文本编辑而来、以 | 结尾且至少含两个 | 的表格行。
func isTableLine(line string) bool {
	t := strings.TrimSpace(line)
	if reTableLine.MatchString(t) {
		return true
	}
	return strings.HasSuffix(t, "|") && strings.Count(t, "|") >= 2
}

// nextNonBlankIsList 判断 start 之后的下一个非空行是否仍是列表项（用于保留松散列表）。
func nextNonBlankIsList(lines []string, start int) bool {
	for i := start; i < len(lines); i++ {
		if strings.TrimSpace(lines[i]) == "" {
			continue
		}
		return reBullet.MatchString(lines[i]) || reNumbered.MatchString(lines[i])
	}
	return false
}

// tagBalance 估算一行里未闭合的开放标签数（>0 表示原生 HTML 块未结束）。
func tagBalance(line string) int {
	bal := 0
	for _, m := range reTagOpen.FindAllStringSubmatch(line, -1) {
		if voidTags[strings.ToLower(m[1])] {
			continue
		}
		if strings.HasSuffix(m[2], "/") {
			continue // 自闭合
		}
		bal++
	}
	for _, m := range reTagClose.FindAllStringSubmatch(line, -1) {
		if voidTags[strings.ToLower(m[1])] {
			continue
		}
		bal--
	}
	return bal
}

// inline 行内转换：原生 HTML 片段保持原样，其余按 Markdown 转 HTML。
func inline(s string) string {
	var b strings.Builder
	last := 0
	for _, m := range reHTMLTag.FindAllStringIndex(s, -1) {
		if m[0] > last {
			b.WriteString(mdInlineText(s[last:m[0]]))
		}
		b.WriteString(s[m[0]:m[1]])
		last = m[1]
	}
	if last < len(s) {
		b.WriteString(mdInlineText(s[last:]))
	}
	return b.String()
}

// mdInlineText 纯文本段落的行内 Markdown → HTML。
func mdInlineText(s string) string {
	s = escapeHTML(s)
	// 行内代码先占位（代码内不再做 Markdown 转换）
	var codes []string
	noCode := reCodeSpan.ReplaceAllStringFunc(s, func(m string) string {
		codes = append(codes, strings.Trim(m, "`"))
		return "\x00" + strconv.Itoa(len(codes)) + "\x00"
	})
	// 空白字符 → &nbsp;（官方序列化规则，HTML 折叠下保留间距）
	noCode = reSpace.ReplaceAllString(noCode, "&nbsp;")
	noCode = reBold.ReplaceAllString(noCode, "<strong>$1</strong>")
	noCode = reItalic.ReplaceAllString(noCode, "<em>$1</em>")
	noCode = reLink.ReplaceAllString(noCode, `<a href="$2">$1</a>`)
	for i, c := range codes {
		noCode = strings.Replace(noCode, "\x00"+strconv.Itoa(i+1)+"\x00", "<code>"+c+"</code>", 1)
	}
	return noCode
}

// tableHTML 管道表格 → 官方可渲染的 <table>（渲染器自动包 myTableClass 加样式）。
func tableHTML(lines []string) string {
	rows := make([][]string, 0, len(lines))
	for _, ln := range lines {
		cells := splitTableRow(ln)
		if len(cells) == 0 {
			continue
		}
		sep := true
		for _, c := range cells {
			if !reTableSep.MatchString(c) {
				sep = false
				break
			}
		}
		if sep {
			continue
		}
		rows = append(rows, cells)
	}
	if len(rows) == 0 {
		return ""
	}
	var b strings.Builder
	b.WriteString("<table><thead><tr>")
	for _, c := range rows[0] {
		b.WriteString("<th>" + inline(c) + "</th>")
	}
	b.WriteString("</tr></thead><tbody>")
	for _, r := range rows[1:] {
		b.WriteString("<tr>")
		for _, c := range r {
			b.WriteString("<td>" + inline(c) + "</td>")
		}
		b.WriteString("</tr>")
	}
	b.WriteString("</tbody></table>")
	return b.String()
}

// splitTableRow 拆分一行管道表格为单元格（去首尾竖线、去首尾空白）。
func splitTableRow(line string) []string {
	s := strings.TrimSpace(line)
	s = strings.TrimPrefix(s, "|")
	s = strings.TrimSuffix(s, "|")
	parts := strings.Split(s, "|")
	out := make([]string, 0, len(parts))
	for _, p := range parts {
		out = append(out, strings.TrimSpace(p))
	}
	return out
}

// listBuilder 两级列表栈。状态：
//
//	0 关闭；1 一级列表打开（buf1 末尾为未闭合的 <li><p>…）；
//	2 二级列表打开（buf1 末尾为父 li：<p> 已闭、li 未闭；buf2 为嵌套列表，
//	  末尾为未闭合的 <li><p>…）。
//
// 输出形态与官方一致：<ul|ol class=" list-paddingleft-2"><li><p>…</p></li>…</ul|ol>，
// 嵌套列表位于父 li 内（父 <p> 之后）。
type listBuilder struct {
	state int
	kind1 string
	kind2 string
	buf1  strings.Builder
	buf2  strings.Builder
}

// add 追加一个列表项；完成的顶层列表块写入 blocks。
func (l *listBuilder) add(blocks *[]block, kind string, level int, text string) {
	switch l.state {
	case 0:
		l.buf1.Reset()
		l.buf1.WriteString("<" + kind + ` class=" list-paddingleft-2">`)
		l.buf1.WriteString("<li><p>" + inline(text))
		l.kind1 = kind
		l.state = 1
	case 1:
		if level == 1 {
			// 进入二级：闭合父 <p>（li 保持打开），在父 li 内开嵌套列表
			l.buf1.WriteString("</p>")
			l.buf2.Reset()
			l.kind2 = kind
			l.buf2.WriteString("<" + kind + ` class=" list-paddingleft-2">`)
			l.buf2.WriteString("<li><p>" + inline(text))
			l.state = 2
			return
		}
		if l.kind1 != kind {
			// 换列表类型：闭合当前一级并输出，另起新列表
			l.buf1.WriteString("</p></li></" + l.kind1 + ">")
			*blocks = append(*blocks, block{typ: 2, html: l.buf1.String()})
			l.buf1.Reset()
			l.kind1 = kind
			l.buf1.WriteString("<" + kind + ` class=" list-paddingleft-2">`)
			l.buf1.WriteString("<li><p>" + inline(text))
			return
		}
		l.buf1.WriteString("</p></li><li><p>" + inline(text))
	case 2:
		if level == 1 {
			if l.kind2 != kind {
				// 嵌套列表换类型：闭合当前嵌套列表（父 li 保持打开），另起嵌套列表
				l.buf2.WriteString("</p></li></" + l.kind2 + ">")
				l.buf1.WriteString(l.buf2.String())
				l.buf2.Reset()
				l.kind2 = kind
				l.buf2.WriteString("<" + kind + ` class=" list-paddingleft-2">`)
				l.buf2.WriteString("<li><p>" + inline(text))
				return
			}
			l.buf2.WriteString("</p></li><li><p>" + inline(text))
			return
		}
		// 回到一级：闭合嵌套列表与父 li
		l.buf2.WriteString("</p></li></" + l.kind2 + ">")
		l.buf1.WriteString(l.buf2.String() + "</li>")
		l.buf2.Reset()
		l.state = 1
		if l.kind1 != kind {
			// 换列表类型：父 li 已闭合，这里只需闭合一级列表本体
			l.buf1.WriteString("</" + l.kind1 + ">")
			*blocks = append(*blocks, block{typ: 2, html: l.buf1.String()})
			l.buf1.Reset()
			l.kind1 = kind
			l.buf1.WriteString("<" + kind + ` class=" list-paddingleft-2">`)
		}
		l.buf1.WriteString("<li><p>" + inline(text))
	}
}

// flush 闭合所有打开的列表并输出。
func (l *listBuilder) flush(blocks *[]block) {
	if l.state == 0 {
		return
	}
	if l.state == 2 {
		l.buf2.WriteString("</p></li></" + l.kind2 + ">")
		l.buf1.WriteString(l.buf2.String() + "</li>")
		l.buf2.Reset()
		l.state = 1
	}
	l.buf1.WriteString("</p></li></" + l.kind1 + ">")
	*blocks = append(*blocks, block{typ: 2, html: l.buf1.String()})
	l.buf1.Reset()
	l.state = 0
}

// escapeHTML 转义 HTML 特殊字符。
func escapeHTML(s string) string {
	s = strings.ReplaceAll(s, "&", "&amp;")
	s = strings.ReplaceAll(s, "<", "&lt;")
	s = strings.ReplaceAll(s, ">", "&gt;")
	return s
}
