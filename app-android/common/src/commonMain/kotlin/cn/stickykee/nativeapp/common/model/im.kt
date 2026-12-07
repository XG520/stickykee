package cn.stickykee.nativeapp.common.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * 消息（对齐 server/internal/store/messages.go Message）。
 * 支持 text / image / device / share / audio 多种类型。
 */
@Serializable
data class Message(
    val id: Long, // 消息 ID
    val from: String, // 发送方用户名
    val to: String, // 接收方用户名
    val type: String, // 消息类型：text | image | device | share | audio
    val content: String, // text 消息文本（share 为空）
    val status: String, // share: '' | pending | accepted | declined；撤回：recalled
    val read: Boolean, // 是否已读
    @SerialName("created_at") val createdAt: String, // RFC3339 创建时间
    val device: JsonObject? = null, // device 类型动态对象 {entity_id,name,icon,...}
    val image: JsonObject? = null, // image 类型动态对象 {url,name}
    val audio: JsonObject? = null, // audio 类型动态对象 {url,name,duration}
    val targets: JsonArray? = null, // share 类型目标端数组（web/apk）
)

/**
 * 会话聚合视图（对齐 server/internal/store/messages.go Conversation）。
 */
@Serializable
data class Conversation(
    val user: String, // 对方用户名
    val unread: Int, // 未读数
    val pending: Int, // 待处理 share 数
    val last: Message, // 最后一条消息
    @SerialName("card_count") val cardCount: Int, // 最后一条为共享时统计的卡片数
)
