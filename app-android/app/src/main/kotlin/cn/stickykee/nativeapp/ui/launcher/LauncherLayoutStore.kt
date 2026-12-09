package cn.stickykee.nativeapp.ui.launcher

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.stickykee.nativeapp.common.api.LauncherApi
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.model.LauncherLayout
import cn.stickykee.nativeapp.common.model.LauncherPage
import cn.stickykee.nativeapp.common.model.itemKey
import cn.stickykee.nativeapp.common.model.normalizeLauncherItem
import cn.stickykee.nativeapp.common.model.stickyJson
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import cn.stickykee.nativeapp.ui.launcher.LauncherMetrics

/**
 * 桌面布局的单一数据源（与 CardLayoutStore 同构）。
 * 改动先落内存（图标立刻重排、无等待），再写服务端 + 本地缓存；服务端失败只回报错误、不回滚内存。
 * 这样拖拽重排的视觉反馈发生在点击帧内，不受网络往返影响。
 *
 * 本地缓存（[loadFromCache] / [saveToCache]）：
 *  - 冷启动先读 DataStore 缓存，立刻渲染，避免「仪表盘是空的」闪现
 *  - 服务端变更经 WS prefs 广播热刷新（ShellScreen 观察 prefsKeys 触发 reload）
 *  - 每次保存后同步写缓存，下次冷启动立即可用
 */
class LauncherLayoutStore(
    private val launcherApi: LauncherApi,
    private val kv: KeyValueStore,
) {
    companion object {
        private const val CACHE_KEY = "launcher_apk_cache"
    }

    var layout by mutableStateOf<LauncherLayout?>(null)
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)

    private var lastSelfSaveAt = 0L
    private var loadOk = false

    /** 本端刚保存过（窗口内）：WS 广播回显时跳过热重载，避免拖拽中被自触发请求打断。 */
    fun recentSelfSave(windowMs: Long = 3_000): Boolean =
        System.currentTimeMillis() - lastSelfSaveAt < windowMs

    /**
     * 从本地缓存恢复布局（DataStore 读取，极快）。
     * 冷启动时在 [reload] 之前调用；命中时 [layout] 立刻可用，无需等待网络。
     */
    suspend fun loadFromCache() {
        if (layout != null) return  // 已有数据（来自缓存或服务端），不覆盖
        val raw = runCatching { kv.getString(CACHE_KEY) }.getOrNull() ?: return
        runCatching {
            val parsed = stickyJson.decodeFromString(LauncherLayout.serializer(), raw)
            if (parsed.pages.any { it.items.isNotEmpty() } || parsed.dock.any { it.entityId.isNotBlank() || it.appId.isNotBlank() || it.cardId.isNotBlank() || it.presetId.isNotBlank() }) {
                layout = parsed
                loading = false
                Log.d("LauncherLayout", "loadFromCache ok: pages=${parsed.pages.size} items=${parsed.pages.sumOf { it.items.size }} dock=${parsed.dock.size}")
            }
        }.onFailure { Log.w("LauncherLayout", "loadFromCache parse failed: ${it.message}") }
    }

    /** 把当前 [layout] 写入本地缓存（下次冷启动立即可用）。 */
    private suspend fun saveToCache() {
        val l = layout ?: return
        runCatching {
            kv.putString(CACHE_KEY, stickyJson.encodeToString(LauncherLayout.serializer(), l))
        }.onFailure { Log.w("LauncherLayout", "saveToCache failed: ${it.message}") }
    }

    /**
     * 写入前确认后端布局已读到：上次加载失败时先重试一次。
     * 失败时绝不能用内存里的空布局写回，那会把后端的真实布局覆盖掉。
     */
    private suspend fun ensureLoaded(): Boolean {
        if (loadOk) return true
        reload()
        return loadOk
    }

    /**
     * 服务端同步：从服务端拉取最新布局；成功时同步写入本地缓存。
     * 失败时不覆盖本地缓存（保留离线数据）。
     * 已有缓存数据时不重新显示 loading spinner（避免后台同步造成 UI 闪烁）。
     */
    suspend fun reload() {
        if (layout == null) loading = true
        runCatching { launcherApi.loadLayout() }
            .onSuccess { loaded ->
                val cleaned = loaded.copy(
                    pages = loaded.pages.map { page ->
                        page.copy(items = page.items.distinctBy(::itemKey))
                    },
                )
                layout = cleaned
                error = null
                loadOk = true
                val itemCount = cleaned.pages.sumOf { it.items.size }
                Log.d("LauncherLayout", "reload ok: pages=${cleaned.pages.size} items=$itemCount key=${launcherApi.layoutKey}")
                if (itemCount == 0) {
                    Log.w("LauncherLayout", "reload EMPTY：服务端 ${launcherApi.layoutKey} 无数据")
                }
                // 清理历史重复图标，避免同一实体在桌面多次绘制并共用拖拽锚点。
                if (cleaned != loaded) {
                    runCatching { launcherApi.saveLayout(cleaned) }
                        .onSuccess { lastSelfSaveAt = System.currentTimeMillis() }
                        .onFailure { Log.w("LauncherLayout", "dedupe saveLayout failed: ${it.message}") }
                }
                saveToCache()
            }
            .onFailure { e ->
                Log.w("LauncherLayout", "reload FAILED: ${e.message ?: e}")
                loadOk = false
                error = e.message ?: "加载失败"
            }
        loading = false
    }

    /**
     * 添加元素到指定页（不存在则建首页）。[index] 为 -1 时追加到队尾，
     * 否则插到该位置（对应长按的空白格）。返回错误信息，null 表示成功。
     */
    suspend fun addItem(pageId: String, item: LauncherItem, index: Int = -1): String? {
        val normalized = normalizeLauncherItem(item, LauncherMetrics.columns)
        val targetId = pageId.ifBlank { layout?.pages?.firstOrNull()?.id.orEmpty() }
        if (layout?.pages?.firstOrNull { it.id == targetId }
                ?.items?.any { itemKey(it) == itemKey(normalized) } == true
        ) return null
        return mutate(pageId) { page ->
            val at = index.coerceIn(0, page.items.size)
            if (at == page.items.size) page.copy(items = page.items + normalized)
            else page.copy(items = page.items.subList(0, at) + normalized + page.items.subList(at, page.items.size))
        }
    }

    /** 仅在账号布局为空时一次性播种桌面默认入口，不覆盖已有用户排布。 */
    suspend fun seedEmptyPage(items: List<LauncherItem>): String? {
        val base = layout ?: return "桌面布局尚未加载"
        if (base.pages.any { it.items.isNotEmpty() }) return null
        val page = base.pages.firstOrNull() ?: LauncherPage("p1", "仪表盘", emptyList())
        return mutate(page.id) { current ->
            if (current.items.isEmpty()) current.copy(items = items) else current
        }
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

    /**
     * 新建一个空页（图标/小组件自动分页用）。返回新页 id；写入失败返回错误。
     * 新页 id 取时间戳避免与既有页冲突。
     */
    suspend fun addPage(name: String = ""): String? {
        if (!ensureLoaded()) return error ?: "布局未加载，已阻止写入"
        val base = layout ?: LauncherLayout()
        val newId = "p" + System.currentTimeMillis().toString(36)
        val newPage = LauncherPage(id = newId, name = name.ifBlank { "第${base.pages.size + 1}页" }, items = emptyList())
        val next = base.copy(pages = base.pages + newPage)
        layout = next
        val err = runCatching { launcherApi.saveLayout(next) }.exceptionOrNull()
        if (err == null) { lastSelfSaveAt = System.currentTimeMillis(); saveToCache() }
        Log.d("LauncherLayout", "addPage ${newPage.id} -> ${next.pages.size} pages")
        return if (err == null) newId else null
    }

    /** 删除指定页（自动分页的空页清理用）。保留至少一页。 */
    private suspend fun removePage(pageId: String) {
        val base = layout ?: return
        if (base.pages.size <= 1) return // 最后一页不删
        val next = base.copy(pages = base.pages.filter { it.id != pageId })
        layout = next
        runCatching { launcherApi.saveLayout(next) }
            .onSuccess { lastSelfSaveAt = System.currentTimeMillis(); saveToCache() }
        Log.d("LauncherLayout", "removePage $pageId -> ${next.pages.size} pages")
    }

    // ---------- 底部固定 dock（跨页常驻，最多 5 个，紧凑列表：顺序即显示顺序） ----------

    /** dock 槽位数上限（固定 5 个）。 */
    val dockSize: Int get() = 5

    /** 当前 dock 里非空元素（紧凑列表，数量 ≤ 5）。 */
    val dockItems: List<LauncherItem> get() =
        (layout?.dock ?: emptyList()).filter { it.entityId.isNotBlank() || it.appId.isNotBlank() || it.cardId.isNotBlank() || it.presetId.isNotBlank() }

    /**
     * 把某页的元素拖进 dock：元素从该页移除，按 [index] 插入 dock 列表（-1 或越界时追加末尾）。
     * dock 已满 5 个时拒绝接收（元素保持原位），避免静默丢弃已有图标。返回错误信息，null 表示成功。
     */
    suspend fun moveItemToDock(pageId: String, key: String, index: Int = -1): String? {
        if (!ensureLoaded()) return error ?: "布局未加载，已阻止写入"
        val base = layout ?: return null
        val srcPage = base.pages.firstOrNull { it.id == pageId } ?: return null
        val item = srcPage.items.firstOrNull { itemKey(it) == key } ?: return null
        val dock = base.dock.filter { it.entityId.isNotBlank() || it.appId.isNotBlank() || it.cardId.isNotBlank() || it.presetId.isNotBlank() }.toMutableList()
        dock.removeAll { itemKey(it) == key }
        if (dock.size >= dockSize) return null // 满 5 个：不收，图标留在原位
        val at = if (index < 0) dock.size else index.coerceIn(0, dock.size)
        dock.add(at, item.copy(slot = -1))
        val newPages = base.pages.map { page ->
            if (page.id != pageId) page else page.copy(items = page.items.filter { itemKey(it) != key })
        }
        val next = base.copy(pages = newPages, dock = dock)
        layout = next
        val err = runCatching { launcherApi.saveLayout(next) }.exceptionOrNull()
        if (err == null) { lastSelfSaveAt = System.currentTimeMillis(); saveToCache() }
        Log.d("LauncherLayout", "moveItemToDock $key -> dock[$at](size=${dock.size})")
        return err?.message
    }

    /**
     * 把 dock 第 [index] 个元素拖回某页（拖拽出 dock）：元素从 dock 移除，追加到该页末尾。
     * 返回错误信息，null 表示成功；越界时无操作。
     */
    suspend fun moveItemFromDock(pageId: String, index: Int): String? {
        if (!ensureLoaded()) return error ?: "布局未加载，已阻止写入"
        val base = layout ?: return null
        val filled = base.dock.filter { it.entityId.isNotBlank() || it.appId.isNotBlank() || it.cardId.isNotBlank() || it.presetId.isNotBlank() }
        val target = index.coerceIn(0, filled.size - 1)
        if (index !in 0 until filled.size) return null
        val item = filled[target]
        val dock = filled.toMutableList()
        dock.removeAt(target)
        val targetPage = base.pages.firstOrNull { it.id == pageId } ?: base.pages.firstOrNull()
            ?: return null
        val newPages = base.pages.map { page ->
            if (page.id != targetPage.id) page else page.copy(items = page.items + item.copy(slot = -1))
        }
        val next = base.copy(pages = newPages, dock = dock)
        layout = next
        val err = runCatching { launcherApi.saveLayout(next) }.exceptionOrNull()
        if (err == null) { lastSelfSaveAt = System.currentTimeMillis(); saveToCache() }
        Log.d("LauncherLayout", "moveItemFromDock dock[$target] -> $pageId")
        return err?.message
    }

    /** dock 内整体顺序提交（编辑态实时换位后松手一次性写入）。 */
    suspend fun setDockOrder(items: List<LauncherItem>): String? {
        if (!ensureLoaded()) return error ?: "布局未加载，已阻止写入"
        val base = layout ?: return null
        val dock = items.take(dockSize).map { it.copy(slot = -1) }
        val next = base.copy(dock = dock)
        layout = next
        val err = runCatching { launcherApi.saveLayout(next) }.exceptionOrNull()
        if (err == null) { lastSelfSaveAt = System.currentTimeMillis(); saveToCache() }
        Log.d("LauncherLayout", "setDockOrder size=${dock.size}")
        return err?.message
    }

    /** 删除 dock 第 [index] 个元素（编辑态点 × 删除）。越界无操作。返回错误信息，null 表示成功。 */
    suspend fun removeFromDock(index: Int): String? {
        if (!ensureLoaded()) return error ?: "布局未加载，已阻止写入"
        val base = layout ?: return null
        val filled = base.dock.filter { it.entityId.isNotBlank() || it.appId.isNotBlank() || it.cardId.isNotBlank() || it.presetId.isNotBlank() }
        if (index !in 0 until filled.size) return null
        val dock = filled.toMutableList()
        dock.removeAt(index)
        val next = base.copy(dock = dock)
        layout = next
        val err = runCatching { launcherApi.saveLayout(next) }.exceptionOrNull()
        if (err == null) { lastSelfSaveAt = System.currentTimeMillis(); saveToCache() }
        Log.d("LauncherLayout", "removeFromDock dock[$index]")
        return err?.message
    }

    /** dock 内两个位置换位（编辑态长按拖动 dock 元素自由换位）。 */
    suspend fun swapDockItems(a: Int, b: Int) {
        if (a == b) return
        val base = layout ?: return
        val filled = base.dock.filter { it.entityId.isNotBlank() || it.appId.isNotBlank() || it.cardId.isNotBlank() || it.presetId.isNotBlank() }.toMutableList()
        if (a !in 0 until filled.size || b !in 0 until filled.size) return
        val tmp = filled[a]
        filled[a] = filled[b]
        filled[b] = tmp
        val next = base.copy(dock = filled)
        layout = next
        runCatching { launcherApi.saveLayout(next) }
            .onSuccess { lastSelfSaveAt = System.currentTimeMillis(); saveToCache() }
        Log.d("LauncherLayout", "swapDockItems $a <-> $b")
    }


    /**
     * 提交网格拖拽结果：[slots] 为 UI 预览序（key → row * 64 + col），与屏幕上看到的让位完全一致。
     * [fromDock] 时元素先离开 dock 再进网格。返回错误信息，null 表示成功。
     */
    suspend fun dropToGrid(pageId: String, key: String, slots: Map<String, Int>, fromDock: Boolean): String? {
        if (!ensureLoaded()) return error ?: "布局未加载，已阻止写入"
        val base = layout ?: return null
        val page = base.pages.firstOrNull { it.id == pageId } ?: return null
        val filled = base.dock.filter { it.entityId.isNotBlank() || it.appId.isNotBlank() || it.cardId.isNotBlank() || it.presetId.isNotBlank() }
        val items = page.items.toMutableList()
        if (fromDock) {
            val dockItem = filled.firstOrNull { itemKey(it) == key } ?: return null
            items += dockItem
        } else if (!items.any { itemKey(it) == key }) return null
        val placed = items.map { it.copy(slot = slots[itemKey(it)] ?: it.slot) }
        val next = base.copy(
            pages = base.pages.map { p -> if (p.id != pageId) p else p.copy(items = placed) },
            dock = if (fromDock) filled.filterNot { itemKey(it) == key } else base.dock,
        )
        layout = next
        val err = runCatching { launcherApi.saveLayout(next) }.exceptionOrNull()
        if (err == null) { lastSelfSaveAt = System.currentTimeMillis(); saveToCache() }
        Log.d("LauncherLayout", "dropToGrid $key slot=${slots[key]} fromDock=$fromDock")
        return err?.message
    }

    /**
     * 提交 dock 拖拽结果：[order] 为 UI 预览序（顺序即显示顺序）。
     * [fromDock] 为 dock 内部换位；否则元素从网格移入 dock（满 5 个时拒绝）。
     * 返回错误信息，null 表示成功。
     */
    suspend fun dropToDock(pageId: String, key: String, order: List<LauncherItem>, fromDock: Boolean): String? {
        if (!ensureLoaded()) return error ?: "布局未加载，已阻止写入"
        val base = layout ?: return null
        val filled = base.dock.filter { it.entityId.isNotBlank() || it.appId.isNotBlank() || it.cardId.isNotBlank() || it.presetId.isNotBlank() }
        val fromPage = base.pages.firstOrNull { it.id == pageId }
        if (!fromDock && fromPage?.items?.none { itemKey(it) == key } == true) return null
        if (!fromDock && order.size > dockSize) return "dock 已满（最多 $dockSize 个）"
        val dock = order.take(dockSize).map { it.copy(slot = -1) }
        val newPages = if (fromDock || fromPage == null) base.pages
        else base.pages.map { p -> if (p.id != pageId) p else p.copy(items = p.items.filterNot { itemKey(it) == key }) }
        val next = base.copy(pages = newPages, dock = dock)
        layout = next
        val err = runCatching { launcherApi.saveLayout(next) }.exceptionOrNull()
        if (err == null) { lastSelfSaveAt = System.currentTimeMillis(); saveToCache() }
        Log.d("LauncherLayout", "dropToDock reorder size=${next.dock.size}")
        return err?.message
    }

    /**
     * 内存优先写入：先更新内存（桌面立即可见），再写服务端 + 本地缓存。
     * [transform] 只处理指定页；页不存在时建一个默认页。
     */
    private suspend fun mutate(
        pageId: String,
        transform: (LauncherPage) -> LauncherPage,
    ): String? {
        if (!ensureLoaded()) return error ?: "布局未加载，已阻止写入"
        val base = layout ?: LauncherLayout()
        val pages = base.pages.ifEmpty { listOf(LauncherPage(id = "p1", name = "仪表盘", items = emptyList())) }
        val targetId = pageId.ifBlank { pages.first().id }
        val updated = pages.map { page ->
            if (page.id != targetId) page else transform(page)
        }
        val next = base.copy(pages = updated)
        layout = next
        Log.d("LauncherLayout", "mutate save key=${launcherApi.layoutKey} pages=${next.pages.size} items=${next.pages.sumOf { it.items.size }}")
        val err = runCatching { launcherApi.saveLayout(next) }.exceptionOrNull()
        if (err == null) {
            lastSelfSaveAt = System.currentTimeMillis()
            saveToCache()
            Log.d("LauncherLayout", "mutate saveLayout ok")
        } else {
            Log.w("LauncherLayout", "mutate saveLayout FAILED: ${err.message}")
        }
        return err?.message
    }
}
