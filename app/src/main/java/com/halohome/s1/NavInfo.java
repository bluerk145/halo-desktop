package com.halohome.s1;

import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;

/**
 * 高德车机版的导航数据（仪表接口）。
 * 高德车机版 / 车镜版内置一个对外导出的内容提供器 com.autonavi.amapauto.provider.cluster
 * （代码里的 ClusterContentProvider），把下一转向、剩余距离、路名、限速等给车机仪表用。
 * 它不主动推送，这里定时查询；返回的列名按名字解析（iconId / segRemainDis / routeRemainDis /
 * routeRemainTime / curRoadName / nextRoadName / nextNextRoadName / limitedSpeed / naviStatus …）。
 */
final class NavInfo {
    static final String AUTHORITY = "com.autonavi.amapauto.provider.cluster";
    private static final String[] PATHS = {"", "/navistate", "/tbt_info", "/navi_status", "/navi", "/cluster"};

    private static final HashMap<String, String> data = new HashMap<String, String>();
    static volatile String scanReport = "";   // 适配层 key 扫描结果（诊断用）
    private static final StringBuilder pushLog = new StringBuilder();
    private static int pushCount;
    public static volatile String pushStatus = "";

    // ───────────── 标准广播协议：高德车机版 → 车机系统 ─────────────
    // 高德用 action com.autonavi.amapauto.AUTONAVI_STANDARD_BROADCAST_SEND 发广播，KEY_TYPE 区分消息：
    //   10001 导航信息（整包转发）· 10019 应用状态(EXTRA_STATE) · 10056 道路信息(EXTRA_ROAD_INFO)
    //   10065 定位(EXTRA_LOCATION_INFO) · 车道状态(EXTRA_DRIVE_WAY) · 其它
    static final String ACTION_STD = "com.autonavi.amapauto.AUTONAVI_STANDARD_BROADCAST_SEND";
    /** 高德车机版协议文档里的 action 不带包名前缀（CarIn 即监听此 action），两个都注册 */
    static final String ACTION_PLAIN = "AUTONAVI_STANDARD_BROADCAST_SEND";
    private static long lastGuideAt;
    private static final long GUIDE_STALE_MS = 25000L;

    /** 清掉广播带来的引导字段（导航结束或广播超时后），provider 路径的数据会在下次轮询重新填上 */
    private static void clearGuideKeys() {
        for (String k : new String[]{"iconId", "ICON", "segRemainDis", "SEG_REMAIN_DIS", "routeRemainDis", "ROUTE_REMAIN_DIS",
                "curStepRemainDis", "remainDis", "nextRoadName", "NEXT_ROAD_NAME", "curRoadName", "CUR_ROAD_NAME",
                "routeRemainTime", "ROUTE_REMAIN_TIME", "limitedSpeed", "LIMITED_SPEED", "naviStatus"}) data.remove(k);
    }
    private static BroadcastReceiver stdRx;
    private static volatile int bcCount;

    static synchronized void registerBroadcast(Context c) {
        if (stdRx != null) return;
        stdRx = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent i) { onBroadcast(i); }
        };
        try {
            IntentFilter f = new IntentFilter(ACTION_STD);
            f.addAction(ACTION_PLAIN);
            c.registerReceiver(stdRx, f);
        } catch (Throwable t) {
            lastError = "registerReceiver: " + t;
            stdRx = null;
        }
    }

    static synchronized void onBroadcast(Intent i) {
        bcCount++;
        int type = i.getIntExtra("KEY_TYPE", 0);
        Bundle b = i.getExtras();
        StringBuilder line = new StringBuilder("BC ").append(type);
        if (b != null) {
            for (String k : b.keySet()) {
                Object v = b.get(k);
                line.append(' ').append(k).append('=').append(v instanceof Bundle ? "{bundle}" : String.valueOf(v));
                if (line.length() > 260) { line.append('…'); break; }
            }
        }
        if (pushLog.length() < 6000) pushLog.insert(0, line.toString() + "\n");   // 最新在前
        pushStatus = "已收到广播 " + bcCount + " 条";
        if (b != null) {
            for (String k : b.keySet()) {
                Object v = b.get(k);
                try {
                    if (v instanceof Bundle) flattenBundle((Bundle) v);
                    else if (v instanceof String && ((String) v).trim().startsWith("{")) flatten((String) v);
                    else data.put(k, String.valueOf(v));
                } catch (Throwable ignored) { }
            }
        }
        at = System.currentTimeMillis();
        usedPath = "标准广播 " + i.getAction() + " KEY_TYPE=" + type;
        lastError = null;
        if (type == 10001) lastGuideAt = android.os.SystemClock.elapsedRealtime();
        if (type == 10019) {
            // EXTRA_STATE：8 开始导航 / 10 开始模拟；2 退出 / 9 结束 / 12 结束模拟 / 39 到达目的地
            try {
                int st = Integer.parseInt(String.valueOf(b.get("EXTRA_STATE")).trim());
        if (lastGuideAt > 0 && android.os.SystemClock.elapsedRealtime() - lastGuideAt > GUIDE_STALE_MS) clearGuideKeys();
            } catch (Throwable ignored) { }
        }
        computeActive();
    }

    private static void flattenBundle(Bundle b) {
        for (String k : b.keySet()) {
            Object v = b.get(k);
            if (v instanceof Bundle) flattenBundle((Bundle) v);
            else if (v instanceof String && ((String) v).trim().startsWith("{")) { try { flatten((String) v); } catch (Throwable ignored) { } }
            else data.put(k, String.valueOf(v));
        }
    }

    /** 高德推送过来的数据：记录日志，并把字符串按 JSON 解析进 data */
    static synchronized void push(int key, String type, String value) {
        pushCount++;
        if (pushLog.length() < 6000) pushLog.append(type).append(' ').append(key).append(" = ").append(value).append('\n');
        if (value == null) return;
        String v = value.trim();
        if (v.startsWith("{")) flatten(v);
        else if ("int".equals(type) || "bool".equals(type)) data.put("P" + key, v);
        else data.put("P" + key, v);
        at = System.currentTimeMillis();
        usedPath = "适配服务推送";
        computeActive();
        if (pushCount == 1 || pushCount % 20 == 0) pushStatus = "已收到 " + pushCount + " 次推送";
    }
    private static long scanAt;

    static synchronized void putRaw(String k, String v) { data.put(k, v); }
    static volatile long at;            // 最近一次拿到数据的时间
    static volatile boolean active;     // 正在导航（有路线）
    static volatile String lastError;   // 最近一次查询失败原因（诊断用）
    static volatile String usedPath = "";
    private NavInfo() { }

    /** 查询一次；拿到数据后按字段判断是否在导航 */
    private static final HashMap<String, Long> dead = new HashMap<String, Long>();   // 不存在的路径：60 秒后再试

    static synchronized void poll(Context c) {
        ContentResolver r = c.getContentResolver();
        long now = System.currentTimeMillis();
        for (String p : PATHS) {
            Long dd = dead.get(p);
            if (dd != null && now < dd) continue;
            Cursor cur = null;
            try {
                cur = r.query(Uri.parse("content://" + AUTHORITY + p), null, null, null, null);
                if (cur != null && cur.moveToFirst()) {
                    String[] cols = cur.getColumnNames();
                    data.clear();
                    for (int i = 0; i < cols.length; i++) {
                        String v;
                        try { v = cur.getString(i); } catch (Throwable t) { v = null; }
                        if (v == null) continue;
                        String k = cols[i];
                        int dot = k.lastIndexOf('.');
                        if (dot > 0 && dot < k.length() - 1) k = k.substring(dot + 1);
                        v = v.trim();
                        if (v.startsWith("{")) flatten(v);
                        else data.put(k, v);
                    }
                    usedPath = p;
                    lastError = null;
                    at = System.currentTimeMillis();
                    computeActive();
                    return;
                }
            } catch (Throwable t) {
                String msg = String.valueOf(t.getMessage());
                lastError = p + " " + t.getClass().getSimpleName() + ": " + msg;
                if (msg.contains("provider") || msg.contains("Unknown URL")) dead.put(p, now + 60000L);
            } finally {
                if (cur != null) try { cur.close(); } catch (Throwable ignored) { }
            }
        }
        // 仪表接口不存在或没有数据：走高德的适配服务（2.1.8 起各版本都有）
        pollAdapter(c);
    }

    /** 走适配服务：每 3 秒重扫一次有值的 key（数量很少），顺带解析 JSON 字符串 */
    private static synchronized void pollAdapter(Context c) {
        AmapAdapter.ensure(c);
        if (!AmapAdapter.connected) return;
        try {
            AmapAdapter.register();
            lastError = null;
            usedPath = "适配服务推送（已注册接收器）";
        } catch (Throwable t) {
            lastError = "adapter: " + t.getMessage();
        }
    }

    private static final java.util.HashSet<String> rawKeys = new java.util.HashSet<String>();

    private static void flatten(String json) {
        try {
            JSONObject o = new JSONObject(json);
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                Object v = o.opt(k);
                if (v != null) data.put(k, String.valueOf(v));
            }
        } catch (Throwable ignored) { }
    }

    private static void computeActive() {
        // 广播引导信息 25 秒没有更新：视为导航已结束（与 CarIn 相同的超时保护）
        if (lastGuideAt > 0 && android.os.SystemClock.elapsedRealtime() - lastGuideAt > GUIDE_STALE_MS) clearGuideKeys();
        String dist = get("segRemainDis", "routeRemainDis", "remainDis", "curStepRemainDis", "SEG_REMAIN_DIS", "ROUTE_REMAIN_DIS");
        String st = get("naviStatus", "navistate", "navState", "status", "state");
        boolean nav;
        if (st == null) {
            nav = dist != null;
        } else {
            String s = st.toLowerCase(Locale.US);
            try {
                int n = (int) Double.parseDouble(s);
                nav = n >= 2;                           // 0 空闲，1 巡航，2+ 导航中（按高德常用约定）
            } catch (NumberFormatException e) {
                nav = !(s.contains("idle") || s.contains("stop") || s.contains("end") || s.contains("cruise") || s.contains("normal"));
            }
            if (nav && dist == null) nav = get("iconId", "nextRoadName", "curRoadName", "ICON", "NEXT_ROAD_NAME", "CUR_ROAD_NAME") != null;
        }
        active = nav;
    }

    static String get(String... keys) {
        for (String k : keys) {
            String v = data.get(k);
            if (v != null && v.length() > 0) return v;
        }
        return null;
    }

    /** 适配服务连接状态（诊断用） */
    static String adapterStatus() {
        return AmapAdapter.connected ? "已连接" : (AmapAdapter.error != null ? AmapAdapter.error : "未连接");
    }

    /** 解析数字，失败返回 -1 */
    static int getInt(String... keys) {
        String v = get(keys);
        if (v == null) return -1;
        try {
            return (int) Math.round(Double.parseDouble(v.replaceAll("[^0-9.-]", "")));
        } catch (Throwable t) {
            return -1;
        }
    }

    private static int intOr0(String s) { try { return Integer.parseInt(s.trim()); } catch (Throwable t) { return 0; } }

    /** 车道信息：{车道数, 推荐车道位掩码}；无数据返回 null。字段格式按高德车机版广播的常见写法宽松解析 */
    static int[] lanes() {
        String n = get("drive_way_number", "driveWayNumber", "laneCount", "laneNum");
        if (n == null) return null;
        int count = intOr0(n);
        if (count <= 0 || count > 12) return null;
        int mask = 0;
        String a = get("trafficLaneAdvised", "drive_way_lane_Advised", "laneAdvised", "adviseLane");
        if (a != null) {
            a = a.trim();
            if (a.startsWith("[")) a = a.replaceAll("[\\[\\]\"{}", "");
            if (a.matches("[01]+") && a.length() == count) {           // 每车道一个 0/1
                for (int i = 0; i < count; i++) if (a.charAt(i) == '1') mask |= 1 << i;
            } else if (a.contains(",")) {                              // 编号列表
                for (String p : a.split(",")) { int v = intOr0(p); if (v >= 0 && v < count) mask |= 1 << v; }
            } else {                                                   // 单个数字：小于车道数视为单个编号，否则视为位掩码
                int v = intOr0(a);
                if (v > 0 && v < count) mask = 1 << v; else if (v > 0) mask = v;
            }
        }
        return new int[]{count, mask};
    }

    /** 红绿灯：{状态, 剩余秒数, 距离(米)}；无数据返回 null。状态 1 红 / 2 绿 / 3 黄（按高德常见取值） */
    static int[] light() {
        String s = get("trafficLightStatus", "traffic_light_status", "lightStatus", "trafficLight");
        if (s == null) return null;
        int st = intOr0(s);
        if (st <= 0) return null;
        return new int[]{st, intOr0(String.valueOf(get("trafficLightTime", "trafficLightRemainTime", "lightTime", "trafficLightCountdown"))),
                intOr0(String.valueOf(get("trafficLightDist", "trafficLightDistance", "lightDist")))};
    }

    static boolean fresh() { return at > 0 && System.currentTimeMillis() - at < 20000; }

    /** 桌面此刻是否应该显示导航面板 */
    static boolean showing() { return fresh() && active; }

}
