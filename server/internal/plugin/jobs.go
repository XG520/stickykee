package plugin

import (
	"context"
	"encoding/json"
	"fmt"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

// JobEnv 单次任务执行所需的环境：解密后的配置 + 已注入的服务端能力。
type JobEnv struct {
	Config   map[string]string
	Services Services
}

// EnvProvider 按插件记录构造执行环境（由 handler 注入：解密配置、按安装者身份调用 HA）。
type EnvProvider func(rec Record) JobEnv

// JobState 定时任务运行状态（供插件中心展示）。
type JobState struct {
	PluginID  string `json:"pluginId"`
	JobID     string `json:"jobId"`
	Name      string `json:"name,omitempty"`
	Every     string `json:"every"`
	Entity    string `json:"entity,omitempty"`
	LastRun   string `json:"lastRun,omitempty"`
	NextRun   string `json:"nextRun,omitempty"`
	LastError string `json:"lastError,omitempty"`
	LastState string `json:"lastState,omitempty"`
	Runs      int    `json:"runs"`
}

// JobRunner 插件定时任务调度器：按清单 jobs[].every 周期执行动作，
// 可选把结果发布为 HA 传感器（entity 配置）。停用的插件不执行。
type JobRunner struct {
	store    *Store
	exec     *Executor
	env      EnvProvider
	interval time.Duration
	mu       sync.Mutex
	last     map[string]time.Time
	states   map[string]*JobState
}

// NewJobRunner 构造调度器（env 为 nil 时任务不执行，避免半初始化状态下误跑）。
func NewJobRunner(store *Store, exec *Executor, env EnvProvider) *JobRunner {
	return &JobRunner{
		store:    store,
		exec:     exec,
		env:      env,
		interval: 5 * time.Second,
		last:     map[string]time.Time{},
		states:   map[string]*JobState{},
	}
}

// Start 启动后台调度（ctx 取消即退出）。
func (r *JobRunner) Start(ctx context.Context) {
	go func() {
		t := time.NewTicker(r.interval)
		defer t.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-t.C:
				r.sweep(ctx)
			}
		}
	}()
}

// Status 返回全部任务状态（按插件 id + 任务 id 排序）。
func (r *JobRunner) Status() []JobState {
	r.mu.Lock()
	out := make([]JobState, 0, len(r.states))
	for _, s := range r.states {
		out = append(out, *s)
	}
	r.mu.Unlock()
	sort.Slice(out, func(i, j int) bool {
		if out[i].PluginID != out[j].PluginID {
			return out[i].PluginID < out[j].PluginID
		}
		return out[i].JobID < out[j].JobID
	})
	return out
}

func (r *JobRunner) sweep(ctx context.Context) {
	if r.env == nil {
		return
	}
	for _, rec := range r.store.List() {
		if !rec.Enabled || len(rec.Jobs) == 0 {
			continue
		}
		var env *JobEnv
		for _, job := range rec.Jobs {
			every, err := parseEvery(job.Every)
			if err != nil {
				continue
			}
			key := rec.ID + "/" + job.ID
			r.mu.Lock()
			last := r.last[key]
			due := last.IsZero() || time.Since(last) >= every
			r.mu.Unlock()
			if !due {
				continue
			}
			// 先记执行时间再执行：单次任务耗时不会导致同一轮重复触发。
			r.mu.Lock()
			r.last[key] = time.Now()
			r.mu.Unlock()
			if env == nil {
				e := r.env(rec)
				env = &e
			}
			r.runJob(ctx, rec, job, *env, every)
		}
	}
}

func (r *JobRunner) runJob(ctx context.Context, rec Record, job Job, env JobEnv, every time.Duration) {
	// 调度跑在独立 goroutine：任何插件引发的 panic 都不能带崩整个进程。
	defer func() {
		if rec2 := recover(); rec2 != nil {
			r.mu.Lock()
			key := rec.ID + "/" + job.ID
			state := r.states[key]
			if state == nil {
				state = &JobState{PluginID: rec.ID, JobID: job.ID, Name: job.Name, Every: job.Every}
				r.states[key] = state
			}
			state.LastError = fmt.Sprintf("任务执行异常：%v", rec2)
			r.mu.Unlock()
		}
	}()
	key := rec.ID + "/" + job.ID
	jobCtx, cancel := context.WithTimeout(ctx, 90*time.Second)
	defer cancel()

	now := time.Now()
	state := &JobState{
		PluginID: rec.ID,
		JobID:    job.ID,
		Name:     job.Name,
		Every:    job.Every,
		LastRun:  now.Format(time.RFC3339),
		NextRun:  now.Add(every).Format(time.RFC3339),
	}
	if job.Entity != nil {
		state.Entity = job.Entity.ID
	}

	res, err := r.exec.Run(jobCtx, rec.Manifest, env.Config, job.Action, job.Input, env.Services)
	if err != nil {
		state.LastError = err.Error()
	} else if job.Entity != nil {
		value := jobStateValue(job, res)
		if value == "" {
			state.LastError = "动作结果没有可用的 state（对象结果请配置 entity.valuePath）"
		} else if pubErr := publishJobResult(jobCtx, rec, job, env.Services.Publish, value); pubErr != nil {
			state.LastError = "发布传感器失败：" + pubErr.Error()
		} else {
			state.LastState = value
		}
	}

	r.mu.Lock()
	if old := r.states[key]; old != nil {
		state.Runs = old.Runs + 1
	} else {
		state.Runs = 1
	}
	r.states[key] = state
	r.mu.Unlock()
}

func publishJobResult(ctx context.Context, rec Record, job Job, pub SensorPublisher, value string) error {
	if pub == nil {
		return fmt.Errorf("服务端传感器发布能力不可用")
	}
	attrs := map[string]any{
		"friendly_name": job.Entity.Name,
		"plugin_id":     rec.ID,
		"plugin_job":    job.ID,
	}
	if job.Entity.Unit != "" {
		attrs["unit_of_measurement"] = job.Entity.Unit
	}
	if job.Entity.DeviceClass != "" {
		attrs["device_class"] = job.Entity.DeviceClass
	}
	if job.Entity.Icon != "" {
		attrs["icon"] = job.Entity.Icon
	}
	return pub.Publish(ctx, job.Entity.ID, value, attrs)
}

// jobStateValue 把动作结果转成传感器 state：
// 优先 entity.valuePath；其次结果对象的 state 字段；再其次纯文本 / 字符串原始结果。
// 对象或数组结果缺少 valuePath 时返回空串，避免把整段 JSON 当作 state 发布。
func jobStateValue(job Job, res *ActionResult) string {
	if res == nil {
		return ""
	}
	if job.Entity != nil && job.Entity.ValuePath != "" && res.JSON != nil {
		if v, ok := lookupPath(res.JSON, job.Entity.ValuePath); ok {
			return truncateState(stateString(v))
		}
	}
	switch v := res.JSON.(type) {
	case nil:
		return truncateState(strings.TrimSpace(res.Text))
	case map[string]any:
		if s, ok := v["state"]; ok {
			return truncateState(stateString(s))
		}
		return ""
	case []any:
		return ""
	default:
		return truncateState(stateString(v))
	}
}

func stateString(v any) string {
	switch t := v.(type) {
	case nil:
		return ""
	case string:
		return strings.TrimSpace(t)
	case float64:
		return strconv.FormatFloat(t, 'f', -1, 64)
	case bool:
		if t {
			return "true"
		}
		return "false"
	default:
		if b, err := json.Marshal(t); err == nil {
			return string(b)
		}
		return fmt.Sprint(t)
	}
}

// truncateState HA 的 state 上限为 255 字符。
func truncateState(s string) string {
	r := []rune(strings.TrimSpace(s))
	if len(r) > 255 {
		return string(r[:255])
	}
	return string(r)
}
