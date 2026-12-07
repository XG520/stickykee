package cn.stickykee.nativeapp.common.storage

import kotlinx.coroutines.flow.Flow

/**
 * 键值存储抽象：封装服务器地址簿、登录 token、偏好等本地持久化。
 * 平台无关逻辑在 commonMain；具体实现由 androidMain 的 expect 提供。
 *
 * 与旧 APK 不同：原生客户端使用**独立**的存储命名空间（DataStore preferences），
 * 不与 WebView 壳的 SharedPreferences（"stickykee"/"server_config"）共享数据，
 * 实现「另起炉灶」——本地地址簿/token 需在新客户端首次配置一次。
 */
interface KeyValueStore {

    /** 读取字符串；缺失返回 null。 */
    suspend fun getString(key: String): String?

    /** 写入字符串；空串等价于删除。 */
    suspend fun putString(key: String, value: String)

    /** 删除单个键。 */
    suspend fun remove(key: String)

    /** 清空全部键值（登出/重置时调用）。 */
    suspend fun clear()

    /** 键值变化流（供 UI 观察登录态/地址变化）。 */
    fun observe(): Flow<Map<String, String>>
}
