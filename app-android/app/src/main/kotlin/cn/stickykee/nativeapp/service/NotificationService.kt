package cn.stickykee.nativeapp.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import cn.stickykee.nativeapp.MainActivity
import cn.stickykee.nativeapp.call.IncomingCallActivity
import cn.stickykee.nativeapp.ring.PhoneRingActivity
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * IM 消息 / 来电通知 + 小米超级岛（对应 Web 端 showNotification2 桥接口）。
 *
 * 岛的机制：在原通知 extras 里附加 miui.focus.param JSON。非小米 ROM / 未开焦点通知权限时
 * 系统忽略该参数，通知退化为普通通知，因此附加无副作用。
 */
object NotificationService {

    private const val CHANNEL_IM = "stickykee_native_im"
    private const val CHANNEL_IM_DND = "stickykee_native_im_dnd"
    private const val CHANNEL_CALL = "stickykee_native_call"
    private const val CHANNEL_CALL_INCOMING = "stickykee_native_call_incoming"
    private const val CHANNEL_STOCK = "stickykee_native_stock"
    private const val CHANNEL_MARKET = "stickykee_native_market"
    private const val CHANNEL_BILL = "stickykee_native_bill"
    private const val CHANNEL_BUDGET = "stickykee_native_budget"
    private const val CHANNEL_SYSTEM = "stickykee_native_system"
    private const val CHANNEL_PHONE_RING = "stickykee_phone_ring"

    private const val MSG_NOTIFICATION_ID = 20301
    const val CALL_NOTIFICATION_ID = 20302
    private const val STOCK_NOTIFICATION_ID = 20303
    private const val BILL_NOTIFICATION_ID = 20304
    private const val BUDGET_NOTIFICATION_ID = 20305
    private const val SYSTEM_NOTIFICATION_ID = 20306
    private const val PHONE_RING_NOTIFICATION_ID = 20307
    private const val MARKET_NOTIFICATION_ID = 20308

    fun showMessage(context: Context, title: String, body: String, silent: Boolean = false) {
        if (!hasPostNotificationPermission(context)) return
        if (!NativePrefs.isNotifyEnabled(context, NativePrefs.NotifyType.MESSAGE)) return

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

        val notification = buildCallBanner(context, title, body)

        if (MiIsland.supported(context) && MiIsland.hasFocusPermission(context)) {
            MiIsland.attachCall(notification, title, body)
        }

        manager(context).notify(CALL_NOTIFICATION_ID, notification)
    }

    /** Web 来电横幅：保持常驻气泡 + 超级岛，不带全屏唤醒（由原生通话通道负责）。 */
    fun buildCallBanner(context: Context, title: String, body: String): Notification =
        NotificationCompat.Builder(context, CHANNEL_CALL)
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

    fun cancelCall(context: Context) {
        manager(context).cancel(CALL_NOTIFICATION_ID)
    }

    /** 查找手机响铃常驻通知：悬浮卡片兜底，通知栏可直接停止或打开停止页。 */
    fun showPhoneRing(context: Context) {
        if (!hasPostNotificationPermission(context)) return
        ensureChannels(context)

        val stopPi = PendingIntent.getBroadcast(
            context,
            203070,
            Intent(context, PhoneRingActionReceiver::class.java)
                .setAction(ACTION_PHONE_RING_STOP)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val fullScreen = PendingIntent.getActivity(
            context,
            203071,
            Intent(context, PhoneRingActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_PHONE_RING)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentTitle("查找手机")
            .setContentText("手机正在响铃")
            .setOngoing(true)
            .setAutoCancel(false)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setContentIntent(fullScreen)
            .setFullScreenIntent(fullScreen, true)
            .addAction(0, "停止响铃", stopPi)
            .build()
        if (MiIsland.supported(context) && MiIsland.hasFocusPermission(context)) {
            val stopAction = Notification.Action.Builder(
                Icon.createWithResource(context, android.R.drawable.ic_menu_close_clear_cancel),
                "停止响铃",
                stopPi,
            ).build()
            MiIsland.attachRing(
                notification,
                "查找手机",
                "手机正在响铃",
                mapOf("miui.focus.action_ring_stop" to stopAction),
                "miui.focus.action_ring_stop",
            )
        }
        manager(context).notify(PHONE_RING_NOTIFICATION_ID, notification)
    }

    fun cancelPhoneRing(context: Context) {
        manager(context).cancel(PHONE_RING_NOTIFICATION_ID)
    }

    // ---------- 原生语音来电：超级岛 + 全屏唤醒 + 通知栏接听/拒接 ----------

    const val ACTION_CALL_ACCEPT = "cn.stickykee.nativeapp.action.CALL_ACCEPT"
    const val ACTION_CALL_REJECT = "cn.stickykee.nativeapp.action.CALL_REJECT"
    const val ACTION_CALL_HANGUP = "cn.stickykee.nativeapp.action.CALL_HANGUP"
    const val ACTION_PHONE_RING_STOP = "cn.stickykee.nativeapp.action.PHONE_RING_STOP"

    /**
     * 来电通知：CATEGORY_CALL + 全屏 Intent（锁屏/息屏唤醒到来电页）+ 接听/拒接动作 + 小米超级岛来电样式。
     * 通知渠道单独使用静音高优先级渠道：铃声与震动由 CallManager 自定义铃声统一负责，避免双响。
     */
    fun buildIncomingCall(context: Context, caller: String, body: String = "邀请你进行语音通话"): Notification {
        ensureChannels(context)
        val acceptPi = actionBroadcast(context, ACTION_CALL_ACCEPT, 203021)
        val rejectPi = actionBroadcast(context, ACTION_CALL_REJECT, 203022)
        val fullScreen = PendingIntent.getActivity(
            context,
            203020,
            Intent(context, IncomingCallActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("caller", caller)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_CALL_INCOMING)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(caller.ifBlank { "语音来电" })
            .setContentText(body)
            .setOngoing(true)
            .setAutoCancel(false)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(fullScreen)
            .setFullScreenIntent(fullScreen, true)
            .addAction(0, "接听", acceptPi)
            .addAction(0, "拒绝", rejectPi)
            .build()
        if (MiIsland.supported(context) && MiIsland.hasFocusPermission(context)) {
            val acceptAction = Notification.Action.Builder(
                Icon.createWithResource(context, android.R.drawable.stat_sys_phone_call),
                "接听",
                acceptPi,
            ).build()
            val rejectAction = Notification.Action.Builder(
                Icon.createWithResource(context, android.R.drawable.ic_menu_close_clear_cancel),
                "拒绝",
                rejectPi,
            ).build()
            MiIsland.attachCall(
                notification,
                caller.ifBlank { "语音来电" },
                body,
                mapOf("miui.focus.action_accept" to acceptAction, "miui.focus.action_reject" to rejectAction),
                "miui.focus.action_accept",
            )
        }
        return notification
    }

    /** 通话中常驻通知（从通知栏点击返回通话界面，可挂断）。 */
    fun buildOngoingCall(context: Context, title: String, body: String): Notification {
        ensureChannels(context)
        val hangupPi = actionBroadcast(context, ACTION_CALL_HANGUP, 203023)
        val notification = NotificationCompat.Builder(context, CHANNEL_CALL)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentTitle(title.ifBlank { "语音通话中" })
            .setContentText(body)
            .setOngoing(true)
            .setAutoCancel(false)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(launchIntent(context, 203024))
            .addAction(0, "挂断", hangupPi)
            .build()
        if (MiIsland.supported(context) && MiIsland.hasFocusPermission(context)) {
            val hangupAction = Notification.Action.Builder(
                Icon.createWithResource(context, android.R.drawable.ic_menu_close_clear_cancel),
                "挂断",
                hangupPi,
            ).build()
            MiIsland.attachCall(
                notification,
                title.ifBlank { "语音通话中" },
                body,
                mapOf("miui.focus.action_hangup" to hangupAction),
                "miui.focus.action_hangup",
            )
        }
        return notification
    }

    private fun actionBroadcast(context: Context, action: String, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, CallActionReceiver::class.java)
                .setAction(action)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    // ---------- 超级岛 / 全屏来电 / 悬浮窗权限状态 ----------

    fun islandSupported(context: Context): Boolean = MiIsland.supported(context)

    fun islandFocusVersion(context: Context): Int = MiIsland.focusProtocolVersion(context)

    fun islandPermissionGranted(context: Context): Boolean = MiIsland.hasFocusPermission(context)

    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun canUseFullScreenIntent(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching { manager(context).canUseFullScreenIntent() }.getOrDefault(false)
        } else true

    fun openAppNotificationSettings(context: Context) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
    }

    fun openOverlaySettings(context: Context) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
    }

    fun openFullScreenIntentSettings(context: Context) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                context.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            } else {
                openAppNotificationSettings(context)
            }
        }
    }

    /**
     * 每日库存提醒（对齐 Web stockReminder）：后台定时触发，正文是最近一次打开库存页时
     * 保存的摘要（临期 / 已过期 / 需补货）。数据由 StockReminderReceiver 从 NativePrefs 读取。
     */
    fun showStockReminder(context: Context, body: String) {
        if (!canRemind(context, NativePrefs.NotifyType.STOCK)) return

        ensureChannels(context)

        val text = body.ifBlank { "打开库存页查看临期与补货提醒" }
        val notification = NotificationCompat.Builder(context, CHANNEL_STOCK)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("库存提醒")
            .setContentText(text)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(launchIntent(context, STOCK_NOTIFICATION_ID))
            .build()
        attachNoticeIfAllowed(context, notification, "库存提醒", text)
        manager(context).notify(STOCK_NOTIFICATION_ID, notification)
    }

    /**
     * 行情分析预警：价格到价或 AI 分析完成时由看盘页本地触发。
     * 只做提醒展示，不包含任何下单入口；开关由看盘页自身的设置控制。
     */
    fun showMarketAlert(context: Context, title: String, body: String) {
        if (!hasPostNotificationPermission(context)) return
        ensureChannels(context)
        val text = body.ifBlank { "打开数据分析查看盘面" }
        val notification = NotificationCompat.Builder(context, CHANNEL_MARKET)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(title.ifBlank { "行情提醒" })
            .setContentText(text)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(launchIntent(context, MARKET_NOTIFICATION_ID))
            .build()
        manager(context).notify(MARKET_NOTIFICATION_ID, notification)
    }

    /** 账单到期提醒：正文是 RecurringScreen 最近一次刷新时算好的「今天/明天到期」摘要。 */
    fun showBillReminder(context: Context, body: String) {
        if (!canRemind(context, NativePrefs.NotifyType.BILL)) return

        ensureChannels(context)

        val text = body.ifBlank { "有周期账单临近到期，点开看看" }
        val notification = NotificationCompat.Builder(context, CHANNEL_BILL)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle("账单到期")
            .setContentText(text)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(launchIntent(context, BILL_NOTIFICATION_ID))
            .build()
        attachNoticeIfAllowed(context, notification, "账单到期", text)
        manager(context).notify(BILL_NOTIFICATION_ID, notification)
    }

    /** 预算提醒：正文是预算页最近一次刷新时算好的「哪类超了多少」。 */
    fun showBudgetReminder(context: Context, body: String) {
        if (!canRemind(context, NativePrefs.NotifyType.BUDGET)) return

        ensureChannels(context)

        val text = body.ifBlank { "这个月的预算快用完了" }
        val notification = NotificationCompat.Builder(context, CHANNEL_BUDGET)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("预算提醒")
            .setContentText(text)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(launchIntent(context, BUDGET_NOTIFICATION_ID))
            .build()
        attachNoticeIfAllowed(context, notification, "预算提醒", text)
        manager(context).notify(BUDGET_NOTIFICATION_ID, notification)
    }

    /** 系统通知：版本更新、后台任务结果、登录失效等。 */
    fun showSystem(context: Context, title: String, body: String) {
        if (!NativePrefs.isNotifyEnabled(context, NativePrefs.NotifyType.UPDATE)) return
        if (!hasPostNotificationPermission(context)) return

        ensureChannels(context)

        val titleText = title.ifBlank { "系统通知" }
        val notification = NotificationCompat.Builder(context, CHANNEL_SYSTEM)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(titleText)
            .setContentText(body)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(launchIntent(context, SYSTEM_NOTIFICATION_ID))
            .build()
        attachNoticeIfAllowed(context, notification, titleText, body)
        manager(context).notify(SYSTEM_NOTIFICATION_ID, notification)
    }

    /** 设置页「发一条测试通知」：不受开关/免打扰限制，只要求通知权限；同时验证超级岛。 */
    fun showTest(context: Context) {
        if (!hasPostNotificationPermission(context)) return
        ensureChannels(context)
        val title = "通知已开通"
        val body = "能看到这条，说明系统通知与小米超级岛配置正常。"
        val notification = NotificationCompat.Builder(context, CHANNEL_SYSTEM)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(launchIntent(context, SYSTEM_NOTIFICATION_ID))
            .build()
        attachNoticeIfAllowed(context, notification, title, body)
        manager(context).notify(SYSTEM_NOTIFICATION_ID, notification)
    }

    private fun attachNoticeIfAllowed(context: Context, n: Notification, title: String, body: String) {
        if (MiIsland.supported(context) && MiIsland.hasFocusPermission(context)) {
            MiIsland.attachNotice(n, title, body)
        }
    }

    /**
     * 定时提醒的统一闸门：类型开关 + 通知权限 + 免打扰时段。
     * 免打扰只挡「可以晚点再来」的提醒（库存/账单/预算），消息与通话不受影响。
     */
    private fun canRemind(context: Context, type: String): Boolean {
        if (!NativePrefs.isNotifyEnabled(context, type)) return false
        if (!hasPostNotificationPermission(context)) return false
        if (type != NativePrefs.NotifyType.MESSAGE && type != NativePrefs.NotifyType.UPDATE) {
            if (NativePrefs.isDndWindowEnabled(context) && inDndWindow(context)) return false
        }
        return true
    }

    /** 当前是否落在免打扰时段内（支持跨零点，如 22:30 → 08:00）。 */
    fun inDndWindow(context: Context): Boolean {
        val start = parseMinutes(NativePrefs.dndStart(context)) ?: return false
        val end = parseMinutes(NativePrefs.dndEnd(context)) ?: return false
        if (start == end) return false
        val now = Calendar.getInstance()
        val nowMinutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        return if (start < end) nowMinutes in start until end
        else nowMinutes >= start || nowMinutes < end
    }

    private fun parseMinutes(value: String): Int? {
        val parts = value.split(":")
        if (parts.size != 2) return null
        val h = parts[0].trim().toIntOrNull() ?: return null
        val m = parts[1].trim().toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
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

    /** 冷启动注册全部渠道：系统通知设置里能直接看到消息 / 库存 / 账单 / 预算 / 系统分类。 */
    fun init(context: Context) = ensureChannels(context)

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
                NotificationChannel(CHANNEL_CALL, "语音通话", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "通话中的常驻通知与旧版来电横幅"
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                },
            )
        }

        if (nm.getNotificationChannel(CHANNEL_CALL_INCOMING) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_CALL_INCOMING, "语音来电", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "来电响铃与全屏/悬浮来电（铃声由应用内通话模块播放）"
                    setSound(null, null)
                    enableVibration(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setShowBadge(false)
                },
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

        if (nm.getNotificationChannel(CHANNEL_BILL) == null) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_BILL, "账单到期", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "周期账单临近到期时提醒"
                    setSound(Settings.System.DEFAULT_NOTIFICATION_URI, attrs)
                    enableVibration(true)
                },
            )
        }

        if (nm.getNotificationChannel(CHANNEL_BUDGET) == null) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_BUDGET, "预算提醒", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "月度预算接近或超出时提醒"
                    setSound(Settings.System.DEFAULT_NOTIFICATION_URI, attrs)
                    enableVibration(true)
                },
            )
        }

        if (nm.getNotificationChannel(CHANNEL_MARKET) == null) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_MARKET, "行情预警", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "自选价位到价与盘面 AI 分析完成提醒"
                    setSound(Settings.System.DEFAULT_NOTIFICATION_URI, attrs)
                    enableVibration(true)
                },
            )
        }

        if (nm.getNotificationChannel(CHANNEL_SYSTEM) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_SYSTEM, "系统通知", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "应用更新、同步结果等"
                    enableVibration(false)
                },
            )
        }

        if (nm.getNotificationChannel(CHANNEL_PHONE_RING) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_PHONE_RING, "查找手机", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "查找手机响铃期间的停止入口；铃声由应用内响铃模块播放"
                    setSound(null, null)
                    enableVibration(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setShowBadge(false)
                },
            )
        }
    }

    /** 小米超级岛参数附加（JSON 结构必须与协议一致）。 */
    private object MiIsland {

        fun focusProtocolVersion(ctx: Context): Int = try {
            Settings.System.getInt(ctx.contentResolver, "notification_focus_protocol", 0)
        } catch (_: Throwable) {
            0
        }

        fun supported(ctx: Context): Boolean {
            var ok = false
            try {
                val cls = Class.forName("android.os.SystemProperties")
                val m = cls.getDeclaredMethod("getBoolean", String::class.java, Boolean::class.javaPrimitiveType)
                ok = m.invoke(null, "persist.sys.feature.island", false) == true
            } catch (_: Throwable) {
            }
            // 超级岛是 OS3 能力；OS1/OS2 只有普通焦点通知，不能按岛能力展示。
            if (!ok && focusProtocolVersion(ctx) >= 3) ok = true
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

        fun attachCall(
            n: Notification,
            title: String,
            body: String,
            actions: Map<String, Notification.Action> = emptyMap(),
            actionId: String? = null,
        ) = attach(n, title, body, "call", 2, true, true, actions, actionId)

        /** 查找手机：操作为主的常驻岛，展示停止响铃动作。 */
        fun attachRing(
            n: Notification,
            title: String,
            body: String,
            actions: Map<String, Notification.Action>,
            actionId: String,
        ) = attach(n, title, body, "call", 2, true, true, actions, actionId)

        /** 通用通知上岛：库存 / 账单 / 预算 / 系统等提醒复用已验证可用的 message 业务样式。 */
        fun attachNotice(n: Notification, title: String, body: String) =
            attach(n, title, body, "message", 1, false, false)

        private fun attach(
            n: Notification,
            title: String,
            body: String,
            business: String,
            islandProperty: Int,
            updatable: Boolean,
            enableFloat: Boolean,
            actions: Map<String, Notification.Action> = emptyMap(),
            actionId: String? = null,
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
                    if (actionId != null) {
                        put("hintInfo", JSONObject().apply {
                            put("type", 1)
                            put("title", t)
                            put("actionInfo", JSONObject().apply { put("action", actionId) })
                        })
                    }
                }
                val base = JSONObject().apply {
                    put("title", t)
                    put("content", c)
                    put("type", 2)
                }
                val actionIds = actions.keys.toList()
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
                    if (actionIds.isNotEmpty()) {
                        val actionArr = JSONArray()
                        actionIds.forEach { id ->
                            actionArr.put(JSONObject().apply { put("action", id) })
                        }
                        put("actions", actionArr)
                    }
                }
                val root = JSONObject().apply { put("param_v2", v2) }

                if (actions.isNotEmpty()) {
                    val actionBundle = Bundle()
                    actions.forEach { (id, action) -> actionBundle.putParcelable(id, action) }
                    n.extras.putBundle("miui.focus.actions", actionBundle)
                }
                n.extras.putString("miui.focus.param", root.toString())
            } catch (_: Throwable) {
                // JSON 构建失败：保持普通通知
            }
        }

        private fun trim(s: String, max: Int): String =
            if (s.length > max) s.substring(0, max) + "…" else s
    }
}
