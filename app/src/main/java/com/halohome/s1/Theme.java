package com.halohome.s1;

/**
 * 配色取自 StradaOS 的 Halo 主题（GPLv3 开源源码）：
 * 三种时段（夜/黄昏/昼）× 明暗两套主色，背景为竖向三段渐变 + 右上角径向光。
 */
final class Theme {
    static final int NIGHT = 0, DUSK = 1, DAY = 2;

    private Theme() { }

    /** 由「时段设置 + 当前分钟数」算出时段。设置：0 自动 / 1 白天 / 2 黄昏 / 3 夜晚 */
    static int tod(int pref, int minuteOfDay) {
        if (pref == 1) return DAY;
        if (pref == 2) return DUSK;
        if (pref == 3) return NIGHT;
        int m = minuteOfDay;
        if (m >= 6 * 60 && m < 18 * 60) return DAY;      // 06:00–18:00 白天
        if (m >= 5 * 60 && m < 19 * 60) return DUSK;     // 前后一小时黄昏
        return NIGHT;
    }

    static int base(int t, boolean l) {
        return l ? (t == DAY ? 0xFFA9C7E4 : t == DUSK ? 0xFFEFC9B6 : 0xFFB4BCDC)
                 : (t == DAY ? 0xFF1D4577 : t == DUSK ? 0xFF261B40 : 0xFF0E1B35);
    }

    static int text(int t, boolean l) {
        return l ? (t == DAY ? 0xFF0C1D33 : t == DUSK ? 0xFF35182A : 0xFF13183A)
                 : (t == DAY ? 0xFFFFFFFF : t == DUSK ? 0xFFFFF7F2 : 0xFFF4F8FD);
    }

    static int tray(int t, boolean l) {
        return l ? (t == DAY ? 0xF7E3EEFA : t == DUSK ? 0xF7FBEAE0 : 0xF7E4E8F8)
                 : (t == DAY ? 0xF71C4372 : t == DUSK ? 0xF7382546 : 0xF7152646);
    }

    static int line(int t, boolean l) { return l ? 0x33000000 : 0x47FFFFFF; }

    /** 竖向渐变三段：顶 / 54% / 底 */
    static int[] grad(int t, boolean l) {
        if (l) {
            if (t == DAY) return new int[]{0xFFC6DCF1, 0xFFA9C7E4, 0xFF86ABD0};
            if (t == DUSK) return new int[]{0xFFF7DCCB, 0xFFEFC9B6, 0xFFCFA0AC};
            return new int[]{0xFFCCD2EA, 0xFFB4BCDC, 0xFF929BC4};
        }
        if (t == DAY) return new int[]{0xFF2C63A0, 0xFF1D4577, 0xFF0E2850};
        if (t == DUSK) return new int[]{0xFF4B2F5C, 0xFF261B40, 0xFF0D0A1D};
        return new int[]{0xFF1D3154, 0xFF0E1B35, 0xFF050A17};
    }

    /** 右上角径向光：中心 / 35% / 70% / 边缘 */
    static int[] glow(int t, boolean l) {
        if (l) {
            if (t == DAY) return new int[]{0xFFFFFFFF, 0xFFEAF3FC, 0x99CDE0F3, 0x00AAC8E6};
            if (t == DUSK) return new int[]{0xFFFFFDF6, 0xFFFFE9CF, 0x99FBD0AE, 0x00F1C8B4};
            return new int[]{0xFFF6F8FF, 0xFFE2E7F8, 0x99C9D0EB, 0x00B6BEDD};
        }
        if (t == DAY) return new int[]{0xFF8DBBE6, 0xFF5C94CF, 0x8C3F78B8, 0x002C63A0};
        if (t == DUSK) return new int[]{0xFFF3B48C, 0xFFC9786C, 0x9E8C4A60, 0x004A2A54};
        return new int[]{0xFF7C9DC2, 0xFF45658F, 0x8C263E66, 0x00142444};
    }
}
