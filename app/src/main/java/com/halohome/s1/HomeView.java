package com.halohome.s1;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Halo 主题桌面（参照 StradaOS Halo 布局重绘）：左栏 数字时钟 + 四个数据块，
 * 中栏 270° 弧形车速表 + 音乐卡片，右栏 保养提醒 + 天气，底部 dock 栏（地图 / 手机互联 / 全部应用 / 设置）。
 * 全部用 Canvas 绘制，无 AndroidX，Android 4.4 一致。设计坐标：横屏 1024×600、竖屏 600×1024，等比缩放居中。
 */
final class HomeView extends View {

    interface Host {
        int todKind();
        boolean lightMode();
        String unit();
        float speed();
        float totalKm();
        int[] navLanes();
        int[] navLight();
        boolean gpsOn();
        boolean gpsFix();
        boolean permFine();
        int satView();
        int satUsed();
        float tripKm();
        int tripSec();
        float avgSpeed();
        double altitude();
        int battery();
        boolean weatherEnabled();
        String weatherText();
        Drawable dockIcon(int i);
        String dockLabel(int i);
        boolean dockReady(int i);
        void onDockTap(int i);
        void onDockLong(int i);
        void onPlayer(int keycode);
        String playerSub();
        boolean mediaPlaying();
        void onPlayerCardTap();
        void onPlayerCardLong();
        void onTripLong();
        void onWeatherTap();
        void onStatusTap();
        int dockCount();
        String dockFunc(int i);
        int btState();          // 0 无蓝牙 1 关 2 开 3 已连接
        int wifiState();        // 1 关 2 开 3 已连接
        void onBtTap();
        void onBtLong();
        void onWifiTap();
        void onWifiLong();
        void onGaugeTap();
        void onTotalLong();
        void onGaugeLong();
        boolean navActive();
        int navIcon();
        float navSegM();
        String navNextRoad();
        String navRound();
        float navRemainKm();
        int navRemainMin();
        int navLimit();
    }

    private static final int ACCENT = 0xFFFFB92E;   // 琥珀黄（与墨青底色形成黄蓝配色）
    private static final int PLAYER_D1 = 0xFFE85D9A, PLAYER_D2 = 0xFFF2A05A, PLAYER_L1 = 0xFFF07AA6, PLAYER_L2 = 0xFFFFB27A;

    private final Host host;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final DashPathEffect dash = new DashPathEffect(new float[]{10, 8}, 0);
    private final Typeface mono = Typeface.create("monospace", Typeface.BOLD);
    private final Typeface sans = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface sansB = Typeface.create("sans-serif", Typeface.BOLD);
    private final SimpleDateFormat fTime = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
    private final SimpleDateFormat fDate = new SimpleDateFormat("EEEE, M月d日", Locale.CHINA);

    private float rawW = 1, rawH = 1, k = 1, offX = 0, offY = 0, cw = 1024, ch = 600;
    private boolean portrait;
    private Bitmap bgBmp;
    private int bgT = -1, bgW = -1, bgH = -1;
    private boolean bgL;
    private int bgS = -1;   // 背景风格缓存键（对应设置里的「背景风格」）
    private long bgStamp = -2;

    private float cx, cy, R, statusX, statusBase;
    private final RectF rStatus = new RectF();
    private final RectF rWeather = new RectF(), rPlayer = new RectF(), rDock = new RectF(), oval = new RectF(), tmpF = new RectF();
    private final RectF[] rTile = {new RectF(), new RectF(), new RectF(), new RectF()};
    private final RectF[] rDockBtn = new RectF[Dock.MAX];
    private final RectF rBt = new RectF(), rWifi = new RectF();
    private final Path playPath = new Path();
    private final RectF rPlayKey = new RectF();   // 播放/暂停圆键（仅绘制用，整张卡片都可点）

    private final Handler h = new Handler(Looper.getMainLooper());
    private Runnable longRunnable;
    private boolean longFired;
    private int kind, idx;
    private float downX, downY;

    HomeView(Context c, Host host) {
        super(c);
        this.host = host;
        for (int i = 0; i < rDockBtn.length; i++) rDockBtn[i] = new RectF();
    }

    @Override
    protected void onSizeChanged(int w, int hh, int ow, int oh) {
        super.onSizeChanged(w, hh, ow, oh);
        rawW = w;
        rawH = hh;
        portrait = hh > w;
        cw = portrait ? 600 : 1024;
        ch = portrait ? 1024 : 600;
        k = Math.min(w / cw, hh / ch);
        offX = (w - cw * k) / 2f;
        offY = (hh - ch * k) / 2f;
        if (!portrait) {
            statusX = 1000; statusBase = 112;
            rStatus.set(640, 90, 1004, 124);
            rBt.set(640, 91, 672, 123); rWifi.set(682, 91, 714, 123);
            tiles(40, 236, 140, 68, 12);        // 左侧信息块：底边与表盘底部对齐
            cx = 512; cy = 242; R = 146;
            rPlayer.set(252, 410, 772, 492);
            rWeather.set(700, 264, 1000, 384);   // 右侧天气卡：底边与表盘底部对齐
            rTotal.set(700, 136, 1000, 256);      // 总里程卡：天气卡上方，与天气卡等宽
            rDock.set(100, 524, 924, 586);
        } else {
            statusX = 560; statusBase = 112;
            rStatus.set(200, 90, 564, 124);
            rBt.set(206, 91, 238, 123); rWifi.set(248, 91, 280, 123);
            tiles(40, 150, 252, 68, 12);
            cx = 300; cy = 468; R = 146;
            rPlayer.set(100, 636, 500, 718);
            rWeather.set(40, 736, 560, 856);
            rTotal.setEmpty();
            rDock.set(20, 956, 580, 1016);
        }
        lastDockN = -1;
        layoutDock();
        float pc = rPlayer.centerY();
        for (int i = 0; i < 3; i++) {
            float bx = rPlayer.right - 120 + i * 44;

        }
    }

    private final RectF rTotal = new RectF();   // 总里程卡（仅横屏）
    private int lastDockN = -1;

    /** 功能栏按键的触控区域：按键数量变化时重新计算（设置里改数量后不再错位） */
    private void layoutDock() {
        int dn = host.dockCount();
        if (dn == lastDockN) return;
        lastDockN = dn;
        for (RectF r : rDockBtn) r.setEmpty();
        float step = rDock.width() / dn;
        // 触控区域：横向平分整条功能栏，纵向比图标区域上下各多出一截，更容易点中
        float tTop = Math.max(0, rDock.top - 16), tBot = Math.min(ch, rDock.bottom + 10);
        for (int i = 0; i < dn && i < rDockBtn.length; i++) {
            float bx = rDock.left + step * (2 * i + 1) / 2f;
            rDockBtn[i].set(bx - step / 2, tTop, bx + step / 2, tBot);   // 每个按钮只占自己一格（之前写成了两格宽，右半边会被下一个按钮抢走）
        }
    }


    private void tiles(float x, float y, float w, float hh, float gap) {
        rTile[0].set(x, y, x + w, y + hh);
        rTile[1].set(x + w + gap, y, x + 2 * w + gap, y + hh);
        rTile[2].set(x, y + hh + gap, x + w, y + 2 * hh + gap);
        rTile[3].set(x + w + gap, y + hh + gap, x + 2 * w + gap, y + 2 * hh + gap);
    }

    // ───────────────────────── 绘制 ─────────────────────────

    private void txt(Canvas c, String s, float x, float y, float size, int color, Paint.Align al, Typeface tf) {
        tp.setTypeface(tf);
        tp.setTextSize(size);
        tp.setColor(color);
        tp.setTextAlign(al);
        c.drawText(s, x, y, tp);
    }

    private float measure(String s, float size, Typeface tf) {
        tp.setTypeface(tf);
        tp.setTextSize(size);
        return tp.measureText(s);
    }

    private static int alpha(int col, int a) { return (col & 0x00FFFFFF) | (a << 24); }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        layoutDock();
        int t = host.todKind();
        boolean l = host.lightMode();
        background(c, t, l);

        c.save();
        c.translate(offX, offY);
        c.scale(k, k);

        int col = Theme.text(t, l);
        clock(c, col);
        status(c, col);
        stats(c, col, l);
        if (host.navActive()) navPanel(c, col); else gauge(c, col);
        player(c, l);
        totalCard(c, col, l);
        laneStrip(c, col, l);
        weather(c, col, l);
        dock(c, col, l);
        hud(c, col, l);
        c.restore();
    }

    private static final String[] WALLS = {"background.png", "background.jpg", "background.jpeg"};
    private Bitmap wallBmp;
    private long wallStamp = -2;

    /** 可选壁纸：/sdcard/Halo桌面/background.png|jpg，换文件后自动刷新 */
    private Bitmap wallpaper() {
        long now = System.currentTimeMillis();
        if (now - wallStamp < 60000L && wallBmp != null) return wallBmp;
        File pick = null;
        try {
            File dir = new File("/sdcard/Halo桌面");
            File[] fs = dir.listFiles();
            if (fs != null) for (File f : fs) for (String n : WALLS) if (f.getName().equalsIgnoreCase(n)) pick = f;
        } catch (Throwable ignored) { }
        if (pick == null) {
            wallStamp = now;
            if (wallBmp != null) wallBmp.recycle();
            wallBmp = null;
            return null;
        }
        long st = pick.lastModified() + pick.length();
        if (st == wallStamp && wallBmp != null) return wallBmp;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(pick.getPath(), o);
            int sample = 1;
            while (o.outWidth / sample > 1600) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            Bitmap b = BitmapFactory.decodeFile(pick.getPath(), o);
            if (wallBmp != null) wallBmp.recycle();
            wallBmp = b;
            wallStamp = st;
        } catch (Throwable ignored) { }
        return wallBmp;
    }

    /**
     * Halo 主题背景：深色（或浅色）底色，右上角一大团粉紫色光晕、左下角一团蓝色光晕，
     * 这是 Halo 主题的标志性效果。若放了壁纸则先铺壁纸再压一层半透明底色，保证文字可读。
     */
    private void background(Canvas c, int t, boolean l) {
        int w = Math.max(1, (int) rawW), hh = Math.max(1, (int) rawH);
        Bitmap wall = wallpaper();
        long stamp = wall == null ? -1 : wallStamp;
        int bs = Prefs.i(getContext(), "bg", 1);   // 0 原厂蓝调 · 1 钴蓝暖光 · 2 极光晕染
        if (bgBmp == null || bgT != t || bgL != l || bgW != w || bgH != hh || bgStamp != stamp || bgS != bs) {
            Bitmap b = Bitmap.createBitmap(w, hh, Bitmap.Config.RGB_565);   // 不透明背景：16 位足够，内存减半
            Canvas bc = new Canvas(b);
            p.setShader(null);
            p.setPathEffect(null);
            p.setStyle(Paint.Style.FILL);
            // 关键：画笔是全局共享的，上一帧可能留下了低透明度（例如功能栏分隔线的 18%），
            // 而画笔透明度会整体压暗渐变绘制。重建背景前必须彻底复位，否则背景会又暗又灰。
            p.setAlpha(255);
            p.setColor(0xFF000000);
            p.setColorFilter(null);
            p.setMaskFilter(null);
            if (wall != null) {
                Rect dst = new Rect(0, 0, w, hh);
                bc.drawBitmap(wall, null, dst, null);
                p.setColor(l ? 0xCCF4F6FC : 0xB30B0F1E);
                bc.drawRect(0, 0, w, hh, p);
            } else {
                if (bs == 0) {
                    // 原厂蓝调：中间略亮、四周渐暗（径向），最接近原厂安卓 4 车机桌面
                    int[] g = l ? new int[]{0xFFEDF1FB, 0xFFE2E8F5, 0xFFD3DCEE} : new int[]{0xFF224A96, 0xFF1A3D82, 0xFF0E2256};
                    p.setShader(new RadialGradient(w * 0.5f, hh * 0.5f, Math.max(w, hh) * 0.78f, g, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                    bc.drawRect(0, 0, w, hh, p);
                } else if (bs == 2) {
                    int[] g = l ? new int[]{0xFFF4F2FA, 0xFFEDEBF6, 0xFFE6E4F1} : new int[]{0xFF121A3A, 0xFF0E1530, 0xFF0A1024};
                    p.setShader(new LinearGradient(0, 0, 0, hh, g, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                    bc.drawRect(0, 0, w, hh, p);
                } else {
                    int[] g = l ? new int[]{0xFFF3F5FB, 0xFFECEFF7, 0xFFE4EAF4} : new int[]{0xFF0D1C42, 0xFF0A1737, 0xFF08112E};
                    p.setShader(new LinearGradient(0, 0, 0, hh, g, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                    bc.drawRect(0, 0, w, hh, p);
                }
            }
            float rad = Math.max(w, hh);
            if (bs == 2) {
                // 极光晕染：左上紫色、右上橙红色，各自向四周自然消散
                int[] gp = l ? new int[]{0x2A6A3FB5, 0x116A3FB5, 0x006A3FB5} : new int[]{0x786A3FB5, 0x306A3FB5, 0x006A3FB5};
                p.setShader(new RadialGradient(w * 0.12f, -0.1f * hh, rad * 0.88f, gp, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                bc.drawRect(0, 0, w, hh, p);
                int[] go = l ? new int[]{0x22FF7A3D, 0x0EFF7A3D, 0x00E0457B} : new int[]{0x5AFF7A3D, 0x28E0457B, 0x00E0457B};
                p.setShader(new RadialGradient(w * 0.94f, 0.13f * hh, rad * 0.78f, go, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
                bc.drawRect(0, 0, w, hh, p);
                p.setShader(null);
            } else if (bs == 1) {
            // 一道很淡的斜向光泽（从左上到右下掠过），像玻璃面板的反光
            int[] sh = l ? new int[]{0x00FFFFFF, 0x04FFFFFF, 0x0CFFFFFF, 0x04FFFFFF, 0x00FFFFFF}
                         : new int[]{0x00FFFFFF, 0x06FFFFFF, 0x14FFFFFF, 0x06FFFFFF, 0x00FFFFFF};
            p.setShader(new LinearGradient(-0.176f * w, 0.85f * hh, 0.41f * w, -0.85f * hh, sh,
                    new float[]{0f, 0.25f, 0.5f, 0.75f, 1f}, Shader.TileMode.CLAMP));
            bc.drawRect(0, 0, w, hh, p);
            // 右上角一层琥珀色暖光，向四周自然消散
            int[] ga = l ? new int[]{0x22FFC96A, 0x0CFFC96A, 0x00FFC96A}
                         : t == Theme.DUSK ? new int[]{0x46FF9A59, 0x1AFF9A59, 0x00FF9A59}
                                           : new int[]{0x40FFB92E, 0x18FFB92E, 0x00FFB92E};
            p.setShader(new RadialGradient(w * 0.88f, hh * 0.07f, rad * 0.88f, ga, new float[]{0f, 0.4f, 1f}, Shader.TileMode.CLAMP));
            bc.drawRect(0, 0, w, hh, p);
            p.setShader(null);
            }
            // 表盘后方一层很淡的柔光（预渲染进背景位图，每帧零开销）
            p.setShader(new RadialGradient(w * 0.5f, hh * 0.4f, Math.min(w, hh) * 0.8f,
                    new int[]{l ? 0x0CFFB92E : 0x14FFB92E, 0x05FFB92E, 0x00FFB92E}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            bc.drawRect(0, 0, w, hh, p);
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
            if (bgBmp != null) bgBmp.recycle();
            bgBmp = b;
            bgT = t; bgL = l; bgW = w; bgH = hh; bgStamp = stamp; bgS = bs;
        }
        c.drawBitmap(bgBmp, 0, 0, null);
    }

    private void clock(Canvas c, int col) {
        Date now = new Date();
        txt(c, fTime.format(now), 40, 92, 70, col, Paint.Align.LEFT, mono);
        txt(c, fDate.format(now), 44, 122, 16, alpha(col, 0xB0), Paint.Align.LEFT, sans);
    }

    private void status(Canvas c, int col) {
        StringBuilder sb = new StringBuilder();
        sb.append(gpsText());
        txt(c, sb.toString(), statusX, statusBase, 15, alpha(col, 0xBB), Paint.Align.RIGHT, sans);
        drawBtIcon(c, rBt.centerX(), rBt.centerY(), host.btState(), col);
        drawWifiIcon(c, rWifi.centerX(), rWifi.centerY(), host.wifiState(), col);
    }

    private int connColor(int state, int col) { return state == 3 ? ACCENT : state == 2 ? col : alpha(col, 0x55); }

    /** 蓝牙图标：符文；关闭时加一道斜线 */
    private void drawBtIcon(Canvas c, float x, float y, int state, int col) {
        p.setShader(null); p.setPathEffect(null);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.2f); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(connColor(state, col));
        path.reset();
        path.moveTo(x, y - 8); path.lineTo(x, y + 8);
        path.moveTo(x, y - 8); path.lineTo(x + 6, y - 4); path.lineTo(x - 6, y + 4);
        path.moveTo(x, y + 8); path.lineTo(x + 6, y + 4); path.lineTo(x - 6, y - 4);
        c.drawPath(path, p);
        if (state == 1 || state == 0) { c.drawLine(x - 9, y + 9, x + 9, y - 9, p); }
    }

    /** Wi-Fi 图标：圆点 + 三道弧；关闭时加一道斜线 */
    private void drawWifiIcon(Canvas c, float x, float y, int state, int col) {
        p.setShader(null); p.setPathEffect(null);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.2f); p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(connColor(state, col));
        float cy0 = y + 7;
        p.setStyle(Paint.Style.FILL); c.drawCircle(x, cy0, 2.2f, p);
        p.setStyle(Paint.Style.STROKE);
        for (int i = 1; i <= 3; i++) tmpF.set(x - 5.5f * i, cy0 - 5.5f * i, x + 5.5f * i, cy0 + 5.5f * i); c.drawArc(tmpF, 225, 90, false, p);
        if (state == 1) { c.drawLine(x - 9, y + 9, x + 9, y - 9, p); }
    }

    /** GPS 状态文字：关闭 / 无权限 / 已定位 / 搜索中（带卫星数） */
    private String gpsText() {
        if (!host.gpsOn()) return "GPS 关闭 · 点此打开";
        if (!host.permFine()) return "无精确定位权限 · 点此授权";
        int v = host.satView(), u = host.satUsed();
        String sat = v > 0 ? "卫星 " + u + "/" + v : "未收到卫星信号";
        return host.gpsFix() ? "GPS 已定位 · " + sat : "GPS 搜索中 · " + sat;
    }

    /** 半透明玻璃方块：淡白填充 + 细亮边，透出背景光晕 */
    private void tileBg(Canvas c, RectF r, boolean l) {
        p.setShader(null);
        p.setPathEffect(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(l ? 0x99FFFFFF : 0x3DFFFFFF);
        c.drawRoundRect(r, 16, 16, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.2f);
        p.setColor(l ? 0x2E1B1B2E : 0x8CFFFFFF);
        c.drawRoundRect(r, 16, 16, p);
        p.setStyle(Paint.Style.FILL);
    }

    private static String one(float v) {
        int n = Math.round(v * 10);
        return (n / 10) + "." + Math.abs(n % 10);
    }

    private static String hms(int sec) {
        int m = sec / 60;
        if (m < 60) return m + " 分";
        return (m / 60) + ":" + String.format(Locale.US, "%02d", m % 60) + " h";
    }

    private void stats(Canvas c, int col, boolean l) {
        String u = host.unit();
        boolean fix = host.gpsFix();
        String[] val = {
                fix ? one(host.tripKm()) : "--",
                host.tripSec() > 0 ? hms(host.tripSec()) : "--",
                fix && host.avgSpeed() > 0 ? String.valueOf(Math.round(host.avgSpeed())) : "--",
                fix && !Double.isNaN(host.altitude()) ? String.valueOf(Math.round(host.altitude())) : "--",
        };
        String[] unit = {"km", "", u, "m"};
        String[] label = {"行程", "行驶时间", "平均速度", "海拔"};
        for (int i = 0; i < 4; i++) {
            tileBg(c, rTile[i], l);
            float vx = rTile[i].left + 16;
            txt(c, val[i], vx, rTile[i].centerY() + 9, 24, col, Paint.Align.LEFT, sansB);
            if (unit[i].length() > 0) {
                txt(c, unit[i], vx + measure(val[i], 24, sansB) + 6, rTile[i].centerY() + 9, 13, alpha(col, 0xAA), Paint.Align.LEFT, sans);
            }
            txt(c, label[i], rTile[i].right - 14, rTile[i].top + 22, 12, alpha(col, 0x99), Paint.Align.RIGHT, sans);
        }
    }

    private void gauge(Canvas c, int col) {
        String unit = host.unit();
        int max = "mph".equals(unit) ? 140 : 220;
        oval.set(cx - R, cy - R, cx + R, cy + R);
        p.setShader(null);
        p.setPathEffect(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(6);
        p.setColor(alpha(col, 0x24));
        c.drawArc(oval, 135, 270, false, p);

        for (int v = 0; v <= max; v += 10) {
            double a = Math.toRadians(135 + 270.0 * v / max);
            float co = (float) Math.cos(a), si = (float) Math.sin(a);
            boolean major = v % 20 == 0;
            p.setStrokeWidth(major ? 2.2f : 1.2f);
            p.setColor(alpha(col, major ? 0x73 : 0x40));
            float r1 = R - (major ? 14 : 8);
            c.drawLine(cx + co * r1, cy + si * r1, cx + co * (R - 2), cy + si * (R - 2), p);
            if (major) {
                float lr = R - 27;
                txt(c, String.valueOf(v), cx + co * lr, cy + si * lr + 4, 11, alpha(col, 0x99), Paint.Align.CENTER, sans);
            }
        }

        float sp = host.speed();
        float frac = Math.max(0f, Math.min(1f, sp / max));
        if (host.gpsFix() && frac > 0.004f) {
            p.setStrokeWidth(16);                              // 光晕：宽而淡的弧线垫在下面
            p.setColor(alpha(ACCENT, 0x2E));
            c.drawArc(oval, 135, 270 * frac, false, p);
            p.setStrokeWidth(6);
            p.setColor(ACCENT);
            c.drawArc(oval, 135, 270 * frac, false, p);
            double ea = Math.toRadians(135 + 270.0 * frac);    // 弧线端点：光点
            float ex = cx + (float) Math.cos(ea) * R, ey = cy + (float) Math.sin(ea) * R;
            p.setStyle(Paint.Style.FILL);
            p.setColor(alpha(ACCENT, 0x55));
            c.drawCircle(ex, ey, 9, p);
            p.setColor(ACCENT);
            c.drawCircle(ex, ey, 4.5f, p);
            p.setStyle(Paint.Style.STROKE);
        }
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setStyle(Paint.Style.FILL);

        txt(c, host.gpsFix() ? String.valueOf(Math.round(sp)) : "--", cx, cy + 28, 84, col, Paint.Align.CENTER, mono);
        txt(c, unit, cx, cy + 60, 16, alpha(col, 0xAA), Paint.Align.CENTER, sans);
    }

    private Shader playerShaderL, playerShaderD;      // 渐变按明暗各缓存一份，避免每帧新建
    private float psL = -1, psT = -1, psR = -1, psB = -1;

    private void player(Canvas c, boolean l) {
        // 与其他卡片一致的玻璃质感底
        tileBg(c, rPlayer, l);
        boolean on = host.mediaPlaying();
        float pc = rPlayer.centerY(), kx = rPlayer.left + 46, kr = 26;
        rPlayKey.set(kx - kr, pc - kr, kx + kr, pc + kr);
        // 左侧琥珀色播放键：整张卡片唯一的强调色
        p.setShader(null); p.setPathEffect(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(ACCENT);
        c.drawCircle(kx, pc, kr, p);
        p.setColor(0x33FFB92E);
        c.drawCircle(kx, pc, kr + 6, p);
        p.setColor(0xFFFFFFFF);
        if (on) {   // 播放中：两道竖线（暂停）
            c.drawRect(kx - 9, pc - 11, kx - 3, pc + 11, p);
            c.drawRect(kx + 3, pc - 11, kx + 9, pc + 11, p);
        } else {    // 已暂停：标准播放三角
            playPath.reset();
            playPath.moveTo(kx - 7, pc - 12);
            playPath.lineTo(kx - 7, pc + 12);
            playPath.lineTo(kx + 13, pc);
            playPath.close();
            c.drawPath(playPath, p);
        }
        // 中间只保留曲目信息
        txt(c, host.playerSub(), rPlayer.left + 92, pc + 5, 15, col_text(l), Paint.Align.LEFT, sans);
    }

    private int col_text(boolean l) { return l ? 0xFF1B1B2E : 0xFFFFFFFF; }

    /** 双八分音符图标：两个符头 + 两根符干 + 顶部横梁 */
    private void drawMusicIcon(Canvas c, float x, float y, float s, int col) {
        p.setShader(null); p.setPathEffect(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(col);
        c.drawCircle(x - 11 * s, y + 12 * s, 5.5f * s, p);
        c.drawCircle(x + 11 * s, y + 8 * s, 5.5f * s, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3 * s);
        p.setStrokeCap(Paint.Cap.ROUND);
        c.drawLine(x - 6 * s, y + 11 * s, x - 6 * s, y - 16 * s, p);
        c.drawLine(x + 16 * s, y + 7 * s, x + 16 * s, y - 20 * s, p);
        p.setStrokeWidth(6 * s);
        c.drawLine(x - 6 * s, y - 16 * s, x + 16 * s, y - 20 * s, p);
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setStyle(Paint.Style.FILL);
    }

    /** 科技感：玻璃面板 1px 描边 + HUD 边角括号 + 功能栏发光顶线与刻痕分隔线（均为廉价线条绘制） */
    private void hud(Canvas c, int col, boolean l) {
        p.setShader(null); p.setPathEffect(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1);
        p.setColor(l ? 0x2E1B1B2E : 0x3CFFFFFF);
        c.drawRoundRect(rPlayer, 18, 18, p);
        c.drawRoundRect(rWeather, 18, 18, p);
        for (RectF r : rTile) if (!r.isEmpty()) c.drawRoundRect(r, 14, 14, p);
        p.setColor(alpha(ACCENT, 0xB4));
        p.setStrokeWidth(2);
        p.setStrokeWidth(1);
        p.setColor(alpha(ACCENT, 0x66));
        c.drawLine(rDock.left + rDock.height() / 2, rDock.top, rDock.right - rDock.height() / 2, rDock.top, p);
        p.setColor(l ? 0x2E1B1B2E : 0x2EFFFFFF);
        int dn = host.dockCount();
        float step = rDock.width() / dn;
        for (int i = 1; i < dn; i++) { float x = rDock.left + step * i; c.drawLine(x, rDock.top + 14, x, rDock.bottom - 14, p); }
        p.setStyle(Paint.Style.FILL);
    }

    /** 车道引导与红绿灯：导航时显示在顶部中间（仅横屏）。红绿灯在右、车道在左 */
    private void laneStrip(Canvas c, int col, boolean l) {
        if (portrait || !host.navActive()) return;
        int[] ln = host.navLanes(), lt = host.navLight();
        if (ln == null && lt == null) return;
        p.setShader(null); p.setPathEffect(null);
        p.setStyle(Paint.Style.FILL);
        float cy = 92, right = 688;
        if (lt != null) {
            int st = lt[0];
            int lc = st == 1 ? 0xFFE5484D : st == 2 ? 0xFF30C46A : st == 3 ? 0xFFFFC53D : 0xFF8A9199;
            tmpF.set(right - 64, cy - 30, right, cy + 30);
            p.setColor(l ? 0x2E1B1B2E : 0x66FFFFFF);
            p.setAlpha(255);
            p.setColor(l ? 0x1F1B1B2E : 0x3CFFFFFF);
            c.drawRoundRect(tmpF, 12, 12, p);
            p.setColor(lc);
            c.drawCircle(right - 32, cy - 12, 9, p);
            if (lt[1] > 0) txt(c, String.valueOf(lt[1]), right - 32, cy + 24, 16, col, Paint.Align.CENTER, mono);
            else if (lt[2] > 0) txt(c, lt[2] + "m", right - 32, cy + 24, 12, alpha(col, 0x99), Paint.Align.CENTER, sans);
            right -= 76;
        }
        if (ln != null) {
            int n = ln[0];
            float lw = Math.min(34, (right - 372 - 6 * (n - 1)) / (float) n);
            float total = n * lw + 6 * (n - 1), x0 = right - total;
            for (int i = 0; i < n; i++) {
                boolean adv = (ln[1] >> i & 1) != 0;
                float cx = x0 + i * (lw + 6) + lw / 2;
                tmpF.set(cx - lw / 2, cy - 30, cx + lw / 2, cy + 30);
                p.setColor(l ? 0x1F1B1B2E : 0x3CFFFFFF);
                c.drawRoundRect(tmpF, 8, 8, p);
                p.setColor(adv ? ACCENT : alpha(col, l ? 0x66 : 0x55));
                c.drawRect(cx - 5, cy - 2, cx + 5, cy + 20, p);
                playPath.reset();
                playPath.moveTo(cx - 13, cy - 2);
                playPath.lineTo(cx + 13, cy - 2);
                playPath.lineTo(cx, cy - 21);
                playPath.close();
                c.drawPath(playPath, p);
            }
        }
        p.setAlpha(255);
    }

    /** 总里程卡：显示自上次清零以来累计的行驶里程；长按可清零 */
    private void totalCard(Canvas c, int col, boolean l) {
        if (rTotal.isEmpty()) return;
        tileBg(c, rTotal, l);
        txt(c, "总里程", rTotal.left + 20, rTotal.top + 32, 13, alpha(col, 0xAA), Paint.Align.LEFT, sans);
        String s = String.format(Locale.US, "%.1f", host.totalKm());
        txt(c, s, rTotal.left + 20, rTotal.bottom - 24, 30, col, Paint.Align.LEFT, sansB);
        txt(c, "km", rTotal.left + 26 + measure(s, 30, sansB), rTotal.bottom - 24, 14, alpha(col, 0xAA), Paint.Align.LEFT, sans);
        txt(c, "长按清零", rTotal.right - 20, rTotal.bottom - 22, 11, alpha(col, 0x66), Paint.Align.RIGHT, sans);
    }

    private void weather(Canvas c, int col, boolean l) {
        if (!host.weatherEnabled()) return;
        String s = host.weatherText();
        if (s == null) s = "";
        tileBg(c, rWeather, l);
        if (s.length() > 0 && Character.isDigit(s.charAt(0))) {
            int sp = s.indexOf(' ');
            String temp = sp > 0 ? s.substring(0, sp) : s;
            String desc = sp > 0 ? s.substring(sp + 1) : "";
            txt(c, temp, rWeather.left + 20, rWeather.top + 74, 44, col, Paint.Align.LEFT, sansB);
            if (desc.length() > 0) txt(c, desc, rWeather.left + 30 + measure(temp, 44, sansB), rWeather.top + 74, 18, alpha(col, 0xCC), Paint.Align.LEFT, sans);
        } else {
            txt(c, "天气", rWeather.left + 20, rWeather.top + 34, 14, alpha(col, 0x99), Paint.Align.LEFT, sans);
            txt(c, s, rWeather.centerX(), rWeather.top + 88, 20, alpha(col, 0xE0), Paint.Align.CENTER, sans);
        }
    }

    private void dock(Canvas c, int col, boolean l) {
        p.setShader(null);
        p.setPathEffect(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(l ? 0xB3FFFFFF : 0x5C07141C);
        c.drawRoundRect(rDock, rDock.height() / 2, rDock.height() / 2, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.2f);
        p.setColor(l ? 0x2E1B1B2E : 0x8CFFFFFF);
        c.drawRoundRect(rDock, rDock.height() / 2, rDock.height() / 2, p);
        p.setStyle(Paint.Style.FILL);
        int dn = host.dockCount();
        for (int i = 0; i < dn && i < rDockBtn.length; i++) {
            RectF b = rDockBtn[i];
            float x = b.centerX(), iy = rDock.top + 10;
            Drawable d = host.dockIcon(i);
            boolean ready = host.dockReady(i);
            if (d != null) {
                int s = 28;
                d.setBounds((int) (x - s / 2f), (int) iy, (int) (x + s / 2f), (int) (iy + s));
                if (!ready) d.setAlpha(110);
                d.draw(c);
                d.setAlpha(255);
            } else {
                p.setColor(ready ? col : alpha(col, 0x66));
                String f = host.dockFunc(i);
                if (f != null) funcGlyph(c, f, x, iy + 14, ready ? col : alpha(col, 0x66), l);
                else {
                    // 未设置的按钮：加号
                    p.setStrokeWidth(2.4f);
                    p.setStyle(Paint.Style.STROKE);
                    c.drawCircle(x, iy + 14, 11, p);
                    c.drawLine(x - 5, iy + 14, x + 5, iy + 14, p);
                    c.drawLine(x, iy + 9, x, iy + 19, p);
                    p.setStyle(Paint.Style.FILL);
                }
            }
            txt(c, host.dockLabel(i), x, rDock.bottom - 7, 12, alpha(col, ready ? 0xCC : 0x77), Paint.Align.CENTER, sans);
        }
    }

    /** 内置功能的矢量图标（与图标同尺寸 28px 区域内绘制） */
    private void funcGlyph(Canvas c, String f, float x, float y, int col, boolean l) {
        p.setShader(null); p.setPathEffect(null);
        p.setColor(col);
        p.setStyle(Paint.Style.FILL);
        if ("nav".equals(f)) {
            c.drawCircle(x, y - 2, 9, p);
            path.reset(); path.moveTo(x - 7, y + 2); path.lineTo(x + 7, y + 2); path.lineTo(x, y + 15); path.close(); c.drawPath(path, p);
            p.setColor(l ? 0xFFFFFFFF : 0xFF07141C); c.drawCircle(x, y - 2, 3.5f, p);
        } else if ("phone".equals(f)) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.6f);
            tmpF.set(x - 8, y - 13, x + 8, y + 13); c.drawRoundRect(tmpF, 4, 4, p);
        } else if ("apps".equals(f)) {
            float s = 6, gap = 4;
            for (int j = 0; j < 4; j++) {
                float lx = x + ((j % 2) == 0 ? -(s + gap / 2f) : gap / 2f);
                float ly = y - 7 + (j < 2 ? 0 : s + gap);
                tmpF.set(lx, ly, lx + s, ly + s); c.drawRoundRect(tmpF, 1.5f, 1.5f, p);
            }
        } else if ("settings".equals(f)) {
            float rr = 10;
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.4f);
            c.drawCircle(x, y, rr, p); c.drawCircle(x, y, 3.5f, p);
            for (int j = 0; j < 8; j++) { double a = Math.toRadians(j * 45 + 22.5); c.drawLine(x + (float) Math.cos(a) * rr, y + (float) Math.sin(a) * rr, x + (float) Math.cos(a) * (rr + 4.5f), y + (float) Math.sin(a) * (rr + 4.5f), p); }
        } else if ("bt".equals(f)) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.6f); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
            path.reset(); path.moveTo(x, y - 12); path.lineTo(x, y + 12); path.moveTo(x, y - 12); path.lineTo(x + 9, y - 6); path.lineTo(x - 9, y + 6); path.moveTo(x, y + 12); path.lineTo(x + 9, y + 6); path.lineTo(x - 9, y - 6);
            c.drawPath(path, p);
        } else if ("bts".equals(f)) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.4f); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
            path.reset(); path.moveTo(x, y - 11); path.lineTo(x, y + 11); path.moveTo(x, y - 11); path.lineTo(x + 8, y - 5.5f); path.lineTo(x - 8, y + 5.5f); path.moveTo(x, y + 11); path.lineTo(x + 8, y + 5.5f); path.lineTo(x - 8, y - 5.5f);
            c.drawPath(path, p);
        } else if ("radio".equals(f) || "wifi".equals(f)) {
            float cy0 = y + 8;
            c.drawCircle(x, cy0, 2.6f, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.4f); p.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 1; i <= 3; i++) tmpF.set(x - 6.5f * i, cy0 - 6.5f * i, x + 6.5f * i, cy0 + 6.5f * i); c.drawArc(tmpF, 225, 90, false, p);
        } else if ("browser".equals(f)) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.2f);
            c.drawCircle(x, y, 11, p);
            c.drawLine(x - 11, y, x + 11, y, p);
            tmpF.set(x - 5, y - 11, x + 5, y + 11); c.drawArc(tmpF, 270, 180, false, p);
        } else if ("files".equals(f)) {
            path.reset(); path.moveTo(x - 11, y - 9); path.lineTo(x - 3, y - 9); path.lineTo(x, y - 5); path.lineTo(x + 11, y - 5); path.lineTo(x + 11, y + 10); path.lineTo(x - 11, y + 10); path.close();
            c.drawPath(path, p);
        } else if ("camera".equals(f)) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.2f);
            tmpF.set(x - 12, y - 8, x + 12, y + 9); c.drawRoundRect(tmpF, 3, 3, p);
            c.drawCircle(x, y + 0.5f, 4.5f, p);
        } else if ("theme".equals(f)) {
            c.drawCircle(x, y, 11, p);
            p.setColor(l ? 0xFFF4F6FC : 0xFF0B0F1E);
            path.reset(); path.moveTo(x, y - 11); path.lineTo(x, y + 11); path.lineTo(x + 11, y + 11); path.lineTo(x + 11, y - 11); path.close();
            c.drawPath(path, p);
        } else {
            c.drawCircle(x, y, 9, p);
        }
        p.setStrokeCap(Paint.Cap.BUTT); p.setStyle(Paint.Style.FILL);
    }

    /** 导航面板：导航进行中回到桌面时，在表盘位置显示下一转、距离、路名等 */
    private void navPanel(Canvas c, int col) {
        int icon = host.navIcon();
        float seg = host.navSegM();
        String road = host.navNextRoad();
        String round = host.navRound();
        txt(c, "导航中 · 点击返回导航", cx, cy - 118, 12, alpha(col, 0x99), Paint.Align.CENTER, sans);
        drawTurn(c, icon, cx, cy - 60, col);
        String ds = seg >= 1000 ? String.format(Locale.US, "%.1f km", seg / 1000f) : (int) seg + " m";
        txt(c, ds, cx, cy + 36, 44, col, Paint.Align.CENTER, mono);
        String nr = road == null ? "" : (round != null && round.length() > 0 ? "环岛 " + round + " 出口 · " : "") + road;
        if (nr.length() > 0) txt(c, nr, cx, cy + 64, 16, alpha(col, 0xCC), Paint.Align.CENTER, sans);
        StringBuilder sb = new StringBuilder();
        float rt = host.navRemainKm();
        if (rt >= 0) sb.append("剩余 ").append(String.format(Locale.US, "%.1f", rt)).append(" km");
        int min = host.navRemainMin();
        if (min >= 0) sb.append(sb.length() > 0 ? " · " : "").append(min).append(" 分钟");
        if (sb.length() > 0) txt(c, sb.toString(), cx, cy + 92, 13, alpha(col, 0xBB), Paint.Align.CENTER, sans);
        StringBuilder sb2 = new StringBuilder();
        if (host.gpsFix()) sb2.append("当前 ").append(Math.round(host.speed())).append(' ').append(host.unit());
        int lim = host.navLimit();
        if (lim > 0) sb2.append(sb2.length() > 0 ? " · " : "").append("限速 ").append(lim);
        if (sb2.length() > 0) txt(c, sb2.toString(), cx, cy + 112, 13, alpha(col, 0xBB), Paint.Align.CENTER, sans);
    }

    /** 转向图标：iconId 约定 1 左转 2 右转 3 左前方 4 右前方 5/6 掉头，其它按直行 */
    private void drawTurn(Canvas c, int icon, float x, float y, int col) {
        p.setShader(null);
        p.setPathEffect(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeWidth(9);
        p.setColor(ACCENT);
        if (icon == 5 || icon == 6) {
            oval.set(x - 22, y - 28, x + 22, y + 16);
            c.drawArc(oval, 180, 180, false, p);
            c.drawLine(x - 22, y - 6, x - 22, y + 26, p);
            arrowHead(c, x - 22, y + 26, 90);
            p.setStrokeCap(Paint.Cap.BUTT);
            return;
        }
        if (icon == 1 || icon == 2) {
            float ex = x + (icon == 2 ? 26 : -26);
            c.drawLine(x, y + 28, x, y - 2, p);
            c.drawLine(x, y - 2, ex, y - 2, p);
            arrowHead(c, ex, y - 2, icon == 2 ? 0 : 180);
        } else {
            double ang = Math.toRadians(icon == 3 ? -135 : icon == 4 ? -45 : -90);
            float dx = (float) Math.cos(ang), dy = (float) Math.sin(ang);
            c.drawLine(x - dx * 28, y - dy * 28, x + dx * 28, y + dy * 28, p);
            arrowHead(c, x + dx * 28, y + dy * 28, (float) Math.toDegrees(ang));
        }
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setStyle(Paint.Style.FILL);
    }

    private void arrowHead(Canvas c, float x, float y, float angDeg) {
        c.save();
        c.rotate(angDeg + 90, x, y);
        p.setStyle(Paint.Style.FILL);
        p.setColor(ACCENT);
        path.reset();
        path.moveTo(x, y + 14);
        path.lineTo(x - 15, y - 10);
        path.lineTo(x + 15, y - 10);
        path.close();
        c.drawPath(path, p);
        c.restore();
    }

    // ───────────────────────── 触摸 ─────────────────────────

    private float dx(MotionEvent e) { return (e.getX() - offX) / k; }
    private float dy(MotionEvent e) { return (e.getY() - offY) / k; }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                downX = dx(e);
                downY = dy(e);
                longFired = false;
                kind = 0;
                idx = -1;
                for (int i = 0; i < host.dockCount() && i < rDockBtn.length; i++) if (rDockBtn[i].contains(downX, downY)) { kind = 1; idx = i; }
                if (rWeather.contains(downX, downY)) kind = 4;
                else if (rBt.contains(downX, downY)) kind = 9;
                else if (rWifi.contains(downX, downY)) kind = 10;
                else if (rStatus.contains(downX, downY)) kind = 6;
                else if (rPlayer.contains(downX, downY)) kind = 7;
                else if (!rTotal.isEmpty() && rTotal.contains(downX, downY)) kind = 11;
                else if (Math.hypot(downX - cx, downY - cy) <= R) kind = 8;
                else if (rTile[0].contains(downX, downY) || rTile[1].contains(downX, downY)) kind = 5;
                if (kind == 1 || kind == 5 || kind == 7 || kind == 8 || kind == 9 || kind == 10 || kind == 11) {
                    longRunnable = new Runnable() {
                        public void run() { longFired = true; fireLong(); }
                    };
                    h.postDelayed(longRunnable, 550);
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (longRunnable != null && Math.abs(dx(e) - downX) + Math.abs(dy(e) - downY) > 28) cancelLong();
                return true;
            }
            case MotionEvent.ACTION_UP: {
                cancelLong();
                if (!longFired) fireTap();
                kind = 0;
                idx = -1;
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                cancelLong();
                kind = 0;
                idx = -1;
                return true;
            }
        }
        return true;
    }

    private void cancelLong() {
        if (longRunnable != null) {
            h.removeCallbacks(longRunnable);
            longRunnable = null;
        }
    }

    private void fireTap() {
        if (kind == 1) host.onDockTap(idx);
        else if (kind == 2) host.onPlayer(Media.PLAY);
        else if (kind == 4) host.onWeatherTap();
        else if (kind == 6) host.onStatusTap();
        else if (kind == 9) host.onBtTap();
        else if (kind == 10) host.onWifiTap();
        else if (kind == 7) host.onPlayerCardTap();
        else if (kind == 8) host.onGaugeTap();
    }

    private void fireLong() {
        if (kind == 1) host.onDockLong(idx);
        else if (kind == 5) host.onTripLong();
        else if (kind == 7) host.onPlayerCardLong();
        else if (kind == 11) host.onTotalLong();
        else if (kind == 8) host.onGaugeLong();
        else if (kind == 9) host.onBtLong();
        else if (kind == 10) host.onWifiLong();
    }
}
