package cn.stickykee.app;

import android.app.Notification;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;

import org.json.JSONObject;

import java.lang.reflect.Method;

/**
 * 小米超级岛（HyperOS「灵动岛」/焦点通知）参数附加。
 *
 * 机制（小米澎湃OS 开发者平台官方接入方式）：岛通知 = 原生通知 + extras 里携带
 * key 为 miui.focus.param 的 JSON 扩展参数。支持岛的设备按岛样式展示；
 * 非小米 ROM / 不支持 / 无权限时系统忽略该参数，通知退化为普通通知——
 * 因此附加参数本身无副作用，判定支持后附加即可。
 *
 * 权限说明：焦点通知是用户侧 MIUI 开关（通知管理-焦点通知），
 * 未授权时 hasFocusPermission() 返回 false，此时不附加（保持普通横幅）。
 */
public final class MiIsland {

    /** 设备是否支持焦点通知/岛（进程级缓存：系统属性不会中途变化）。 */
    private static Boolean sCapable = null;

    private MiIsland() {}

    /**
     * 设备支持检测：
     * 1) 反射 SystemProperties 读 persist.sys.feature.island（OS3 岛）；
     * 2) Settings notification_focus_protocol >= 1（OS1/OS2 焦点通知）。
     * 非小米 ROM 两个查询都会失败/为 0，静默返回 false。
     */
    public static boolean supported(Context ctx) {
        if (sCapable != null) return sCapable;
        boolean ok = false;
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method m = sp.getDeclaredMethod("getBoolean", String.class, boolean.class);
            Object v = m.invoke(null, "persist.sys.feature.island", false);
            ok = Boolean.TRUE.equals(v);
        } catch (Throwable ignored) {
        }
        if (!ok) {
            try {
                ok = Settings.System.getInt(ctx.getContentResolver(), "notification_focus_protocol", 0) >= 1;
            } catch (Throwable ignored) {
            }
        }
        sCapable = ok;
        return ok;
    }

    /**
     * 应用是否获得焦点通知权限（用户侧开关）。官方标注为耗时调用
     * （content provider IPC），只在真正发通知时查一次。
     */
    public static boolean hasFocusPermission(Context ctx) {
        try {
            Uri uri = Uri.parse("content://miui.statusbar.notification.public");
            Bundle extras = new Bundle();
            extras.putString("package", ctx.getPackageName());
            Bundle b = ctx.getContentResolver().call(uri, "canShowFocus", null, extras);
            return b != null && b.getBoolean("canShowFocus", false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 给来电通知附加岛参数。与消息的差异：
     * - business=call（通话场景）；islandProperty=2 操作为主；
     * - updatable=true：同 id 通知可更新（前端响铃→接听若复用通知即原地刷新）；
     * - 常驻通知由 cancelCallNotification 取消即清岛，timeout 10min 仅作兜底。
     */
    public static void attachCall(Notification n, String title, String body) {
        attach(n, title, body, "call", 2, true, true);
    }

    /**
     * 给消息通知附加岛参数（纯文本模板：标题 + 正文）。
     * business 用 "message"（消息场景）；timeout 10 分钟自动消失，
     * 避免已读消息长期占岛。
     */
    public static void attachMessage(Notification n, String title, String body) {
        attach(n, title, body, "message", 1, false, false);
    }

    private static void attach(Notification n, String title, String body,
                               String business, int islandProperty,
                               boolean updatable, boolean enableFloat) {
        if (n == null) return;
        try {
            String t = TextUtils.isEmpty(title) ? "通知" : trim(title, 24);
            String c = body == null ? "" : trim(body, 40);

            JSONObject textInfo = new JSONObject();
            textInfo.put("title", t);
            textInfo.put("content", c);
            textInfo.put("useHighLight", false);
            JSONObject left = new JSONObject();
            left.put("type", 0); // 纯文本（无图）
            left.put("textInfo", textInfo);
            JSONObject big = new JSONObject();
            big.put("imageTextInfoLeft", left);
            JSONObject small = new JSONObject();
            small.put("textInfo", textInfo);

            JSONObject island = new JSONObject();
            island.put("islandProperty", islandProperty);
            island.put("islandTimeout", 60); // 摘要态 60s 收起
            island.put("bigIslandArea", big);
            island.put("smallIslandArea", small);

            JSONObject base = new JSONObject();
            base.put("title", t);
            base.put("content", c);
            base.put("type", 2);

            JSONObject v2 = new JSONObject();
            v2.put("protocol", 1);
            v2.put("business", business);
            v2.put("islandFirstFloat", true);  // 首次自动展开 5s
            v2.put("enableFloat", enableFloat); // 来电更新时重新展开
            v2.put("updatable", updatable);
            v2.put("timeout", 10);             // 通知兜底 10min 消失
            v2.put("ticker", t);               // OS2 状态栏文案
            v2.put("aodTitle", t);             // 息屏显示文案
            v2.put("param_island", island);
            v2.put("baseInfo", base);

            JSONObject root = new JSONObject();
            root.put("param_v2", v2);
            n.extras.putString("miui.focus.param", root.toString());
        } catch (Throwable ignored) {
            // JSON 构建失败：保持普通通知
        }
    }

    private static String trim(String s, int max) {
        return s.length() > max ? s.substring(0, max) + "…" : s;
    }
}
