package cn.stickykee.nativeapp.ui.launcher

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

    suspend fun reload() {
        loading = true
        runCatching { launcherApi.loadLayout() }
            .onSuccess {
                layout = it
                error = null
            }
            .onFailure { error = it.message ?: "加载失败" }
        loading = false
    }

    /** 追加元素到指定页（不存在则建首页）。返回错误信息，null 表示成功。 */
    suspend fun addItem(pageId: String, item: LauncherItem): String? {
        val normalized = normalizeLauncherItem(item, LauncherMetrics.columns)
        return mutate(pageId) { page ->
            page.copy(items = page.items + normalized)
        }
    }

    /** 删除元素。返回错误信息，null 表示成功。 */
    suspend fun removeItem(pageId: String, key: String): String? =
        mutate(pageId) { page ->
            page.copy(items = page.items.filter { itemKey(it) != key })
        }

    /**
     * 把 [fromKey] 移动到 [toKey] 所在位置（拖拽重排）。
     * 目标不存在时视为追加到队尾。
     */
    suspend fun moveItem(pageId: String, fromKey: String, toKey: String): String? =
        mutate(pageId) { page ->
            val items = page.items
            val from = items.indexOfFirst { itemKey(it) == fromKey }
            if (from < 0) return@mutate page
            val target = items.indexOfFirst { itemKey(it) == toKey }
            if (target < 0) return@mutate page
            val next = items.toMutableList()
            val moved = next.removeAt(from)
            next.add(target, moved)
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
        val base = layout ?: LauncherLayout()
        val pages = base.pages.ifEmpty { listOf(LauncherPage(id = "p1", name = "桌面", items = emptyList())) }
        val targetId = pageId.ifBlank { pages.first().id }
        val updated = pages.map { page ->
            if (page.id != targetId) page else transform(page)
        }
        val next = base.copy(pages = updated)
        layout = next
        return runCatching { launcherApi.saveLayout(next) }.exceptionOrNull()?.message
    }
}
