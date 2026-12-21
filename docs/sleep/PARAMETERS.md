# 睡眠质量评估算法参数配置说明

算法核心位于 `app-android/common/src/commonMain/kotlin/cn/stickykee/nativeapp/common/health/SleepQuality.kt`，是纯 Kotlin 公共模块代码，可直接被 Android 原生端与云侧 JVM 复用。算法版本为 `sleep-quality-1.0.0`。

## 1. 输入与输出

### 1.1 输入

```kotlin
SleepRawSample(
    timestampSec = 1_700_000_010L, // Unix 秒，必须 > 0
    stage = SleepStageId.DEEP,      // WAKE / LIGHT / DEEP / REM
    durationSec = 300,              // 可选；为空时按时间线到下一条样本推断
    heartRate = null,               // 预留扩展字段
    spo2 = null,
    movement = null,
)
```

- 标准 epoch 为 30 秒，阶段编码采用 AASM 四分类：`WAKE`、`LIGHT`（合并 N1+N2）、`DEEP`、`REM`。
- 兼容两种调用方式：
  - `SleepQualityAnalyzer.analyze(samples, config)`：带时间戳的原始阶段样本（手环优先走此路径）。
  - `SleepQualityAnalyzer.analyzeMinutes(total, deep, light, rem, awake, config)`：仅有分钟汇总时的兜底路径，置信度上限 60。
- 空列表/全部无效时间戳返回 `null`；全清醒输入返回 0 分报告而不崩溃。

### 1.2 输出

`SleepQualityReport` 包含：

- `score`：0–100 分，保留 1 位小数；`grade`：`EXCELLENT / GOOD / FAIR / POOR / VERY_POOR`（≥90 / ≥80 / ≥70 / ≥60 / 其余）。
- `totalSleepMinutes`、`timeInBedMinutes`、`sleepOnsetLatencyMinutes`、`sleepEfficiencyPercent`。
- `awakenings`、`wakeAfterSleepOnsetMinutes`、`deep/light/remMinutes` 与占比。
- `componentScores`：时长、效率、连续性、睡眠结构、入睡潜伏期五维子分。
- `confidence`：数据置信度 20–100；`dataQuality`：输入样本数、使用 epoch、补全/丢弃/修复数量与告警。
- `segments`：压缩后的阶段时间线（`SleepSegment`）；`advice`：规则化改善建议；`algorithmVersion`。

## 2. 处理流水线

1. 清洗：过滤非正/超范围时间戳、非正时长样本，记录 `droppedSamples`。
2. 去重：同时间戳保留最后一条，避免手环分片重复导致重复计权。
3. 时长推断：优先使用样本显式 `durationSec`；为空时用下一时间戳差值；最后一段用床尾时间或默认 30 秒。
4. 会话拆分：间隔超过 `maxGapFillMinutes`（默认 120 分钟）拆分为不同会话，选有效睡眠时长最大的会话。
5. 网格化：对齐 30 秒 epoch；缺失 epoch 先沿用前一个有效阶段（开头沿用后一个），记入 `imputedEpochs`。
6. 降噪：
   - 孤立跳变修复（左右邻居一致且当前不同则替换）。
   - 小于 `minStageRunMinutes`（默认 3 分钟）的 DEEP/REM 片段并入相邻主导阶段。
   - 睡眠中短于 `awakeningMinMinutes`（默认 2 分钟）的清醒并入相邻睡眠阶段。
7. 统计：剔除末尾清醒后计算 TST、TIB、入睡潜伏期、效率、觉醒次数、WASO 与阶段占比；压缩阶段片段。
8. 评分：五维权重加权后输出；置信度低于 60 时向 50 分收缩，防止极端数据导致虚假高分/低分。

## 3. `SleepScoreConfig` 参数表

| 参数 | 默认值 | 含义 |
| --- | ---: | --- |
| `epochSec` | 30 | 分期 epoch 长度（秒），内部会限制到 10–120 |
| `minSessionMinutes` | 45 | 报告提示用最低睡眠时长阈值（分钟） |
| `maxSessionMinutes` | 960 | 单次评估最大会话时长（分钟），超出截断 |
| `maxGapFillMinutes` | 120 | 会话内部允许补全的最大空档（分钟），超过则拆分会话 |
| `minStageRunMinutes` | 3 | DEEP/REM 连续片段低于该分钟数视为噪声合并 |
| `awakeningMinMinutes` | 2 | 入睡后连续清醒达到该分钟数才计为一次觉醒 |
| `durationOptimalMin` | 420.0 | NSF 成人睡眠时长下限（7 小时，分钟） |
| `durationOptimalMax` | 540.0 | NSF 成人睡眠时长上限（9 小时，分钟） |
| `durationPenaltyPerShortHour` | 18.0 | 每偏短 1 小时扣分 |
| `durationPenaltyPerLongHour` | 15.0 | 每偏长 1 小时扣分 |
| `efficiencyOptimalPct` | 85.0 | 睡眠效率达标线（%），达到即满分 |
| `efficiencyPenaltyPerPct` | 3.0 | 睡眠效率每低于达标线 1 个百分点扣分 |
| `awakeningPenalty` | 1.0 | 从第 2 次觉醒起，每次扣 `awakeningPenalty × 10` 分（默认 10 分） |
| `wasoFreeMinutes` | 20.0 | WASO 免扣分额度（分钟） |
| `wasoPenaltyPerMinute` | 1.2 | WASO 超出免扣额度后每分钟扣分 |
| `deepMinPct` / `deepMaxPct` | 13.0 / 23.0 | 深睡占比合理区间（%） |
| `remMinPct` / `remMaxPct` | 20.0 / 25.0 | REM 占比合理区间（%） |
| `lightMinPct` / `lightMaxPct` | 50.0 / 65.0 | 浅睡占比合理区间（%） |
| `architecturePenaltyPerPct` | 5.0 | 深睡/REM 每偏离合理区间 1 个百分点扣分；浅睡固定按 2.0 扣分 |
| `latencyOptimalMin` / `latencyOptimalMax` | 10.0 / 20.0 | 理想入睡潜伏期区间（分钟） |
| `weightDuration` | 0.30 | 睡眠时长维度权重 |
| `weightEfficiency` | 0.25 | 睡眠效率维度权重 |
| `weightContinuity` | 0.20 | 睡眠连续性（觉醒+WASO）维度权重 |
| `weightArchitecture` | 0.15 | 睡眠结构（深/浅/REM）维度权重 |
| `weightLatency` | 0.10 | 入睡潜伏期维度权重 |

权重之和会在算法内归一化，不需要严格等于 1.0。结构维度内部按深睡 0.4、REM 0.4、浅睡 0.2 加权。

### 3.1 潜伏期子分规则

- 0–理想下限：85 → 100 线性；
- 理想区间（10–20 分钟）：100；
- 20–30 分钟：100 → 80；
- 30–60 分钟：80 → 40；
- 超过 60 分钟：按每分钟再扣 0.5，下限 20。

## 4. 置信度规则

基础置信度 100（仅汇总分钟数的兜底入口为 60），依次扣减：

- 缺失补全占比 × 45；
- 噪声修复占比 × 20；
- 丢弃样本数 × 0.5（最多扣 10）；
- 有效睡眠 < 240 分钟扣 15；
- 输入样本 1–9 条扣 10。

结果限制在 20–100。置信度 < 60 时，总分按 `50 + (rawScore - 50) × ((confidence - 20) / 40)` 向 50 分收缩。

## 5. 修改配置示例

```kotlin
val config = SleepScoreConfig(
    durationOptimalMin = 390.0,
    durationOptimalMax = 510.0,
    weightDuration = 0.35,
    weightEfficiency = 0.20,
)
val report = SleepQualityAnalyzer.analyze(samples, config)
```

## 6. 手环端接入说明

- 协议解析层：`BandSleepSummary` 新增 `stages`、`wakeCount`、`rawQuality` 字段；`SleepStagesParsed.toBand` 与 `SleepDetailsParsed.toBand` 会保留原始阶段时间线。
- 运行时：`MiBandRuntime.applyActivityData` 将手环阶段时间线转换为 `SleepRawSample`，调用 `SleepQualityAnalyzer.analyze`；缺失时间线时回退到 `analyzeMinutes`。结果序列化为 JSON 缓存到 `MiBandStore` 的 `sleep_score` 与 `sleep_report_json`（已加入 `CACHE_KEYS`，切换/删除手环时同步清理）。
- UI：`MiBandManageScreen.SleepCard` 读取真实评估报告，展示评分/等级、效率、入睡潜伏期、觉醒次数、置信度、阶段占比与首条建议，移除原先硬编码的“82 分”。
- Home Assistant：`SensorCollector` 的 `band_sleep` 传感器在原有分钟数属性基础上增加 `score`、`grade`、`sleep_efficiency_percent`、`sleep_onset_latency_minutes`、`awakenings`、`waso_minutes`、`deep_percent`、`rem_percent`、`confidence`、`algorithm_version`。

## 7. 科学依据与边界

- 分期口径：AASM 30 秒 epoch 四阶段（轻睡合并 N1/N2）。
- 时长区间：NSF 成人建议 7–9 小时。
- 其他指标：临床常用睡眠效率（TIB 口径）、入睡潜伏期、WASO、夜间觉醒与睡眠结构占比。
- 小米运动健康官方评分公式未公开，因此本算法**不宣称与小米健康评分逐分一致**；若未来获得官方口径或经用户授权的配对样本，可通过替换 `SleepScoreConfig` 与五维权重做进一步校准。
- 评估效果数据见 [VALIDATION.md](VALIDATION.md)。