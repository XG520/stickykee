package cn.stickykee.nativeapp.common.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 原生卡片模型（schema v2）——字段与 docs/apk-card-designer-prototype.html 导出的卡片 JSON 逐字对齐。
 *
 * 与旧 WebView 卡片（html/css/js）不同：原生卡是纯声明式数据，渲染走 Compose，
 * 交互只允许 svc（HA 服务）或 link（路由），禁止任何 JS。
 */

/** 数据绑定：实体 → 模板变量。`as` 是 Kotlin 关键字，字段名用 alias + SerialName。 */
@Serializable
data class CardBinding(
    @SerialName("as") val alias: String = "", // 模板变量名（小写字母开头，a-z0-9_）
    val entity: String = "", // HA 实体 id，形如 sensor.living_room_temp
    val unit: String = "", // 单位后缀（渲染时追加在数值后）
    val precision: Int = 0, // 小数位（0-6）
    val map: Map<String, String> = emptyMap(), // 状态值 → 展示文案（on=开）
)

/** 饼图扇区：标签 = 数值。 */
@Serializable
data class PieSegment(
    val label: String = "",
    val value: Double = 0.0,
    val tone: String = "neutral",
)

/** 卡片内容节点（11 种：value/label/bar/icon/chip/toggle/button/list/sparkline/gauge/pie）。 */
@Serializable
data class CardNode(
    val t: String = "value", // 节点类型
    val text: String = "", // 文本 / 模板（{{变量}}）
    val value: String = "", // 数据来源（bar / gauge）
    val style: String = "md", // hero / lg / md / sm
    val tone: String = "neutral", // neutral / primary / ok / warn / err / info
    val min: Double = 0.0, // bar / gauge 量程下限
    val max: Double = 100.0, // bar / gauge 量程上限
    val items: List<String> = emptyList(), // list 项
    val points: List<Double> = emptyList(), // sparkline 序列
    val segments: List<PieSegment> = emptyList(), // pie 扇区
    @SerialName("when") val whenExpr: String = "", // 显示条件，须以 {{ 开头
    val svc: String = "", // 交互动作：HA 服务（与 link 互斥）
    val link: String = "", // 交互动作：跳转路由（与 svc 互斥）
)

/** 卡片动作：on = click / longpress / double，svc 与 link 互斥。 */
@Serializable
data class CardAction(
    val on: String = "click",
    val svc: String = "",
    val link: String = "",
)

/**
 * 遥控器按键：每键独立绑定一个 HA 实体与触发服务。
 * - [service]：HA 服务名（press / toggle / turn_on / turn_off / send_command /
 *   volume_up / volume_down / brightness_up / brightness_down / select / home / back / …），
 *   也可写全限定 `domain.service`。
 * - [command]：send_command 时下发的命令名（写入 service_data.command）。
 * - [data]：附加服务参数（键值对，透传到 service_data）。
 */
@Serializable
data class RemoteKey(
    val key: String = "",
    val label: String = "",
    val entity: String = "",
    val service: String = "press",
    val command: String = "",
    val data: Map<String, String> = emptyMap(),
)

/** 原生卡片。 */
@Serializable
data class NativeCard(
    val id: String = "",
    val type: String = "native",
    val title: String = "未命名卡",
    val icon: String = "thermostat",
    val w: Int = 1, // 1-4 格
    val h: Int = 1, // 1-4 格
    val color: String = "primary",
    val bindings: List<CardBinding> = emptyList(), // 上限 4
    val nodes: List<CardNode> = emptyList(),
    val actions: List<CardAction> = emptyList(),
    val keys: List<RemoteKey> = emptyList(), // 遥控器卡片按键（type = remote）
)

/** 卡片页（多页布局）。 */
@Serializable
data class CardPage(
    val id: String = "",
    val name: String = "首页",
    val cards: List<NativeCard> = emptyList(),
)

/** 布局（对齐 app/src/utils/dashboard.js 的 schema v2：{version, pages:[{id,name,cards}]}）。 */
@Serializable
data class CardLayout(
    val version: Int = 2,
    val pages: List<CardPage> = emptyList(),
)

/** 元素类型中文名（原型 labels 表，检查/列表展示同源）。 */
val CARD_LABELS = mapOf(
    "value" to "数值",
    "label" to "文字",
    "bar" to "进度条",
    "icon" to "图标",
    "chip" to "标签",
    "toggle" to "开关",
    "button" to "按钮",
    "list" to "列表",
    "sparkline" to "趋势线",
    "gauge" to "仪表",
    "pie" to "饼图",
)

/** 卡片图标字形（原型 glyphs 表，未匹配回退 ◈）。 */
val CARD_GLYPHS = mapOf(
    "thermostat" to "°",
    "home" to "⌂",
    "light" to "✳",
    "water" to "◡",
    "plug" to "⌁",
    "remote" to "◫",
)

/** 强调色调（原型 TONES 表）。 */
val CARD_TONES = listOf("neutral", "primary", "ok", "warn", "err", "info")

/** 卡片归一化（对齐原型 normalizeCard）：补齐默认值、夹紧尺寸、数组化。 */
fun normalizeCard(card: NativeCard): NativeCard = card.copy(
    type = card.type.ifBlank { "native" },
    title = card.title.ifBlank { "未命名卡" },
    icon = card.icon.ifBlank { "thermostat" },
    color = card.color.ifBlank { "primary" },
    w = card.w.coerceIn(1, 4),
    h = card.h.coerceIn(1, 4),
    bindings = card.bindings,
    nodes = card.nodes,
    actions = card.actions,
    keys = card.keys,
)
