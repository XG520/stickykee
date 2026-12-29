package cn.stickykee.nativeapp.common.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * 插件中心 DTO（与服务端 `server/internal/plugin` 的 JSON 结构一一对应）。
 *
 * 兼容口径：所有字段都带默认值，解析统一走 `stickyJson`（ignoreUnknownKeys + coerceInputValues），
 * 服务端增删字段时客户端不会解析失败。插件不执行任意代码：功能插件的入口/表单/配置全部由
 * 清单声明，动作请求由服务端代发（见 [PluginApi.action]）。
 */

/** 功能插件配置项（type：text / password / textarea / number / select / switch）。 */
@Serializable
data class PluginConfigField(
    val key: String = "",
    val label: String = "",
    val type: String = "text",
    val placeholder: String = "",
    val help: String = "",
    val default: String = "",
    val options: List<String> = emptyList(),
    val required: Boolean = false,
    /** 敏感字段：服务端加密落库，接口只回传「是否已配置」 */
    val secret: Boolean = false,
)

/** 服务端代为执行的 HTTP 动作（url/body 支持 {{config.key}} / {{input.key}} 占位）。 */
@Serializable
data class PluginActionSpec(
    val method: String = "GET",
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    val body: JsonElement? = null,
    val timeout: Int = 0,
)

/** 声明式表单页里的字段。 */
@Serializable
data class PluginScreenField(
    val key: String = "",
    val label: String = "",
    val type: String = "text",
    val placeholder: String = "",
    val default: String = "",
    val options: List<String> = emptyList(),
    val required: Boolean = false,
    val maxLines: Int = 0,
)

/** 动作结果如何展示：type=text|markdown|json，path 为取值路径（choices.0.message.content）。 */
@Serializable
data class PluginResultSpec(
    val type: String = "",
    val path: String = "",
    val empty: String = "",
)

/** 清单声明的页面（v1 只支持表单页）。 */
@Serializable
data class PluginScreen(
    val id: String = "",
    val title: String = "",
    val type: String = "form",
    val description: String = "",
    val fields: List<PluginScreenField> = emptyList(),
    val action: String = "",
    val submitLabel: String = "",
    val result: PluginResultSpec = PluginResultSpec(),
)

/** 插件在设置页/首页暴露的入口。 */
@Serializable
data class PluginEntry(
    val label: String = "",
    val screen: String = "",
    val icon: String = "",
)

/** 统一插件清单（plugin.json）。 */
@Serializable
data class PluginManifest(
    val schema: Int = 1,
    val id: String = "",
    val type: String = TYPE_FEATURE,
    val name: String = "",
    val version: String = "",
    val author: String = "",
    val description: String = "",
    val icon: String = "",
    val permissions: List<String> = emptyList(),
    val httpHosts: List<String> = emptyList(),
    val minServer: String = "",
    val config: List<PluginConfigField> = emptyList(),
    val actions: Map<String, PluginActionSpec> = emptyMap(),
    val screens: List<PluginScreen> = emptyList(),
    val entries: List<PluginEntry> = emptyList(),
) {
    companion object {
        const val TYPE_THEME = "theme"
        const val TYPE_CARD = "card"
        const val TYPE_FEATURE = "feature"
        const val TYPE_BUNDLE = "bundle"
    }
}

/**
 * 已安装插件记录 = 清单字段内联 + 安装态。
 * [theme] 为包内 theme.json 原文（无主题为 null），[cards] 为 cards 目录下 .json 原文数组。
 */
@Serializable
data class PluginRecord(
    val schema: Int = 1,
    val id: String = "",
    val type: String = PluginManifest.TYPE_FEATURE,
    val name: String = "",
    val version: String = "",
    val author: String = "",
    val description: String = "",
    val icon: String = "",
    val permissions: List<String> = emptyList(),
    val httpHosts: List<String> = emptyList(),
    val minServer: String = "",
    val config: List<PluginConfigField> = emptyList(),
    val actions: Map<String, PluginActionSpec> = emptyMap(),
    val screens: List<PluginScreen> = emptyList(),
    val entries: List<PluginEntry> = emptyList(),
    val enabled: Boolean = false,
    val installedAt: String = "",
    val sizeBytes: Long = 0L,
    val theme: JsonElement? = null,
    val cards: List<JsonElement> = emptyList(),
    val legacy: Boolean = false,
)

/** 单项校验结果（字段完整 / 路径安全 / 权限合法 / 动作域名）。 */
@Serializable
data class PluginCheck(
    val key: String = "",
    val label: String = "",
    val ok: Boolean = true,
)

/** `POST /plugins/validate` 的干跑解析结果：安装前给用户看的全部信息。 */
@Serializable
data class PluginValidateResult(
    val manifest: PluginManifest = PluginManifest(),
    val sizeBytes: Long = 0L,
    val fileCount: Int = 0,
    val files: List<String> = emptyList(),
    val hasTheme: Boolean = false,
    val cardCount: Int = 0,
    val permissions: List<String> = emptyList(),
    /** 需要用户逐项勾选确认的权限（assets / prefs 已自动授予，不在此列） */
    val risky: List<String> = emptyList(),
    val checks: List<PluginCheck> = emptyList(),
    val warnings: List<String> = emptyList(),
)

/** `GET /plugins/{id}/config`：非敏感值原样返回，敏感项只给「是否已配置」。 */
@Serializable
data class PluginConfigValues(
    val values: Map<String, String> = emptyMap(),
    val secretSet: Map<String, Boolean> = emptyMap(),
)

/** `PUT /plugins/{id}/config` 请求体。 */
@Serializable
data class PluginConfigBody(
    val values: Map<String, String> = emptyMap(),
)

/** `POST /plugins/{id}/action/{name}` 的执行结果。 */
@Serializable
data class PluginActionResult(
    val status: Int = 0,
    val json: JsonElement? = null,
    val text: String = "",
    val elapsedMs: Long = 0L,
)

// ---------------- envelope.data 包装（服务端统一 { data: ... }） ----------------

@Serializable
internal data class PluginListData(
    val plugins: List<PluginRecord> = emptyList(),
)

@Serializable
internal data class PluginWrapData(
    val plugin: PluginRecord = PluginRecord(),
)

@Serializable
internal data class PluginDeletedData(
    val deleted: String = "",
)

@Serializable
internal data class PluginSavedData(
    val saved: Boolean = false,
)

@Serializable
internal data class PluginActionData(
    val result: PluginActionResult = PluginActionResult(),
)
