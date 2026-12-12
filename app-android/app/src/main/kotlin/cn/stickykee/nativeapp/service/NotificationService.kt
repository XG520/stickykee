package cn.stickykee.nativeapp.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import cn.stickykee.nativeapp.MainActivity
import org.json.JSONObject

/**
 * IM 消息 / 来电通知 + 小米超级岛（移植旧壳 NativeBridge.showNotification2 与 MiIsland）。
 *
 * 岛的机制：在原通知 extras 里附加 miui.focus.param JSON。非小米 ROM / 未开焦点通知权限时
 * 系统忽略该参数，通知退化为普通通知，因此附加无副作用。
 */
object NotificationService {

    private const val CHANNEL_IM = "stickykee_native_im"
    private const val CHANNEL_IM_DND = "stickykee_native_im_dnd"
    private const val CHANNEL_CALL = "stickykee_native_call"
    private const val CHANNEL_STOCK = "stickykee_native_stock"

    private const val MSG_NOTIFICATION_ID = 20301
    private const val CALL_NOTIFICATION_ID = 20302
    private const val STOCK_NOTIFICATION_ID = 20303

    fun showMessage(context: Context, title: String, body: String, silent: Boolean = false) {
        if (!hasPostNotificationPermission(context)) return

        ensureChannels(context)

        val builder = NotificationCompat.Builder(context, if (silent) CHANNEL_IM_DND else CHANNEL_IM)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(title.ifBlank { "新消息" })
            .setContentText(body)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(if (silent) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(launchIntent(context))

        val notification = builder.build()
        // 免打扰消息不上岛（尊重用户「只显示不提醒」的意图）
        if (!silent && MiIsland.supported(context) && MiIsland.hasFocusPermission(context)) {
            MiIsland.attachMessage(notification, title, body)
        }

        manager(context).notify(MSG_NOTIFICATION_ID, notification)
    }

    fun showCall(context: Context, title: String, body: String) {
        if (!hasPostNotificationPermission(context)) return

        ensureChannels(context)

        val notification = NotificationCompat.Builder(context, CHANNEL_CALL)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(title.ifBlank { "语音通话" })
            .setContentText(body)
            .setOngoing(true)
            .setAutoCancel(false)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(launchIntent(context))
            .build()

        if (MiIsland.supported(context) && MiIsland.hasFocusPermission(context)) {
            MiIsland.attachCall(notification, title, body)
        }

        manager(context).notify(CALL_NOTIFICATION_ID, notification)
    }

    fun cancelCall(context: Context) {
        manager(context).cancel(CALL_NOTIFICATION_ID)
    }

    /**
     * 每日库存提醒（对齐 Web stockReminder）：后台定时触发，正文是最近一次打开库存页时
     * 保存的摘要（临期 / 已过期 / 需补货）。数据由 StockReminderReceiver 从 NativePrefs 读取。
     */
    fun showStockReminder(context: Context, body: String) {
        if (!hasPostNotificationPermission(context)) return

        ensureChannels(context)

        val text = body.ifBlank { "打开库存页查看临期与补货提醒" }
        manager(context).notify(
            STOCK_NOTIFICATION_ID,
            NotificationCompat.Builder(context, CHANNEL_STOCK)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("库存提醒")
                .setContentText(text)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(launchIntent(context, STOCK_NOTIFICATION_ID))
                .build(),
        )
    }

    // ---------- 内部 ----------

    private fun manager(context: Context): NotificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun hasPostNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    private fun launchIntent(context: Context, requestCode: Int = MSG_NOTIFICATION_ID): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun ensureChannels(context: Context) {
        val nm = manager(context)

        // 普通消息渠道：声音被关 / 重要性被降 / 震动被关时删除重建（渠道创建后配置不可改）
        val existing = nm.getNotificationChannel(CHANNEL_IM)
        if (existing != null) {
            val needsRebuild = existing.importance < NotificationManager.IMPORTANCE_HIGH ||
                existing.sound == null ||
                !existing.shouldVibrate()
            if (needsRebuild) nm.deleteNotificationChannel(CHANNEL_IM)
        }
        if (nm.getNotificationChannel(CHANNEL_IM) == null) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_IM, "消息通知", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "收到新消息时通知"
                    setSound(Settings.System.DEFAULT_NOTIFICATION_URI, attrs)
                    vibrationPattern = longArrayOf(0, 350, 250, 350)
                    enableVibration(true)
                },
            )
        }

        if (nm.getNotificationChannel(CHANNEL_IM_DND) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_IM_DND,
                    "消息通知（免打扰）",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "免打扰开启时新消息只显示不提醒"
                    setSound(null, null)
                    enableVibration(false)
                },
            )
        }

        if (nm.getNotificationChannel(CHANNEL_CALL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_CALL, "语音通话", NotificationManager.IMPORTANCE_HIGH),
            )
        }

        if (nm.getNotificationChannel(CHANNEL_STOCK) == null) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_STOCK, "库存提醒", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "每日库存临期与补货提醒"
                    setSound(Settings.System.DEFAULT_NOTIFICATION_URI, attrs)
                    enableVibration(true)
                },
            )
        }
    }

    /** 小米超级岛参数附加（移植自旧壳 MiIsland.java，JSON 结构必须完全一致）。 */
    private object MiIsland {

        private var supportedCache: Boolean? = null

        fun supported(ctx: Context): Boolean {
            supportedCache?.let { return it }
            var ok = false
            try {
                val cls = Class.forName("android.os.SystemProperties")
                val m = cls.getDeclaredMethod("getBoolean", String::class.java, Boolean::class.javaPrimitiveType)
                ok = m.invoke(null, "persist.sys.feature.island", false) == true
            } catch (_: Throwable) {
            }
            if (!ok) {
                ok = try {
                    Settings.System.getInt(ctx.contentResolver, "notification_focus_protocol", 0) >= 1
                } catch (_: Throwable) {
                    false
                }
            }
            supportedCache = ok
            return ok
        }

        fun hasFocusPermission(ctx: Context): Boolean = try {
            val extras = Bundle().apply { putString("package", ctx.packageName) }
            val b = ctx.contentResolver.call(
                Uri.parse("content://miui.statusbar.notification.public"),
                "canShowFocus",
                null,
                extras,
            )
            b?.getBoolean("canShowFocus", false) ?: false
        } catch (_: Throwable) {
            false
        }

        fun attachMessage(n: Notification, title: String, body: String) =
            attach(n, title, body, "message", 1, false, false)

        fun attachCall(n: Notification, title: String, body: String) =
            attach(n, title, body, "call", 2, true, true)

        private fun attach(
            n: Notification,
            title: String,
            body: String,
            business: String,
            islandProperty: Int,
            updatable: Boolean,
            enableFloat: Boolean,
        ) {
            try {
                val t = trim(if (title.isBlank()) "通知" else title, 24)
                val c = trim(body, 40)

                val textInfo = JSONObject().apply {
                    put("title", t)
                    put("content", c)
                    put("useHighLight", false)
                }
                val left = JSONObject().apply {
                    put("type", 0)
                    put("textInfo", textInfo)
                }
                val big = JSONObject().apply { put("imageTextInfoLeft", left) }
                val small = JSONObject().apply { put("textInfo", textInfo) }

                val island = JSONObject().apply {
                    put("islandProperty", islandProperty)
                    put("islandTimeout", 60)
                    put("bigIslandArea", big)
                    put("smallIslandArea", small)
                }
                val base = JSONObject().apply {
                    put("title", t)
                    put("content", c)
                    put("type", 2)
                }
                val v2 = JSONObject().apply {
                    put("protocol", 1)
                    put("business", business)
                    put("islandFirstFloat", true)
                    put("enableFloat", enableFloat)
                    put("updatable", updatable)
                    put("timeout", 10)
                    put("ticker", t)
                    put("aodTitle", t)
                    put("param_island", island)
                    put("baseInfo", base)
                }
                val root = JSONObject().apply { put("param_v2", v2) }

                n.extras.putString("miui.focus.param", root.toString())
            } catch (_: Throwable) {
                // JSON 构建失败：保持普通通知
            }
        }

        private fun trim(s: String, max: Int): String =
            if (s.length > max) s.substring(0, max) + "…" else s
    }
}
