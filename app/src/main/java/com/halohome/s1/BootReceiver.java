package com.halohome.s1;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

/**
 * 开机自启：启动行程统计服务，并把桌面拉到前台。部分车机开机几秒后会把原厂界面重新拉到前台，
 * 所以先在 1.5 秒后拉起一次，再在 7 秒后补一次（已设置开机直接进导航时不补，免得把导航盖掉）。
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        TripService.ensure(c);
        if (!Prefs.b(c, "boot", true)) return;
        final Context ctx = c;
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            public void run() { launch(ctx, false); }
        }, 1500L);
        if (!Prefs.b(c, "bootNav", false)) {
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                public void run() { launch(ctx, true); }
            }, 7000L);
        }
    }

    private static void launch(Context c, boolean again) {
        try {
            Intent m = new Intent(c, MainActivity.class);
            m.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            m.putExtra("boot", true);
            m.putExtra("bootAgain", again);
            c.startActivity(m);
        } catch (Throwable ignored) { }
    }
}
