package cn.stickykee.nativeapp.service

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log

/**
 * 后台保活的统一打点与系统限制适配。
 *
 * 设计目的：
 *  - 保活/连接/更新三类事件打到同一个 tag（`SK-KeepAlive`），排查时只筛一个 tag；
 *  - 同时把最近 30 条写入 prefs，进程被杀后仍能回溯最后一次状态（logcat 会被清）；
 *  - 电池优化白名单是 Android 6+ 后台常驻的前提，集中在这里判断与申请。
 */
object KeepAlive {

    private const val TAG = "SK-KeepAlive"
    private const val PREF = "keep_alive_state"
    private const val KEY_LOG = "entries"
    private const val MAX_ENTRIES = 30

    /** 记录一条保活事件：logcat 全量 + prefs 环形保留。 */
    fun log(context: Context?, event: String, detail: String = "") {
        val line = buildString {
            append(System.currentTimeMillis())
            append(' ')
            append(event)
            if (detail.isNotBlank()) {
                append(" · ")
                append(detail)
            }
        }
        Log.i(TAG, line)
        val ctx = context?.applicationContext ?: return
        runCatching {
            val p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val old = p.getString(KEY_LOG, "").orEmpty()
                .lineSequence().filter { it.isNotBlank() }.toList()
            p.edit().putString(KEY_LOG, (old + line).takeLast(MAX_ENTRIES).joinToString("\n")).apply()
        }
    }

    /** 最近保活日志（诊断/设置页展示用）。 */
    fun recent(context: Context): List<String> = runCatching {
        context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(KEY_LOG, "").orEmpty()
            .lineSequence().filter { it.isNotBlank() }.toList()
    }.getOrDefault(emptyList())

    /** 是否已在电池优化白名单（Doze 不再延迟后台任务与网络）。 */
    fun ignoringBatteryOptimizations(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(true)
    }

    /**
     * 申请加入电池优化白名单：Android 6+ 弹系统确认框，厂商 ROM 可能跳应用详情页。
     * 返回 false 表示两条路径都没拉起，调用方应提示用户手动到系统设置里放行。
     */
    @SuppressLint("BatteryLife")
    fun requestIgnoreBatteryOptimizations(activity: Activity): Boolean {
        if (ignoringBatteryOptimizations(activity)) return true
        val direct = runCatching {
            activity.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:${activity.packageName}")),
            )
        }.isSuccess
        if (direct) return true
        return runCatching {
            activity.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.parse("package:${activity.packageName}")),
            )
        }.isSuccess
    }

    /** 小米/红米/POCO：还需在系统里把省电策略设为「无限制」，否则前台服务仍可能被冻结。 */
    fun isMiui(): Boolean = runCatching {
        val brand = Build.BRAND.lowercase()
        brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco")
    }.getOrDefault(false)
}
