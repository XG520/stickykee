package creator

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"mime/multipart"
	"net/http"
	"net/url"
	"path"
	"strings"
	"time"
)

// 动态 / 视频发布与视频上传（2026-12-31 基于 creator.jr.jd.com 前端 JS 反编译）。
//
// 动态：POST /dynamic/add，纯文字时 typeId=2；elementList 为编辑器元素 JSON 字符串。
// 视频：先走预签名上传得到 contentUrl，再 POST /video/add 提交标题/时长等元数据；
//       小于 6MB 走 GET /presign/getPreSignUrl 后 PUT 直传，大文件走
//       initiateMultipartUpload → 分片 processMultipartUpload → completeMultipartUpload。

type DynamicParams struct {
	Content        string `json:"content"`
	CommentSwitch  bool   `json:"commentSwitch"`
	TypeID         string `json:"typeId"`
	ProductID      string `json:"productId"`
	ElementList    string `json:"elementList"`
	ID             string `json:"id"`
	EID            string `json:"eid"`
	PushFlag       int    `json:"pushFlag"`
	ContentSubType string `json:"contentSubType"`
	ContentID      string `json:"contentId"`
	ContentProcess string `json:"contentProcess"`
}

// NewDynamicParams 构造纯文字动态参数（无图片、无商品挂件）。
// 与官方前端一致：elementList 是「元素数组 JSON 字符串」再 JSON 编码后的值。
func NewDynamicParams(content string) *DynamicParams {
	inner, _ := MarkdownToElements(content)
	outer, err := json.Marshal(inner)
	if err != nil {
		outer = []byte(`"[]"`)
	}
	return &DynamicParams{
		Content:        content,
		CommentSwitch:  true,
		TypeID:         "2",
		ProductID:      "",
		ElementList:    string(outer),
		ID:             "",
		EID:            "",
		PushFlag:       0,
		ContentSubType: "",
		ContentID:      "",
		ContentProcess: "[]",
	}
}

// PublishDynamic 发布动态。
func (c *Client) PublishDynamic(ctx context.Context, cookie string, p *DynamicParams) (json.RawMessage, error) {
	return c.doCapture(ctx, cookie, "/dynamic/add", p)
}

type VideoParams struct {
	ContentTitle    string `json:"contentTitle"`
	ContentCoverURL string `json:"contentCoverUrl"`
	ContentURL      string `json:"contentUrl"`
	ContentDuration int    `json:"contentDuration"`
	EID             string `json:"eid"`
	PushFlag        int    `json:"pushFlag"`
}

// PublishVideo 发布视频。
func (c *Client) PublishVideo(ctx context.Context, cookie string, p *VideoParams) (json.RawMessage, error) {
	return c.doCapture(ctx, cookie, "/video/add", p)
}

const (
	videoSimpleUploadMax = 6 << 20
	videoPartSize        = 6 << 20
	multipartUploadURL   = "https://cd-api.jr.jd.com/https/up/processMultipartUpload"
)

// UploadVideo 把视频上传到京东创作者中心预签名存储，返回可作为 contentUrl 的地址。
// r 需要支持随机读取（*os.File / multipart.File 均满足），size 为视频字节数。
func (c *Client) UploadVideo(ctx context.Context, cookie, filename string, r io.ReaderAt, size int64) (string, error) {
	if size <= 0 {
		return "", fmt.Errorf("视频文件为空")
	}
	suffix := videoSuffix(filename)
	if size <= videoSimpleUploadMax {
		u, err := c.preSignURL(ctx, cookie, suffix)
		if err != nil {
			return "", err
		}
		if err := c.putPresigned(ctx, u, io.NewSectionReader(r, 0, size), size); err != nil {
			return "", err
		}
		return u, nil
	}

	keyName, uploadID, err := c.initiateMultipart(ctx, cookie, suffix)
	if err != nil {
		return "", err
	}
	partTags := make([]string, 0, (size+videoPartSize-1)/videoPartSize)
	partNumber := 0
	for off := int64(0); off < size; off += videoPartSize {
		partNumber++
		n := size - off
		if n > videoPartSize {
			n = videoPartSize
		}
		tag, err := c.uploadVideoPart(ctx, keyName, uploadID, partNumber, n, io.NewSectionReader(r, off, n))
		if err != nil {
			// 尽力清理已初始化的分片上传，避免占用配额。
			_ = c.abortMultipart(ctx, cookie, keyName, uploadID)
			return "", fmt.Errorf("视频分片 %d 上传失败：%w", partNumber, err)
		}
		partTags = append(partTags, tag)
	}
	return c.completeMultipart(ctx, cookie, keyName, uploadID, partTags)
}

func videoSuffix(filename string) string {
	ext := strings.TrimPrefix(strings.ToLower(path.Ext(filename)), ".")
	if ext == "" || len(ext) > 5 {
		return "mp4"
	}
	for _, ch := range ext {
		if (ch < 'a' || ch > 'z') && (ch < '0' || ch > '9') {
			return "mp4"
		}
	}
	return ext
}

func (c *Client) preSignURL(ctx context.Context, cookie, suffix string) (string, error) {
	var raw json.RawMessage
	err := c.doMethod(ctx, http.MethodGet, cookie, "/presign/getPreSignUrl?suffix="+url.QueryEscape(suffix), nil, &raw)
	if err != nil {
		return "", err
	}
	u := presignURLFromRaw(raw)
	if u == "" {
		return "", fmt.Errorf("预签名上传地址返回为空")
	}
	return u, nil
}

func (c *Client) putPresigned(ctx context.Context, target string, body io.Reader, size int64) error {
	req, err := http.NewRequestWithContext(ctx, http.MethodPut, target, body)
	if err != nil {
		return err
	}
	req.ContentLength = size
	req.Header.Set("Content-Type", "binary/octet-stream")
	resp, err := c.upload.Do(req)
	if err != nil {
		return fmt.Errorf("视频直传失败：%w", err)
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 4096))
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return fmt.Errorf("视频直传失败（HTTP %d）：%s", resp.StatusCode, truncate(string(raw), 200))
	}
	return nil
}

type multipartInit struct {
	KeyName  string `json:"keyName"`
	UploadID string `json:"uploadId"`
}

func (c *Client) initiateMultipart(ctx context.Context, cookie, suffix string) (string, string, error) {
	var out multipartInit
	body := map[string]string{"dataId": "laike", "suffix": suffix}
	if err := c.do(ctx, cookie, "/presign/initiateMultipartUpload", body, &out); err != nil {
		return "", "", err
	}
	if strings.TrimSpace(out.KeyName) == "" || strings.TrimSpace(out.UploadID) == "" {
		return "", "", fmt.Errorf("初始化分片上传失败：缺少 keyName/uploadId")
	}
	return out.KeyName, out.UploadID, nil
}

func (c *Client) uploadVideoPart(ctx context.Context, keyName, uploadID string, partNumber int, partSize int64, src io.Reader) (string, error) {
	var lastErr error
	for attempt := 0; attempt < 3; attempt++ {
		if attempt > 0 {
			select {
			case <-ctx.Done():
				return "", ctx.Err()
			case <-time.After(time.Duration(attempt) * 700 * time.Millisecond):
			}
		}
		tag, err := c.uploadVideoPartOnce(ctx, keyName, uploadID, partNumber, partSize, src)
		if err == nil {
			return tag, nil
		}
		lastErr = err
		if seeker, ok := src.(io.Seeker); ok {
			if _, serr := seeker.Seek(0, io.SeekStart); serr != nil {
				return "", err
			}
		}
	}
	return "", lastErr
}

func (c *Client) uploadVideoPartOnce(ctx context.Context, keyName, uploadID string, partNumber int, partSize int64, src io.Reader) (string, error) {
	var buf bytes.Buffer
	buf.Grow(int(partSize) + 4096)
	mw := multipart.NewWriter(&buf)
	_ = mw.WriteField("sourceId", "90005")
	_ = mw.WriteField("keyName", keyName)
	_ = mw.WriteField("uploadId", uploadID)
	_ = mw.WriteField("partNumber", fmt.Sprintf("%d", partNumber))
	_ = mw.WriteField("partSize", fmt.Sprintf("%d", partSize))
	part, err := mw.CreateFormFile("file", fmt.Sprintf("part-%d", partNumber))
	if err != nil {
		return "", err
	}
	if _, err := io.Copy(part, src); err != nil {
		return "", err
	}
	if err := mw.Close(); err != nil {
		return "", err
	}

	req, err := http.NewRequestWithContext(ctx, http.MethodPost, multipartUploadURL, &buf)
	if err != nil {
		return "", err
	}
	req.Header.Set("Content-Type", mw.FormDataContentType())
	req.Header.Set("Accept", "application/json, text/plain, */*")
	req.Header.Set("Referer", "https://creator.jr.jd.com/")
	req.Header.Set("Origin", "https://creator.jr.jd.com")
	resp, err := c.upload.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err != nil {
		return "", err
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return "", fmt.Errorf("HTTP %d：%s", resp.StatusCode, truncate(string(raw), 200))
	}
	tag := partTagFromRaw(raw)
	if tag == "" {
		return "", fmt.Errorf("分片响应缺少 partTag：%s", truncate(string(raw), 200))
	}
	return tag, nil
}

func (c *Client) completeMultipart(ctx context.Context, cookie, keyName, uploadID string, partTags []string) (string, error) {
	var raw json.RawMessage
	body := map[string]any{"keyName": keyName, "uploadId": uploadID, "partTags": partTags}
	if err := c.do(ctx, cookie, "/presign/completeMultipartUpload", body, &raw); err != nil {
		return "", err
	}
	u := presignURLFromRaw(raw)
	if u == "" {
		return "", fmt.Errorf("合并分片后未返回视频地址")
	}
	return u, nil
}

func (c *Client) abortMultipart(ctx context.Context, cookie, keyName, uploadID string) error {
	return c.do(ctx, cookie, "/presign/abortMultipartUpload", map[string]string{"keyName": keyName, "uploadId": uploadID}, nil)
}

func presignURLFromRaw(raw json.RawMessage) string {
	if len(raw) == 0 {
		return ""
	}
	var s string
	if json.Unmarshal(raw, &s) == nil {
		return strings.TrimSpace(s)
	}
	var obj map[string]any
	if json.Unmarshal(raw, &obj) == nil {
		for _, k := range []string{"preSignUrl", "presignUrl", "url", "contentUrl", "fileUrl"} {
			if v, ok := obj[k].(string); ok && strings.TrimSpace(v) != "" {
				return strings.TrimSpace(v)
			}
		}
	}
	return ""
}

func partTagFromRaw(raw []byte) string {
	if len(raw) == 0 {
		return ""
	}
	var obj struct {
		PartTag string          `json:"partTag"`
		Data    json.RawMessage `json:"data"`
	}
	if json.Unmarshal(raw, &obj) == nil {
		if strings.TrimSpace(obj.PartTag) != "" {
			return strings.TrimSpace(obj.PartTag)
		}
		if len(obj.Data) > 0 {
			if tag := partTagFromRaw(obj.Data); tag != "" {
				return tag
			}
		}
	}
	var s string
	if json.Unmarshal(raw, &s) == nil {
		return strings.TrimSpace(s)
	}
	return ""
}
