package com.halohome.s1;

import android.content.ComponentName;

/** 一个可启动的应用：包名 + Activity + 显示名。存成 "pkg|cls|label"。 */
final class AppInfo {
    final String pkg, cls, label;

    AppInfo(String pkg, String cls, String label) {
        this.pkg = pkg;
        this.cls = cls;
        this.label = label == null ? pkg : label;
    }

    String encode() { return pkg + "|" + cls + "|" + label; }

    static AppInfo parse(String s) {
        if (s == null || s.length() == 0) return null;
        String[] a = s.split("\\|", 3);
        if (a.length < 2 || a[0].length() == 0 || a[1].length() == 0) return null;
        return new AppInfo(a[0], a[1], a.length > 2 ? a[2] : a[0]);
    }

    ComponentName cn() { return new ComponentName(pkg, cls); }

    boolean same(AppInfo o) { return o != null && pkg.equals(o.pkg) && cls.equals(o.cls); }
}
