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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class MainActivity extends Activity {
    private static final String GITHUB_LATEST_URL =
            "https://api.github.com/repos/ortailss/mir-wallet-hw3/releases/latest";
    private static final String MIRPAY_PHONE_URL =
            "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay-latest.apk";
    private static final String MIRPAY_WEAR_URL =
            "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay.watch-latest.apk";
    private static final long MAX_APK_BYTES = 200L * 1024L * 1024L;
    private static final Pattern HCE_PATTERN = Pattern.compile("ru\\.nspk\\.mirpay/[A-Za-z0-9._$]+");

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
        chkMirWear = makeCheck("Установить Mir Pay для часов (ru.nspk.mirpay.wear)", true);
        chkBattery = makeCheck("Применить фикс батареи (RUN_ANY_IN_BACKGROUND)", true);
        optsWear.addView(chkMirWear);
        optsWear.addView(chkBattery);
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
                if (found.isEmpty()) {
                    appendLog("Часы не найдены. Проверьте «Отладку по Wi-Fi» или введите IP вручную.");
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
        if (running) return;
        final String addr = addrInput.getText().toString().trim();
        try {
            AdbClient.parsePrivateTarget(addr);
        } catch (IllegalArgumentException e) {
            appendLog("Ошибка адреса: " + e.getMessage());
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
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        logView.setText("");
        appendLog("Подключение к " + addr + "...");

        new Thread(() -> {
            try (AdbClient adb = AdbClient.connect(getApplicationContext(), addr, this::appendLog)) {
                String model = adb.shell("getprop ro.product.model");
                String sdk = adb.shell("getprop ro.build.version.sdk");
                appendLog("Подключено! Модель: " + model + " (SDK " + sdk + ")");

                if (isWear) {
                    if (doMir) {
                        streamInstallApk(adb, "Mir Pay для часов", MIRPAY_WEAR_URL, "/data/local/tmp/mirpay_wear.apk", false);
                    }
                    if (doBat) {
                        adb.shell("cmd appops set ru.nspk.mirpay.wear RUN_ANY_IN_BACKGROUND ignore");
                        appendLog("✓ Фикс батареи применён");
                    }
                    appendLog("ГОТОВО! Откройте Mir Pay на часах и выключите «Отладку по Wi-Fi».");
                } else {
                    if (doWallet) {
                        String[] info = fetchLatestWalletApk();
                        streamInstallApk(adb, "M-Кошелёк " + info[1], info[0], "/data/local/tmp/mirwallet.apk", true);
                    }
                    if (doMir) {
                        streamInstallApk(adb, "Mir Pay (НСПК)", MIRPAY_PHONE_URL, "/data/local/tmp/mirpay.apk", true);
                    }
                    if (doPerms) {
                        appendLog("Выдача прав DPI, NFC, обновлений и отключение камеры Mir Pay...");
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
                        for (String c : cmds) {
                            String r = adb.shell(c);
                            if (r.contains("Exception")) appendLog("Предупреждение: " + r);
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
                    appendLog("ГОТОВО! Откройте «M-Кошелёк» на часах и добавьте карту.");
                    appendLog("Для безопасности после настройки выключите «Отладку по Wi-Fi» на часах.");
                }
            } catch (Throwable t) {
                appendLog("ОШИБКА: " + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
            } finally {
                main.post(() -> {
                    running = false;
                    btnRun.setAlpha(1f);
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                });
            }
        }).start();
    }

    private void streamInstallApk(AdbClient adb, String label, String url, String remotePath, boolean huaweiWorkaround) throws Exception {
        appendLog("Скачивание и передача " + label + " на часы...");
        HttpURLConnection conn = openConn(url);
        int code = conn.getResponseCode();
        if (code != 200) {
            conn.disconnect();
            throw new IllegalStateException("HTTP " + code);
        }
        long total = conn.getContentLengthLong();
        try (InputStream in = conn.getInputStream()) {
            adb.pushStream(remotePath, in, total, MAX_APK_BYTES, (loaded, tot) -> {
                if (tot > 0) {
                    appendLog("Передача " + label + ": " + ((loaded * 100L) / tot) + "%");
                } else {
                    appendLog(String.format(Locale.US, "Передача %s: %.1f МБ", label, loaded / (1024.0 * 1024.0)));
                }
            });
        } finally {
            conn.disconnect();
        }
        appendLog("Установка " + label + "...");
        String out = adb.shell("pm install -r '" + remotePath + "'");
        if (huaweiWorkaround && !out.contains("Success")) {
            appendLog("Обход блокировки packageinstaller...");
            try {
                adb.shell("pm disable-user --user 0 com.android.packageinstaller");
                out = adb.shell("pm install -r '" + remotePath + "'");
            } finally {
                try {
                    adb.shell("pm enable com.android.packageinstaller");
                } catch (Throwable ignored) {
                }
            }
        }
        adb.shell("rm -f '" + remotePath + "'");
        if (!out.contains("Success")) {
            throw new IllegalStateException("Установка " + label + " не удалась: " + out);
        }
        appendLog("✓ " + label + " установлен!");
    }

    private String[] fetchLatestWalletApk() throws Exception {
        HttpURLConnection conn = openConn(GITHUB_LATEST_URL);
        if (conn.getResponseCode() != 200) {
            int c = conn.getResponseCode();
            conn.disconnect();
            throw new IllegalStateException("GitHub HTTP " + c);
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null && sb.length() < 512 * 1024) sb.append(line);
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
            URL u = new URL(raw);
            if (!"https".equalsIgnoreCase(u.getProtocol())) return false;
            String host = u.getHost() != null ? u.getHost().toLowerCase(Locale.US) : "";
            return host.equals("api.github.com")
                    || host.equals("github.com")
                    || host.equals("objects.githubusercontent.com")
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
            c.setRequestProperty("User-Agent", "MirPayWatchInstaller/1.5");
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
