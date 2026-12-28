package ru.hw3.mirpaywallet;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.Inflater;

public final class UpdateHelper {
    public static final String GITHUB_REPO = "ortailss/mir-wallet-hw3";
    private static final String GITHUB_LATEST_REDIRECT =
            "https://github.com/" + GITHUB_REPO + "/releases/latest";
    private static final String GITHUB_LATEST_API =
            "https://api.github.com/repos/" + GITHUB_REPO + "/releases/latest";
    public static final String MIRPAY_OFFICIAL_APK_URL =
            "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay-latest.apk";
    public static final String MIRPAY_WEAR_APK_URL =
            "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay.watch-latest.apk";
    private static final String SELF_APK_ASSET = "MirWalletHW3.apk";

    // Pinned SHA-256 signing certificate fingerprints (lowercase hex)
    private static final String PIN_MIRPAY_CERT_SHA256 =
            "4ead9f31ba0a2e8d42143cae06b558788bd4d6299504f84885a550886fb3fed2";
    private static final String PIN_WALLET_CERT_SHA256 =
            "4b8b35adbd948a1ea6ac716cc48c142dbe19ab980cf6aaa69f3f9e46093c6aec";

    private static final long MAX_APK_BYTES = 200L * 1024L * 1024L;
    private static final int MAX_MANIFEST_INFLATE = 512 * 1024;
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);

    private static volatile String activeKind = null; // "mir" or "self"
    private static volatile String activeProgress = null;
    private static volatile ProgressListener activeListener = null;
    private static volatile Context lastAppCtx = null;

    private static Handler mainHandler;

    private static Handler getMainHandler() {
        if (mainHandler == null) {
            mainHandler = new Handler(Looper.getMainLooper());
        }
        return mainHandler;
    }

    public interface ProgressListener {
        void onUpdateProgress(String kind, String text);
        void onUpdateDone(String kind, String message);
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

    public static String getActiveKind() {
        return activeKind;
    }

    public static String getActiveProgress() {
        return activeProgress;
    }

    public static void setListener(ProgressListener listener) {
        activeListener = listener;
        String k = activeKind;
        String p = activeProgress;
        if (listener != null && k != null && p != null) {
            listener.onUpdateProgress(k, p);
        }
    }

    public static void clearListener(ProgressListener listener) {
        if (activeListener == listener) {
            activeListener = null;
        }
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

    public static void installOrUpdateMirPay(Context ctx) {
        if (!BUSY.compareAndSet(false, true)) {
            postDone("mir", "Загрузка уже выполняется...");
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        lastAppCtx = appCtx;
        final boolean isWear = MirPayHelper.isWearOs(appCtx);
        final String mirPkg = MirPayHelper.getMirPayPkg(appCtx);
        final String mirUrl = isWear ? MIRPAY_WEAR_APK_URL : MIRPAY_OFFICIAL_APK_URL;
        final String mirLabel = isWear ? "Mir Pay Watch" : "Mir Pay";
        final PackageInfo localPi = getPackageInfo(appCtx, mirPkg);
        activeKind = "mir";
        postProgress("mir", localPi == null ? ("Поиск " + mirLabel + "...") : ("Проверка " + mirLabel + "..."));

        new Thread(() -> {
            PowerManager.WakeLock wl = acquireWakeLock(appCtx);
            try {
                RemoteApkInfo remote = null;
                try {
                    remote = fetchRemoteApkManifestInfo(mirUrl);
                } catch (Throwable ignored) {
                }

                long localCode = getInstalledVersionCode(localPi);
                if (localPi != null && remote != null && mirPkg.equals(remote.packageName)) {
                    if (remote.versionCode <= localCode) {
                        String v = localPi.versionName != null ? localPi.versionName : String.valueOf(localCode);
                        postDone("mir", mirLabel + " актуален (" + v + ")");
                        return;
                    }
                    postProgress("mir", "Обновление " + remote.versionName + "...");
                } else {
                    String verLabel = (remote != null && remote.versionName != null) ? (" " + remote.versionName) : "";
                    postProgress("mir", "Загрузка " + mirLabel + verLabel + "...");
                }

                downloadVerifyAndInstall(
                        appCtx,
                        mirUrl,
                        mirLabel,
                        "mir",
                        mirPkg,
                        PIN_MIRPAY_CERT_SHA256,
                        localCode > 0 ? localCode : 1L,
                        false);
            } catch (Throwable t) {
                postDone("mir", "Ошибка " + mirLabel + ": " + shortError(t));
            } finally {
                releaseWakeLock(wl);
                activeKind = null;
                activeProgress = null;
                BUSY.set(false);
            }
        }).start();
    }

    public static void checkAndInstallSelfUpdate(Context ctx) {
        if (!BUSY.compareAndSet(false, true)) {
            postDone("self", "Загрузка уже выполняется...");
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        lastAppCtx = appCtx;
        final PackageInfo localPi = getPackageInfo(appCtx, appCtx.getPackageName());
        final String current = (localPi != null && localPi.versionName != null) ? localPi.versionName : null;
        final long localCode = getInstalledVersionCode(localPi);
        activeKind = "self";
        postProgress("self", "Проверка GitHub...");

        new Thread(() -> {
            PowerManager.WakeLock wl = acquireWakeLock(appCtx);
            try {
                String[] latestInfo = fetchLatestReleaseAsset();
                String latest = latestInfo[0];
                String apkUrl = latestInfo[1];

                if (latest.isEmpty() || apkUrl == null || !isAllowedDownloadUrl(apkUrl)) {
                    postDone("self", "На GitHub не найден релиз " + SELF_APK_ASSET);
                    return;
                }

                if (current != null && compareVersions(latest, current) <= 0) {
                    postDone("self", "У вас последняя версия (" + current + ")");
                    return;
                }

                postProgress("self", "Загрузка v" + latest + "...");
                downloadVerifyAndInstall(
                        appCtx,
                        apkUrl,
                        "M-Кошелёк",
                        "self",
                        appCtx.getPackageName(),
                        PIN_WALLET_CERT_SHA256,
                        localCode > 0 ? (localCode + 1L) : 1L,
                        true);
            } catch (Throwable t) {
                String msg = t.getMessage();
                if (msg != null && msg.contains("404")) {
                    postDone("self", "Релиз на GitHub ещё не опубликован");
                } else {
                    postDone("self", "Ошибка обновления: " + shortError(t));
                }
            } finally {
                releaseWakeLock(wl);
                activeKind = null;
                activeProgress = null;
                BUSY.set(false);
            }
        }).start();
    }

    /**
     * Resolves latest tag via github.com/releases/latest redirect (no 60 req/hr API rate limit),
     * falling back to api.github.com if needed. Returns [versionWithoutV, downloadUrl].
     */
    private static String[] fetchLatestReleaseAsset() throws Exception {
        try {
            URL u = new URL(GITHUB_LATEST_REDIRECT);
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", "MirWalletHW3/3.0.1 (Android 10)");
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
                        String ver = (tag.startsWith("v") || tag.startsWith("V")) ? tag.substring(1) : tag;
                        String dl = "https://github.com/" + GITHUB_REPO + "/releases/download/" + tag + "/" + SELF_APK_ASSET;
                        return new String[]{ver, dl};
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        // Fallback to GitHub REST API
        String jsonStr = httpGetString(GITHUB_LATEST_API);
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
        return new String[]{latest, apkUrl};
    }

    private static boolean hasSystemInstallUi(Context ctx) {
        Intent i = new Intent("android.content.pm.action.CONFIRM_INSTALL");
        i.setPackage("com.android.packageinstaller");
        if (ctx.getPackageManager().resolveActivity(i, 0) != null) return true;
        Intent i2 = new Intent("android.content.pm.action.CONFIRM_INSTALL");
        return ctx.getPackageManager().resolveActivity(i2, 0) != null;
    }

    private static void downloadVerifyAndInstall(
            Context ctx,
            String apkUrl,
            String label,
            String kind,
            String expectedPkg,
            String expectedCertSha256,
            long minVersionCode,
            boolean isSelf) throws Exception {

        boolean isWear = MirPayHelper.isWearOs(ctx);
        boolean useLocalAdb = LocalAdbClient.isLocalAdbAvailable();
        if (!isWear) {
            // HarmonyOS (Huawei Watch 3/4) blocks interactive PackageInstaller UI ("Установка из внешних источников запрещена")
            if (!useLocalAdb) {
                postDone(kind, "Включите «Отладку по Wi-Fi» в «Для разработчиков» и нажмите снова");
                return;
            }
        } else if (!useLocalAdb) {
            boolean hasSysUi = hasSystemInstallUi(ctx);
            boolean canUseWifiAdb = Build.VERSION.SDK_INT < 33;
            if (!hasSysUi) {
                postDone(kind, canUseWifiAdb
                        ? "Включите «Отладку по Wi-Fi» в «Для разработчиков» или обновите через установщик"
                        : "На этой версии Wear OS обновите приложение через WearPlay или ADB");
                return;
            }
            if (Build.VERSION.SDK_INT >= 26 && !ctx.getPackageManager().canRequestPackageInstalls()) {
                Intent perm = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + ctx.getPackageName()));
                perm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (ctx.getPackageManager().resolveActivity(perm, 0) != null) {
                    try {
                        ctx.startActivity(perm);
                    } catch (Throwable ignored) {
                    }
                    postDone(kind, "Разрешите установку из неизвестных источников для M-Кошелька и нажмите снова");
                } else {
                    postDone(kind, canUseWifiAdb
                            ? "Включите «Отладку по Wi-Fi» в «Для разработчиков» и нажмите снова"
                            : "На Wear OS 4/5 обновите приложение через WearPlay или ADB");
                }
                return;
            }
        }

        File localApk = new File(ctx.getCacheDir(), isSelf ? "mwallet_upd.apk" : "mirpay_upd.apk");
        try {
            // 1. Download APK to app cache with magic + size validation
            downloadToFile(apkUrl, localApk, label, kind);

            // 2. Cryptographically verify packageName, signing certificate SHA-256, and anti-downgrade
            postProgress(kind, "Проверка подписи " + label + "...");
            verifyApkPackageAndCert(ctx, localApk, expectedPkg, expectedCertSha256, minVersionCode);

            // 3. Install via local ADB or system PackageInstaller (Wear OS only)
            if (useLocalAdb) {
                installFileViaLocalAdb(ctx, localApk, label, kind, isSelf, !isWear);
            } else {
                installFileViaPackageInstaller(ctx, localApk, label, kind);
            }
        } finally {
            try {
                //noinspection ResultOfMethodCallIgnored
                localApk.delete();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void downloadToFile(String apkUrl, File dest, String label, String kind) throws Exception {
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
        try (InputStream in = conn.getInputStream();
             FileOutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[32768];
            byte[] magic = new byte[4];
            int magicRead = 0;
            long readTotal = 0;
            long lastReport = 0;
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
                readTotal += n;
                if (readTotal > MAX_APK_BYTES) {
                    throw new IOException("Превышен лимит размера APK");
                }
                out.write(buf, 0, n);
                if (readTotal - lastReport >= 512 * 1024 || (total > 0 && readTotal == total)) {
                    lastReport = readTotal;
                    postProgress(kind, formatProgress(label, readTotal, total));
                }
            }
            if (magicRead < 4) {
                throw new IOException("Пустой ответ от сервера");
            }
            if (total > 0 && readTotal != total) {
                throw new IOException("Загрузка оборвалась (" + readTotal + " из " + total + " байт)");
            }
            out.getFD().sync();
        } finally {
            conn.disconnect();
        }
    }

    private static void verifyApkPackageAndCert(
            Context ctx,
            File apkFile,
            String expectedPkg,
            String expectedCertSha256,
            long minVersionCode) throws Exception {
        PackageManager pm = ctx.getPackageManager();
        PackageInfo pi = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), 0);
        if (pi == null) {
            throw new SecurityException("Не удалось прочитать APK (повреждённый файл)");
        }
        if (!expectedPkg.equals(pi.packageName)) {
            throw new SecurityException("Неверный пакет APK: " + pi.packageName);
        }
        long verCode = getInstalledVersionCode(pi);
        if (verCode < minVersionCode) {
            throw new SecurityException("Попытка отката версии APK (" + verCode + " < " + minVersionCode + ")");
        }
        verifyApkV2V3CertPin(apkFile, expectedCertSha256);
    }

    /**
     * Parses APK Signing Block (Scheme v2/v3) directly — immune to Android 9/10 EMUI/HarmonyOS
     * PackageManager.getPackageArchiveInfo(GET_SIGNING_CERTIFICATES) bugs.
     * Android pm install then cryptographically verifies the entire APK against this certificate.
     */
    private static void verifyApkV2V3CertPin(File apkFile, String expectedCertSha256) throws Exception {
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
            if (eocd >= 20 && tail[eocd - 20] == 0x50 && tail[eocd - 19] == 0x4b
                    && tail[eocd - 18] == 0x06 && tail[eocd - 17] == 0x07) {
                throw new SecurityException("ZIP64 APK не поддерживается");
            }
            long cdSize = ByteBuffer.wrap(tail, eocd + 12, 4).order(ByteOrder.LITTLE_ENDIAN).getInt() & 0xffffffffL;
            long cdOffset = ByteBuffer.wrap(tail, eocd + 16, 4).order(ByteOrder.LITTLE_ENDIAN).getInt() & 0xffffffffL;
            long eocdFileOffset = (size - tailLen) + eocd;
            if (cdOffset < 32 || cdOffset > size || cdOffset + cdSize != eocdFileOffset) {
                throw new SecurityException("Некорректный APK Central Directory");
            }

            byte[] footer = new byte[24];
            raf.seek(cdOffset - 24);
            raf.readFully(footer);
            String magic = new String(footer, 8, 16, StandardCharsets.US_ASCII);
            if (!"APK Sig Block 42".equals(magic)) {
                throw new SecurityException("APK не содержит подпись v2/v3");
            }
            long blockSize = ByteBuffer.wrap(footer, 0, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
            if (blockSize < 24 || blockSize > 4L * 1024L * 1024L || cdOffset - blockSize - 8 < 0) {
                throw new SecurityException("Некорректный размер APK Signing Block");
            }
            block = new byte[(int) (blockSize + 8)];
            raf.seek(cdOffset - blockSize - 8);
            raf.readFully(block);
            long headSize = ByteBuffer.wrap(block, 0, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
            if (headSize != blockSize) throw new SecurityException("Повреждён APK Signing Block");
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
            if (id == 0x1b93ad61) {
                throw new SecurityException("Неподдерживаемая схема подписи v3.1");
            }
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

                // 1) signed_data
                long sdLenL = bb.getInt(sp) & 0xffffffffL;
                long sdpL = sp + 4L;
                long sdEndL = sdpL + sdLenL;
                if (sdLenL < 12 || sdEndL > signerEnd) throw new SecurityException("Некорректный signed_data в APK");
                int sdp = (int) sdpL;
                int sdEnd = (int) sdEndL;

                // 2) v3 has uint32 minSDK + uint32 maxSDK before signatures; then signatures -> public_key
                long sigPosL = sdEndL;
                long sMin = 0, sMax = 0;
                if (id == 0xf05368c0) {
                    if (sigPosL + 8L > signerEnd) throw new SecurityException("Усечённый v3 signer в APK");
                    sMin = bb.getInt((int) sigPosL) & 0xffffffffL;
                    sMax = bb.getInt((int) (sigPosL + 4L)) & 0xffffffffL;
                    if (sMin > sMax) throw new SecurityException("Некорректный диапазон SDK в подписи APK v3");
                    sigPosL += 8L;
                }
                if (sigPosL + 4L > signerEnd) throw new SecurityException("Отсутствует блок signatures в APK");
                long sigsLenL = bb.getInt((int) sigPosL) & 0xffffffffL;
                long pkPosL = sigPosL + 4L + sigsLenL;
                if (pkPosL + 4L > signerEnd) throw new SecurityException("Отсутствует public_key в APK");
                long pkLenL = bb.getInt((int) pkPosL) & 0xffffffffL;
                pkPosL += 4L;
                if (pkLenL <= 0 || pkPosL + pkLenL > signerEnd) throw new SecurityException("Некорректный public_key в APK");
                byte[] signerPubKey = new byte[(int) pkLenL];
                System.arraycopy(block, (int) pkPosL, signerPubKey, 0, (int) pkLenL);

                // Extract ONLY cert[0] (Android binds package identity exclusively to certificates[0])
                long digestsLenL = bb.getInt(sdp) & 0xffffffffL;
                long cpL = sdpL + 4L + digestsLenL;
                if (cpL + 4L > sdEndL) throw new SecurityException("Некорректный блок digests в APK");
                long certsLenL = bb.getInt((int) cpL) & 0xffffffffL;
                cpL += 4L;
                long cEndL = cpL + certsLenL;
                if (certsLenL <= 4 || cEndL > sdEndL) throw new SecurityException("Отсутствуют сертификаты в APK");
                if (id == 0xf05368c0) {
                    if (cEndL + 8L > sdEndL) throw new SecurityException("Усечённый signed_data v3 в APK");
                    long sdMin = bb.getInt((int) cEndL) & 0xffffffffL;
                    long sdMax = bb.getInt((int) (cEndL + 4L)) & 0xffffffffL;
                    if (sdMin != sMin || sdMax != sMax) {
                        throw new SecurityException("Несовпадение minSDK/maxSDK в подписи APK v3");
                    }
                }
                long cert0LenL = bb.getInt((int) cpL) & 0xffffffffL;
                cpL += 4L;
                if (cert0LenL <= 0 || cpL + cert0LenL > cEndL) throw new SecurityException("Некорректный cert[0] в APK");
                int cp = (int) cpL;
                int cert0Len = (int) cert0LenL;

                md.reset();
                md.update(block, cp, cert0Len);
                if (!expectedCertSha256.equalsIgnoreCase(toHex(md.digest()))) {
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
            throw new SecurityException("Недопустимая структура блоков подписи APK (v2=" + v2Blocks + ", v3=" + v3Blocks + ")");
        }
    }

    private static void installFileViaPackageInstaller(Context ctx, File apkFile, String label, String kind) throws Exception {
        long total = apkFile.length();
        PackageInstaller installer = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        if (total > 0) params.setSize(total);

        int sessionId = installer.createSession(params);
        PackageInstaller.Session session = installer.openSession(sessionId);
        boolean committed = false;
        try {
            try (InputStream in = new FileInputStream(apkFile);
                 OutputStream out = session.openWrite("update.apk", 0, total > 0 ? total : -1)) {
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
                session.fsync(out);
            }

            Intent receiverIntent = new Intent(ctx, InstallResultReceiver.class);
            receiverIntent.setAction(InstallResultReceiver.ACTION_INSTALL_RESULT);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) {
                flags |= 0x02000000; // PendingIntent.FLAG_MUTABLE
            }
            PendingIntent pi = PendingIntent.getBroadcast(ctx, sessionId, receiverIntent, flags);
            session.commit(pi.getIntentSender());
            committed = true;
        } finally {
            if (!committed) {
                try {
                    session.abandon();
                } catch (Throwable ignored) {
                }
            }
            try {
                session.close();
            } catch (Throwable ignored) {
            }
        }

        postDone(kind, "Подтвердите установку " + label);
    }

    private static void installFileViaLocalAdb(Context ctx, File apkFile, String label, String kind, boolean isSelf, boolean huaweiWorkaround) throws Exception {
        postProgress(kind, "Подключение к ADB часов...");
        String remotePath = isSelf ? "/data/local/tmp/mwallet_upd.apk" : "/data/local/tmp/mirpay_upd.apk";
        try (LocalAdbClient adb = LocalAdbClient.connectLocal(ctx, text -> postProgress(kind, text))) {
            boolean pushed = false;
            try (InputStream in = new FileInputStream(apkFile)) {
                adb.pushStream(remotePath, in, apkFile.length(), MAX_APK_BYTES,
                        (loaded, tot) -> postProgress(kind, "Передача " + formatProgress(label, loaded, tot)));
                pushed = true;
            } finally {
                if (!pushed) {
                    try {
                        adb.shell("rm -f '" + remotePath + "'");
                    } catch (Throwable ignored) {
                    }
                }
            }

            postProgress(kind, "Установка " + label + "...");
            if (isSelf) {
                String cmd = huaweiWorkaround
                        ? ("trap '' HUP PIPE TERM; "
                            + "trap 'pm enable com.android.packageinstaller >/dev/null 2>&1; rm -f " + remotePath + " >/dev/null 2>&1' EXIT; "
                            + "OUT=$(pm install -r '" + remotePath + "' 2>&1); "
                            + "case \"$OUT\" in *Success*) ;; *) "
                            + "pm disable-user --user 0 com.android.packageinstaller >/dev/null 2>&1; "
                            + "OUT=$(pm install -r '" + remotePath + "' 2>&1); "
                            + "pm enable com.android.packageinstaller >/dev/null 2>&1;; esac; "
                            + "rm -f '" + remotePath + "' >/dev/null 2>&1; "
                            + "case \"$OUT\" in *Success*) "
                            + "(sleep 1; am start -n ru.hw3.mirpaywallet/.MainActivity) </dev/null >/dev/null 2>&1 & "
                            + "echo Success;; *) echo \"$OUT\";; esac")
                        : ("trap '' HUP PIPE TERM; "
                            + "trap 'rm -f " + remotePath + " >/dev/null 2>&1' EXIT; "
                            + "OUT=$(pm install -r '" + remotePath + "' 2>&1); "
                            + "rm -f '" + remotePath + "' >/dev/null 2>&1; "
                            + "case \"$OUT\" in *Success*) "
                            + "(sleep 1; am start -n ru.hw3.mirpaywallet/.MainActivity) </dev/null >/dev/null 2>&1 & "
                            + "echo Success;; *) echo \"$OUT\";; esac");
                String out;
                try {
                    out = adb.shell(cmd);
                } catch (IOException e) {
                    // If pm install replaced us, Android kills our process with SIGKILL.
                    // Wait 1.5s: if we are STILL alive, the connection broke without updating.
                    try {
                        Thread.sleep(1500L);
                    } catch (InterruptedException ignored) {
                    }
                    throw new IOException("Связь с ADB оборвалась до завершения установки: " + shortError(e));
                }
                if (out == null || !out.contains("Success")) {
                    throw new IllegalStateException((out == null || out.isEmpty())
                            ? "Не удалось установить обновление" : out);
                }
                postDone(kind, "Обновление установлено! Перезапуск...");
            } else {
                String cmd = huaweiWorkaround
                        ? ("trap 'pm enable com.android.packageinstaller >/dev/null 2>&1; rm -f " + remotePath + " >/dev/null 2>&1' EXIT HUP PIPE TERM; "
                            + "OUT=$(pm install -r '" + remotePath + "' 2>&1); "
                            + "case \"$OUT\" in *Success*) ;; *) "
                            + "pm disable-user --user 0 com.android.packageinstaller >/dev/null 2>&1; "
                            + "OUT=$(pm install -r '" + remotePath + "' 2>&1); "
                            + "pm enable com.android.packageinstaller >/dev/null 2>&1;; esac; "
                            + "rm -f '" + remotePath + "' >/dev/null 2>&1; "
                            + "echo \"$OUT\"")
                        : ("trap 'rm -f " + remotePath + " >/dev/null 2>&1' EXIT HUP PIPE TERM; "
                            + "pm install -r '" + remotePath + "' 2>&1");
                String out = adb.shell(cmd);
                if (out == null || !out.contains("Success")) {
                    throw new IllegalStateException((out == null || out.isEmpty()) ? "Ошибка установки" : out);
                }
                if (huaweiWorkaround) {
                    // Apply Mir Pay camera-deny & background whitelist so fresh watch-side installs never crash on card add
                    try {
                        adb.shell("dumpsys deviceidle whitelist +ru.nspk.mirpay");
                        adb.shell("pm revoke ru.nspk.mirpay android.permission.CAMERA");
                        adb.shell("appops set ru.nspk.mirpay CAMERA deny");
                    } catch (Throwable ignored) {
                    }
                }
                postDone(kind, label + " обновлён! Не забудьте выключить «Отладку по Wi-Fi».");
            }
        }
    }

    private static PowerManager.WakeLock acquireWakeLock(Context ctx) {
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mirwallet:update");
                wl.setReferenceCounted(false);
                wl.acquire(10L * 60L * 1000L);
                return wl;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void releaseWakeLock(PowerManager.WakeLock wl) {
        try {
            if (wl != null && wl.isHeld()) wl.release();
        } catch (Throwable ignored) {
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
        for (int tries = 0; tries < 8 && pos >= 0 && (long) pos + 30L <= data.length; tries++) {
            int sig = bb.getInt(pos);
            if (sig != 0x04034b50) break;
            int comp = bb.getShort(pos + 8) & 0xffff;
            long cszL = bb.getInt(pos + 18) & 0xffffffffL;
            int nlen = bb.getShort(pos + 26) & 0xffff;
            int elen = bb.getShort(pos + 28) & 0xffff;
            long nameStart = (long) pos + 30L;
            long dataStart = nameStart + nlen + elen;
            if (nameStart + nlen > data.length) break;
            String name = new String(data, (int) nameStart, nlen, StandardCharsets.UTF_8);
            if ("AndroidManifest.xml".equals(name)) {
                if (cszL <= 0 || cszL > MAX_MANIFEST_INFLATE || dataStart + cszL > data.length) {
                    return null;
                }
                int csz = (int) cszL;
                byte[] manifestBytes = (comp == 8)
                        ? inflateRaw(data, (int) dataStart, csz)
                        : slice(data, (int) dataStart, csz);
                return parseManifestHeader(manifestBytes);
            }
            if (cszL <= 0 || dataStart + cszL > data.length) break;
            pos = (int) (dataStart + cszL);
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
            ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.min(MAX_MANIFEST_INFLATE, Math.max(256, len * 4)));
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
        long posL = hdrSize;
        String[] strings = null;

        while (posL >= 0 && posL + 8L <= buf.length) {
            int pos = (int) posL;
            int ctype = bb.getShort(pos) & 0xffff;
            int chdr = bb.getShort(pos + 2) & 0xffff;
            long csizeL = bb.getInt(pos + 4) & 0xffffffffL;
            if (csizeL <= 8L || chdr < 8 || posL + csizeL > buf.length) break;

            if (ctype == 0x0001 && posL + 24L <= buf.length) {
                int scount = bb.getInt(pos + 8);
                int flags = bb.getInt(pos + 16);
                int soff = bb.getInt(pos + 20);
                if (scount < 0 || scount > 20000 || posL + chdr + scount * 4L > buf.length) break;
                boolean utf8 = (flags & 0x100) != 0;
                strings = new String[scount];
                long sbase = posL + soff;
                for (int i = 0; i < scount; i++) {
                    int off = bb.getInt(pos + chdr + i * 4);
                    long pL = sbase + off;
                    if (pL < 0 || pL + 2L >= buf.length) continue;
                    int p = (int) pL;
                    if (utf8) {
                        int clen = buf[p++] & 0xff;
                        if ((clen & 0x80) != 0 && p < buf.length) p++;
                        if (p >= buf.length) continue;
                        int blen = buf[p++] & 0xff;
                        if ((blen & 0x80) != 0 && p < buf.length) {
                            blen = ((blen & 0x7f) << 8) | (buf[p++] & 0xff);
                        }
                        if (blen >= 0 && (long) p + blen <= buf.length) {
                            strings[i] = new String(buf, p, blen, StandardCharsets.UTF_8);
                        }
                    } else {
                        int clen = bb.getShort(p) & 0xffff;
                        p += 2;
                        if ((clen & 0x8000) != 0 && p + 2 <= buf.length) {
                            clen = ((clen & 0x7fff) << 16) | (bb.getShort(p) & 0xffff);
                            p += 2;
                        }
                        if (clen >= 0 && clen <= MAX_MANIFEST_INFLATE / 2) {
                            int blen = clen * 2;
                            if ((long) p + blen <= buf.length) {
                                strings[i] = new String(buf, p, blen, StandardCharsets.UTF_16LE);
                            }
                        }
                    }
                }
            } else if (ctype == 0x0102 && strings != null && posL + 32L <= buf.length) {
                int nameIdx = bb.getInt(pos + 20);
                int attrStart = bb.getShort(pos + 24) & 0xffff;
                int attrSize = bb.getShort(pos + 26) & 0xffff;
                int attrCnt = bb.getShort(pos + 28) & 0xffff;
                if (attrSize < 20 || attrCnt < 0 || attrCnt > 200) break;
                if (nameIdx >= 0 && nameIdx < strings.length && "manifest".equals(strings[nameIdx])) {
                    String pkg = null;
                    int verCode = -1;
                    String verName = null;
                    long apL = posL + chdr + attrStart;
                    for (int i = 0; i < attrCnt && apL + 20L <= buf.length; i++) {
                        int ap = (int) apL;
                        int anameIdx = bb.getInt(ap + 4);
                        int atype = buf[ap + 15] & 0xff;
                        int adata = bb.getInt(ap + 16);
                        apL += attrSize;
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
            posL += csizeL;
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

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.US, "%02x", b & 0xff));
        }
        return sb.toString();
    }

    private static boolean isAllowedDownloadUrl(String urlStr) {
        try {
            if (urlStr == null) return false;
            URL u = new URL(urlStr);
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
            if (host.equals("github.com")) {
                return path.startsWith("/" + GITHUB_REPO + "/releases/");
            }
            if (host.equals("api.github.com")) {
                return path.startsWith("/repos/" + GITHUB_REPO + "/");
            }
            return host.equals("objects.githubusercontent.com")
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
            conn.setRequestProperty("User-Agent", "MirWalletHW3/3.0.1 (Android 10)");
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

    private static void postProgress(String kind, String text) {
        activeProgress = text;
        getMainHandler().post(() -> {
            ProgressListener l = activeListener;
            if (l != null) l.onUpdateProgress(kind, text);
        });
    }

    private static void postDone(String kind, String msg) {
        getMainHandler().post(() -> {
            ProgressListener l = activeListener;
            if (l != null) {
                l.onUpdateDone(kind, msg);
            } else {
                Context c = lastAppCtx;
                if (c != null) {
                    Toast.makeText(c, msg, Toast.LENGTH_LONG).show();
                }
            }
        });
    }
}
