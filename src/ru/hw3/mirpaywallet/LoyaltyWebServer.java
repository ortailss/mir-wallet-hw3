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
import java.util.Enumeration;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Hardened temporary local Wi-Fi HTTP server for managing loyalty cards from any phone browser
 * (iPhone Safari / Android Chrome) via QR code — zero companion app, zero cloud.
 *
 * Security:
 * - Random 128-bit one-time session token (constant-time compare)
 * - Private LAN (RFC 1918 / loopback) client IP check only
 * - 128 KB max body, bounded 2-thread pool, 15s socket timeout, auto-stops after 10 min idle
 */
public final class LoyaltyWebServer {
    public interface Listener {
        void onCardsChanged(int totalCount);
    }

    private static final int MAX_BODY_BYTES = 128 * 1024;
    private static final long IDLE_TIMEOUT_MS = 10L * 60_000L;

    private final Context ctx;
    private final LoyaltyStore store;
    private final Listener listener;
    private byte[] editorHtml;

    private ServerSocket serverSocket;
    private ExecutorService workers;
    private Thread acceptThread;
    private volatile boolean running = false;
    private volatile long lastActivityMs = 0L;
    private String sessionToken = "";
    private String accessUrl = "";

    public LoyaltyWebServer(Context ctx, LoyaltyStore store, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.store = store;
        this.listener = listener;
    }

    public synchronized String start() throws IOException {
        if (running) return accessUrl;
        String ip = findWifiIpv4();
        if (ip == null) {
            throw new IOException("Подключите часы к Wi-Fi (или точке доступа телефона)");
        }
        editorHtml = loadRawEditorHtml();
        sessionToken = randomHexToken(16);
        try {
            serverSocket = new ServerSocket(8095);
        } catch (IOException e) {
            serverSocket = new ServerSocket(0);
        }
        int port = serverSocket.getLocalPort();
        accessUrl = "http://" + ip + ":" + port + "/?t=" + sessionToken;
        running = true;
        lastActivityMs = System.currentTimeMillis();

        workers = new ThreadPoolExecutor(
                2, 2, 30L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(8),
                r -> {
                    Thread t = new Thread(r, "LoyaltyWebWorker");
                    t.setDaemon(true);
                    return t;
                });

        acceptThread = new Thread(this::acceptLoop, "LoyaltyWebAccept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        return accessUrl;
    }

    public synchronized void stop() {
        running = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }
        if (workers != null) {
            workers.shutdownNow();
            workers = null;
        }
    }

    private void acceptLoop() {
        try {
            serverSocket.setSoTimeout(3000);
        } catch (IOException ignored) {
        }
        while (running) {
            if (System.currentTimeMillis() - lastActivityMs > IDLE_TIMEOUT_MS) {
                stop();
                break;
            }
            try {
                Socket s = serverSocket.accept();
                if (!isPrivatePeer(s.getInetAddress())) {
                    try {
                        s.close();
                    } catch (IOException ignored) {
                    }
                    continue;
                }
                lastActivityMs = System.currentTimeMillis();
                try {
                    workers.execute(() -> handleClient(s));
                } catch (RejectedExecutionException e) {
                    try {
                        s.close();
                    } catch (IOException ignored) {
                    }
                }
            } catch (java.net.SocketTimeoutException ignored) {
            } catch (IOException e) {
                if (!running) break;
            }
        }
    }

    private void handleClient(Socket sock) {
        try (Socket s = sock) {
            s.setSoTimeout(15000);
            BufferedInputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();

            String reqLine = readLine(in, 4096);
            if (reqLine == null || reqLine.isEmpty()) return;
            String[] parts = reqLine.split(" ");
            if (parts.length < 2) return;
            String method = parts[0].toUpperCase(Locale.US);
            String fullPath = parts[1];

            int contentLen = 0;
            String headerToken = "";
            String line;
            int headerCount = 0;
            while ((line = readLine(in, 4096)) != null && !line.isEmpty() && headerCount++ < 64) {
                int col = line.indexOf(':');
                if (col <= 0) continue;
                String k = line.substring(0, col).trim().toLowerCase(Locale.US);
                String v = line.substring(col + 1).trim();
                if ("content-length".equals(k)) {
                    try {
                        contentLen = Integer.parseInt(v);
                    } catch (NumberFormatException ignored) {
                    }
                } else if ("x-wallet-token".equals(k)) {
                    headerToken = v;
                }
            }

            if (contentLen < 0 || contentLen > MAX_BODY_BYTES) {
                sendText(out, 413, "Payload too large");
                return;
            }

            String path = fullPath;
            String query = "";
            int q = fullPath.indexOf('?');
            if (q >= 0) {
                path = fullPath.substring(0, q);
                query = fullPath.substring(q + 1);
            }

            if ("GET".equals(method) && "/".equals(path)) {
                String qTok = extractQueryParam(query, "t");
                if (!constantTimeEquals(qTok, sessionToken)) {
                    sendText(out, 403, "Forbidden: scan QR code on watch");
                    return;
                }
                sendBytes(out, 200, "text/html; charset=utf-8", editorHtml);
                return;
            }

            if (!constantTimeEquals(headerToken, sessionToken)) {
                sendText(out, 403, "Invalid session token");
                return;
            }

            if ("GET".equals(method) && "/api/cards".equals(path)) {
                byte[] json = store.toJsonArray().toString().getBytes(StandardCharsets.UTF_8);
                sendBytes(out, 200, "application/json; charset=utf-8", json);
                return;
            }

            if (!"POST".equals(method)) {
                sendText(out, 405, "Method not allowed");
                return;
            }

            byte[] body = readExact(in, contentLen);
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
                java.util.List<String> ids = new java.util.ArrayList<>();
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
        } catch (Throwable t) {
            try {
                String msg = t.getMessage() != null ? t.getMessage() : "Server error";
                sendText(sock.getOutputStream(), 400, msg);
            } catch (Throwable ignored) {
            }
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
        String status = (code == 200) ? "OK" : (code == 403 ? "Forbidden" : (code == 404 ? "Not Found" : "Error"));
        String hdr = "HTTP/1.1 " + code + " " + status + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "X-Content-Type-Options: nosniff\r\n"
                + "X-Frame-Options: DENY\r\n"
                + "Referrer-Policy: no-referrer\r\n"
                + "Content-Security-Policy: default-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src 'self' blob: data:; frame-ancestors 'none'\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static String readLine(InputStream in, int maxLen) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int prev = -1;
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (prev == '\r') baos.write(prev);
            if (b != '\r') baos.write(b);
            prev = b;
            if (baos.size() > maxLen) throw new IOException("Header line too long");
        }
        if (b == -1 && baos.size() == 0) return null;
        return new String(baos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static byte[] readExact(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) throw new IOException("Unexpected EOF");
            off += n;
        }
        return buf;
    }

    private static String extractQueryParam(String query, String key) {
        if (query == null || query.isEmpty()) return "";
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && key.equals(pair.substring(0, eq))) {
                return pair.substring(eq + 1);
            }
        }
        return "";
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

    private static boolean isPrivatePeer(InetAddress addr) {
        if (!(addr instanceof Inet4Address)) return false;
        byte[] b = addr.getAddress();
        int b0 = b[0] & 0xff, b1 = b[1] & 0xff;
        return (b0 == 192 && b1 == 168)
                || b0 == 10
                || (b0 == 172 && b1 >= 16 && b1 <= 31)
                || b0 == 127;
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
                if (name.startsWith("tun") || name.startsWith("wg") || name.startsWith("ppp") || name.contains("vpn")) {
                    continue;
                }
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && isPrivatePeer(a) && !a.isLoopbackAddress()) {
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
