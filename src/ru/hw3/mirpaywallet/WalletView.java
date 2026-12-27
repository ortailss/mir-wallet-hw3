package ru.hw3.mirpaywallet;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

public final class WalletView extends View {
    public interface Listener {
        void onCardTap();
        void onStatusTap();
        void onSettingsTap();
        void onOpenMirPayTap();
        void onSwipeClose();
        void onSwipeUpLoyalty();
    }

    private Listener listener;
    private float downX = 0f;
    private float downY = 0f;
    private boolean shadersDirty = true;
    private int lastW = 0;
    private int lastH = 0;
    private Prefs.CardTheme theme = Prefs.THEMES[0];
    private MirPayHelper.Status status = MirPayHelper.Status.READY;
    private boolean dpiModified = false;

    private float progress = 1f;
    private int secondsLeft = 45;
    private float pulsePhase = 0f;
    private int loyaltyCardCount = 0;

    private final Paint bgGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardSheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint watermarkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint chipPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint chipLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint btnPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint btnStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF arcRect = new RectF();
    private final RectF cardRect = new RectF();
    private final RectF statusRect = new RectF();
    private final RectF settingsRect = new RectF();
    private final RectF openMirRect = new RectF();
    private final RectF chipRect = new RectF();
    private final RectF waveRect = new RectF();

    public WalletView(Context context) {
        super(context);
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setColor(0xFF1A1E24);

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);

        cardBorderPaint.setStyle(Paint.Style.STROKE);
        cardBorderPaint.setColor(0x44FFFFFF);

        chipPaint.setStyle(Paint.Style.FILL);
        chipPaint.setColor(0xFFE8C55A);

        chipLinePaint.setStyle(Paint.Style.STROKE);
        chipLinePaint.setColor(0xAA6B5416);

        wavePaint.setStyle(Paint.Style.STROKE);
        wavePaint.setStrokeCap(Paint.Cap.ROUND);

        textPaint.setColor(Color.WHITE);
        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));

        subTextPaint.setColor(0xCCFFFFFF);
        subTextPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));

        btnPaint.setStyle(Paint.Style.FILL);
        btnPaint.setColor(0xFF181C22);

        btnStrokePaint.setStyle(Paint.Style.STROKE);
        btnStrokePaint.setColor(0x33FFFFFF);

        watermarkPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        watermarkPaint.setTextAlign(Paint.Align.RIGHT);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setTheme(Prefs.CardTheme theme) {
        this.theme = theme;
        this.shadersDirty = true;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        shadersDirty = true;
    }

    public void setStatus(MirPayHelper.Status status, boolean dpiModified) {
        this.status = status;
        this.dpiModified = dpiModified;
        invalidate();
    }

    public void setTimerState(float progress, int secondsLeft) {
        this.progress = Math.max(0f, Math.min(1f, progress));
        this.secondsLeft = Math.max(0, secondsLeft);
        invalidate();
    }

    public void setPulsePhase(float phase) {
        this.pulsePhase = phase;
        invalidate();
    }

    public void setLoyaltyCardCount(int count) {
        this.loyaltyCardCount = Math.max(0, count);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float size = Math.min(w, h);
        float cx = w * 0.5f;
        float cy = h * 0.5f;

        // 1. Pure black AMOLED background + cached radial glow
        c.drawColor(Color.BLACK);
        if (shadersDirty || w != lastW || h != lastH) {
            lastW = w;
            lastH = h;
            shadersDirty = false;
            int glowColor = (theme.accentColor & 0x00FFFFFF) | 0x33000000;
            bgGlowPaint.setShader(new RadialGradient(cx, cy, size * 0.48f, glowColor, Color.TRANSPARENT, Shader.TileMode.CLAMP));
            float cw = size * 0.68f;
            float ch = cw * 0.56f;
            float cTop = cy - ch * 0.52f;
            cardPaint.setShader(new LinearGradient(
                    cx - cw * 0.5f, cTop, cx + cw * 0.5f, cTop + ch,
                    theme.colorStart, theme.colorEnd, Shader.TileMode.CLAMP));
            cardSheenPaint.setShader(new RadialGradient(
                    cx + cw * 0.32f, cTop + ch * 0.22f, cw * 0.62f,
                    theme.sheenColor, Color.TRANSPARENT, Shader.TileMode.CLAMP));
        }
        c.drawCircle(cx, cy, size * 0.48f, bgGlowPaint);

        // 2. Outer circular progress ring along watch bezel
        float ringStroke = size * 0.024f;
        float ringPad = ringStroke * 1.15f;
        arcRect.set(cx - size * 0.5f + ringPad, cy - size * 0.5f + ringPad,
                cx + size * 0.5f - ringPad, cy + size * 0.5f - ringPad);
        trackPaint.setStrokeWidth(ringStroke);
        c.drawArc(arcRect, 0f, 360f, false, trackPaint);

        arcPaint.setStrokeWidth(ringStroke);
        int ringColor = (secondsLeft <= 10) ? 0xFFFF5252 : theme.accentColor;
        arcPaint.setColor(ringColor);
        c.drawArc(arcRect, -90f, 360f * progress, false, arcPaint);

        // 3. Top status pill
        String statusText;
        int pillBg;
        int dotColor;
        if (dpiModified) {
            statusText = "ВЕРНУТЬ DPI";
            pillBg = 0xFF3A280A;
            dotColor = 0xFFFFB020;
        } else {
            switch (status) {
                case READY:
                    statusText = "NFC ГОТОВ";
                    pillBg = 0xFF102A1E;
                    dotColor = 0xFF2EE58C;
                    break;
                case NOT_DEFAULT_PAYMENT:
                    statusText = "ВЫБРАТЬ MIR PAY";
                    pillBg = 0xFF3A280A;
                    dotColor = 0xFFFFB020;
                    break;
                case NFC_DISABLED:
                    statusText = "ВКЛЮЧИТЬ NFC";
                    pillBg = 0xFF3B1212;
                    dotColor = 0xFFFF5252;
                    break;
                case NOT_INSTALLED:
                    statusText = "НЕТ MIR PAY";
                    pillBg = 0xFF3B1212;
                    dotColor = 0xFFFF5252;
                    break;
                default:
                    statusText = "НЕТ NFC";
                    pillBg = 0xFF2C1E1E;
                    dotColor = 0xFFFF7043;
                    break;
            }
        }

        float statusTextSize = size * 0.045f;
        textPaint.setTextSize(statusTextSize);
        textPaint.setTextAlign(Paint.Align.CENTER);
        float maxPillW = size * 0.55f;
        float textW = textPaint.measureText(statusText);
        if (textW + size * 0.13f > maxPillW && textW > 0) {
            statusTextSize *= (maxPillW - size * 0.13f) / textW;
            textPaint.setTextSize(statusTextSize);
            textW = textPaint.measureText(statusText);
        }
        float pillH = size * 0.098f;
        float pillW = Math.min(maxPillW, textW + size * 0.13f);
        float pillTop = cy - size * 0.34f;
        statusRect.set(cx - pillW * 0.5f, pillTop, cx + pillW * 0.5f, pillTop + pillH);

        pillPaint.setColor(pillBg);
        c.drawRoundRect(statusRect, pillH * 0.5f, pillH * 0.5f, pillPaint);
        pillPaint.setColor(dotColor);
        float dotR = size * 0.014f;
        c.drawCircle(statusRect.left + size * 0.045f, statusRect.centerY(), dotR, pillPaint);

        textPaint.setColor(Color.WHITE);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float textBaseY = statusRect.centerY() - (fm.ascent + fm.descent) * 0.5f;
        c.drawText(statusText, statusRect.centerX() + size * 0.015f, textBaseY, textPaint);

        // 4. Center Bank Card (1.58:1 aspect ratio, fits comfortably inside circle)
        float cardW = size * 0.68f;
        float cardH = cardW * 0.56f;
        float cardTop = cy - cardH * 0.52f;
        cardRect.set(cx - cardW * 0.5f, cardTop, cx + cardW * 0.5f, cardTop + cardH);
        float cardCorner = size * 0.045f;
        c.drawRoundRect(cardRect, cardCorner, cardCorner, cardPaint);
        c.drawRoundRect(cardRect, cardCorner, cardCorner, cardSheenPaint);

        // Optional subtle brand watermark glyph inside card
        if (theme.watermark != null && !theme.watermark.isEmpty()) {
            watermarkPaint.setTextSize(cardH * 0.72f);
            watermarkPaint.setColor(theme.darkText ? 0x16000000 : 0x16FFFFFF);
            c.drawText(theme.watermark, cardRect.right - cardW * 0.08f, cardRect.bottom - cardH * 0.22f, watermarkPaint);
        }

        // Signature bank accent stripe along top-left edge of card
        pillPaint.setColor(theme.stripeColor);
        float barH = cardH * 0.055f;
        c.drawRoundRect(
                cardRect.left + cardW * 0.09f,
                cardRect.top + cardH * 0.07f,
                cardRect.left + cardW * 0.36f,
                cardRect.top + cardH * 0.07f + barH,
                barH * 0.5f, barH * 0.5f, pillPaint);

        cardBorderPaint.setStrokeWidth(size * 0.006f);
        cardBorderPaint.setColor(theme.darkText ? 0x33000000 : 0x44FFFFFF);
        c.drawRoundRect(cardRect, cardCorner, cardCorner, cardBorderPaint);

        int mainFg = theme.darkText ? 0xFF141518 : Color.WHITE;
        int subFg = theme.darkText ? 0xB8141518 : 0xCCFFFFFF;
        int mirFg = theme.darkText ? 0xE6141518 : 0xEEFFFFFF;
        int waveRgb = theme.darkText ? 20 : 255;

        // Bank title (top-left of card)
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(cardH * 0.195f);
        textPaint.setColor(mainFg);
        c.drawText(theme.title, cardRect.left + cardW * 0.09f, cardRect.top + cardH * 0.32f, textPaint);

        // Subtitle (under title)
        subTextPaint.setTextAlign(Paint.Align.LEFT);
        subTextPaint.setTextSize(cardH * 0.12f);
        subTextPaint.setColor(subFg);
        c.drawText(theme.subtitle, cardRect.left + cardW * 0.09f, cardRect.top + cardH * 0.47f, subTextPaint);

        // EMV chip (bottom-left of card)
        float chipW = cardW * 0.16f;
        float chipH = cardH * 0.22f;
        chipRect.set(
                cardRect.left + cardW * 0.09f,
                cardRect.bottom - cardH * 0.34f,
                cardRect.left + cardW * 0.09f + chipW,
                cardRect.bottom - cardH * 0.34f + chipH);
        chipPaint.setColor(theme.darkText ? 0xFFD9DDE3 : 0xFFE8C55A);
        c.drawRoundRect(chipRect, chipH * 0.18f, chipH * 0.18f, chipPaint);
        chipLinePaint.setColor(theme.darkText ? 0xAA4A515C : 0xAA6B5416);
        chipLinePaint.setStrokeWidth(size * 0.004f);
        c.drawLine(chipRect.left, chipRect.centerY(), chipRect.right, chipRect.centerY(), chipLinePaint);
        c.drawLine(chipRect.centerX(), chipRect.top, chipRect.centerX(), chipRect.bottom, chipLinePaint);

        // Animated contactless NFC waves (top-right of card)
        float waveCx = cardRect.right - cardW * 0.17f;
        float waveCy = cardRect.top + cardH * 0.33f;
        wavePaint.setStrokeWidth(size * 0.009f);
        for (int i = 0; i < 3; i++) {
            float r = cardH * (0.09f + i * 0.075f);
            float waveAlpha = 0.35f + 0.65f * (float) Math.max(0.0, Math.sin((pulsePhase * Math.PI * 2.0) - i * 0.8));
            wavePaint.setColor(Color.argb((int) (waveAlpha * 255), waveRgb, waveRgb, waveRgb));
            waveRect.set(waveCx - r, waveCy - r, waveCx + r, waveCy + r);
            c.drawArc(waveRect, -45f, 90f, false, wavePaint);
        }

        // "МИР" mark (bottom-right of card)
        textPaint.setTextAlign(Paint.Align.RIGHT);
        textPaint.setTextSize(cardH * 0.18f);
        textPaint.setColor(mirFg);
        c.drawText("МИР", cardRect.right - cardW * 0.08f, cardRect.bottom - cardH * 0.13f, textPaint);

        // 5. Bottom controls: [Settings]   [Timer]   [Open Mir Pay]
        float bottomY = cy + size * 0.305f;
        float btnR = size * 0.082f;
        float btnOffsetX = size * 0.215f;

        // Settings button (left)
        settingsRect.set(cx - btnOffsetX - btnR, bottomY - btnR, cx - btnOffsetX + btnR, bottomY + btnR);
        c.drawCircle(settingsRect.centerX(), settingsRect.centerY(), btnR, btnPaint);
        btnStrokePaint.setStrokeWidth(size * 0.005f);
        c.drawCircle(settingsRect.centerX(), settingsRect.centerY(), btnR, btnStrokePaint);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(size * 0.068f);
        textPaint.setColor(0xDDFFFFFF);
        Paint.FontMetrics bfm = textPaint.getFontMetrics();
        c.drawText("\u2699", settingsRect.centerX(), settingsRect.centerY() - (bfm.ascent + bfm.descent) * 0.5f, textPaint);

        // Open Mir Pay button (right)
        openMirRect.set(cx + btnOffsetX - btnR, bottomY - btnR, cx + btnOffsetX + btnR, bottomY + btnR);
        c.drawCircle(openMirRect.centerX(), openMirRect.centerY(), btnR, btnPaint);
        c.drawCircle(openMirRect.centerX(), openMirRect.centerY(), btnR, btnStrokePaint);
        textPaint.setTextSize(size * 0.044f);
        textPaint.setColor(theme.accentColor);
        Paint.FontMetrics mfm = textPaint.getFontMetrics();
        c.drawText("MIR", openMirRect.centerX(), openMirRect.centerY() - (mfm.ascent + mfm.descent) * 0.5f, textPaint);

        // Countdown timer text (center)
        textPaint.setTextSize(size * 0.085f);
        textPaint.setColor((secondsLeft <= 10) ? 0xFFFF5252 : Color.WHITE);
        Paint.FontMetrics tfm = textPaint.getFontMetrics();
        c.drawText(secondsLeft + "с", cx, bottomY - (tfm.ascent + tfm.descent) * 0.5f, textPaint);

        // Hint under timer (always tappable so users don't fight OS bottom-edge notification shade)
        subTextPaint.setTextAlign(Paint.Align.CENTER);
        subTextPaint.setTextSize(size * 0.032f);
        subTextPaint.setColor(0xCC2EE58C);
        if (loyaltyCardCount > 0) {
            c.drawText("\u25B2 карты (" + loyaltyCardCount + ")", cx, cy + size * 0.408f, subTextPaint);
        } else {
            c.drawText("\u25B2 карты (+)", cx, cy + size * 0.408f, subTextPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (listener == null) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            float x = event.getX();
            float y = event.getY();
            float dx = x - downX;
            float dy = y - downY;
            float size = Math.min(getWidth(), getHeight());
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            if (dx > size * 0.24f && Math.abs(dy) < size * 0.20f) {
                listener.onSwipeClose();
                return true;
            }
            if (dy < -size * 0.18f && Math.abs(dx) < size * 0.24f) {
                listener.onSwipeUpLoyalty();
                return true;
            }
            if (dx * dx + dy * dy > 36f * 36f) {
                return true;
            }
            // Check explicit control buttons FIRST so loyalty hint never hijacks Settings / MIR taps
            if (hitWithPadding(settingsRect, x, y, 16f)) {
                listener.onSettingsTap();
                return true;
            }
            if (hitWithPadding(openMirRect, x, y, 16f)) {
                listener.onOpenMirPayTap();
                return true;
            }
            if (hitWithPadding(statusRect, x, y, 16f)) {
                listener.onStatusTap();
                return true;
            }
            if (hitWithPadding(cardRect, x, y, 10f)) {
                listener.onCardTap();
                return true;
            }
            if (y > cy + size * 0.365f && Math.abs(x - cx) < size * 0.22f) {
                listener.onSwipeUpLoyalty();
                return true;
            }
        }
        return true;
    }

    private static boolean hitWithPadding(RectF rect, float x, float y, float pad) {
        return x >= rect.left - pad && x <= rect.right + pad && y >= rect.top - pad && y <= rect.bottom + pad;
    }
}
