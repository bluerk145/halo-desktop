package com.halohome.s1;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.SystemClock;
import android.view.KeyEvent;

import java.lang.reflect.Method;

/** 音乐控制：把媒体键发给当前播放器。Android 4.4 上三条路逐个尝试。 */
final class Media {
    private Media() { }

    static final int PREV = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
    static final int PLAY = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
    static final int NEXT = KeyEvent.KEYCODE_MEDIA_NEXT;

    static void send(Context c, int keycode) { send(c, keycode, false); }

    /** 德赛西威车机的蓝牙音乐应用（原厂桌面就是通过媒体会话向它发送播放/暂停指令） */
    static final String BT_PKG = "com.desay_svautomotive.svbt";

    static boolean btAppInstalled(Context c) {
        try { c.getPackageManager().getPackageInfo(BT_PKG, 0); return true; } catch (Throwable t) { return false; }
    }

    /** 把媒体键直接发给蓝牙音乐应用：手机暂停后需要恢复播放时使用 */
    static void sendToBt(Context c, int keycode) {
        if (!btAppInstalled(c)) { send(c, keycode); return; }
        long t = SystemClock.uptimeMillis();
        try {
            c.sendBroadcast(new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(BT_PKG)
                    .putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(t, t, KeyEvent.ACTION_DOWN, keycode, 0)));
            c.sendBroadcast(new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(BT_PKG)
                    .putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(t, t, KeyEvent.ACTION_UP, keycode, 0)));
        } catch (Throwable ignored) { send(c, keycode); }
    }

    /** sys=true：只走系统媒体键分发，不直接发给车机多媒体应用（用于排查多媒体应用对按键的额外处理） */
    static void send(Context c, final int keycode, boolean sys) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        long t = SystemClock.uptimeMillis();
        KeyEvent dn = new KeyEvent(t, t, KeyEvent.ACTION_DOWN, keycode, 0);
        KeyEvent up = new KeyEvent(t, t, KeyEvent.ACTION_UP, keycode, 0);
        // 0) 德赛西威车机：直接发给吉利多媒体的媒体按键接收器
        try {
            if (!sys && Desay.installed(c)) {
                Intent a = new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(Desay.MEDIA_PKG);
                a.putExtra(Intent.EXTRA_KEY_EVENT, dn);
                c.sendBroadcast(a);
                Intent b = new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(Desay.MEDIA_PKG);
                b.putExtra(Intent.EXTRA_KEY_EVENT, up);
                c.sendBroadcast(b);
                return;
            }
        } catch (Throwable ignored) { }
        // 1) AudioManager.dispatchMediaKeyEvent（4.4 为隐藏 API，反射可用）
        try {
            Method m = AudioManager.class.getMethod("dispatchMediaKeyEvent", KeyEvent.class);
            m.invoke(am, dn);
            m.invoke(am, up);
            return;
        } catch (Throwable ignored) { }
        // 2) Instrumentation 注入
        try {
            android.app.Instrumentation ins = new android.app.Instrumentation();
            ins.sendKeySync(dn);
            ins.sendKeySync(up);
            return;
        } catch (Throwable ignored) { }
        // 3) MEDIA_BUTTON 广播
        try {
            Intent i = new Intent(Intent.ACTION_MEDIA_BUTTON);
            i.putExtra(Intent.EXTRA_KEY_EVENT, dn);
            c.sendBroadcast(i);
            Intent j = new Intent(Intent.ACTION_MEDIA_BUTTON);
            j.putExtra(Intent.EXTRA_KEY_EVENT, up);
            c.sendBroadcast(j);
        } catch (Throwable ignored) { }
    }
}
