package cn.stickykee.nativeapp.common.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 登录/注册请求凭据。对齐 handler.credentials。 */
@Serializable
data class Credentials(
    val username: String, // 用户名
    val password: String, // 密码
)

/** 登录/注册成功返回，也是本地登录态持久化载体。对齐 handler.issueSession 响应。 */
@Serializable
data class UserSession(
    val token: String, // 会话 token（30 天 TTL，无 refresh）
    val username: String, // 用户名
    @SerialName("is_admin") val isAdmin: Boolean, // 是否管理员
    @SerialName("finance_view") val financeView: Boolean? = null, // 记账查看权限
    @SerialName("finance_operate") val financeOperate: Boolean? = null, // 记账操作权限
    val avatar: String? = null, // 头像
    @SerialName("avatar_entities") val avatarEntities: List<String> = emptyList(), // 头像关联实体
)

/** GET /auth/me 返回（结构与 UserSession 相同但无 token）。 */
@Serializable
data class MeResponse(
    val username: String, // 用户名
    @SerialName("is_admin") val isAdmin: Boolean, // 是否管理员
    @SerialName("finance_view") val financeView: Boolean? = null, // 记账查看权限
    @SerialName("finance_operate") val financeOperate: Boolean? = null, // 记账操作权限
    val avatar: String? = null, // 头像
    @SerialName("avatar_entities") val avatarEntities: List<String> = emptyList(), // 头像关联实体
)

/** GET /auth/status 返回：是否已有用户（决定展示注册还是登录）。 */
@Serializable
data class AuthStatus(
    @SerialName("has_users") val hasUsers: Boolean, // 是否已注册
)

/** POST /auth/change-password 请求体。 */
@Serializable
data class ChangePassword(
    @SerialName("old_password") val oldPassword: String, // 旧密码
    @SerialName("new_password") val newPassword: String, // 新密码
)
