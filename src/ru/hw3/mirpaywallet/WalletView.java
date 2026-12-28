package ru.hw3.mirpaywallet;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;

import java.util.Collections;
import java.util.List;

/**
 * Concept D ("Wallet Fan"):
 * - Zero per-frame heap/Skia shader allocations in onDraw() (60fps battery-friendly)
 * - Pure AMOLED black top header with pulsing NFC waves + status + timer
 * - 1-2 top loyalty cards peeking directly behind the bank card (1 tap -> instant barcode,
 *   scrollable via fan swipe or watch rotary crown)
 * - Graceful fallback to spacious bottom-stack layout when 0 loyalty cards exist
 * - Bottom-bleed main bank card clipped cleanly inside the outer countdown ring
 * - Compact frosted floating dock: [⚙] [Карты] [MIR]
 */
public final class WalletView extends View {
    public interface Listener {
        void onCardTap();
        void onStatusTap();
        void onSettingsTap();
        void onOpenMirPayTap();
        void onSwipeClose();
        void onSwipeUpLoyalty();
        void onLoyaltyCardTap(LoyaltyStore.Card card);
        void onFanScrolled();
    }

    private Listener listener;
    private float downX = 0f;
    private float downY = 0f;
    private boolean shadersDirty = true;
    private int lastW = 0;
    private int lastH = 0;
    private int lastFanCount = -1;
    private int lastFanOffset = -1;

    private Prefs.CardTheme theme = Prefs.THEMES[0];
    private MirPayHelper.Status status = MirPayHelper.Status.READY;
    private boolean dpiModified = false;

    private float progress = 1f;
    private int secondsLeft = 45;
    private int cachedSec = -1;
    private String cachedTimerStr = "45с";
    private String cachedReadySub = "NFC готов · 45с";
    private float pulsePhase = 0f;
    private float introProgress = 1f;
    private int fanOffset = 0;
    private float rotaryAccum = 0f;
    private List<LoyaltyStore.Card> loyaltyCards = Collections.emptyList();

    // Cached shaders & strings (rebuilt only on resize / theme / card list / fan step)
    private Shader peekShader0;
    private Shader peekShader1;
    private Shader shadowShader;
    private float cachedShadowH = 1f;
    private CharSequence cachedPeekLabel0 = "";
    private CharSequence cachedPeekLabel1 = "";
    private String cachedPeekCounter0 = null;
    private String cachedSubLine = "Бесконтактная · МИР";
    private String cachedCardsLabel = "+ Карты";
    private float cachedDockGap = 10f;
    private float fanZoneTopY = 0f;

    private final Paint.FontMetrics fm = new Paint.FontMetrics();
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardSheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint peekPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint peekBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint ellipPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dockPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dockStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path circleClip = new Path();
    private final RectF arcRect = new RectF();
    private final RectF statusRect = new RectF();
    private final RectF cardRect = new RectF();
    private final RectF peekRect0 = new RectF();
    private final RectF peekRect1 = new RectF();
    private final RectF badgeRect = new RectF();
    private final RectF settingsRect = new RectF();
    private final RectF cardsBtnRect = new RectF();
    private final RectF openMirRect = new RectF();
    private final RectF waveRect = new RectF();
    private final RectF tmpRect = new RectF();

    public WalletView(Context context) {
        super(context);
        setFocusable(true);
        setFocusableInTouchMode(true);

        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setColor(0xFF151920);

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);

        cardBorderPaint.setStyle(Paint.Style.STROKE);

        peekBorderPaint.setStyle(Paint.Style.STROKE);
        peekBorderPaint.setColor(0x30FFFFFF);

        wavePaint.setStyle(Paint.Style.STROKE);
        wavePaint.setStrokeCap(Paint.Cap.ROUND);

        textPaint.setColor(Color.WHITE);
        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));

        subTextPaint.setColor(0xCCFFFFFF);
        subTextPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));

        ellipPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));

        dockPaint.setStyle(Paint.Style.FILL);
        dockPaint.setColor(0xD40C1017);

        dockStrokePaint.setStyle(Paint.Style.STROKE);
        dockStrokePaint.setColor(0x2EFFFFFF);

        badgePaint.setStyle(Paint.Style.FILL);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setTheme(Prefs.CardTheme theme) {
        this.theme = theme;
        this.cachedSubLine = theme.subtitle + " · МИР";
        this.shadersDirty = true;
        invalidate();
    }

    public void setStatus(MirPayHelper.Status status, boolean dpiModified) {
        this.status = status;
        this.dpiModified = dpiModified;
        invalidate();
    }

    public void setTimerState(float progress, int secondsLeft) {
        this.progress = Math.max(0f, Math.min(1f, progress));
        this.secondsLeft = Math.max(0, secondsLeft);
        if (this.secondsLeft != cachedSec) {
            cachedSec = this.secondsLeft;
            cachedTimerStr = cachedSec + "с";
            cachedReadySub = "NFC готов · " + cachedTimerStr;
        }
        invalidate();
    }

    public void setPulsePhase(float phase) {
        this.pulsePhase = phase;
        invalidate();
    }

    public void setIntroProgress(float p) {
        this.introProgress = Math.max(0f, Math.min(1f, p));
        invalidate();
    }

    public void setLoyaltyCards(List<LoyaltyStore.Card> cards) {
        List<LoyaltyStore.Card> next = (cards != null) ? cards : Collections.emptyList();
        boolean sameOrder = sameCardIds(this.loyaltyCards, next);
        this.loyaltyCards = next;
        if (!sameOrder || fanOffset >= next.size()) {
            this.fanOffset = 0;
        }
        this.rotaryAccum = 0f;
        this.cachedCardsLabel = next.isEmpty() ? "+ Карты"
                : (next.size() > 2 ? ("Карты · " + next.size()) : "Карты");
        this.shadersDirty = true;
        invalidate();
    }

    private static boolean sameCardIds(List<LoyaltyStore.Card> a, List<LoyaltyStore.Card> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            LoyaltyStore.Card ca = a.get(i);
            LoyaltyStore.Card cb = b.get(i);
            if (!ca.id.equals(cb.id) || !ca.name.equals(cb.name) || ca.bgColor != cb.bgColor) {
                return false;
            }
        }
        return true;
    }

    private void stepFan(int delta) {
        int n = loyaltyCards.size();
        if (n < 2 || delta == 0) return;
        fanOffset = ((fanOffset + delta) % n + n) % n;
        shadersDirty = true;
        invalidate();
        if (listener != null) {
            listener.onFanScrolled();
        }
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_SCROLL && loyaltyCards.size() >= 2) {
            float vScroll = event.getAxisValue(MotionEvent.AXIS_SCROLL);
            if (vScroll == 0f) {
                vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
            }
            if (vScroll != 0f) {
                rotaryAccum += vScroll;
                if (Math.abs(rotaryAccum) >= 0.55f) {
                    int step = rotaryAccum > 0f ? -1 : 1;
                    rotaryAccum = 0f;
                    stepFan(step);
                }
                return true;
            }
        }
        return super.onGenericMotionEvent(event);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        shadersDirty = true;
    }

    private void ensureShaders(int w, int h, float size, float cx, float cy, float cardTop, int fanCount) {
        if (!shadersDirty && w == lastW && h == lastH && fanCount == lastFanCount && fanOffset == lastFanOffset) {
            return;
        }
        lastW = w;
        lastH = h;
        lastFanCount = fanCount;
        lastFanOffset = fanOffset;
        shadersDirty = false;

        float ringStroke = size * 0.022f;
        float ringPad = ringStroke * 1.15f;
        circleClip.reset();
        circleClip.addCircle(cx, cy, size * 0.5f - ringPad - ringStroke * 0.9f, Path.Direction.CW);

        float cardLeft = cx - size * 0.48f;
        float cardRight = cx + size * 0.48f;
        float cardBottom = cy + size * 0.50f;
        if (theme.colorMid != 0) {
            cardPaint.setShader(new LinearGradient(
                    cardLeft, cardTop, cardRight, cardBottom,
                    new int[]{theme.colorStart, theme.colorMid, theme.colorEnd},
                    new float[]{0f, 0.50f, 1f},
                    Shader.TileMode.CLAMP));
        } else {
            cardPaint.setShader(new LinearGradient(
                    cardLeft, cardTop, cardRight, cardBottom,
                    theme.colorStart, theme.colorEnd, Shader.TileMode.CLAMP));
        }
        cardSheenPaint.setShader(new RadialGradient(
                cx + size * 0.24f, cardTop + size * 0.08f, size * 0.52f,
                theme.sheenColor, Color.TRANSPARENT, Shader.TileMode.CLAMP));

        cachedShadowH = size * 0.042f;
        shadowShader = new LinearGradient(
                0f, 0f, 0f, cachedShadowH * 1.25f,
                Color.TRANSPARENT, 0x99000000, Shader.TileMode.CLAMP);
        shadowPaint.setShader(shadowShader);

        peekShader0 = null;
        peekShader1 = null;
        cachedPeekLabel0 = "";
        cachedPeekLabel1 = "";
        cachedPeekCounter0 = null;

        int total = loyaltyCards.size();
        float padH = size * 0.055f;
        if (fanCount >= 1 && total >= 1) {
            LoyaltyStore.Card c0 = loyaltyCards.get(fanOffset % total);
            float p0W = size * 0.78f;
            peekShader0 = new LinearGradient(0f, 0f, p0W, size * 0.14f,
                    c0.bgColor, darken(c0.bgColor, 0.86f), Shader.TileMode.CLAMP);
            float rightExtra;
            if (total > 2) {
                cachedPeekCounter0 = ((fanOffset % total) + 1) + "/" + total + " \u203A";
                subTextPaint.setTextSize(size * 0.032f);
                rightExtra = subTextPaint.measureText(cachedPeekCounter0) + size * 0.025f;
            } else {
                rightExtra = size * 0.045f;
            }
            ellipPaint.setTextSize(size * 0.047f);
            float maxW0 = Math.max(20f, p0W - padH * 2f - rightExtra);
            cachedPeekLabel0 = TextUtils.ellipsize(c0.name, ellipPaint, maxW0, TextUtils.TruncateAt.END);
        }
        if (fanCount >= 2 && total >= 2) {
            LoyaltyStore.Card c1 = loyaltyCards.get((fanOffset + 1) % total);
            float p1W = size * 0.66f;
            peekShader1 = new LinearGradient(0f, 0f, p1W, size * 0.14f,
                    darken(c1.bgColor, 0.90f), darken(c1.bgColor, 0.72f), Shader.TileMode.CLAMP);
            ellipPaint.setTextSize(size * 0.042f);
            float maxW1 = Math.max(20f, p1W - padH * 2f - size * 0.045f);
            cachedPeekLabel1 = TextUtils.ellipsize(c1.name, ellipPaint, maxW1, TextUtils.TruncateAt.END);
        }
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
        float topY = cy - size * 0.5f;

        int fanCount = Math.min(2, loyaltyCards.size());
        float cardTopBase = (fanCount == 0) ? (topY + size * 0.485f) : (topY + size * 0.455f);
        float slideY = (1f - introProgress) * (size * 0.075f);
        float cardTop = cardTopBase + slideY;

        ensureShaders(w, h, size, cx, cy, cardTopBase, fanCount);

        // 1. Pure AMOLED black background
        c.drawColor(Color.BLACK);

        // 2. Top status header
        String statusText;
        int statusAccent;
        int warnPillBg = 0;
        if (dpiModified) {
            statusText = "ВЕРНУТЬ DPI";
            statusAccent = 0xFFFFB020;
            warnPillBg = 0xFF3A280A;
        } else {
            switch (status) {
                case READY:
                    statusText = "NFC ГОТОВ";
                    statusAccent = 0xFF2EE58C;
                    break;
                case NOT_DEFAULT_PAYMENT:
                    statusText = "ВЫБРАТЬ MIR PAY";
                    statusAccent = 0xFFFFB020;
                    warnPillBg = 0xFF3A280A;
                    break;
                case NFC_DISABLED:
                    statusText = "ВКЛЮЧИТЬ NFC";
                    statusAccent = 0xFFFF5252;
                    warnPillBg = 0xFF3B1212;
                    break;
                case NOT_INSTALLED:
                    statusText = "НЕТ MIR PAY";
                    statusAccent = 0xFFFF5252;
                    warnPillBg = 0xFF3B1212;
                    break;
                default:
                    statusText = "НЕТ NFC";
                    statusAccent = 0xFFFF7043;
                    warnPillBg = 0xFF2C1E1E;
                    break;
            }
        }

        if (fanCount == 0 && warnPillBg == 0) {
            // Spacious Concept A header when no loyalty cards yet
            float waveCx = cx - size * 0.015f;
            float waveCy = topY + size * 0.145f;
            drawNfcWaves(c, waveCx, waveCy, size, 0xFF2EE58C);

            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setColor(0xFFF3F6FA);
            textPaint.setTextSize(size * 0.062f);
            c.drawText("Поднесите часы", cx, topY + size * 0.275f, textPaint);
            c.drawText("к терминалу", cx, topY + size * 0.345f, textPaint);

            subTextPaint.setTextAlign(Paint.Align.CENTER);
            subTextPaint.setTextSize(size * 0.042f);
            subTextPaint.setColor((secondsLeft <= 10) ? 0xFFFF5252 : 0x99FFFFFF);
            c.drawText(cachedReadySub, cx, topY + size * 0.415f, subTextPaint);
            statusRect.set(cx - size * 0.32f, topY + size * 0.08f, cx + size * 0.32f, topY + size * 0.43f);
        } else {
            // Compact header clamped cleanly inside circular bezel chord
            float headerY = (fanCount == 0) ? (topY + size * 0.255f) : (topY + size * 0.135f);
            boolean showTimer = (warnPillBg == 0);
            float stSize = size * (warnPillBg != 0 ? 0.041f : 0.045f);
            textPaint.setTextSize(stSize);
            textPaint.setTextAlign(Paint.Align.LEFT);
            float stW = textPaint.measureText(statusText);
            float tmW = 0f;
            if (showTimer) {
                subTextPaint.setTextSize(size * 0.041f);
                subTextPaint.setTextAlign(Paint.Align.LEFT);
                tmW = subTextPaint.measureText(cachedTimerStr);
            }
            float iconW = size * 0.056f;
            float gap = size * 0.020f;
            float totalW = iconW + gap + stW + (showTimer ? (gap * 1.1f + tmW) : 0f);
            float maxHeaderW = size * (warnPillBg != 0 ? (fanCount == 0 ? 0.56f : 0.44f) : 0.52f);
            if (totalW > maxHeaderW && stW > 0) {
                float avail = maxHeaderW - iconW - gap - (showTimer ? (gap * 1.1f + tmW) : 0f);
                if (avail > size * 0.10f) {
                    stSize *= avail / stW;
                    textPaint.setTextSize(stSize);
                    stW = textPaint.measureText(statusText);
                    totalW = iconW + gap + stW + (showTimer ? (gap * 1.1f + tmW) : 0f);
                }
            }
            float startX = cx - totalW * 0.5f;
            if (warnPillBg != 0) {
                float ph = size * 0.076f;
                float px = size * 0.024f;
                statusRect.set(startX - px, headerY - ph * 0.5f,
                        startX + totalW + px, headerY + ph * 0.5f);
                pillPaint.setColor(warnPillBg);
                c.drawRoundRect(statusRect, ph * 0.5f, ph * 0.5f, pillPaint);
            } else {
                statusRect.set(cx - size * 0.30f, topY + size * 0.06f, cx + size * 0.30f, topY + size * 0.205f);
            }

            drawNfcWaves(c, startX + iconW * 0.20f, headerY, size * 0.78f, statusAccent);

            textPaint.getFontMetrics(fm);
            float baseY = headerY - (fm.ascent + fm.descent) * 0.5f;
            textPaint.setColor(warnPillBg != 0 ? statusAccent : 0xFFF0F5FA);
            c.drawText(statusText, startX + iconW + gap, baseY, textPaint);

            if (showTimer) {
                subTextPaint.getFontMetrics(fm);
                float sBaseY = headerY - (fm.ascent + fm.descent) * 0.5f;
                subTextPaint.setColor((secondsLeft <= 10) ? 0xFFFF5252 : 0x80FFFFFF);
                c.drawText(cachedTimerStr, startX + iconW + gap + stW + gap * 1.1f, sBaseY, subTextPaint);
            } else if (fanCount == 0) {
                subTextPaint.setTextAlign(Paint.Align.CENTER);
                subTextPaint.setTextSize(size * 0.040f);
                subTextPaint.setColor((secondsLeft <= 10) ? 0xFFFF5252 : 0x80FFFFFF);
                c.drawText(cachedTimerStr, cx, headerY + size * 0.115f, subTextPaint);
            }
        }

        // 3. Clipped Card Stack (peeking loyalty cards + bottom-bleed main bank card)
        peekRect0.setEmpty();
        peekRect1.setEmpty();
        fanZoneTopY = cardTop;
        c.save();
        c.clipPath(circleClip);

        int totalLoyalty = loyaltyCards.size();
        if (fanCount >= 2 && totalLoyalty >= 2) {
            float p1Top = topY + size * 0.222f + slideY * 0.45f;
            float p1W = size * 0.66f;
            float p1H = size * 0.19f;
            peekRect1.set(cx - p1W * 0.5f, p1Top, cx + p1W * 0.5f, p1Top + p1H);
            fanZoneTopY = p1Top;
            int idx1 = (fanOffset + 1) % totalLoyalty;
            drawPeekCard(c, loyaltyCards.get(idx1), peekRect1, peekShader1, cachedPeekLabel1,
                    size * 0.068f, size, false, null);
        }
        if (fanCount >= 1 && totalLoyalty >= 1) {
            float p0Top = (fanCount >= 2 ? topY + size * 0.332f : topY + size * 0.315f) + slideY * 0.72f;
            float p0W = size * 0.78f;
            float p0H = size * 0.20f;
            peekRect0.set(cx - p0W * 0.5f, p0Top, cx + p0W * 0.5f, p0Top + p0H);
            if (fanCount == 1) fanZoneTopY = p0Top;
            drawTopShadow(c, peekRect0);
            int idx0 = fanOffset % totalLoyalty;
            drawPeekCard(c, loyaltyCards.get(idx0), peekRect0, peekShader0, cachedPeekLabel0,
                    size * 0.078f, size, true, cachedPeekCounter0);
        }

        // Main bottom-bleed bank card
        float cardLeft = cx - size * 0.48f;
        float cardRight = cx + size * 0.48f;
        float cardBottom = cy + size * 0.52f;
        cardRect.set(cardLeft, cardTop, cardRight, cardBottom);
        float cardCorner = size * 0.115f;

        if (fanCount >= 1) {
            drawTopShadow(c, cardRect);
        }

        c.save();
        c.translate(0f, slideY);
        tmpRect.set(cardLeft, cardTopBase, cardRight, cardBottom);
        c.drawRoundRect(tmpRect, cardCorner, cardCorner, cardPaint);
        c.drawRoundRect(tmpRect, cardCorner, cardCorner, cardSheenPaint);
        cardBorderPaint.setStrokeWidth(size * 0.005f);
        cardBorderPaint.setColor(theme.darkText ? 0x22000000 : 0x38FFFFFF);
        c.drawRoundRect(tmpRect, cardCorner, cardCorner, cardBorderPaint);
        c.restore();

        // Main card interior content
        int mainFg = theme.darkText ? 0xFF141518 : Color.WHITE;
        int subFg = theme.darkText ? 0xB8141518 : 0xCCFFFFFF;
        float padX = size * 0.115f;
        float contentTop = cardTop + size * 0.055f;

        // Right rounded-square bank emblem badge
        float badgeSize = size * 0.155f;
        float badgeR = badgeSize * 0.30f;
        badgeRect.set(cx + size * 0.46f - padX - badgeSize, contentTop + size * 0.006f,
                cx + size * 0.46f - padX, contentTop + size * 0.006f + badgeSize);
        badgePaint.setColor(theme.badgeBg);
        c.drawRoundRect(badgeRect, badgeR, badgeR, badgePaint);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(badgeSize * 0.56f);
        textPaint.setColor(theme.badgeFg);
        textPaint.getFontMetrics(fm);
        c.drawText(theme.badge, badgeRect.centerX(),
                badgeRect.centerY() - (fm.ascent + fm.descent) * 0.5f, textPaint);

        // Left bank title + subtitle
        float textLeft = cx - size * 0.46f + padX;
        float maxTextW = (badgeRect.left - textLeft) - size * 0.03f;

        float titleSize = size * 0.082f;
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(titleSize);
        float tw = textPaint.measureText(theme.title);
        if (tw > maxTextW && tw > 0) {
            titleSize *= maxTextW / tw;
            textPaint.setTextSize(titleSize);
        }
        textPaint.setColor(mainFg);
        textPaint.getFontMetrics(fm);
        float titleBaseY = contentTop - fm.ascent;
        c.drawText(theme.title, textLeft, titleBaseY, textPaint);

        float subSize = size * 0.043f;
        subTextPaint.setTextAlign(Paint.Align.LEFT);
        subTextPaint.setTextSize(subSize);
        float sw = subTextPaint.measureText(cachedSubLine);
        if (sw > maxTextW && sw > 0) {
            subSize *= maxTextW / sw;
            subTextPaint.setTextSize(subSize);
        }
        subTextPaint.setColor(subFg);
        c.drawText(cachedSubLine, textLeft, titleBaseY + size * 0.056f, subTextPaint);

        // Restrict tap hitboxes of peeking cards to their visible strip above the next card
        if (fanCount >= 2) {
            peekRect1.bottom = peekRect0.top;
        }
        if (fanCount >= 1) {
            peekRect0.bottom = cardRect.top;
        }

        // 4. Bottom Floating Frosted Dock: [⚙]  [Карты]  [MIR]
        float dockY = topY + size * 0.792f;
        float dockH = size * 0.104f;
        float sideW = size * 0.154f;
        float midW = size * 0.262f;
        float dockGap = size * 0.022f;
        cachedDockGap = dockGap;
        float totalDockW = sideW + dockGap + midW + dockGap + sideW;
        float dockLeft = cx - totalDockW * 0.5f;

        settingsRect.set(dockLeft, dockY - dockH * 0.5f, dockLeft + sideW, dockY + dockH * 0.5f);
        cardsBtnRect.set(settingsRect.right + dockGap, dockY - dockH * 0.5f,
                settingsRect.right + dockGap + midW, dockY + dockH * 0.5f);
        openMirRect.set(cardsBtnRect.right + dockGap, dockY - dockH * 0.5f,
                cardsBtnRect.right + dockGap + sideW, dockY + dockH * 0.5f);

        dockStrokePaint.setStrokeWidth(size * 0.0045f);

        // Settings pill
        c.drawRoundRect(settingsRect, dockH * 0.5f, dockH * 0.5f, dockPaint);
        c.drawRoundRect(settingsRect, dockH * 0.5f, dockH * 0.5f, dockStrokePaint);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(size * 0.058f);
        textPaint.setColor(0xEEFFFFFF);
        textPaint.getFontMetrics(fm);
        c.drawText("\u2699", settingsRect.centerX(),
                settingsRect.centerY() - (fm.ascent + fm.descent) * 0.5f, textPaint);

        // Center Cards pill
        c.drawRoundRect(cardsBtnRect, dockH * 0.5f, dockH * 0.5f, dockPaint);
        c.drawRoundRect(cardsBtnRect, dockH * 0.5f, dockH * 0.5f, dockStrokePaint);
        float cLblSize = size * 0.040f;
        textPaint.setTextSize(cLblSize);
        float cLblW = textPaint.measureText(cachedCardsLabel);
        if (cLblW > midW - size * 0.04f && cLblW > 0) {
            textPaint.setTextSize(cLblSize * ((midW - size * 0.04f) / cLblW));
        }
        textPaint.setColor(loyaltyCards.isEmpty() ? 0xFF2EE58C : Color.WHITE);
        textPaint.getFontMetrics(fm);
        c.drawText(cachedCardsLabel, cardsBtnRect.centerX(),
                cardsBtnRect.centerY() - (fm.ascent + fm.descent) * 0.5f, textPaint);

        // MIR pill
        c.drawRoundRect(openMirRect, dockH * 0.5f, dockH * 0.5f, dockPaint);
        c.drawRoundRect(openMirRect, dockH * 0.5f, dockH * 0.5f, dockStrokePaint);
        textPaint.setTextSize(size * 0.041f);
        textPaint.setColor(theme.accentColor);
        textPaint.getFontMetrics(fm);
        c.drawText("MIR", openMirRect.centerX(),
                openMirRect.centerY() - (fm.ascent + fm.descent) * 0.5f, textPaint);

        c.restore(); // end circular clip

        // 5. Outer circular countdown ring along bezel
        float ringStroke = size * 0.022f;
        float ringPad = ringStroke * 1.15f;
        arcRect.set(cx - size * 0.5f + ringPad, cy - size * 0.5f + ringPad,
                cx + size * 0.5f - ringPad, cy + size * 0.5f - ringPad);
        trackPaint.setStrokeWidth(ringStroke);
        c.drawArc(arcRect, 0f, 360f, false, trackPaint);

        arcPaint.setStrokeWidth(ringStroke);
        int ringColor = (secondsLeft <= 10) ? 0xFFFF5252 : theme.accentColor;
        arcPaint.setColor(ringColor);
        c.drawArc(arcRect, -90f, 360f * progress, false, arcPaint);
    }

    private void drawNfcWaves(Canvas c, float cx, float cy, float size, int baseColor) {
        int rCol = Color.red(baseColor);
        int gCol = Color.green(baseColor);
        int bCol = Color.blue(baseColor);
        wavePaint.setStrokeWidth(size * 0.0085f);
        for (int i = 0; i < 3; i++) {
            float r = size * (0.015f + i * 0.0155f);
            float alpha = 0.35f + 0.65f * (float) Math.max(0.0, Math.sin((pulsePhase * Math.PI * 2.0) - i * 0.85));
            wavePaint.setColor(Color.argb((int) (alpha * 255), rCol, gCol, bCol));
            waveRect.set(cx - r, cy - r, cx + r, cy + r);
            c.drawArc(waveRect, -45f, 90f, false, wavePaint);
        }
    }

    private void drawPeekCard(Canvas c, LoyaltyStore.Card card, RectF rect, Shader shader,
                              CharSequence label, float corner, float size,
                              boolean front, String counterText) {
        c.save();
        c.translate(rect.left, rect.top);
        tmpRect.set(0f, 0f, rect.width(), rect.height());
        peekPaint.setShader(shader);
        c.drawRoundRect(tmpRect, corner, corner, peekPaint);
        c.restore();

        peekBorderPaint.setStrokeWidth(size * 0.004f);
        peekBorderPaint.setColor(card.darkText ? 0x26000000 : 0x36FFFFFF);
        c.drawRoundRect(rect, corner, corner, peekBorderPaint);

        int fg = card.darkText ? 0xFF141518 : Color.WHITE;
        float padH = size * 0.055f;
        ellipPaint.setTextSize(size * (front ? 0.047f : 0.042f));
        ellipPaint.setColor(fg);
        ellipPaint.getFontMetrics(fm);
        float stripH = size * 0.105f;
        float textY = rect.top + stripH * 0.52f - (fm.ascent + fm.descent) * 0.5f;
        c.drawText(label, 0, label.length(), rect.left + padH, textY, ellipPaint);

        if (counterText != null) {
            subTextPaint.setTextAlign(Paint.Align.RIGHT);
            subTextPaint.setTextSize(size * 0.032f);
            subTextPaint.setColor((fg & 0x00FFFFFF) | 0x99000000);
            subTextPaint.getFontMetrics(fm);
            float cyTxt = rect.top + stripH * 0.52f - (fm.ascent + fm.descent) * 0.5f;
            c.drawText(counterText, rect.right - padH * 0.85f, cyTxt, subTextPaint);
        } else {
            ellipPaint.setColor((fg & 0x00FFFFFF) | 0x99000000);
            ellipPaint.setTextAlign(Paint.Align.RIGHT);
            c.drawText("\u203A", rect.right - padH * 0.9f, textY, ellipPaint);
            ellipPaint.setTextAlign(Paint.Align.LEFT);
        }
    }

    private void drawTopShadow(Canvas c, RectF card) {
        c.save();
        c.translate(0f, card.top - cachedShadowH);
        c.drawRect(card.left - 8f, 0f, card.right + 8f, cachedShadowH * 1.25f, shadowPaint);
        c.restore();
    }

    private static int darken(int color, float factor) {
        int r = Math.min(255, Math.max(0, (int) (Color.red(color) * factor)));
        int g = Math.min(255, Math.max(0, (int) (Color.green(color) * factor)));
        int b = Math.min(255, Math.max(0, (int) (Color.blue(color) * factor)));
        return Color.rgb(r, g, b);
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

            if (dx > size * 0.24f && Math.abs(dy) < size * 0.20f) {
                listener.onSwipeClose();
                return true;
            }
            // Vertical swipe strictly inside the loyalty fan scrolls peeking cards
            if (loyaltyCards.size() >= 2 && downY >= fanZoneTopY - size * 0.025f && downY < cardRect.top
                    && Math.abs(dy) > size * 0.085f && Math.abs(dx) < size * 0.24f) {
                stepFan(dy > 0f ? 1 : -1);
                return true;
            }
            // Swipe up from main bank card opens full loyalty cards list
            if (dy < -size * 0.16f && Math.abs(dx) < size * 0.24f) {
                listener.onSwipeUpLoyalty();
                return true;
            }
            float tapSlop = size * 0.075f;
            if (dx * dx + dy * dy > tapSlop * tapSlop) {
                return true;
            }

            // 1. Explicit bottom dock buttons first (non-overlapping padX, generous padY)
            float dockPadX = cachedDockGap * 0.45f;
            float dockPadY = size * 0.032f;
            if (hitXY(settingsRect, x, y, dockPadX, dockPadY)) {
                listener.onSettingsTap();
                return true;
            }
            if (hitXY(cardsBtnRect, x, y, dockPadX, dockPadY)) {
                listener.onSwipeUpLoyalty();
                return true;
            }
            if (hitXY(openMirRect, x, y, dockPadX, dockPadY)) {
                listener.onOpenMirPayTap();
                return true;
            }

            // 2. Peeking loyalty card tabs (1-tap direct barcode!)
            int n = loyaltyCards.size();
            float peekPad = size * 0.012f;
            if (n >= 1 && !peekRect0.isEmpty() && hitXY(peekRect0, x, y, peekPad, peekPad)) {
                listener.onLoyaltyCardTap(loyaltyCards.get(fanOffset % n));
                return true;
            }
            if (n >= 2 && !peekRect1.isEmpty() && hitXY(peekRect1, x, y, peekPad, peekPad)) {
                listener.onLoyaltyCardTap(loyaltyCards.get((fanOffset + 1) % n));
                return true;
            }

            // 3. Top status area
            if (hitXY(statusRect, x, y, size * 0.025f, size * 0.025f)) {
                listener.onStatusTap();
                return true;
            }

            // 4. Main bank card -> refresh countdown timer
            if (hitXY(cardRect, x, y, size * 0.015f, size * 0.015f)) {
                listener.onCardTap();
                return true;
            }
        }
        return true;
    }

    private static boolean hitXY(RectF rect, float x, float y, float padX, float padY) {
        return x >= rect.left - padX && x <= rect.right + padX
                && y >= rect.top - padY && y <= rect.bottom + padY;
    }
}
