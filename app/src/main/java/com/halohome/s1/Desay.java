package com.halohome.s1;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;

/**
 * 德赛西威（Desay SV）车机适配层：
 *  - 吉利多媒体（com.desaysv_automotive.geelymediamanager）主入口支持 modeAction，可直接进入蓝牙音乐 / 收音机等页面；
 *  - 蓝牙是德赛 "anw" 协议栈，连接状态通过它自己的广播发布，标准 A2DP 查询不一定准确。
 * 其它品牌车机上这里的方法都安全地返回 false / 不参与判断。
 */
final class Desay {
    private Desay() { }

    static final String MEDIA_PKG = "com.desaysv_automotive.geelymediamanager";
    static final String BT = "com.desay_svautomotive.modeAction.BTMUSIC";
    static final String RADIO = "com.desay_svautomotive.modeAction.RADIO";
    static final String LOCAL_MUSIC = "com.desay_svautomotive.modeAction.LOCALMUSIC";
    static final String USB1 = "com.desay_svautomotive.modeAction.USB1MUSIC";
    static final String USB2 = "com.desay_svautomotive.modeAction.USB2MUSIC";
    /** anw 蓝牙协议栈的连接状态广播 */
    static final String BT_STATUS_ACTION = "android.bluetooth.anw.action.CONNECT_STATUS";

    /** -1 未知（非德赛车机），0 未连接，1 已连接 */
    private static volatile int btState = -1;

    /** 用模式动作打开多媒体的对应页面；车机上没有该应用时返回 false */
    static boolean openMode(Context c, String action) {
        try {
            Intent i = new Intent(action).setPackage(MEDIA_PKG);
            if (c.getPackageManager().resolveActivity(i, 0) == null) return false;
            c.startActivity(i);
            return true;
        } catch (Throwable t) { return false; }
    }

    /** 解析蓝牙连接状态广播（标准 action 与德赛 anw action 都可传入） */
    static void parseBt(Intent i) {
        if (i == null || i.getExtras() == null) return;
        try {
            for (String k : i.getExtras().keySet()) {
                String lk = k.toLowerCase(java.util.Locale.US);
                if (!lk.contains("connect") && !lk.contains("state") && !lk.contains("status")) continue;
                int val = i.getIntExtra(k, -1);
                if (val < 0) continue;
                if (k.equals("android.bluetooth.device.extra.CONNECTION_STATE") || k.equals("android.bluetooth.adapter.extra.CONNECTION_STATE")) {
                    btState = val == BluetoothAdapter.STATE_CONNECTED || val == BluetoothProfile.STATE_CONNECTED ? 1 : 0;
                } else {
                    btState = val != 0 ? 1 : 0;   // 德赛协议栈：非零视为已连接
                }
            }
        } catch (Throwable ignored) { }
    }

    static boolean btConnected() { return btState == 1; }

    // ── 多媒体联动：歌曲信息与播放状态 ──
    static volatile String mediaTitle = "";
    static volatile String mediaArtist = "";
    static volatile int mediaStatus = -1;
    static volatile boolean mediaPlaying;   // 车机多媒体上报的播放状态（isMusicPlay）
    private static boolean mediaRegistered;
    private static Boolean installed;

    /** 车机上是否装有吉利多媒体（结果缓存） */
    static boolean installed(Context c) {
        if (installed == null) {
            try { c.getPackageManager().getPackageInfo(MEDIA_PKG, 0); installed = Boolean.TRUE; }
            catch (Throwable t) { installed = Boolean.FALSE; }
        }
        return installed;
    }

    static void registerMedia(Context c) {
        if (mediaRegistered) return;
        try {
            IntentFilter f = new IntentFilter();
            f.addAction("com.desay.update_music_info");
            f.addAction("com.desay.BTPlayStatus");
            f.addAction("com.desay.BTPlayStreamStatus");
            f.addAction("android.bluetooth.anw.action.A2DP_PLAYSTATUS");
            c.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context ctx, Intent i) { parseMedia(i); }
            }, f);
            mediaRegistered = true;
        } catch (Throwable ignored) { }
    }

    private static String str(Intent i, String... keys) {
        for (String k : keys) { String v = i.getStringExtra(k); if (v != null && v.trim().length() > 0) return v.trim(); }
        return "";
    }

    /** 字段名按常见写法宽松匹配（不同版本的多媒体应用字段名不一致） */
    private static void parseMedia(Intent i) {
        if (i == null) return;
        String act = String.valueOf(i.getAction());
        if (act.contains("music_info")) {
            String title = str(i, "title", "TITLE", "Title", "musicName", "MUSIC_NAME", "song", "songName", "name");
            String artist = str(i, "author", "AUTHOR", "Author", "artist", "ARTIST", "Artist", "singer", "SINGER", "album", "ALBUM");
            if (title.length() > 0) mediaTitle = title;
            if (artist.length() > 0) mediaArtist = artist;
            try {   // 同一条广播里带 isMusicPlay=true/false
                for (String k : i.getExtras().keySet()) {
                    if (k.equalsIgnoreCase("isMusicPlay") || k.toLowerCase(java.util.Locale.US).contains("isplay")) {
                        Object v = i.getExtras().get(k);
                        if (v instanceof Boolean) mediaPlaying = (Boolean) v;
                        else if (v != null) mediaPlaying = v.toString().trim().equalsIgnoreCase("true");
                    }
                }
            } catch (Throwable ignored) { }
        } else {
            try {
                for (String k : i.getExtras().keySet()) {
                    String lk = k.toLowerCase(java.util.Locale.US);
                    if (lk.contains("status") || lk.contains("state") || lk.contains("play")) {
                        int v = i.getIntExtra(k, -1);
                        if (v >= 0) mediaStatus = v;
                    }
                }
            } catch (Throwable ignored) { }
        }
    }

}
