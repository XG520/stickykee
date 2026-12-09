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
import cn.stickykee.nativeapp.ui.launcher.LauncherMetrics

/**
 * 桌面布局的单一数据源（与 CardLayoutStore 同构）。
 * 改动先落内存（图标立刻重排、无等待），再写服务端；服务端失败只回报错误、不回滚内存。
 * 这样拖拽重排的视觉反馈发生在点击帧内，不受网络往返影响。
 */
class LauncherLayoutStore(private val launcherApi: LauncherApi) {

    var layout by mutableStateOf<LauncherLayout?>(null)
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)

    private var lastSelfSaveAt = 0L
    private var loadOk = false

    /** 本端刚保存过（窗口内）：WS 广播回显时跳过热重载，避免拖拽中被自触发请求打断。 */
    fun recentSelfSave(windowMs: Long = 3_000): Boolean =
        System.currentTimeMillis() - lastSelfSaveAt < windowMs

    /**
     * 写入前确认后端布局已读到：上次加载失败时先重试一次。
     * 失败时绝不能用内存里的空布局写回，那会把后端的真实布局覆盖掉。
     */
    private suspend fun ensureLoaded(): Boolean {
        if (loadOk) return true
        reload()
        return loadOk
    }

    suspend fun reload() {
        loading = true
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
            }
            .onFailure {
                loadOk = false
                error = it.message ?: "加载失败"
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

    /** 删除元素。返回错误信息，null 表示成功。 */
    suspend fun removeItem(pageId: String, key: String): String? =
        mutate(pageId) { page ->
            page.copy(items = page.items.filter { itemKey(it) != key })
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
     * 内存优先写入：先更新内存（桌面立即可见），再写服务端。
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
            Log.d("LauncherLayout", "mutate saveLayout ok")
        } else {
            Log.w("LauncherLayout", "mutate saveLayout FAILED: ${err.message}")
        }
        return err?.message
    }
}
