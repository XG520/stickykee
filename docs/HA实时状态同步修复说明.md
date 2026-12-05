# APK 端 HA 实体状态同步修复说明

> 修复版本：v1.6.27 之后（未变更版本号）
> 涉及端：Go 服务端 + Vue 前端（APK / Web 共用）
> 范围：Home Assistant 实体状态的实时同步链路

## 一、问题现象

APK 每次冷启动后，仪表盘/设备页/地图上的 HA 实体状态长期停留在**上一次运行的旧值**（即本地缓存快照），
只有当某个实体恰好发生 `state_changed` 时才零星刷新；杀掉进程重进问题依旧。
Web 端偶发，APK 端稳定复现。

## 二、链路现状（修复前）

```
HA ──WS(state_changed)──> Go 服务端 Realtime ──> StateStore(内存快照)
                                                     │
                                    Hub 广播增量(60ms 合并) │ 首帧全量快照
                                                     ▼
APK 原生 OkHttp WS ──evaluateJavascript──> window.__nativeWsFrame ──> 前端 store
                                                     ▲
                                          启动时 IndexedDB 本地缓存回填
```

设计本身是合理的（全量快照 + 增量 + 心跳 + 断线重连 + 回前台 REST 兜底），
但存在 **4 个真实缺陷**，其中第 1 个足以单独造成「启动后永远是旧状态」。

## 三、根因

### 根因 1（主因）：本地缓存回填与权威快照的竞态

启动时两条异步链路并行：

| 链路 | 动作 |
| --- | --- |
| A | `hydrateFromCache()` 读 IndexedDB 上次快照（冷启动可能 100~300ms） |
| B | `loadInstances()` → REST 实例列表 → 建 WS → 服务端立即下发权威全量快照（局域网可能 50~120ms） |

修复前 B 先到、A 后到时，A 用 `Object.assign` 把**旧值覆盖回新值**；
而服务端首帧全量只在建连时发一次，之后只有零星增量帧，
于是没有再次变化的实体就永久显示旧值——正是用户看到的现象。

更糟的是 `persistSoon()` 会把这份被覆盖的旧值再写回 IndexedDB，形成「越用越旧」的粘滞。

### 根因 2：后端→HA 链路假死时，旧快照仍被当作权威数据

`Realtime` 只有在读循环报错（读超时 90s / 写失败）时才重连；若 HA 侧认证失效、
代理半开等场景下重连持续失败，`StateStore` 会冻结在最后一次成功同步的数据上。
而 `/entities` 与 WS 首帧都**无条件**把这份快照当权威下发，客户端无法感知其已过时。

### 根因 3：实体删除/改名永远不会同步到客户端

`state_changed` 增量只表达「某实体变了」，不表达「某实体没了」。
`StateStore.Replace()` 虽会从服务端内存中删掉消失的实体，但只对**新增/变化**的实体触发推送，
客户端缓存里被删除的实体会永久残留（表现为状态过时、幽灵实体）。

### 根因 4：APK 原生 WS 静默失败时没有回退

`connectWS()` 在 APK 下直接 `native.startNativeWs(url)` 后 return。
若原生连接因证书/代理/权限问题一直连不上（或旧版 APK 桥异常），
JS 侧既不会建立自己的 WebSocket，也没有「超时未收到数据」的兜底，
界面就只剩本地缓存——且没有任何重试之外的补救。

## 四、修复内容

### 客户端 `app/src/store/index.js`

| 位置 | 改动 |
| --- | --- |
| L495 | 新增 `authoritativeApplied` 标记：写入过权威全量后，缓存回填直接放弃 |
| L521-L523 | `applyStates` 新增 `fillOnly` 选项（缓存回填专用：只补空缺，绝不覆盖已有实体） |
| L565-L575 | `applyChunk` 实现 `fillOnly`；`replace` 时置位 `authoritativeApplied` |
| L591 | 新增 `applyRemoved(ids)`：按服务端下发的删除列表摘除实体并刷新列表 |
| L614 | `hydrateFromCache`：权威快照已到则放弃缓存；否则以 `fillOnly` 写入 |
| L675-L695 | 新增 `armFirstDataGuard()` / `clearFirstDataGuard()`：连接后 10s 无 state 帧 → REST 权威兜底 |
| L738-L741 | 处理 `removed`（摘除实体）与 `stale`（快照可能过时 → 立即 REST 纠正） |
| L850-L897 | `connectWS`：每次连接重置 `snapSeen`（首帧按 replace 应用，可清理已删实体）；原生桥抛错立即回退 JS WS；原生 10s 未 open 自动回退 JS WS |
| L900 | 抽出 `startJsWebSocket()`，供浏览器与原生回退共用 |
| L962 | `visibilitychange`：原生通道激活时不再重复重建连接（OkHttp 自维护），只做 REST 权威刷新 |
| L1016 | `__nativeWsEvent('open')`：置 `nativeWsOpened`、清回退定时器、启动首帧兜底 |
| 退出登录 | 显式调用 `stopNativeWs()` 并复位 `nativeWsActive` / `nativeWsOpened` / `authoritativeApplied`：原生通道不经 `ws` 变量，不显式停止会以上一位用户身份继续收推送 |

### 服务端

| 文件 | 改动 |
| --- | --- |
| `server/internal/ha/live.go` | `Realtime` 新增 `lastMsgAt`（原子，任意入站消息刷新）；新增 `Healthy(within)` 判定链路健康 |
| `server/internal/ha/state_store.go` | 新增 `onRemove` 回调；`Replace()` 比对旧新快照，把「消失的实体 id」交给回调（不阻塞读循环） |
| `server/internal/ha/livebatch.go` | 合并器新增 `removed` 集合；`drain()` 同时返回待发与已删除；`run` 回调签名扩展 |
| `server/internal/ha/manager.go` | 注入 `SetOnRemove` → 合并器；`flushEntities` 载荷新增 `removed`；新增 `SnapshotInfo`（快照+健康）、`ReplaceSnapshot`（REST 自愈回灌）、`LiveHealthy` |
| `server/internal/api/handler/ws.go` | 首帧新增 `stale` 标记（链路不健康时 `true`）；`filterFinanceEntities` 保留 `stale`/`removed` 并过滤其中的记账实体 |
| `server/internal/api/handler/entities.go` | `snapshotStates`：快照非空**且**链路健康才用缓存；否则 REST 权威拉取并回灌缓存，REST 也失败才退回旧缓存 |

## 五、修复后的行为

1. **冷启动**：本地缓存只用于「填空」——任何已由权威快照写入的实体不会被旧缓存覆盖；
   权威快照到达即整批 replace，并清除已删除实体。
2. **实时链路异常**：服务端首帧带 `stale:true` → 客户端立刻 REST 全量纠正；
   `/entities` 请求在链路不健康时也会自动用 REST 权威数据回灌缓存（自愈）。
3. **删除/改名**：`get_states` 全量比对出的删除 id 会随增量帧下发，客户端摘除。
4. **原生通道失败**：10s 未 open 自动回退 JS WebSocket；10s 未收到任何 state 帧再补一次 REST 全量。
5. **回前台**：原生通道下只做一次 REST 权威刷新，不再重建连接（减少资源占用）。

## 六、资源占用控制

| 项 | 参数 | 说明 |
| --- | --- | --- |
| 增量合并窗口 | 60ms | 高频实体（功率/温度）合并为一条帧，同一实体只发最后值 |
| 服务端→HA 心跳 | 25s ping / 90s 读超时 | 不做高频轮询，无实时数据时零额外流量 |
| 客户端应用层心跳 | 25s ping / 40s 超时 | 仅 JS WebSocket 通道；原生通道用 OkHttp 内置 20s ping |
| 首帧兜底 REST | 每次连接最多 1 次（10s 未收到数据才触发） | 正常路径零额外请求 |
| 回前台 REST | 300ms 节流，每次最多 1 次 | 原生通道不再重建连接 |
| 快照落盘 | 最多 60s 一次（首帧强制 1 次） | IndexedDB 异步写，不阻塞主线程 |
| REST 自愈 | 仅在「快照为空」或「链路不健康」时触发 | 健康时完全走内存快照 |

## 七、兼容性

- Web 端行为不变：仍走 JS WebSocket，`stale` 字段仅在后端判定异常时出现。
- 旧版 APK 不受影响：新字段为向后兼容的附加字段，旧客户端忽略即可。
- 账户权限：`filterFinanceEntities` 对 `removed` 一并过滤，无记账权限用户不会通过删除列表推断记账实体存在。
