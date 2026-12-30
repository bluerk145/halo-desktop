package com.halohome.s1;

import java.util.Calendar;

/**
 * 日出日落（维基「Sunrise equation」近似算法，误差 ±3 分钟）。
 * 用来让 Halo 配色按真实日照切换：白天 / 黄昏 / 夜晚。
 */
final class Sun {
    private Sun() { }

    /** 返回 {日出, 日落}（当天 0 点起的本地分钟数）；极昼/极夜返回 null。 */
    static int[] times(Calendar now, double lat, double lon) {
        Calendar dayStart = (Calendar) now.clone();
        dayStart.set(Calendar.HOUR_OF_DAY, 0);
        dayStart.set(Calendar.MINUTE, 0);
        dayStart.set(Calendar.SECOND, 0);
        dayStart.set(Calendar.MILLISECOND, 0);
        double dayStartJd = dayStart.getTimeInMillis() / 86400000.0 + 2440587.5;   // 本地 0 点的儒略日
        double jd = dayStartJd + 0.5;                                             // 当天正午
        long n = Math.round(jd - 2451545.0 + 0.0008 - lon / 360.0);               // 自 2000-01-01 的天数
        double jStar = n - lon / 360.0;                                            // 近似恒星日（经度西侧为正）
        double M = norm(357.5291 + 0.98560028 * jStar);                            // 平近点角
        double C = 1.9148 * Math.sin(rad(M)) + 0.0200 * Math.sin(rad(2 * M)) + 0.0003 * Math.sin(rad(3 * M));
        double lam = norm(M + C + 180 + 102.9372);                                 // 黄经
        double jTransit = 2451545.0 + jStar + 0.0053 * Math.sin(rad(M)) - 0.0069 * Math.sin(rad(2 * lam));
        double dec = Math.asin(Math.sin(rad(lam)) * Math.sin(rad(23.44)));
        double cosW = (Math.sin(rad(-0.83)) - Math.sin(rad(lat)) * Math.sin(dec))
                / (Math.cos(rad(lat)) * Math.cos(dec));
        if (cosW < -1 || cosW > 1) return null;                                    // 极昼 / 极夜
        double w = Math.toDegrees(Math.acos(cosW)) / 360.0;
        double jRise = jTransit - w, jSet = jTransit + w;
        int rise = (int) Math.round((jRise - dayStartJd) * 1440);
        int set = (int) Math.round((jSet - dayStartJd) * 1440);
        return new int[]{rise, set};
    }

    /** 给定日出日落，判断当前分钟处在哪个时段。 */
    static int tod(int rise, int set, int minute) {
        if (minute >= rise && minute < set - 20) return Theme.DAY;
        if (minute >= set - 20 && minute < set + 60) return Theme.DUSK;    // 日落前 20 分到日落后 60 分
        if (minute >= rise - 45 && minute < rise) return Theme.DUSK;       // 日出前 45 分
        return Theme.NIGHT;
    }

    private static double rad(double d) { return Math.toRadians(d); }
    private static double norm(double d) { d = d % 360; return d < 0 ? d + 360 : d; }
}
