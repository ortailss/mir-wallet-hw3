package ru.hw3.mirpaywallet;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {
    private static final String NAME = "mir_wallet_hw3_prefs";
    private static final String KEY_TIMER = "timer_seconds";
    private static final String KEY_THEME = "card_theme";
    private static final String KEY_VIBRATE = "vibrate";
    private static final String KEY_BRIGHTNESS = "boost_brightness";
    private static final String KEY_DPI_MODIFIED = "dpi_modified";
    private static final String KEY_MIR_DPI = "mir_launch_dpi";
    private static final String KEY_AUTO_RESET_DPI = "auto_reset_dpi";

    public static final int[] TIMER_OPTIONS = {15, 30, 45, 60};
    public static final int[] MIR_DPI_OPTIONS = {160, 180, 200};

    public static final class CardTheme {
        public final String title;
        public final String subtitle;
        public final int colorStart;
        public final int colorEnd;
        public final int accentColor;
        public final int stripeColor;
        public final int sheenColor;
        public final boolean darkText;
        public final String watermark;

        public CardTheme(String title, String subtitle, int colorStart, int colorEnd,
                         int accentColor, int stripeColor, int sheenColor,
                         boolean darkText, String watermark) {
            this.title = title;
            this.subtitle = subtitle;
            this.colorStart = colorStart;
            this.colorEnd = colorEnd;
            this.accentColor = accentColor;
            this.stripeColor = stripeColor;
            this.sheenColor = sheenColor;
            this.darkText = darkText;
            this.watermark = watermark;
        }
    }

    public static final CardTheme[] THEMES = {
        // 0: Neutral default Mir card (satin graphite / titanium)
        new CardTheme("МИР", "Бесконтактная", 0xFF363F4D, 0xFF141922, 0xFF8AB4F8, 0x77A8C7FA, 0x268AB4F8, false, ""),
        // 1: Sber (2025-2026 emerald-to-deep-green + lime sheen)
        new CardTheme("СБЕР", "СберКарта", 0xFF21A038, 0xFF094D24, 0xFF39E56F, 0xCC5AF588, 0x3344E878, false, ""),
        // 2: T-Bank Black (matte obsidian + signature yellow)
        new CardTheme("Т-БАНК", "Black", 0xFF22242A, 0xFF0B0C0F, 0xFFFFDD2D, 0xE6FFDD2D, 0x24FFDD2D, false, "Т"),
        // 3: VTB (updated royal blue + azure cyan sheen)
        new CardTheme("ВТБ", "Карта для жизни", 0xFF003DA5, 0xFF001B5E, 0xFF00AAFF, 0xCC00C8FF, 0x3800AAFF, false, ""),
        // 4: Alfa-Bank (iconic Alfa crimson + bold "А" watermark)
        new CardTheme("АЛЬФА", "Альфа-Карта", 0xFFEF3124, 0xFF8F100B, 0xFFFF5252, 0xCCFFFFFF, 0x2EFF7A6E, false, "А"),
        // 5: Gazprombank (deep sapphire + electric blue glow)
        new CardTheme("ГПБ", "Газпромбанк", 0xFF153078, 0xFF081236, 0xFF4C9AFF, 0xCC4C9AFF, 0x304C9AFF, false, ""),
        // 6: Ozon Bank (electric Ozon blue + signature magenta glow)
        new CardTheme("OZON", "Ozon Банк", 0xFF005BFF, 0xFF00237D, 0xFF4D94FF, 0xE6F91155, 0x40F91155, false, ""),
        // 7: Yandex Pay (2025-2026 dark plum/obsidian + Plus violet & Yandex yellow)
        new CardTheme("ЯНДЕКС", "Пэй", 0xFF271C42, 0xFF110D1C, 0xFF9E6BFF, 0xE6FCE000, 0x447B42F6, false, "Я"),
        // 8: Sovcombank Halva (rich berry crimson)
        new CardTheme("ХАЛВА", "Совкомбанк", 0xFFD91656, 0xFF4E0722, 0xFFFF4D88, 0xCCFF6B9D, 0x33FF4D88, false, ""),
        // 9: PSB (navy + vivid orange accent)
        new CardTheme("ПСБ", "Промсвязьбанк", 0xFF1C3478, 0xFF0C183D, 0xFFFF6B1A, 0xDDFF6B1A, 0x35FF6B1A, false, ""),
        // 10: Raiffeisen (authentic bright yellow + crisp black text)
        new CardTheme("РАЙФ", "Райффайзен", 0xFFFEE600, 0xFFE0C000, 0xFFFEE600, 0xCC18181B, 0x40FFFFFF, true, ""),
        // 11: MTS Bank (deep scarlet + dark crimson)
        new CardTheme("МТС", "МТС Деньги", 0xFFE30611, 0xFF47050B, 0xFFFF3B4E, 0xCCFFFFFF, 0x2EFF5252, false, ""),
        // 12: Pochta Bank (deep navy + turquoise)
        new CardTheme("ПОЧТА", "Почта Банк", 0xFF0C3C78, 0xFF061A38, 0xFF00C9B7, 0xCC00E0CC, 0x3300C9B7, false, ""),
        // 13: Altyn Wallet (yellow Mir card — golden yellow + dark obsidian text)
        new CardTheme("ALTYN", "Altyn Wallet", 0xFFFFD426, 0xFFE0A200, 0xFFFFD426, 0xCC18181B, 0x4DFFF3A1, true, "A")
    };

    private final SharedPreferences sp;

    public Prefs(Context ctx) {
        this.sp = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public int getTimerSeconds() {
        return sp.getInt(KEY_TIMER, 45);
    }

    public void setTimerSeconds(int seconds) {
        sp.edit().putInt(KEY_TIMER, seconds).apply();
    }

    public int cycleTimerSeconds() {
        int cur = getTimerSeconds();
        for (int i = 0; i < TIMER_OPTIONS.length; i++) {
            if (TIMER_OPTIONS[i] == cur) {
                int next = TIMER_OPTIONS[(i + 1) % TIMER_OPTIONS.length];
                setTimerSeconds(next);
                return next;
            }
        }
        setTimerSeconds(45);
        return 45;
    }

    public int getThemeIndex() {
        int idx = sp.getInt(KEY_THEME, 0);
        if (idx < 0 || idx >= THEMES.length) return 0;
        return idx;
    }

    public CardTheme getTheme() {
        return THEMES[getThemeIndex()];
    }

    public int cycleTheme() {
        int next = (getThemeIndex() + 1) % THEMES.length;
        sp.edit().putInt(KEY_THEME, next).apply();
        return next;
    }

    public boolean isVibrateEnabled() {
        return sp.getBoolean(KEY_VIBRATE, true);
    }

    public void setVibrateEnabled(boolean enabled) {
        sp.edit().putBoolean(KEY_VIBRATE, enabled).apply();
    }

    public boolean isBoostBrightness() {
        return sp.getBoolean(KEY_BRIGHTNESS, true);
    }

    public void setBoostBrightness(boolean enabled) {
        sp.edit().putBoolean(KEY_BRIGHTNESS, enabled).apply();
    }

    public boolean isDpiModified() {
        return sp.getBoolean(KEY_DPI_MODIFIED, false);
    }

    public void setDpiModified(boolean modified) {
        sp.edit().putBoolean(KEY_DPI_MODIFIED, modified).apply();
    }

    public int getMirLaunchDpi() {
        return sp.getInt(KEY_MIR_DPI, 200);
    }

    public int cycleMirLaunchDpi() {
        int cur = getMirLaunchDpi();
        for (int i = 0; i < MIR_DPI_OPTIONS.length; i++) {
            if (MIR_DPI_OPTIONS[i] == cur) {
                int next = MIR_DPI_OPTIONS[(i + 1) % MIR_DPI_OPTIONS.length];
                sp.edit().putInt(KEY_MIR_DPI, next).apply();
                return next;
            }
        }
        sp.edit().putInt(KEY_MIR_DPI, 200).apply();
        return 200;
    }

    public boolean isAutoResetDpi() {
        return sp.getBoolean(KEY_AUTO_RESET_DPI, false);
    }

    public void setAutoResetDpi(boolean enabled) {
        sp.edit().putBoolean(KEY_AUTO_RESET_DPI, enabled).apply();
    }
}
