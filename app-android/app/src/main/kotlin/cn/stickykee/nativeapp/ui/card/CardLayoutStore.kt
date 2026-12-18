package cn.stickykee.nativeapp.ui.card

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
import cn.stickykee.nativeapp.common.model.CardLayout
import cn.stickykee.nativeapp.common.model.CardPage
import cn.stickykee.nativeapp.common.model.NativeCard
import cn.stickykee.nativeapp.common.model.stickyJson
import cn.stickykee.nativeapp.common.storage.KeyValueStore

/**
 * 主页与卡片编辑器共用的布局状态（单一数据源）：本地存储为主、云端为辅助备份。
 *
 * 写入路径只有「内存 → 本地存储 → 事件总线」：本类不发起任何网络请求，
 * 卡片的增删改在点击帧内即可见（乐观更新），网络往返由同步服务在独立线程完成（§4、§5）。
 * 网络只在用户主动触发同步时发生（SyncRequested → SyncService），没有自动后台同步任务（§2）。
 *
 * 与同步模块的唯一联系是事件总线：这里只消费 [handle] 收到的事件，不引用同步服务的任何类型（§7）。
 */
class CardLayoutStore(
    private val kv: KeyValueStore,
    private val gate: NoticeGate,
    private val bus: EventBus,
) : NoticeGate {
    companion object {
        private const val CACHE_KEY = "dashboard_apk_cache"
        private const val PENDING_KEY = "sync_pending_card"
        /** 事件总线的域标识（与同步服务约定一致） */
        const val SCOPE = "card"
    }

    var layout by mutableStateOf<CardLayout?>(null)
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

    /** 本端刚保存过（窗口内）：WS 广播回显时跳过热刷新，避免编辑中被自触发事件打断。 */
    fun recentSelfSave(windowMs: Long = 3_000): Boolean =
        System.currentTimeMillis() - lastSelfSaveAt < windowMs

    /** 从本地存储恢复卡片布局（DataStore 读取，极快）——冷启动唯一数据来源。 */
    suspend fun loadFromCache() {
        if (layout != null) return
        val raw = runCatching { kv.getString(CACHE_KEY) }.getOrNull()
        val base = raw?.let {
            runCatching { stickyJson.decodeFromString(CardLayout.serializer(), it) }.getOrNull()
        } ?: CardLayout()
        layout = base
        loading = false
        Log.d(
            "CardLayoutStore",
            "loadFromCache ${if (raw == null) "EMPTY（本地无数据）" else "ok"}: pages=${base.pages.size} cards=${base.pages.sumOf { it.cards.size }}",
        )
    }

    /** 把当前 [layout] 写入本地存储（主存储，下次冷启动立即可用）。 */
    private suspend fun saveToCache() {
        val l = layout ?: return
        runCatching { kv.putString(CACHE_KEY, jsonOf(l)) }
            .onFailure { Log.w("CardLayoutStore", "saveToCache failed: ${it.message}") }
    }

    private fun jsonOf(l: CardLayout): String =
        stickyJson.encodeToString(CardLayout.serializer(), l)

    private suspend fun persistPending(v: Boolean) {
        runCatching { kv.putString(PENDING_KEY, if (v) "1" else "0") }
    }

    /** 投递到事件总线：同步服务据此拿到待上传内容，本类不引用同步服务（§7） */
    private fun publish(l: CardLayout, pending: Boolean) {
        bus.publish(LayoutSaved(SCOPE, jsonOf(l), pending))
    }

    /** 本地为主：写入前只需确认有本地内容（本地存储就是权威来源） */
    private fun ensureLoaded(): Boolean = layout != null

    /** 本地优先提交：内存立即更新（乐观更新，点击帧内可见）→ 本地存储 → 事件总线。无网络、无回滚。 */
    private suspend fun commit(next: CardLayout): String? {
        layout = next
        pendingSync = true
        lastSelfSaveAt = System.currentTimeMillis()
        saveToCache()
        persistPending(true)
        publish(next, true)
        Log.d("CardLayoutStore", "commit local pages=${next.pages.size} cards=${next.pages.sumOf { it.cards.size }} pending=true")
        return null
    }

    /** 应用同步服务拉到的云端内容（冲突策略由同步服务判定，这里只落盘 + 写本地存储）。 */
    private suspend fun applyRemote(json: String) {
        val parsed = runCatching { stickyJson.decodeFromString(CardLayout.serializer(), json) }.getOrNull()
        if (parsed == null) {
            error = "云端备份解析失败"
            return
        }
        layout = parsed
        loading = false
        error = null
        rawError = null
        pendingSync = false
        persistPending(false)
        saveToCache()
        syncState = "已应用云端备份"
        Log.d("CardLayoutStore", "applyRemote ok: pages=${parsed.pages.size} cards=${parsed.pages.sumOf { it.cards.size }}")
    }

    /**
     * 应用联系人共享的原生卡片布局（服务端已按接收方实体权限过滤无权威绑定）。
     * 接受共享即明确覆盖本地并清除待同步标记。
     */
    suspend fun applyShared(json: String): Boolean {
        applyRemote(json)
        if (error != null) return false
        syncState = "已应用共享布局"
        return true
    }

    /** 写入单个卡片（存在则替换，否则追加）。返回错误信息，null 表示成功。 */
    suspend fun saveCard(pageId: String, card: NativeCard): String? {
        if (!ensureLoaded()) return error ?: "本地没有布局数据，已阻止写入"
        val base = layout ?: CardLayout()
        // 新建卡片 id 为空时补稳定 id：否则 launcher 侧 widget 按 cardId 引用会匹配不到
        val stable = if (card.id.isBlank()) card.copy(id = "c" + System.currentTimeMillis().toString(36)) else card
        val pages = base.pages.ifEmpty { listOf(CardPage(id = "p1", name = "首页")) }
        val targetId = pageId.ifBlank { pages.first().id }
        val updated = pages.map { page ->
            if (page.id != targetId) return@map page
            if (page.cards.any { it.id == stable.id }) {
                page.copy(cards = page.cards.map { if (it.id == stable.id) stable else it })
            } else {
                page.copy(cards = page.cards + stable)
            }
        }
        return commit(base.copy(pages = updated))
    }
}
