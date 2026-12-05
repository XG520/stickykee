# APK 端 HA 实体状态同步测试报告

> 对应修复：`docs/HA实时状态同步修复说明.md`
> 构建版本：v1.6.27（未变更版本号）

## 一、自动化验证（已执行，全部通过）

### 1. 前端构建

```
cd app
npx vite build
→ ✓ built in 1m 23s（260 modules transformed，无报错）
```

### 2. 前端单元测试

```
cd app
npm test
→ tests 37 / pass 37 / fail 0
```

### 3. 服务端编译与静态检查

```
cd server
go build ./...
→ 退出码 0
go vet ./...
→ 无告警
go test ./internal/ha/... ./internal/api/...
→ ok stickykee/server/internal/ha       0.583s
→ ok stickykee/server/internal/api/handler  1.658s
```

### 4. 代码级回归检查

| 检查项 | 方法 | 结果 |
| --- | --- | --- |
| 增量帧新增 `removed` 字段不影响旧客户端 | 客户端仍按 `data` 处理，`removed` 为附加可选字段 | 通过（代码审阅） |
| `stale` 字段在记账实体过滤后保留 | `filterFinanceEntities` 显式透传 `stale` / `removed` | 通过（代码审阅） |
| `Replace` 删除回调不阻塞 HA 读循环 | 回调只写 batcher 的 map（O(1) 加锁） | 通过（代码审阅） |
| `fillOnly` 不影响常规增量写入 | 仅 `hydrateFromCache` 传该参数 | 通过（代码审阅） |
| 原生通道失败回退路径 | `startNativeWs` 抛错 → `startJsWebSocket()`；10s 未 open → 同样回退 | 通过（代码审阅） |

> 说明：本次修复涉及 WebSocket 时序与 HA 连接健康，**真机运行态验证无法在开发环境完成**，
> 以下场景清单为发布前验收标准，需在 APK 真机上按步骤执行并记录。

## 二、真机场景验收清单

前置条件：

- 服务端已部署本次修复版本；APK 连接同一服务端。
- 准备一个"证据实体"：如 `sensor.xxx_power`（每秒都在变）或可手动触发的 `light.xxx`。
- 打开服务端日志（关键行：`ha ws connected` / `ha ws disconnected` / `frontend ws connected`）。

| # | 场景 | 操作步骤 | 期望结果 | 判定方式 |
| --- | --- | --- | --- | --- |
| 1 | 冷启动 | 杀进程 → 冷启动 App | 首屏先显示缓存（可接受）→ 1s 内全部实体切为最新值；手动在 HA 改一个设备状态，App 立即变化 | 对比 HA 与 App 显示；观察 `boot:firstSnapshot` 耗时 |
| 2 | 冷启动竞态专项 | 网络良好（局域网）下连续冷启动 5 次 | 5 次均显示最新值，无一次停在旧值（修复前此场景高概率复现） | 每次改一个 HA 实体值后重启 App 核对 |
| 3 | 后台切换回前台 | App 切后台 > 2min → 回前台 | 无需重启即恢复最新状态；无重复连接导致的重复推送 | 服务端日志无连续多条 `frontend ws connected` |
| 4 | 网络切换 | Wi-Fi ↔ 移动数据切换 | 5~20s 内自动恢复，实体随后保持实时；期间不出现长期旧值 | 切换后改动 HA 实体值验证 |
| 5 | 实体高频变动 | 选高频功率传感器 | 数值持续滚动，无卡死；不出现 CPU/流量异常升高 | 观察 App 流畅度与服务端 `ws:entities` 计数 |
| 6 | 实体删除/改名 | 在 HA 重命名或删除一个实体 | App 中该实体在下次全量同步后消失，不留旧值 | 重启 App 或触发重连后核对 |
| 7 | HA 服务重启 | 重启 Home Assistant | 服务端自动重连；App 在重连后恢复最新状态 | 服务端日志出现重连记录；App 状态更新 |
| 8 | 个人 HA token 失效 | 在 HA 中撤销该用户 token | 首帧 `stale:true` → App 触发 REST 纠正失败但不崩溃；续期 token 后自动恢复 | 与服务端日志 `ha auth failed` 对照 |
| 9 | 长稳运行 | 前台挂机 ≥ 2h | 内存无持续增长，无状态漂移 | Android Studio Profiler + 抽查实体 |

## 三、建议的观测点（便于定位）

1. **服务端日志**
   - `ha ws connected` / `ha ws disconnected`：HA 实时链路状态。
   - `frontend ws connected`：客户端连接次数是否异常（回前台不应频繁新建）。
2. **前端性能打点**（`utils/perf.js`，启动自动上报）
   - `boot:cacheApplied`：缓存回填完成时刻。
   - `boot:firstSnapshot`：权威首帧到达耗时。
   - `ws:gaps`：增量是否跳号（>0 会自动 REST 纠偏）。
3. **设置页诊断上报**（`utils/diagnostics.js`）：含 WebSocket open/close 记录。

## 四、结论

- 静态验证（构建 / 单测 / go vet / go test）全部通过。
- 修复覆盖了 4 个根因，其中「缓存回填覆盖权威快照」是与用户现象完全吻合的主因。
- 真机 9 项场景需按上表验收；若第 2 项仍复现，请附带服务端日志与前端 `boot:firstSnapshot` 打点数据，可据此进一步定位。
