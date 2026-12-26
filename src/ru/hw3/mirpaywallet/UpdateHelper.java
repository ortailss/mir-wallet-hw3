package ru.hw3.mirpaywallet;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.Inflater;

public final class UpdateHelper {
    public static final String GITHUB_REPO = "ortailss/mir-wallet-hw3";
    private static final String GITHUB_LATEST_URL =
            "https://api.github.com/repos/" + GITHUB_REPO + "/releases/latest";
    public static final String MIRPAY_OFFICIAL_APK_URL =
            "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay-latest.apk";
    private static final String SELF_APK_ASSET = "MirWalletHW3.apk";

    private static final long MAX_APK_BYTES = 200L * 1024L * 1024L;
    private static final int MAX_MANIFEST_INFLATE = 512 * 1024;
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);

    private static Handler mainHandler;

    private static Handler getMainHandler() {
        if (mainHandler == null) {
            mainHandler = new Handler(Looper.getMainLooper());
        }
        return mainHandler;
    }

    public interface Callback {
        void onProgress(String text);
        void onDone(String message);
    }

    public static final class RemoteApkInfo {
        public final String packageName;
        public final int versionCode;
        public final String versionName;

        public RemoteApkInfo(String packageName, int versionCode, String versionName) {
            this.packageName = packageName;
            this.versionCode = versionCode;
            this.versionName = versionName;
        }
    }

    public static boolean isBusy() {
        return BUSY.get();
    }

    public static PackageInfo getPackageInfo(Context ctx, String pkg) {
        try {
            return ctx.getPackageManager().getPackageInfo(pkg, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    public static String getInstalledVersion(Context ctx, String pkg) {
        PackageInfo pi = getPackageInfo(ctx, pkg);
        return (pi != null && pi.versionName != null) ? pi.versionName : null;
    }

    @SuppressWarnings("deprecation")
    public static long getInstalledVersionCode(PackageInfo pi) {
        if (pi == null) return -1L;
        if (Build.VERSION.SDK_INT >= 28) {
            return pi.getLongVersionCode();
        }
        return pi.versionCode;
    }

    public static void installOrUpdateMirPay(Context ctx, Callback cb) {
        if (!BUSY.compareAndSet(false, true)) {
            postDone(cb, "Загрузка уже выполняется...");
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        final PackageInfo localPi = getPackageInfo(appCtx, MirPayHelper.MIR_PAY_PKG);
        postProgress(cb, localPi == null ? "Поиск Mir Pay..." : "Проверка Mir Pay...");

        new Thread(() -> {
            try {
                RemoteApkInfo remote = null;
                try {
                    remote = fetchRemoteApkManifestInfo(MIRPAY_OFFICIAL_APK_URL);
                } catch (Throwable ignored) {
                }

                if (localPi != null) {
                    if (remote == null || !MirPayHelper.MIR_PAY_PKG.equals(remote.packageName)) {
                        postDone(cb, "Не удалось проверить версию Mir Pay");
                        return;
                    }
                    long localCode = getInstalledVersionCode(localPi);
                    if (remote.versionCode <= localCode) {
                        String v = localPi.versionName != null ? localPi.versionName : String.valueOf(localCode);
                        postDone(cb, "Mir Pay актуален (" + v + ")");
                        return;
                    }
                    postProgress(cb, "Обновление " + remote.versionName + "...");
                } else {
                    String verLabel = (remote != null && remote.versionName != null) ? (" " + remote.versionName) : "";
                    postProgress(cb, "Загрузка Mir Pay" + verLabel + "...");
                }

                downloadAndInstallApk(appCtx, MIRPAY_OFFICIAL_APK_URL, "Mir Pay", false, cb);
            } catch (Throwable t) {
                postDone(cb, "Ошибка Mir Pay: " + shortError(t));
            } finally {
                BUSY.set(false);
            }
        }).start();
    }

    public static void checkAndInstallSelfUpdate(Context ctx, Callback cb) {
        if (!BUSY.compareAndSet(false, true)) {
            postDone(cb, "Загрузка уже выполняется...");
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        final String current = getInstalledVersion(appCtx, appCtx.getPackageName());
        postProgress(cb, "Проверка GitHub...");

        new Thread(() -> {
            try {
                String jsonStr = httpGetString(GITHUB_LATEST_URL);
                JSONObject release = new JSONObject(jsonStr);
                String tag = release.optString("tag_name", "").trim();
                String latest = (tag.startsWith("v") || tag.startsWith("V")) ? tag.substring(1) : tag;

                String apkUrl = null;
                JSONArray assets = release.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.getJSONObject(i);
                        if (SELF_APK_ASSET.equals(a.optString("name", ""))) {
                            apkUrl = a.optString("browser_download_url", "");
                            break;
                        }
                    }
                }

                if (latest.isEmpty() || apkUrl == null || !isAllowedDownloadUrl(apkUrl)) {
                    postDone(cb, "На GitHub не найден релиз " + SELF_APK_ASSET);
                    return;
                }

                if (current != null && compareVersions(latest, current) <= 0) {
                    postDone(cb, "У вас последняя версия (" + current + ")");
                    return;
                }

                postProgress(cb, "Загрузка v" + latest + "...");
                downloadAndInstallApk(appCtx, apkUrl, "M-Кошелёк", true, cb);
            } catch (Throwable t) {
                String msg = t.getMessage();
                if (msg != null && msg.contains("404")) {
                    postDone(cb, "Релиз на GitHub ещё не опубликован");
                } else {
                    postDone(cb, "Ошибка обновления: " + shortError(t));
                }
            } finally {
                BUSY.set(false);
            }
        }).start();
    }

    private static boolean hasSystemInstallUi(Context ctx) {
        Intent i = new Intent("android.content.pm.action.CONFIRM_INSTALL");
        i.setPackage("com.android.packageinstaller");
        if (ctx.getPackageManager().resolveActivity(i, 0) != null) return true;
        Intent i2 = new Intent("android.content.pm.action.CONFIRM_INSTALL");
        return ctx.getPackageManager().resolveActivity(i2, 0) != null;
    }

    private static void downloadAndInstallApk(Context ctx, String apkUrl, String label, boolean isSelf, Callback cb) throws Exception {
        boolean useLocalAdb = LocalAdbClient.isLocalAdbAvailable();
        if (!useLocalAdb && !hasSystemInstallUi(ctx)) {
            postDone(cb, "Включите «Отладка по Wi-Fi» в «Для разработчиков» и нажмите снова");
            return;
        }

        if (useLocalAdb) {
            installViaLocalAdb(ctx, apkUrl, label, isSelf, cb);
            return;
        }

        HttpURLConnection conn = openConnection(apkUrl, null);
        int code = conn.getResponseCode();
        if (code != 200) {
            conn.disconnect();
            throw new IllegalStateException("HTTP " + code);
        }

        long total = conn.getContentLengthLong();
        if (total > MAX_APK_BYTES) {
            conn.disconnect();
            throw new IllegalStateException("Слишком большой файл");
        }
        PackageInstaller installer = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        if (total > 0) {
            params.setSize(total);
        }

        int sessionId = installer.createSession(params);
        PackageInstaller.Session session = installer.openSession(sessionId);
        try (InputStream in = conn.getInputStream();
             OutputStream out = session.openWrite("update.apk", 0, total > 0 ? total : -1)) {
            byte[] buf = new byte[32768];
            long readTotal = 0;
            long lastReport = 0;
            boolean checkedMagic = false;
            int n;
            while ((n = in.read(buf)) > 0) {
                if (!checkedMagic) {
                    if (n < 4 || buf[0] != 0x50 || buf[1] != 0x4b || buf[2] != 0x03 || buf[3] != 0x04) {
                        throw new IOException("Загруженный файл не является APK");
                    }
                    checkedMagic = true;
                }
                readTotal += n;
                if (readTotal > MAX_APK_BYTES) {
                    throw new IOException("Превышен лимит размера APK");
                }
                out.write(buf, 0, n);
                if (readTotal - lastReport >= 512 * 1024 || (total > 0 && readTotal == total)) {
                    lastReport = readTotal;
                    postProgress(cb, formatProgress(label, readTotal, total));
                }
            }
            session.fsync(out);
        } catch (Throwable t) {
            try {
                session.abandon();
            } catch (Throwable ignored) {
            }
            conn.disconnect();
            throw t;
        }
        conn.disconnect();

        Intent receiverIntent = new Intent(ctx, InstallResultReceiver.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 31) {
            flags |= 0x02000000; // PendingIntent.FLAG_MUTABLE
        }
        PendingIntent pi = PendingIntent.getBroadcast(ctx, sessionId, receiverIntent, flags);
        session.commit(pi.getIntentSender());
        session.close();

        postDone(cb, "Подтвердите установку " + label);
    }

    private static void installViaLocalAdb(Context ctx, String apkUrl, String label, boolean isSelf, Callback cb) throws Exception {
        postProgress(cb, "Подключение к ADB часов...");
        try (LocalAdbClient adb = LocalAdbClient.connectLocal(ctx, text -> postProgress(cb, text))) {
            HttpURLConnection conn = openConnection(apkUrl, null);
            int code = conn.getResponseCode();
            if (code != 200) {
                conn.disconnect();
                throw new IllegalStateException("HTTP " + code);
            }
            long total = conn.getContentLengthLong();
            String remotePath = isSelf ? "/data/local/tmp/mwallet_upd.apk" : "/data/local/tmp/mirpay_upd.apk";
            try (InputStream in = conn.getInputStream()) {
                adb.pushStream(remotePath, in, total, MAX_APK_BYTES,
                        (loaded, tot) -> postProgress(cb, formatProgress(label, loaded, tot)));
            } finally {
                conn.disconnect();
            }

            postProgress(cb, "Установка " + label + "...");
            if (isSelf) {
                // Ignore HUP/PIPE/TERM BEFORE pm starts so:
                // 1) if pm install fails, our app stays alive and shows the exact error;
                // 2) when pm install succeeds and Android stops the old process, sh & pm
                //    inherit SIG_IGN and cleanly finish cleanup + relaunch the new version.
                String cmd = "trap '' HUP PIPE TERM; "
                        + "OUT=$(pm install -r '" + remotePath + "' 2>&1); "
                        + "case \"$OUT\" in *Success*) ;; *) "
                        + "pm disable-user --user 0 com.android.packageinstaller >/dev/null 2>&1; "
                        + "OUT=$(pm install -r '" + remotePath + "' 2>&1); "
                        + "pm enable com.android.packageinstaller >/dev/null 2>&1;; esac; "
                        + "rm -f '" + remotePath + "' >/dev/null 2>&1; "
                        + "case \"$OUT\" in *Success*) "
                        + "(sleep 1; am start -n ru.hw3.mirpaywallet/.MainActivity) </dev/null >/dev/null 2>&1 & "
                        + "echo Success;; *) echo \"$OUT\";; esac";
                String out;
                try {
                    out = adb.shell(cmd);
                } catch (IOException e) {
                    // Expected if Android stopped our old process right as pm install committed
                    postDone(cb, "Обновление установлено! Перезапуск...");
                    return;
                }
                if (out == null || !out.contains("Success")) {
                    throw new IllegalStateException((out == null || out.isEmpty())
                            ? "Не удалось установить обновление" : out);
                }
                postDone(cb, "Обновление установлено! После перезапуска выключите «Отладку по Wi-Fi».");
            } else {
                String out = adb.shell("pm install -r '" + remotePath + "'");
                if (!out.contains("Success")) {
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
                    throw new IllegalStateException(out);
                }
                postDone(cb, label + " обновлён! Не забудьте выключить «Отладку по Wi-Fi».");
            }
        }
    }

    private static String formatProgress(String label, long loaded, long total) {
        if (total > 0) {
            int pct = (int) Math.min(100L, (loaded * 100L) / total);
            return label + ": " + pct + "%";
        }
        return label + ": " + String.format(Locale.US, "%.1f МБ", loaded / (1024.0 * 1024.0));
    }

    private static RemoteApkInfo fetchRemoteApkManifestInfo(String apkUrl) throws Exception {
        HttpURLConnection conn = openConnection(apkUrl, "bytes=0-49151");
        int code = conn.getResponseCode();
        if (code != 206 && code != 200) {
            conn.disconnect();
            throw new IllegalStateException("HTTP " + code);
        }
        byte[] data;
        try (InputStream in = conn.getInputStream()) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream(49152);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0 && baos.size() < 65536) {
                baos.write(buf, 0, n);
            }
            data = baos.toByteArray();
        } finally {
            conn.disconnect();
        }

        ByteBuffer bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int pos = 0;
        for (int tries = 0; tries < 8 && pos + 30 <= data.length; tries++) {
            int sig = bb.getInt(pos);
            if (sig != 0x04034b50) break;
            int comp = bb.getShort(pos + 8) & 0xffff;
            int csz = bb.getInt(pos + 18);
            int nlen = bb.getShort(pos + 26) & 0xffff;
            int elen = bb.getShort(pos + 28) & 0xffff;
            int nameStart = pos + 30;
            int dataStart = nameStart + nlen + elen;
            if (nameStart + nlen > data.length) break;
            String name = new String(data, nameStart, nlen, StandardCharsets.UTF_8);
            if ("AndroidManifest.xml".equals(name)) {
                if (csz <= 0 || dataStart + csz > data.length) {
                    return null;
                }
                byte[] manifestBytes = (comp == 8)
                        ? inflateRaw(data, dataStart, csz)
                        : slice(data, dataStart, csz);
                return parseManifestHeader(manifestBytes);
            }
            if (csz <= 0) break;
            pos = dataStart + csz;
        }
        return null;
    }

    private static byte[] slice(byte[] src, int off, int len) {
        byte[] out = new byte[len];
        System.arraycopy(src, off, out, 0, len);
        return out;
    }

    private static byte[] inflateRaw(byte[] src, int off, int len) throws Exception {
        Inflater inflater = new Inflater(true);
        try {
            inflater.setInput(src, off, len);
            ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.min(MAX_MANIFEST_INFLATE, len * 4));
            byte[] buf = new byte[8192];
            while (!inflater.finished()) {
                int count = inflater.inflate(buf);
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break;
                } else {
                    if (baos.size() + count > MAX_MANIFEST_INFLATE) {
                        throw new IOException("Manifest exceeds max size");
                    }
                    baos.write(buf, 0, count);
                }
            }
            return baos.toByteArray();
        } finally {
            inflater.end();
        }
    }

    private static RemoteApkInfo parseManifestHeader(byte[] buf) {
        if (buf == null || buf.length < 8) return null;
        ByteBuffer bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
        int hdrSize = bb.getShort(2) & 0xffff;
        int pos = hdrSize;
        String[] strings = null;

        while (pos >= 0 && pos + 8 <= buf.length) {
            int ctype = bb.getShort(pos) & 0xffff;
            int chdr = bb.getShort(pos + 2) & 0xffff;
            int csize = bb.getInt(pos + 4);
            if (csize <= 8 || chdr < 8 || pos + csize > buf.length) break;

            if (ctype == 0x0001 && pos + 24 <= buf.length) {
                int scount = bb.getInt(pos + 8);
                int flags = bb.getInt(pos + 16);
                int soff = bb.getInt(pos + 20);
                if (scount < 0 || scount > 20000 || pos + chdr + scount * 4L > buf.length) break;
                boolean utf8 = (flags & 0x100) != 0;
                strings = new String[scount];
                int sbase = pos + soff;
                for (int i = 0; i < scount; i++) {
                    int off = bb.getInt(pos + chdr + i * 4);
                    int p = sbase + off;
                    if (p < 0 || p + 2 >= buf.length) continue;
                    if (utf8) {
                        int clen = buf[p++] & 0xff;
                        if ((clen & 0x80) != 0 && p < buf.length) p++;
                        if (p >= buf.length) continue;
                        int blen = buf[p++] & 0xff;
                        if ((blen & 0x80) != 0 && p < buf.length) {
                            blen = ((blen & 0x7f) << 8) | (buf[p++] & 0xff);
                        }
                        if (blen >= 0 && p + blen <= buf.length) {
                            strings[i] = new String(buf, p, blen, StandardCharsets.UTF_8);
                        }
                    } else {
                        int clen = bb.getShort(p) & 0xffff;
                        p += 2;
                        if ((clen & 0x8000) != 0 && p + 2 <= buf.length) {
                            clen = ((clen & 0x7fff) << 16) | (bb.getShort(p) & 0xffff);
                            p += 2;
                        }
                        int blen = clen * 2;
                        if (blen >= 0 && p + blen <= buf.length) {
                            strings[i] = new String(buf, p, blen, StandardCharsets.UTF_16LE);
                        }
                    }
                }
            } else if (ctype == 0x0102 && strings != null && pos + 32 <= buf.length) {
                int nameIdx = bb.getInt(pos + 20);
                int attrStart = bb.getShort(pos + 24) & 0xffff;
                int attrSize = bb.getShort(pos + 26) & 0xffff;
                int attrCnt = bb.getShort(pos + 28) & 0xffff;
                if (attrSize < 20 || attrCnt < 0 || attrCnt > 200) break;
                if (nameIdx >= 0 && nameIdx < strings.length && "manifest".equals(strings[nameIdx])) {
                    String pkg = null;
                    int verCode = -1;
                    String verName = null;
                    int ap = pos + chdr + attrStart;
                    for (int i = 0; i < attrCnt && ap + 20 <= buf.length; i++) {
                        int anameIdx = bb.getInt(ap + 4);
                        int atype = buf[ap + 15] & 0xff;
                        int adata = bb.getInt(ap + 16);
                        ap += attrSize;
                        if (anameIdx < 0 || anameIdx >= strings.length) continue;
                        String k = strings[anameIdx];
                        if ("package".equals(k) && atype == 0x03 && adata >= 0 && adata < strings.length) {
                            pkg = strings[adata];
                        } else if ("versionName".equals(k) && atype == 0x03 && adata >= 0 && adata < strings.length) {
                            verName = strings[adata];
                        } else if ("versionCode".equals(k) && (atype == 0x10 || atype == 0x11)) {
                            verCode = adata;
                        }
                    }
                    return new RemoteApkInfo(pkg, verCode, verName != null ? verName : String.valueOf(verCode));
                }
            }
            pos += csize;
        }
        return null;
    }

    public static int compareVersions(String v1, String v2) {
        String[] a = v1.replaceAll("[^0-9.]", "").split("\\.");
        String[] b = v2.replaceAll("[^0-9.]", "").split("\\.");
        int len = Math.max(a.length, b.length);
        for (int i = 0; i < len; i++) {
            int n1 = (i < a.length && !a[i].isEmpty()) ? safeInt(a[i]) : 0;
            int n2 = (i < b.length && !b[i].isEmpty()) ? safeInt(b[i]) : 0;
            if (n1 != n2) return Integer.compare(n1, n2);
        }
        return 0;
    }

    private static int safeInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static boolean isAllowedDownloadUrl(String urlStr) {
        try {
            URL u = new URL(urlStr);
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

    private static HttpURLConnection openConnection(String urlStr, String rangeHeader) throws Exception {
        String current = urlStr;
        for (int hops = 0; hops < 5; hops++) {
            if (!isAllowedDownloadUrl(current)) {
                throw new SecurityException("Запрещённый адрес загрузки: " + current);
            }
            URL parsed = new URL(current);
            HttpURLConnection conn = (HttpURLConnection) parsed.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(25000);
            conn.setRequestProperty("User-Agent", "MirWalletHW3/1.5.1 (Android 10)");
            if (rangeHeader != null) {
                conn.setRequestProperty("Range", rangeHeader);
            }
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null) throw new IllegalStateException("Redirect without Location");
                current = new URL(parsed, loc).toString();
                continue;
            }
            return conn;
        }
        throw new IllegalStateException("Too many redirects");
    }

    private static String httpGetString(String urlStr) throws Exception {
        HttpURLConnection conn = openConnection(urlStr, null);
        int code = conn.getResponseCode();
        if (code != 200) {
            conn.disconnect();
            throw new IllegalStateException("HTTP " + code);
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            char[] buf = new char[4096];
            int n;
            while ((n = br.read(buf)) > 0 && sb.length() < 512 * 1024) {
                sb.append(buf, 0, n);
            }
        } finally {
            conn.disconnect();
        }
        return sb.toString();
    }

    private static String shortError(Throwable t) {
        String msg = t.getMessage();
        return (msg != null && !msg.isEmpty()) ? msg : t.getClass().getSimpleName();
    }

    private static void postProgress(Callback cb, String text) {
        getMainHandler().post(() -> cb.onProgress(text));
    }

    private static void postDone(Callback cb, String msg) {
        getMainHandler().post(() -> cb.onDone(msg));
    }
}
