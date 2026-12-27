package ru.hw3.mirpayinstaller;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class MainActivity extends Activity {
    private static final String GITHUB_REPO = "ortailss/mir-wallet-hw3";
    private static final String GITHUB_LATEST_REDIRECT =
            "https://github.com/" + GITHUB_REPO + "/releases/latest";
    private static final String GITHUB_LATEST_URL =
            "https://api.github.com/repos/" + GITHUB_REPO + "/releases/latest";
    private static final String MIRPAY_PHONE_URL =
            "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay-latest.apk";
    private static final String MIRPAY_WEAR_URL =
            "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay.watch-latest.apk";
    private static final String PIN_MIRPAY_CERT_SHA256 =
            "4ead9f31ba0a2e8d42143cae06b558788bd4d6299504f84885a550886fb3fed2";
    private static final String PIN_WALLET_CERT_SHA256 =
            "4b8b35adbd948a1ea6ac716cc48c142dbe19ab980cf6aaa69f3f9e46093c6aec";
    private static final long MAX_APK_BYTES = 200L * 1024L * 1024L;
    private static final Pattern HCE_PATTERN = Pattern.compile("ru\\.nspk\\.mirpay/[A-Za-z0-9._$]+");
    private static final Pattern HCE_WEAR_PATTERN = Pattern.compile("ru\\.nspk\\.mirpay\\.wear/[A-Za-z0-9._$]+");

    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences sp;

    private boolean wearMode = false;
    private boolean running = false;
    private boolean scanning = false;

    private TextView tabHuawei;
    private TextView tabWear;
    private EditText addrInput;
    private TextView btnScan;
    private LinearLayout foundRow;
    private LinearLayout optsHuawei;
    private LinearLayout optsWear;
    private CheckBox chkWallet;
    private CheckBox chkMirPhone;
    private CheckBox chkPerms;
    private CheckBox chkWalletWear;
    private CheckBox chkMirWear;
    private CheckBox chkBattery;
    private TextView btnRun;
    private TextView logView;
    private ScrollView logScroll;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sp = getSharedPreferences("installer_prefs", MODE_PRIVATE);

        ScrollView page = new ScrollView(this);
        page.setBackgroundColor(0xFF0B0F14);
        page.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(24), dp(18), dp(24));

        TextView title = new TextView(this);
        title.setText("M-Кошелёк Installer");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Установка и настройка Mir Pay на часы по Wi-Fi ADB без Bugjaeger и ввода команд.");
        sub.setTextColor(0xFF8A99AD);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        LinearLayout.LayoutParams subLp = matchWrap();
        subLp.topMargin = dp(4);
        subLp.bottomMargin = dp(16);
        sub.setLayoutParams(subLp);
        root.addView(sub);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setLayoutParams(matchWrap());
        tabHuawei = makeTab("Huawei Watch 3/4\nHarmonyOS");
        tabWear = makeTab("Wear OS 2/3\nОтладка IP:5555");
        tabHuawei.setOnClickListener(v -> setMode(false));
        tabWear.setOnClickListener(v -> setMode(true));
        LinearLayout.LayoutParams t1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        t1.rightMargin = dp(6);
        LinearLayout.LayoutParams t2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        t2.leftMargin = dp(6);
        tabs.addView(tabHuawei, t1);
        tabs.addView(tabWear, t2);
        root.addView(tabs);

        TextView ipLbl = new TextView(this);
        ipLbl.setText("IP-адрес часов (или нажмите «Найти»):");
        ipLbl.setTextColor(0xFF8A99AD);
        ipLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        LinearLayout.LayoutParams lblLp = matchWrap();
        lblLp.topMargin = dp(16);
        lblLp.bottomMargin = dp(6);
        ipLbl.setLayoutParams(lblLp);
        root.addView(ipLbl);

        LinearLayout ipRow = new LinearLayout(this);
        ipRow.setOrientation(LinearLayout.HORIZONTAL);
        ipRow.setGravity(Gravity.CENTER_VERTICAL);

        addrInput = new EditText(this);
        addrInput.setHint("192.168.1.42:5555");
        addrInput.setHintTextColor(0xFF556375);
        addrInput.setTextColor(Color.WHITE);
        addrInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        addrInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        addrInput.setSingleLine(true);
        addrInput.setPadding(dp(14), dp(12), dp(14), dp(12));
        addrInput.setBackground(roundRect(0xFF141A22, 0xFF232D3B, 10));
        addrInput.setText(sp.getString("last_addr", ""));
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        inLp.rightMargin = dp(8);
        ipRow.addView(addrInput, inLp);

        btnScan = new TextView(this);
        btnScan.setText("🔍 Найти");
        btnScan.setTextColor(Color.WHITE);
        btnScan.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btnScan.setTypeface(Typeface.DEFAULT_BOLD);
        btnScan.setGravity(Gravity.CENTER);
        btnScan.setPadding(dp(14), dp(12), dp(14), dp(12));
        btnScan.setBackground(roundRect(0xFF141D2B, 0xFF2C3B52, 10));
        btnScan.setOnClickListener(v -> scanWatches());
        ipRow.addView(btnScan);
        root.addView(ipRow);

        foundRow = new LinearLayout(this);
        foundRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams foundLp = matchWrap();
        foundLp.topMargin = dp(6);
        foundRow.setLayoutParams(foundLp);
        foundRow.setVisibility(View.GONE);
        root.addView(foundRow);

        optsHuawei = new LinearLayout(this);
        optsHuawei.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams optLp = matchWrap();
        optLp.topMargin = dp(12);
        optsHuawei.setLayoutParams(optLp);
        chkWallet = makeCheck("Установить M-Кошелёк (последний релиз GitHub)", true);
        chkMirPhone = makeCheck("Установить официальный Mir Pay (сервер НСПК)", true);
        chkPerms = makeCheck("Выдать права DPI/NFC/обновлений + запретить камеру", true);
        optsHuawei.addView(chkWallet);
        optsHuawei.addView(chkMirPhone);
        optsHuawei.addView(chkPerms);
        root.addView(optsHuawei);

        optsWear = new LinearLayout(this);
        optsWear.setOrientation(LinearLayout.VERTICAL);
        optsWear.setLayoutParams(optLp);
        chkWalletWear = makeCheck("Установить M-Кошелёк (скидочные карты + 14 дизайнов)", true);
        chkMirWear = makeCheck("Установить Mir Pay для часов (ru.nspk.mirpay.wear)", true);
        chkBattery = makeCheck("Применить фикс батареи (RUN_ANY_IN_BACKGROUND)", true);
        TextView wearNote = new TextView(this);
        wearNote.setText("Для Wear OS 4 / 5 (Galaxy Watch 4–8, Pixel Watch, Xiaomi Watch 2, OnePlus Watch 2/3) используйте WearPlay из RuStore; MirWalletHW3.apk тоже работает на Wear OS 4/5.");
        wearNote.setTextColor(0xFF8A99AD);
        wearNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        LinearLayout.LayoutParams wnLp = matchWrap();
        wnLp.topMargin = dp(6);
        wearNote.setLayoutParams(wnLp);
        optsWear.addView(chkWalletWear);
        optsWear.addView(chkMirWear);
        optsWear.addView(chkBattery);
        optsWear.addView(wearNote);
        root.addView(optsWear);

        btnRun = new TextView(this);
        btnRun.setText("Установить и настроить");
        btnRun.setTextColor(0xFF062013);
        btnRun.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        btnRun.setTypeface(Typeface.DEFAULT_BOLD);
        btnRun.setGravity(Gravity.CENTER);
        btnRun.setPadding(dp(16), dp(14), dp(16), dp(14));
        btnRun.setBackground(roundRect(0xFF2EE58C, 0xFF2EE58C, 12));
        LinearLayout.LayoutParams btnLp = matchWrap();
        btnLp.topMargin = dp(16);
        btnRun.setLayoutParams(btnLp);
        btnRun.setOnClickListener(v -> startInstall());
        root.addView(btnRun);

        logScroll = new ScrollView(this);
        logScroll.setBackground(roundRect(0xFF090D12, 0xFF232D3B, 12));
        logScroll.setPadding(dp(12), dp(12), dp(12), dp(12));
        logScroll.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_DOWN || ev.getAction() == MotionEvent.ACTION_MOVE) {
                v.getParent().requestDisallowInterceptTouchEvent(true);
            }
            return false;
        });
        LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(240));
        logLp.topMargin = dp(16);
        logScroll.setLayoutParams(logLp);

        logView = new TextView(this);
        logView.setText("Выключите VPN на телефоне, держите экран часов включённым, включите «Отладку по Wi-Fi» и нажмите «🔍 Найти».");
        logView.setTextColor(0xFFCBE0F5);
        logView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        logView.setTypeface(Typeface.MONOSPACE);
        logScroll.addView(logView);
        root.addView(logScroll);

        page.addView(root);
        setContentView(page);
        setMode(false);
    }

    private void setMode(boolean wear) {
        wearMode = wear;
        tabHuawei.setBackground(roundRect(wear ? 0xFF141A22 : 0xFF10251C, wear ? 0xFF232D3B : 0xFF2EE58C, 12));
        tabWear.setBackground(roundRect(wear ? 0xFF10251C : 0xFF141A22, wear ? 0xFF2EE58C : 0xFF232D3B, 12));
        optsHuawei.setVisibility(wear ? View.GONE : View.VISIBLE);
        optsWear.setVisibility(wear ? View.VISIBLE : View.GONE);
    }

    private void scanWatches() {
        if (scanning || running) return;
        scanning = true;
        btnScan.setText("Поиск...");
        btnScan.setAlpha(0.6f);
        appendLog("Ищем часы с «Отладкой по Wi-Fi» в локальной сети...");

        new Thread(() -> {
            List<String> found = Collections.synchronizedList(new ArrayList<>());
            ExecutorService pool = null;
            try {
                Set<String> prefixes = getLocalSubnets();
                if (prefixes.isEmpty()) {
                    appendLog("Не найдена активная Wi-Fi сеть или точка доступа.");
                } else {
                    pool = Executors.newFixedThreadPool(48);
                    for (String pfx : prefixes) {
                        for (int i = 1; i <= 254; i++) {
                            final String ip = pfx + "." + i;
                            pool.execute(() -> {
                                if (isRealAdb(ip, 5555)) {
                                    found.add(ip + ":5555");
                                }
                            });
                        }
                    }
                    pool.shutdown();
                    pool.awaitTermination(8, TimeUnit.SECONDS);
                }
            } catch (Throwable t) {
                appendLog("Ошибка поиска: " + t.getMessage());
            } finally {
                if (pool != null) pool.shutdownNow();
            }

            main.post(() -> {
                scanning = false;
                btnScan.setText("🔍 Найти");
                btnScan.setAlpha(1f);
                foundRow.removeAllViews();
                if (found.isEmpty()) {
                    foundRow.setVisibility(View.GONE);
                    appendLog("Часы не найдены. Проверьте: экран часов включён, VPN выключен, «Отладка по Wi-Fi» активна.");
                } else {
                    String first = found.get(0);
                    addrInput.setText(first);
                    sp.edit().putString("last_addr", first).apply();
                    if (found.size() > 1) {
                        foundRow.setVisibility(View.VISIBLE);
                        for (String dev : found) {
                            TextView chip = new TextView(this);
                            chip.setText(dev);
                            chip.setTextColor(Color.WHITE);
                            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                            chip.setPadding(dp(10), dp(6), dp(10), dp(6));
                            chip.setBackground(roundRect(0xFF141D2B, 0xFF2EE58C, 8));
                            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                            clp.rightMargin = dp(6);
                            chip.setLayoutParams(clp);
                            chip.setOnClickListener(v -> {
                                addrInput.setText(dev);
                                sp.edit().putString("last_addr", dev).apply();
                            });
                            foundRow.addView(chip);
                        }
                        appendLog("✓ Найдено несколько устройств: " + found + ". Выберите нужное кнопкой выше!");
                    } else {
                        foundRow.setVisibility(View.GONE);
                        appendLog("✓ Найдены часы: " + first + ". Адрес подставлен!");
                    }
                }
            });
        }).start();
    }

    private boolean isRealAdb(String ip, int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(ip, port), 350);
            s.setSoTimeout(450);
            byte[] payload = "host::\0".getBytes(StandardCharsets.UTF_8);
            int sum = 0;
            for (byte b : payload) sum += (b & 0xff);
            byte[] hdr = new byte[24];
            hdr[0] = 'C'; hdr[1] = 'N'; hdr[2] = 'X'; hdr[3] = 'N';
            hdr[7] = 0x01;
            hdr[9] = 0x10;
            hdr[12] = (byte) payload.length;
            hdr[16] = (byte) sum; hdr[17] = (byte) (sum >> 8);
            hdr[18] = (byte) (sum >> 16); hdr[19] = (byte) (sum >> 24);
            hdr[20] = (byte) ~'C'; hdr[21] = (byte) ~'N'; hdr[22] = (byte) ~'X'; hdr[23] = (byte) ~'N';
            s.getOutputStream().write(hdr);
            s.getOutputStream().write(payload);
            s.getOutputStream().flush();
            byte[] resp = new byte[4];
            InputStream is = s.getInputStream();
            int off = 0;
            while (off < 4) {
                int r = is.read(resp, off, 4 - off);
                if (r < 0) return false;
                off += r;
            }
            String tag = new String(resp, StandardCharsets.US_ASCII);
            return "CNXN".equals(tag) || "AUTH".equals(tag);
        } catch (Throwable ignored) {
        }
        return false;
    }

    private Set<String> getLocalSubnets() {
        Set<String> wlanPrefixes = new LinkedHashSet<>();
        Set<String> otherPrefixes = new LinkedHashSet<>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName() != null ? ni.getName().toLowerCase(Locale.US) : "";
                if (name.startsWith("tun") || name.startsWith("wg") || name.startsWith("ppp")
                        || name.startsWith("rmnet") || name.startsWith("ccmni") || name.contains("vpn")) continue;
                boolean isWifiOrAp = name.startsWith("wlan") || name.startsWith("ap")
                        || name.startsWith("swlan") || name.startsWith("softap");
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress() && !a.isLinkLocalAddress()) {
                        byte[] b = a.getAddress();
                        int b0 = b[0] & 0xff, b1 = b[1] & 0xff, b2 = b[2] & 0xff;
                        boolean isPrivate = (b0 == 192 && b1 == 168) || b0 == 10 || (b0 == 172 && b1 >= 16 && b1 <= 31);
                        if (!isPrivate) continue;
                        String pfx = b0 + "." + b1 + "." + b2;
                        if (isWifiOrAp) wlanPrefixes.add(pfx);
                        else otherPrefixes.add(pfx);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return !wlanPrefixes.isEmpty() ? wlanPrefixes : otherPrefixes;
    }

    private void startInstall() {
        if (running || scanning) return;
        final String addr = addrInput.getText().toString().trim();
        try {
            AdbClient.parsePrivateTarget(addr);
        } catch (IllegalArgumentException e) {
            appendLog("Ошибка адреса: " + e.getMessage());
            return;
        }
        sp.edit().putString("last_addr", addr).apply();

        final boolean isWear = wearMode;
        final boolean doWallet = isWear ? chkWalletWear.isChecked() : chkWallet.isChecked();
        final boolean doMir = isWear ? chkMirWear.isChecked() : chkMirPhone.isChecked();
        final boolean doPerms = chkPerms.isChecked();
        final boolean doBat = chkBattery.isChecked();
        boolean anySelected = isWear ? (doWallet || doMir || doBat) : (doWallet || doMir || doPerms);
        if (!anySelected) {
            appendLog("Выберите хотя бы один пункт для установки.");
            return;
        }

        running = true;
        btnRun.setAlpha(0.5f);
        btnScan.setAlpha(0.5f);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        logView.setText("");
        appendLog("Подключение к " + addr + "...");

        new Thread(() -> {
            try (AdbClient adb = AdbClient.connect(getApplicationContext(), addr, this::appendLog)) {
                String model = adb.shell("getprop ro.product.model");
                String sdk = adb.shell("getprop ro.build.version.sdk");
                appendLog("Подключено! Модель: " + model + " (SDK " + sdk + ")");

                if (isWear) {
                    if (doWallet) {
                        String[] info = fetchLatestWalletApk();
                        streamInstallApk(adb, "M-Кошелёк " + info[1], info[0], "/data/local/tmp/mirwallet.apk",
                                "ru.hw3.mirpaywallet", PIN_WALLET_CERT_SHA256, "ru.hw3.mirpaywallet", false);
                        String permOut = adb.shell("cmd appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow");
                        if (permOut.contains("Exception") || permOut.contains("Error") || permOut.contains("Unknown")) {
                            permOut = adb.shell("appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow");
                        }
                        if (permOut.contains("Exception") || permOut.contains("Error") || permOut.contains("Unknown")) {
                            appendLog("ℹ Право на обновления запросится при первом обновлении на часах");
                        } else {
                            appendLog("✓ Разрешены обновления из M-Кошелька");
                        }
                    }
                    if (doMir) {
                        streamInstallApk(adb, "Mir Pay для часов", MIRPAY_WEAR_URL, "/data/local/tmp/mirpay_wear.apk",
                                "ru.nspk.mirpay.wear", PIN_MIRPAY_CERT_SHA256, null, false);
                        String nfcDump = adb.shell("dumpsys nfc");
                        Matcher wm = HCE_WEAR_PATTERN.matcher(nfcDump);
                        if (wm.find()) {
                            String hce = wm.group(0);
                            adb.shell("settings put secure nfc_payment_default_component '" + hce + "'");
                            adb.shell("settings put secure nfc_payment_foreground 0");
                            appendLog("✓ Основной NFC назначен: " + hce);
                        }
                    }
                    if (doBat) {
                        if (!adb.shell("pm path 'ru.nspk.mirpay.wear'").contains("package:")) {
                            appendLog("ℹ Mir Pay для часов не установлен — пропускаем фикс батареи");
                        } else {
                            String bOut = adb.shell("cmd appops set ru.nspk.mirpay.wear RUN_ANY_IN_BACKGROUND ignore");
                            if (bOut.contains("Unknown") || bOut.contains("Error") || bOut.contains("Exception")) {
                                appendLog("ℹ Фикс RUN_ANY_IN_BACKGROUND не поддерживается на этой версии Wear OS (не критично)");
                            } else {
                                appendLog("✓ Фикс батареи применён");
                            }
                        }
                    }
                    appendLog("ГОТОВО! Откройте Mir Pay или M-Кошелёк на часах и выключите «Отладку по Wi-Fi».");
                } else {
                    boolean walletReady = false;
                    if (doWallet) {
                        String[] info = fetchLatestWalletApk();
                        streamInstallApk(adb, "M-Кошелёк " + info[1], info[0], "/data/local/tmp/mirwallet.apk",
                                "ru.hw3.mirpaywallet", PIN_WALLET_CERT_SHA256, "ru.hw3.mirpaywallet", true);
                        walletReady = true;
                    }
                    if (doPerms) {
                        if (!walletReady && !adb.shell("pm path 'ru.hw3.mirpaywallet'").contains("package:")) {
                            appendLog("ℹ M-Кошелёк не установлен — пропускаем выдачу его прав.");
                        } else {
                            appendLog("Выдача прав M-Кошельку (DPI, системные службы, обновления)...");
                            String[] walletCmds = {
                                "pm enable com.android.packageinstaller",
                                "pm enable com.huawei.hwid",
                                "pm grant ru.hw3.mirpaywallet android.permission.WRITE_SECURE_SETTINGS",
                                "settings put global hidden_api_policy 1",
                                "appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow"
                            };
                            for (String c : walletCmds) {
                                String r = adb.shell(c);
                                if (r.contains("Exception") || r.contains("Error")) appendLog("Предупреждение: " + r);
                            }
                            appendLog("✓ Права для M-Кошелька применены!");
                        }
                    }
                    if (doMir) {
                        try {
                            streamInstallApk(adb, "Mir Pay (НСПК)", MIRPAY_PHONE_URL, "/data/local/tmp/mirpay.apk",
                                    "ru.nspk.mirpay", PIN_MIRPAY_CERT_SHA256, null, true);
                        } catch (Throwable mt) {
                            if (walletReady || adb.shell("pm path 'ru.hw3.mirpaywallet'").contains("package:")) {
                                appendLog("ℹ M-Кошелёк уже установлен и настроен — Mir Pay можно доустановить прямо с часов или повторить установку.");
                            }
                            throw mt;
                        }
                    }
                    if (doPerms) {
                        if (!doMir && !adb.shell("pm path 'ru.nspk.mirpay'").contains("package:")) {
                            appendLog("ℹ Mir Pay не установлен — пропускаем настройку NFC и камеры.");
                        } else {
                            appendLog("Настройка Mir Pay (NFC, фон и отключение камеры)...");
                            String[] mirCmds = {
                                "dumpsys deviceidle whitelist +ru.nspk.mirpay",
                                "pm revoke ru.nspk.mirpay android.permission.CAMERA",
                                "appops set ru.nspk.mirpay CAMERA deny"
                            };
                            for (String c : mirCmds) {
                                String r = adb.shell(c);
                                if (r.contains("Exception") || r.contains("Error")) appendLog("Предупреждение: " + r);
                            }

                            String nfcDump = adb.shell("dumpsys nfc");
                            Matcher m = HCE_PATTERN.matcher(nfcDump);
                            if (m.find()) {
                                String hce = m.group(0);
                                adb.shell("settings put secure nfc_payment_default_component '" + hce + "'");
                                adb.shell("settings put secure nfc_payment_foreground 0");
                                appendLog("✓ Основной NFC назначен: " + hce);
                            }
                        }
                    }
                    appendLog("ГОТОВО! Откройте «M-Кошелёк» на часах и добавьте карту.");
                    appendLog("Для безопасности после настройки выключите «Отладку по Wi-Fi» на часах.");
                }
            } catch (Throwable t) {
                appendLog("ОШИБКА: " + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
            } finally {
                main.post(() -> {
                    running = false;
                    btnRun.setAlpha(1f);
                    btnScan.setAlpha(1f);
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                });
            }
        }).start();
    }

    private void verifyApkCert(File apkFile, String expectedPkg, String expectedCertSha256) throws Exception {
        PackageManager pm = getApplicationContext().getPackageManager();
        PackageInfo pi = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), 0);
        if (pi == null) throw new SecurityException("Повреждённый APK");
        if (!expectedPkg.equals(pi.packageName)) {
            throw new SecurityException("Неожиданный пакет APK: " + pi.packageName);
        }

        // Parse APK Signing Block (v2/v3) directly — immune to EMUI/Android 9-10 getPackageArchiveInfo bugs
        byte[] block;
        try (RandomAccessFile raf = new RandomAccessFile(apkFile, "r")) {
            long size = raf.length();
            int tailLen = (int) Math.min(size, 65557L);
            byte[] tail = new byte[tailLen];
            raf.seek(size - tailLen);
            raf.readFully(tail);
            int eocd = -1;
            for (int i = tailLen - 22; i >= 0; i--) {
                if (tail[i] == 0x50 && tail[i + 1] == 0x4b && tail[i + 2] == 0x05 && tail[i + 3] == 0x06) {
                    int clen = (tail[i + 20] & 0xff) | ((tail[i + 21] & 0xff) << 8);
                    if (i + 22 + clen == tailLen) {
                        eocd = i;
                        break;
                    }
                }
            }
            if (eocd < 0) throw new SecurityException("Не найден ZIP EOCD в APK");
            long cdOffset = ByteBuffer.wrap(tail, eocd + 16, 4).order(ByteOrder.LITTLE_ENDIAN).getInt() & 0xffffffffL;
            if (cdOffset < 32 || cdOffset > size) throw new SecurityException("Некорректный APK Central Directory");

            byte[] footer = new byte[24];
            raf.seek(cdOffset - 24);
            raf.readFully(footer);
            if (!"APK Sig Block 42".equals(new String(footer, 8, 16, StandardCharsets.US_ASCII))) {
                throw new SecurityException("APK не содержит подпись v2/v3");
            }
            long blockSize = ByteBuffer.wrap(footer, 0, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
            if (blockSize < 24 || blockSize > 4L * 1024L * 1024L || cdOffset - blockSize - 8 < 0) {
                throw new SecurityException("Некорректный размер APK Signing Block");
            }
            block = new byte[(int) (blockSize + 8)];
            raf.seek(cdOffset - blockSize - 8);
            raf.readFully(block);
            if (ByteBuffer.wrap(block, 0, 8).order(ByteOrder.LITTLE_ENDIAN).getLong() != blockSize) {
                throw new SecurityException("Повреждён APK Signing Block");
            }
        }

        ByteBuffer bb = ByteBuffer.wrap(block).order(ByteOrder.LITTLE_ENDIAN);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        int v2Blocks = 0;
        int v3Blocks = 0;
        int pos = 8;
        int end = block.length - 24;
        while (pos + 12 <= end) {
            long pairLenL = bb.getLong(pos);
            pos += 8;
            if (pairLenL < 4 || pairLenL > (long) (end - pos)) {
                throw new SecurityException("Повреждён APK Signing Block");
            }
            int pairLen = (int) pairLenL;
            int id = bb.getInt(pos);
            int valOff = pos + 4;
            int valEnd = pos + pairLen;
            pos = valEnd;
            if (id == 0x1b93ad61) throw new SecurityException("Неподдерживаемая схема подписи v3.1");
            if (id != 0x7109871a && id != 0xf05368c0) continue;
            if (id == 0x7109871a) v2Blocks++;
            if (id == 0xf05368c0) v3Blocks++;

            if (valOff + 4 > valEnd) throw new SecurityException("Повреждён блок подписи APK");
            int signersLen = bb.getInt(valOff);
            int sp = valOff + 4;
            int sEnd = sp + signersLen;
            if (signersLen <= 0 || sEnd > valEnd) throw new SecurityException("Пустой блок подписантов APK");
            int signerCount = 0;
            while (sp < sEnd) {
                if (sp + 4 > sEnd) throw new SecurityException("Повреждён signer в APK");
                int signerLen = bb.getInt(sp);
                sp += 4;
                if (signerLen < 12 || sp + signerLen > sEnd) throw new SecurityException("Некорректный signer в APK");
                int signerEnd = sp + signerLen;

                int sdLen = bb.getInt(sp);
                int sdp = sp + 4;
                int sdEnd = sdp + sdLen;
                if (sdLen < 12 || sdEnd > signerEnd) throw new SecurityException("Некорректный signed_data в APK");

                int sigPos = (id == 0xf05368c0) ? (sdEnd + 8) : sdEnd;
                if (sigPos + 4 > signerEnd) throw new SecurityException("Отсутствует блок signatures в APK");
                int sigsLen = bb.getInt(sigPos);
                int pkPos = sigPos + 4 + sigsLen;
                if (sigsLen < 0 || pkPos + 4 > signerEnd) throw new SecurityException("Отсутствует public_key в APK");
                int pkLen = bb.getInt(pkPos);
                pkPos += 4;
                if (pkLen <= 0 || pkPos + pkLen > signerEnd) throw new SecurityException("Некорректный public_key в APK");
                byte[] signerPubKey = new byte[pkLen];
                System.arraycopy(block, pkPos, signerPubKey, 0, pkLen);

                int digestsLen = bb.getInt(sdp);
                int cp = sdp + 4 + digestsLen;
                if (digestsLen < 0 || cp + 4 > sdEnd) throw new SecurityException("Некорректный блок digests в APK");
                int certsLen = bb.getInt(cp);
                cp += 4;
                int cEnd = cp + certsLen;
                if (certsLen <= 4 || cEnd > sdEnd) throw new SecurityException("Отсутствуют сертификаты в APK");
                int cert0Len = bb.getInt(cp);
                cp += 4;
                if (cert0Len <= 0 || cp + cert0Len > cEnd) throw new SecurityException("Некорректный cert[0] в APK");

                md.reset();
                md.update(block, cp, cert0Len);
                byte[] d = md.digest();
                StringBuilder hex = new StringBuilder(64);
                for (byte b : d) hex.append(String.format(Locale.US, "%02x", b & 0xff));
                if (!expectedCertSha256.equalsIgnoreCase(hex.toString())) {
                    throw new SecurityException("Сертификат подписи APK не совпадает с доверенным");
                }
                Certificate cert = cf.generateCertificate(new ByteArrayInputStream(block, cp, cert0Len));
                if (!Arrays.equals(signerPubKey, cert.getPublicKey().getEncoded())) {
                    throw new SecurityException("Ключ подписанта APK не совпадает с cert[0]");
                }
                signerCount++;
                sp = signerEnd;
            }
            if (signerCount == 0) throw new SecurityException("Нет подписантов в блоке подписи APK");
        }
        if (v2Blocks != 1 || v3Blocks > 1) {
            throw new SecurityException("Недопустимая структура блоков подписи APK");
        }
    }

    private void streamInstallApk(AdbClient adb, String label, String url, String remotePath,
                                  String expectedPkg, String expectedCertSha256,
                                  String replacePkgOnMismatch, boolean huaweiWorkaround) throws Exception {
        appendLog("Скачивание " + label + "...");
        File tmpApk = new File(getCacheDir(), expectedPkg + ".apk");
        try {
            HttpURLConnection conn = openConn(url);
            int code = conn.getResponseCode();
            if (code != 200) {
                conn.disconnect();
                throw new IllegalStateException("HTTP " + code);
            }
            long total = conn.getContentLengthLong();
            if (total > MAX_APK_BYTES) {
                conn.disconnect();
                throw new IllegalStateException("Слишком большой APK");
            }
            try (InputStream in = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(tmpApk)) {
                byte[] buf = new byte[32768];
                byte[] magic = new byte[4];
                int magicRead = 0;
                long got = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (magicRead < 4) {
                        int take = Math.min(4 - magicRead, n);
                        System.arraycopy(buf, 0, magic, magicRead, take);
                        magicRead += take;
                        if (magicRead == 4 && (magic[0] != 0x50 || magic[1] != 0x4b || magic[2] != 0x03 || magic[3] != 0x04)) {
                            throw new IOException("Загруженный файл не является APK");
                        }
                    }
                    got += n;
                    if (got > MAX_APK_BYTES) throw new IOException("Превышен размер APK");
                    fos.write(buf, 0, n);
                }
                if (magicRead < 4) throw new IOException("Пустой ответ сервера");
                if (total > 0 && got != total) throw new IOException("Загрузка оборвалась (" + got + "/" + total + ")");
                fos.getFD().sync();
            } finally {
                conn.disconnect();
            }

            appendLog("Проверка подписи " + label + "...");
            verifyApkCert(tmpApk, expectedPkg, expectedCertSha256);

            appendLog("Передача " + label + " на часы...");
            boolean pushed = false;
            try (InputStream fin = new FileInputStream(tmpApk)) {
                adb.pushStream(remotePath, fin, tmpApk.length(), MAX_APK_BYTES, (loaded, tot) -> {
                    if (tot > 0) {
                        appendLog("Передача " + label + ": " + ((loaded * 100L) / tot) + "%");
                    } else {
                        appendLog(String.format(Locale.US, "Передача %s: %.1f МБ", label, loaded / (1024.0 * 1024.0)));
                    }
                });
                pushed = true;
            } finally {
                if (!pushed) {
                    try { adb.shell("rm -f '" + remotePath + "'"); } catch (Throwable ignored) {}
                }
            }

            appendLog("Установка " + label + "...");
            String cmd = huaweiWorkaround
                    ? ("trap 'pm enable com.android.packageinstaller >/dev/null 2>&1; rm -f " + remotePath + " >/dev/null 2>&1' EXIT HUP PIPE TERM; "
                        + "OUT=$(pm install -r '" + remotePath + "' 2>&1); "
                        + "case \"$OUT\" in *Success*) ;; *) "
                        + "pm disable-user --user 0 com.android.packageinstaller >/dev/null 2>&1; "
                        + "OUT=$(pm install -r '" + remotePath + "' 2>&1); "
                        + "pm enable com.android.packageinstaller >/dev/null 2>&1;; esac; "
                        + "echo \"$OUT\"")
                    : ("trap 'rm -f " + remotePath + " >/dev/null 2>&1' EXIT HUP PIPE TERM; pm install -r '" + remotePath + "' 2>&1");

            String out = adb.shell(cmd);
            if (replacePkgOnMismatch != null && out.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE")) {
                appendLog("Обновляем подпись " + label + " (карты Mir Pay не затрагиваются)...");
                adb.shell("pm uninstall '" + replacePkgOnMismatch + "'");
                try (InputStream fin2 = new FileInputStream(tmpApk)) {
                    adb.pushStream(remotePath, fin2, tmpApk.length(), MAX_APK_BYTES, null);
                }
                out = adb.shell(cmd);
            }
            if (!out.contains("Success")) {
                throw new IllegalStateException("Установка " + label + " не удалась: " + out);
            }
            appendLog("✓ " + label + " установлен!");
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmpApk.delete();
        }
    }

    private String[] fetchLatestWalletApk() throws Exception {
        // Primary: github.com/releases/latest redirect (avoids 60 req/hr API rate limit)
        try {
            URL u = new URL(GITHUB_LATEST_REDIRECT);
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", "MirPayWatchInstaller/2.3.0");
            int code = c.getResponseCode();
            String loc = c.getHeaderField("Location");
            c.disconnect();
            if ((code == 301 || code == 302 || code == 307 || code == 308) && loc != null) {
                int idx = loc.lastIndexOf("/releases/tag/");
                if (idx >= 0) {
                    String tag = loc.substring(idx + "/releases/tag/".length()).trim();
                    int q = tag.indexOf('?');
                    if (q >= 0) tag = tag.substring(0, q);
                    if (!tag.isEmpty() && tag.matches("[A-Za-z0-9._-]+")
                            && !".".equals(tag) && !"..".equals(tag) && !tag.contains("..")) {
                        String dl = "https://github.com/" + GITHUB_REPO + "/releases/download/" + tag + "/MirWalletHW3.apk";
                        return new String[] { dl, tag };
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        HttpURLConnection conn = openConn(GITHUB_LATEST_URL);
        int code = conn.getResponseCode();
        if (code != 200) {
            conn.disconnect();
            throw new IllegalStateException("GitHub HTTP " + code);
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            char[] buf = new char[4096];
            int n;
            while ((n = br.read(buf)) > 0 && sb.length() < 512 * 1024) {
                sb.append(buf, 0, n);
            }
        } finally {
            conn.disconnect();
        }
        JSONObject rel = new JSONObject(sb.toString());
        String tag = rel.optString("tag_name", "");
        JSONArray assets = rel.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                String u = a.optString("browser_download_url", "");
                if ("MirWalletHW3.apk".equals(a.optString("name")) && isAllowedRemoteUrl(u)) {
                    return new String[] { u, tag };
                }
            }
        }
        throw new IllegalStateException("MirWalletHW3.apk не найден в релизе GitHub");
    }

    private static boolean isAllowedRemoteUrl(String raw) {
        try {
            if (raw == null) return false;
            URL u = new URL(raw);
            if (!"https".equalsIgnoreCase(u.getProtocol())) return false;
            if (u.getUserInfo() != null) return false;
            int port = u.getPort();
            if (port != -1 && port != 443) return false;
            String host = u.getHost() != null ? u.getHost().toLowerCase(Locale.US) : "";
            String rawPath = u.getPath() != null ? u.getPath() : "";
            String lowPath = rawPath.toLowerCase(Locale.US);
            if (lowPath.contains("..") || lowPath.contains("\\")
                    || lowPath.contains("%2e") || lowPath.contains("%2f") || lowPath.contains("%5c")) {
                return false;
            }
            String path = u.toURI().normalize().getPath();
            if (path == null) path = "";
            if (host.equals("github.com")) return path.startsWith("/" + GITHUB_REPO + "/releases/");
            if (host.equals("api.github.com")) return path.startsWith("/repos/" + GITHUB_REPO + "/");
            return host.equals("objects.githubusercontent.com")
                    || host.equals("release-assets.githubusercontent.com")
                    || host.equals("usi3nwfnm7.a.trbcdn.net");
        } catch (Throwable t) {
            return false;
        }
    }

    private HttpURLConnection openConn(String urlStr) throws Exception {
        String cur = urlStr;
        for (int i = 0; i < 5; i++) {
            if (!isAllowedRemoteUrl(cur)) throw new SecurityException("Запрещённый URL: " + cur);
            URL parsed = new URL(cur);
            HttpURLConnection c = (HttpURLConnection) parsed.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(10000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "MirPayWatchInstaller/2.3.0");
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IllegalStateException("Redirect without Location");
                cur = new URL(parsed, loc).toString();
                continue;
            }
            return c;
        }
        throw new IllegalStateException("Too many redirects");
    }

    private void appendLog(String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        main.post(() -> {
            String cur = logView.getText().toString();
            logView.setText((cur.isEmpty() ? "" : cur + "\n") + "[" + ts + "] " + msg);
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        });
    }

    private TextView makeTab(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER_VERTICAL);
        tv.setLineSpacing(dp(2), 1f);
        tv.setPadding(dp(11), dp(11), dp(11), dp(11));
        return tv;
    }

    private CheckBox makeCheck(String text, boolean checked) {
        CheckBox cb = new CheckBox(this);
        cb.setText(text);
        cb.setTextColor(0xFFEEF3F8);
        cb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        cb.setChecked(checked);
        return cb;
    }

    private GradientDrawable roundRect(int fill, int stroke, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(radiusDp));
        gd.setStroke(dp(1), stroke);
        return gd;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
