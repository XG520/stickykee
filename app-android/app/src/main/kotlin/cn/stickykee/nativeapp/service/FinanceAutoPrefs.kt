package cn.stickykee.nativeapp.service

import android.content.Context

/**
 * 自动记账开关与凭证（存 [NativePrefs]，供后台监听/上传线程同步读取）。
 * 是否真正「通知使用权已授予」由系统 Settings.Secure 判断，此处只存用户开关。
 */
object FinanceAutoPrefs {

    fun isEnabled(context: Context): Boolean =
        NativePrefs.isFinanceAutoEnabled(context)

    fun setEnabled(context: Context, enabled: Boolean) {
        NativePrefs.setFinanceAutoEnabled(context, enabled)
    }

    /** 登录成功时同步服务器地址 + token。 */
    fun configure(context: Context, baseUrl: String, token: String) {
        NativePrefs.configure(context, baseUrl, token)
    }

    /** 退出登录：清空开关与凭证。 */
    fun reset(context: Context) {
        NativePrefs.reset(context)
    }

    fun isConfigured(context: Context): Boolean =
        NativePrefs.baseUrl(context).isNotBlank() && NativePrefs.token(context).isNotBlank()
}
