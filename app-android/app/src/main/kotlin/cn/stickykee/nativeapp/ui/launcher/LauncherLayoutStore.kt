package cn.stickykee.nativeapp.ui.launcher

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.stickykee.nativeapp.common.api.NoticeGate
import cn.stickykee.nativeapp.common.event.AppEvent
import cn.stickykee.nativeapp.common.event.EventBus
import cn.stickykee.nativeapp.common.event.LayoutSaved
import cn.stickykee.nativeapp.common.event.SyncDone
import cn.stickykee.nativeapp.common.event.SyncFailed
import cn.stickykee.nativeapp.common.event.SyncRequested
import cn.stickykee.nativeapp.common.event.SyncStatus
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.model.LauncherLayout
import cn.stickykee.nativeapp.common.model.LauncherPage
import cn.stickykee.nativeapp.common.model.RemoteKey
import cn.stickykee.nativeapp.common.model.ThemeConfig
import cn.stickykee.nativeapp.common.model.isFoldableItem
import cn.stickykee.nativeapp.common.model.itemKey
import cn.stickykee.nativeapp.common.model.normalizeLauncherItem
import cn.stickykee.nativeapp.common.model.stickyJson
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import cn.stickykee.nativeapp.ui.launcher.LauncherMetrics

/**
 * 桌面布局的单一数据源：本地存储为主、云端为辅助备份。
 *
 * 写入路径只有「内存 → 本地存储 → 事件总线」：本类不发起任何网络请求，
 * 所以拖拽/删除/排序的视觉反馈发生在点击帧内（乐观更新），网络往返由同步服务
 * 在独立线程完成，不占用渲染帧（§4、§5）。
 * 网络只在用户主动触发同步时发生（SyncRequested → SyncService），没有自动后台同步任务（§2）。
 *
 * 与同步模块的唯一联系是事件总线：这里只消费 [handle] 收到的事件，不引用同步服务的任何类型（§7）。
 */
class LauncherLayoutStore(
    private val kv: KeyValueStore,
    private val gate: NoticeGate,
    private val bus: EventBus,
) : NoticeGate {
    companion object {
        private const val CACHE_KEY = "launcher_apk_cache"
        /** 挂起状态落盘：冷启动后仍能看出哪些本地改动尚未同步 */
        private const val PENDING_KEY = "sync_pending_launcher"
        /** 解析失败 / 自动重排 / 云端覆盖前的原始布局，只保留最近一份用于人工恢复。 */
        private const val PARSE_BACKUP_KEY = "launcher_apk_parse_failed_raw"
        private const val NORMALIZE_BACKUP_KEY = "launcher_apk_pre_normalize_raw"
        private const val REMOTE_BACKUP_KEY = "launcher_apk_before_remote_raw"
        /** 事件总线的域标识（与同步服务约定一致） */
        const val SCOPE = "launcher"
    }

    var layout by mutableStateOf<LauncherLayout?>(null)
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    /** 上次同步异常（只报状态，本地内容不回滚） */
    var offline by mutableStateOf(false)
    /** 有本地改动尚未同步到云端 */
    var pendingSync by mutableStateOf(false)
    /** 原始技术错误（接口地址 / 超时阈值）：只写日志与调试字段，不显示给用户 */
    var rawError by mutableStateOf<String?>(null)
    /** 同步状态文案（事件总线回传，供设置页与提示展示） */
    var syncState by mutableStateOf("空闲")

    private var lastSelfSaveAt = 0L

    /** 冷启动：只读本地存储（无网络）。本地为空时给出空布局，写入仍能立即完成。 */
    suspend fun bootstrap() {
        loadFromCache()
        val l = layout ?: return
        pendingSync = runCatching { kv.getString(PENDING_KEY) == "1" }.getOrDefault(false)
        publish(l, pendingSync)
    }

    /** 提示去重（同一故障只提示一次） */
    override fun next(msg: String?): String? = gate.next(msg)
    override fun reset() = gate.reset()

    /** 网络恢复：只复位故障状态，不自动发请求（同步仍由用户触发） */
    fun markOnline() { offline = false }

    /** 用户主动触发同步：只投递事件，网络在同步服务的独立线程执行 */
    fun requestSync(direction: String = "auto") {
        reset()
        error = null
        rawError = null
        offline = false
        bus.publish(SyncRequested(SCOPE, direction))
    }

    /** 事件总线回传：更新状态 / 按策略应用云端内容；失败不回滚本地已完成的改动（§6） */
    suspend fun handle(e: AppEvent) {
        if (e.scope != SCOPE) return
        when (e) {
            is SyncDone -> when (e.direction) {
                "upload" -> {
                    pendingSync = false
                    persistPending(false)
                    error = null
                }
                "download" -> {
                    val json = e.json
                    if (json != null) applyRemote(json)
                }
            }
            is SyncFailed -> {
                error = e.error
                rawError = e.raw
                offline = e.offline
            }
            is SyncStatus -> {
                syncState = e.detail
                if (e.state != "error") {
                    error = null
                    rawError = null
                    offline = false
                }
            }
            else -> Unit
        }
    }

    /** 本端刚保存过（窗口内）：WS 广播回显时跳过热刷新，避免拖拽中被自触发事件打断。 */
    fun recentSelfSave(windowMs: Long = 3_000): Boolean =
        System.currentTimeMillis() - lastSelfSaveAt < windowMs

    /**
     * 从本地存储恢复布局（DataStore 读取，极快）——冷启动唯一数据来源。
     * 本地为空时给出空布局（写入仍可立即完成）；顺带清理历史重复图标，避免同一实体多次绘制。
     */
    suspend fun loadFromCache() {
        if (layout != null) return
        val rawResult = runCatching { kv.getString(CACHE_KEY) }
        if (rawResult.isFailure) {
            // DataStore 读取异常时不能按“空布局”处理，否则默认播种可能覆盖仍在磁盘上的真实布局。
            loading = false
            error = "本地桌面数据读取失败，未自动初始化或覆盖"
            rawError = rawResult.exceptionOrNull()?.message
            Log.w("LauncherLayout", "loadFromCache read failed", rawResult.exceptionOrNull())
            return
        }
        val raw = rawResult.getOrNull()
        if (!raw.isNullOrBlank()) {
            val parsed = runCatching {
                stickyJson.decodeFromString(LauncherLayout.serializer(), raw)
            }.getOrNull()
            if (parsed == null) {
                // 绝不能把解析失败当成“空桌面”：先保留原文并阻止自动播种，避免默认布局继续上传覆盖云端。
                runCatching { kv.putString(PARSE_BACKUP_KEY, raw) }
                layout = null
                loading = false
                error = "本地桌面数据解析失败，原布局已保留，未自动覆盖"
                Log.w("LauncherLayout", "loadFromCache parse failed; raw backed up to $PARSE_BACKUP_KEY")
                return
            }
            val (gCols, gRows) = gridCapacity()
            val base = parsed.copy(
                pages = repaginate(
                    parsed.pages.map { page ->
                        page.copy(items = settle(page.items, gCols, gRows))
                    },
                ),
            )
            layout = base
            loading = false
            // 布局在加载时会被夹回可见区 / 补上缺失槽位（历史脏数据、跨设备同步、网格预设变更）。
            // 结果稳定但和磁盘里的原文不一致时先留底再回写，避免分页算法变化后无法找回原顺序。
            if (jsonOf(base) != raw) {
                runCatching { kv.putString(NORMALIZE_BACKUP_KEY, raw) }
                saveToCache()
            }
            Log.d(
                "LauncherLayout",
                "loadFromCache ok: pages=${base.pages.size} items=${base.pages.sumOf { it.items.size }} dock=${base.dock.size}",
            )
        } else {
            layout = LauncherLayout()
            loading = false
            Log.d("LauncherLayout", "loadFromCache EMPTY（本地无数据）")
        }
    }

    /** 把当前 [layout] 写入本地存储（主存储，下次冷启动立即可用）。 */
    private suspend fun saveToCache() {
        val l = layout ?: return
        runCatching { kv.putString(CACHE_KEY, jsonOf(l)) }
            .onFailure { Log.w("LauncherLayout", "saveToCache failed: ${it.message}") }
    }

    private fun jsonOf(l: LauncherLayout): String =
        stickyJson.encodeToString(LauncherLayout.serializer(), l)

    private suspend fun persistPending(v: Boolean) {
        runCatching { kv.putString(PENDING_KEY, if (v) "1" else "0") }
    }

    /** 投递到事件总线：同步服务据此拿到待上传内容，本类不引用同步服务（§7） */
    private fun publish(l: LauncherLayout, pending: Boolean) {
        bus.publish(LayoutSaved(SCOPE, jsonOf(l), pending))
    }

    /** 本地为主：写入前只需确认有本地内容（本地存储就是权威来源） */
    private fun ensureLoaded(): Boolean = layout != null

    /** 本地优先提交：内存立即更新（乐观更新，点击帧内可见）→ 本地存储 → 事件总线。无网络、无回滚。 */
    private suspend fun commit(next: LauncherLayout): String? {
        layout = next
        pendingSync = true
        lastSelfSaveAt = System.currentTimeMillis()
        saveToCache()
        persistPending(true)
        publish(next, true)
        Log.d("LauncherLayout", "commit local pages=${next.pages.size} items=${next.pages.sumOf { it.items.size }} dock=${next.dock.size} pending=true")
        return null
    }

    /** 应用同步服务拉到的云端内容（冲突策略由同步服务判定，这里只落盘 + 写本地存储）。 */
    private suspend fun applyRemote(json: String) {
        val parsed = runCatching { stickyJson.decodeFromString(LauncherLayout.serializer(), json) }.getOrNull()
        if (parsed == null) {
            error = "云端备份解析失败"
            return
        }
        val (gCols, gRows) = gridCapacity()
        val base = parsed.copy(
            pages = repaginate(
                parsed.pages.map { page ->
                    page.copy(items = settle(page.items, gCols, gRows))
                },
            ),
        )
        // 手动下载 / 共享布局覆盖前留底本机当前缓存，避免云端异常版本直接覆盖后无法找回。
        val previousRaw = runCatching { kv.getString(CACHE_KEY) }.getOrNull()
        if (!previousRaw.isNullOrBlank() && previousRaw != json) {
            runCatching { kv.putString(REMOTE_BACKUP_KEY, previousRaw) }
        }
        layout = base
        loading = false
        error = null
        rawError = null
        pendingSync = false
        persistPending(false)
        saveToCache()
        syncState = "已应用云端备份"
        Log.d("LauncherLayout", "applyRemote ok: pages=${base.pages.size} items=${base.pages.sumOf { it.items.size }}")
    }

    /**
     * 应用联系人共享的原生桌面布局（服务端已按接收方实体权限过滤无权威绑定）。
     * 与云端备份不同：接受共享即明确覆盖本地并清除待同步标记，不受本地优先策略阻断。
     */
    suspend fun applyShared(json: String): Boolean {
        applyRemote(json)
        if (error != null) return false
        syncState = "已应用共享布局"
        return true
    }

    /** dock 槽位数上限（固定 5 个）。 */
    val dockSize: Int get() = 5

    /** 当前 dock 里非空元素（紧凑列表，数量 ≤ 5）。 */
    val dockItems: List<LauncherItem> get() =
        (layout?.dock ?: emptyList()).filter {
            it.kind == "folder" || it.entityId.isNotBlank() || it.appId.isNotBlank() || it.cardId.isNotBlank() || it.presetId.isNotBlank()
        }

    /**
     * preset 项跟随注册表最新占格尺寸：历史布局里缓存的旧 w/h 不再生效，
     * 避免卡片内容（标题/数值/名称多行）被旧的矮格高裁切。
     */
    private fun refitItem(item: LauncherItem): LauncherItem {
        if (item.kind != "preset") return item
        val entry = presetEntry(item.presetId) ?: return item
        // 只有占格尺寸真的变了，旧落点槽位才可能与新尺寸冲突，这时清掉让网格重新自动落位；
        // 尺寸未变时保留用户已摆的槽位，避免每次冷启动 / 同步都把 preset 冲回首格。
        val sizeChanged = entry.w != item.w || entry.h != item.h
        return if (sizeChanged) {
            item.copy(w = entry.w, h = entry.h, slot = -1)
        } else {
            item.copy(w = entry.w, h = entry.h)
        }
    }

    /**
 * 载入时就地整理：去重、按预设修尺寸，再把历史遗留的「同格重叠」就近拆开。
 * 必须先拆重叠再交给 packPage —— 带着重叠进入打包会让整页按行优先重排，
 * 用户看到的就是「一启动桌面全乱了、卡片自己换位置」。
 */
private fun settle(items: List<LauncherItem>, columns: Int, rows: Int = LauncherMetrics.ROWS_PER_PAGE): List<LauncherItem> =
    resolveOverlaps(
        stampPresetUids(items).distinctBy(::itemKey).map(::refitItem),
        emptySet(),
        columns,
        rows,
    )

/**
 * 历史脏数据 / 跨设备同步进来的预设卡可能没有实例 uid，同类型副本的 itemKey 完全相同，
 * 导致两张卡撞键、保存按键绑定时写不到当前卡片。这里为缺 uid 的预设卡补一个基于
 * （类型 + 实体 + 同类型序号）的稳定短 uid：同一位置重启后不变，不同副本也不撞键。
 */
private fun stampPresetUids(items: List<LauncherItem>): List<LauncherItem> {
    val seen = mutableMapOf<String, Int>()
    return items.map { item ->
        if (item.kind != "preset" || item.uid.isNotBlank()) return@map item
        val base = "${item.presetId}|${item.entityId}"
        val n = seen.getOrDefault(base, 0)
        seen[base] = n + 1
        val stable = "u" + base.hashCode().toString(36) + n
        item.copy(uid = stable)
    }
}

    /** 读取持久化的网格预设（冷启动时 LauncherMetrics 可能还没应用主题，不能直接用它的行列数）。 */
    private suspend fun gridCapacity(): Pair<Int, Int> {
        val raw = runCatching { kv.getString("theme") }.getOrNull()
        val presetKey = runCatching {
            raw?.let { stickyJson.decodeFromString(ThemeConfig.serializer(), it).gridPreset }
        }.getOrNull()
        val preset = if (presetKey != null) GridPreset.fromKey(presetKey) else LauncherMetrics.preset
        return preset.columns to preset.rows
    }

    /**
     * 加载 / 同步回来后按当前网格容量重排：单页装不下的条目整体拆到后续新页，
     * 卡片保持原始 w/h，不在本页压缩堆叠（小米桌面满页自动翻页口径）。
     */
    private suspend fun repaginate(pages: List<LauncherPage>): List<LauncherPage> {
        val (columns, rows) = gridCapacity()
        val out = mutableListOf<LauncherPage>()
        pages.forEach { page ->
            if (page.items.isEmpty()) {
                out += page
                return@forEach
            }
            var remaining = page.items
            var idx = 0
            while (remaining.isNotEmpty()) {
                val (cells, overflow) = packPage(remaining, columns, rows)
                val placed = cells.map { it.item.copy(slot = it.row * 64 + it.col) }
                // 页 id 必须全局唯一：同一个 id 出现两次时 mutate() 会把两张页一起改，
                // 表现为「拖一张卡，另一页也变了」「删不掉 / 内容被覆盖」。历史脏数据重复时同样就地改名。
                var id = if (idx == 0) page.id else "${page.id}_x$idx"
                var dup = 2
                while (out.any { it.id == id }) {
                    id = "${page.id}_${idx}_$dup"
                    dup += 1
                }
                val name = if (idx == 0) page.name else "${page.name}·${idx + 1}"
                out += LauncherPage(id = id, name = name, items = placed)
                remaining = overflow
                idx += 1
            }
        }
        // 内容完全相同的重复页自愈：历史上同 id 的两页会被 mutate() 一起改写，
        // 结果就是「多出一个和前一页一模一样的页」，删哪一张都两边一起变。这里合并掉。
        val seenSig = mutableSetOf<String>()
        return out.filter { page ->
            if (page.items.isEmpty()) true else seenSig.add(pageSignature(page))
        }
    }

    private fun pageSignature(page: LauncherPage): String =
        page.items.map { "${itemKey(it)}@${it.slot}:${it.w}x${it.h}" }.sorted().joinToString("|")

    /**
     * 添加元素到指定页（不存在则建首页）。[index] 为 -1 时追加到队尾，
     * 否则插到该位置（对应长按的空白格）。返回错误信息，null 表示成功。
     */
    suspend fun addItem(pageId: String, item: LauncherItem, index: Int = -1): String? {
        // 预设卡片允许同页放多个副本：补实例 uid 让各副本按键可区分；
        // 实体图标 / 应用 / 旧 widget 仍按原键去重，不允许重复落盘。
        val stamped = if (item.kind == "preset" && item.uid.isBlank()) {
            item.copy(uid = "u" + System.currentTimeMillis().toString(36) +
                java.util.Random().nextInt(1_000_000).toString(36))
        } else item
        val normalized = normalizeLauncherItem(stamped, LauncherMetrics.columns)
        val targetId = pageId.ifBlank { layout?.pages?.firstOrNull()?.id.orEmpty() }
        if (item.kind != "preset" &&
            layout?.pages?.firstOrNull { it.id == targetId }
                ?.items?.any { itemKey(it) == itemKey(normalized) } == true
        ) return null
        return mutate(pageId) { page ->
            val at = index.coerceIn(0, page.items.size)
            val list = if (at == page.items.size) page.items + normalized
            else page.items.subList(0, at) + normalized + page.items.subList(at, page.items.size)
            // 没带合法槽位（例如从历史数据 / 外部同步进来）：就地为它找一个空位。
            // 留着 slot=-1 会让它叠在 (0,0) 上或整张看不见。
            page.copy(
                items = if (normalized.slot < 0) {
                    resolveOverlaps(list, emptySet(), LauncherMetrics.columns, LauncherMetrics.ROWS_PER_PAGE)
                } else list,
            )
        }
    }

    /**
     * 仅在本地布局为空时一次性播种桌面默认入口，不覆盖已有用户排布。
     *
     * 播种内容只落本机缓存且不标记 pending：新装 / 数据读取竞态产生的默认图标不能自动上传，
     * 否则可能在云端下载前把账号里的真实布局覆盖成默认页。用户后续主动编辑时才进入正常上传链路。
     */
    suspend fun seedEmptyPage(items: List<LauncherItem>): String? {
        if (error != null) return error
        val base = layout ?: return "本地布局尚未读取"
        if (base.pages.any { it.items.isNotEmpty() }) return null
        val page = base.pages.firstOrNull() ?: LauncherPage("p1", "仪表盘", emptyList())
        val currentPage = base.pages.firstOrNull { it.id == page.id }
        if (currentPage != null && currentPage.items.isNotEmpty()) return null
        val nextPages = if (currentPage == null) {
            listOf(page.copy(items = items)) + base.pages
        } else {
            base.pages.map { if (it.id == page.id) it.copy(items = items) else it }
        }
        layout = base.copy(pages = nextPages)
        saveToCache()
        return null
    }

    /** 删除元素。返回错误信息，null 表示成功。删除后若该页空了且还有其他页，自动删掉空页。 */
    suspend fun removeItem(pageId: String, key: String): String? {
        val err = mutate(pageId) { page ->
            page.copy(items = page.items.filter { itemKey(it) != key })
        }
        if (err == null) {
            val remaining = layout?.pages?.firstOrNull { it.id == pageId }
            val total = layout?.pages?.size ?: 0
            if (remaining != null && remaining.items.isEmpty() && total > 1) {
                removePage(pageId)
            }
        }
        return err
    }

    /**
     * 把 [fromKey] 移动到 [toKey] 所在位置（拖拽重排）：两者格子互换，其余元素保持当前排布。
     * 目标不存在时视为追加到队尾。
     */
    suspend fun moveItem(
        pageId: String,
        fromKey: String,
        toKey: String,
        widgetSizes: Map<String, Pair<Int, Int>> = emptyMap(),
    ): String? =
        mutate(pageId) { page ->
            val sizedItems = page.items.map { item ->
                val size = if (item.kind == "widget") widgetSizes[item.cardId] else null
                if (size == null) item else item.copy(w = size.first, h = size.second)
            }
            val cells = placeCells(sizedItems, LauncherMetrics.columns)
            val from = cells.firstOrNull { itemKey(it.item) == fromKey } ?: return@mutate page
            val target = cells.firstOrNull { itemKey(it.item) == toKey } ?: return@mutate page
            val next = sizedItems.map { item ->
                val key = itemKey(item)
                val slot = when (key) {
                    fromKey -> target.row * 64 + target.col
                    toKey -> from.row * 64 + from.col
                    else -> {
                        val cell = cells.firstOrNull { itemKey(it.item) == key }
                        if (cell != null) cell.row * 64 + cell.col else item.slot
                    }
                }
                item.copy(slot = slot)
            }
            page.copy(items = next)
        }

    /** 新建一个空页（图标/小组件自动分页用）。返回新页 id。 */
    suspend fun addPage(name: String = ""): String? {
        if (!ensureLoaded()) return error ?: "本地没有布局数据，已阻止写入"
        val base = layout ?: LauncherLayout()
        val newId = "p" + System.currentTimeMillis().toString(36)
        val newPage = LauncherPage(id = newId, name = name.ifBlank { "第${base.pages.size + 1}页" }, items = emptyList())
        Log.d("LauncherLayout", "addPage ${newPage.id} -> ${base.pages.size + 1} pages")
        return if (commit(base.copy(pages = base.pages + newPage)) == null) newId else null
    }

    /** 删除指定页（自动分页的空页清理用）。保留至少一页。 */
    private suspend fun removePage(pageId: String) {
        val base = layout ?: return
        if (base.pages.size <= 1) return // 最后一页不删
        val next = base.copy(pages = base.pages.filter { it.id != pageId })
        Log.d("LauncherLayout", "removePage $pageId -> ${next.pages.size} pages")
        commit(next)
    }

    /**
     * 手动删除指定页（编辑态页预览条 × 入口）。
     * 保留至少一页；非空页拒绝删除（需先移走图标/卡片）。返回错误信息，null 表示成功。
     */
    suspend fun deletePage(pageId: String): String? {
        if (!ensureLoaded()) return error ?: "本地没有布局数据，已阻止写入"
        val base = layout ?: return "布局未加载"
        if (base.pages.size <= 1) return "最后一页不能删除"
        val page = base.pages.firstOrNull { it.id == pageId } ?: return "页面不存在"
        if (page.items.isNotEmpty()) return "请先移走本页的图标和卡片"
        val next = base.copy(pages = base.pages.filter { it.id != pageId })
        Log.d("LauncherLayout", "deletePage $pageId -> ${next.pages.size} pages")
        return commit(next)
    }

    /**
     * 把某页的元素拖进 dock：元素从该页移除，按 [index] 插入 dock 列表（-1 或越界时追加末尾）。
     * dock 已满 5 个时拒绝接收（元素保持原位）。返回错误信息，null 表示成功。
     */
    suspend fun moveItemToDock(pageId: String, key: String, index: Int = -1): String? {
        if (!ensureLoaded()) return error ?: "本地没有布局数据，已阻止写入"
        val base = layout ?: return null
        val srcPage = base.pages.firstOrNull { it.id == pageId } ?: return null
        val item = srcPage.items.firstOrNull { itemKey(it) == key } ?: return null
        if (item.kind == "folder") return "图标组不能放入底部栏"
        val dock = dockItems.toMutableList()
        dock.removeAll { itemKey(it) == key }
        if (dock.size >= dockSize) return null // 满 5 个：不收，图标留在原位
        val at = if (index < 0) dock.size else index.coerceIn(0, dock.size)
        dock.add(at, item.copy(slot = -1))
        val newPages = base.pages.map { page ->
            if (page.id != pageId) page else page.copy(items = page.items.filter { itemKey(it) != key })
        }
        Log.d("LauncherLayout", "moveItemToDock $key -> dock[$at](size=${dock.size})")
        return commit(base.copy(pages = newPages, dock = dock))
    }

    /** 把 dock 第 [index] 个元素拖回某页（拖拽出 dock）。越界无操作。 */
    suspend fun moveItemFromDock(pageId: String, index: Int): String? {
        if (!ensureLoaded()) return error ?: "本地没有布局数据，已阻止写入"
        val base = layout ?: return null
        val filled = dockItems
        if (index !in 0 until filled.size) return null
        val target = index.coerceIn(0, filled.size - 1)
        val item = filled[target]
        val dock = filled.toMutableList()
        dock.removeAt(target)
        val targetPage = base.pages.firstOrNull { it.id == pageId } ?: base.pages.firstOrNull() ?: return null
        val newPages = base.pages.map { page ->
            if (page.id != targetPage.id) page else page.copy(items = page.items + item.copy(slot = -1))
        }
        Log.d("LauncherLayout", "moveItemFromDock dock[$target] -> $pageId")
        return commit(base.copy(pages = newPages, dock = dock))
    }

    /** dock 内整体顺序提交（编辑态实时换位后松手一次性写入）。 */
    suspend fun setDockOrder(items: List<LauncherItem>): String? {
        if (!ensureLoaded()) return error ?: "本地没有布局数据，已阻止写入"
        val base = layout ?: return null
        val dock = items.take(dockSize).map { it.copy(slot = -1) }
        Log.d("LauncherLayout", "setDockOrder size=${dock.size}")
        return commit(base.copy(dock = dock))
    }

    /** 删除 dock 第 [index] 个元素（编辑态点 × 删除）。越界无操作。 */
    suspend fun removeFromDock(index: Int): String? {
        if (!ensureLoaded()) return error ?: "本地没有布局数据，已阻止写入"
        val base = layout ?: return null
        val filled = dockItems
        if (index !in 0 until filled.size) return null
        val dock = filled.toMutableList()
        dock.removeAt(index)
        Log.d("LauncherLayout", "removeFromDock dock[$index]")
        return commit(base.copy(dock = dock))
    }

    /** dock 内两个位置换位（编辑态长按拖动 dock 元素自由换位）。 */
    suspend fun swapDockItems(a: Int, b: Int) {
        if (a == b) return
        val base = layout ?: return
        val filled = dockItems.toMutableList()
        if (a !in 0 until filled.size || b !in 0 until filled.size) return
        val tmp = filled[a]
        filled[a] = filled[b]
        filled[b] = tmp
        Log.d("LauncherLayout", "swapDockItems $a <-> $b")
        commit(base.copy(dock = filled))
    }

    /**
     * 提交网格拖拽结果：[slots] 为 UI 预览序（key → row * 64 + col），与屏幕上看到的让位完全一致。
     * [fromDock] 时元素先离开 dock 再进网格。返回错误信息，null 表示成功。
     */
    suspend fun dropToGrid(
        pageId: String,
        key: String,
        slots: Map<String, Int>,
        fromDock: Boolean,
        columns: Int = LauncherMetrics.columns,
        rows: Int = LauncherMetrics.ROWS_PER_PAGE,
    ): String? {
        if (!ensureLoaded()) return error ?: "本地没有布局数据，已阻止写入"
        val base = layout ?: return null
        val page = base.pages.firstOrNull { it.id == pageId } ?: return null
        val filled = dockItems
        val items = page.items.toMutableList()
        if (fromDock) {
            val dockItem = filled.firstOrNull { itemKey(it) == key } ?: return null
            items += dockItem
        } else if (!items.any { itemKey(it) == key }) {
            // 跨页搬移：元素在别的页（边缘翻页后松手就落到新页）。
            // 这里把它取过来参与排布，提交时再从源页去掉，避免两页各存一份。
            val fromOther = base.pages.firstNotNullOfOrNull { p ->
                p.items.firstOrNull { itemKey(it) == key }
            } ?: return null
            items += fromOther
        }
        // 兜底：本次涉及的条目优先占位，其余元素只在真的撞格时就近挪开 ——
        // 不整页重打包，因此不会出现「拖一个，一串无关卡片跟着动」。
        val placed = resolveOverlaps(
            items.map { it.copy(slot = slots[itemKey(it)] ?: it.slot) },
            slots.keys,
            columns,
            rows,
        )
        val next = base.copy(
            pages = base.pages.map { p ->
                when {
                    p.id == pageId -> p.copy(items = placed)
                    // 跨页搬移后源页不再保留这张（同页拖拽时别的页本来就没有它，等价空操作）
                    else -> p.copy(items = p.items.filterNot { itemKey(it) == key })
                }
            },
            dock = if (fromDock) filled.filterNot { itemKey(it) == key } else base.dock,
        )
        Log.d("LauncherLayout", "dropToGrid $key slot=${slots[key]} fromDock=$fromDock")
        return commit(next)
    }

    /**
     * 提交 dock 拖拽结果：[order] 为 UI 预览序（顺序即显示顺序）。
     * [fromDock] 为 dock 内部换位；否则元素从网格移入 dock（满 5 个时静默拒绝 ——
     * 满员的落点在 UI 层已被拦截，这里只是兜底，不再弹提示）。
     */
    suspend fun dropToDock(pageId: String, key: String, order: List<LauncherItem>, fromDock: Boolean): String? {
        if (!ensureLoaded()) return error ?: "本地没有布局数据，已阻止写入"
        val base = layout ?: return null
        val filled = dockItems
        val fromPage = base.pages.firstOrNull { it.id == pageId }
        if (!fromDock && fromPage?.items?.none { itemKey(it) == key } == true) return null
        if (!fromDock && fromPage?.items?.any { itemKey(it) == key && it.kind == "folder" } == true) {
            return "图标组不能放入底部栏"
        }
        if (!fromDock && order.size > dockSize) return null
        val dock = order.take(dockSize).map { it.copy(slot = -1) }
        val newPages = if (fromDock || fromPage == null) base.pages
        else base.pages.map { p -> if (p.id != pageId) p else p.copy(items = p.items.filterNot { itemKey(it) == key }) }
        val next = base.copy(pages = newPages, dock = dock)
        Log.d("LauncherLayout", "dropToDock reorder size=${next.dock.size}")
        return commit(next)
    }

    /**
     * 内存优先写入：先更新内存（桌面立即可见），再写本地存储并经事件总线投递。
     * [transform] 只处理指定页；页不存在时建一个默认页。
     */
    private suspend fun mutate(
        pageId: String,
        transform: (LauncherPage) -> LauncherPage,
    ): String? {
        if (!ensureLoaded()) return error ?: "本地没有布局数据，已阻止写入"
        val base = layout ?: LauncherLayout()
        val pages = base.pages.ifEmpty { listOf(LauncherPage(id = "p1", name = "仪表盘", items = emptyList())) }
        val targetId = pageId.ifBlank { pages.first().id }
        // 只改第一处匹配：历史数据里若残留同 id 的两张页，map{} 会把两张一起改（另一页内容被覆盖）。
        val hit = pages.indexOfFirst { it.id == targetId }
        val updated = if (hit < 0) pages else pages.toMutableList().also { it[hit] = transform(it[hit]) }
        return commit(base.copy(pages = updated))
    }

    // ---------------------------------------------------------------------
    // 图标组（小米桌面式文件夹）
    // ---------------------------------------------------------------------

    private fun folderPageIndex(base: LauncherLayout, folderKey: String): Int =
        base.pages.indexOfFirst { p ->
            p.items.any { itemKey(it) == folderKey && it.kind == "folder" }
        }

    /** 将 [rawItems] 按容量打包进 [pages] 的 [index] 页；放不下的自动追加续页，不挤动已有槽位。 */
    private fun packIntoExistingPage(
        pages: MutableList<LauncherPage>,
        index: Int,
        rawItems: List<LauncherItem>,
        cols: Int,
        rows: Int,
    ) {
        val basePage = pages[index]
        val (cells, overflow) = packPage(rawItems, cols, rows)
        pages[index] = basePage.copy(items = cells.map { it.item.copy(slot = it.row * 64 + it.col) })
        appendOverflowPages(pages, basePage.id, overflow, cols, rows)
    }

    private fun appendOverflowPages(
        pages: MutableList<LauncherPage>,
        baseId: String,
        overflow: List<LauncherItem>,
        cols: Int,
        rows: Int,
    ) {
        var rest = overflow
        var n = 1
        while (rest.isNotEmpty()) {
            val (cells, next) = packPage(rest.map { it.copy(slot = -1) }, cols, rows)
            var id = "${baseId}_g$n"
            while (pages.any { it.id == id }) {
                n += 1
                id = "${baseId}_g$n"
            }
            pages += LauncherPage(
                id = id,
                name = "第${pages.size + 1}页",
                items = cells.map { it.item.copy(slot = it.row * 64 + it.col) },
            )
            if (next.size >= rest.size) break
            rest = next
            n += 1
        }
    }

    /**
     * 长按图标 →「移入图标组」→ 新建：以该图标为第一个成员，在它原来的格位创建 1×1 图标组。
     * 来源在 dock 时，新组落到 [pageId] 当前页的空位（满页时自动续页）。
     */
    suspend fun createFolderFromItem(
        pageId: String,
        key: String,
        folderUid: String,
        name: String = "图标组",
    ): String? {
        if (!ensureLoaded()) return error ?: "本地没有布局数据，已阻止写入"
        if (folderUid.isBlank()) return "图标组创建失败"
        val base = layout ?: return "布局未加载"
        val srcPageIdx = base.pages.indexOfFirst { p -> p.items.any { itemKey(it) == key } }
        val srcItem = if (srcPageIdx >= 0) {
            base.pages[srcPageIdx].items.firstOrNull { itemKey(it) == key }
        } else {
            base.dock.firstOrNull { itemKey(it) == key }
        } ?: return "未找到图标"
        if (!isFoldableItem(srcItem)) return "只有图标和应用可以放入图标组"
        val folder = LauncherItem(
            kind = "folder",
            uid = folderUid,
            name = name.trim().ifBlank { "图标组" },
            w = 1,
            h = 1,
            slot = if (srcPageIdx >= 0) srcItem.slot else -1,
            children = listOf(srcItem.copy(w = 1, h = 1, slot = -1)),
        )
        val pages = base.pages.toMutableList().ifEmpty {
            mutableListOf(LauncherPage(id = "p1", name = "仪表盘", items = emptyList()))
        }
        val fromDock = srcPageIdx < 0
        if (!fromDock) {
            val page = pages[srcPageIdx]
            pages[srcPageIdx] = page.copy(
                items = page.items.map { if (itemKey(it) == key) folder else it },
            )
        } else {
            val (cols, rows) = gridCapacity()
            val targetIdx = pages.indexOfFirst { it.id == pageId }.takeIf { it >= 0 } ?: 0
            packIntoExistingPage(pages, targetIdx, pages[targetIdx].items + folder, cols, rows)
        }
        val next = base.copy(
            pages = pages,
            dock = if (fromDock) base.dock.filterNot { itemKey(it) == key } else base.dock,
        )
        Log.d("LauncherLayout", "createFolderFromItem $key -> folder:${folder.uid} fromDock=$fromDock")
        return commit(next)
    }

    /**
     * 把一个或多个桌面/dock 顶层图标原子移入已有图标组：
     * 源位置全部移除、组内按原顺序追加，并跨页去重，避免同一图标在桌面与组内各留一份。
     */
    suspend fun moveItemsToFolder(folderKey: String, sourceKeys: List<String>): String? {
        if (!ensureLoaded()) return error ?: "本地没有布局数据，已阻止写入"
        if (sourceKeys.isEmpty()) return null
        val base = layout ?: return null
        val fi = folderPageIndex(base, folderKey)
        if (fi < 0) return "未找到图标组"
        val folder = base.pages[fi].items.firstOrNull { itemKey(it) == folderKey && it.kind == "folder" }
            ?: return "未找到图标组"
        val wanted = sourceKeys.toSet() - folderKey
        val collected = mutableListOf<LauncherItem>()
        base.pages.forEach { page ->
            page.items.forEach { item ->
                if (itemKey(item) in wanted && isFoldableItem(item)) collected += item
            }
        }
        base.dock.forEach { item ->
            if (itemKey(item) in wanted && isFoldableItem(item)) collected += item
        }
        val unique = collected.distinctBy(::itemKey)
        if (unique.isEmpty()) return "没有可移入的图标"
        val existing = folder.children.map(::itemKey).toSet()
        val toAdd = unique.filterNot { itemKey(it) in existing }
            .map { it.copy(w = 1, h = 1, slot = -1) }
        if (folder.children.size + toAdd.size > 30) return "图标组最多放置 30 个图标"
        val mergedChildren = (folder.children + toAdd).distinctBy(::itemKey)
        val movedKeys = unique.map(::itemKey).toSet()
        val pages = base.pages.mapIndexed { idx, page ->
            val kept = page.items.filterNot { itemKey(it) in movedKeys }
            if (idx == fi) {
                page.copy(items = kept.map { if (itemKey(it) == folderKey) it.copy(children = mergedChildren) else it })
            } else {
                page.copy(items = kept)
            }
        }
        val dock = base.dock.filterNot { itemKey(it) in movedKeys }
        Log.d("LauncherLayout", "moveItemsToFolder $folderKey <- $movedKeys")
        return commit(base.copy(pages = pages, dock = dock))
    }

    /** 文件夹面板「＋」添加设备/应用：允许直接选择 HA 实体，若已在桌面则自动从原位置移入，保证键唯一。 */
    suspend fun addItemsToFolder(folderKey: String, items: List<LauncherItem>): String? {
        if (!ensureLoaded()) return error ?: "本地没有布局数据，已阻止写入"
        val incoming = items.filter(::isFoldableItem)
            .distinctBy(::itemKey)
            .map { it.copy(w = 1, h = 1, slot = -1) }
        if (incoming.isEmpty()) return "图标组只支持添加设备图标和应用"
        val base = layout ?: return null
        val fi = folderPageIndex(base, folderKey)
        if (fi < 0) return "未找到图标组"
        val folder = base.pages[fi].items.firstOrNull { itemKey(it) == folderKey && it.kind == "folder" }
            ?: return "未找到图标组"
        val existing = folder.children.map(::itemKey).toSet()
        val toAdd = incoming.filterNot { itemKey(it) in existing }
        if (folder.children.size + toAdd.size > 30) return "图标组最多放置 30 个图标"
        val mergedChildren = (folder.children + toAdd).distinctBy(::itemKey)
        val incomingKeys = incoming.map(::itemKey).toSet()
        val pages = base.pages.mapIndexed { idx, page ->
            val kept = page.items.filterNot { itemKey(it) in incomingKeys && itemKey(it) != folderKey }
            if (idx == fi) {
                page.copy(items = kept.map { if (itemKey(it) == folderKey) it.copy(children = mergedChildren) else it })
            } else {
                page.copy(items = kept)
            }
        }
        val dock = base.dock.filterNot { itemKey(it) in incomingKeys }
        return commit(base.copy(pages = pages, dock = dock))
    }

    /** 从组内移出单个图标：回到图标组所在页的空位；放不下时自动续页。最后一个成员移出后空组自动消失。 */
    suspend fun removeFolderChild(folderKey: String, childKey: String): String? {
        if (!ensureLoaded()) return error ?: "本地没有布局数据，已阻止写入"
        val base = layout ?: return null
        val fi = folderPageIndex(base, folderKey)
        if (fi < 0) return "未找到图标组"
        val page = base.pages[fi]
        val folder = page.items.firstOrNull { itemKey(it) == folderKey && it.kind == "folder" }
            ?: return "未找到图标组"
        val child = folder.children.firstOrNull { itemKey(it) == childKey } ?: return null
        val remaining = folder.children.filterNot { itemKey(it) == childKey }
        val restored = child.copy(slot = -1, w = 1, h = 1)
        val raw = if (remaining.isEmpty()) {
            page.items.filterNot { itemKey(it) == folderKey } + restored
        } else {
            page.items.map {
                if (itemKey(it) == folderKey) it.copy(children = remaining) else it
            } + restored
        }
        val (cols, rows) = gridCapacity()
        val pages = base.pages.toMutableList()
        packIntoExistingPage(pages, fi, raw, cols, rows)
        if (pages[fi].items.isEmpty() && pages.size > 1) pages.removeAt(fi)
        Log.d("LauncherLayout", "removeFolderChild $folderKey <- $childKey")
        return commit(base.copy(pages = pages))
    }

    /** 解散图标组：删除组壳，组内图标按原页空位归还（放不下的自动续页），不丢任何图标。 */
    suspend fun dissolveFolder(folderKey: String): String? {
        if (!ensureLoaded()) return error ?: "本地没有布局数据，已阻止写入"
        val base = layout ?: return "布局未加载"
        val fi = folderPageIndex(base, folderKey)
        if (fi < 0) return "未找到图标组"
        val page = base.pages[fi]
        val folder = page.items.firstOrNull { itemKey(it) == folderKey && it.kind == "folder" }
            ?: return "未找到图标组"
        val children = folder.children.map { it.copy(slot = -1, w = 1, h = 1) }
        val raw = page.items.filterNot { itemKey(it) == folderKey } + children
        val (cols, rows) = gridCapacity()
        val pages = base.pages.toMutableList()
        packIntoExistingPage(pages, fi, raw, cols, rows)
        if (pages[fi].items.isEmpty() && pages.size > 1) pages.removeAt(fi)
        Log.d("LauncherLayout", "dissolveFolder $folderKey children=${children.size}")
        return commit(base.copy(pages = pages))
    }

    /** 重命名图标组（名称随布局同步；空串回退默认「图标组」）。 */
    suspend fun renameFolder(folderKey: String, name: String): String? {
        if (!ensureLoaded()) return error ?: "本地没有布局数据，已阻止写入"
        val base = layout ?: return null
        val fi = folderPageIndex(base, folderKey)
        if (fi < 0) return "未找到图标组"
        val clean = name.trim().take(24)
        val page = base.pages[fi]
        val pages = base.pages.toMutableList().also {
            it[fi] = page.copy(
                items = page.items.map { item ->
                    if (itemKey(item) == folderKey) item.copy(name = clean) else item
                },
            )
        }
        return commit(base.copy(pages = pages))
    }

    /**
     * 更换预设卡绑定的实体：[key] 定位条目，改为 [entityId]（保持 presetId、格位与尺寸）。
     * 键会随实体变化（preset:xxx:entity），因此按旧键匹配后整体替换。
     */
    suspend fun rebindItem(pageId: String, key: String, entityId: String): String? =
        mutate(pageId) { page ->
            page.copy(items = page.items.map { item ->
                if (itemKey(item) == key) item.copy(entityId = entityId) else item
            })
        }

    /** 更新遥控器卡的逐键绑定；按旧键定位后整体替换，保持 presetId / 格位 / 尺寸。 */
    suspend fun setRemoteKeys(pageId: String, key: String, keys: List<RemoteKey>): String? {
        if (!ensureLoaded()) return error ?: "本地没有布局数据，已阻止写入"
        val base = layout ?: return "本地没有布局数据"
        val pages = base.pages.ifEmpty { listOf(LauncherPage(id = "p1", name = "仪表盘", items = emptyList())) }
        val targetId = pageId.ifBlank { pages.first().id }
        val hit = pages.indexOfFirst { it.id == targetId }
        if (hit < 0) return "未找到当前页面"
        val page = pages[hit]
        // 精确键定位优先；旧副本 uid 为空导致键撞车时，兜底到本页第一张遥控 / 浴霸卡，
        // 避免静默写不进去（点了保存却没生效）。
        val exact = page.items.indexOfFirst { itemKey(it) == key }
        val target = if (exact >= 0) exact else page.items.indexOfFirst {
            it.kind == "preset" && it.presetId in setOf("ent_remote", "ent_heater")
        }
        if (target < 0) return "未找到遥控卡片"
        val newItems = page.items.mapIndexed { i, item ->
            if (i == target) item.copy(remoteKeys = keys) else item
        }
        val updated = pages.toMutableList().also { it[hit] = page.copy(items = newItems) }
        return commit(base.copy(pages = updated))
    }

    /** 更新遥控器卡的在线状态传感器（留空 = 自动识别）。 */
    suspend fun setOnlineSensor(pageId: String, key: String, sensorId: String): String? {
        if (!ensureLoaded()) return error ?: "本地没有布局数据，已阻止写入"
        val base = layout ?: return "本地没有布局数据"
        val pages = base.pages.ifEmpty { listOf(LauncherPage(id = "p1", name = "仪表盘", items = emptyList())) }
        val targetId = pageId.ifBlank { pages.first().id }
        val hit = pages.indexOfFirst { it.id == targetId }
        if (hit < 0) return "未找到当前页面"
        val page = pages[hit]
        val exact = page.items.indexOfFirst { itemKey(it) == key }
        val target = if (exact >= 0) exact else page.items.indexOfFirst {
            it.kind == "preset" && it.presetId == "ent_remote"
        }
        if (target < 0) return "未找到遥控卡片"
        val newItems = page.items.mapIndexed { i, item ->
            if (i == target) item.copy(onlineSensor = sensorId) else item
        }
        val updated = pages.toMutableList().also { it[hit] = page.copy(items = newItems) }
        return commit(base.copy(pages = updated))
    }

    /** 更新条目尺寸（1×1 / 1×2 紧凑形态）。 */
    suspend fun resizeItem(pageId: String, key: String, w: Int, h: Int): String? =
        mutate(pageId) { page ->
            page.copy(items = page.items.map { item ->
                if (itemKey(item) == key) item.copy(w = w, h = h) else item
            })
        }

    /**
     * 批量删除（胶囊的删除按钮）：一次 commit 完成，被删元素可能来自网格或 dock。
     * 删完若某页空了且还有其他页，自动删掉空页（与单删同一规则）。
     */
    suspend fun removeItems(keys: List<String>): String? {
        if (!ensureLoaded() || keys.isEmpty()) return null
        val base = layout ?: return null
        val sel = keys.toSet()
        val hasSelectedFolder = base.pages.any { p ->
            p.items.any { it.kind == "folder" && itemKey(it) in sel }
        }
        val out = mutableListOf<LauncherPage>()
        if (!hasSelectedFolder) {
            base.pages.forEach { page ->
                out += page.copy(items = page.items.filterNot { itemKey(it) in sel })
            }
        } else {
            val (cols, rows) = gridCapacity()
            base.pages.forEach { page ->
                val folders = page.items.filter { it.kind == "folder" && itemKey(it) in sel }
                val kept = page.items.filterNot { itemKey(it) in sel }
                if (folders.isEmpty()) {
                    out += page.copy(items = kept)
                } else {
                    // 删除图标组时组内图标回到桌面，不能连带丢图标
                    val restored = folders.flatMap { f -> f.children.map { it.copy(slot = -1, w = 1, h = 1) } }
                    val (cells, overflow) = packPage(kept + restored, cols, rows)
                    out += page.copy(items = cells.map { it.item.copy(slot = it.row * 64 + it.col) })
                    appendOverflowPages(out, page.id, overflow, cols, rows)
                }
            }
        }
        val pages = out
            .filterNot { it.items.isEmpty() && out.size > 1 }
            .ifEmpty { listOf(LauncherPage(id = "p1", name = "仪表盘", items = emptyList())) }
        val dock = base.dock.filterNot { itemKey(it) in sel }
        Log.d("LauncherLayout", "removeItems size=${sel.size} pages=${pages.size} dock=${dock.size}")
        return commit(base.copy(pages = pages, dock = dock))
    }

    /**
     * 整组批量放置：把 [moved]（已按实际尺寸算过 w/h）按 [slots] 落到目标页。
     * slots 为 -1 的元素保留原 slot；目标页不存在时按当前页名追加一个新页。
     */
    suspend fun placeGroupOnPage(moved: List<LauncherItem>, targetPageId: String, slots: Map<String, Int>): String? {
        if (!ensureLoaded() || moved.isEmpty()) return null
        val base = layout ?: return null
        val sel = moved.map(::itemKey).toSet()
        val target = base.pages.firstOrNull { it.id == targetPageId } ?: base.pages.firstOrNull()
        if (target == null) return null
        val placed = moved.map { item -> item.copy(slot = slots[itemKey(item)] ?: item.slot) }
        val pages = base.pages.map { page ->
            val kept = page.items.filterNot { itemKey(it) in sel }
            if (page.id == target.id) page.copy(items = kept + placed) else page.copy(items = kept)
        }.ifEmpty { listOf(LauncherPage(id = "p1", name = "仪表盘", items = placed)) }
        val dock = base.dock.filterNot { itemKey(it) in sel }
        Log.d("LauncherLayout", "placeGroupOnPage page=${target.id} size=${moved.size}")
        return commit(base.copy(pages = pages, dock = dock))
    }
}
