package store

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"
)

// BandDevice 手环设备元数据与 HA 同步状态。
type BandDevice struct {
	InstanceID         int64  `json:"instance_id"`
	Username           string `json:"-"`
	BandDeviceID       string `json:"band_device_id"`
	Name               string `json:"name"`
	Model              string `json:"model"`
	Manufacturer       string `json:"manufacturer"`
	OSVersion          string `json:"os_version"`
	FirstSeenMs        int64  `json:"first_seen_ms"`
	LastSeenMs         int64  `json:"last_seen_ms"`
	LastObservedMs     int64  `json:"last_observed_ms"`
	RecordCount        int64  `json:"record_count"`
	HARegistered       bool   `json:"ha_registered"`
	HAWebhookID        string `json:"-"`
	HAAppliedName      string `json:"-"`
	HAAppliedModel     string `json:"-"`
	HAAppliedOSVersion string `json:"-"`
	HASyncedAtMs       int64  `json:"ha_synced_at_ms"`
	HALastError        string `json:"ha_last_error"`
	HASyncAttempts     int64  `json:"ha_sync_attempts"`
}

// BandRecord 一条持久化的手环记录（原始数据 + 处理后指标）。
type BandRecord struct {
	ID             int64           `json:"id"`
	InstanceID     int64           `json:"instance_id"`
	Username       string          `json:"-"`
	BandDeviceID   string          `json:"band_device_id"`
	ClientRecordID string          `json:"client_record_id"`
	RecordType     string          `json:"record_type"`
	Trigger        string          `json:"trigger,omitempty"`
	ObservedAtMs   int64           `json:"observed_at_ms"`
	ReceivedAtMs   int64           `json:"received_at_ms"`
	Raw            json.RawMessage `json:"raw"`
	Metrics        json.RawMessage `json:"metrics"`
	HASyncStatus   string          `json:"ha_sync_status"`
	HASyncAttempts int64           `json:"ha_sync_attempts"`
	HASyncedAtMs   int64           `json:"ha_synced_at_ms"`
	HALastError    string          `json:"ha_last_error,omitempty"`
}

// BandMetricValue 展开后的单指标值（查询时间序列用）。
type BandMetricValue struct {
	RecordID     int64           `json:"record_id,omitempty"`
	MetricKey    string          `json:"metric_key"`
	State        any             `json:"state,omitempty"`
	StateText    string          `json:"state_text"`
	StateNum     *float64        `json:"state_num,omitempty"`
	Unit         string          `json:"unit,omitempty"`
	Attributes   json.RawMessage `json:"attributes,omitempty"`
	ObservedAtMs int64           `json:"observed_at_ms"`
	ReceivedAtMs int64           `json:"received_at_ms,omitempty"`
}

// BandMetricInput 写入记录时附带的指标结构。
type BandMetricInput struct {
	Key        string
	StateText  string
	StateNum   *float64
	Unit       string
	Attributes json.RawMessage
}

// BandRecordInput 写入记录的结构（已序列化 JSON）。
type BandRecordInput struct {
	ClientRecordID string
	RecordType     string
	Trigger        string
	ObservedAtMs   int64
	RawJSON        string
	MetricsJSON    string
	Metrics        []BandMetricInput
}

// BandInsertResult 批量写入结果。
type BandInsertResult struct {
	Inserted    int
	Duplicates  int
	RecordIDs   []int64
	MaxObserved int64
}

// BandSyncLog HA 同步/重试审计日志。
type BandSyncLog struct {
	ID           int64  `json:"id,omitempty"`
	InstanceID   int64  `json:"instance_id"`
	Username     string `json:"-"`
	BandDeviceID string `json:"band_device_id"`
	RecordID     int64  `json:"record_id,omitempty"`
	Level        string `json:"level"`
	Action       string `json:"action"`
	Message      string `json:"message"`
	Error        string `json:"error,omitempty"`
	Attempt      int    `json:"attempt,omitempty"`
	CreatedAtMs  int64  `json:"created_at_ms"`
}

// BandRecordFilter 查询过滤条件。
type BandRecordFilter struct {
	InstanceID   int64
	Username     string
	BandDeviceID string
	RecordType   string
	FromMs       int64
	ToMs         int64
	Limit        int
	Offset       int
}

// BandMetricFilter 指标时间序列查询条件。
type BandMetricFilter struct {
	InstanceID   int64
	Username     string
	BandDeviceID string
	MetricKey    string
	FromMs       int64
	ToMs         int64
	Limit        int
}

// BandRepo 手环数据仓储。
type BandRepo struct{ db *sql.DB }

func NewBandRepo(db *sql.DB) *BandRepo { return &BandRepo{db: db} }

// GetDevice 查询手环设备；不存在返回 ErrNotFound。
func (r *BandRepo) GetDevice(ctx context.Context, instanceID int64, username, bandID string) (BandDevice, error) {
	row := r.db.QueryRowContext(ctx, `
		SELECT instance_id, username, band_device_id, name, model, manufacturer, os_version,
		       first_seen_ms, last_seen_ms, last_observed_ms, record_count,
		       ha_registered, ha_webhook_id, ha_applied_name, ha_applied_model, ha_applied_os_version,
		       ha_synced_at_ms, ha_last_error, ha_sync_attempts
		FROM band_devices WHERE instance_id=? AND username=? AND band_device_id=?`,
		instanceID, username, bandID)
	var d BandDevice
	var reg int
	err := row.Scan(&d.InstanceID, &d.Username, &d.BandDeviceID, &d.Name, &d.Model, &d.Manufacturer, &d.OSVersion,
		&d.FirstSeenMs, &d.LastSeenMs, &d.LastObservedMs, &d.RecordCount,
		&reg, &d.HAWebhookID, &d.HAAppliedName, &d.HAAppliedModel, &d.HAAppliedOSVersion,
		&d.HASyncedAtMs, &d.HALastError, &d.HASyncAttempts)
	if errors.Is(err, sql.ErrNoRows) {
		return BandDevice{}, ErrNotFound
	}
	d.HARegistered = reg != 0
	return d, err
}

// UpsertDevice 写入/更新手环元数据（保留首次时间与 HA 状态字段）。
func (r *BandRepo) UpsertDevice(ctx context.Context, d BandDevice) error {
	now := time.Now().UnixMilli()
	if d.FirstSeenMs <= 0 {
		d.FirstSeenMs = now
	}
	if d.LastSeenMs <= 0 {
		d.LastSeenMs = now
	}
	if d.Manufacturer == "" {
		d.Manufacturer = "小米"
	}
	_, err := r.db.ExecContext(ctx, `
		INSERT INTO band_devices(instance_id, username, band_device_id, name, model, manufacturer, os_version,
		                         first_seen_ms, last_seen_ms, last_observed_ms, record_count)
		VALUES(?,?,?,?,?,?,?,?,?,?,0)
		ON CONFLICT(instance_id, username, band_device_id) DO UPDATE SET
			name = CASE WHEN excluded.name <> '' THEN excluded.name ELSE band_devices.name END,
			model = CASE WHEN excluded.model <> '' THEN excluded.model ELSE band_devices.model END,
			manufacturer = CASE WHEN excluded.manufacturer <> '' THEN excluded.manufacturer ELSE band_devices.manufacturer END,
			os_version = CASE WHEN excluded.os_version <> '' THEN excluded.os_version ELSE band_devices.os_version END,
			last_seen_ms = MAX(band_devices.last_seen_ms, excluded.last_seen_ms),
			last_observed_ms = MAX(band_devices.last_observed_ms, excluded.last_observed_ms)`,
		d.InstanceID, d.Username, d.BandDeviceID, d.Name, d.Model, d.Manufacturer, d.OSVersion,
		d.FirstSeenMs, d.LastSeenMs, d.LastObservedMs)
	return err
}

// UpdateDeviceMeta 手动更新配置（名称/型号/系统版本），保留 HA 已应用字段以便检测配置变更。
func (r *BandRepo) UpdateDeviceMeta(ctx context.Context, instanceID int64, username, bandID, name, model, osVersion string) error {
	res, err := r.db.ExecContext(ctx, `
		UPDATE band_devices SET
			name = CASE WHEN ? <> '' THEN ? ELSE name END,
			model = CASE WHEN ? <> '' THEN ? ELSE model END,
			os_version = CASE WHEN ? <> '' THEN ? ELSE os_version END,
			last_seen_ms = ?
		WHERE instance_id=? AND username=? AND band_device_id=?`,
		name, name, model, model, osVersion, osVersion, time.Now().UnixMilli(),
		instanceID, username, bandID)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return ErrNotFound
	}
	return nil
}

// ListDevices 列出手环设备。
func (r *BandRepo) ListDevices(ctx context.Context, instanceID int64, username string) ([]BandDevice, error) {
	rows, err := r.db.QueryContext(ctx, `
		SELECT instance_id, username, band_device_id, name, model, manufacturer, os_version,
		       first_seen_ms, last_seen_ms, last_observed_ms, record_count,
		       ha_registered, ha_webhook_id, ha_applied_name, ha_applied_model, ha_applied_os_version,
		       ha_synced_at_ms, ha_last_error, ha_sync_attempts
		FROM band_devices WHERE instance_id=? AND username=? ORDER BY last_seen_ms DESC, band_device_id`,
		instanceID, username)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []BandDevice{}
	for rows.Next() {
		var d BandDevice
		var reg int
		if err := rows.Scan(&d.InstanceID, &d.Username, &d.BandDeviceID, &d.Name, &d.Model, &d.Manufacturer, &d.OSVersion,
			&d.FirstSeenMs, &d.LastSeenMs, &d.LastObservedMs, &d.RecordCount,
			&reg, &d.HAWebhookID, &d.HAAppliedName, &d.HAAppliedModel, &d.HAAppliedOSVersion,
			&d.HASyncedAtMs, &d.HALastError, &d.HASyncAttempts); err != nil {
			return nil, err
		}
		d.HARegistered = reg != 0
		out = append(out, d)
	}
	return out, rows.Err()
}

// InsertRecords 事务批量写入记录与展开指标；client_record_id 冲突时幂等跳过并计入 duplicates。
func (r *BandRepo) InsertRecords(ctx context.Context, instanceID int64, username, bandID string, items []BandRecordInput, receivedAtMs int64) (BandInsertResult, error) {
	// 先补设备行，确保外键/统计可用（即使调用方已 upsert 也幂等）。
	if _, err := r.db.ExecContext(ctx, `
		INSERT OR IGNORE INTO band_devices(instance_id, username, band_device_id, first_seen_ms, last_seen_ms)
		VALUES(?,?,?,?,?)`, instanceID, username, bandID, receivedAtMs, receivedAtMs); err != nil {
		return BandInsertResult{}, err
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return BandInsertResult{}, err
	}
	defer func() { _ = tx.Rollback() }()

	var res BandInsertResult
	for _, it := range items {
		if it.ClientRecordID == "" {
			return BandInsertResult{}, errors.New("client_record_id required")
		}
		ins, err := tx.ExecContext(ctx, `
			INSERT OR IGNORE INTO band_records(
				instance_id, username, band_device_id, client_record_id, record_type, trigger,
				observed_at_ms, received_at_ms, raw_json, metrics_json, ha_sync_status
			) VALUES(?,?,?,?,?,?,?,?,?,?, 'pending')`,
			instanceID, username, bandID, it.ClientRecordID, it.RecordType, it.Trigger,
			it.ObservedAtMs, receivedAtMs, it.RawJSON, it.MetricsJSON)
		if err != nil {
			return BandInsertResult{}, err
		}
		affected, _ := ins.RowsAffected()
		if affected == 0 {
			res.Duplicates++
			continue
		}
		recordID, _ := ins.LastInsertId()
		for _, m := range it.Metrics {
			var num any
			if m.StateNum != nil {
				num = *m.StateNum
			}
			attrs := string(m.Attributes)
			if attrs == "" {
				attrs = "{}"
			}
			if _, err := tx.ExecContext(ctx, `
				INSERT INTO band_metric_values(
					record_id, instance_id, username, band_device_id, metric_key,
					state_text, state_num, unit, attributes_json, observed_at_ms, received_at_ms
				) VALUES(?,?,?,?,?,?,?,?,?,?,?)`,
				recordID, instanceID, username, bandID, m.Key,
				m.StateText, num, m.Unit, attrs, it.ObservedAtMs, receivedAtMs); err != nil {
				return BandInsertResult{}, err
			}
		}
		res.Inserted++
		res.RecordIDs = append(res.RecordIDs, recordID)
		if it.ObservedAtMs > res.MaxObserved {
			res.MaxObserved = it.ObservedAtMs
		}
	}
	if res.Inserted > 0 {
		if _, err := tx.ExecContext(ctx, `
			UPDATE band_devices SET
				record_count = record_count + ?,
				last_observed_ms = MAX(last_observed_ms, ?),
				last_seen_ms = MAX(last_seen_ms, ?)
			WHERE instance_id=? AND username=? AND band_device_id=?`,
			res.Inserted, res.MaxObserved, receivedAtMs, instanceID, username, bandID); err != nil {
			return BandInsertResult{}, err
		}
	}
	if err := tx.Commit(); err != nil {
		return BandInsertResult{}, err
	}
	return res, nil
}

func scanBandRecord(rows *sql.Rows) (BandRecord, error) {
	var rec BandRecord
	var raw, metrics string
	err := rows.Scan(&rec.ID, &rec.InstanceID, &rec.Username, &rec.BandDeviceID, &rec.ClientRecordID,
		&rec.RecordType, &rec.Trigger, &rec.ObservedAtMs, &rec.ReceivedAtMs, &raw, &metrics,
		&rec.HASyncStatus, &rec.HASyncAttempts, &rec.HASyncedAtMs, &rec.HALastError)
	if err != nil {
		return rec, err
	}
	rec.Raw = json.RawMessage(raw)
	rec.Metrics = json.RawMessage(metrics)
	return rec, nil
}

const bandRecordCols = `id, instance_id, username, band_device_id, client_record_id, record_type, trigger,
	observed_at_ms, received_at_ms, raw_json, metrics_json, ha_sync_status, ha_sync_attempts, ha_synced_at_ms, ha_last_error`

// ListRecords 按条件分页查询记录（时间倒序）。
func (r *BandRepo) ListRecords(ctx context.Context, f BandRecordFilter) ([]BandRecord, int, error) {
	if f.Limit <= 0 {
		f.Limit = 100
	}
	if f.Limit > 500 {
		f.Limit = 500
	}
	if f.Offset < 0 {
		f.Offset = 0
	}
	where := []string{"instance_id=?", "username=?"}
	args := []any{f.InstanceID, f.Username}
	if f.BandDeviceID != "" {
		where = append(where, "band_device_id=?")
		args = append(args, f.BandDeviceID)
	}
	if f.RecordType != "" {
		where = append(where, "record_type=?")
		args = append(args, f.RecordType)
	}
	if f.FromMs > 0 {
		where = append(where, "observed_at_ms>=?")
		args = append(args, f.FromMs)
	}
	if f.ToMs > 0 {
		where = append(where, "observed_at_ms<=?")
		args = append(args, f.ToMs)
	}
	cond := strings.Join(where, " AND ")
	var total int
	if err := r.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM band_records WHERE `+cond, args...).Scan(&total); err != nil {
		return nil, 0, err
	}
	q := `SELECT ` + bandRecordCols + ` FROM band_records WHERE ` + cond +
		` ORDER BY observed_at_ms DESC, id DESC LIMIT ? OFFSET ?`
	qargs := append(append([]any{}, args...), f.Limit, f.Offset)
	rows, err := r.db.QueryContext(ctx, q, qargs...)
	if err != nil {
		return nil, 0, err
	}
	defer rows.Close()
	out := []BandRecord{}
	for rows.Next() {
		rec, err := scanBandRecord(rows)
		if err != nil {
			return nil, 0, err
		}
		out = append(out, rec)
	}
	return out, total, rows.Err()
}

// PendingRecords 返回待同步/上次失败的记录（按观测时间升序，确保状态按时间前进）。
func (r *BandRepo) PendingRecords(ctx context.Context, instanceID int64, username, bandID string, limit int) ([]BandRecord, error) {
	if limit <= 0 || limit > 500 {
		limit = 200
	}
	rows, err := r.db.QueryContext(ctx, `
		SELECT `+bandRecordCols+` FROM band_records
		WHERE instance_id=? AND username=? AND band_device_id=? AND ha_sync_status IN ('pending','failed')
		ORDER BY observed_at_ms ASC, id ASC LIMIT ?`,
		instanceID, username, bandID, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []BandRecord{}
	for rows.Next() {
		rec, err := scanBandRecord(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, rec)
	}
	return out, rows.Err()
}

// LatestRecordID 返回该手环最新一条记录的 ID（无记录返回 0）。
func (r *BandRepo) LatestRecordID(ctx context.Context, instanceID int64, username, bandID string) (int64, error) {
	var id int64
	err := r.db.QueryRowContext(ctx, `
		SELECT id FROM band_records WHERE instance_id=? AND username=? AND band_device_id=?
		ORDER BY observed_at_ms DESC, id DESC LIMIT 1`, instanceID, username, bandID).Scan(&id)
	if errors.Is(err, sql.ErrNoRows) {
		return 0, nil
	}
	return id, err
}

// LatestMetrics 返回该手环每个 metric_key 的最新值（按观测时间取最新一条记录中的指标）。
func (r *BandRepo) LatestMetrics(ctx context.Context, instanceID int64, username, bandID string) ([]BandMetricValue, error) {
	rows, err := r.db.QueryContext(ctx, `
		SELECT record_id, metric_key, state_text, state_num, unit, attributes_json, observed_at_ms, received_at_ms
		FROM band_metric_values
		WHERE id IN (
			SELECT MAX(id) FROM band_metric_values
			WHERE instance_id=? AND username=? AND band_device_id=?
			GROUP BY metric_key
		)
		ORDER BY metric_key`, instanceID, username, bandID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []BandMetricValue{}
	for rows.Next() {
		var v BandMetricValue
		var num sql.NullFloat64
		var attrs string
		if err := rows.Scan(&v.RecordID, &v.MetricKey, &v.StateText, &num, &v.Unit, &attrs, &v.ObservedAtMs, &v.ReceivedAtMs); err != nil {
			return nil, err
		}
		if num.Valid {
			f := num.Float64
			v.StateNum = &f
			v.State = f
		} else {
			v.State = v.StateText
		}
		if attrs != "" && attrs != "{}" {
			v.Attributes = json.RawMessage(attrs)
		}
		out = append(out, v)
	}
	return out, rows.Err()
}

// ListMetricValues 查询指标时间序列。
func (r *BandRepo) ListMetricValues(ctx context.Context, f BandMetricFilter) ([]BandMetricValue, error) {
	if f.Limit <= 0 {
		f.Limit = 500
	}
	if f.Limit > 2000 {
		f.Limit = 2000
	}
	where := []string{"instance_id=?", "username=?"}
	args := []any{f.InstanceID, f.Username}
	if f.BandDeviceID != "" {
		where = append(where, "band_device_id=?")
		args = append(args, f.BandDeviceID)
	}
	if f.MetricKey != "" {
		where = append(where, "metric_key=?")
		args = append(args, f.MetricKey)
	}
	if f.FromMs > 0 {
		where = append(where, "observed_at_ms>=?")
		args = append(args, f.FromMs)
	}
	if f.ToMs > 0 {
		where = append(where, "observed_at_ms<=?")
		args = append(args, f.ToMs)
	}
	q := `SELECT record_id, metric_key, state_text, state_num, unit, attributes_json, observed_at_ms, received_at_ms
		FROM band_metric_values WHERE ` + strings.Join(where, " AND ") +
		` ORDER BY observed_at_ms DESC, id DESC LIMIT ?`
	args = append(args, f.Limit)
	rows, err := r.db.QueryContext(ctx, q, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []BandMetricValue{}
	for rows.Next() {
		var v BandMetricValue
		var num sql.NullFloat64
		var attrs string
		if err := rows.Scan(&v.RecordID, &v.MetricKey, &v.StateText, &num, &v.Unit, &attrs, &v.ObservedAtMs, &v.ReceivedAtMs); err != nil {
			return nil, err
		}
		if num.Valid {
			fv := num.Float64
			v.StateNum = &fv
			v.State = fv
		} else {
			v.State = v.StateText
		}
		if attrs != "" && attrs != "{}" {
			v.Attributes = json.RawMessage(attrs)
		}
		out = append(out, v)
	}
	return out, rows.Err()
}

// MarkSyncSuccess 标记记录与设备 HA 同步成功，并记录已应用到 HA 的配置元数据。
func (r *BandRepo) MarkSyncSuccess(ctx context.Context, instanceID int64, username, bandID string, recordIDs []int64, attempt int, syncedAtMs int64, name, model, osVersion, webhookID string) error {
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()
	for _, id := range recordIDs {
		if _, err := tx.ExecContext(ctx, `
			UPDATE band_records SET ha_sync_status='synced', ha_sync_attempts=?, ha_synced_at_ms=?, ha_last_error=''
			WHERE id=? AND instance_id=? AND username=?`, attempt, syncedAtMs, id, instanceID, username); err != nil {
			return err
		}
	}
	if _, err := tx.ExecContext(ctx, `
		UPDATE band_devices SET
			ha_registered=1, ha_webhook_id=?, ha_applied_name=?, ha_applied_model=?, ha_applied_os_version=?,
			ha_synced_at_ms=?, ha_last_error='', ha_sync_attempts=?
		WHERE instance_id=? AND username=? AND band_device_id=?`,
		webhookID, name, model, osVersion, syncedAtMs, attempt, instanceID, username, bandID); err != nil {
		return err
	}
	return tx.Commit()
}

// MarkSyncFailure 标记记录与设备 HA 同步失败，保留重试所需信息。
func (r *BandRepo) MarkSyncFailure(ctx context.Context, instanceID int64, username, bandID string, recordIDs []int64, attempt int, errMsg string) error {
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()
	for _, id := range recordIDs {
		if _, err := tx.ExecContext(ctx, `
			UPDATE band_records SET ha_sync_status='failed', ha_sync_attempts=?, ha_last_error=?
			WHERE id=? AND instance_id=? AND username=?`, attempt, errMsg, id, instanceID, username); err != nil {
			return err
		}
	}
	if _, err := tx.ExecContext(ctx, `
		UPDATE band_devices SET ha_last_error=?, ha_sync_attempts=?
		WHERE instance_id=? AND username=? AND band_device_id=?`,
		errMsg, attempt, instanceID, username, bandID); err != nil {
		return err
	}
	return tx.Commit()
}

// AppendSyncLog 写入 HA 同步审计日志（失败不影响主流程）。
func (r *BandRepo) AppendSyncLog(ctx context.Context, l BandSyncLog) {
	if l.CreatedAtMs <= 0 {
		l.CreatedAtMs = time.Now().UnixMilli()
	}
	if l.Level == "" {
		l.Level = "info"
	}
	_, _ = r.db.ExecContext(ctx, `
		INSERT INTO band_sync_logs(instance_id, username, band_device_id, record_id, level, action, message, error, attempt, created_at_ms)
		VALUES(?,?,?,?,?,?,?,?,?,?)`,
		l.InstanceID, l.Username, l.BandDeviceID, l.RecordID, l.Level, l.Action, l.Message, l.Error, l.Attempt, l.CreatedAtMs)
}

// ListSyncLogs 查询同步日志（倒序）。
func (r *BandRepo) ListSyncLogs(ctx context.Context, instanceID int64, username, bandID string, limit int) ([]BandSyncLog, error) {
	if limit <= 0 || limit > 500 {
		limit = 100
	}
	args := []any{instanceID, username}
	where := "instance_id=? AND username=?"
	if bandID != "" {
		where += " AND band_device_id=?"
		args = append(args, bandID)
	}
	args = append(args, limit)
	rows, err := r.db.QueryContext(ctx, `
		SELECT id, instance_id, username, band_device_id, record_id, level, action, message, error, attempt, created_at_ms
		FROM band_sync_logs WHERE `+where+` ORDER BY id DESC LIMIT ?`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []BandSyncLog{}
	for rows.Next() {
		var l BandSyncLog
		if err := rows.Scan(&l.ID, &l.InstanceID, &l.Username, &l.BandDeviceID, &l.RecordID, &l.Level, &l.Action, &l.Message, &l.Error, &l.Attempt, &l.CreatedAtMs); err != nil {
			return nil, err
		}
		out = append(out, l)
	}
	return out, rows.Err()
}

// BandRepoError 便于上层包装错误。
func BandRepoError(op string, err error) error {
	if err == nil {
		return nil
	}
	return fmt.Errorf("band_repo.%s: %w", op, err)
}
