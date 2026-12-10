package cn.stickykee.nativeapp.common.api

import io.ktor.http.HttpMethod
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * 用户管理端点（管理员，/users 路由族）。与 Web 端 SettingsView 用户管理标签对齐：
 * 列表 / 创建 / 编辑（改密、管理员开关）/ 删除 / 地图 Key 策略 / 记账权限 / 个人 HA Token。
 */
class UserApi(private val api: ApiClient) {

    /** 一条用户记录（GET /users 返回）。 */
    data class User(
        val id: Long,
        val username: String,
        val isAdmin: Boolean,
        val createdAt: String,
        val mapUseAdmin: Boolean,
        val hasHaToken: Boolean,
        val financeView: Boolean,
        val financeOperate: Boolean,
    )

    suspend fun list(): List<User> {
        val arr = api.getJson("users").jsonArray
        return arr.mapNotNull { el ->
            val o = (el as? JsonObject) ?: return@mapNotNull null
            User(
                id = o.long("id") ?: 0L,
                username = o.str("username") ?: return@mapNotNull null,
                isAdmin = o.bool("is_admin"),
                createdAt = o.str("created_at").orEmpty(),
                mapUseAdmin = o.bool("map_use_admin"),
                hasHaToken = o.bool("has_ha_token"),
                financeView = o.bool("finance_view"),
                financeOperate = o.bool("finance_operate"),
            )
        }
    }

    /** 创建用户。 */
    suspend fun create(username: String, password: String, isAdmin: Boolean) {
        api.postJson("users", buildJsonObject {
            put("username", username)
            put("password", password)
            put("is_admin", isAdmin)
        })
    }

    /** 编辑用户：password 传 null 表示不改；isAdmin 传 null 表示不动。 */
    suspend fun update(username: String, password: String?, isAdmin: Boolean?) {
        api.putJson("users/$username", buildJsonObject {
            if (password != null) put("password", password)
            if (isAdmin != null) put("is_admin", isAdmin)
        })
    }

    /** 删除用户（不能删除自己，服务端校验）。 */
    suspend fun delete(username: String) {
        api.exec(HttpMethod.Delete, "users/$username")
    }

    /** 地图 Key 策略：true=用管理员全局 Key，false=用本人 Key。 */
    suspend fun setMapPolicy(username: String, useAdmin: Boolean) {
        api.putJson("users/$username/map", buildJsonObject { put("use_admin", useAdmin) })
    }

    /** 记账权限：view=查看，operate=操作。 */
    suspend fun setFinancePerm(username: String, view: Boolean, operate: Boolean) {
        api.putJson("users/$username/finance", buildJsonObject {
            put("view", view)
            put("operate", operate)
        })
    }

    /** 写某用户的 HA 个人 Token（空串清除并禁用）。 */
    suspend fun setHaToken(username: String, token: String) {
        api.putJson("users/$username/ha", buildJsonObject { put("token", token) })
    }

    private fun JsonObject.str(k: String): String? =
        (this[k] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.contentOrNull

    private fun JsonObject.long(k: String): Long? = str(k)?.toLongOrNull()

    private fun JsonObject.bool(k: String): Boolean {
        val p = this[k] as? JsonPrimitive ?: return false
        return if (p.isString) p.content == "true" else p.booleanOrNull ?: false
    }
}
