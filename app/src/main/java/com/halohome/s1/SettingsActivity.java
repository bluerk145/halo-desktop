package com.halohome.s1;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class SettingsActivity extends Activity {

    private static final String[] BG = {"原厂蓝调（中间亮、四周暗）", "钴蓝暖光（深蓝 + 暖光）", "极光晕染（紫 + 橙红）"};
    private static final String[] LIGHT = {"自动（06–18 点浅色，其余深色）", "始终浅色", "始终深色"};
    private static final String[] TOD = {"自动（按时段）", "白天", "黄昏", "夜晚", "按日出日落"};
    private static final String[] ONOFF = {"开", "关"};
    private static final String[] RENDER = {"硬件加速", "软件渲染"};
    private static final String[] UNITS = {"km/h", "mph"};
    private static final int REQ_NAV = 30, REQ_PHONE = 31, REQ_BT = 32;

    private Button navBtn, phoneBtn, homeBtn, btBtn;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFF0E1B35);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(22), dp(22), dp(22), dp(30));
        sv.addView(root);
        setContentView(sv);

        TextView t = new TextView(this);
        t.setText("Halo 桌面 · 设置");
        t.setTextColor(0xFFF4F8FD);
        t.setTextSize(24);
        root.addView(t, lpTop(0));

        row(root, "明暗", LIGHT, Prefs.i(this, "light", 0), "light");
        row(root, "时段配色", TOD, Prefs.i(this, "tod", 0), "tod");
        row(root, "背景风格", BG, Math.max(0, Math.min(2, Prefs.i(this, "bg", 1))), "bg");
        cyc(root, "速度单位", UNITS, "mph".equals(Prefs.s(this, "unit", "km/h")) ? 1 : 0, new Setter() {
            public int get() { return "mph".equals(Prefs.s(SettingsActivity.this, "unit", "km/h")) ? 1 : 0; }
            public void set(int v) { Prefs.put(SettingsActivity.this, "unit", UNITS[v]); }
        });
        toggle(root, "天气 (Open-Meteo)", "weather", true, ONOFF);
        final String[] cityNames = new String[MainActivity.CITIES.length + 1];
        cityNames[0] = MainActivity.CITY_AUTO;
        for (int i = 0; i < MainActivity.CITIES.length; i++) cityNames[i + 1] = MainActivity.CITIES[i][0];
        cyc(root, "天气城市（无 GPS 时用）", cityNames, Prefs.i(this, "city", 0), new Setter() {
            public int get() { return Math.max(0, Math.min(cityNames.length - 1, Prefs.i(SettingsActivity.this, "city", 0))); }
            public void set(int v) { Prefs.putI(SettingsActivity.this, "city", v); }
        });
        toggle(root, "渲染方式", "swrender", false, RENDER);
        toggle(root, "开机自启", "boot", true, ONOFF);
        homeBtn = wide(root, 16);
        homeBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { MainActivity.requestHome(SettingsActivity.this); }
        });
        toggle(root, "开机直接进导航", "bootNav", false, ONOFF);
        toggle(root, "开机切到蓝牙音频并停止收音机", "bootBt", true, ONOFF);
        row(root, "功能栏按键数量", new String[]{"6 个（推荐）", "8 个", "10 个"}, Prefs.i(this, "dockCountIdx", 0), "dockCountIdx");
        TextView dockReset = new TextView(this);
        dockReset.setText("功能栏恢复默认布局（6 个）");
        dockReset.setTextSize(16);
        dockReset.setPadding(24, 18, 24, 18);
        dockReset.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { Dock.reset(SettingsActivity.this); Toast.makeText(SettingsActivity.this, "功能栏已恢复默认", Toast.LENGTH_SHORT).show(); }
        });
        root.addView(dockReset);

        navBtn = wide(root, 22);
        navBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivityForResult(new Intent(SettingsActivity.this, DrawerActivity.class).putExtra("pick", true), REQ_NAV);
            }
        });
        phoneBtn = wide(root, 10);
        phoneBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivityForResult(new Intent(SettingsActivity.this, DrawerActivity.class).putExtra("pick", true), REQ_PHONE);
            }
        });
        btBtn = wide(root, 10);
        btBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivityForResult(new Intent(SettingsActivity.this, DrawerActivity.class).putExtra("pick", true), REQ_BT);
            }
        });
        Button clr = wide(root, 10);
        clr.setText("清空四个快捷键（长按桌面底部快捷键可重新设置）");
        clr.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                for (int i = MainActivity.QUICK_FIRST; i <= MainActivity.QUICK_LAST; i++) Prefs.del(SettingsActivity.this, "quick" + i);
                toast("快捷键已清空");
            }
        });
        Button reset = wide(root, 10);
        reset.setText("地图按钮恢复为自动识别高德（车机版 / 车镜版）");
        reset.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Prefs.del(SettingsActivity.this, "navPkg");
                refresh();
            }
        });
        LinearLayout rl = new LinearLayout(this);
        rl.setOrientation(LinearLayout.HORIZONTAL);
        Button trip = new Button(this);
        trip.setText("本次行程清零");
        trip.setTextColor(0xFFFFFFFF);
        trip.setBackgroundColor(0xFF1C4372);
        trip.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                TripService.resetTrip(SettingsActivity.this);
                toast("行程已清零");
            }
        });
        rl.addView(trip, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button total = new Button(this);
        total.setText("总里程清零");
        total.setTextColor(0xFFFFFFFF);
        total.setBackgroundColor(0xFF1C4372);
        total.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                TripService.resetTotal(SettingsActivity.this);
                toast("总里程已清零");
            }
        });
        rl.addView(total, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(rl, lpTop(10));
        refresh();

        TextView about = new TextView(this);
        about.setText("Halo 桌面 3.0 · 吉利远景S1 2018 款（Android 4.4.1）\n"
                + "· 底部 dock：「地图」直接进高德导航；「手机互联」打开车机自带的互联应用；长按可更换。\n"
                + "· 左侧数据块：行程 / 行驶时间 / 平均速度 / 海拔，由后台服务持续统计（导航时也在记）。\n"
                + "  长按「行程」或「行驶时间」可清零；停车 30 分钟后再出发自动算新行程。\n"
                + "· 音乐卡片：点卡片直接打开蓝牙音频；右侧三个小圆键是上一首 / 播放暂停 / 下一首。\n"
                + "· 开机音源：开机后自动打开蓝牙音频页面让车机切到蓝牙音源，并向收音机发送停止指令；\n"
                + "  收音机在后台运行时会被结束（在前台时不影响）；桌面在前台时每 15 秒清理一次。\n"
                + "· 背景：Halo 光晕背景；把图片命名为 background.png 或 background.jpg 放到 /sdcard/Halo桌面/ 可换成自己的壁纸。\n"
                + "· 画面花屏、闪烁时：渲染方式 → 软件渲染。\n"
                + "主题布局参照 StradaOS（GPLv3）的 Halo 主题，本项目独立实现。");
        about.setTextColor(0xFFAFC0D8);
        about.setTextSize(14);
        about.setLineSpacing(dp(4), 1f);
        root.addView(about, lpTop(24));

        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    private interface Setter { int get(); void set(int v); }

    private void refresh() {
        PackageManager pm = getPackageManager();
        String nav = MainActivity.navPkg(this, pm);
        String navLabel = nav;
        try {
            ApplicationInfo ai = pm.getApplicationInfo(nav, 0);
            CharSequence l = ai.loadLabel(pm);
            if (l != null) navLabel = l.toString();
        } catch (Throwable ignored) { }
        homeBtn.setText(MainActivity.isDefaultHome(this)
                ? "默认桌面：已经是 Halo（主屏幕）"
                : "设为默认桌面（主屏幕）—— 点此申请");
        boolean navOk = pm.getLaunchIntentForPackage(nav) != null;
        navBtn.setText("地图按钮打开：" + navLabel + (navOk ? "" : "（未安装）"));

        AppInfo a = AppInfo.parse(Prefs.s(this, "phone", null));
        phoneBtn.setText("手机互联应用：" + (a == null ? "未设置，点此选择" : a.label));
        AppInfo b = AppInfo.parse(Prefs.s(this, "btAudio", null));
        btBtn.setText("音乐卡片打开的蓝牙音频：" + (b == null ? "未识别，点此选择" : b.label));
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        String enc = data.getStringExtra("app");
        if (req == REQ_NAV) {
            AppInfo a = AppInfo.parse(enc);
            if (a == null) Prefs.del(this, "navPkg");
            else Prefs.put(this, "navPkg", a.pkg);
        } else if (req == REQ_PHONE) {
            if (AppInfo.parse(enc) == null) Prefs.del(this, "phone");
            else Prefs.put(this, "phone", enc);
        } else if (req == REQ_BT) {
            if (AppInfo.parse(enc) == null) Prefs.del(this, "btAudio");
            else Prefs.put(this, "btAudio", enc);
        }
        refresh();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private Button wide(LinearLayout root, int top) {
        Button b = new Button(this);
        b.setTextColor(0xFFFFFFFF);
        b.setBackgroundColor(0xFF1C4372);
        b.setSingleLine(false);
        b.setMaxLines(2);
        root.addView(b, lpTop(top));
        return b;
    }

    private Button line(LinearLayout root, String label) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(0xFFF4F8FD);
        tv.setTextSize(17);
        l.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button btn = new Button(this);
        btn.setTextColor(0xFFFFFFFF);
        btn.setBackgroundColor(0xFF1C4372);
        l.addView(btn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(l, lpTop(16));
        return btn;
    }

    private void toggle(LinearLayout root, String label, final String key, boolean def, final String[] values) {
        final Button btn = line(root, label);
        btn.setText(Prefs.b(this, key, def) ? values[0] : values[1]);
        btn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                boolean on = !Prefs.b(SettingsActivity.this, key, def);
                Prefs.putB(SettingsActivity.this, key, on);
                btn.setText(on ? values[0] : values[1]);
            }
        });
    }

    private void row(LinearLayout root, String label, final String[] values, int idx, final String key) {
        final Button btn = line(root, label);
        btn.setText(values[Math.max(0, Math.min(values.length - 1, idx))]);
        btn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                int next = (Prefs.i(SettingsActivity.this, key, 0) + 1) % values.length;
                Prefs.putI(SettingsActivity.this, key, next);
                btn.setText(values[next]);
            }
        });
    }

    private void cyc(LinearLayout root, String label, final String[] values, int idx, final Setter s) {
        final Button btn = line(root, label);
        btn.setText(values[Math.max(0, Math.min(values.length - 1, idx))]);
        btn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                int next = (s.get() + 1) % values.length;
                s.set(next);
                btn.setText(values[next]);
            }
        });
    }

    private LinearLayout.LayoutParams lpTop(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(top);
        return lp;
    }

    private int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
}
