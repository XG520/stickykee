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

    suspend fun reload() {
        loading = true
        runCatching { cardApi.loadLayout() }
            .onSuccess {
                layout = it
                error = null
            }
            .onFailure { error = it.message ?: "加载失败" }
        loading = false
    }

    /** 写入单个卡片（存在则替换，否则追加）。返回错误信息，null 表示成功。 */
    suspend fun saveCard(pageId: String, card: NativeCard): String? {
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
        return runCatching { cardApi.saveLayout(next) }.exceptionOrNull()?.message
    }
}
