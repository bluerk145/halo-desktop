package com.halohome.s1;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.security.KeyManagementException;
import java.security.KeyStore;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * 天气：Open-Meteo（免费、无需密钥）。拿到坐标后后台拉一次，30 分钟刷新。
 * Android 4.4 默认不开 TLS 1.2，这里显式打开；4.4 的系统证书库也没有 Let's Encrypt 根证书
 * （Open-Meteo 用它签发），所以额外信任随包附带的 ISRG Root X1。证书校验本身照常进行。
 */
final class Weather implements Runnable {
    interface Listener { void onWeather(boolean ok, int code, float tempC); }

    private final Context ctx;
    private final Listener l;
    private volatile double lat = Double.NaN, lon = Double.NaN;
    private volatile Thread th;

    Weather(Context c, Listener l) {
        this.ctx = c.getApplicationContext();
        this.l = l;
    }

    void update(double la, double lo) {
        if (Double.isNaN(la) || Double.isNaN(lo)) return;
        Thread t = th;
        if (t != null && t.isAlive()) return;
        lat = la;
        lon = lo;
        th = new Thread(this, "weather");
        th.setDaemon(true);
        th.start();
    }

    private static int code = -1;
    private static float temp = Float.NaN;
    static volatile String lastReason = "";
    static volatile String lastScheme = "";

    public void run() {
        code = -1;
        temp = Float.NaN;
        boolean ok = fetch(true);
        if (!ok) ok = fetch(false);     // 安卓 4.4 车机上 HTTPS 可能握手失败：退回明文 HTTP
        if (!ok) ok = fetchAmap();      // 两个都不通时：高德天气（无需密钥）
        finish(ok, code, temp);
    }

    /** 失败原因（短），显示在天气卡上 */
    private static String shortReason(Throwable t) {
        String n = t.getClass().getName();
        if (n.contains("UnknownHost")) return "无网络";
        if (n.contains("SocketTimeout")) return "连接超时";
        if (n.contains("SSL")) return "证书或 TLS 不兼容";
        if (n.contains("Connect")) return "无法连接";
        if (n.contains("Certificat")) return "证书不受信任";
        return "未知错误";
    }

    private boolean fetch(boolean https) {
        boolean ok = false;
        java.net.HttpURLConnection c = null;
        lastScheme = https ? "https" : "http";
        try {
            URL u = new URL((https ? "https" : "http") + "://api.open-meteo.com/v1/forecast?latitude=" + lat
                    + "&longitude=" + lon + "&current=temperature_2m,weather_code&timezone=auto");
            c = (java.net.HttpURLConnection) u.openConnection();
            if (https) ((HttpsURLConnection) c).setSSLSocketFactory(socketFactory(ctx));
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            c.setRequestProperty("User-Agent", "HaloS1/3.2");
            if (c.getResponseCode() == 200) {
                JSONObject cur = new JSONObject(read(c.getInputStream())).getJSONObject("current");
                temp = (float) cur.optDouble("temperature_2m", Double.NaN);
                code = cur.optInt("weather_code", -1);
                ok = !Float.isNaN(temp);
            }
        } catch (Throwable t) {
            lastReason = shortReason(t);
        } finally {
            if (c != null) try { c.disconnect(); } catch (Throwable ignored) { }
        }
        return ok;
    }

    /** 高德天气备用源：按坐标找最近的大城市取城市编码，再查询实时天气 */
    private boolean fetchAmap() {
        java.net.HttpURLConnection c = null;
        lastScheme = "https";
        try {
            String ad = nearestAdcode(lat, lon);
            if (ad == null) { lastReason = "无城市编码"; return false; }
            URL u = new URL("https://www.amap.com/service/weather?adcode=" + ad);
            c = (java.net.HttpURLConnection) u.openConnection();
            ((HttpsURLConnection) c).setSSLSocketFactory(socketFactory(ctx));
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            c.setRequestProperty("User-Agent", "HaloS1/3.16");
            if (c.getResponseCode() != 200) { lastReason = "高德接口无响应"; return false; }
            JSONObject live = new JSONObject(read(c.getInputStream())).getJSONObject("data").getJSONArray("data").getJSONObject(0).getJSONObject("live");
            temp = (float) live.optDouble("temperature", Double.NaN);
            code = amapCode(live.optString("weather_name", ""));
            return !Float.isNaN(temp);
        } catch (Throwable t) {
            lastReason = shortReason(t);
            return false;
        } finally {
            if (c != null) try { c.disconnect(); } catch (Throwable ignored) { }
        }
    }

    /** 高德天气名称 → 本桌面使用的天气代码（与 Open-Meteo 的 WMO 代码一致） */
    private static int amapCode(String n) {
        if (n.contains("雷")) return 95;
        if (n.contains("雪")) return 71;
        if (n.contains("大雨")) return 55;
        if (n.contains("中雨")) return 53;
        if (n.contains("雨")) return 51;
        if (n.contains("雾") || n.contains("霾")) return 45;
        if (n.contains("阴")) return 3;
        if (n.contains("多云")) return 2;
        if (n.contains("晴")) return 0;
        return -1;
    }

    private static final String[][] AD = {
        {"110000", "39.90", "116.40"}, {"310000", "31.23", "121.47"}, {"440100", "23.13", "113.26"}, {"440300", "22.54", "114.06"},
        {"510100", "30.57", "104.07"}, {"500100", "29.56", "106.55"}, {"320100", "32.06", "118.80"}, {"330100", "30.27", "120.15"},
        {"420100", "30.59", "114.31"}, {"610100", "34.34", "108.94"}, {"120000", "39.08", "117.20"}, {"320500", "31.30", "120.58"},
        {"410100", "34.75", "113.63"}, {"430100", "28.23", "112.94"}, {"350100", "26.07", "119.30"}, {"370100", "36.65", "117.12"},
        {"370200", "36.07", "120.38"}, {"210200", "38.91", "121.61"}, {"230100", "45.80", "126.53"}, {"220100", "43.82", "125.32"},
        {"130100", "38.04", "114.51"}, {"140100", "37.87", "112.55"}, {"340100", "31.86", "117.28"}, {"360100", "28.68", "115.89"},
        {"450100", "22.82", "108.29"}, {"460100", "20.04", "110.34"}, {"520100", "26.65", "106.63"}, {"530100", "24.88", "102.83"},
        {"620100", "36.06", "103.83"}, {"630100", "36.62", "101.78"}, {"640100", "38.47", "106.23"}, {"650100", "43.83", "87.60"},
        {"150100", "40.84", "111.75"}, {"330200", "29.87", "121.55"}, {"440400", "22.27", "113.58"}, {"440600", "23.02", "113.11"},
        {"320200", "31.49", "120.31"}, {"320600", "31.98", "120.89"}, {"370700", "36.70", "119.16"}, {"441300", "23.11", "114.41"},
    };

    private static String nearestAdcode(double la, double lo) {
        if (Double.isNaN(la) || Double.isNaN(lo)) return null;
        String best = null; double bd = 1e9;
        for (String[] a : AD) {
            double d = (la - Double.parseDouble(a[1])) * (la - Double.parseDouble(a[1])) + (lo - Double.parseDouble(a[2])) * (lo - Double.parseDouble(a[2]));
            if (d < bd) { bd = d; best = a[0]; }
        }
        return best;
    }

    private void finish(final boolean fok, final int fc, final float ft) {
        if (fok) lastReason = "";
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            public void run() { l.onWeather(fok, fc, ft); }
        });
    }

    /** WMO 天气代码 → 中文 */
    static String text(int code) {
        if (code == 0) return "晴";
        if (code == 1) return "少云";
        if (code == 2) return "多云";
        if (code == 3) return "阴";
        if (code == 45 || code == 48) return "雾";
        if (code >= 51 && code <= 57) return "毛毛雨";
        if (code >= 61 && code <= 67) return "雨";
        if (code >= 71 && code <= 77) return "雪";
        if (code >= 80 && code <= 82) return "阵雨";
        if (code >= 95) return "雷暴";
        return "—";
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[2048];
        int n;
        while ((n = in.read(buf)) > 0 && bo.size() < 65536) bo.write(buf, 0, n);
        return new String(bo.toByteArray(), "UTF-8");
    }

    /** 系统信任 + 随包附带的 ISRG Root X1 */
    private static TrustManager[] trustManagers(Context ctx) throws Exception {
        TrustManagerFactory def = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        def.init((KeyStore) null);
        X509TrustManager system = pick(def.getTrustManagers());
        X509TrustManager extra = null;
        try {
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
            ks.load(null, null);
            // 安卓 4.4 缺失的现代根证书：ISRG Root X1、GTS Root R1/R4、DigiCert Global Root G2
            int[] roots = {R.raw.isrgrootx1, R.raw.gtsrootr1, R.raw.gtsrootr4, R.raw.digicertg2};
            String[] alias = {"isrg-root-x1", "gts-root-r1", "gts-root-r4", "digicert-global-root-g2"};
            for (int r = 0; r < roots.length; r++) {
                try {
                    InputStream in = ctx.getResources().openRawResource(roots[r]);
                    Certificate cert = cf.generateCertificate(in);
                    in.close();
                    ks.setCertificateEntry(alias[r], cert);
                } catch (Throwable ignored) { }
            }
            TrustManagerFactory mf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            mf.init(ks);
            extra = pick(mf.getTrustManagers());
        } catch (Throwable ignored) { }
        if (system == null) throw new CertificateException("no trust manager");
        return new TrustManager[]{extra == null ? system : new Composite(system, extra)};
    }

    private static X509TrustManager pick(TrustManager[] tms) {
        for (TrustManager t : tms) if (t instanceof X509TrustManager) return (X509TrustManager) t;
        return null;
    }

    private static final class Composite implements X509TrustManager {
        private final X509TrustManager system, extra;
        Composite(X509TrustManager system, X509TrustManager extra) { this.system = system; this.extra = extra; }
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            system.checkClientTrusted(chain, authType);
        }
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            try {
                system.checkServerTrusted(chain, authType);
            } catch (CertificateException e) {
                extra.checkServerTrusted(chain, authType);
            }
        }
        public X509Certificate[] getAcceptedIssuers() {
            X509Certificate[] a = system.getAcceptedIssuers(), b = extra.getAcceptedIssuers();
            X509Certificate[] out = new X509Certificate[a.length + b.length];
            System.arraycopy(a, 0, out, 0, a.length);
            System.arraycopy(b, 0, out, a.length, b.length);
            return out;
        }
    }

    /** Android 4.4：显式启用 TLS 1.2 */
    static SSLSocketFactory socketFactory(Context ctx) throws NoSuchAlgorithmException, KeyManagementException {
        SSLContext sc = SSLContext.getInstance("TLSv1.2");
        TrustManager[] tms;
        try { tms = trustManagers(ctx); } catch (Throwable e) { tms = null; }
        sc.init(null, tms, new SecureRandom());
        final SSLSocketFactory base = sc.getSocketFactory();
        return new SSLSocketFactory() {
            public String[] getDefaultCipherSuites() { return base.getDefaultCipherSuites(); }
            public String[] getSupportedCipherSuites() { return base.getSupportedCipherSuites(); }
            public Socket createSocket(Socket s, String h, int p, boolean cl) throws IOException { return tweak(base.createSocket(s, h, p, cl)); }
            public Socket createSocket(String h, int p) throws IOException { return tweak(base.createSocket(h, p)); }
            public Socket createSocket(String h, int p, InetAddress lh, int lp) throws IOException { return tweak(base.createSocket(h, p, lh, lp)); }
            public Socket createSocket(InetAddress h, int p) throws IOException { return tweak(base.createSocket(h, p)); }
            public Socket createSocket(InetAddress h, int p, InetAddress lh, int lp) throws IOException { return tweak(base.createSocket(h, p, lh, lp)); }
            private Socket tweak(Socket s) {
                if (s instanceof SSLSocket) ((SSLSocket) s).setEnabledProtocols(new String[]{"TLSv1.2"});
                return s;
            }
        };
    }
}
