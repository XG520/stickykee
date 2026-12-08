package cn.stickykee.nativeapp.common.realtime

import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.DomainOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.TimeSource

/**
 * HA 实体状态同步状态机——移植自 Web 端 app/src/store/index.js 经多轮修复验证的机制。
 *
 * 这是纯 Kotlin、平台无关、可单测的状态机。不持有 WS 连接也不持有 REST 客户端；
 * 外部（WsClient / REST 兜底）把帧喂进来，本类负责写缓存、seq 去重、removed/stale 处理，
 * 并经 [states] 以 StateFlow 形式把最新实体表推给 UI。
 *
 * 核心机制（务必等价于 Web 端）：
 *  - [applyReplace]    权威全量（WS 首帧快照）：未出现的实体视为已删除，一并清掉；置 [authoritativeApplied]。
 *  - [applyFillOnly]   本地缓存回填：只补空缺，已存在的实体不覆盖（防止旧缓存盖回新权威值）。
 *  - [applyIncrement]  增量更新：就地更新已有实体的字段（增量帧缺字段不被抹掉）。
 *  - [applyRemoved]    删除服务端明确告知已不存在的实体（HA 侧删除/改名）。
 *  - [acceptSeq]      增量流水位去重：跳号说明中间丢帧，调用方据此回退一次 REST 全量。
 *  - [stale]          服务端标记快照可能过时（后端到 HA 链路异常）：调用方据此触发 REST 权威纠正。
 */
class EntityStateStore {

    /** 当前全部实体（entityId → DisplayEntity）。UI 直接观察此 Flow。 */
    private val _states = MutableStateFlow<Map<String, DisplayEntity>>(emptyMap())
    val states: StateFlow<Map<String, DisplayEntity>> = _states.asStateFlow()

    /** 是否已写入过权威全量（WS 首帧 / REST 全量）。用于杜绝「缓存回填覆盖权威值」的竞态。 */
    var authoritativeApplied: Boolean = false
        private set

    /** 增量流序号水位：后端按窗口合并推送并自增 seq，跳号即说明中间丢了帧。 */
    private var lastSeq: Long = 0L

    /** 服务端标记快照可能过时（后端到 HA 实时链路异常）。 */
    var stale: Boolean = false
        private set

    /** 连接后是否已收到首帧权威快照。每次连接重置（新连接会带新 seq 水位）。 */
    private var snapSeen: Boolean = false

    // ---------- 写路径 ----------

    /**
     * 权威全量替换（WS 首帧快照）。未出现在 [list] 里的已有实体视为已删除，一并清掉。
     * 幂等：重复调用同一快照不会触发无谓的订阅通知。
     */
    fun applyReplace(list: List<DisplayEntity>) {
        authoritativeApplied = true
        snapSeen = true
        val keep = HashSet<String>(list.size)
        val next = HashMap<String, DisplayEntity>(list.size)
        for (e in list) {
            val normalized = normalize(e)
            next[normalized.entityId] = normalized
            keep += normalized.entityId
        }
        // 清掉全量快照中未出现的实体（HA 侧已删除/改名）。
        val current = _states.value
        val removed = current.keys - keep
        val merged = if (removed.isEmpty()) next else current.filterKeys { it in keep } + next
        _states.value = merged
    }

    /**
     * 本地缓存回填。只补空缺——已存在的实体（可能来自更新的权威快照）绝不被旧缓存覆盖。
     * 若权威快照已到达（[authoritativeApplied] = true），直接放弃回填，返回 false。
     */
    fun applyFillOnly(list: List<DisplayEntity>): Boolean {
        if (authoritativeApplied) return false
        val current = _states.value.toMutableMap()
        var changed = false
        for (e in list) {
            val normalized = normalize(e)
            if (current.containsKey(normalized.entityId)) continue
            current[normalized.entityId] = normalized
            changed = true
        }
        if (changed) _states.value = current
        return changed
    }

    /**
     * 增量更新：已有实体的字段就地更新（增量帧缺字段不被抹掉），新实体插入。
     * 不触发全量清删——增量帧天然不携带删除信息（删除走 [applyRemoved]）。
     */
    fun applyIncrement(list: List<DisplayEntity>) {
        if (list.isEmpty()) return
        val current = _states.value.toMutableMap()
        var changed = false
        for (e in list) {
            val normalized = normalize(e)
            val prev = current[normalized.entityId]
            if (prev != null) {
                // 合并：增量帧有值的字段覆盖，缺字段保留原字段（与 Web 端 Object.assign 语义一致）。
                current[normalized.entityId] = mergeEntity(prev, normalized)
            } else {
                current[normalized.entityId] = normalized
            }
            changed = true
        }
        if (changed) _states.value = current
    }

    /** 删除服务端明确告知已不存在的实体（HA 侧删除/改名）。只靠增量帧无法感知删除。 */
    fun applyRemoved(ids: List<String>) {
        if (ids.isEmpty()) return
        val current = _states.value
        if (ids.none { it in current.keys }) return
        _states.value = current.filterKeys { it !in ids.toSet() }
    }

    // ---------- 乐观预写（点击即反馈，不等网络往返） ----------

    private data class Expected(val state: String, val mark: TimeSource.Monotonic.ValueTimeMark)

    private val optimistic = HashMap<String, Expected>()
    private val optimisticTtlMs = 5_000L

    /**
     * 乐观预写：实体已在缓存时把 state 就地改成期望值，UI 在点击帧内立即反映。
     * 实体不在缓存时返回 false（无从预写，只能等权威帧）。
     */
    fun applyOptimistic(entityId: String, expected: String): Boolean {
        val current = _states.value
        val prev = current[entityId] ?: return false
        optimistic[entityId] = Expected(expected, TimeSource.Monotonic.markNow())
        _states.value = current + (entityId to prev.copy(state = expected))
        return true
    }

    /** 当前期望值（未过期），UI 可据此显示「执行中」。过期后自动解除。 */
    fun optimisticFor(entityId: String): String? {
        val exp = optimistic[entityId] ?: return null
        if (exp.mark.elapsedNow().inWholeMilliseconds > optimisticTtlMs) {
            optimistic.remove(entityId)
            return null
        }
        return exp.state
    }

    /** 执行失败：立即解除期望值，UI 回落到权威状态。 */
    fun dropOptimistic(entityId: String) {
        optimistic.remove(entityId)
    }

    /**
     * 权威帧状态的取舍：
     *  - 与期望一致 → 解除期望，正常收敛；
     *  - TTL 内不一致 → 保留期望值。HA 的命令回显常常先推一次旧状态，直接采纳会把
     *    已经变亮的灯打回灭；超时后由后续权威帧纠正；
     *  - TTL 外 → 采纳权威值。
     */
    private fun resolveState(entityId: String, incoming: String): String {
        val exp = optimistic[entityId] ?: return incoming
        if (incoming == exp.state) {
            optimistic.remove(entityId)
            return incoming
        }
        if (exp.mark.elapsedNow().inWholeMilliseconds > optimisticTtlMs) {
            optimistic.remove(entityId)
            return incoming
        }
        return exp.state
    }

    // ---------- seq / stale / 生命周期 ----------

    /**
     * 接收一帧 state 的 seq。返回 true 表示检测到丢帧（seq > lastSeq + 1），
     * 调用方应据此回退一次 REST 权威全量纠正。
     */
    fun acceptSeq(seq: Long): Boolean {
        val gap = lastSeq > 0 && seq > lastSeq + 1
        lastSeq = seq
        return gap
    }

    /** 设置 stale 标志（服务端标记快照可能过时）。返回 true 表示从 false 变 true（需触发 REST 纠正）。 */
    fun markStale(stale: Boolean): Boolean {
        val was = this.stale
        this.stale = stale
        return stale && !was
    }

    /** 是否已收到首帧权威快照（连接后用，判断 REST 兜底定时器是否该触发）。 */
    fun hasSnapshot(): Boolean = snapSeen

    /**
     * 开始一次新的 WS 连接：重置「已见首帧」与 seq 水位，但保留实体缓存。
     * 重连后服务端仍会先推全量快照，必须按 replace 处理，否则会被误当增量合并且
     * 旧 seq 水位会让首帧被判成「跳号」，造成反复 REST 纠偏。
     */
    fun beginConnection() {
        snapSeen = false
        lastSeq = 0L
    }

    /** 丢弃全部实体缓存（实例切换 / 退出登录）。重置所有状态机水位。 */
    fun clear() {
        _states.value = emptyMap()
        optimistic.clear()
        authoritativeApplied = false
        lastSeq = 0L
        stale = false
        snapSeen = false
    }

    // ---------- 内部工具 ----------

    /** 防御性归一化：补齐 domain（与 Web 端 split('.')[0] 对齐）。 */
    private fun normalize(e: DisplayEntity): DisplayEntity {
        val domain = e.domain.ifBlank { DomainOf(e.entityId) }
        val state = resolveState(e.entityId, e.state)
        if (domain == e.domain && state == e.state) return e
        return e.copy(domain = domain, state = state)
    }

    /** 增量合并：增量帧非空字段覆盖 prev，空字段保留 prev。 */
    private fun mergeEntity(prev: DisplayEntity, inc: DisplayEntity): DisplayEntity {
        return prev.copy(
            state = inc.state.ifBlank { prev.state },
            friendlyName = inc.friendlyName.ifBlank { prev.friendlyName },
            icon = inc.icon?.takeIf { it.isNotBlank() } ?: prev.icon,
            deviceClass = inc.deviceClass?.takeIf { it.isNotBlank() } ?: prev.deviceClass,
            unit = inc.unit?.takeIf { it.isNotBlank() } ?: prev.unit,
            attributes = inc.attributes ?: prev.attributes,
            lastUpdated = inc.lastUpdated.ifBlank { prev.lastUpdated },
        )
    }
}
