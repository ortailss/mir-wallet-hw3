package ru.hw3.mirpayinstaller;

import android.content.Context;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;

import javax.crypto.Cipher;

public final class AdbClient implements Closeable {
    private static final int CMD_CNXN = 0x4e584e43;
    private static final int CMD_AUTH = 0x48545541;
    private static final int CMD_OPEN = 0x4e45504f;
    private static final int CMD_OKAY = 0x59414b4f;
    private static final int CMD_CLSE = 0x45534c43;
    private static final int CMD_WRTE = 0x45545257;
    private static final int CMD_STLS = 0x534c5453;

    private static final int AUTH_TOKEN = 1;
    private static final int AUTH_SIGNATURE = 2;
    private static final int AUTH_RSAPUBLICKEY = 3;

    private static final int ADB_VERSION = 0x01000000;
    private static final int ADB_MAX_DATA = 65536;
    private static final int MAX_PACKET_SIZE = 4 * 1024 * 1024;
    private static final int MAX_SHELL_BYTES = 4 * 1024 * 1024;
    private static final int MAX_HANDSHAKE_PACKETS = 16;
    private static final int MAX_IGNORED_PACKETS = 256;

    private static final byte[] SHA1_DIGEST_INFO_PREFIX = new byte[] {
        0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
        0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
    };

    public interface LogSink {
        void log(String msg);
    }

    public interface ProgressSink {
        void onProgress(long loadedBytes, long totalBytes);
    }

    private static final class Packet {
        final int cmd, arg0, arg1;
        final byte[] data;

        Packet(int cmd, int arg0, int arg1, byte[] data) {
            this.cmd = cmd;
            this.arg0 = arg0;
            this.arg1 = arg1;
            this.data = data;
        }
    }

    private final Socket socket;
    private final DataInputStream in;
    private final OutputStream out;
    private final KeyPair keyPair;
    private int maxData = ADB_MAX_DATA;
    private int nextLocalId = 1;

    private AdbClient(Socket socket, KeyPair keyPair) throws IOException {
        this.socket = socket;
        this.in = new DataInputStream(socket.getInputStream());
        this.out = socket.getOutputStream();
        this.keyPair = keyPair;
    }

    public static String[] parsePrivateTarget(String raw) {
        String addr = raw == null ? "" : raw.trim();
        if (addr.isEmpty()) throw new IllegalArgumentException("Введите IP-адрес часов");
        String host = addr;
        int port = 5555;
        int colon = addr.lastIndexOf(':');
        if (colon >= 0) {
            host = addr.substring(0, colon).trim();
            String pStr = addr.substring(colon + 1).trim();
            if (pStr.isEmpty() || !pStr.matches("[0-9]{1,5}")) {
                throw new IllegalArgumentException("Некорректный порт: " + pStr);
            }
            port = Integer.parseInt(pStr);
        }
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Порт должен быть от 1 до 65535");
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) throw new IllegalArgumentException("Укажите локальный IPv4 (например 192.168.1.42)");
        int[] b = new int[4];
        for (int i = 0; i < 4; i++) {
            String p = parts[i];
            if (!p.matches("[0-9]{1,3}") || (p.length() > 1 && p.startsWith("0"))) {
                throw new IllegalArgumentException("Некорректный IPv4-адрес");
            }
            b[i] = Integer.parseInt(p);
            if (b[i] < 0 || b[i] > 255) throw new IllegalArgumentException("Некорректный IPv4");
        }
        boolean priv = (b[0] == 192 && b[1] == 168) || b[0] == 10 || (b[0] == 172 && b[1] >= 16 && b[1] <= 31);
        if (!priv) throw new IllegalArgumentException("Разрешены только локальные IP (192.168.x.x, 10.x.x.x, 172.16-31.x.x)");
        String canonical = b[0] + "." + b[1] + "." + b[2] + "." + b[3];
        return new String[] { canonical, String.valueOf(port) };
    }

    public static AdbClient connect(Context ctx, String addr, LogSink logger) throws Exception {
        String[] target = parsePrivateTarget(addr);
        String[] oct = target[0].split("\\.");
        byte[] rawIp = new byte[] {
            (byte) Integer.parseInt(oct[0]), (byte) Integer.parseInt(oct[1]),
            (byte) Integer.parseInt(oct[2]), (byte) Integer.parseInt(oct[3])
        };
        int port = Integer.parseInt(target[1]);

        KeyPair kp = loadOrCreateKeyPair(ctx);
        Socket sock = new Socket();
        sock.connect(new InetSocketAddress(InetAddress.getByAddress(rawIp), port), 10000);
        AdbClient client = new AdbClient(sock, kp);
        try {
            client.handshake(logger);
            return client;
        } catch (Throwable t) {
            client.close();
            throw t;
        }
    }

    private void handshake(LogSink logger) throws Exception {
        writePacket(CMD_CNXN, ADB_VERSION, ADB_MAX_DATA, "host::\0".getBytes(StandardCharsets.UTF_8));
        boolean sentSig = false;
        boolean sentPub = false;
        for (int iter = 0; iter < MAX_HANDSHAKE_PACKETS; iter++) {
            socket.setSoTimeout(sentPub ? 90000 : 15000);
            Packet p;
            try {
                p = readPacket();
            } catch (IOException e) {
                if (sentPub) {
                    throw new IOException("Отладка не подтверждена на экране часов (или экран погас)", e);
                }
                throw e;
            }
            if (p.cmd == CMD_CNXN) {
                if (p.arg1 > 0 && p.arg1 < maxData) maxData = p.arg1;
                socket.setSoTimeout(180000);
                return;
            }
            if (p.cmd == CMD_STLS) {
                throw new IOException("Часы требуют ADB over TLS (Wear OS 4/5). Для Wear OS 4/5 используйте официальный WearPlay.");
            }
            if (p.cmd == CMD_AUTH) {
                if (p.arg0 != AUTH_TOKEN) throw new IOException("Unexpected ADB AUTH type: " + p.arg0);
                if (!sentSig) {
                    byte[] sig = signAdbToken((RSAPrivateKey) keyPair.getPrivate(), p.data);
                    sentSig = true;
                    writePacket(CMD_AUTH, AUTH_SIGNATURE, 0, sig);
                } else if (!sentPub) {
                    sentPub = true;
                    byte[] pub = encodeAdbPublicKey((RSAPublicKey) keyPair.getPublic());
                    if (logger != null) {
                        logger.log("Подтвердите отладку на экране часов («Всегда разрешать» → ОК)...");
                    }
                    writePacket(CMD_AUTH, AUTH_RSAPUBLICKEY, 0, pub);
                } else {
                    throw new IOException("Отладка отклонена на экране часов");
                }
            }
        }
        throw new IOException("Слишком много пакетов при рукопожатии ADB");
    }

    public String shell(String command) throws IOException {
        socket.setSoTimeout(180000);
        int[] ids = openStream("shell:" + command);
        int localId = ids[0], remoteId = ids[1];

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int ignored = 0;
        while (true) {
            Packet p = readPacket();
            if (p.arg1 != localId) {
                if (++ignored > MAX_IGNORED_PACKETS) throw new IOException("Слишком много посторонних пакетов ADB");
                continue;
            }
            ignored = 0;
            if (p.cmd == CMD_WRTE) {
                if (baos.size() + p.data.length > MAX_SHELL_BYTES) {
                    writePacket(CMD_CLSE, localId, remoteId, null);
                    throw new IOException("Слишком большой вывод команды ADB");
                }
                baos.write(p.data);
                writePacket(CMD_OKAY, localId, remoteId, null);
            } else if (p.cmd == CMD_CLSE) {
                writePacket(CMD_CLSE, localId, remoteId, null);
                return new String(baos.toByteArray(), StandardCharsets.UTF_8).trim();
            }
        }
    }

    public void pushStream(String remotePath, InputStream src, long totalBytes, long maxBytes, ProgressSink progress) throws IOException {
        socket.setSoTimeout(360000);
        int[] ids = openStream("sync:");
        int localId = ids[0], remoteId = ids[1];

        byte[] spec = (remotePath + ",33188").getBytes(StandardCharsets.UTF_8);
        ByteBuffer hdr = ByteBuffer.allocate(8 + spec.length).order(ByteOrder.LITTLE_ENDIAN);
        hdr.put("SEND".getBytes(StandardCharsets.US_ASCII));
        hdr.putInt(spec.length);
        hdr.put(spec);
        writeSync(localId, remoteId, hdr.array());

        int chunkSize = Math.min(32768, Math.max(1024, maxData - 8));
        byte[] readBuf = new byte[chunkSize];
        byte[] chunkBuf = new byte[8 + chunkSize];
        System.arraycopy("DATA".getBytes(StandardCharsets.US_ASCII), 0, chunkBuf, 0, 4);

        long sent = 0;
        long lastReport = 0;
        byte[] magic = new byte[4];
        int magicRead = 0;
        int n;
        while ((n = src.read(readBuf)) > 0) {
            if (magicRead < 4) {
                int take = Math.min(4 - magicRead, n);
                System.arraycopy(readBuf, 0, magic, magicRead, take);
                magicRead += take;
                if (magicRead == 4 && (magic[0] != 0x50 || magic[1] != 0x4b || magic[2] != 0x03 || magic[3] != 0x04)) {
                    throw new IOException("Загруженный файл не является корректным APK");
                }
            }
            sent += n;
            if (maxBytes > 0 && sent > maxBytes) {
                throw new IOException("Файл превышает допустимый размер");
            }
            putIntLE(chunkBuf, 4, n);
            System.arraycopy(readBuf, 0, chunkBuf, 8, n);
            byte[] slice = (n == chunkSize) ? chunkBuf : copyOf(chunkBuf, 8 + n);
            writeSync(localId, remoteId, slice);
            if (progress != null && (sent - lastReport >= 4L * 1024L * 1024L || (totalBytes > 0 && sent == totalBytes))) {
                lastReport = sent;
                progress.onProgress(sent, totalBytes);
            }
        }
        if (magicRead < 4) throw new IOException("Пустой или повреждённый APK");
        if (totalBytes > 0 && sent != totalBytes) {
            throw new IOException("Передача прервана (" + sent + " из " + totalBytes + " байт)");
        }

        byte[] done = new byte[8];
        System.arraycopy("DONE".getBytes(StandardCharsets.US_ASCII), 0, done, 0, 4);
        putIntLE(done, 4, (int) (System.currentTimeMillis() / 1000L));
        writeSync(localId, remoteId, done);

        int ignored = 0;
        while (true) {
            Packet p = readPacket();
            if (p.arg1 != localId) {
                if (++ignored > MAX_IGNORED_PACKETS) throw new IOException("Слишком много посторонних пакетов ADB");
                continue;
            }
            ignored = 0;
            if (p.cmd == CMD_WRTE) {
                writePacket(CMD_OKAY, localId, remoteId, null);
                if (p.data.length >= 4 && "FAIL".equals(new String(p.data, 0, 4, StandardCharsets.US_ASCII))) {
                    String err = p.data.length > 8
                            ? new String(p.data, 8, p.data.length - 8, StandardCharsets.UTF_8) : "";
                    throw new IOException("ADB sync FAIL: " + err);
                }
                break;
            } else if (p.cmd == CMD_CLSE) {
                break;
            }
        }
        writePacket(CMD_CLSE, localId, remoteId, null);
    }

    private int[] openStream(String dest) throws IOException {
        int localId = nextLocalId++;
        writePacket(CMD_OPEN, localId, 0, (dest + "\0").getBytes(StandardCharsets.UTF_8));
        int ignored = 0;
        while (true) {
            Packet p = readPacket();
            if (p.arg1 != localId) {
                if (++ignored > MAX_IGNORED_PACKETS) throw new IOException("Слишком много посторонних пакетов ADB");
                continue;
            }
            if (p.cmd == CMD_OKAY) return new int[] { localId, p.arg0 };
            if (p.cmd == CMD_CLSE) throw new IOException("Устройство отклонило поток " + dest);
        }
    }

    private void writeSync(int localId, int remoteId, byte[] payload) throws IOException {
        writePacket(CMD_WRTE, localId, remoteId, payload);
        int ignored = 0;
        while (true) {
            Packet p = readPacket();
            if (p.arg1 != localId) {
                if (++ignored > MAX_IGNORED_PACKETS) throw new IOException("Слишком много посторонних пакетов ADB");
                continue;
            }
            ignored = 0;
            if (p.cmd == CMD_OKAY) return;
            if (p.cmd == CMD_WRTE) {
                writePacket(CMD_OKAY, localId, remoteId, null);
                if (p.data.length >= 4 && "FAIL".equals(new String(p.data, 0, 4, StandardCharsets.US_ASCII))) {
                    String err = p.data.length > 8
                            ? new String(p.data, 8, p.data.length - 8, StandardCharsets.UTF_8) : "нет места";
                    throw new IOException("Ошибка записи на часы: " + err);
                }
            } else if (p.cmd == CMD_CLSE) {
                throw new IOException("sync-поток закрыт устройством");
            }
        }
    }

    private void writePacket(int cmd, int arg0, int arg1, byte[] data) throws IOException {
        int len = (data == null) ? 0 : data.length;
        int sum = 0;
        if (data != null) {
            for (byte b : data) sum += (b & 0xff);
        }
        ByteBuffer hdr = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        hdr.putInt(cmd);
        hdr.putInt(arg0);
        hdr.putInt(arg1);
        hdr.putInt(len);
        hdr.putInt(sum);
        hdr.putInt(cmd ^ 0xffffffff);
        out.write(hdr.array());
        if (len > 0) out.write(data);
        out.flush();
    }

    private Packet readPacket() throws IOException {
        byte[] hdr = new byte[24];
        in.readFully(hdr);
        ByteBuffer bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN);
        int cmd = bb.getInt();
        int arg0 = bb.getInt();
        int arg1 = bb.getInt();
        int len = bb.getInt();
        int csum = bb.getInt();
        int magic = bb.getInt();
        if (magic != (cmd ^ 0xffffffff)) throw new IOException("Повреждённый заголовок ADB");
        if (len < 0 || len > MAX_PACKET_SIZE) throw new IOException("Некорректный размер пакета ADB: " + len);
        byte[] data = new byte[len];
        if (len > 0) {
            in.readFully(data);
            if (csum != 0) {
                int calc = 0;
                for (byte b : data) calc += (b & 0xff);
                if (calc != csum) throw new IOException("Несовпадение контрольной суммы ADB");
            }
        }
        return new Packet(cmd, arg0, arg1, data);
    }

    private static byte[] signAdbToken(RSAPrivateKey priv, byte[] token) throws Exception {
        if (token == null || token.length != 20) throw new IOException("Invalid ADB auth token length");
        byte[] digestInfo = new byte[SHA1_DIGEST_INFO_PREFIX.length + token.length];
        System.arraycopy(SHA1_DIGEST_INFO_PREFIX, 0, digestInfo, 0, SHA1_DIGEST_INFO_PREFIX.length);
        System.arraycopy(token, 0, digestInfo, SHA1_DIGEST_INFO_PREFIX.length, token.length);
        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(Cipher.ENCRYPT_MODE, priv);
        return cipher.doFinal(digestInfo);
    }

    private static byte[] encodeAdbPublicKey(RSAPublicKey pub) {
        final int words = 64;
        BigInteger n = pub.getModulus();
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger n0 = n.mod(r32);
        int n0inv = r32.subtract(n0.modInverse(r32)).intValue();
        BigInteger r = BigInteger.ONE.shiftLeft(2048);
        BigInteger rr = r.multiply(r).mod(n);

        ByteBuffer buf = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(words);
        buf.putInt(n0inv);
        writeBigIntWords(buf, n, words);
        writeBigIntWords(buf, rr, words);
        buf.putInt(pub.getPublicExponent().intValue());

        String b64 = Base64.encodeToString(buf.array(), Base64.NO_WRAP);
        return (b64 + " m-wallet-installer@android\0").getBytes(StandardCharsets.UTF_8);
    }

    private static void writeBigIntWords(ByteBuffer buf, BigInteger val, int words) {
        BigInteger tmp = val;
        BigInteger mask = BigInteger.ONE.shiftLeft(32).subtract(BigInteger.ONE);
        for (int i = 0; i < words; i++) {
            buf.putInt(tmp.and(mask).intValue());
            tmp = tmp.shiftRight(32);
        }
    }

    private static KeyPair loadOrCreateKeyPair(Context ctx) throws Exception {
        File privFile = new File(ctx.getFilesDir(), "adb_rsa_priv.der");
        File pubFile = new File(ctx.getFilesDir(), "adb_rsa_pub.der");
        if (privFile.exists() && pubFile.exists()) {
            try {
                KeyFactory kf = KeyFactory.getInstance("RSA");
                RSAPrivateKey priv = (RSAPrivateKey) kf.generatePrivate(new PKCS8EncodedKeySpec(readAll(privFile)));
                RSAPublicKey pub = (RSAPublicKey) kf.generatePublic(new X509EncodedKeySpec(readAll(pubFile)));
                return new KeyPair(pub, priv);
            } catch (Throwable ignored) {
            }
        }
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair kp = kpg.generateKeyPair();
        writeAll(privFile, kp.getPrivate().getEncoded());
        writeAll(pubFile, kp.getPublic().getEncoded());
        return kp;
    }

    private static byte[] readAll(File f) throws IOException {
        byte[] data = new byte[(int) f.length()];
        try (FileInputStream fis = new FileInputStream(f)) {
            int off = 0;
            while (off < data.length) {
                int r = fis.read(data, off, data.length - off);
                if (r < 0) break;
                off += r;
            }
        }
        return data;
    }

    private static void writeAll(File f, byte[] data) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(data);
        }
    }

    private static void putIntLE(byte[] buf, int off, int val) {
        buf[off] = (byte) (val & 0xff);
        buf[off + 1] = (byte) ((val >> 8) & 0xff);
        buf[off + 2] = (byte) ((val >> 16) & 0xff);
        buf[off + 3] = (byte) ((val >> 24) & 0xff);
    }

    private static byte[] copyOf(byte[] src, int len) {
        byte[] out = new byte[len];
        System.arraycopy(src, 0, out, 0, len);
        return out;
    }

    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}
