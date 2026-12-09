package cn.stickykee.nativeapp.common.model

import kotlinx.serialization.Serializable

/**
 * 桌面元素：设备图标（icon）或小组件（widget，引用卡片定义）。
 * 图标占 1 格；小组件按 w × h 占格（4 列网格内）。
 */
@Serializable
data class LauncherItem(
    val kind: String = "icon",                 // icon / widget
    val entityId: String = "",
    val cardId: String = "",
    val w: Int = 1,
    val h: Int = 1,
    val slot: Int = -1,                        // 指定格（row * 64 + col），-1 表示按顺序自动排布
)

@Serializable
data class LauncherPage(val id: String, val name: String, val items: List<LauncherItem>)

@Serializable
data class LauncherLayout(val version: Int = 1, val pages: List<LauncherPage> = emptyList())

/** 元素唯一键带类型前缀，避免实体 ID 与卡片 ID 偶然相同造成拖拽/删除串项。 */
fun itemKey(item: LauncherItem): String = when (item.kind) {
    "widget" -> "widget:${item.cardId.ifBlank { item.entityId }}"
    else -> "icon:${item.entityId.ifBlank { item.cardId }}"
}

/** 夹紧占格：4 列网格内 w ≤ 4，h 1–4。 */
fun normalizeLauncherItem(item: LauncherItem, columns: Int = 4): LauncherItem =
    item.copy(w = item.w.coerceIn(1, columns), h = item.h.coerceIn(1, 4))
