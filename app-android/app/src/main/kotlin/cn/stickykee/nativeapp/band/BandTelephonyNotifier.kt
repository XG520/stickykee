package cn.stickykee.nativeapp.band

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat

/**
 * 独立于状态栏通知的来电 / 短信提醒通道。
 *
 * 通知监听可能因为权限、厂商后台策略或“常驻通知”过滤而漏掉来电和短信；
 * 这里直接监听系统电话状态与短信广播，把联系人或号码 + 内容推送到手环。
 * 同时与 [cn.stickykee.nativeapp.service.BandNotificationService] 做短时间去重，
 * 避免同一通来电 / 同一条短信在通知中心出现两次。
 */
object BandTelephonyNotifier {

    internal const val UNKNOWN_CALLER = "未知号码"
    internal const val DEDUPE_WINDOW_MS = 8_000L
    internal const val GENERIC_GRACE_MS = 5_000L

    /** 系统电话 / 联系人应用（MIUI 与原生 Android 包名不同，一并覆盖）。 */
    internal val CALL_PACKAGES = setOf(
        "com.android.contacts",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.android.incallui",
        "com.samsung.android.dialer",
        "com.miui.contacts",
    )

    /** 系统短信应用。 */
    internal val SMS_PACKAGES = setOf(
        "com.android.mms",
        "com.android.messaging",
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
    )

    private val lock = Any()
    private var lastDialKey = ""
    private var lastDialAt = 0L
    private var lastSmsFingerprint = ""
    private var lastSmsAt = 0L
    private var lastDedicatedCallAt = 0L
    private var lastDedicatedSmsAt = 0L
    private var lastGenericCallAt = 0L
    private var lastGenericSmsAt = 0L
    private var callEpoch = 0L
    private var callActive = false

    /** 系统 PHONE_STATE 广播入口。 */
    fun handlePhoneState(context: Context, state: String?, rawNumber: String?) {
        val appContext = context.applicationContext
        if (state == TelephonyManager.EXTRA_STATE_RINGING) {
            handleIncomingCall(appContext, rawNumber)
        } else {
            // 挂断 / 接通后清空去重键，同一号码短时间再次来电也能正常提醒。
            val shouldDismiss = synchronized(lock) {
                callEpoch++
                lastDialKey = ""
                lastDialAt = 0L
                val wasActive = callActive
                callActive = false
                wasActive
            }
            if (shouldDismiss) MiBandRuntime.dismissIncomingCall(appContext)
        }
    }

    internal fun handleIncomingCall(context: Context, rawNumber: String?) {
        val appContext = context.applicationContext
        if (!MiBandStore.isEnabled(appContext) || !MiBandStore.callNotificationsEnabled(appContext)) return
        if (!hasPermission(appContext, Manifest.permission.READ_PHONE_STATE)) return

        val number = normalizeNumber(rawNumber)
        val key = number.ifBlank { UNKNOWN_CALLER }
        val now = System.currentTimeMillis()
        val myEpoch = synchronized(lock) {
            if (isDuplicateCall(key, now, lastDialKey, lastDialAt, DEDUPE_WINDOW_MS)) return
            if (shouldSkipDedicatedNotification(now, lastGenericCallAt, GENERIC_GRACE_MS)) return
            lastDialKey = key
            lastDialAt = now
            lastDedicatedCallAt = now
            callEpoch++
            callEpoch
        }

        val contact = lookupContactName(appContext, number)
        val title = contact ?: number.ifBlank { UNKNOWN_CALLER }
        val displayNumber = number.ifBlank { UNKNOWN_CALLER }
        val pushed = MiBandRuntime.pushIncomingCall(
            context = appContext,
            title = title,
            number = displayNumber,
            epochSec = now / 1000L,
        )
        if (!pushed) return
        val stillRinging = synchronized(lock) {
            if (callEpoch == myEpoch) {
                callActive = true
                true
            } else {
                false
            }
        }
        // 推送期间已经挂断：补发清除指令，避免手环残留来电界面。
        if (!stillRinging) MiBandRuntime.dismissIncomingCall(appContext)
    }

    internal fun handleSms(context: Context, sender: String?, body: String?) {
        val appContext = context.applicationContext
        if (!MiBandStore.isEnabled(appContext) || !MiBandStore.smsNotificationsEnabled(appContext)) return
        if (!hasPermission(appContext, Manifest.permission.RECEIVE_SMS)) return
        val message = body?.trim().orEmpty()
        if (message.isEmpty()) return

        val address = normalizeNumber(sender)
        val fingerprint = "$address|$message"
        val now = System.currentTimeMillis()
        synchronized(lock) {
            if (isDuplicateSms(fingerprint, now, lastSmsFingerprint, lastSmsAt, DEDUPE_WINDOW_MS)) return
            if (shouldSkipDedicatedNotification(now, lastGenericSmsAt, GENERIC_GRACE_MS)) return
            lastSmsFingerprint = fingerprint
            lastSmsAt = now
            lastDedicatedSmsAt = now
        }

        val contact = lookupContactName(appContext, address)
        val title = contact ?: address.ifBlank { UNKNOWN_CALLER }
        MiBandRuntime.pushPhoneNotification(
            context = appContext,
            packageName = defaultSmsPackage(appContext),
            appName = "短信",
            title = title,
            body = message,
            epochSec = now / 1000L,
        )
    }

    /** 通知监听转发前调用：若专用来电 / 短信通道刚刚推送过，则跳过，避免重复。 */
    fun shouldSkipGenericNotification(packageName: String, nowMs: Long): Boolean {
        synchronized(lock) {
            return shouldSkipGenericNotification(
                packageName = packageName,
                nowMs = nowMs,
                lastDedicatedCallAt = lastDedicatedCallAt,
                lastDedicatedSmsAt = lastDedicatedSmsAt,
                windowMs = DEDUPE_WINDOW_MS,
            )
        }
    }

    /** 通知监听真正推送了一条电话 / 短信通知时记录时间，供专用通道反向去重。 */
    fun noteGenericNotification(packageName: String, nowMs: Long) {
        synchronized(lock) {
            when (packageName) {
                in CALL_PACKAGES -> lastGenericCallAt = nowMs
                in SMS_PACKAGES -> lastGenericSmsAt = nowMs
            }
        }
    }

    // ---------- 纯函数（可单测） ----------

    internal fun normalizeNumber(raw: String?): String =
        raw.orEmpty().trim().filterNot { it.isWhitespace() || it == '-' || it == '(' || it == ')' }

    internal fun isDuplicateCall(
        key: String,
        nowMs: Long,
        lastKey: String,
        lastAtMs: Long,
        windowMs: Long,
    ): Boolean = key.isNotEmpty() && key == lastKey &&
        nowMs - lastAtMs in 0 until windowMs

    internal fun isDuplicateSms(
        fingerprint: String,
        nowMs: Long,
        lastFingerprint: String,
        lastAtMs: Long,
        windowMs: Long,
    ): Boolean = fingerprint.isNotEmpty() && fingerprint == lastFingerprint &&
        nowMs - lastAtMs in 0 until windowMs

    internal fun shouldSkipGenericNotification(
        packageName: String,
        nowMs: Long,
        lastDedicatedCallAt: Long,
        lastDedicatedSmsAt: Long,
        windowMs: Long = DEDUPE_WINDOW_MS,
    ): Boolean = when (packageName) {
        in CALL_PACKAGES -> isRecent(nowMs, lastDedicatedCallAt, windowMs)
        in SMS_PACKAGES -> isRecent(nowMs, lastDedicatedSmsAt, windowMs)
        else -> false
    }

    internal fun shouldSkipDedicatedNotification(
        nowMs: Long,
        lastGenericAt: Long,
        windowMs: Long = GENERIC_GRACE_MS,
    ): Boolean = isRecent(nowMs, lastGenericAt, windowMs)

    private fun isRecent(nowMs: Long, thenMs: Long, windowMs: Long): Boolean =
        thenMs > 0L && nowMs - thenMs in 0 until windowMs

    // ---------- 联系人 / 系统包名 ----------

    private fun hasPermission(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun lookupContactName(context: Context, number: String): String? {
        if (number.isBlank() || !hasPermission(context, Manifest.permission.READ_CONTACTS)) return null
        return runCatching {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(number),
            )
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.trim()?.takeIf { it.isNotEmpty() }
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private fun defaultSmsPackage(context: Context): String {
        val fromTelephony = runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull()
        return fromTelephony?.takeIf { it.isNotBlank() } ?: "com.android.mms"
    }
}