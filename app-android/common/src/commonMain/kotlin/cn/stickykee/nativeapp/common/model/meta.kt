package cn.stickykee.nativeapp.common.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 成功响应元信息（对齐 handler.meta.active_instance）。 */
@Serializable
data class Meta(
    @SerialName("active_instance") val activeInstance: Long? = null, // 当前激活实例 id
)

/** 统一成功响应包裹（对齐 handler.envelope 的 data+meta）。 */
@Serializable
data class ApiEnvelope<T>(
    val data: T? = null, // 业务数据
    val meta: Meta? = null, // 元信息
)

/** 错误体（对齐 handler.errBody）。 */
@Serializable
data class ErrBody(
    val code: String, // 错误码
    val message: String, // 错误消息
)

/** 统一错误响应（对齐 handler.envelope.error）。 */
@Serializable
data class ApiError(
    val error: ErrBody? = null, // 错误详情
)

private val stickykeeJson: Json by lazy {
    Json {
        ignoreUnknownKeys = true // 服务端字段演进，未知键忽略
        encodeDefaults = true // 默认值也序列化
        coerceInputValues = true // 类型不符时取默认值，避免解析崩溃
    }
}

/** 全局统一 Json 实例：忽略未知键、编码默认值、容错输入值。 */
val Json.Companion.stickykee: Json
    get() = stickykeeJson
