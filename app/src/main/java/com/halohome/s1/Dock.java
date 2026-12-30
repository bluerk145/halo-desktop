package com.halohome.s1;

import android.content.Context;

/**
 * 底部功能栏（参考 StradaOS）：槽位数量可配，每个槽位是「应用」或「内置功能」，可长按更换、重命名。
 * 槽位内容存储为 "func:<id>~~<名称>" 或 "app:<AppInfo 编码>~~<名称>"，名称留空用默认。
 */
final class Dock {
    static final int MAX = 12;
    /** 任意槽位或数量变更时递增，桌面据此刷新缓存 */
    static volatile int version = 0;
    private static void bump() { version++; }
    static final String SEP = "~~";
    static final String[] FUNC = {"nav", "phone", "bt", "radio", "browser", "files", "camera", "theme", "wifi", "bts", "settings", "apps"};
    static final String[] FUNC_NAME = {"地图 / 导航", "手机互联", "蓝牙音频", "收音机", "浏览器", "文件管理", "相机", "明暗切换", "Wi-Fi 开关", "蓝牙开关", "桌面设置", "应用列表"};
    static final String[] FUNC_SHORT = {"地图", "手机互联", "蓝牙音频", "收音机", "浏览器", "文件", "相机", "明暗", "Wi-Fi", "蓝牙", "设置", "应用"};
    // 设置 / 应用放在前 5 位：按键数量减到 8 个时它们仍然可见
    private static final String[] DEFAULTS = {"func:nav", "func:phone", "func:bt", "func:settings", "func:apps", "func:radio", "func:browser", "app:", "app:", "func:theme", "app:", "app:"};
    private static final int[] COUNTS = {6, 8, 10};

    static int count(Context c) {
        ensure(c);
        int idx = Prefs.i(c, "dockCountIdx", 0);
        if (idx < 0 || idx >= COUNTS.length) idx = 0;
        return COUNTS[idx];
    }

    static void resetCount(Context c) { bump(); Prefs.putI(c, "dockCountIdx", 0); }

    private static synchronized void ensure(Context c) {
        if (Prefs.b(c, "dockInitV3", false)) return;
        reset(c);
        // 迁移旧版快捷键（原槽位 2..5 的应用）
        int next = 7;
        for (int old = 2; old <= 5; old++) {
            AppInfo a = AppInfo.parse(Prefs.s(c, "quick" + old, null));
            if (a == null) continue;
            while (next < MAX && !raw(c, next).equals("app:")) next++;
            if (next < MAX) { Prefs.put(c, "dock" + next, "app:" + a.encode() + SEP); next++; }
        }
        Prefs.putB(c, "dockInitV3", true);
        bump();
    }

    static void reset(Context c) { bump();
        for (int i = 0; i < MAX; i++) Prefs.put(c, "dock" + i, DEFAULTS[i]);
        resetCount(c);
        Prefs.putB(c, "dockInitV3", true);
    }

    static String raw(Context c, int i) { ensure(c); String v = Prefs.s(c, "dock" + i, "app:"); return v == null ? "app:" : v; }

    static boolean isFunc(Context c, int i) { return raw(c, i).startsWith("func:"); }

    static String func(Context c, int i) {
        String r = raw(c, i);
        if (!r.startsWith("func:")) return null;
        int b = r.indexOf(SEP);
        return b < 0 ? r.substring(5) : r.substring(5, b);
    }

    static AppInfo app(Context c, int i) {
        String r = raw(c, i);
        if (!r.startsWith("app:")) return null;
        int b = r.indexOf(SEP);
        return AppInfo.parse(b < 0 ? r.substring(4) : r.substring(4, b));
    }

    static String labelOverride(Context c, int i) {
        String r = raw(c, i);
        int b = r.lastIndexOf(SEP);
        return b < 0 ? "" : r.substring(b + SEP.length());
    }

    private static String body(Context c, int i) {
        String r = raw(c, i);
        int b = r.lastIndexOf(SEP);
        return b < 0 ? r : r.substring(0, b);
    }

    static void setFunc(Context c, int i, String id) { bump(); Prefs.put(c, "dock" + i, "func:" + id + SEP + labelOverride(c, i)); }

    static void setApp(Context c, int i, AppInfo a) { bump(); Prefs.put(c, "dock" + i, "app:" + (a == null ? "" : a.encode()) + SEP + labelOverride(c, i)); }

    static void setLabel(Context c, int i, String l) { bump(); Prefs.put(c, "dock" + i, body(c, i) + SEP + (l == null ? "" : l.trim())); }

    static int funcIndex(String id) { for (int i = 0; i < FUNC.length; i++) if (FUNC[i].equals(id)) return i; return -1; }

    static void clearApps(Context c) { bump(); for (int i = 0; i < MAX; i++) if (!isFunc(c, i)) Prefs.put(c, "dock" + i, "app:"); }
}
