package com.halohome.s1;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.location.LocationListener;
import android.location.GnssStatus;
import android.location.GpsSatellite;
import android.location.GpsStatus;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Build;
import android.os.Looper;
import android.content.pm.PackageManager;

/**
 * 后台行程统计：桌面被高德盖住时也持续记录 GPS，
 * 累计 行程距离 / 行驶时间 / 总里程（保养用）/ 海拔 / 当前速度。
 * 数据每 30 秒落盘，断电不丢。
 */
public class TripService extends Service implements LocationListener {

    static volatile float speedKmh;
    /** G 值球：纵向（加减速）/ 横向（转弯）加速度，单位 g；由相邻 GPS 定位的速度差与航向差估算 */
    static volatile float gLong, gLat;
    private static float gLastV, gLastBearing;
    private static boolean gHasBearing;
    private static long gCalcMs;
    static volatile boolean fix;
    static volatile boolean gpsOn;
    static volatile double lat = Double.NaN, lon = Double.NaN, altitude = Double.NaN;
    private static long lastPosSaveMs;
    private static android.content.Context appCtx;
    static volatile double gpsLat = Double.NaN, gpsLon = Double.NaN;   // 只用 GPS 坐标累计里程
    static volatile float tripKm;      // 本次行程
    static volatile int tripSec;       // 本次行驶时间
    static volatile float totalKm;     // 总里程（保养计数用，不自动清零）
    static volatile long lastMoveMs;
    static volatile long lastGpsMs;          // 最近一次 GPS 定位时间
    static volatile int satView, satUsed;    // 可见卫星数 / 已用于定位的卫星数
    static volatile boolean permFine = true; // 是否有精确定位权限（Android 6+ 运行时权限）
    private static volatile TripService instance;
    private boolean gpsReg;
    private long navPollAt;
    private final Runnable navPoll = new Runnable() { public void run() { try { NavInfo.poll(TripService.this); } catch (Throwable ignored) { } } };
    private boolean amapInstalled;
    private android.database.ContentObserver navObs;
    private Object gnssCb;
    private GpsStatus.Listener gpsL;

    private static final long NEW_TRIP_AFTER_MS = 30L * 60 * 1000;
    private LocationManager lm;
    private Looper looper;
    private Handler h;
    private final Runnable tick = new Runnable() {
        public void run() {
            long now = System.currentTimeMillis();
            if (now - gCalcMs > 2500L) { gLong *= 0.7f; gLat *= 0.7f; }   // 没有新的定位时逐渐回零
            if (fix && now - lastGpsMs > 15000L) { fix = false; speedKmh = 0; }   // 15 秒没有 GPS 更新视为信号丢失
            if (now - navPollAt > (NavInfo.active ? 3000L : 6000L)) {
                navPollAt = now;
                if (amapInstalled) h.post(navPoll);
            }
            if (speedKmh > 3) {
                if (lastMoveMs > 0 && now - lastMoveMs > NEW_TRIP_AFTER_MS && tripKm > 0.2f) {
                    tripKm = 0;
                    tripSec = 0;
                }
                tripSec++;
                lastMoveMs = now;
            }
            h.postDelayed(this, 1000);
        }
    };
    private final Runnable save = new Runnable() {
        public void run() {
            persist(TripService.this);
            h.postDelayed(this, 30000);
        }
    };

    public static void ensure(Context c) {
        try { c.startService(new Intent(c, TripService.class)); } catch (Throwable ignored) { }
    }

    /** 桌面回到前台时刷新 GPS 开关 / 权限状态，必要时重新订阅 */
    public static void poll(Context c) {
        TripService s = instance;
        if (s != null) s.refresh(c);
    }

    private static boolean checkFine(Context c) {
        if (Build.VERSION.SDK_INT < 23) return true;
        try {
            return c.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private void refresh(Context c) {
        try { gpsOn = lm.isProviderEnabled(LocationManager.GPS_PROVIDER); } catch (Throwable e) { gpsOn = false; }
        permFine = checkFine(c);
        if (gpsOn && permFine && !gpsReg) requestGps();
    }

    private void requestGps() {
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, looper);
            gpsReg = true;
        } catch (Throwable t) {
            permFine = false;
            gpsReg = false;
        }
    }

    /** 每 3 秒查询一次高德的仪表数据接口；高德未安装时不查 */
    private void startNavInfo() {
        try {
            amapInstalled = false;
            for (String p : MainActivity.AMAP_PKGS) {
                if (getPackageManager().getLaunchIntentForPackage(p) != null) amapInstalled = true;
            }
        } catch (Throwable ignored) { }
        if (!amapInstalled) return;
        NavInfo.registerBroadcast(this);
        try {
            navObs = new android.database.ContentObserver(h) {
                @Override
                public void onChange(boolean selfChange) {
                    NavInfo.poll(TripService.this);
                }
            };
            getContentResolver().registerContentObserver(android.net.Uri.parse("content://" + NavInfo.AUTHORITY), true, navObs);
        } catch (Throwable ignored) { }
        NavInfo.poll(this);
    }

    /** 卫星数量：Android 7+ 用 GnssStatus，更早用 GpsStatus */
    private void startSatellites() {
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                gnssCb = new GnssStatus.Callback() {
                    @Override
                    public void onSatelliteStatusChanged(GnssStatus s) {
                        int n = s.getSatelliteCount(), u = 0;
                        for (int i = 0; i < n; i++) if (s.usedInFix(i)) u++;
                        satView = n;
                        satUsed = u;
                    }
                };
                lm.registerGnssStatusCallback((GnssStatus.Callback) gnssCb, h);
            } else {
                gpsL = new GpsStatus.Listener() {
                    public void onGpsStatusChanged(int event) {
                        if (event != GpsStatus.GPS_EVENT_SATELLITE_STATUS) return;
                        try {
                            GpsStatus st = lm.getGpsStatus(null);
                            int n = 0, u = 0;
                            for (GpsSatellite sat : st.getSatellites()) {
                                n++;
                                if (sat.usedInFix()) u++;
                            }
                            satView = n;
                            satUsed = u;
                        } catch (Throwable ignored) { }
                    }
                };
                lm.addGpsStatusListener(gpsL);
            }
        } catch (Throwable ignored) { }
    }

    public static void load(Context c) {
        tripKm = Prefs.sp(c).getFloat("tripKm", 0f);
        tripSec = Prefs.i(c, "tripSec", 0);
        totalKm = Prefs.sp(c).getFloat("totalKm", 0f);
        lastMoveMs = Prefs.sp(c).getLong("tripAt", 0L);
        // 上次位置：开机时先用于天气坐标、海拔等，等 GPS 定位后自动覆盖
        if (Double.isNaN(lat)) {
            lat = Prefs.sp(c).getFloat("lastLat", Float.NaN);
            lon = Prefs.sp(c).getFloat("lastLon", Float.NaN);
        }
    }

    public static void persist(Context c) {
        Prefs.sp(c).edit()
                .putFloat("tripKm", tripKm).putInt("tripSec", tripSec)
                .putFloat("totalKm", totalKm).putLong("tripAt", lastMoveMs)
                .apply();
    }

    public static void resetTrip(Context c) {
        tripKm = 0;
        tripSec = 0;
        persist(c);
    }

    public static void resetTotal(Context c) {
        totalKm = 0;
        persist(c);
    }

    @Override
    public void onCreate() {
        appCtx = getApplicationContext();
        super.onCreate();
        HandlerThread t = new HandlerThread("trip");
        t.start();
        looper = t.getLooper();
        h = new Handler(looper);
        load(this);
        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        instance = this;
        refresh(this);
        startSatellites();
        startNavInfo();
        // 网络定位只用来给天气 / 日出日落提供坐标，不参与里程统计
        try { lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 15000L, 0f, this, looper); } catch (Throwable ignored) { }
        h.post(tick);
        h.postDelayed(save, 30000);
    }

    @Override
    public int onStartCommand(Intent i, int f, int id) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        try { lm.removeUpdates(this); } catch (Throwable ignored) { }
        try {
            if (gnssCb != null) lm.unregisterGnssStatusCallback((GnssStatus.Callback) gnssCb);
            if (gpsL != null) lm.removeGpsStatusListener(gpsL);
        } catch (Throwable ignored) { }
        try { if (navObs != null) getContentResolver().unregisterContentObserver(navObs); } catch (Throwable ignored) { }
        instance = null;
        h.removeCallbacksAndMessages(null);
        persist(this);
        looper.quit();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) { return null; }

    public void onLocationChanged(Location loc) {
        if (loc == null) return;
        double la = loc.getLatitude(), lo = loc.getLongitude();
        if (LocationManager.GPS_PROVIDER.equals(loc.getProvider())) {
            if (!Double.isNaN(gpsLat)) {
                float[] d = new float[1];
                Location.distanceBetween(gpsLat, gpsLon, la, lo, d);
                if (d[0] > 0 && d[0] < 800) {
                    tripKm += d[0] / 1000f;
                    totalKm += d[0] / 1000f;
                }
            }
            gpsLat = la;
            gpsLon = lo;
            speedKmh = loc.hasSpeed() ? Math.max(0f, loc.getSpeed() * 3.6f) : 0f;
            altitude = loc.hasAltitude() ? loc.getAltitude() : Double.NaN;
            lastGpsMs = System.currentTimeMillis();
            // G 值：a = Δv / Δt（纵向），a = v · Δθ / Δt（横向），指数平滑
            long gNow = lastGpsMs;
            float gv = speedKmh / 3.6f;
            boolean gb = loc.hasBearing();
            if (gCalcMs > 0 && gNow > gCalcMs && gNow - gCalcMs < 3000L && gb && gHasBearing) {
                float dt = (gNow - gCalcMs) / 1000f;
                float al = (gv - gLastV) / dt;
                float dth = loc.getBearing() - gLastBearing;
                if (dth > 180) dth -= 360; else if (dth < -180) dth += 360;
                float at = gv * (float) Math.toRadians(dth) / dt;
                gLong = gLong * 0.6f + Math.max(-1f, Math.min(1f, al / 9.81f)) * 0.4f;
                gLat = gLat * 0.6f + Math.max(-1f, Math.min(1f, at / 9.81f)) * 0.4f;
            }
            gLastV = gv; gLastBearing = gb ? loc.getBearing() : 0f; gHasBearing = gb; gCalcMs = gNow;
            fix = true;
        }
        lat = la;
        lon = lo;
        // 每分钟最多保存一次，供下次开机立即使用
        long nowMs = System.currentTimeMillis();
        if (!Double.isNaN(la) && nowMs - lastPosSaveMs > 60000L) {
            lastPosSaveMs = nowMs;
            try {
                if (appCtx == null) appCtx = getApplicationContext();
                Prefs.sp(appCtx).edit().putFloat("lastLat", (float) la).putFloat("lastLon", (float) lo).apply();
            } catch (Throwable ignored) { }
        }
    }

    public void onStatusChanged(String p, int s, Bundle e) { }
    public void onProviderEnabled(String p) { if (LocationManager.GPS_PROVIDER.equals(p)) gpsOn = true; }
    public void onProviderDisabled(String p) {
        if (LocationManager.GPS_PROVIDER.equals(p)) { gpsOn = false; fix = false; speedKmh = 0; }
    }
}
