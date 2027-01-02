package com.halohome.s1;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiInfo;
import android.widget.EditText;

import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.SystemClock;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Halo 桌面 v3：参照 StradaOS Halo 布局。dock 栏「地图」一键直达高德车机版导航，
 * 「手机互联」直达车机自带的互联应用；行程 / 保养 / 天气 / 音乐控制为辅助信息。
 */
public class MainActivity extends Activity implements HomeView.Host, Weather.Listener {

    static final String AMAP = "com.autonavi.amapauto";
    /** 官方两个包：车机版、车镜版（AutoLite，给低配设备的轻量版，同样带手车互联） */
    static final String[] AMAP_PKGS = {AMAP, "com.autonavi.amapautolite"};
    private static final int REQ_PICK = 11;
    private static final int REQ_LOC = 12;

    private HomeView view;
    private final Handler h = new Handler(Looper.getMainLooper());
    private PackageManager pm;
    private int battery = -1;

    // 天气
    private boolean wxOk, wxPending;
    private int wxCode = -1;
    private float wxTemp = Float.NaN;
    private long wxAt;
    private Weather weather;

    /** 正在用「全部应用」选择器配置哪个按钮：0 地图/导航，1 手机互联 */
    private int pickTarget = -1;
    private int tickN;
    private List<String> radioCache;

    private final Runnable tick = new Runnable() {
        public void run() {
            long now = System.currentTimeMillis();
            double[] wc = weatherOn() ? weatherCoords() : null;
            if (wc != null && (wxAt == 0 || now - wxAt > 30L * 60 * 1000) && !wxPending) {
                wxAt = now;
                wxPending = true;
                weather.update(wc[0], wc[1]);
            }
            if (view != null) view.invalidate();
            if (++tickN % 15 == 0) stopRadio(false);   // 桌面在前台时，每 15 秒清理一次后台的收音机
            h.postDelayed(this, 1000);
        }
    };

    private final BroadcastReceiver batt = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            int level = i.getIntExtra("level", -1);
            int scale = i.getIntExtra("scale", 100);
            battery = (level >= 0 && scale > 0) ? Math.round(level * 100f / scale) : -1;
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        // 带刘海/挖孔的设备横屏时，系统默认会把窗口从刘海一侧缩进；缩进后绘制与触控容易错位
        // （表现为点按钮偏右一点就打开了右边的按钮）。让窗口铺满整个屏幕，二者回到同一坐标系。
        // 安卓 4.4 的车机没有刘海，这段不会执行。
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                        ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                        : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                getWindow().setAttributes(lp);
            }
        } catch (Throwable ignored) { }
        pm = getPackageManager();
        view = new HomeView(this, this);
        setContentView(view);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        fullscreen();
        applyRenderer();
        defaults();
        quickDefaults();
        btDefaults();
        weather = new Weather(this, this);
        if (Build.VERSION.SDK_INT >= 23 && !hasLocPerm()) {
            try { requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION}, REQ_LOC); } catch (Throwable ignored) { }
        } else {
            TripService.ensure(this);
        }
        handleBootNav(getIntent());
        homeHint();
    }

    // ───────────────────────── 默认桌面（主屏幕） ─────────────────────────

    private static Intent homeIntent() {
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.addCategory(Intent.CATEGORY_HOME);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    /** 系统当前的默认桌面是否就是本应用 */
    static boolean isDefaultHome(Context c) {
        try {
            ResolveInfo ri = c.getPackageManager().resolveActivity(homeIntent(), PackageManager.MATCH_DEFAULT_ONLY);
            return ri != null && ri.activityInfo != null && c.getPackageName().equals(ri.activityInfo.packageName);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 没设默认桌面时系统当前的解析结果（ResolverActivity，包名 android）之外的包名；没有则返回 null */
    private String otherHome() {
        try {
            ResolveInfo ri = pm.resolveActivity(homeIntent(), PackageManager.MATCH_DEFAULT_ONLY);
            if (ri != null && ri.activityInfo != null && !"android".equals(ri.activityInfo.packageName)
                    && !getPackageName().equals(ri.activityInfo.packageName)) return ri.activityInfo.packageName;
        } catch (Throwable ignored) { }
        return null;
    }

    /**
     * 申请成为主屏幕。Android 没有「直接设为默认」的接口：
     * · 系统还没设默认桌面时，直接发 HOME 意图，系统会弹出「始终 / 仅此一次」选择框；
     * · 已经把别的桌面设为默认时，只能引导用户先到那个应用的信息页「清除默认设置」，再按 Home 选择 Halo。
     */
    /** 供设置页调用：在设置页里发起申请 */
    static void requestHome(final Activity a) {
        if (isDefaultHome(a)) {
            Toast.makeText(a, "Halo 桌面已经是默认主屏幕", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(a)
                .setTitle("申请成为主屏幕")
                .setMessage("回到 Halo 桌面进行设置：\n· 系统未设默认桌面时，会直接弹出「始终 / 仅此一次」选择框；\n· 已设了其它桌面时，会引导你先清除它的默认设置。")
                .setPositiveButton("回到桌面并设置", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        Intent i = new Intent(a, MainActivity.class);
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                        i.putExtra("requestHome", true);
                        a.startActivity(i);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    void requestHome() {
        if (isDefaultHome(this)) {
            Toast.makeText(this, "Halo 桌面已经是默认主屏幕", Toast.LENGTH_SHORT).show();
            return;
        }
        final String other = otherHome();
        if (other == null) {
            try {
                startActivity(homeIntent());
                Toast.makeText(this, "请在列表里选「Halo 桌面」，并点「始终」", Toast.LENGTH_LONG).show();
            } catch (Throwable t) {
                Toast.makeText(this, "系统没有弹出选择框，请按 Home 键后选择「Halo 桌面」并点「始终」", Toast.LENGTH_LONG).show();
            }
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("申请成为主屏幕")
                .setMessage("系统当前的默认桌面是「" + appLabel(other) + "」，它排在 Halo 前面。\n\n"
                        + "第 1 步：点「打开它的应用信息」，在里面点「清除默认设置」。\n"
                        + "第 2 步：按 Home 键，在列表里选「Halo 桌面」，并点「始终」。")
                .setPositiveButton("打开它的应用信息", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        try {
                            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:" + other)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        } catch (Throwable t) {
                            Toast.makeText(MainActivity.this, "车机没有应用信息页面：请到 设置 → 应用 → 「"
                                    + appLabel(other) + "」里清除默认设置", Toast.LENGTH_LONG).show();
                        }
                    }
                })
                .setNegativeButton("以后再说", null)
                .show();
    }

    /** 首次运行提示一次 */
    private void homeHint() {
        if (Prefs.b(this, "homeHint", false)) return;
        Prefs.putB(this, "homeHint", true);
        if (isDefaultHome(this)) return;
        new AlertDialog.Builder(this)
                .setTitle("把 Halo 设为默认桌面？")
                .setMessage("设为默认后，开机和按 Home 键都会直接进入 Halo 桌面。")
                .setPositiveButton("现在设置", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { requestHome(); }
                })
                .setNegativeButton("以后再说", null)
                .show();
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        handleBootNav(i);
        if (view != null) view.invalidate();
    }

    private void handleBootNav(Intent i) {
        if (i != null && i.getBooleanExtra("requestHome", false)) {
            h.postDelayed(new Runnable() {
                public void run() { requestHome(); }
            }, 300L);
            return;
        }
        if (i == null || !i.getBooleanExtra("boot", false) || i.getBooleanExtra("bootAgain", false)) return;
        bootAudio();
        if (!Prefs.b(this, "bootNav", false)) return;
        h.postDelayed(new Runnable() {
            public void run() { openNav(); }
        }, 1500);
    }

    private void fullscreen() {
        try {
            view.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        } catch (Throwable ignored) { }
    }

    /** 部分 4.4 车机 GPU 驱动有毛病，设置里可切到软件渲染。 */
    private void applyRenderer() {
        if (view == null) return;
        view.setLayerType(Prefs.b(this, "swrender", false) ? View.LAYER_TYPE_SOFTWARE : View.LAYER_TYPE_NONE, null);
    }

    private boolean hasLocPerm() {
        if (Build.VERSION.SDK_INT < 23) return true;
        return checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    /** 首次运行：自动给四个快捷键填上蓝牙 / 音乐 / 视频 / 收音机（认得出的才填）。 */
    private void quickDefaults() {
        if (Prefs.b(this, "quickInited", false)) return;
        Prefs.putB(this, "quickInited", true);
        String[][] keys = {{"bluetooth", "蓝牙"}, {"music", "音乐"}, {"video", "视频", "player"}, {"radio", "收音机", "电台"}};
        List<AppInfo> all = Apps.all(this);
        for (int s = 0; s < 4; s++) {
            if (Prefs.s(this, "quick" + (QUICK_FIRST + s), null) != null) continue;
            for (AppInfo a : all) {
                String t = (a.pkg + " " + a.label).toLowerCase(Locale.US);
                boolean hit = false;
                for (String k : keys[s]) if (t.contains(k)) { hit = true; break; }
                if (hit) {
                    Prefs.put(this, "quick" + (QUICK_FIRST + s), a.encode());
                    break;
                }
            }
        }
    }

    /** 首次运行：自动认出车机的手机互联应用，认不出就留空让用户选。 */
    private void defaults() {
        if (Prefs.b(this, "inited", false)) return;
        Prefs.putB(this, "inited", true);
        String[] keys = {"carlife", "easyconnection", "easyconnect", "ecarlink", "ecmlink", "carlink", "autoplayer", "互联", "投屏"};
        for (AppInfo a : Apps.all(this)) {
            String s = (a.pkg + " " + a.label).toLowerCase(Locale.US);
            for (String k : keys) {
                if (s.contains(k)) {
                    Prefs.put(this, "phone", a.encode());
                    return;
                }
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        fullscreen();
        applyRenderer();
        try {
            registerReceiver(batt, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        } catch (Throwable ignored) { }
        h.removeCallbacks(tick);
        h.post(tick);
        registerConn();
        TripService.poll(this);
        if (view != null) view.invalidate();
    }

    @Override
    protected void onPause() {
        super.onPause();
        h.removeCallbacks(tick);
        try { unregisterReceiver(batt); } catch (Throwable ignored) { }
        TripService.persist(this);
    }

    // ───────────────────────── 应用解析 ─────────────────────────

    static boolean isAmap(String pkg) {
        if (pkg == null) return false;
        for (String p : AMAP_PKGS) if (p.equals(pkg)) return true;
        return false;
    }

    /** 没手动指定时：优先车机版，其次车镜版，都没有则默认车机版 */
    static String navPkg(Context c, PackageManager pm) {
        String s = Prefs.s(c, "navPkg", null);
        if (s != null && s.length() > 0) return s;
        for (String p : AMAP_PKGS) {
            try { if (pm.getLaunchIntentForPackage(p) != null) return p; } catch (Throwable ignored) { }
        }
        return AMAP;
    }

    private String navPkg() { return navPkg(this, pm); }

    private AppInfo phone() { return AppInfo.parse(Prefs.s(this, "phone", null)); }

    private boolean launchable(String pkg) {
        if (pkg == null || pkg.length() == 0) return false;
        try { return pm.getLaunchIntentForPackage(pkg) != null; } catch (Throwable t) { return false; }
    }

    private boolean launchable(AppInfo a) {
        if (a == null) return false;
        try {
            pm.getActivityInfo(a.cn(), 0);
            return true;
        } catch (Throwable t) {
            return launchable(a.pkg);
        }
    }

    private String appLabel(String pkg) {
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence l = ai.loadLabel(pm);
            return l == null ? pkg : l.toString();
        } catch (Throwable t) {
            return pkg;
        }
    }

    private Drawable appIcon(String pkg) {
        try { return pm.getApplicationIcon(pkg); } catch (Throwable t) { return null; }
    }

    // ───────────────────────── HomeView.Host ─────────────────────────

    public int todKind() {
        int pref = Prefs.i(this, "tod", 0);
        Calendar c = Calendar.getInstance();
        int min = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        if (pref == 4) {
            if (!Double.isNaN(TripService.lat) && !Double.isNaN(TripService.lon)) {
                int[] ss = Sun.times(c, TripService.lat, TripService.lon);
                if (ss != null) return Sun.tod(ss[0], ss[1], min);
            }
            return Theme.tod(0, min);
        }
        return Theme.tod(pref, min);
    }

    public boolean lightMode() {
        int m = Prefs.i(this, "light", 0);
        if (m == 1) return true;
        if (m == 2) return false;
        return todKind() == Theme.DAY;
    }

    public String unit() { return "mph".equals(Prefs.s(this, "unit", "km/h")) ? "mph" : "km/h"; }

    public float speed() { return "mph".equals(unit()) ? TripService.speedKmh * 0.621371f : TripService.speedKmh; }

    public boolean gpsOn() { return TripService.gpsOn; }

    public boolean gpsFix() { return TripService.fix; }
    public float totalKm() { return TripService.totalKm; }
    public int[] navLanes() { return NavInfo.lanes(); }
    public int[] navLight() { return NavInfo.light(); }

    public boolean permFine() { return TripService.permFine; }

    public int satView() { return TripService.satView; }

    public int satUsed() { return TripService.satUsed; }

    public float tripKm() { return TripService.tripKm; }

    public int tripSec() { return TripService.tripSec; }

    public float avgSpeed() {
        if (TripService.tripSec < 60) return 0;
        return TripService.tripKm / (TripService.tripSec / 3600f);
    }

    public double altitude() { return TripService.altitude; }

    public int battery() { return battery; }

    private boolean weatherOn() { return Prefs.b(this, "weather", true); }

    public boolean weatherEnabled() { return weatherOn(); }

    static final String CITY_AUTO = "自动（按定位）";
    /** 主要城市坐标，供无 GPS 时查询天气 */
    static final String[][] CITIES = {
            {"广州", "23.13", "113.26"}, {"深圳", "22.54", "114.06"}, {"北京", "39.90", "116.41"}, {"上海", "31.23", "121.47"},
            {"杭州", "30.27", "120.16"}, {"成都", "30.57", "104.07"}, {"重庆", "29.56", "106.55"}, {"武汉", "30.59", "114.31"},
            {"西安", "34.34", "108.94"}, {"南京", "32.06", "118.80"}, {"苏州", "31.30", "120.58"}, {"天津", "39.34", "117.36"},
            {"长沙", "28.23", "112.94"}, {"郑州", "34.75", "113.63"}, {"济南", "36.65", "117.12"}, {"青岛", "36.07", "120.38"},
            {"福州", "26.07", "119.30"}, {"厦门", "24.48", "118.09"}, {"昆明", "24.88", "102.83"}, {"贵阳", "26.65", "106.63"},
            {"南宁", "22.82", "108.37"}, {"海口", "20.04", "110.32"}, {"南昌", "28.68", "115.86"}, {"合肥", "31.82", "117.23"},
            {"石家庄", "38.04", "114.51"}, {"太原", "37.87", "112.55"}, {"沈阳", "41.80", "123.43"}, {"长春", "43.82", "125.32"},
            {"哈尔滨", "45.80", "126.53"}, {"兰州", "36.06", "103.83"}, {"乌鲁木齐", "43.83", "87.62"}, {"呼和浩特", "40.84", "111.75"}
    };

    /** 天气用的坐标：GPS / 网络定位 → 最近一次定位 → 设置里的城市；都没有返回 null */
    private double[] wcCache;
    private long wcAt;

    private double[] weatherCoords() {
        if (!Double.isNaN(TripService.lat)) return new double[]{TripService.lat, TripService.lon};
        long now = SystemClock.elapsedRealtime();
        if (now - wcAt < 30000L) return wcCache;
        wcAt = now;
        return wcCache = weatherCoordsNow();
    }

    private double[] weatherCoordsNow() {
        if (hasLocPerm()) {
            LocationManager lmn = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lmn != null) {
                String[] providers = {"network", "passive", "gps"};
                for (String pn : providers) {
                    try {
                        Location loc = lmn.getLastKnownLocation(pn);
                        if (loc != null) return new double[]{loc.getLatitude(), loc.getLongitude()};
                    } catch (Throwable ignored) { }
                }
            }
        }
        int ci = Prefs.i(this, "city", 0);
        if (ci > 0 && ci <= CITIES.length) {
            try { return new double[]{Double.parseDouble(CITIES[ci - 1][1]), Double.parseDouble(CITIES[ci - 1][2])}; }
            catch (Throwable ignored) { }
        }
        return null;
    }

    public String weatherText() {
        if (!weatherOn()) return "";
        if (weatherCoords() == null) return "定位中… 可在设置里选城市";
        if (wxOk) return Math.round(wxTemp) + "° " + Weather.text(wxCode);
        if (wxPending) return "加载中…";
        String r = Weather.lastReason;
        return "暂不可用 · " + (r.length() > 0 ? r : "点按重试");
    }

    // ───────────────────────── 底部功能栏（槽位 = 应用 或 内置功能） ─────────────────────────
    static final int QUICK_FIRST = 2, QUICK_LAST = 5;   // 旧版快捷键槽位号，仅迁移用

    public int dockCount() { return Dock.count(this); }

    // ── 功能栏快照缓存：每帧不再解析偏好、不再调用 PackageManager（4.4 上 IPC 很慢） ──
    private int dockVer = -1;
    private long dockAt;
    private final String[] dockLabelC = new String[Dock.MAX];
    private final String[] dockFuncC = new String[Dock.MAX];
    private final boolean[] dockReadyC = new boolean[Dock.MAX];
    private final Drawable[] dockIconC = new Drawable[Dock.MAX];

    private void dockRefresh() {
        long now = SystemClock.elapsedRealtime();
        if (dockVer == Dock.version && now - dockAt < 15000L) return;
        dockVer = Dock.version;
        dockAt = now;
        for (int i = 0; i < Dock.MAX; i++) {
            boolean f = Dock.isFunc(this, i);
            String fn = f ? Dock.func(this, i) : null;
            AppInfo a = f ? null : Dock.app(this, i);
            boolean ready = f || launchable(a);
            dockFuncC[i] = fn;
            dockReadyC[i] = ready;
            dockIconC[i] = (!f && ready) ? Apps.icon(this, a) : null;
            String o = Dock.labelOverride(this, i);
            if (o != null && o.trim().length() > 0) dockLabelC[i] = o.trim();
            else if (f) { int fi = Dock.funcIndex(fn); dockLabelC[i] = fi >= 0 ? Dock.FUNC_SHORT[fi] : "功能"; }
            else if (a == null || a.label == null) dockLabelC[i] = "点击设置";
            else { String l = a.label.trim(); dockLabelC[i] = l.length() > 5 ? l.substring(0, 5) : l; }
        }
    }

    public String dockFunc(int i) { dockRefresh(); return dockFuncC[i]; }

    public Drawable dockIcon(int i) { dockRefresh(); return dockIconC[i]; }

    public String dockLabel(int i) { dockRefresh(); return dockLabelC[i]; }

    public boolean dockReady(int i) { dockRefresh(); return dockReadyC[i]; }

    public void onDockTap(int i) {
        if (!Dock.isFunc(this, i)) {
            AppInfo a = Dock.app(this, i);
            if (a == null || !Apps.open(this, a)) askPick(i);
            return;
        }
        String f = Dock.func(this, i);
        if ("nav".equals(f)) openNav();
        else if ("phone".equals(f)) openPhone();
        else if ("bt".equals(f)) startBtAudio();
        else if ("radio".equals(f)) openRadio();
        else if ("browser".equals(f)) openBySelector(android.content.Intent.CATEGORY_APP_BROWSER);
        else if ("files".equals(f)) openByKeyword(new String[]{"文件", "file", "explorer"}, "未找到文件管理器应用");
        else if ("camera".equals(f)) openCamera();
        else if ("theme".equals(f)) {
            int now = Prefs.i(this, "light", 0) == 2 ? 1 : 2;
            Prefs.putI(this, "light", now);
            if (view != null) view.invalidate();
            Toast.makeText(this, now == 2 ? "已切换到深色" : "已切换到浅色", Toast.LENGTH_SHORT).show();
        } else if ("wifi".equals(f)) toggleWifi();
        else if ("bts".equals(f)) toggleBt();
        else if ("settings".equals(f)) startActivity(new Intent(this, SettingsActivity.class));
        else if ("apps".equals(f)) { pickTarget = -1; startActivity(new Intent(this, DrawerActivity.class).putExtra("pick", false)); }
    }

    public void onDockLong(final int i) {
        new AlertDialog.Builder(this)
                .setTitle("按钮 " + (i + 1) + "：" + dockLabel(i))
                .setItems(new String[]{"选择应用…", "内置功能…", "重命名…", "清空此按钮"}, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) askPick(i);
                        else if (which == 1) pickFunc(i);
                        else if (which == 2) renameDock(i);
                        else Dock.setApp(MainActivity.this, i, null);
                        if (view != null) view.invalidate();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void pickFunc(final int i) {
        new AlertDialog.Builder(this)
                .setTitle("选择内置功能")
                .setItems(Dock.FUNC_NAME, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        Dock.setFunc(MainActivity.this, i, Dock.FUNC[which]);
                        Dock.setLabel(MainActivity.this, i, "");
                        if (view != null) view.invalidate();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void renameDock(final int i) {
        final EditText et = new EditText(this);
        et.setText(Dock.labelOverride(this, i));
        et.setHint("留空使用默认名称");
        new AlertDialog.Builder(this)
                .setTitle("按钮名称")
                .setView(et)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        Dock.setLabel(MainActivity.this, i, et.getText().toString());
                        if (view != null) view.invalidate();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void startBtAudio() {
        if (Desay.openMode(this, Desay.BT)) return;
        stopRadio(true);
        AppInfo a = btAudio();
        if (a == null || !Apps.open(this, a)) {
            Toast.makeText(this, "请先在设置里选择蓝牙音频应用", Toast.LENGTH_SHORT).show();
            startActivity(new Intent(this, SettingsActivity.class));
        }
    }

    private void openRadio() {
        if (Desay.openMode(this, Desay.RADIO)) return;   // 吉利多媒体：直接进收音机
        for (String pkg : radioPkgs()) {
            Intent i = pm.getLaunchIntentForPackage(pkg);
            if (i != null) { try { startActivity(i); return; } catch (Throwable ignored) { } }
        }
        Toast.makeText(this, "未找到收音机应用，请为此按钮选择应用", Toast.LENGTH_SHORT).show();
    }

    private void openBySelector(String category) {
        try { startActivity(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, category)); }
        catch (Throwable t) { openByKeyword(new String[]{"browser", "浏览器"}, "未找到浏览器"); }
    }

    private void openByKeyword(String[] keys, String msg) {
        try {
            for (AppInfo a : Apps.all(this)) {
                String t = (a.pkg + " " + (a.label == null ? "" : a.label)).toLowerCase(Locale.US);
                for (String k : keys) if (t.contains(k) && Apps.open(this, a)) return;
            }
        } catch (Throwable ignored) { }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private void openCamera() {
        try { startActivity(new Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)); }
        catch (Throwable t) { Toast.makeText(this, "未找到相机应用", Toast.LENGTH_SHORT).show(); }
    }

    // ───────────────────────── 顶部蓝牙 / Wi-Fi 图标 ─────────────────────────

    private BroadcastReceiver connRx;

    private void registerConn() {
        if (connRx != null) return;
        connRx = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { Desay.parseBt(i); btAt = 0; wifiAt = 0; if (view != null) view.invalidate(); }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        f.addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED);
        f.addAction("android.bluetooth.anw.action.CONNECT_STATUS");   // 德赛西威车机蓝牙协议栈
        Desay.registerMedia(this);
        if (!pkRegistered) {
            pkRegistered = true;
            try {
                IntentFilter pk = new IntentFilter();
                pk.addAction(Intent.ACTION_PACKAGE_ADDED);
                pk.addAction(Intent.ACTION_PACKAGE_REMOVED);
                pk.addAction(Intent.ACTION_PACKAGE_CHANGED);
                registerReceiver(new BroadcastReceiver() {
                    @Override public void onReceive(Context c, Intent i) {
                        Apps.invalidate();
                        dockAt = 0;
                        if (view != null) view.invalidate();
                    }
                }, pk);
            } catch (Throwable ignored) { }
        }
        try { Desay.parseBt(registerReceiver(null, new IntentFilter(Desay.BT_STATUS_ACTION))); } catch (Throwable ignored) { }
        f.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        f.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
        try { registerReceiver(connRx, f); } catch (Throwable ignored) { connRx = null; }
    }

    /** 0 无蓝牙 1 关 2 开 3 已连接：标准 A2DP / HFP + 德赛协议栈广播任一判定为连接即算连接 */
    private boolean pkRegistered;
    private long btAt, wifiAt;
    private int btCached, wifiCached;

    public int btState() {
        long now = SystemClock.elapsedRealtime();
        if (now - btAt < 2000L) return btCached;
        btAt = now;
        return btCached = btStateNow();
    }

    private int btStateNow() {
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null) return 0;
            if (!a.isEnabled()) return 1;
            boolean std = a.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothProfile.STATE_CONNECTED
                    || a.getProfileConnectionState(BluetoothProfile.HEADSET) == BluetoothProfile.STATE_CONNECTED;
            if (std || Desay.btConnected()) return 3;
            // 有些车机的蓝牙协议栈不上报 profile 连接状态，但音频已在蓝牙通道上播放
            try {
                android.media.AudioManager am = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
                java.lang.reflect.Method mA2dp = android.media.AudioManager.class.getMethod("isBluetoothA2dpOn");
                if (Boolean.TRUE.equals(mA2dp.invoke(am))) return 3;
            } catch (Throwable ignored) { }
            return 2;
        } catch (Throwable t) { return 0; }
    }

    public int wifiState() {
        long now = SystemClock.elapsedRealtime();
        if (now - wifiAt < 2000L) return wifiCached;
        wifiAt = now;
        return wifiCached = wifiStateNow();
    }

    private int wifiStateNow() {
        try {
            WifiManager w = (WifiManager) getSystemService(WIFI_SERVICE);
            if (!w.isWifiEnabled()) return 1;
            WifiInfo i = w.getConnectionInfo();
            return i == null || i.getNetworkId() == -1 ? 2 : 3;
        } catch (Throwable t) { return 1; }
    }

    private void toggleBt() {
        int s = btState();
        if (s == 0) { Toast.makeText(this, "此设备没有蓝牙", Toast.LENGTH_SHORT).show(); return; }
        if (s == 1) {
            boolean ok;
            try { BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter(); ok = a != null && a.enable(); } catch (Throwable t) { ok = false; }
            if (!ok) { Toast.makeText(this, "此车机不允许桌面开启蓝牙，正在打开蓝牙设置", Toast.LENGTH_SHORT).show(); openBtSettings(); }
            else Toast.makeText(this, "正在开启蓝牙…", Toast.LENGTH_SHORT).show();
        } else {
            confirm("关闭蓝牙？", "手机将断开连接（音乐和通话）。", new Runnable() {
                public void run() {
                    boolean ok;
                    try { BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter(); ok = a != null && a.disable(); } catch (Throwable t) { ok = false; }
                    if (!ok) { Toast.makeText(MainActivity.this, "此车机不允许桌面关闭蓝牙，正在打开蓝牙设置", Toast.LENGTH_SHORT).show(); openBtSettings(); }
                }
            });
        }
        if (view != null) view.invalidate();
    }

    public void onBtTap() { openBtSettings(); }

    public void onBtLong() { toggleBt(); }

    private void openBtSettings() {
        try { startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)); } catch (Throwable ignored) { }
    }

    private void toggleWifi() {
        WifiManager w = (WifiManager) getSystemService(WIFI_SERVICE);
        if (wifiState() == 1) {
            boolean ok;
            try { ok = w.setWifiEnabled(true); } catch (Throwable t) { ok = false; }
            if (!ok) { Toast.makeText(this, "此车机不允许桌面开启 Wi-Fi，正在打开 Wi-Fi 设置", Toast.LENGTH_SHORT).show(); openWifiSettings(); }
            else Toast.makeText(this, "正在开启 Wi-Fi…", Toast.LENGTH_SHORT).show();
        } else {
            confirm("关闭 Wi-Fi？", "车机将断开网络（天气、在线地图等）。", new Runnable() {
                public void run() {
                    boolean ok;
                    try { WifiManager wm = (WifiManager) getSystemService(WIFI_SERVICE); ok = wm.setWifiEnabled(false); } catch (Throwable t) { ok = false; }
                    if (!ok) { Toast.makeText(MainActivity.this, "此车机不允许桌面关闭 Wi-Fi，正在打开 Wi-Fi 设置", Toast.LENGTH_SHORT).show(); openWifiSettings(); }
                }
            });
        }
        if (view != null) view.invalidate();
    }

    public void onWifiTap() { openWifiSettings(); }

    public void onWifiLong() { toggleWifi(); }

    private void openWifiSettings() {
        try { startActivity(new Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)); } catch (Throwable ignored) { }
    }

    private void confirm(String title, String msg, final Runnable yes) {
        new AlertDialog.Builder(this)
                .setTitle(title).setMessage(msg)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { yes.run(); }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    public void onPlayer(int keycode) { Media.send(this, keycode); }

    // ───────────────────────── 蓝牙音频 ─────────────────────────

    private static final int PICK_BT = 9;

    private AppInfo btAudio() { return AppInfo.parse(Prefs.s(this, "btAudio", null)); }

    private String playerSubC;
    private long playerSubAt;

    public String playerSub() {
        long now = SystemClock.elapsedRealtime();
        if (now - playerSubAt < 5000L && playerSubC != null) return playerSubC;
        playerSubAt = now;
        return playerSubC = playerSubNow();
    }

    private String playerSubNow() {
        String mt = Desay.mediaTitle;
        if (mt != null && mt.length() > 0) return "♪ " + mt + (Desay.mediaArtist.length() > 0 ? " · " + Desay.mediaArtist : "");
        AppInfo a = btAudio();
        if (a == null || a.label == null) return "蓝牙音频";
        String l = a.label.trim();
        return "点此打开 · " + (l.length() > 10 ? l.substring(0, 10) + "…" : l);
    }

    /** 首次运行：自动认出车机的蓝牙音乐 / 蓝牙音频应用 */
    private void btDefaults() {
        if (Prefs.b(this, "btInited", false)) return;
        Prefs.putB(this, "btInited", true);
        AppInfo best = null;
        int bestScore = 0;
        for (AppInfo a : Apps.all(this)) {
            String label = a.label == null ? "" : a.label;
            String t = (a.pkg + " " + label).toLowerCase(Locale.US);
            int score = 0;
            if (label.contains("蓝牙")) score += 2;
            if (t.contains("bluetooth") || t.contains("btmusic") || t.contains("bt_music")) score += 2;
            if (label.contains("音乐") || label.contains("音频") || t.contains("music") || t.contains("audio")) score += 1;
            if (score > bestScore) { bestScore = score; best = a; }
        }
        if (best != null && bestScore >= 3) Prefs.put(this, "btAudio", best.encode());
    }

    private boolean mediaPlaying;
    private boolean lastWasPause;   // 桌面上一次发出的是「暂停」（之后导航语音也可能让音频通道暂时活跃，不能据此判定在播放）

    private long activeAt;
    private boolean activeC;
    public boolean mediaPlaying() {
        if (lastWasPause) return false;
        long now = SystemClock.elapsedRealtime();
        if (now - activeAt > 1000L) {
            activeAt = now;
            try { activeC = ((android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE)).isMusicActive(); } catch (Throwable t) { activeC = true; }
        }
        return activeC;
    }

    public void onPlayerCardTap() {
        // 点击音乐卡 = 播放/暂停（媒体按键经车机蓝牙通道发给手机上的播放器，如 CarOne）。
        // 不再跳转到车机的多媒体应用；要更换蓝牙音频应用请长按音乐卡。
        // 播放/暂停切换键，走车机多媒体（已验证能控制手机）。蓝牙音乐应用的媒体键通道在这台车机上无效。
        android.media.AudioManager am = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
        long now = SystemClock.elapsedRealtime();
        if (now - activeAt > 600L) {
            activeAt = now;
            try { activeC = am.isMusicActive(); } catch (Throwable t) { activeC = true; }
        }
        boolean pausing = !lastWasPause && activeC;
        Media.send(this, Media.PLAY);
        lastWasPause = pausing;
        if (pausing) {
            // 多媒体收到暂停后会自动跳到收音机。改为进入车机的蓝牙音乐应用，
            // 让音源留在蓝牙音乐上（多媒体的 modeAction 页面入口不一定接受切换）。
            h.postDelayed(new Runnable() {
                public void run() {
                    if (!openBtMusicApp()) {
                        try { Desay.openMode(MainActivity.this, Desay.BT); } catch (Throwable ignored) { }
                    }
                }
            }, 1000L);
        }
        mediaPlaying = !lastWasPause;        if (view != null) view.invalidate();
    }

    public void onPlayerCardLong() {
        new AlertDialog.Builder(this)
                .setTitle("蓝牙音频")
                .setItems(btAudio() == null ? new String[]{"选择应用"} : new String[]{"更换应用", "清除"}, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            pickTarget = PICK_BT;
                            startActivityForResult(new Intent(MainActivity.this, DrawerActivity.class).putExtra("pick", true), REQ_PICK);
                        } else {
                            Prefs.del(MainActivity.this, "btAudio");
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    public void onTripLong() {
        new AlertDialog.Builder(this)
                .setTitle("行程")
                .setMessage("当前 " + TripService.tripKm + " km，行驶 " + (TripService.tripSec / 60) + " 分钟。\n要把本次行程清零吗？（总里程不受影响）")
                .setPositiveButton("清零", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        TripService.resetTrip(MainActivity.this);
                        Toast.makeText(MainActivity.this, "行程已清零", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    public void onWeatherTap() {
        double[] wc = weatherCoords();
        if (wc == null) {
            Toast.makeText(this, "还没有定位：请等待 GPS，或在设置里选择天气城市", Toast.LENGTH_LONG).show();
            return;
        }
        wxPending = true;
        wxAt = System.currentTimeMillis();
        weather.update(wc[0], wc[1]);
    }

    /** 点状态栏：没权限就申请，否则打开系统定位设置 */
    /** 巡航表：点一下进导航，长按更换导航应用（同底部「地图」键） */
    public void onGaugeTap() { openNav(); }

    private boolean openBtMusicApp() {
        try {
            android.content.Intent i = getPackageManager().getLaunchIntentForPackage(Media.BT_PKG);
            if (i == null) return false;
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return true;
        } catch (Throwable t) { return false; }
    }

    public void onTotalLong() {
        new AlertDialog.Builder(this)
                .setTitle("总里程")
                .setMessage(String.format(java.util.Locale.US, "当前累计 %.1f km。\n要把总里程清零吗？（本次行程不受影响）", TripService.totalKm))
                .setPositiveButton("清零", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { TripService.resetTotal(MainActivity.this); }
                })
                .setNegativeButton("取消", null).show();
    }

    public void onGaugeLong() {
        new AlertDialog.Builder(this)
                .setTitle("巡航表 / 导航面板")
                .setItems(new String[]{"更换导航应用", "桌面设置"}, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) onDockLong(0);
                        else startActivity(new Intent(MainActivity.this, SettingsActivity.class));
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ───────────────────────── 高德导航数据（仪表接口） ─────────────────────────

    public boolean navActive() { return NavInfo.showing(); }

    public int navIcon() { return NavInfo.getInt("iconId", "curIconId", "maneuverIcon", "icon", "ICON"); }

    public float navSegM() {
        int v = NavInfo.getInt("segRemainDis", "curStepRemainDis", "remainDis", "segRemainDistance", "SEG_REMAIN_DIS");
        return v < 0 ? 0 : v;
    }

    public String navNextRoad() { return NavInfo.get("nextRoadName", "nextNextRoadName", "nextRoad", "NEXT_ROAD_NAME"); }

    public String navRound() { return NavInfo.get("roundAbout", "roundAboutExit", "roundExit", "ROUND_ABOUT_NUM"); }

    /** 剩余路程（km），没有返回 -1 */
    public float navRemainKm() {
        int v = NavInfo.getInt("routeRemainDis", "remainDistance", "totalRemainDis", "ROUTE_REMAIN_DIS");
        return v < 0 ? -1 : v / 1000f;
    }

    /** 剩余时间（分钟），没有返回 -1 */
    public int navRemainMin() {
        int v = NavInfo.getInt("routeRemainTime", "remainTime", "totalRemainTime", "ROUTE_REMAIN_TIME");
        return v < 0 ? -1 : v / 60;
    }

    public int navLimit() { return NavInfo.getInt("limitedSpeed", "speedLimit", "limitSpeed", "LIMITED_SPEED"); }

    /** 长按导航面板：显示高德实际返回的字段，便于在车机上排查 */

    public void onStatusTap() {
        if (!TripService.permFine) {
            if (Build.VERSION.SDK_INT >= 23) {
                try {
                    requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,
                            android.Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOC);
                    return;
                } catch (Throwable ignored) { }
            }
        }
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            Toast.makeText(this, "请到车机设置里打开 GPS 定位", Toast.LENGTH_SHORT).show();
        }
    }

    // ───────────────────────── 开机音源：蓝牙音频，并停止收音机 ─────────────────────────

    /** 开机后：先发媒体停止指令、结束收音机后台进程，再打开蓝牙音频页面让车机切到蓝牙音源 */
    private void bootAudio() {
        if (!Prefs.b(this, "bootBt", true)) return;
        h.postDelayed(new Runnable() {
            public void run() {
                if (Desay.openMode(MainActivity.this, Desay.BT)) return;   // 吉利多媒体：直接进蓝牙音乐
                stopRadio(true);
                AppInfo a = btAudio();
                if (a != null) Apps.open(MainActivity.this, a);
            }
        }, 800L);
    }

    /** 收音机应用包名（名称含「收音机」或 radio 的可启动应用），首次查询后缓存 */
    private List<String> radioPkgs() {
        if (radioCache != null) return radioCache;
        ArrayList<String> out = new ArrayList<String>();
        try {
            for (AppInfo a : Apps.all(this)) {
                String t = (a.pkg + " " + (a.label == null ? "" : a.label)).toLowerCase(Locale.US);
                if (t.contains("收音机") || t.contains("radio")) out.add(a.pkg);
            }
        } catch (Throwable ignored) { }
        radioCache = out;
        return out;
    }

    /** 停止收音机：发送媒体暂停 / 停止按键，并结束收音机的后台进程（收音机在前台时不受影响） */
    private void stopRadio(boolean sendKeys) {
        if (sendKeys) {
            try { Media.send(this, KeyEvent.KEYCODE_MEDIA_PAUSE); } catch (Throwable ignored) { }
            try { Media.send(this, KeyEvent.KEYCODE_MEDIA_STOP); } catch (Throwable ignored) { }
        }
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return;
        for (String pkg : radioPkgs()) {
            try { am.killBackgroundProcesses(pkg); } catch (Throwable ignored) { }
        }
    }

    public void onWeather(boolean ok, int code, float tempC) {
        wxPending = false;
        wxOk = ok;
        wxCode = code;
        wxTemp = tempC;
        if (view != null) view.invalidate();
    }

    // ───────────────────────── 地图 / 导航 ─────────────────────────

    private boolean launch(String pkg) {
        Intent i = pm.getLaunchIntentForPackage(pkg);
        if (i == null) return false;
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivity(i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private void openNav() {
        if (launch(navPkg())) return;
        new AlertDialog.Builder(this)
                .setTitle("没有找到高德地图车机版")
                .setMessage("方法一：用电脑打开 amapauto.com/download 下载安装包，拷到 U 盘插到车机上，再点「安装」。\n"
                        + "  · 车镜版 V5.6.0（79 MB，轻量，适合小内存车机，也带手车互联）\n"
                        + "  · 车机版 V9.1.0（128 MB；V9.1 以上不支持 32 位车机）\n\n"
                        + "方法二：车机如果已有别的导航，点「选择其它应用」。")
                .setPositiveButton("安装", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { pickApk(); }
                })
                .setNeutralButton("选择其它应用", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { askPick(0); }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void openPhone() {
        AppInfo a = phone();
        if (a != null && Apps.open(this, a)) return;
        Toast.makeText(this, "先选择车机的手机互联应用", Toast.LENGTH_SHORT).show();
        askPick(1);
    }

    /** 在车机存储和常见 U 盘挂载点里找 APK，高德的包排最前。 */
    private void pickApk() {
        final List<File> apks = scanApks();
        if (apks.isEmpty()) {
            Toast.makeText(this, "没有找到安装包：请把高德安装包拷到车机存储或 U 盘后重试", Toast.LENGTH_LONG).show();
            return;
        }
        String[] items = new String[apks.size()];
        for (int i = 0; i < apks.size(); i++) {
            File f = apks.get(i);
            String pkg = apkPackage(f);
            String ver = apkVersion(f);
            items[i] = (isAmap(pkg) ? "★ " : "") + f.getName()
                    + (pkg != null ? "\n" + pkg + (ver != null ? "  " + ver : "") : "");
        }
        new AlertDialog.Builder(this)
                .setTitle("选择要安装的安装包")
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) { install(apks.get(which)); }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private List<File> scanApks() {
        ArrayList<File> out = new ArrayList<File>();
        Set<String> seen = new HashSet<String>();
        String ext = Environment.getExternalStorageDirectory().getPath();
        String[] roots = {ext, "/storage/external_storage", "/mnt/usb_storage", "/mnt/usb_host",
                "/mnt/udisk", "/mnt/media_rw", "/storage/usbdisk", "/mnt/ext_sd", "/mnt/sdcard2", "/storage/sdcard1"};
        for (String r : roots) scanDir(new File(r), out, seen, 0);
        ArrayList<File> amap = new ArrayList<File>(), rest = new ArrayList<File>();
        for (File f : out) (isAmap(apkPackage(f)) ? amap : rest).add(f);
        amap.addAll(rest);
        return amap;
    }

    private void scanDir(File d, List<File> out, Set<String> seen, int depth) {
        if (out.size() >= 80 || depth > 2) return;
        File[] fs = d.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (out.size() >= 80) return;
            if (f.isDirectory()) {
                String n = f.getName();
                if (depth < 2 && !n.startsWith(".") && !"Android".equals(n) && !"obb".equals(n)) scanDir(f, out, seen, depth + 1);
            } else if (f.getName().toLowerCase(Locale.US).endsWith(".apk")) {
                try {
                    if (seen.add(f.getCanonicalPath())) out.add(f);
                } catch (IOException ignored) { }
            }
        }
    }

    private PackageInfo apkInfo(File f) {
        try { return pm.getPackageArchiveInfo(f.getAbsolutePath(), 0); } catch (Throwable t) { return null; }
    }

    private String apkPackage(File f) {
        PackageInfo pi = apkInfo(f);
        return pi == null ? null : pi.packageName;
    }

    private String apkVersion(File f) {
        PackageInfo pi = apkInfo(f);
        return pi == null || pi.versionName == null ? null : pi.versionName;
    }

    /** 调起系统安装器；安装与否仍由系统弹窗让用户确认。 */
    private void install(File f) {
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(Uri.fromFile(f), "application/vnd.android.package-archive");
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, "打不开系统安装器，请用车机自带的文件管理器打开这个 APK", Toast.LENGTH_LONG).show();
        }
    }

    // ───────────────────────── 选择应用 ─────────────────────────

    private void askPick(int target) {
        pickTarget = target <= 1 ? target : 100 + target;
        Intent i = new Intent(this, DrawerActivity.class);
        i.putExtra("pick", true);
        startActivityForResult(i, REQ_PICK);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK || res != RESULT_OK || data == null) return;
        String enc = data.getStringExtra("app");
        if (pickTarget == 0) {
            AppInfo a = AppInfo.parse(enc);
            if (a == null) Prefs.del(this, "navPkg");
            else Prefs.put(this, "navPkg", a.pkg);
        } else if (pickTarget == 1) {
            if (AppInfo.parse(enc) == null) Prefs.del(this, "phone");
            else Prefs.put(this, "phone", enc);
        } else if (pickTarget >= 100) {
            Dock.setApp(this, pickTarget - 100, AppInfo.parse(enc));
        } else if (pickTarget == PICK_BT) {
            if (AppInfo.parse(enc) == null) Prefs.del(this, "btAudio");
            else Prefs.put(this, "btAudio", enc);
        }
        pickTarget = -1;
        if (view != null) view.invalidate();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_LOC && res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) {
            try { stopService(new Intent(this, TripService.class)); } catch (Throwable ignored) { }
            TripService.ensure(this);
        }
    }

    @Override
    public void onBackPressed() {
        Intent home = new Intent(Intent.ACTION_MAIN);
        home.addCategory(Intent.CATEGORY_HOME);
        home.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(Intent.createChooser(home, "切换桌面（不选则留在 Halo）"));
    }
}
