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
import java.io.OutputStream;
import java.math.BigInteger;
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

    private static final int AUTH_TOKEN = 1;
    private static final int AUTH_SIGNATURE = 2;
    private static final int AUTH_RSAPUBLICKEY = 3;

    private static final int ADB_VERSION = 0x01000000;
    private static final int ADB_MAX_DATA = 65536;

    private static final byte[] SHA1_DIGEST_INFO_PREFIX = new byte[] {
        0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
        0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
    };

    public interface LogSink {
        void log(String msg);
    }

    public interface ProgressSink {
        void onProgress(int pct);
    }

    private static final class Packet {
        final int cmd;
        final int arg0;
        final int arg1;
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

    public static AdbClient connect(Context ctx, String addr, LogSink logger) throws Exception {
        String host = addr.trim();
        int port = 5555;
        int colon = host.lastIndexOf(':');
        if (colon > 0) {
            port = Integer.parseInt(host.substring(colon + 1).trim());
            host = host.substring(0, colon).trim();
        }
        KeyPair kp = loadOrCreateKeyPair(ctx);
        Socket sock = new Socket();
        sock.connect(new InetSocketAddress(host, port), 10000);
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
        while (true) {
            socket.setSoTimeout(sentSig ? 90000 : 15000);
            Packet p = readPacket();
            if (p.cmd == CMD_CNXN) {
                if (p.arg1 > 0 && p.arg1 < maxData) {
                    maxData = p.arg1;
                }
                socket.setSoTimeout(180000);
                return;
            }
            if (p.cmd == CMD_AUTH) {
                if (p.arg0 != AUTH_TOKEN) {
                    throw new IOException("Unexpected ADB AUTH type: " + p.arg0);
                }
                if (!sentSig) {
                    byte[] sig = signAdbToken((RSAPrivateKey) keyPair.getPrivate(), p.data);
                    sentSig = true;
                    writePacket(CMD_AUTH, AUTH_SIGNATURE, 0, sig);
                } else {
                    byte[] pub = encodeAdbPublicKey((RSAPublicKey) keyPair.getPublic());
                    if (logger != null) {
                        logger.log("Подтвердите отладку на экране часов (нажмите «Разрешить / Всегда разрешать»)...");
                    }
                    writePacket(CMD_AUTH, AUTH_RSAPUBLICKEY, 0, pub);
                }
            }
        }
    }

    public String shell(String command) throws IOException {
        socket.setSoTimeout(180000);
        int[] ids = openStream("shell:" + command);
        int localId = ids[0];
        int remoteId = ids[1];

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        while (true) {
            Packet p = readPacket();
            if (p.arg1 != localId) continue;
            if (p.cmd == CMD_WRTE) {
                baos.write(p.data);
                writePacket(CMD_OKAY, localId, remoteId, null);
            } else if (p.cmd == CMD_CLSE) {
                writePacket(CMD_CLSE, localId, remoteId, null);
                return new String(baos.toByteArray(), StandardCharsets.UTF_8).trim();
            }
        }
    }

    public void push(String remotePath, byte[] data, ProgressSink progress) throws IOException {
        socket.setSoTimeout(300000);
        int[] ids = openStream("sync:");
        int localId = ids[0];
        int remoteId = ids[1];

        byte[] spec = (remotePath + ",33188").getBytes(StandardCharsets.UTF_8);
        ByteBuffer hdr = ByteBuffer.allocate(8 + spec.length).order(ByteOrder.LITTLE_ENDIAN);
        hdr.put("SEND".getBytes(StandardCharsets.US_ASCII));
        hdr.putInt(spec.length);
        hdr.put(spec);
        writeSync(localId, remoteId, hdr.array());

        int chunkSize = Math.min(32768, Math.max(1024, maxData - 8));
        byte[] chunkBuf = new byte[8 + chunkSize];
        System.arraycopy("DATA".getBytes(StandardCharsets.US_ASCII), 0, chunkBuf, 0, 4);

        int sent = 0;
        int total = data.length;
        int lastPct = -1;
        while (sent < total) {
            int n = Math.min(chunkSize, total - sent);
            putIntLE(chunkBuf, 4, n);
            System.arraycopy(data, sent, chunkBuf, 8, n);
            byte[] slice = (n == chunkSize) ? chunkBuf : copyOf(chunkBuf, 8 + n);
            writeSync(localId, remoteId, slice);
            sent += n;
            if (progress != null && total > 0) {
                int pct = (int) ((sent * 100L) / total);
                if (pct != lastPct && (pct % 10 == 0 || pct == 100)) {
                    lastPct = pct;
                    progress.onProgress(pct);
                }
            }
        }

        byte[] done = new byte[8];
        System.arraycopy("DONE".getBytes(StandardCharsets.US_ASCII), 0, done, 0, 4);
        putIntLE(done, 4, (int) (System.currentTimeMillis() / 1000L));
        writeSync(localId, remoteId, done);

        while (true) {
            Packet p = readPacket();
            if (p.arg1 != localId) continue;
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
        byte[] destBytes = (dest + "\0").getBytes(StandardCharsets.UTF_8);
        writePacket(CMD_OPEN, localId, 0, destBytes);
        while (true) {
            Packet p = readPacket();
            if (p.arg1 != localId) continue;
            if (p.cmd == CMD_OKAY) {
                return new int[] { localId, p.arg0 };
            }
            if (p.cmd == CMD_CLSE) {
                throw new IOException("Устройство отклонило поток " + dest);
            }
        }
    }

    private void writeSync(int localId, int remoteId, byte[] payload) throws IOException {
        writePacket(CMD_WRTE, localId, remoteId, payload);
        while (true) {
            Packet p = readPacket();
            if (p.arg1 != localId) continue;
            if (p.cmd == CMD_OKAY) return;
            if (p.cmd == CMD_CLSE) throw new IOException("sync-поток закрыт устройством");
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
        if (len > 0) {
            out.write(data);
        }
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
        bb.getInt(); // checksum
        int magic = bb.getInt();
        if (magic != (cmd ^ 0xffffffff)) {
            throw new IOException("Повреждённый заголовок ADB");
        }
        byte[] data = new byte[len];
        if (len > 0) {
            in.readFully(data);
        }
        return new Packet(cmd, arg0, arg1, data);
    }

    private static byte[] signAdbToken(RSAPrivateKey priv, byte[] token) throws Exception {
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
        BigInteger n0invBig = r32.subtract(n0.modInverse(r32));
        int n0inv = n0invBig.intValue();

        BigInteger r = BigInteger.ONE.shiftLeft(2048);
        BigInteger rr = r.multiply(r).mod(n);

        ByteBuffer buf = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(words);
        buf.putInt(n0inv);
        writeBigIntWords(buf, n, words);
        writeBigIntWords(buf, rr, words);
        buf.putInt(pub.getPublicExponent().intValue());

        String b64 = Base64.encodeToString(buf.array(), Base64.NO_WRAP);
        return (b64 + " mir-wallet-installer@android\0").getBytes(StandardCharsets.UTF_8);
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
