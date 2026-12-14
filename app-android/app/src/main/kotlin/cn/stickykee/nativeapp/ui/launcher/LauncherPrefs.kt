package cn.stickykee.nativeapp.ui.launcher

import android.content.Context

/**
 * 桌面交互偏好（SharedPreferences，同步读写）。
 *
 * tapOpensDrawer：实体图标 / 开关类预设卡的单击行为。
 *  - false（默认）：单击直接切换状态（灯光/开关/风扇等），不弹抽屉；
 *  - true：单击打开设备抽屉做集中控制。
 * 两种方式都可在长按菜单里换到另一侧，互不互斥。
 */
object LauncherPrefs {
    private const val FILE = "stickykee_launcher_prefs"
    private const val KEY_TAP_OPEN_DRAWER = "tap_opens_drawer"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun tapOpensDrawer(context: Context): Boolean =
        prefs(context).getBoolean(KEY_TAP_OPEN_DRAWER, false)

    fun setTapOpensDrawer(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_TAP_OPEN_DRAWER, value).apply()
    }
}
