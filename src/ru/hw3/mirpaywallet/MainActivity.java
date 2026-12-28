package ru.hw3.mirpaywallet;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.Toast;

public final class MainActivity extends Activity implements WalletView.Listener {
    private Prefs prefs;
    private WalletView walletView;
    private CountDownTimer timer;
    private ValueAnimator pulseAnimator;
    private ValueAnimator introAnimator;
    private MirPayHelper.Status currentStatus = MirPayHelper.Status.READY;
    private long totalMs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        applyBrightness();

        walletView = new WalletView(this);
        walletView.setListener(this);
        setContentView(walletView);

        pulseAnimator = ValueAnimator.ofFloat(0f, 1f);
        pulseAnimator.setDuration(1800);
        pulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
        pulseAnimator.setInterpolator(new LinearInterpolator());
        pulseAnimator.addUpdateListener(anim -> walletView.setPulsePhase((Float) anim.getAnimatedValue()));

        introAnimator = ValueAnimator.ofFloat(0f, 1f);
        introAnimator.setDuration(220);
        introAnimator.setInterpolator(new DecelerateInterpolator(2f));
        introAnimator.addUpdateListener(anim -> walletView.setIntroProgress((Float) anim.getAnimatedValue()));
        walletView.setIntroProgress(0f);
        introAnimator.start();

        vibrateShort(35);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!MirPayHelper.isWearOs(this) && prefs.isDpiModified() && prefs.isAutoResetDpi()) {
            DpiHelper.Result res = DpiHelper.resetDpi(this);
            if (res.ok) {
                prefs.setDpiModified(false);
            }
        }
        applyBrightness();
        walletView.setTheme(prefs.getTheme());
        walletView.setLoyaltyCards(new LoyaltyStore(this).list());
        walletView.requestFocus();
        refreshStatus();
        startCountdown();
        if (pulseAnimator != null && !pulseAnimator.isRunning()) {
            pulseAnimator.start();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopCountdown();
        if (pulseAnimator != null && pulseAnimator.isRunning()) {
            pulseAnimator.cancel();
        }
        if (introAnimator != null && introAnimator.isRunning()) {
            introAnimator.cancel();
            walletView.setIntroProgress(1f);
        }
    }

    @Override
    protected void onDestroy() {
        stopCountdown();
        if (pulseAnimator != null) {
            pulseAnimator.cancel();
        }
        if (introAnimator != null) {
            introAnimator.cancel();
        }
        super.onDestroy();
    }

    private void applyBrightness() {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = prefs.isBoostBrightness() ? 0.9f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        getWindow().setAttributes(lp);
    }

    private void refreshStatus() {
        currentStatus = MirPayHelper.getStatus(this);
        walletView.setStatus(currentStatus, !MirPayHelper.isWearOs(this) && prefs.isDpiModified());
    }

    private void startCountdown() {
        stopCountdown();
        int seconds = prefs.getTimerSeconds();
        totalMs = seconds * 1000L;
        walletView.setTimerState(1f, seconds);

        timer = new CountDownTimer(totalMs, 100L) {
            @Override
            public void onTick(long millisUntilFinished) {
                float p = (float) millisUntilFinished / (float) totalMs;
                int sec = (int) Math.ceil(millisUntilFinished / 1000.0);
                walletView.setTimerState(p, sec);
            }

            @Override
            public void onFinish() {
                walletView.setTimerState(0f, 0);
                vibrateDouble();
                finish();
            }
        }.start();
    }

    private void stopCountdown() {
        if (timer != null) {
            timer.cancel();
            timer = null;
        }
    }

    @Override
    public void onCardTap() {
        vibrateShort(25);
        startCountdown();
        Toast.makeText(this, "Таймер обновлён", Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onStatusTap() {
        vibrateShort(25);
        if (!MirPayHelper.isWearOs(this) && prefs.isDpiModified()) {
            DpiHelper.Result res = DpiHelper.resetDpi(this);
            if (res.ok) {
                prefs.setDpiModified(false);
                refreshStatus();
            }
            Toast.makeText(this, res.message, Toast.LENGTH_SHORT).show();
            return;
        }
        switch (currentStatus) {
            case NOT_DEFAULT_PAYMENT:
                if (MirPayHelper.requestSetDefaultPayment(this)) {
                    walletView.postDelayed(this::refreshStatus, 200L);
                }
                break;
            case NFC_DISABLED:
                MirPayHelper.openNfcPaymentSettings(this);
                break;
            case NOT_INSTALLED:
                stopCountdown();
                startActivity(new Intent(this, SettingsActivity.class));
                Toast.makeText(this, "Нажмите «Установить Mir Pay»", Toast.LENGTH_SHORT).show();
                break;
            case READY:
                Toast.makeText(this, "Mir Pay готов к оплате по NFC", Toast.LENGTH_SHORT).show();
                break;
            default:
                MirPayHelper.openNfcPaymentSettings(this);
                break;
        }
    }

    @Override
    public void onSettingsTap() {
        vibrateShort(25);
        stopCountdown();
        startActivity(new Intent(this, SettingsActivity.class));
    }

    @Override
    public void onOpenMirPayTap() {
        vibrateShort(25);
        if (!MirPayHelper.isMirPayInstalled(this)) {
            Toast.makeText(this, "Mir Pay не установлен — установите в настройках", Toast.LENGTH_LONG).show();
            return;
        }
        stopCountdown();
        if (MirPayHelper.isWearOs(this)) {
            MirPayHelper.launchMirPay(this);
            return;
        }
        int targetDpi = prefs.getMirLaunchDpi();
        DpiHelper.Result res = DpiHelper.setDpi(this, targetDpi);
        if (res.ok) {
            prefs.setDpiModified(true);
            refreshStatus();
            final Context appCtx = getApplicationContext();
            new Handler(Looper.getMainLooper()).postDelayed(() -> MirPayHelper.launchMirPay(appCtx), 150L);
        } else {
            Toast.makeText(this, res.message, Toast.LENGTH_SHORT).show();
            MirPayHelper.launchMirPay(this);
        }
    }

    @Override
    public void onSwipeClose() {
        vibrateShort(20);
        finish();
    }

    @Override
    public void onSwipeUpLoyalty() {
        vibrateShort(25);
        stopCountdown();
        startActivity(new Intent(this, LoyaltyCardsActivity.class));
        overridePendingTransition(R.anim.slide_in_bottom, R.anim.stay_still);
    }

    @Override
    public void onLoyaltyCardTap(LoyaltyStore.Card card) {
        if (card == null) {
            onSwipeUpLoyalty();
            return;
        }
        vibrateShort(25);
        stopCountdown();
        Intent i = new Intent(this, LoyaltyCardsActivity.class);
        i.putExtra(LoyaltyCardsActivity.EXTRA_CARD_ID, card.id);
        startActivity(i);
        overridePendingTransition(R.anim.slide_in_bottom, R.anim.stay_still);
    }

    @Override
    public void onFanScrolled() {
        vibrateShort(15);
        startCountdown();
    }

    private void vibrateShort(long ms) {
        if (!prefs.isVibrateEnabled()) return;
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) {
                v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            }
        } catch (Throwable ignored) {
        }
    }

    private void vibrateDouble() {
        if (!prefs.isVibrateEnabled()) return;
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) {
                v.vibrate(VibrationEffect.createWaveform(new long[]{0, 40, 70, 40}, -1));
            }
        } catch (Throwable ignored) {
        }
    }
}
