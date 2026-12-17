package cn.stickykee.nativeapp.service

import android.content.Context

/**
 * 系统服务侧轻量同步存储（SharedPreferences）。
 *
 * 为什么要单独一套：自动记账监听（NotificationListenerService）与上传队列运行在
 * 无 Activity 的后台线程，不能安全调用 DataStore 的 suspend API。这里只存
 * 「开关 + 服务器地址 + token」三个服务必需字段，登录成功后由 UI 层同步进来。
 */
object NativePrefs {
    private const val FILE = "stickykee_native_service"
    private const val KEY_ENABLED = "finance_auto_enabled"
    private const val KEY_BASE_URL = "finance_auto_base_url"
    private const val KEY_TOKEN = "finance_auto_token"
    private const val KEY_IM_DND = "hc_im_dnd"
    private const val KEY_CALL_RINGTONE = "call_ringtone_uri"
    private const val KEY_STOCK_REMINDER_ON = "hc_stock_reminder_on"
    private const val KEY_STOCK_REMINDER_TIME = "hc_stock_reminder_time"
    private const val KEY_STOCK_REMINDER_SUMMARY = "hc_stock_reminder_summary"

    // 传感器上下文（SensorContextStore）与后台上传共用同一个 SharedPreferences：
    // 两者都跑在无协程的后台线程，必须用同步读写。
    internal fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    // ---------- 自动记账开关 ----------

    fun isFinanceAutoEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false)

    fun setFinanceAutoEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    // ---------- 凭证 ----------

    fun baseUrl(context: Context): String = prefs(context).getString(KEY_BASE_URL, "").orEmpty()

    fun token(context: Context): String = prefs(context).getString(KEY_TOKEN, "").orEmpty()

    /** 登录成功后同步服务器地址与 token（自动记账后台上传使用）。 */
    fun configure(context: Context, baseUrl: String, token: String) {
        prefs(context).edit()
            .putString(KEY_BASE_URL, baseUrl.trimEnd('/'))
            .putString(KEY_TOKEN, token)
            .apply()
    }

    /** 退出登录：清空凭证与开关，避免下一位用户看到上一位的待入账通知。 */
    fun reset(context: Context) {
        prefs(context).edit()
            .putBoolean(KEY_ENABLED, false)
            .putString(KEY_BASE_URL, "")
            .putString(KEY_TOKEN, "")
            .apply()
    }

    // ---------- 消息免打扰（本机开关，对齐 Web 端 hc_im_dnd） ----------

    /** 开启后新消息通知走静默渠道（不响不震，仍显示）。 */
    fun isImDnd(context: Context): Boolean = prefs(context).getBoolean(KEY_IM_DND, false)

    fun setImDnd(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_IM_DND, enabled).apply()
    }

    // ---------- 通话铃声（对齐 Web 端铃声选择，存本机 URI） ----------

    /** 自定义来电铃声 content:// URI；空串 = 系统默认铃声。 */
    fun callRingtoneUri(context: Context): String =
        prefs(context).getString(KEY_CALL_RINGTONE, "").orEmpty()

    fun setCallRingtoneUri(context: Context, uri: String) {
        prefs(context).edit().putString(KEY_CALL_RINGTONE, uri).apply()
    }

    // ---------- 每日库存提醒（对齐 Web 端 hc_stock_reminder，Receiver 无协程必须同步读写） ----------

    fun isStockReminderEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_STOCK_REMINDER_ON, false)

    fun setStockReminderEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_STOCK_REMINDER_ON, enabled).apply()
    }

    /** 提醒时刻，格式 HH:mm（默认 09:00）。 */
    fun stockReminderTime(context: Context): String =
        prefs(context).getString(KEY_STOCK_REMINDER_TIME, "09:00").orEmpty()

    fun setStockReminderTime(context: Context, time: String) {
        prefs(context).edit().putString(KEY_STOCK_REMINDER_TIME, time).apply()
    }

    /** 摘要在库存页每次刷新时写入：提醒正文即「最近一次打开库存页」时的临期/补货情况。 */
    fun stockReminderSummary(context: Context): String =
        prefs(context).getString(KEY_STOCK_REMINDER_SUMMARY, "").orEmpty()

    fun setStockReminderSummary(context: Context, summary: String) {
        prefs(context).edit().putString(KEY_STOCK_REMINDER_SUMMARY, summary).apply()
    }

    // ---------- 通知总控（按类型开关 + 免打扰时段） ----------

    /** 通知类型：消息 / 库存 / 账单到期 / 预算 / 应用更新 */
    object NotifyType {
        const val MESSAGE = "message"
        const val STOCK = "stock"
        const val BILL = "bill"
        const val BUDGET = "budget"
        const val UPDATE = "update"
    }

    private fun notifyKey(type: String) = "hc_notify_on_$type"

    private fun notifyDefault(type: String): Boolean = when (type) {
        // 库存提醒默认关（旧的每日提醒开关默认就是关），其余默认开
        NotifyType.STOCK -> false
        else -> true
    }

    /** 某类通知是否开启；库存类型直接复用旧的每日提醒开关，避免两处状态打架。 */
    fun isNotifyEnabled(context: Context, type: String): Boolean {
        if (type == NotifyType.STOCK) return isStockReminderEnabled(context)
        return prefs(context).getBoolean(notifyKey(type), notifyDefault(type))
    }

    fun setNotifyEnabled(context: Context, type: String, enabled: Boolean) {
        if (type == NotifyType.STOCK) {
            setStockReminderEnabled(context, enabled)
            return
        }
        prefs(context).edit().putBoolean(notifyKey(type), enabled).apply()
    }

    /** 各类定时提醒的触发时刻（HH:mm）。 */
    fun notifyTime(context: Context, type: String): String = when (type) {
        NotifyType.STOCK -> stockReminderTime(context)
        NotifyType.BILL -> prefs(context).getString("hc_notify_time_bill", "09:00").orEmpty()
        NotifyType.BUDGET -> prefs(context).getString("hc_notify_time_budget", "20:30").orEmpty()
        else -> "09:00"
    }

    fun setNotifyTime(context: Context, type: String, time: String) {
        when (type) {
            NotifyType.STOCK -> setStockReminderTime(context, time)
            NotifyType.BILL -> prefs(context).edit().putString("hc_notify_time_bill", time).apply()
            NotifyType.BUDGET -> prefs(context).edit().putString("hc_notify_time_budget", time).apply()
        }
    }

    // 免打扰时段：时段内不弹「库存 / 账单 / 预算」这类可延后的提醒；消息按自己的免打扰开关处理
    fun isDndWindowEnabled(context: Context): Boolean =
        prefs(context).getBoolean("hc_notify_dnd_on", false)

    fun setDndWindowEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("hc_notify_dnd_on", enabled).apply()
    }

    fun dndStart(context: Context): String =
        prefs(context).getString("hc_notify_dnd_start", "22:30").orEmpty()

    fun setDndStart(context: Context, time: String) {
        prefs(context).edit().putString("hc_notify_dnd_start", time).apply()
    }

    fun dndEnd(context: Context): String =
        prefs(context).getString("hc_notify_dnd_end", "08:00").orEmpty()

    fun setDndEnd(context: Context, time: String) {
        prefs(context).edit().putString("hc_notify_dnd_end", time).apply()
    }

    /** 摘要缓存：Receivers 跑在没有协程的后台上下文，只能读这里写好的正文。 */
    fun billReminderSummary(context: Context): String =
        prefs(context).getString("hc_notify_bill_summary", "").orEmpty()

    fun setBillReminderSummary(context: Context, summary: String) {
        prefs(context).edit().putString("hc_notify_bill_summary", summary).apply()
    }

    fun budgetReminderSummary(context: Context): String =
        prefs(context).getString("hc_notify_budget_summary", "").orEmpty()

    fun setBudgetReminderSummary(context: Context, summary: String) {
        prefs(context).edit().putString("hc_notify_budget_summary", summary).apply()
    }

    // ---------- 后台实时会话（超级岛 / 来电唤醒 / 消息通知） ----------

    private const val KEY_USERNAME = "hc_session_username"
    private const val KEY_INSTANCE_ID = "hc_session_instance"
    private const val KEY_DEVICE_ID = "hc_session_device"
    private const val KEY_LAST_IM_NOTIFY = "hc_last_im_notify_msg"

    fun username(context: Context): String = prefs(context).getString(KEY_USERNAME, "").orEmpty()

    fun instanceId(context: Context): Long = prefs(context).getLong(KEY_INSTANCE_ID, 0L)

    fun deviceId(context: Context): String = prefs(context).getString(KEY_DEVICE_ID, "").orEmpty()

    /** 登录 / 实例解析完成后落盘后台会话元数据（服务端地址与 token 走 [configure]）。 */
    fun setSessionMeta(context: Context, username: String, instanceId: Long, deviceId: String) {
        prefs(context).edit()
            .putString(KEY_USERNAME, username)
            .putLong(KEY_INSTANCE_ID, instanceId)
            .putString(KEY_DEVICE_ID, deviceId)
            .apply()
    }

    /** 退出登录：清会话元数据，保留同文件里的其它本机偏好（铃声、免打扰等）。 */
    fun clearSession(context: Context) {
        prefs(context).edit()
            .putString(KEY_BASE_URL, "")
            .putString(KEY_TOKEN, "")
            .putString(KEY_USERNAME, "")
            .putLong(KEY_INSTANCE_ID, 0L)
            .putString(KEY_DEVICE_ID, "")
            .putLong(KEY_LAST_IM_NOTIFY, 0L)
            .apply()
    }

    fun lastImNotifyMessageId(context: Context): Long =
        prefs(context).getLong(KEY_LAST_IM_NOTIFY, 0L)

    fun setLastImNotifyMessageId(context: Context, id: Long) {
        prefs(context).edit().putLong(KEY_LAST_IM_NOTIFY, id).apply()
    }

    /** 后台实时服务是否有可用登录态。 */
    fun hasSession(context: Context): Boolean =
        baseUrl(context).isNotBlank() && token(context).isNotBlank() && username(context).isNotBlank()
}
