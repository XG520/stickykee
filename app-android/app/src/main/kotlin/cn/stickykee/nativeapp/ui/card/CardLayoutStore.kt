package cn.stickykee.nativeapp.ui.card

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.stickykee.nativeapp.common.api.CardApi
import cn.stickykee.nativeapp.common.model.CardLayout
import cn.stickykee.nativeapp.common.model.CardPage
import cn.stickykee.nativeapp.common.model.NativeCard
import cn.stickykee.nativeapp.common.model.stickyJson
import cn.stickykee.nativeapp.common.storage.KeyValueStore

/**
 * 主页与卡片编辑器共用的布局状态（单一数据源）。
 * 保存时先更新内存（返回主页立即可见），再写服务端 + 本地缓存；服务端失败只回报错误，不回滚内存。
 *
 * 本地缓存（[loadFromCache] / [saveToCache]）：
 *  - 冷启动先读 DataStore 缓存，立刻渲染，避免「卡片已删除 / 加载中」闪现
 *  - 服务端变更经 WS prefs 广播热刷新（ShellScreen 观察 prefsKeys 触发 reload）
 *  - 每次保存/同步成功后写缓存，下次冷启动立即可用
 */
class CardLayoutStore(
    private val cardApi: CardApi,
    private val kv: KeyValueStore,
) {
    companion object {
        private const val CACHE_KEY = "dashboard_apk_cache"
    }

    var layout by mutableStateOf<CardLayout?>(null)
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)

    private var lastSelfSaveAt = 0L
    private var loadOk = false

    /** 本端刚保存过（窗口内）：WS 广播回显时跳过热重载，避免编辑中被自触发请求打断。 */
    fun recentSelfSave(windowMs: Long = 3_000): Boolean =
        System.currentTimeMillis() - lastSelfSaveAt < windowMs

    /** 从本地缓存恢复卡片布局（DataStore 读取，极快）。冷启动时在 [reload] 之前调用。 */
    suspend fun loadFromCache() {
        if (layout != null) return  // 已有数据（来自缓存或服务端），不覆盖
        val raw = runCatching { kv.getString(CACHE_KEY) }.getOrNull() ?: return
        runCatching {
            val parsed = stickyJson.decodeFromString(CardLayout.serializer(), raw)
            if (parsed.pages.any { it.cards.isNotEmpty() }) {
                layout = parsed
                loading = false
            }
        }
    }

    /** 把当前 [layout] 写入本地缓存（下次冷启动立即可用）。 */
    private suspend fun saveToCache() {
        val l = layout ?: return
        runCatching {
            kv.putString(CACHE_KEY, stickyJson.encodeToString(CardLayout.serializer(), l))
        }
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

    /** 服务端同步：成功时顺带更新本地缓存；失败时不动缓存（保留离线数据）。
     *  已有缓存数据时不重新显示 loading spinner（避免后台同步造成 UI 闪烁）。 */
    suspend fun reload() {
        if (layout == null) loading = true
        runCatching { cardApi.loadLayout() }
            .onSuccess {
                layout = it
                error = null
                loadOk = true
                saveToCache()
            }
            .onFailure {
                loadOk = false
                error = it.message ?: "加载失败"
            }
        loading = false
    }

    /** 写入单个卡片（存在则替换，否则追加）。返回错误信息，null 表示成功。 */
    suspend fun saveCard(pageId: String, card: NativeCard): String? {
        if (!ensureLoaded()) return error ?: "布局未加载，已阻止写入"
        val base = layout ?: CardLayout()
        val pages = base.pages.ifEmpty { listOf(CardPage(id = "p1", name = "首页")) }
        val targetId = pageId.ifBlank { pages.first().id }
        val updated = pages.map { page ->
            if (page.id != targetId) return@map page
            if (page.cards.any { it.id == card.id }) {
                page.copy(cards = page.cards.map { if (it.id == card.id) card else it })
            } else {
                page.copy(cards = page.cards + card)
            }
        }
        val next = base.copy(pages = updated)
        layout = next
        val err = runCatching { cardApi.saveLayout(next) }.exceptionOrNull()
        if (err == null) {
            lastSelfSaveAt = System.currentTimeMillis()
            saveToCache()
        }
        return err?.message
    }
}
