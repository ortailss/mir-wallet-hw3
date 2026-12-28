package ru.hw3.mirpaywallet;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public final class SettingsActivity extends Activity implements UpdateHelper.ProgressListener {
    private Prefs prefs;
    private boolean isWearOs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView statusLabel;
    private TextView dpiLabel;
    private TextView openMirBtn;
    private TextView mirDpiBtn;
    private TextView autoResetBtn;
    private TextView timerBtn;
    private TextView themeBtn;
    private TextView loyaltyBtn;
    private TextView vibBtn;
    private TextView brightBtn;
    private TextView mirUpdateBtn;
    private TextView selfUpdateBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        isWearOs = MirPayHelper.isWearOs(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.BLACK);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        int padH = dp(22);
        int padV = dp(46);
        root.setPadding(padH, padV, padH, padV);

        TextView title = new TextView(this);
        title.setText("M-Кошелёк");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        statusLabel = makeInfoText();
        root.addView(statusLabel);

        // 1. Open Mir Pay (Wear OS opens directly without DPI change; Huawei uses configured DPI)
        openMirBtn = makePillButton("Открыть Mir Pay", 0xFF15452F, 0xFF39E58F, v -> {
            vibrateTick(false);
            if (isWearOs) {
                MirPayHelper.launchMirPay(this);
            } else {
                launchMirPayWithDpi(prefs.getMirLaunchDpi());
            }
        });
        root.addView(openMirBtn);

        // 2. Open Mir Pay in 160 DPI (Huawei Watch 3/4 only)
        if (!isWearOs) {
            root.addView(makePillButton("Mir Pay в 160 DPI (карты)", 0xFF1E2D3D, 0xFF7CC4FF, v -> {
                vibrateTick(false);
                launchMirPayWithDpi(160);
            }));
        }

        // 3. Default NFC Payment
        root.addView(makePillButton("Сделать Mir Pay основным NFC", 0xFF2B2412, 0xFFFFCA58, v -> {
            vibrateTick(false);
            if (MirPayHelper.requestSetDefaultPayment(this)) {
                handler.postDelayed(this::refreshLabels, 200L);
            }
        }));

        // 4. DPI switcher controls (Huawei Watch 3/4 only — hidden on Wear OS)
        if (!isWearOs) {
            dpiLabel = makeInfoText();
            root.addView(dpiLabel);

            LinearLayout dpiRow = new LinearLayout(this);
            dpiRow.setOrientation(LinearLayout.HORIZONTAL);
            dpiRow.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rowLp.topMargin = dp(4);
            rowLp.bottomMargin = dp(6);
            dpiRow.setLayoutParams(rowLp);

            dpiRow.addView(makeSmallButton("160", v -> { vibrateTick(false); applyDpi(160); }));
            dpiRow.addView(makeSmallButton("200", v -> { vibrateTick(false); applyDpi(200); }));
            dpiRow.addView(makeSmallButton("Сброс", v -> { vibrateTick(false); resetDpi(); }));
            root.addView(dpiRow);

            mirDpiBtn = makePillButton("", 0xFF1A1E24, Color.WHITE, v -> {
                vibrateTick(false);
                prefs.cycleMirLaunchDpi();
                refreshLabels();
            });
            root.addView(mirDpiBtn);

            autoResetBtn = makePillButton("", 0xFF1A1E24, Color.WHITE, v -> {
                vibrateTick(false);
                prefs.setAutoResetDpi(!prefs.isAutoResetDpi());
                refreshLabels();
            });
            root.addView(autoResetBtn);
        }

        // 5. Card Theme (14 popular bank designs, Altyn always last)
        themeBtn = makePillButton("", 0xFF1A1E24, Color.WHITE, v -> {
            vibrateTick(false);
            prefs.cycleTheme();
            refreshLabels();
        });
        root.addView(themeBtn);

        // 5b. Loyalty / Discount cards (barcode & QR wallet)
        loyaltyBtn = makePillButton("", 0xFF102B1F, 0xFF2EE58C, v -> {
            vibrateTick(false);
            startActivity(new Intent(this, LoyaltyCardsActivity.class));
        });
        root.addView(loyaltyBtn);

        // 6. Timer
        timerBtn = makePillButton("", 0xFF1A1E24, Color.WHITE, v -> {
            vibrateTick(false);
            prefs.cycleTimerSeconds();
            refreshLabels();
        });
        root.addView(timerBtn);

        // 7. Vibration
        vibBtn = makePillButton("", 0xFF1A1E24, Color.WHITE, v -> {
            boolean next = !prefs.isVibrateEnabled();
            prefs.setVibrateEnabled(next);
            if (next) vibrateTick(true);
            refreshLabels();
        });
        root.addView(vibBtn);

        // 8. Brightness
        brightBtn = makePillButton("", 0xFF1A1E24, Color.WHITE, v -> {
            vibrateTick(false);
            prefs.setBoostBrightness(!prefs.isBoostBrightness());
            refreshLabels();
        });
        root.addView(brightBtn);

        // 9. Updates section
        TextView updHeader = makeInfoText();
        updHeader.setText("Обновления");
        root.addView(updHeader);

        mirUpdateBtn = makePillButton("", 0xFF18222C, 0xFF9AD0FF, v -> { vibrateTick(false); onMirPayUpdateClick(); });
        root.addView(mirUpdateBtn);

        selfUpdateBtn = makePillButton("", 0xFF1E1A2B, 0xFFCDB4FF, v -> { vibrateTick(false); onSelfUpdateClick(); });
        root.addView(selfUpdateBtn);

        // 10. Back button
        root.addView(makePillButton("Назад к оплате", 0xFF22262E, 0xFFCCCCCC, v -> {
            vibrateTick(false);
            if (UpdateHelper.isBusy()) {
                Toast.makeText(this, "Дождитесь завершения загрузки...", Toast.LENGTH_SHORT).show();
                return;
            }
            finish();
        }));

        scroll.addView(root);
        setContentView(scroll);
        refreshLabels();
    }

    @Override
    protected void onStart() {
        super.onStart();
        UpdateHelper.setListener(this);
    }

    @Override
    protected void onStop() {
        UpdateHelper.clearListener(this);
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshLabels();
    }

    private void launchMirPayWithDpi(int dpi) {
        if (!MirPayHelper.isMirPayInstalled(this)) {
            Toast.makeText(this, "Mir Pay не установлен — нажмите «Установить Mir Pay» ниже", Toast.LENGTH_LONG).show();
            return;
        }
        DpiHelper.Result res = DpiHelper.setDpi(this, dpi);
        if (res.ok) {
            prefs.setDpiModified(true);
            refreshLabels();
            final android.content.Context appCtx = getApplicationContext();
            handler.postDelayed(() -> MirPayHelper.launchMirPay(appCtx), 150L);
        } else {
            Toast.makeText(this, res.message, Toast.LENGTH_LONG).show();
            MirPayHelper.launchMirPay(this);
        }
    }

    @Override
    public void onBackPressed() {
        if (UpdateHelper.isBusy()) {
            Toast.makeText(this, "Дождитесь завершения загрузки...", Toast.LENGTH_SHORT).show();
            return;
        }
        super.onBackPressed();
    }

    private void onMirPayUpdateClick() {
        UpdateHelper.installOrUpdateMirPay(this);
    }

    private void onSelfUpdateClick() {
        UpdateHelper.checkAndInstallSelfUpdate(this);
    }

    @Override
    public void onUpdateProgress(String kind, String text) {
        if ("mir".equals(kind)) {
            mirUpdateBtn.setText(text);
        } else if ("self".equals(kind)) {
            selfUpdateBtn.setText(text);
        }
    }

    @Override
    public void onUpdateDone(String kind, String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        refreshUpdateButtons();
    }

    private void applyDpi(int dpi) {
        DpiHelper.Result res = DpiHelper.setDpi(this, dpi);
        if (res.ok) {
            prefs.setDpiModified(true);
            refreshLabels();
        }
        Toast.makeText(this, res.message, res.ok ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
    }

    private void resetDpi() {
        DpiHelper.Result res = DpiHelper.resetDpi(this);
        if (res.ok) {
            prefs.setDpiModified(false);
            refreshLabels();
        }
        Toast.makeText(this, res.message, res.ok ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
    }

    private void refreshLabels() {
        MirPayHelper.Status st = MirPayHelper.getStatus(this);
        String stText;
        switch (st) {
            case READY:
                stText = "Статус: NFC и Mir Pay готовы";
                break;
            case NOT_DEFAULT_PAYMENT:
                stText = "Статус: Mir Pay не выбран основным";
                break;
            case NFC_DISABLED:
                stText = "Статус: NFC выключен";
                break;
            case NOT_INSTALLED:
                stText = "Статус: Mir Pay не установлен";
                break;
            default:
                stText = "Статус: NFC недоступен";
                break;
        }
        statusLabel.setText(stText);

        if (isWearOs) {
            openMirBtn.setText("Открыть Mir Pay");
        } else {
            String perm = DpiHelper.hasWriteSecureSettings(this) ? "доступ есть" : "нужен pm grant";
            dpiLabel.setText("Экран: " + DpiHelper.getCurrentDpi(this) + " DPI (" + perm + ")");

            int launchDpi = prefs.getMirLaunchDpi();
            openMirBtn.setText("Открыть Mir Pay (" + launchDpi + " DPI)");
            mirDpiBtn.setText("DPI кнопки MIR: " + launchDpi);
            autoResetBtn.setText("Авто-сброс DPI: " + (prefs.isAutoResetDpi() ? "Вкл" : "Выкл"));
        }

        Prefs.CardTheme th = prefs.getTheme();
        int idx = prefs.getThemeIndex() + 1;
        themeBtn.setText("Карта (" + idx + "/" + Prefs.THEMES.length + "): " + th.title);
        themeBtn.setTextColor(th.darkText ? 0xFF141518 : Color.WHITE);
        if (th.colorMid != 0) {
            GradientDrawable gd = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    new int[]{th.colorStart, th.colorMid, th.colorEnd});
            gd.setCornerRadius(dp(20));
            gd.setStroke(dp(1), th.accentColor);
            themeBtn.setBackground(gd);
        } else {
            styleButtonBg(themeBtn, th.colorEnd, th.accentColor);
        }

        int loyaltyCnt = new LoyaltyStore(this).count();
        loyaltyBtn.setText(loyaltyCnt > 0 ? ("Скидочные карты (" + loyaltyCnt + ")") : "Скидочные карты (+ QR)");

        timerBtn.setText("Таймер: " + prefs.getTimerSeconds() + " сек");
        vibBtn.setText("Вибрация: " + (prefs.isVibrateEnabled() ? "Вкл" : "Выкл"));
        brightBtn.setText("Яркость при оплате: " + (prefs.isBoostBrightness() ? "Макс" : "Авто"));

        refreshUpdateButtons();
    }

    private void refreshUpdateButtons() {
        String active = UpdateHelper.getActiveKind();
        String prog = UpdateHelper.getActiveProgress();
        if ("mir".equals(active) && prog != null) {
            mirUpdateBtn.setText(prog);
        } else {
            String mirVer = UpdateHelper.getInstalledVersion(this, MirPayHelper.getMirPayPkg(this));
            String mirTitle = isWearOs ? "Mir Pay Watch" : "Mir Pay";
            mirUpdateBtn.setText(mirVer != null ? ("Обновить " + mirTitle + " (" + mirVer + ")") : ("Установить " + mirTitle));
        }
        if ("self".equals(active) && prog != null) {
            selfUpdateBtn.setText(prog);
        } else {
            String myVer = UpdateHelper.getInstalledVersion(this, getPackageName());
            selfUpdateBtn.setText("Обновить M-Кошелёк (v" + (myVer != null ? myVer : "3.0.1") + ")");
        }
    }

    private TextView makeInfoText() {
        TextView tv = new TextView(this);
        tv.setTextColor(0xFF9AA3AE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(4);
        tv.setLayoutParams(lp);
        return tv;
    }

    private TextView makePillButton(String text, int bgColor, int textColor, View.OnClickListener onClick) {
        TextView btn = new TextView(this);
        btn.setText(text);
        btn.setTextColor(textColor);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(12), dp(10), dp(12), dp(10));
        styleButtonBg(btn, bgColor, 0x22FFFFFF);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(onClick);
        return btn;
    }

    private void styleButtonBg(View btn, int bgColor, int strokeColor) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bgColor);
        gd.setCornerRadius(dp(20));
        gd.setStroke(dp(1), strokeColor);
        btn.setBackground(gd);
    }

    private TextView makeSmallButton(String text, View.OnClickListener onClick) {
        TextView btn = new TextView(this);
        btn.setText(text);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(6), dp(9), dp(6), dp(9));
        styleButtonBg(btn, 0xFF1F242C, 0x26FFFFFF);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(3);
        lp.rightMargin = dp(3);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(onClick);
        return btn;
    }

    private void vibrateTick(boolean force) {
        if (!force && !prefs.isVibrateEnabled()) return;
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) {
                v.vibrate(VibrationEffect.createOneShot(18, VibrationEffect.DEFAULT_AMPLITUDE));
            }
        } catch (Throwable ignored) {
        }
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
