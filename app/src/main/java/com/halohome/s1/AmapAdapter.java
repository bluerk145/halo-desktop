package com.halohome.s1;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Binder;
import android.os.IBinder;
import android.os.RemoteException;
import android.os.Parcel;

/**
 * 高德车机版的适配服务客户端（AIDL 原始 Binder 协议，无需高德的 jar）。
 * 高德车机版（2.1.8 起各版本）导出了服务 com.autonavi.amapauto.adapter.internal.AmapAutoService，
 * 动作 com.autonavi.amapauto.aidl，接口（按 AIDL 顺序编号）：
 *   IAmapAutoService: 1 setAutoGetter(IGetter) 2 setAutoSetter(ISetter) 3 getSystemSetter() 4 getSystemGetter() 5 notifyValueChanged(int)
 *   IGetter:         1 getInt(int) 2 getFloat(int) 3 getBoolean(int) 4 getString(int) 5 getIntArray(int) 6 getFloatArray(int) 7 isSupport(int)
 * 这里只用 getSystemGetter() 拿到高德的数据读取器，再按整数 key 读数据。
 */
final class AmapAdapter {
    static final String ACTION = "com.autonavi.amapauto.aidl";
    private static final String DESC_SVC = "com.autonavi.amapauto.adapter.IAmapAutoService";
    private static final String DESC_GETTER = "com.autonavi.amapauto.adapter.IGetter";

    private static Context ctx;
    private static ServiceConnection conn;
    private static volatile IBinder svc, getter;
    private static boolean bindTried;
    static volatile String error;
    static volatile boolean connected;

    private AmapAdapter() { }

    static synchronized void ensure(Context c) {
        if (conn != null || bindTried) return;
        bindTried = true;
        ctx = c.getApplicationContext();
        Intent i = new Intent(ACTION);
        String pkg = null;
        try {
            ResolveInfo ri = ctx.getPackageManager().resolveService(i, 0);
            if (ri != null && ri.serviceInfo != null) pkg = ri.serviceInfo.packageName;
        } catch (Throwable ignored) { }
        if (pkg == null) {
            for (String p : new String[]{MainActivity.AMAP, "com.autonavi.amapautolite"}) {
                try { if (ctx.getPackageManager().getLaunchIntentForPackage(p) != null) { pkg = p; break; } } catch (Throwable ignored) { }
            }
        }
        if (pkg != null) i.setPackage(pkg);
        conn = new ServiceConnection() {
            public void onServiceConnected(ComponentName n, IBinder b) {
                svc = b;
                getter = null;
                connected = true;
                registered = false;
                error = null;
            }

            public void onServiceDisconnected(ComponentName n) {
                svc = null;
                getter = null;
                connected = false;
                registered = false;
                error = "连接已断开（高德可能重启了），等待自动重连";
            }
        };
        try {
            if (!ctx.bindService(i, conn, Context.BIND_AUTO_CREATE)) error = "bindService 返回 false（高德车机版未安装或服务不可用）";
        } catch (Throwable t) {
            error = "bindService: " + t;
        }
    }

    private static IBinder getter() throws Exception {
        IBinder s = svc;
        if (s == null) throw new Exception(connected ? "服务已断开" : "尚未连接（高德车机版未运行？）");
        IBinder g = getter;
        if (g != null && g.isBinderAlive()) return g;
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(DESC_SVC);
            if (!s.transact(4, d, r, 0)) throw new Exception("getSystemGetter transact 失败");
            r.readException();
            g = r.readStrongBinder();
            getter = g;
            if (g == null) throw new Exception("getSystemGetter 返回空");
            return g;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    // ───────────── 注册接收器：高德会把导航数据推过来 ─────────────

    private static final String DESC_SETTER = "com.autonavi.amapauto.adapter.ISetter";
    static volatile boolean registered;

    /** 向高德注册我们的接收器（ISetter）和读取器（IGetter），高德随后会主动推送数据 */
    static synchronized void register() {
        IBinder s = svc;
        if (s == null || registered) return;
        try {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESC_SVC);
                d.writeStrongBinder(new Sink(DESC_SETTER, true));
                s.transact(2, d, r, 0);          // setAutoSetter
                r.readException();
            } finally { d.recycle(); r.recycle(); }
            d = Parcel.obtain(); r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESC_SVC);
                d.writeStrongBinder(new Sink(DESC_GETTER, false));   // 读取器：一律回答不支持，仅表示"系统在线"
                s.transact(1, d, r, 0);          // setAutoGetter
                r.readException();
            } finally { d.recycle(); r.recycle(); }
            registered = true;
        } catch (Throwable t) {
            error = "register: " + t;
        }
    }

    /** 既充当 ISetter（接收高德推送），也充当 IGetter（高德读取车辆数据时返回空值） */
    static final class Sink extends Binder {
        private final String desc;
        private final boolean setter;
        Sink(String desc, boolean setter) { this.desc = desc; this.setter = setter; }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == Binder.INTERFACE_TRANSACTION) { reply.writeString(desc); return true; }
            try { data.enforceInterface(desc); } catch (Throwable t) { return false; }
            int key = 0;
            try { key = data.readInt(); } catch (Throwable ignored) { }
            if (setter) {
                switch (code) {
                    case 1: NavInfo.push(key, "int", String.valueOf(data.readInt())); break;
                    case 2: NavInfo.push(key, "float", String.valueOf(data.readFloat())); break;
                    case 3: NavInfo.push(key, "bool", String.valueOf(data.readInt() != 0)); break;
                    case 4: NavInfo.push(key, "string", data.readString()); break;
                    case 5: case 6: NavInfo.push(key, "array", "[…]"); break;
                    case 7: reply.writeNoException(); reply.writeInt(1); return true;   // isSupport: 全部支持
                    default: return super.onTransact(code, data, reply, flags);
                }
                reply.writeNoException();
                return true;
            }
            switch (code) {
                case 1: case 3: case 7: reply.writeNoException(); reply.writeInt(0); return true;   // 不提供车辆数据，isSupport 返回否
                case 2: reply.writeNoException(); reply.writeFloat(0f); return true;
                case 4: reply.writeNoException(); reply.writeString(null); return true;
                case 5: reply.writeNoException(); reply.writeIntArray(null); return true;
                case 6: reply.writeNoException(); reply.writeFloatArray(null); return true;
                default: return super.onTransact(code, data, reply, flags);
            }
        }
    }

    static String getString(int key) throws Exception {
        IBinder g = getter();
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(DESC_GETTER);
            d.writeInt(key);
            if (!g.transact(4, d, r, 0)) return null;
            r.readException();
            return r.readString();
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    static int getInt(int key) throws Exception {
        IBinder g = getter();
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(DESC_GETTER);
            d.writeInt(key);
            if (!g.transact(1, d, r, 0)) return 0;
            r.readException();
            return r.readInt();
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    static boolean getBoolean(int key) throws Exception {
        IBinder g = getter();
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(DESC_GETTER);
            d.writeInt(key);
            if (!g.transact(3, d, r, 0)) return false;
            r.readException();
            return r.readInt() != 0;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    /** 扫描 key 空间：把所有有非空返回值的 key 记下来（结果写入 NavInfo.data，键为 S<key> / I<key>） */
    static synchronized String scan(int max) {
        StringBuilder sb = new StringBuilder();
        int found = 0;
        for (int k = 0; k <= max; k++) {
            String s = null;
            Integer n = null;
            try { s = getString(k); } catch (Throwable t) { sb.append("S").append(k).append(" ! ").append(t.getMessage()).append('\n'); break; }
            try { n = getInt(k); } catch (Throwable ignored) { }
            boolean hasS = s != null && s.trim().length() > 0;
            boolean hasI = n != null && n != 0;
            if (hasS || hasI) {
                found++;
                sb.append(hasS ? "S" : "I").append(k).append(" = ").append(hasS ? s : String.valueOf(n)).append('\n');
                NavInfo.putRaw((hasS ? "S" : "I") + k, hasS ? s : String.valueOf(n));
            }
        }
        return "扫描 0~" + max + "，有值的 key：" + found + " 个\n" + sb;
    }
}
