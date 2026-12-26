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

        public CardTheme(String title, String subtitle, int colorStart, int colorEnd, int accentColor, int stripeColor) {
            this.title = title;
            this.subtitle = subtitle;
            this.colorStart = colorStart;
            this.colorEnd = colorEnd;
            this.accentColor = accentColor;
            this.stripeColor = stripeColor;
        }
    }

    public static final CardTheme[] THEMES = {
        // 0: Neutral default Mir card (graphite / silver-blue — distinct from Sber!)
        new CardTheme("МИР", "Бесконтактная", 0xFF343B46, 0xFF151920, 0xFF8AB4F8, 0x66A8C7FA),
        // 1: Sber
        new CardTheme("СБЕР", "СберКарта", 0xFF1A9E48, 0xFF0A4A22, 0xFF39E56F, 0x9939E56F),
        // 2: T-Bank
        new CardTheme("Т-БАНК", "Black", 0xFF28292E, 0xFF0F1013, 0xFFFFDD2D, 0xCCFFDD2D),
        // 3: VTB
        new CardTheme("ВТБ", "Мультикарта", 0xFF1155C4, 0xFF062154, 0xFF4DA3FF, 0x994DA3FF),
        // 4: Alfa-Bank
        new CardTheme("АЛЬФА", "Альфа-Карта", 0xFFD92121, 0xFF630A0A, 0xFFFF5252, 0x99FF6E6E),
        // 5: Gazprombank
        new CardTheme("ГПБ", "Газпромбанк", 0xFF1D3E91, 0xFF0A1A45, 0xFF54A8FF, 0x9954A8FF),
        // 6: Ozon Bank
        new CardTheme("OZON", "Ozon Банк", 0xFF005BFF, 0xFF002275, 0xFF4D94FF, 0xCCF91155),
        // 7: Yandex Pay
        new CardTheme("ЯНДЕКС", "Пэй", 0xFF5D2CE0, 0xFF1E0F4A, 0xFFA78BFA, 0xCCF5C842),
        // 8: Sovcombank Halva
        new CardTheme("ХАЛВА", "Совкомбанк", 0xFFB01C52, 0xFF470820, 0xFFFF4D88, 0xCCFF4D88),
        // 9: PSB
        new CardTheme("ПСБ", "Промсвязьбанк", 0xFF1B357A, 0xFF0C183D, 0xFFFF7A33, 0xCCFF6B2B),
        // 10: Raiffeisen
        new CardTheme("РАЙФ", "Райффайзен", 0xFF33301A, 0xFF15140C, 0xFFFEE600, 0xDDFEE600),
        // 11: MTS Bank
        new CardTheme("МТС", "МТС Деньги", 0xFFC8102E, 0xFF2B070E, 0xFFFF3B4E, 0xCCFF3B4E),
        // 12: Pochta Bank
        new CardTheme("ПОЧТА", "Почта Банк", 0xFF0B3F75, 0xFF051B36, 0xFF2ED4C6, 0x992ED4C6)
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
