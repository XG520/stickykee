package cn.stickykee.nativeapp.common.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 原生 APK 仪表盘布局共享（与服务端 handler/native_share.go 对齐）。
 *
 * 载荷：`{format:"sticky_native_layout", version:1, launcher: LauncherLayout, dashboard: CardLayout}`。
 * 服务端在接收方接受时按实体权限过滤绑定（无权实体自动解绑/无内容图标移除），
 * 再写入 account 级 prefs：`launcher_apk` 与 `dashboard_apk`。
 */
object NativeLayoutShare {
    const val FORMAT = "sticky_native_layout"
    const val TARGET = "native"

    /** 将本机当前桌面布局 + 原生卡片布局打包为共享载荷 JSON 字符串。 */
    fun encode(launcher: LauncherLayout, cards: CardLayout): String =
        buildJsonObject {
            put("format", FORMAT)
            put("version", 1)
            put("launcher", stickyJson.encodeToJsonElement(LauncherLayout.serializer(), launcher))
            put("dashboard", stickyJson.encodeToJsonElement(CardLayout.serializer(), cards))
        }.toString()

    /** 布局里可分享的卡片/图标总数（不含空白 dock 槽）。 */
    fun itemCount(launcher: LauncherLayout, cards: CardLayout): Int {
        val dock = launcher.dock.count {
            it.entityId.isNotBlank() || it.appId.isNotBlank() || it.cardId.isNotBlank() || it.presetId.isNotBlank()
        }
        val items = launcher.pages.sumOf { page ->
            page.items.count {
                it.entityId.isNotBlank() || it.appId.isNotBlank() || it.cardId.isNotBlank() || it.presetId.isNotBlank()
            }
        }
        return items + dock + cards.pages.sumOf { it.cards.size }
    }

    fun targetsOf(message: Message): List<String> =
        message.targets?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.filter { it.isNotBlank() }.orEmpty()

    fun isNativeTarget(message: Message): Boolean = TARGET in targetsOf(message)

    fun targetsLabel(message: Message): String {
        val list = targetsOf(message).ifEmpty { listOf("web") }
        return list.joinToString("、") { targetLabel(it) }
    }

    fun targetLabel(target: String): String = when (target) {
        "web" -> "Web 端"
        "apk" -> "手机端"
        "native" -> "原生 APK"
        else -> target
    }

    fun statusLabel(status: String): String = when (status) {
        "accepted" -> "已接受"
        "declined" -> "已拒绝"
        else -> "待处理"
    }

    /** 接受响应里的无权限解绑数量。 */
    fun skippedEntities(responseJson: kotlinx.serialization.json.JsonObject): Int =
        responseJson["skipped_entities"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
}