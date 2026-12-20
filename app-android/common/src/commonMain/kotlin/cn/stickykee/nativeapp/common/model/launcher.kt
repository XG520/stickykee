package cn.stickykee.nativeapp.common.model

import kotlinx.serialization.Serializable

/**
 * 桌面元素：实体图标（icon）、内置功能（app）、自定义小组件（widget）或预设小组件（preset）。
 * 新增字段均有默认值，兼容已有账号布局。
 */
@Serializable
data class LauncherItem(
    val kind: String = "icon",                 // icon / widget / app / preset
    val entityId: String = "",
    val cardId: String = "",
    val appId: String = "",
    val presetId: String = "",                 // preset 类型：预设小组件 id（clock/…）
    val w: Int = 1,
    val h: Int = 1,
    val slot: Int = -1,                         // 指定格（row * 64 + col），-1 表示按顺序自动排布
    /** 预设卡片实例唯一 id：同一张预设可放多个副本，按键定位时区分实例；旧数据为空串 */
    val uid: String = "",
    /** 遥控器预设卡的逐键绑定（key → 实体 / 服务 / 命令）；旧布局无此字段时默认为空 */
    val remoteKeys: List<RemoteKey> = emptyList(),
    /** 遥控器卡在线状态传感器实体（留空 = 按已绑定按键自动识别）；离线时按键置灰且不执行 */
    val onlineSensor: String = "",
    /** 图标组名称（kind = folder 时生效）；空串回退「图标组」 */
    val name: String = "",
    /** 图标组内成员（只允许 icon / app，扁平存于组内避免嵌套组）；旧数据无此字段默认为空 */
    val children: List<LauncherItem> = emptyList(),
)

@Serializable
data class LauncherPage(val id: String, val name: String, val items: List<LauncherItem>)

@Serializable
data class LauncherLayout(
    val version: Int = 1,
    val pages: List<LauncherPage> = emptyList(),
    /** 底部常驻 dock（小米式，跨页固定）：存 4 个槽位的元素，旧 JSON 无此字段时默认为空 */
    val dock: List<LauncherItem> = emptyList(),
)

/**
 * 元素唯一键带类型前缀，避免实体 ID 与卡片 ID 偶然相同造成拖拽/删除串项。
 * preset 键形如 `preset:clock`；绑定实体的预设卡再带实体 id：`preset:ent_toggle:light.bedroom`。
 * 同一张预设的多个副本带实例 uid：`preset:clock:-:u…`，保证删除/拖拽只定位到具体实例。
 */
fun itemKey(item: LauncherItem): String = when (item.kind) {
    "folder" -> "folder:${item.uid.ifBlank { item.cardId.ifBlank { item.entityId } }}"
    "widget" -> "widget:${item.cardId.ifBlank { item.entityId }}"
    "preset" -> buildString {
        append("preset:").append(item.presetId).append(':')
            .append(item.entityId.ifBlank { "-" })
        if (item.uid.isNotBlank()) append(':').append(item.uid)
    }
    "app" -> "app:${item.appId}"
    else -> "icon:${item.entityId.ifBlank { item.cardId }}"
}

/** 只有设备图标与功能入口可以放入图标组（卡片 / 小组件 / 嵌套组不支持）。 */
fun isFoldableItem(item: LauncherItem): Boolean = item.kind == "icon" || item.kind == "app"

/** 夹紧占格：4 列网格内 w ≤ 4，h 1–5；图标组固定 1×1 且只保留支持的成员。 */
fun normalizeLauncherItem(item: LauncherItem, columns: Int = 4): LauncherItem =
    if (item.kind == "folder") {
        item.copy(
            w = 1,
            h = 1,
            children = item.children
                .filter(::isFoldableItem)
                .distinctBy(::itemKey)
                .map { it.copy(w = 1, h = 1, slot = -1) },
        )
    } else {
        item.copy(w = item.w.coerceIn(1, columns), h = item.h.coerceIn(1, 5))
    }
