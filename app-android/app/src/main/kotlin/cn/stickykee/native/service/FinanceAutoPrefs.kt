package cn.stickykee.native.service

import android.content.Context
import cn.stickykee.native.common.storage.KeyValueStore

/**
 * 自动记账开关配置（存取在 KeyValueStore，与旧 APK SharedPreferences 同语义）。
 * 是否真正「通知使用权已授予」由系统 Settings.Secure 判断，此处只存用户开关。
 */
object FinanceAutoPrefs {
    private const val KEY_ENABLED = "finance_auto_enabled"
    private const val KEY_BASE_URL = "finance_auto_base_url"
    private const val KEY_TOKEN = "finance_auto_token"

    /** 自动记账开关是否打开。 */
    fun isEnabled(context: Context): Boolean =
        KeyValueStore(context).getBoolean(KEY_ENABLED, false)

    /** 设置自动记账开关。 */
    fun setEnabled(context: Context, enabled: Boolean) {
        KeyValueStore(context).putBoolean(KEY_ENABLED, enabled)
    }

    /** 保存服务器地址 + token（登录成功时同步）。 */
    fun configure(context: Context, baseUrl: String, token: String) {
        KeyValueStore(context).apply {
            putString(KEY_BASE_URL, baseUrl.trimEnd('/'))
            putString(KEY_TOKEN, token)
        }
    }

    /** 退出登录：清空开关与凭证（避免下一位用户看到上一位的待入账通知）。 */
    fun reset(context: Context) {
        KeyValueStore(context).apply {
            putBoolean(KEY_ENABLED, false)
            putString(KEY_BASE_URL, "")
            putString(KEY_TOKEN, "")
        }
    }

    /** 是否已配置好服务器地址 + token。 */
    fun isConfigured(context: Context): Boolean {
        val kv = KeyValueStore(context)
        val base = kv.getString(KEY_BASE_URL, "")
        val token = kv.getString(KEY_TOKEN, "")
        return base.isNotBlank() && token.isNotBlank()
    }
}
