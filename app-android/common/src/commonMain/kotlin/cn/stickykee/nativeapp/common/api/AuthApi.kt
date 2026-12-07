package cn.stickykee.nativeapp.common.api

import cn.stickykee.nativeapp.common.model.AuthStatus
import cn.stickykee.nativeapp.common.model.ChangePassword
import cn.stickykee.nativeapp.common.model.Credentials
import cn.stickykee.nativeapp.common.model.MeResponse
import cn.stickykee.nativeapp.common.model.UserSession

/** 认证相关接口（/api/v1/auth/*）。 */
class AuthApi(private val api: ApiClient) {

    /** 查询当前是否已有用户（决定展示注册还是登录）。 */
    suspend fun status(): AuthStatus = api.get("/api/v1/auth/status")

    /** 登录：成功返回含 token 的用户会话。 */
    suspend fun login(username: String, password: String): UserSession =
        api.post("/api/v1/auth/login", Credentials(username, password))

    /** 注册（仅无用户时可注册）。 */
    suspend fun register(username: String, password: String): UserSession =
        api.post("/api/v1/auth/register", Credentials(username, password))

    /** 当前登录用户信息（用于启动时校验 token 有效性）。 */
    suspend fun me(): MeResponse = api.get("/api/v1/auth/me")

    /** 退出登录（服务端删除会话 token）。返回值忽略，仅保证请求完成。 */
    suspend fun logout() {
        // 服务端返回 {data: {ok: true}}；用 Map 接收即可，反序列化对未知字段宽松。
        runCatching { api.post<Map<String, String>>("/api/v1/auth/logout") }
            // 失败不抛错：登出失败不阻塞本地清理，登录态由本地 clearSession 兜底。
    }

    /** 修改密码（旧密码校验通过后重发新会话）。 */
    suspend fun changePassword(oldPassword: String, newPassword: String): UserSession =
        api.post(
            "/api/v1/auth/change-password",
            ChangePassword(oldPassword, newPassword),
        )
}
