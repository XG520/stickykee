package handler

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/go-chi/chi/v5"

	"stickykee/server/internal/ha"
	"stickykee/server/internal/store"
)

const maxBandRecordsPerBatch = 200

// Band 手环数据处理与集成 handler。
// 流程固定为：校验并补齐设备元数据 → 事务持久化原始记录/处理后指标（幂等）→
// 经 HA mobile_app 官方协议注册独立手环设备并推送实体状态；HA 失败不影响已落库数据，
// 记录标记为 failed 并由后台指数退避重试 + 审计日志。
type Band struct {
	repo       *store.InstanceRepo
	data       *store.BandRepo
	userPrefs  *store.UserPrefs
	manager    *ha.Manager
	sensors    *Sensors
	retryBase  time.Duration
	maxRetries int
	retryMu    sync.Mutex
	retry      map[string]*time.Timer
}

func NewBand(repo *store.InstanceRepo, data *store.BandRepo, userPrefs *store.UserPrefs, manager *ha.Manager, sensors *Sensors) *Band {
	return &Band{
		repo:       repo,
		data:       data,
		userPrefs:  userPrefs,
		manager:    manager,
		sensors:    sensors,
		retryBase:  5 * time.Second,
		maxRetries: 5,
		retry:      map[string]*time.Timer{},
	}
}

type bandRecordPayload struct {
	ClientRecordID string                 `json:"record_id"`
	RecordType     string                 `json:"record_type"`
	Trigger        string                 `json:"trigger"`
	ObservedAt     int64                  `json:"observed_at"`
	Raw            json.RawMessage        `json:"raw"`
	Metrics        map[string]sensorValue `json:"metrics"`
}

type bandIngestRequest struct {
	BandDeviceID   string              `json:"band_device_id"`
	BandDeviceName string              `json:"band_device_name"`
	BandModel      string              `json:"band_model"`
	Manufacturer   string              `json:"manufacturer"`
	OSVersion      string              `json:"os_version"`
	Trigger        string              `json:"trigger"`
	Records        []bandRecordPayload `json:"records"`
	// 单条上报兼容字段（旧版/简单客户端可直接在顶层传 metrics/raw）。
	RecordType string                 `json:"record_type"`
	ObservedAt int64                  `json:"observed_at"`
	Raw        json.RawMessage        `json:"raw"`
	Metrics    map[string]sensorValue `json:"metrics"`
}

// BandSyncOutcome 返回本次摄取/同步结果。
type BandSyncOutcome struct {
	BandDeviceID string  `json:"band_device_id"`
	Stored       int     `json:"stored"`
	Duplicates   int     `json:"duplicates"`
	RecordIDs    []int64 `json:"record_ids,omitempty"`
	Registered   bool    `json:"registered"`
	HASynced     bool    `json:"ha_synced"`
	Reported     int     `json:"band_reported"`
	Entities     int     `json:"ha_entities,omitempty"`
	HAError      string  `json:"ha_error,omitempty"`
	Attempt      int     `json:"ha_sync_attempts,omitempty"`
}

type preparedBandBatch struct {
	Device  store.BandDevice
	Old     store.BandDevice
	OldOK   bool
	Records []store.BandRecordInput
	MaxObs  int64
}

// Ingest POST /api/v1/instances/{id}/band/records
func (h *Band) Ingest(w http.ResponseWriter, r *http.Request) {
	id, ok := pathID(r)
	if !ok {
		WriteErr(w, 400, "bad_request", "invalid instance id")
		return
	}
	var req bandIngestRequest
	if err := DecodeBody(r, &req); err != nil {
		WriteErr(w, 400, "bad_request", "bad payload")
		return
	}
	out, err := h.ingest(r.Context(), rUsername(r), id, &req)
	if err != nil {
		var ve *bandValidationError
		if errors.As(err, &ve) {
			WriteErr(w, 400, "bad_request", ve.Error())
			return
		}
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	WriteJSON(w, 200, out)
}

type bandValidationError struct{ msg string }

func (e *bandValidationError) Error() string { return e.msg }

func (h *Band) ingest(ctx context.Context, username string, instanceID int64, req *bandIngestRequest) (BandSyncOutcome, error) {
	if req == nil {
		return BandSyncOutcome{}, &bandValidationError{"empty payload"}
	}
	bandID := strings.TrimSpace(req.BandDeviceID)
	if bandID == "" {
		return BandSyncOutcome{}, &bandValidationError{"band_device_id required"}
	}
	if len(bandID) > 128 {
		return BandSyncOutcome{}, &bandValidationError{"band_device_id too long"}
	}
	if h.repo != nil {
		if _, err := h.repo.Get(ctx, instanceID); err != nil {
			return BandSyncOutcome{}, &bandValidationError{"instance not found"}
		}
	}
	// 空 body 的顶层兼容单条记录。
	rawReq := *req
	if len(rawReq.Records) == 0 && (len(rawReq.Metrics) > 0 || len(rawReq.Raw) > 0) {
		rawReq.Records = []bandRecordPayload{{
			ClientRecordID: "",
			RecordType:     rawReq.RecordType,
			Trigger:        rawReq.Trigger,
			ObservedAt:     rawReq.ObservedAt,
			Raw:            rawReq.Raw,
			Metrics:        rawReq.Metrics,
		}}
	}
	if len(rawReq.Records) == 0 {
		return BandSyncOutcome{}, &bandValidationError{"records required"}
	}
	if len(rawReq.Records) > maxBandRecordsPerBatch {
		return BandSyncOutcome{}, &bandValidationError{fmt.Sprintf("too many records (max %d)", maxBandRecordsPerBatch)}
	}

	now := time.Now().UnixMilli()
	oldDev, oldErr := h.data.GetDevice(ctx, instanceID, username, bandID)
	oldOK := oldErr == nil
	dev := oldDev
	if !oldOK {
		dev = store.BandDevice{
			InstanceID:   instanceID,
			Username:     username,
			BandDeviceID: bandID,
			FirstSeenMs:  now,
			Manufacturer: "小米",
		}
	}
	if v := strings.TrimSpace(req.BandDeviceName); v != "" {
		dev.Name = v
	}
	if v := strings.TrimSpace(req.BandModel); v != "" {
		dev.Model = v
	}
	if v := strings.TrimSpace(req.Manufacturer); v != "" {
		dev.Manufacturer = v
	}
	if v := strings.TrimSpace(req.OSVersion); v != "" {
		dev.OSVersion = v
	}
	if dev.Name == "" {
		dev.Name = bandID
	}
	if dev.Model == "" {
		dev.Model = "Smart Band"
	}
	if dev.Manufacturer == "" {
		dev.Manufacturer = "小米"
	}
	dev.LastSeenMs = now
	if dev.FirstSeenMs <= 0 {
		dev.FirstSeenMs = now
	}

	prep := preparedBandBatch{Device: dev, Old: oldDev, OldOK: oldOK}
	for _, p := range rawReq.Records {
		item, observed, err := prepareBandRecord(bandID, rawReq.Trigger, p, now)
		if err != nil {
			return BandSyncOutcome{}, err
		}
		if observed > prep.MaxObs {
			prep.MaxObs = observed
		}
		prep.Records = append(prep.Records, item)
	}
	if len(prep.Records) == 0 {
		return BandSyncOutcome{}, &bandValidationError{"no valid records"}
	}
	if prep.MaxObs > dev.LastObservedMs {
		dev.LastObservedMs = prep.MaxObs
	}
	if err := h.data.UpsertDevice(ctx, dev); err != nil {
		return BandSyncOutcome{}, err
	}
	inserted, err := h.data.InsertRecords(ctx, instanceID, username, bandID, prep.Records, now)
	if err != nil {
		return BandSyncOutcome{}, err
	}

	out := BandSyncOutcome{
		BandDeviceID: bandID,
		Stored:       inserted.Inserted,
		Duplicates:   inserted.Duplicates,
		RecordIDs:    inserted.RecordIDs,
		Registered:   dev.HARegistered,
	}
	// 持久化成功后才进入 HA 注册/同步流程。
	syncRes, syncErr := h.syncDevice(ctx, instanceID, username, bandID, 0, false)
	out.Registered = syncRes.Registered
	out.HASynced = syncErr == nil
	out.Reported = syncRes.Reported
	out.Entities = syncRes.Entities
	out.Attempt = syncRes.Attempt
	if syncErr != nil {
		out.HAError = syncErr.Error()
		// 记录已落库，响应仍为成功；后台按退避策略重试 HA 同步。
		attempt := syncRes.Attempt
		if attempt <= 0 {
			attempt = 1
		}
		h.scheduleRetry(instanceID, username, bandID, attempt)
	}
	return out, nil
}

// IngestLegacy 兼容旧版 /sensors/report 的 band_only 请求：先持久化再走同一 HA 同步管线。
func (h *Band) IngestLegacy(ctx context.Context, username string, instanceID int64, body sensorReport, bandSensors map[string]sensorValue) (BandSyncOutcome, error) {
	raw, _ := json.Marshal(map[string]any{"legacy": true, "sensors": bandSensors, "band_model": body.BandModel})
	req := bandIngestRequest{
		BandDeviceID:   body.BandDeviceID,
		BandDeviceName: body.BandDeviceName,
		BandModel:      body.BandModel,
		Manufacturer:   "小米",
		OSVersion:      body.OSVersion,
		Trigger:        "legacy_report",
		Records: []bandRecordPayload{{
			RecordType: "legacy",
			Trigger:    "legacy_report",
			ObservedAt: time.Now().UnixMilli(),
			Raw:        raw,
			Metrics:    bandSensors,
		}},
	}
	return h.ingest(ctx, username, instanceID, &req)
}

func prepareBandRecord(bandID, defaultTrigger string, p bandRecordPayload, now int64) (store.BandRecordInput, int64, error) {
	observed := p.ObservedAt
	if observed <= 0 {
		observed = now
	}
	trigger := strings.TrimSpace(p.Trigger)
	if trigger == "" {
		trigger = strings.TrimSpace(defaultTrigger)
	}
	if trigger == "" {
		trigger = "band_update"
	}
	recordType := strings.ToLower(strings.TrimSpace(p.RecordType))
	if recordType == "" {
		recordType = "snapshot"
	}
	if len(recordType) > 32 {
		recordType = recordType[:32]
	}
	rawJSON := "{}"
	if len(p.Raw) > 0 && strings.TrimSpace(string(p.Raw)) != "null" {
		var tmp any
		if err := json.Unmarshal(p.Raw, &tmp); err != nil {
			return store.BandRecordInput{}, 0, &bandValidationError{"raw must be valid json"}
		}
		switch tmp.(type) {
		case map[string]any, []any:
			rawJSON = strings.TrimSpace(string(p.Raw))
		default:
			return store.BandRecordInput{}, 0, &bandValidationError{"raw must be a json object or array"}
		}
	}
	metrics := filterBandMetrics(p.Metrics)
	metricsBytes, _ := json.Marshal(metrics)
	if rawJSON == "{}" && len(metrics) == 0 {
		return store.BandRecordInput{}, 0, &bandValidationError{"record raw or metrics required"}
	}
	clientID := strings.TrimSpace(p.ClientRecordID)
	if clientID == "" {
		sum := sha256.Sum256([]byte(bandID + "|" + recordType + "|" + trigger + "|" + strconv.FormatInt(observed, 10) + "|" + rawJSON + "|" + string(metricsBytes)))
		clientID = "auto_" + hex.EncodeToString(sum[:16])
	}
	if len(clientID) > 128 {
		clientID = clientID[:128]
	}
	item := store.BandRecordInput{
		ClientRecordID: clientID,
		RecordType:     recordType,
		Trigger:        trigger,
		ObservedAtMs:   observed,
		RawJSON:        rawJSON,
		MetricsJSON:    string(metricsBytes),
	}
	for key, sv := range metrics {
		def := sensorDefByKey(key)
		text, num := bandStateTextAndNumber(sv.State)
		attrs := []byte("{}")
		if len(sv.Attributes) > 0 {
			if b, err := json.Marshal(sv.Attributes); err == nil {
				attrs = b
			}
		}
		item.Metrics = append(item.Metrics, store.BandMetricInput{
			Key:        key,
			StateText:  text,
			StateNum:   num,
			Unit:       def.Unit,
			Attributes: attrs,
		})
	}
	return item, observed, nil
}

func filterBandMetrics(in map[string]sensorValue) map[string]sensorValue {
	out := map[string]sensorValue{}
	for key, sv := range in {
		if !strings.HasPrefix(key, "band_") || len(key) > 64 {
			continue
		}
		if sv.State == nil {
			continue
		}
		if s, ok := sv.State.(string); ok && strings.TrimSpace(s) == "" {
			continue
		}
		out[key] = sv
	}
	return out
}

func bandStateTextAndNumber(state any) (string, *float64) {
	switch v := state.(type) {
	case float64:
		f := v
		return strconv.FormatFloat(f, 'f', -1, 64), &f
	case float32:
		f := float64(v)
		return strconv.FormatFloat(f, 'f', -1, 64), &f
	case int:
		f := float64(v)
		return strconv.FormatInt(int64(v), 10), &f
	case int64:
		f := float64(v)
		return strconv.FormatInt(v, 10), &f
	case json.Number:
		text := v.String()
		if f, err := v.Float64(); err == nil {
			return text, &f
		}
		return text, nil
	case bool:
		return strconv.FormatBool(v), nil
	case string:
		return v, nil
	default:
		b, _ := json.Marshal(v)
		return string(b), nil
	}
}

type bandSyncResult struct {
	Registered bool
	Reported   int
	Entities   int
	Attempt    int
}

// syncDevice 拉取该手环待同步记录与最新指标，经 HA 官方 mobile_app 协议注册设备/实体并推送状态。
func (h *Band) syncDevice(ctx context.Context, instanceID int64, username, bandID string, attempt int, force bool) (bandSyncResult, error) {
	dev, err := h.data.GetDevice(ctx, instanceID, username, bandID)
	if err != nil {
		return bandSyncResult{}, err
	}
	if attempt <= 0 {
		attempt = int(dev.HASyncAttempts) + 1
	}
	pending, err := h.data.PendingRecords(ctx, instanceID, username, bandID, 200)
	if err != nil {
		return bandSyncResult{Attempt: attempt}, err
	}
	recordIDs := make([]int64, 0, len(pending))
	for _, rec := range pending {
		recordIDs = append(recordIDs, rec.ID)
	}
	if len(recordIDs) == 0 {
		if !force {
			return bandSyncResult{Registered: dev.HARegistered, Attempt: int(dev.HASyncAttempts)}, nil
		}
		latestID, err := h.data.LatestRecordID(ctx, instanceID, username, bandID)
		if err != nil {
			return bandSyncResult{Attempt: attempt}, err
		}
		if latestID > 0 {
			recordIDs = append(recordIDs, latestID)
		}
	}
	if h.manager == nil || h.sensors == nil {
		err := errors.New("ha manager unavailable")
		h.recordSyncFailure(ctx, instanceID, username, bandID, recordIDs, attempt, err)
		return bandSyncResult{Attempt: attempt}, err
	}
	fail := func(err error) (bandSyncResult, error) {
		h.recordSyncFailure(ctx, instanceID, username, bandID, recordIDs, attempt, err)
		return bandSyncResult{Registered: dev.HARegistered, Attempt: attempt}, err
	}
	latest, err := h.data.LatestMetrics(ctx, instanceID, username, bandID)
	if err != nil {
		return fail(err)
	}
	metrics := make(map[string]sensorValue, len(latest))
	enabled := make(map[string]bool, len(latest))
	for _, mv := range latest {
		if !strings.HasPrefix(mv.MetricKey, "band_") {
			continue
		}
		metrics[mv.MetricKey] = bandMetricValueToSensorValue(mv)
		enabled[mv.MetricKey] = true
	}
	// 即使当前没有指标也允许注册设备/更新配置（例如配置更新场景）。
	rest, err := h.manager.RestForUser(ctx, instanceID, username)
	if err != nil {
		return fail(err)
	}
	bandName := dev.Name
	if bandName == "" {
		bandName = bandID
	}
	bandModel := dev.Model
	if bandModel == "" {
		bandModel = "Smart Band"
	}
	bandOS := dev.OSVersion
	if bandOS == "" {
		bandOS = Version
	}
	bandBody := sensorReport{
		DeviceID:     bandID,
		DeviceName:   bandName,
		Sensors:      metrics,
		Manufacturer: dev.Manufacturer,
		Model:        bandModel,
		OSName:       "band",
		OSVersion:    bandOS,
	}
	bandDev := h.sensors.lookupDevice(ctx, username, bandID)
	if bandDev == nil {
		d, uerr := (&Devices{repo: h.repo, userPrefs: h.userPrefs}).upsert(ctx, username, bandID, bandName)
		if uerr != nil {
			return fail(uerr)
		}
		bandDev = &d
	}
	bandReg, err := h.sensors.ensureRegistration(ctx, username, rest, bandDev, bandBody)
	if err != nil {
		return fail(err)
	}
	// 配置更新（改名/换型号/系统版本变化）且该设备先前已成功同步过配置时，
	// 通过官方 update_registration 更新 HA 设备注册表；webhook 失效则走重注册。
	configChanged := dev.HARegistered && dev.HAAppliedName != "" &&
		(dev.HAAppliedName != bandName || dev.HAAppliedModel != bandModel || dev.HAAppliedOSVersion != bandOS)
	if configChanged {
		if uerr := h.sensors.updateBandRegistration(ctx, rest, bandReg, store.BandDevice{
			Name: bandName, Manufacturer: dev.Manufacturer, Model: bandModel, OSVersion: bandOS,
		}); uerr != nil {
			if !webhookInvalid(uerr) {
				return fail(fmt.Errorf("update_registration: %w", uerr))
			}
			h.sensors.clearReg(ctx, username, bandID)
			if bandReg, err = h.sensors.ensureRegistration(ctx, username, rest, bandDev, bandBody); err != nil {
				return fail(err)
			}
		}
	}
	reported, err := h.sensors.pushStates(ctx, username, rest, bandReg, bandBody, enabled)
	if err != nil && webhookInvalid(err) {
		// 与 /sensors/report 一致：HA 侧设备被删除时自动重注册并重试一次。
		h.sensors.clearReg(ctx, username, bandID)
		if bandReg, err = h.sensors.ensureRegistration(ctx, username, rest, bandDev, bandBody); err != nil {
			return fail(err)
		}
		reported, err = h.sensors.pushStates(ctx, username, rest, bandReg, bandBody, enabled)
	}
	if err != nil {
		return fail(err)
	}
	syncedAt := time.Now().UnixMilli()
	if err := h.data.MarkSyncSuccess(ctx, instanceID, username, bandID, recordIDs, attempt, syncedAt, bandName, bandModel, bandOS, bandReg.WebhookID); err != nil {
		return bandSyncResult{Registered: true, Reported: reported, Attempt: attempt}, err
	}
	recID := int64(0)
	if len(recordIDs) > 0 {
		recID = recordIDs[len(recordIDs)-1]
	}
	h.data.AppendSyncLog(ctx, store.BandSyncLog{
		InstanceID:   instanceID,
		Username:     username,
		BandDeviceID: bandID,
		RecordID:     recID,
		Level:        "info",
		Action:       "sync_ok",
		Message:      fmt.Sprintf("HA 同步成功：上报 %d 项，实体 %d 项", reported, len(enabled)),
		Attempt:      attempt,
		CreatedAtMs:  syncedAt,
	})
	h.cancelRetry(instanceID, username, bandID)
	slog.Debug("band ha sync ok", "instance", instanceID, "band", bandID, "reported", reported, "records", len(recordIDs), "attempt", attempt)
	return bandSyncResult{Registered: true, Reported: reported, Entities: len(enabled), Attempt: attempt}, nil
}

func (h *Band) recordSyncFailure(ctx context.Context, instanceID int64, username, bandID string, recordIDs []int64, attempt int, err error) {
	if err == nil {
		return
	}
	msg := err.Error()
	if len(msg) > 500 {
		msg = msg[:500]
	}
	_ = h.data.MarkSyncFailure(ctx, instanceID, username, bandID, recordIDs, attempt, msg)
	recID := int64(0)
	if len(recordIDs) > 0 {
		recID = recordIDs[len(recordIDs)-1]
	}
	h.data.AppendSyncLog(ctx, store.BandSyncLog{
		InstanceID:   instanceID,
		Username:     username,
		BandDeviceID: bandID,
		RecordID:     recID,
		Level:        "error",
		Action:       "sync_failed",
		Message:      "HA 同步失败",
		Error:        msg,
		Attempt:      attempt,
		CreatedAtMs:  time.Now().UnixMilli(),
	})
	slog.Warn("band ha sync failed", "instance", instanceID, "band", bandID, "attempt", attempt, "err", msg)
}

func (h *Band) scheduleRetry(instanceID int64, username, bandID string, attempt int) {
	if h.retryBase <= 0 || h.maxRetries <= 0 || attempt >= h.maxRetries {
		return
	}
	delay := h.retryBase << (attempt - 1)
	if delay > 5*time.Minute {
		delay = 5 * time.Minute
	}
	key := fmt.Sprintf("%d|%s|%s", instanceID, username, bandID)
	h.retryMu.Lock()
	if _, exists := h.retry[key]; exists {
		h.retryMu.Unlock()
		return
	}
	var timer *time.Timer
	timer = time.AfterFunc(delay, func() {
		h.retryMu.Lock()
		if h.retry[key] == timer {
			delete(h.retry, key)
		}
		h.retryMu.Unlock()
		ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
		defer cancel()
		if _, err := h.syncDevice(ctx, instanceID, username, bandID, 0, false); err != nil {
			dev, gerr := h.data.GetDevice(ctx, instanceID, username, bandID)
			next := attempt + 1
			if gerr == nil && int(dev.HASyncAttempts) > next {
				next = int(dev.HASyncAttempts)
			}
			h.scheduleRetry(instanceID, username, bandID, next)
		}
	})
	h.retry[key] = timer
	h.retryMu.Unlock()
}

func (h *Band) cancelRetry(instanceID int64, username, bandID string) {
	key := fmt.Sprintf("%d|%s|%s", instanceID, username, bandID)
	h.retryMu.Lock()
	if t := h.retry[key]; t != nil {
		t.Stop()
		delete(h.retry, key)
	}
	h.retryMu.Unlock()
}

// Sync POST /instances/{id}/band/devices/{band_device_id}/sync
// 手动重试/刷新：配置更新或手环重连后可显式触发，将最新指标重新推送到 HA。
func (h *Band) Sync(w http.ResponseWriter, r *http.Request) {
	id, ok := pathID(r)
	if !ok {
		WriteErr(w, 400, "bad_request", "invalid instance id")
		return
	}
	username := rUsername(r)
	bandID := strings.TrimSpace(chi.URLParam(r, "band_device_id"))
	if bandID == "" {
		WriteErr(w, 400, "bad_request", "band_device_id required")
		return
	}
	if _, err := h.data.GetDevice(r.Context(), id, username, bandID); err != nil {
		if errors.Is(err, store.ErrNotFound) {
			WriteErr(w, 404, "not_found", "band device not found")
			return
		}
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	res, err := h.syncDevice(r.Context(), id, username, bandID, 0, true)
	if err != nil {
		h.scheduleRetry(id, username, bandID, maxInt(res.Attempt, 1))
	}
	out := BandSyncOutcome{
		BandDeviceID: bandID,
		Registered:   res.Registered,
		HASynced:     err == nil,
		Reported:     res.Reported,
		Entities:     res.Entities,
		Attempt:      res.Attempt,
	}
	if err != nil {
		out.HAError = err.Error()
	}
	WriteJSON(w, 200, out)
}

// UpdateDevice PUT /instances/{id}/band/devices/{band_device_id}
// 配置更新：修改手环别名/型号/系统版本，并自动刷新 HA 注册信息与最新状态。
func (h *Band) UpdateDevice(w http.ResponseWriter, r *http.Request) {
	id, ok := pathID(r)
	if !ok {
		WriteErr(w, 400, "bad_request", "invalid instance id")
		return
	}
	bandID := strings.TrimSpace(chi.URLParam(r, "band_device_id"))
	if bandID == "" {
		WriteErr(w, 400, "bad_request", "band_device_id required")
		return
	}
	var body struct {
		Name      string `json:"name"`
		Model     string `json:"model"`
		OSVersion string `json:"os_version"`
	}
	if err := DecodeBody(r, &body); err != nil {
		WriteErr(w, 400, "bad_request", "bad payload")
		return
	}
	username := rUsername(r)
	if err := h.data.UpdateDeviceMeta(r.Context(), id, username, bandID,
		strings.TrimSpace(body.Name), strings.TrimSpace(body.Model), strings.TrimSpace(body.OSVersion)); err != nil {
		if errors.Is(err, store.ErrNotFound) {
			WriteErr(w, 404, "not_found", "band device not found")
			return
		}
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	dev, _ := h.data.GetDevice(r.Context(), id, username, bandID)
	res, err := h.syncDevice(r.Context(), id, username, bandID, 0, true)
	if err != nil {
		h.scheduleRetry(id, username, bandID, maxInt(res.Attempt, 1))
	}
	out := BandSyncOutcome{
		BandDeviceID: bandID,
		Registered:   res.Registered,
		HASynced:     err == nil,
		Reported:     res.Reported,
		Entities:     res.Entities,
		Attempt:      res.Attempt,
	}
	if err != nil {
		out.HAError = err.Error()
	}
	WriteJSON(w, 200, map[string]any{
		"device":    dev,
		"ha_synced": out.HASynced,
		"ha_error":  out.HAError,
		"outcome":   out,
	})
}

// ListDevices GET /instances/{id}/band/devices
func (h *Band) ListDevices(w http.ResponseWriter, r *http.Request) {
	id, ok := pathID(r)
	if !ok {
		WriteErr(w, 400, "bad_request", "invalid instance id")
		return
	}
	devs, err := h.data.ListDevices(r.Context(), id, rUsername(r))
	if err != nil {
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	WriteJSON(w, 200, map[string]any{"items": devs, "total": len(devs)})
}

// ListRecords GET /instances/{id}/band/records?band_device_id=&record_type=&from=&to=&limit=&offset=
func (h *Band) ListRecords(w http.ResponseWriter, r *http.Request) {
	id, ok := pathID(r)
	if !ok {
		WriteErr(w, 400, "bad_request", "invalid instance id")
		return
	}
	q := r.URL.Query()
	f := store.BandRecordFilter{
		InstanceID:   id,
		Username:     rUsername(r),
		BandDeviceID: strings.TrimSpace(q.Get("band_device_id")),
		RecordType:   strings.TrimSpace(q.Get("record_type")),
		FromMs:       queryInt64(q.Get("from")),
		ToMs:         queryInt64(q.Get("to")),
		Limit:        int(queryInt64(q.Get("limit"))),
		Offset:       int(queryInt64(q.Get("offset"))),
	}
	items, total, err := h.data.ListRecords(r.Context(), f)
	if err != nil {
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	if f.Limit <= 0 {
		f.Limit = 100
	}
	WriteJSON(w, 200, map[string]any{"items": items, "total": total, "limit": f.Limit, "offset": f.Offset})
}

// ListMetrics GET /instances/{id}/band/metrics?band_device_id=&metric_key=&from=&to=&limit=
func (h *Band) ListMetrics(w http.ResponseWriter, r *http.Request) {
	id, ok := pathID(r)
	if !ok {
		WriteErr(w, 400, "bad_request", "invalid instance id")
		return
	}
	q := r.URL.Query()
	items, err := h.data.ListMetricValues(r.Context(), store.BandMetricFilter{
		InstanceID:   id,
		Username:     rUsername(r),
		BandDeviceID: strings.TrimSpace(q.Get("band_device_id")),
		MetricKey:    strings.TrimSpace(q.Get("metric_key")),
		FromMs:       queryInt64(q.Get("from")),
		ToMs:         queryInt64(q.Get("to")),
		Limit:        int(queryInt64(q.Get("limit"))),
	})
	if err != nil {
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	WriteJSON(w, 200, map[string]any{"items": items, "total": len(items)})
}

// ListSyncLogs GET /instances/{id}/band/sync-logs?band_device_id=&limit=
func (h *Band) ListSyncLogs(w http.ResponseWriter, r *http.Request) {
	id, ok := pathID(r)
	if !ok {
		WriteErr(w, 400, "bad_request", "invalid instance id")
		return
	}
	q := r.URL.Query()
	items, err := h.data.ListSyncLogs(r.Context(), id, rUsername(r),
		strings.TrimSpace(q.Get("band_device_id")), int(queryInt64(q.Get("limit"))))
	if err != nil {
		WriteErr(w, 500, "internal", err.Error())
		return
	}
	WriteJSON(w, 200, map[string]any{"items": items, "total": len(items)})
}

// Definitions GET /instances/{id}/band/definitions
// 返回按 HA mobile_app 官方 register_sensor 协议生成的手环实体定义与设备配置模板。
func (h *Band) Definitions(w http.ResponseWriter, r *http.Request) {
	WriteJSON(w, 200, map[string]any{
		"protocol": "mobile_app",
		"entities": bandEntityDefinitions(),
		"device_config_template": map[string]any{
			"app_id":              "stickykee",
			"app_name":            "stickykee",
			"manufacturer":        "小米",
			"model":               "Smart Band",
			"os_name":             "band",
			"os_version":          "1.0.0",
			"supports_encryption": false,
		},
		"commands": []string{"register_sensor", "update_sensor_states", "update_registration"},
	})
}

func queryInt64(s string) int64 {
	v, _ := strconv.ParseInt(strings.TrimSpace(s), 10, 64)
	return v
}

func maxInt(a, b int) int {
	if a > b {
		return a
	}
	return b
}
