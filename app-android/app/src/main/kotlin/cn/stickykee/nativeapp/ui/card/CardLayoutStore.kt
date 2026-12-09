package cn.stickykee.nativeapp.ui.card

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.stickykee.nativeapp.common.api.CardApi
import cn.stickykee.nativeapp.common.model.CardLayout
import cn.stickykee.nativeapp.common.model.CardPage
import cn.stickykee.nativeapp.common.model.NativeCard

/**
 * 主页与卡片编辑器共用的布局状态（单一数据源）。
 * 保存时先更新内存（返回主页立即可见），再写服务端；服务端失败只回报错误，不回滚内存。
 */
class CardLayoutStore(private val cardApi: CardApi) {

    var layout by mutableStateOf<CardLayout?>(null)
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)

    private var lastSelfSaveAt = 0L
    private var loadOk = false

    /** 本端刚保存过（窗口内）：WS 广播回显时跳过热重载，避免编辑中被自触发请求打断。 */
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
        runCatching { cardApi.loadLayout() }
            .onSuccess {
                layout = it
                error = null
                loadOk = true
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
        if (err == null) lastSelfSaveAt = System.currentTimeMillis()
        return err?.message
    }
}
