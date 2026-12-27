package ru.hw3.mirpaywallet;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Hardened temporary local Wi-Fi HTTP server for managing loyalty cards from any phone browser
 * (iPhone Safari / Android Chrome) via QR code — zero companion app, zero cloud.
 *
 * Security:
 * - Binds strictly to the watch's Wi-Fi IPv4 interface (never 0.0.0.0)
 * - Accepts private LAN peers (RFC 1918) only; rejects loopback & public IPs
 * - Token passed via URL fragment (#t=...) so it survives iOS Safari reloads and never leaks in Referer/logs
 * - Enforces Host, Origin, Sec-Fetch-Site, Content-Type: application/json, and constant-time X-Wallet-Token
 * - Rejects >64 headers, malformed/duplicate Content-Length, Transfer-Encoding, >128 KB bodies
 * - Wall-clock 20s request deadline (Slowloris defense), tracked active sockets closed on stop(), 10 min idle stop
 */
public final class LoyaltyWebServer {
    public interface Listener {
        void onCardsChanged(int totalCount);
        void onServerStopped(String reason);
    }

    private static final int MAX_BODY_BYTES = 128 * 1024;
    private static final int MAX_HEADERS = 64;
    private static final long REQUEST_DEADLINE_MS = 20_000L;
    private static final long IDLE_TIMEOUT_MS = 10L * 60_000L;

    private final Context ctx;
    private final LoyaltyStore store;
    private final Listener listener;
    private final Set<Socket> activeSockets = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private byte[] editorHtml;

    private ServerSocket serverSocket;
    private ExecutorService workers;
    private Thread acceptThread;
    private volatile boolean running = false;
    private volatile long lastActivityMs = 0L;
    private volatile String sessionToken = "";
    private volatile String expectedHost = "";
    private volatile String accessUrl = "";

    public LoyaltyWebServer(Context ctx, LoyaltyStore store, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.store = store;
        this.listener = listener;
    }

    public boolean isRunning() {
        return running;
    }

    public synchronized String start() throws IOException {
        if (running) return accessUrl;
        String ip = findWifiIpv4();
        if (ip == null) {
            throw new IOException("Подключите часы к Wi-Fi (или точке доступа телефона)");
        }
        editorHtml = loadRawEditorHtml();
        sessionToken = randomHexToken(16);
        InetAddress bindAddr = InetAddress.getByName(ip);
        try {
            serverSocket = new ServerSocket(8095, 16, bindAddr);
        } catch (IOException e) {
            serverSocket = new ServerSocket(0, 16, bindAddr);
        }
        int port = serverSocket.getLocalPort();
        expectedHost = ip + ":" + port;
        accessUrl = "http://" + expectedHost + "/#t=" + sessionToken;
        running = true;
        lastActivityMs = System.currentTimeMillis();

        workers = new ThreadPoolExecutor(
                4, 8, 30L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(16),
                r -> {
                    Thread t = new Thread(r, "LoyaltyWebWorker");
                    t.setDaemon(true);
                    return t;
                });

        final ServerSocket ss = serverSocket;
        acceptThread = new Thread(() -> acceptLoop(ss), "LoyaltyWebAccept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        return accessUrl;
    }

    public synchronized void stop() {
        stopInternal(null);
    }

    private synchronized void stopInternal(String notifyReason) {
        boolean wasRunning = running;
        running = false;
        sessionToken = "";
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }
        for (Socket s : activeSockets) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
        activeSockets.clear();
        if (workers != null) {
            workers.shutdownNow();
            workers = null;
        }
        if (wasRunning && notifyReason != null && listener != null) {
            listener.onServerStopped(notifyReason);
        }
    }

    private void acceptLoop(final ServerSocket ss) {
        if (ss == null) return;
        try {
            ss.setSoTimeout(3000);
        } catch (IOException ignored) {
        }
        int consecutiveErrors = 0;
        while (running) {
            if (System.currentTimeMillis() - lastActivityMs > IDLE_TIMEOUT_MS) {
                stopInternal("Сессия завершена по таймауту (10 мин)");
                break;
            }
            try {
                Socket s = ss.accept();
                consecutiveErrors = 0;
                if (!isPrivateLanPeer(s.getInetAddress())) {
                    try {
                        s.close();
                    } catch (IOException ignored) {
                    }
                    continue;
                }
                activeSockets.add(s);
                try {
                    ExecutorService pool = workers;
                    if (pool == null) {
                        activeSockets.remove(s);
                        s.close();
                        break;
                    }
                    pool.execute(() -> handleClient(s));
                } catch (RejectedExecutionException e) {
                    activeSockets.remove(s);
                    try {
                        s.close();
                    } catch (IOException ignored) {
                    }
                }
            } catch (java.net.SocketTimeoutException ignored) {
                consecutiveErrors = 0;
            } catch (IOException e) {
                if (!running || ss.isClosed()) break;
                if (++consecutiveErrors >= 5) {
                    stopInternal("Wi-Fi отключён");
                    break;
                }
                try {
                    Thread.sleep(200L);
                } catch (InterruptedException ie) {
                    break;
                }
            }
        }
    }

    private void handleClient(Socket sock) {
        try (Socket s = sock) {
            long deadline = System.currentTimeMillis() + REQUEST_DEADLINE_MS;
            // Short initial timeout so idle browser preconnect sockets release workers quickly
            s.setSoTimeout(2500);
            BufferedInputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();

            try {
                processRequest(s, in, out, deadline);
            } catch (IllegalArgumentException | IllegalStateException | org.json.JSONException e) {
                String msg = e.getMessage() != null ? e.getMessage() : "Bad request";
                sendText(out, 400, msg);
            } catch (Throwable t) {
                try {
                    sendText(out, 500, "Ошибка сервера");
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        } finally {
            activeSockets.remove(sock);
        }
    }

    private void processRequest(Socket s, BufferedInputStream in, OutputStream out, long deadline) throws Exception {
        String reqLine = readLine(in, 4096, deadline);
        if (reqLine == null || reqLine.isEmpty()) return;
        s.setSoTimeout((int) Math.max(1000L, Math.min(10_000L, deadline - System.currentTimeMillis())));
        String[] parts = reqLine.split(" ");
        if (parts.length < 2) {
            sendText(out, 400, "Bad request line");
            return;
        }
        String method = parts[0].toUpperCase(Locale.US);
        String fullPath = parts[1];

        int contentLen = -1;
        String host = "";
        String origin = "";
        String secFetchSite = "";
        String contentType = "";
        String headerToken = "";
        boolean hasTransferEncoding = false;

        String line;
        int headerCount = 0;
        while ((line = readLine(in, 4096, deadline)) != null && !line.isEmpty()) {
            if (++headerCount > MAX_HEADERS) {
                sendText(out, 431, "Too many headers");
                return;
            }
            int col = line.indexOf(':');
            if (col <= 0) continue;
            String k = line.substring(0, col).trim().toLowerCase(Locale.US);
            String v = line.substring(col + 1).trim();
            if ("content-length".equals(k)) {
                if (contentLen >= 0) {
                    sendText(out, 400, "Duplicate Content-Length");
                    return;
                }
                try {
                    contentLen = Integer.parseInt(v);
                } catch (NumberFormatException e) {
                    sendText(out, 400, "Invalid Content-Length");
                    return;
                }
                if (contentLen < 0 || contentLen > MAX_BODY_BYTES) {
                    sendText(out, 413, "Payload too large");
                    return;
                }
            } else if ("transfer-encoding".equals(k)) {
                hasTransferEncoding = true;
            } else if ("host".equals(k)) {
                host = v.toLowerCase(Locale.US);
            } else if ("origin".equals(k)) {
                origin = v.toLowerCase(Locale.US);
            } else if ("sec-fetch-site".equals(k)) {
                secFetchSite = v.toLowerCase(Locale.US);
            } else if ("content-type".equals(k)) {
                contentType = v.toLowerCase(Locale.US);
            } else if ("x-wallet-token".equals(k)) {
                headerToken = v;
            }
        }

        if (hasTransferEncoding) {
            sendText(out, 501, "Transfer-Encoding not supported");
            return;
        }
        if (contentLen < 0) contentLen = 0;

        String expHost = expectedHost.toLowerCase(Locale.US);
        if (!expHost.equals(host)) {
            sendText(out, 403, "Forbidden host");
            return;
        }
        String expOrigin = "http://" + expHost;
        if (!origin.isEmpty() && !expOrigin.equals(origin)) {
            sendText(out, 403, "Cross-origin request blocked");
            return;
        }
        if (!secFetchSite.isEmpty() && !"same-origin".equals(secFetchSite) && !"none".equals(secFetchSite)) {
            sendText(out, 403, "Cross-site request blocked");
            return;
        }

        String path = fullPath;
        int q = fullPath.indexOf('?');
        if (q >= 0) {
            path = fullPath.substring(0, q);
        }

        if ("GET".equals(method) && "/".equals(path)) {
            // Static HTML shell contains no card data; all /api/* calls require X-Wallet-Token from #t=...
            sendBytes(out, 200, "text/html; charset=utf-8", editorHtml);
            return;
        }

        String curToken = sessionToken;
        if (!constantTimeEquals(headerToken, curToken)) {
            sendText(out, 403, "Недействительная сессия — отсканируйте QR-код на часах заново");
            return;
        }
        lastActivityMs = System.currentTimeMillis();

        if ("GET".equals(method) && "/api/cards".equals(path)) {
            byte[] json = store.toJsonArray().toString().getBytes(StandardCharsets.UTF_8);
            sendBytes(out, 200, "application/json; charset=utf-8", json);
            return;
        }

        if (!"POST".equals(method)) {
            sendText(out, 405, "Method not allowed");
            return;
        }
        if (!contentType.startsWith("application/json")) {
            sendText(out, 415, "JSON required");
            return;
        }

        byte[] body = readExact(in, contentLen, deadline);
        JSONObject req = new JSONObject(new String(body, StandardCharsets.UTF_8));

        if ("/api/cards".equals(path)) {
            String id = req.optString("id", "");
            String name = req.optString("name", "");
            String code = req.optString("code", "");
            String fmt = req.optString("format", BarcodeEncoder.FMT_CODE128);
            int color = LoyaltyStore.parseColor(req.optString("color", "#1F2B3D"), 0xFF1F2B3D);
            boolean dark = req.optBoolean("darkText", false);
            LoyaltyStore.Card saved = store.upsert(new LoyaltyStore.Card(id, name, code, fmt, color, dark));
            notifyChanged();
            sendBytes(out, 200, "application/json; charset=utf-8",
                    saved.toJson().toString().getBytes(StandardCharsets.UTF_8));
        } else if ("/api/delete".equals(path)) {
            store.delete(req.optString("id", ""));
            notifyChanged();
            sendBytes(out, 200, "application/json; charset=utf-8", "{\"ok\":true}".getBytes(StandardCharsets.UTF_8));
        } else if ("/api/move".equals(path)) {
            store.move(req.optString("id", ""), req.optInt("delta", 0));
            notifyChanged();
            sendBytes(out, 200, "application/json; charset=utf-8", "{\"ok\":true}".getBytes(StandardCharsets.UTF_8));
        } else if ("/api/reorder".equals(path)) {
            JSONArray arr = req.optJSONArray("ids");
            List<String> ids = new ArrayList<>();
            if (arr != null) {
                int limit = Math.min(arr.length(), LoyaltyStore.MAX_CARDS);
                for (int i = 0; i < limit; i++) {
                    String id = arr.optString(i, "");
                    if (!id.isEmpty()) ids.add(id);
                }
            }
            store.reorder(ids);
            notifyChanged();
            sendBytes(out, 200, "application/json; charset=utf-8", "{\"ok\":true}".getBytes(StandardCharsets.UTF_8));
        } else if ("/api/import".equals(path)) {
            JSONArray arr = req.optJSONArray("cards");
            boolean replace = req.optBoolean("replace", false);
            int added = store.importJson(arr, replace);
            notifyChanged();
            sendBytes(out, 200, "application/json; charset=utf-8",
                    ("{\"added\":" + added + "}").getBytes(StandardCharsets.UTF_8));
        } else {
            sendText(out, 404, "Not found");
        }
    }

    private void notifyChanged() {
        if (listener != null) {
            listener.onCardsChanged(store.count());
        }
    }

    private byte[] loadRawEditorHtml() throws IOException {
        try (InputStream is = ctx.getResources().openRawResource(R.raw.loyalty_editor);
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) baos.write(buf, 0, n);
            return baos.toByteArray();
        }
    }

    private static void sendText(OutputStream out, int code, String text) throws IOException {
        sendBytes(out, code, "text/plain; charset=utf-8", text.getBytes(StandardCharsets.UTF_8));
    }

    private static void sendBytes(OutputStream out, int code, String contentType, byte[] body) throws IOException {
        String status;
        switch (code) {
            case 200: status = "OK"; break;
            case 400: status = "Bad Request"; break;
            case 403: status = "Forbidden"; break;
            case 404: status = "Not Found"; break;
            case 405: status = "Method Not Allowed"; break;
            case 413: status = "Payload Too Large"; break;
            case 415: status = "Unsupported Media Type"; break;
            case 431: status = "Request Header Fields Too Large"; break;
            case 501: status = "Not Implemented"; break;
            default: status = "Error"; break;
        }
        String hdr = "HTTP/1.1 " + code + " " + status + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "X-Content-Type-Options: nosniff\r\n"
                + "X-Frame-Options: DENY\r\n"
                + "Referrer-Policy: no-referrer\r\n"
                + "Content-Security-Policy: default-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src 'self' blob: data:; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static String readLine(InputStream in, int maxLen, long deadlineMs) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int prev = -1;
        int b;
        while ((b = in.read()) != -1) {
            if (System.currentTimeMillis() > deadlineMs) throw new IOException("Request timeout");
            if (b == '\n') break;
            if (prev == '\r') baos.write(prev);
            if (b != '\r') baos.write(b);
            prev = b;
            if (baos.size() > maxLen) throw new IOException("Header line too long");
        }
        if (b == -1 && baos.size() == 0) return null;
        return new String(baos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static byte[] readExact(InputStream in, int len, long deadlineMs) throws IOException {
        byte[] buf = new byte[len];
        int off = 0;
        while (off < len) {
            if (System.currentTimeMillis() > deadlineMs) throw new IOException("Request timeout");
            int n = in.read(buf, off, len - off);
            if (n < 0) throw new IOException("Unexpected EOF");
            off += n;
        }
        return buf;
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static String randomHexToken(int bytes) {
        byte[] raw = new byte[bytes];
        new SecureRandom().nextBytes(raw);
        StringBuilder sb = new StringBuilder(bytes * 2);
        for (byte b : raw) sb.append(String.format(Locale.US, "%02x", b & 0xff));
        return sb.toString();
    }

    private static boolean isPrivateLanPeer(InetAddress addr) {
        if (!(addr instanceof Inet4Address)) return false;
        byte[] b = addr.getAddress();
        int b0 = b[0] & 0xff, b1 = b[1] & 0xff;
        return (b0 == 192 && b1 == 168)
                || b0 == 10
                || (b0 == 172 && b1 >= 16 && b1 <= 31);
    }

    private static String findWifiIpv4() {
        String wlanIp = null;
        String fallbackIp = null;
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName() != null ? ni.getName().toLowerCase(Locale.US) : "";
                if (name.startsWith("tun") || name.startsWith("wg") || name.startsWith("ppp")
                        || name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("pdp")
                        || name.startsWith("wwan") || name.startsWith("seth") || name.contains("vpn")) {
                    continue;
                }
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && isPrivateLanPeer(a) && !a.isLoopbackAddress()) {
                        String host = a.getHostAddress();
                        if (name.startsWith("wlan") || name.startsWith("eth")) {
                            wlanIp = host;
                        } else if (fallbackIp == null) {
                            fallbackIp = host;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return wlanIp != null ? wlanIp : fallbackIp;
    }
}
