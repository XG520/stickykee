package cn.stickykee.nativeapp.common.event

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * 布局持久化（本地优先）与同步模块之间唯一的通信通道。
 *
 * 隔离要求：布局状态模块只投递 [LayoutSaved] / [SyncRequested] 并消费回传事件，
 * 同步服务只消费投递并回传结果；两边都只依赖本文件的类型，不引用对方的类，
 * 因此模块之间没有直接依赖（§7）。
 */
sealed interface AppEvent {
    /** 归属域：launcher（桌面布局）/ card（卡片布局） */
    val scope: String
}

/**
 * 本地写入完成（内存 + 本地缓存已落盘），携带序列化后的布局 JSON。
 * [pending] 表示这条内容是尚未同步到云端的本地改动（跨冷启动由本地存储恢复）。
 */
data class LayoutSaved(
    override val scope: String,
    val json: String,
    val pending: Boolean,
) : AppEvent

/** 用户主动触发的同步请求；自动上传由同步服务按布局改动防抖触发。direction = upload / download / auto */
data class SyncRequested(
    override val scope: String,
    val direction: String,
) : AppEvent

/** 同步成功。download 时 [json] 为按冲突策略决定回传的云端内容（null = 不覆盖本地）。 */
data class SyncDone(
    override val scope: String,
    val direction: String,
    val json: String?,
) : AppEvent

/** 同步失败：只报状态异常，本地已完成的布局内容不回滚（§6）。[offline] 仅在确属网络/超时类故障时为 true。 */
data class SyncFailed(
    override val scope: String,
    val error: String,
    val raw: String,
    val offline: Boolean = true,
) : AppEvent

/** 同步过程状态 / 结果说明，供 UI 展示与状态查看。 */
data class SyncStatus(
    override val scope: String,
    val state: String,
    val detail: String,
) : AppEvent

/** 主题应用（主题商店一键应用 / 版本更新 / 自定义主题保存），携带生效配置的序列化 JSON。 */
data class ThemeApplied(
    override val scope: String,
    val themeId: String,
    val json: String,
) : AppEvent

/**
 * 非阻塞事件总线：投递用 tryEmit，发布方（UI 点击帧内的乐观更新）不会被订阅者或网络拖慢。
 * 订阅方（同步服务）在独立线程消费，UI 侧只在状态变化时更新展示。
 */
class EventBus {
    private val sink = MutableSharedFlow<AppEvent>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    val events: SharedFlow<AppEvent> = sink

    /** 投递即返回，不挂起、不等待订阅者处理。 */
    fun publish(e: AppEvent): Boolean = sink.tryEmit(e)
}
