package com.halohome.s1;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 应用列表、图标、启动。 */
final class Apps {
    private Apps() { }

    private static List<AppInfo> cached;
    private static long cachedAt;

    /** 安装 / 卸载应用后可调用，立即丢弃缓存 */
    static void invalidate() { cached = null; }

    static List<AppInfo> all(Context c) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (cached == null || now - cachedAt > 60000L) {
            cached = query(c);
            cachedAt = now;
        }
        return new ArrayList<AppInfo>(cached);
    }

    private static List<AppInfo> query(Context c) {
        PackageManager pm = c.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN);
        main.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> rs;
        try { rs = pm.queryIntentActivities(main, 0); } catch (Throwable t) { rs = new ArrayList<ResolveInfo>(); }
        List<AppInfo> out = new ArrayList<AppInfo>();
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < rs.size(); i++) {
            ResolveInfo r = rs.get(i);
            if (r == null || r.activityInfo == null) continue;
            String pkg = r.activityInfo.packageName;
            if (c.getPackageName().equals(pkg)) continue;
            if (!seen.add(pkg)) continue;
            CharSequence l = r.loadLabel(pm);
            out.add(new AppInfo(pkg, r.activityInfo.name, l == null ? pkg : l.toString()));
        }
        Collections.sort(out, new Comparator<AppInfo>() {
            public int compare(AppInfo a, AppInfo b) { return a.label.compareToIgnoreCase(b.label); }
        });
        return out;
    }

    static Drawable icon(Context c, AppInfo a) {
        if (a == null) return null;
        PackageManager pm = c.getPackageManager();
        try {
            Drawable d = pm.getActivityIcon(a.cn());
            if (d != null) return d;
        } catch (Throwable ignored) { }
        try { return pm.getApplicationIcon(a.pkg); } catch (Throwable ignored) { }
        return null;
    }

    static boolean open(Context c, AppInfo a) {
        if (a == null) return false;
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.addCategory(Intent.CATEGORY_LAUNCHER);
        i.setComponent(a.cn());
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            c.startActivity(i);
            return true;
        } catch (Throwable t) {
            try {
                Intent m = c.getPackageManager().getLaunchIntentForPackage(a.pkg);
                if (m != null) { m.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); c.startActivity(m); return true; }
            } catch (Throwable ignored) { }
        }
        try { Toast.makeText(c, "打不开 " + a.label, Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) { }
        return false;
    }
}
