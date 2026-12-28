package ru.hw3.mirpaywallet;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * Watch UI for offline loyalty & discount cards:
 * 1) Mode LIST: colorful large store tiles on pure AMOLED black + "+ Добавить по QR"
 * 2) Mode CODE: full-screen high-contrast white barcode/QR at 100% brightness (tap -> instant return to NFC pay)
 * 3) Mode QR_SYNC: temporary Wi-Fi web server QR code for adding/editing cards from iPhone or Android browser
 */
public final class LoyaltyCardsActivity extends Activity {
    public static final String EXTRA_CARD_ID = "open_card_id";
    private static final int MODE_LIST = 0;
    private static final int MODE_CODE = 1;
    private static final int MODE_QR_SYNC = 2;

    private LoyaltyStore store;
    private LoyaltyWebServer webServer;
    private Prefs prefs;
    private final Handler main = new Handler(Looper.getMainLooper());

    private int mode = MODE_LIST;
    private boolean directCodeMode = false;
    private boolean sortMode = false;
    private FrameLayout container;
    private ScrollView listScroll;
    private TextView syncCountView;
    private Bitmap activeBitmap;
    private float downX, downY;
    private float swipeStartX, swipeStartY;
    private boolean swipeTracking = false;
    private final Runnable bgStopTask = () -> {
        if (mode == MODE_QR_SYNC) {
            stopWebServer();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new LoyaltyStore(this);
        prefs = new Prefs(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        container = new FrameLayout(this);
        container.setBackgroundColor(Color.BLACK);
        setContentView(container);

        String openId = getIntent() != null ? getIntent().getStringExtra(EXTRA_CARD_ID) : null;
        if (openId != null && !openId.isEmpty()) {
            for (LoyaltyStore.Card c : store.list()) {
                if (openId.equals(c.id)) {
                    directCodeMode = true;
                    showCardCodeScreen(c);
                    return;
                }
            }
        }
        showListScreen();
    }

    @Override
    protected void onStart() {
        super.onStart();
        main.removeCallbacks(bgStopTask);
        if (mode == MODE_QR_SYNC && (webServer == null || !webServer.isRunning())) {
            showQrStoppedScreen("Сессия завершена");
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (mode == MODE_QR_SYNC && webServer != null && webServer.isRunning()) {
            // Survives brief wrist-lower/dim while copying card numbers, but stops cleanly if user left via Home
            main.removeCallbacks(bgStopTask);
            main.postDelayed(bgStopTask, 60_000L);
        }
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(bgStopTask);
        stopWebServer();
        recycleBitmap();
        super.onDestroy();
    }

    private boolean exitSlideRight = false;

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        int act = ev.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN) {
            swipeStartX = ev.getX();
            swipeStartY = ev.getY();
            swipeTracking = true;
        } else if (act == MotionEvent.ACTION_CANCEL) {
            swipeTracking = false;
        } else if (act == MotionEvent.ACTION_UP && swipeTracking) {
            swipeTracking = false;
            float dx = ev.getX() - swipeStartX;
            float dy = ev.getY() - swipeStartY;
            int size = Math.min(getScreenW(), getScreenH());
            if (dx > size * 0.24f && Math.abs(dy) < size * 0.22f) {
                // Cancel any pressed child button so swipe-back never triggers a tile click
                MotionEvent cancel = MotionEvent.obtain(ev);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
                vibrateShort(20);
                exitSlideRight = (mode == MODE_LIST && !sortMode) || (mode == MODE_CODE && directCodeMode);
                onBackPressed();
                return true;
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(
                R.anim.stay_still,
                exitSlideRight ? R.anim.slide_out_right : R.anim.slide_out_bottom);
        exitSlideRight = false;
    }

    @Override
    public void onBackPressed() {
        if (mode == MODE_LIST && sortMode) {
            exitSlideRight = false;
            sortMode = false;
            showListScreen(0);
            return;
        }
        if (mode == MODE_CODE && !directCodeMode) {
            exitSlideRight = false;
            stopWebServer();
            showListScreen();
            return;
        }
        if (mode == MODE_QR_SYNC) {
            exitSlideRight = false;
            stopWebServer();
            showListScreen();
            return;
        }
        super.onBackPressed();
    }

    private void setBrightness(float level) {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = level;
        getWindow().setAttributes(lp);
    }

    private void recycleBitmap() {
        if (activeBitmap != null && !activeBitmap.isRecycled()) {
            activeBitmap.recycle();
        }
        activeBitmap = null;
    }

    private void stopWebServer() {
        if (webServer != null) {
            webServer.stop();
            webServer = null;
        }
        syncCountView = null;
    }

    private void showListScreen() {
        showListScreen(0);
    }

    private void showListScreen(final int restoreScrollY) {
        mode = MODE_LIST;
        directCodeMode = false;
        stopWebServer();
        recycleBitmap();
        setBrightness(prefs.isBoostBrightness() ? 0.85f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE);

        container.removeAllViews();
        container.setBackgroundColor(Color.BLACK);

        ScrollView scroll = new ScrollView(this);
        listScroll = scroll;
        scroll.setBackgroundColor(Color.BLACK);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        int screenMin = Math.min(getScreenW(), getScreenH());
        int padH = Math.max(dp(18), (int) (screenMin * (sortMode ? 0.095f : 0.10f)));
        int padTop = Math.max(dp(42), (int) (screenMin * 0.18f));
        int padBottom = Math.max(dp(48), (int) (screenMin * (sortMode ? 0.23f : 0.19f)));
        root.setPadding(padH, padTop, padH, padBottom);

        List<LoyaltyStore.Card> cards = store.list();
        if (cards.size() < 2) {
            sortMode = false;
        }

        TextView title = new TextView(this);
        title.setText(sortMode ? "Порядок карт" : "Скидочные карты");
        title.setTextColor(sortMode ? 0xFF2EE58C : Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        if (cards.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Пока нет скидочных карт.\nДобавьте их с телефона по QR-коду — и они будут работать без телефона и интернета.");
            empty.setTextColor(0xFF96A8BF);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            empty.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams elp = matchWrap();
            elp.topMargin = dp(12);
            elp.bottomMargin = dp(12);
            empty.setLayoutParams(elp);
            root.addView(empty);
        } else {
            TextView hint = new TextView(this);
            hint.setText(sortMode
                    ? "\u25B2 / \u25BC сдвиг · тап по карте = в топ"
                    : "Тап — штрихкод · удержание — порядок");
            hint.setTextColor(0xFF8A99AD);
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            hint.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams hlp = matchWrap();
            hlp.topMargin = dp(3);
            hlp.bottomMargin = dp(8);
            hint.setLayoutParams(hlp);
            root.addView(hint);

            if (sortMode) {
                for (int i = 0; i < cards.size(); i++) {
                    final LoyaltyStore.Card card = cards.get(i);
                    final boolean canUp = i > 0;
                    final boolean canDown = i < cards.size() - 1;

                    LinearLayout row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    LinearLayout.LayoutParams rlp = matchWrap();
                    rlp.topMargin = dp(6);
                    row.setLayoutParams(rlp);

                    TextView upBtn = makeArrowBtn("\u25B2", canUp, screenMin);
                    upBtn.setOnClickListener(v -> {
                        if (!canUp) return;
                        vibrateShort(18);
                        int curY = listScroll != null ? listScroll.getScrollY() : 0;
                        try {
                            if (store.move(card.id, -1)) {
                                showListScreen(curY);
                            }
                        } catch (Throwable ignored) {
                        }
                    });
                    row.addView(upBtn);

                    TextView pill = makePill(
                            card.name,
                            card.bgColor,
                            card.darkText ? 0xFF141518 : Color.WHITE,
                            card.darkText ? 0x33000000 : 0x44FFFFFF,
                            13,
                            dp(11));
                    pill.setSingleLine(true);
                    pill.setEllipsize(TextUtils.TruncateAt.END);
                    LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                    plp.leftMargin = dp(5);
                    plp.rightMargin = dp(5);
                    pill.setLayoutParams(plp);
                    pill.setOnClickListener(v -> {
                        if (!canUp) {
                            vibrateShort(15);
                            Toast.makeText(this, "Уже на 1-м месте", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        vibrateShort(25);
                        try {
                            if (store.moveToTop(card.id)) {
                                Toast.makeText(this, "«" + card.name + "» в топе", Toast.LENGTH_SHORT).show();
                                showListScreen(0);
                            }
                        } catch (Throwable ignored) {
                        }
                    });
                    row.addView(pill);

                    TextView downBtn = makeArrowBtn("\u25BC", canDown, screenMin);
                    downBtn.setOnClickListener(v -> {
                        if (!canDown) return;
                        vibrateShort(18);
                        int curY = listScroll != null ? listScroll.getScrollY() : 0;
                        try {
                            if (store.move(card.id, 1)) {
                                showListScreen(curY);
                            }
                        } catch (Throwable ignored) {
                        }
                    });
                    row.addView(downBtn);

                    root.addView(row);
                }
            } else {
                for (LoyaltyStore.Card card : cards) {
                    TextView btn = makePill(
                            card.name,
                            card.bgColor,
                            card.darkText ? 0xFF141518 : Color.WHITE,
                            card.darkText ? 0x33000000 : 0x33FFFFFF,
                            14,
                            dp(13));
                    btn.setOnClickListener(v -> {
                        vibrateShort(25);
                        showCardCodeScreen(card);
                    });
                    btn.setOnLongClickListener(v -> {
                        if (cards.size() < 2) return false;
                        vibrateShort(25);
                        sortMode = true;
                        int curY = listScroll != null ? listScroll.getScrollY() : 0;
                        showListScreen(curY);
                        return true;
                    });
                    root.addView(btn);
                }
            }
        }

        if (sortMode) {
            TextView doneBtn = makePill("\u2713 Готово", 0xFF2EE58C, 0xFF042012, 0x662EE58C, 13, dp(11));
            LinearLayout.LayoutParams dlp = (LinearLayout.LayoutParams) doneBtn.getLayoutParams();
            dlp.topMargin = dp(12);
            doneBtn.setOnClickListener(v -> {
                vibrateShort(20);
                sortMode = false;
                showListScreen(0);
            });
            root.addView(doneBtn);
        } else {
            if (cards.size() >= 2) {
                TextView sortBtn = makePill("\u21C5 Порядок карт", 0xFF1A2230, 0xFFDCE6F2, 0x38FFFFFF, 12, dp(10));
                LinearLayout.LayoutParams slp = (LinearLayout.LayoutParams) sortBtn.getLayoutParams();
                slp.topMargin = dp(12);
                sortBtn.setOnClickListener(v -> {
                    vibrateShort(20);
                    sortMode = true;
                    showListScreen(0);
                });
                root.addView(sortBtn);
            }

            TextView addBtn = makePill("+ Добавить / Изменить (QR)", 0xFF102B1F, 0xFF2EE58C, 0x662EE58C, 12, dp(11));
            LinearLayout.LayoutParams alp = (LinearLayout.LayoutParams) addBtn.getLayoutParams();
            alp.topMargin = (cards.size() >= 2) ? dp(6) : dp(12);
            addBtn.setOnClickListener(v -> {
                vibrateShort(25);
                showQrSyncScreen();
            });
            root.addView(addBtn);

            TextView backBtn = makePill("К оплате NFC", 0xFF1D222B, 0xFFDCE6F2, 0x26FFFFFF, 12, dp(10));
            backBtn.setOnClickListener(v -> {
                vibrateShort(20);
                finish();
            });
            root.addView(backBtn);
        }

        scroll.addView(root);
        container.addView(scroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        if (restoreScrollY > 0) {
            scroll.post(() -> scroll.scrollTo(0, restoreScrollY));
        }
    }

    private TextView makeArrowBtn(String symbol, boolean enabled, int screenMin) {
        TextView btn = new TextView(this);
        btn.setText(symbol);
        btn.setTextColor(enabled ? 0xFFF0F5FA : 0x44FFFFFF);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.max(dp(11), screenMin * 0.042f));
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        int sz = Math.max(dp(34), (int) (screenMin * 0.142f));
        btn.setLayoutParams(new LinearLayout.LayoutParams(sz, sz));
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(enabled ? 0xFF1E2633 : 0xFF11151C);
        gd.setStroke(dp(1), enabled ? 0x44FFFFFF : 0x16FFFFFF);
        btn.setBackground(gd);
        btn.setEnabled(enabled);
        return btn;
    }

    private void showCardCodeScreen(LoyaltyStore.Card card) {
        mode = MODE_CODE;
        stopWebServer();
        recycleBitmap();
        // Maximum brightness on pure white for reliable POS optical scanning
        setBrightness(1.0f);

        container.removeAllViews();
        container.setBackgroundColor(Color.WHITE);

        int size = Math.min(getScreenW(), getScreenH());
        boolean isQr = BarcodeEncoder.FMT_QR.equals(card.format);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.WHITE);
        int padH = (int) (size * 0.06f);
        int padV = (int) (size * 0.09f);
        root.setPadding(padH, padV, padH, padV);

        // Top store badge (clamped width so long store names never clip on round bezel)
        TextView badge = new TextView(this);
        badge.setText(card.name);
        badge.setTextColor(card.darkText ? 0xFF141518 : Color.WHITE);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * 0.048f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setSingleLine(true);
        badge.setEllipsize(TextUtils.TruncateAt.END);
        badge.setMaxWidth((int) (size * 0.56f));
        badge.setPadding(dp(12), dp(4), dp(12), dp(4));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(card.bgColor);
        bg.setCornerRadius(dp(16));
        badge.setBackground(bg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.bottomMargin = (int) (size * 0.025f);
        root.addView(badge, blp);

        // Vector-crisp barcode or QR bitmap (nearest-neighbor scaling, zero blur)
        int codeW = isQr ? (int) (size * 0.47f) : (int) (size * 0.86f);
        int codeH = isQr ? codeW : (int) (size * 0.36f);
        try {
            activeBitmap = BarcodeEncoder.renderCardCode(card.format, card.code, codeW, codeH);
        } catch (Throwable t) {
            Toast.makeText(this, "Ошибка кода: " + t.getMessage(), Toast.LENGTH_LONG).show();
            showListScreen();
            return;
        }
        ImageView iv = new ImageView(this);
        BitmapDrawable bd = new BitmapDrawable(getResources(), activeBitmap);
        bd.setFilterBitmap(activeBitmap.getWidth() > codeW);
        iv.setImageDrawable(bd);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(codeW, codeH);
        root.addView(iv, ilp);

        // Large human-readable digits below barcode (for manual cashier entry if laser scanner fails)
        TextView num = new TextView(this);
        String dispCode = formatDisplayCode(card.code);
        num.setText(dispCode);
        num.setTextColor(0xFF111111);
        num.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        num.setSingleLine(true);
        num.setEllipsize(TextUtils.TruncateAt.END);
        float numPx = dispCode.length() > 22 ? (size * 0.036f)
                : (dispCode.length() > 16 ? (size * 0.044f) : (size * 0.052f));
        num.setTextSize(TypedValue.COMPLEX_UNIT_PX, numPx);
        num.setMaxWidth((int) (size * 0.72f));
        num.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = (int) (size * 0.020f);
        root.addView(num, nlp);

        TextView tapHint = new TextView(this);
        tapHint.setText("Тап — к оплате NFC");
        tapHint.setTextColor(0xFF3E4756);
        tapHint.setTypeface(Typeface.DEFAULT_BOLD);
        tapHint.setSingleLine(true);
        tapHint.setEllipsize(TextUtils.TruncateAt.END);
        tapHint.setMaxWidth((int) (size * 0.64f));
        tapHint.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * 0.038f);
        tapHint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = (int) (size * 0.014f);
        root.addView(tapHint, tlp);

        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        // Tap -> straight back to NFC payment screen; swipe down -> cards list; swipe right handled in dispatchTouchEvent
        root.setOnTouchListener((v, ev) -> {
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                downX = ev.getX();
                downY = ev.getY();
                return true;
            }
            if (act == MotionEvent.ACTION_CANCEL) {
                return true;
            }
            if (act == MotionEvent.ACTION_UP) {
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (dy > size * 0.22f && Math.abs(dx) < size * 0.24f) {
                    vibrateShort(20);
                    showListScreen();
                    return true;
                }
                if (dx * dx + dy * dy <= (float) (touchSlop * touchSlop)) {
                    vibrateShort(25);
                    finish(); // Instant jump to NFC READY!
                }
            }
            return true;
        });

        container.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private void showQrSyncScreen() {
        mode = MODE_QR_SYNC;
        stopWebServer();
        recycleBitmap();
        setBrightness(0.95f);

        container.removeAllViews();
        container.setBackgroundColor(Color.BLACK);

        int size = Math.min(getScreenW(), getScreenH());
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.BLACK);
        int pad = (int) (size * 0.08f);
        root.setPadding(pad, pad, pad, pad);

        webServer = new LoyaltyWebServer(this, store, new LoyaltyWebServer.Listener() {
            @Override
            public void onCardsChanged(int totalCount) {
                main.post(() -> {
                    vibrateShort(30);
                    if (syncCountView != null) {
                        syncCountView.setText("Карт на часах: " + totalCount);
                    }
                });
            }

            @Override
            public void onServerStopped(String reason) {
                main.post(() -> {
                    if (mode == MODE_QR_SYNC && !isFinishing() && !isDestroyed()) {
                        showQrStoppedScreen(reason);
                    }
                });
            }
        });

        String url;
        try {
            url = webServer.start();
        } catch (Throwable t) {
            stopWebServer();
            TextView err = new TextView(this);
            err.setText("Нужен Wi-Fi на часах\n\nПодключите часы к Wi-Fi (или точке доступа телефона) и нажмите «Повторить».");
            err.setTextColor(Color.WHITE);
            err.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            err.setGravity(Gravity.CENTER);
            root.addView(err);

            TextView retry = makePill("Повторить", 0xFF102B1F, 0xFF2EE58C, 0x662EE58C, 12, dp(10));
            retry.setOnClickListener(v -> showQrSyncScreen());
            root.addView(retry);

            TextView back = makePill("Назад", 0xFF1D222B, 0xFFDCE6F2, 0x26FFFFFF, 12, dp(10));
            back.setOnClickListener(v -> showListScreen());
            root.addView(back);

            container.addView(root, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            return;
        }

        TextView title = new TextView(this);
        title.setText("Сканируйте телефоном");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * 0.046f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        int qrPx = (int) (size * 0.50f);
        activeBitmap = QrEncoder.renderBitmap(url, qrPx);
        ImageView qrIv = new ImageView(this);
        BitmapDrawable qbd = new BitmapDrawable(getResources(), activeBitmap);
        qbd.setFilterBitmap(false);
        qrIv.setImageDrawable(qbd);
        qrIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        GradientDrawable qrFrame = new GradientDrawable();
        qrFrame.setColor(Color.WHITE);
        qrFrame.setCornerRadius(dp(10));
        qrIv.setBackground(qrFrame);
        qrIv.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(qrPx, qrPx);
        qlp.topMargin = (int) (size * 0.02f);
        qlp.bottomMargin = (int) (size * 0.02f);
        root.addView(qrIv, qlp);

        syncCountView = new TextView(this);
        syncCountView.setText("Карт на часах: " + store.count());
        syncCountView.setTextColor(0xFF2EE58C);
        syncCountView.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * 0.042f);
        syncCountView.setTypeface(Typeface.DEFAULT_BOLD);
        syncCountView.setGravity(Gravity.CENTER);
        root.addView(syncCountView);

        TextView doneBtn = makePill("Готово", 0xFF1D222B, Color.WHITE, 0x33FFFFFF, 11, dp(7));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                (int) (size * 0.42f), LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = (int) (size * 0.02f);
        doneBtn.setLayoutParams(dlp);
        doneBtn.setOnClickListener(v -> {
            vibrateShort(20);
            showListScreen();
        });
        root.addView(doneBtn);

        container.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private void showQrStoppedScreen(String reason) {
        stopWebServer();
        recycleBitmap();
        container.removeAllViews();
        container.setBackgroundColor(Color.BLACK);

        int size = Math.min(getScreenW(), getScreenH());
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        int pad = (int) (size * 0.12f);
        root.setPadding(pad, pad, pad, pad);

        TextView msg = new TextView(this);
        msg.setText((reason != null ? reason : "Сессия завершена") + "\n\nЗапустите QR заново, чтобы продолжить.");
        msg.setTextColor(Color.WHITE);
        msg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        msg.setGravity(Gravity.CENTER);
        root.addView(msg);

        TextView retry = makePill("Запустить снова", 0xFF102B1F, 0xFF2EE58C, 0x662EE58C, 12, dp(10));
        retry.setOnClickListener(v -> showQrSyncScreen());
        root.addView(retry);

        TextView back = makePill("К списку карт", 0xFF1D222B, 0xFFDCE6F2, 0x26FFFFFF, 12, dp(10));
        back.setOnClickListener(v -> showListScreen());
        root.addView(back);

        container.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private static String formatDisplayCode(String code) {
        if (code == null) return "";
        if (BarcodeEncoder.isDigits(code) && code.length() >= 12 && code.length() <= 24) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < code.length(); i++) {
                if (i > 0 && i % 4 == 0) sb.append(' ');
                sb.append(code.charAt(i));
            }
            return sb.toString();
        }
        return code.length() > 26 ? (code.substring(0, 24) + "…") : code;
    }

    private TextView makePill(String text, int bgColor, int fgColor, int strokeColor, int spSize, int padV) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(fgColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, spSize);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(12), padV, dp(12), padV);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bgColor);
        gd.setCornerRadius(dp(20));
        gd.setStroke(dp(1), strokeColor);
        tv.setBackground(gd);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(7);
        tv.setLayoutParams(lp);
        return tv;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private int getScreenW() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        return dm.widthPixels;
    }

    private int getScreenH() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        return dm.heightPixels;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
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
}
