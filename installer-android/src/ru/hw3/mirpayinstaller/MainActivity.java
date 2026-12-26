package ru.hw3.mirpayinstaller;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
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

public final class MainActivity extends Activity {
    private static final String GITHUB_LATEST_URL =
            "https://api.github.com/repos/ortailss/mir-wallet-hw3/releases/latest";
    private static final String MIRPAY_PHONE_URL =
            "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay-latest.apk";
    private static final String MIRPAY_WEAR_URL =
            "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay.watch-latest.apk";

    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences sp;

    private boolean wearMode = false;
    private boolean running = false;
    private boolean scanning = false;

    private TextView tabHuawei;
    private TextView tabWear;
    private EditText addrInput;
    private TextView btnScan;
    private LinearLayout optsHuawei;
    private LinearLayout optsWear;
    private CheckBox chkWallet;
    private CheckBox chkMirPhone;
    private CheckBox chkPerms;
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
        title.setText("Mir Pay Watch Installer");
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

        // Mode tabs
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabHuawei = makeTab("Huawei Watch 3 / 4\nHarmonyOS");
        tabWear = makeTab("Wear OS\nSamsung / Xiaomi");
        tabHuawei.setOnClickListener(v -> setMode(false));
        tabWear.setOnClickListener(v -> setMode(true));
        LinearLayout.LayoutParams t1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        t1.rightMargin = dp(6);
        LinearLayout.LayoutParams t2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        t2.leftMargin = dp(6);
        tabs.addView(tabHuawei, t1);
        tabs.addView(tabWear, t2);
        root.addView(tabs);

        // IP input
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

        // Huawei options
        optsHuawei = new LinearLayout(this);
        optsHuawei.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams optLp = matchWrap();
        optLp.topMargin = dp(12);
        optsHuawei.setLayoutParams(optLp);
        chkWallet = makeCheck("Установить M-Кошелёк (последний релиз GitHub)", true);
        chkMirPhone = makeCheck("Установить официальный Mir Pay (CDN НСПК)", true);
        chkPerms = makeCheck("Выдать права DPI/NFC/обновлений + запретить камеру", true);
        optsHuawei.addView(chkWallet);
        optsHuawei.addView(chkMirPhone);
        optsHuawei.addView(chkPerms);
        root.addView(optsHuawei);

        // Wear OS options
        optsWear = new LinearLayout(this);
        optsWear.setOrientation(LinearLayout.VERTICAL);
        optsWear.setLayoutParams(optLp);
        chkMirWear = makeCheck("Установить Mir Pay Watch (ru.nspk.mirpay.wear)", true);
        chkBattery = makeCheck("Применить 4PDA-фикс батареи (RUN_ANY_IN_BACKGROUND)", true);
        optsWear.addView(chkMirWear);
        optsWear.addView(chkBattery);
        root.addView(optsWear);

        // Run button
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

        // Log console
        logScroll = new ScrollView(this);
        logScroll.setBackground(roundRect(0xFF090D12, 0xFF232D3B, 12));
        logScroll.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(230));
        logLp.topMargin = dp(16);
        logScroll.setLayoutParams(logLp);

        logView = new TextView(this);
        logView.setText("Подключите часы к той же Wi-Fi сети, включите Отладку по Wi-Fi и введите IP часов.");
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
        addrInput.setHint(wear ? "192.168.1.42:37891" : "192.168.1.42:5555");
    }

    private void scanWatches() {
        if (scanning || running) return;
        scanning = true;
        btnScan.setText("Поиск...");
        btnScan.setAlpha(0.6f);
        appendLog("Ищем часы с «Отладкой по Wi-Fi» в локальной сети...");

        new Thread(() -> {
            List<String> found = Collections.synchronizedList(new ArrayList<>());
            try {
                Set<String> prefixes = getLocalSubnets();
                if (prefixes.isEmpty()) {
                    appendLog("Не найдена активная Wi-Fi / точка доступа сеть.");
                } else {
                    ExecutorService pool = Executors.newFixedThreadPool(48);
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
            }

            main.post(() -> {
                scanning = false;
                btnScan.setText("🔍 Найти");
                btnScan.setAlpha(1f);
                if (found.isEmpty()) {
                    appendLog("Часы не найдены. Проверьте, что включена «Отладка по Wi-Fi» и часы в одной сети, или введите IP вручную.");
                } else {
                    String first = found.get(0);
                    addrInput.setText(first);
                    sp.edit().putString("last_addr", first).apply();
                    appendLog("✓ Найдены часы: " + found + ". Адрес подставлен!");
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
            int n = s.getInputStream().read(resp);
            if (n == 4) {
                String tag = new String(resp, StandardCharsets.US_ASCII);
                return "CNXN".equals(tag) || "AUTH".equals(tag);
            }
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
                if (name.startsWith("tun") || name.startsWith("wg") || name.startsWith("ppp") || name.startsWith("rmnet") || name.startsWith("ccmni")) continue;
                boolean isWifiOrAp = name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan") || name.startsWith("softap");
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
        if (running) return;
        final String addr = addrInput.getText().toString().trim();
        if (addr.isEmpty()) {
            appendLog("Введите IP-адрес часов!");
            return;
        }
        sp.edit().putString("last_addr", addr).apply();

        final boolean isWear = wearMode;
        final boolean doWallet = chkWallet.isChecked();
        final boolean doMir = isWear ? chkMirWear.isChecked() : chkMirPhone.isChecked();
        final boolean doPerms = chkPerms.isChecked();
        final boolean doBat = chkBattery.isChecked();

        running = true;
        btnRun.setAlpha(0.5f);
        logView.setText("");
        appendLog("Подключение к " + addr + "...");

        new Thread(() -> {
            try (AdbClient adb = AdbClient.connect(this, addr, this::appendLog)) {
                String model = adb.shell("getprop ro.product.model");
                String sdk = adb.shell("getprop ro.build.version.sdk");
                appendLog("Подключено! Модель: " + model + " (SDK " + sdk + ")");

                if (isWear) {
                    if (doMir) {
                        installApk(adb, "Mir Pay Watch", MIRPAY_WEAR_URL, "/data/local/tmp/mirpay_wear.apk", false);
                    }
                    if (doBat) {
                        adb.shell("cmd appops set ru.nspk.mirpay.wear RUN_ANY_IN_BACKGROUND ignore");
                        appendLog("✓ Фикс батареи применён");
                    }
                    appendLog("ГОТОВО! Откройте Mir Pay на часах.");
                } else {
                    if (doWallet) {
                        String[] info = fetchLatestWalletApk();
                        installApk(adb, "M-Кошелёк " + info[1], info[0], "/data/local/tmp/mirwallet.apk", true);
                    }
                    if (doMir) {
                        installApk(adb, "Mir Pay (НСПК)", MIRPAY_PHONE_URL, "/data/local/tmp/mirpay.apk", true);
                    }
                    if (doPerms) {
                        appendLog("Выдача прав DPI, NFC, автообновления и отключение камеры Mir Pay...");
                        String[] cmds = {
                            "pm enable com.android.packageinstaller",
                            "pm enable com.huawei.hwid",
                            "pm grant ru.hw3.mirpaywallet android.permission.WRITE_SECURE_SETTINGS",
                            "settings put global hidden_api_policy 1",
                            "appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow",
                            "dumpsys deviceidle whitelist +ru.nspk.mirpay",
                            "pm revoke ru.nspk.mirpay android.permission.CAMERA",
                            "appops set ru.nspk.mirpay CAMERA deny"
                        };
                        for (String c : cmds) adb.shell(c);

                        String hce = adb.shell("dumpsys nfc | grep -oE 'ru\\.nspk\\.mirpay/[^ }]+' | head -n 1");
                        if (hce != null && !hce.isEmpty()) {
                            adb.shell("settings put secure nfc_payment_default_component " + hce);
                            adb.shell("settings put secure nfc_payment_foreground 0");
                            appendLog("✓ Основной NFC назначен: " + hce);
                        }
                    }
                    appendLog("ГОТОВО! Откройте «M-Кошелёк» на часах и добавьте карту.");
                }
            } catch (Throwable t) {
                appendLog("ОШИБКА: " + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
            } finally {
                main.post(() -> {
                    running = false;
                    btnRun.setAlpha(1f);
                });
            }
        }).start();
    }

    private void installApk(AdbClient adb, String label, String url, String remotePath, boolean huaweiWorkaround) throws Exception {
        appendLog("Скачивание " + label + "...");
        byte[] apk = downloadBytes(url, pct -> appendLog("Скачивание " + label + ": " + pct + "%"));
        appendLog("Отправка " + label + " на часы (" + (apk.length / 1024) + " КБ)...");
        adb.push(remotePath, apk, pct -> {
            if (pct % 25 == 0 || pct == 100) {
                appendLog("Передача на часы (" + label + "): " + pct + "%");
            }
        });
        appendLog("Установка " + label + "...");
        String out = adb.shell("pm install -r -t " + remotePath);
        if (huaweiWorkaround && !out.contains("Success")) {
            appendLog("Обход блокировки packageinstaller...");
            adb.shell("pm disable-user --user 0 com.android.packageinstaller");
            out = adb.shell("pm install -r -t " + remotePath);
            adb.shell("pm enable com.android.packageinstaller");
        }
        adb.shell("rm -f " + remotePath);
        if (!out.contains("Success")) {
            throw new IllegalStateException("Установка " + label + " не удалась: " + out);
        }
        appendLog("✓ " + label + " установлен!");
    }

    private String[] fetchLatestWalletApk() throws Exception {
        HttpURLConnection conn = openConn(GITHUB_LATEST_URL);
        if (conn.getResponseCode() != 200) throw new IllegalStateException("GitHub HTTP " + conn.getResponseCode());
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
        } finally {
            conn.disconnect();
        }
        JSONObject rel = new JSONObject(sb.toString());
        String tag = rel.optString("tag_name", "");
        JSONArray assets = rel.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                if ("MirWalletHW3.apk".equals(a.optString("name"))) {
                    return new String[] { a.getString("browser_download_url"), tag };
                }
            }
        }
        throw new IllegalStateException("MirWalletHW3.apk не найден в релизе GitHub");
    }

    private byte[] downloadBytes(String url, AdbClient.ProgressSink progress) throws Exception {
        HttpURLConnection conn = openConn(url);
        if (conn.getResponseCode() != 200) {
            int code = conn.getResponseCode();
            conn.disconnect();
            throw new IllegalStateException("HTTP " + code);
        }
        long total = conn.getContentLengthLong();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (InputStream in = conn.getInputStream()) {
            byte[] buf = new byte[32768];
            long read = 0;
            int lastPct = -1;
            int n;
            while ((n = in.read(buf)) > 0) {
                baos.write(buf, 0, n);
                read += n;
                if (progress != null && total > 0) {
                    int pct = (int) ((read * 100L) / total);
                    if (pct != lastPct && (pct % 20 == 0 || pct == 100)) {
                        lastPct = pct;
                        progress.onProgress(pct);
                    }
                }
            }
        } finally {
            conn.disconnect();
        }
        return baos.toByteArray();
    }

    private HttpURLConnection openConn(String urlStr) throws Exception {
        String cur = urlStr;
        for (int i = 0; i < 5; i++) {
            HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(10000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "MirPayWatchInstaller/1.2");
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IllegalStateException("Redirect without Location");
                cur = loc;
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
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(12), dp(12), dp(12), dp(12));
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
