package ru.hw3.mirpaywallet;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

/**
 * Pure-Java zero-dependency 1D & 2D barcode encoder for loyalty cards:
 * - EAN-13 (ISO/IEC 15420)
 * - EAN-8  (ISO/IEC 15420)
 * - CODE 128 (ISO/IEC 15417) with automatic Code C digit-pair compression for compact, thick bars
 * - QR (delegates to QrEncoder)
 */
public final class BarcodeEncoder {
    public static final String FMT_EAN13 = "EAN_13";
    public static final String FMT_EAN8 = "EAN_8";
    public static final String FMT_CODE128 = "CODE_128";
    public static final String FMT_QR = "QR";

    private static final String[] EAN_L = {
            "0001101", "0011001", "0010011", "0111101", "0100011",
            "0110001", "0101111", "0111011", "0110111", "0001011"
    };
    private static final String[] EAN_G = {
            "0100111", "0110011", "0011011", "0100001", "0011101",
            "0111001", "0000101", "0010001", "0001001", "0010111"
    };
    private static final String[] EAN_R = {
            "1110010", "1100110", "1101100", "1000010", "1011100",
            "1001110", "1010000", "1000100", "1001000", "1110100"
    };
    private static final String[] EAN13_PARITY = {
            "LLLLLL", "LLGLGG", "LLGGLG", "LLGGGL", "LGLLGG",
            "LGGLLG", "LGGGLL", "LGLGLG", "LGLGGL", "LGGLGL"
    };

    // Standard Code 128 module width patterns (indices 0..106; 106 = STOP with 7 elements)
    private static final String[] CODE128_PATTERNS = {
            "212222", "222122", "222221", "121223", "121322", "131222", "122213", "122312", "132212", "221213",
            "221312", "231212", "112232", "122132", "122231", "113222", "123122", "123221", "223211", "221132",
            "221231", "213212", "223112", "312131", "311222", "321122", "321221", "312212", "322112", "322211",
            "212123", "212321", "232121", "111323", "131123", "131321", "112313", "132113", "132311", "211313",
            "231113", "231311", "112133", "112331", "132131", "113123", "113321", "133121", "313121", "211331",
            "231131", "213113", "213311", "213131", "311123", "311321", "331121", "312113", "312311", "332111",
            "314111", "221411", "431111", "111224", "111422", "121124", "121421", "141122", "141221", "112214",
            "112412", "122114", "122411", "142112", "142211", "241211", "221114", "413111", "241112", "134111",
            "111242", "121142", "121241", "114212", "124112", "124211", "411212", "421112", "421211", "212141",
            "214121", "412121", "111143", "111341", "131141", "114113", "114311", "411113", "411311", "113141",
            "114131", "311141", "411131", "211412", "211214", "211232", "2331112"
    };

    private BarcodeEncoder() {}

    public static String normalizeFormat(String format, String code) {
        String f = (format == null) ? "" : format.trim().toUpperCase(java.util.Locale.US);
        if (FMT_QR.equals(f)) return FMT_QR;
        String clean = (code == null) ? "" : code.trim();
        if (FMT_EAN13.equals(f) && isDigits(clean) && (clean.length() == 12 || clean.length() == 13)) {
            return FMT_EAN13;
        }
        if (FMT_EAN8.equals(f) && isDigits(clean) && (clean.length() == 7 || clean.length() == 8)) {
            return FMT_EAN8;
        }
        if (FMT_CODE128.equals(f)) return FMT_CODE128;
        // Auto-detect when unspecified or mismatched
        if (isDigits(clean)) {
            if (clean.length() == 13 && validEanCheckDigit(clean)) return FMT_EAN13;
            if (clean.length() == 8 && validEanCheckDigit(clean)) return FMT_EAN8;
        }
        return FMT_CODE128;
    }

    public static boolean isDigits(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    public static int computeEanCheckDigit(String digitsWithoutCheck) {
        int sum = 0;
        int len = digitsWithoutCheck.length();
        for (int i = 0; i < len; i++) {
            int d = digitsWithoutCheck.charAt(len - 1 - i) - '0';
            sum += (i % 2 == 0) ? (d * 3) : d;
        }
        return (10 - (sum % 10)) % 10;
    }

    public static boolean validEanCheckDigit(String fullDigits) {
        if (!isDigits(fullDigits) || fullDigits.length() < 2) return false;
        int expected = computeEanCheckDigit(fullDigits.substring(0, fullDigits.length() - 1));
        return (fullDigits.charAt(fullDigits.length() - 1) - '0') == expected;
    }

    /** Encodes a 1D barcode into a boolean[] of black/white modules (without quiet zone). */
    public static boolean[] encode1D(String format, String rawCode) {
        String fmt = normalizeFormat(format, rawCode);
        String code = rawCode == null ? "" : rawCode.trim();
        if (FMT_EAN13.equals(fmt)) {
            return encodeEan13(code);
        }
        if (FMT_EAN8.equals(fmt)) {
            return encodeEan8(code);
        }
        return encodeCode128(code);
    }

    private static boolean[] encodeEan13(String digits) {
        String full = (digits.length() == 12) ? (digits + computeEanCheckDigit(digits)) : digits;
        if (full.length() != 13 || !isDigits(full)) {
            return encodeCode128(digits);
        }
        StringBuilder bits = new StringBuilder(95);
        bits.append("101"); // Left guard
        int first = full.charAt(0) - '0';
        String parity = EAN13_PARITY[first];
        for (int i = 1; i <= 6; i++) {
            int d = full.charAt(i) - '0';
            bits.append(parity.charAt(i - 1) == 'L' ? EAN_L[d] : EAN_G[d]);
        }
        bits.append("01010"); // Center guard
        for (int i = 7; i <= 12; i++) {
            int d = full.charAt(i) - '0';
            bits.append(EAN_R[d]);
        }
        bits.append("101"); // Right guard
        return toBits(bits);
    }

    private static boolean[] encodeEan8(String digits) {
        String full = (digits.length() == 7) ? (digits + computeEanCheckDigit(digits)) : digits;
        if (full.length() != 8 || !isDigits(full)) {
            return encodeCode128(digits);
        }
        StringBuilder bits = new StringBuilder(67);
        bits.append("101");
        for (int i = 0; i < 4; i++) {
            bits.append(EAN_L[full.charAt(i) - '0']);
        }
        bits.append("01010");
        for (int i = 4; i < 8; i++) {
            bits.append(EAN_R[full.charAt(i) - '0']);
        }
        bits.append("101");
        return toBits(bits);
    }

    /**
     * Code 128 encoder with automatic Code C compression for even-length/long digit runs
     * (makes 16-digit X5/Magnit card numbers ~2x wider per bar -> scans effortlessly on watch screens).
     */
    private static boolean[] encodeCode128(String text) {
        StringBuilder clean = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 32 && c <= 126) clean.append(c);
        }
        String s = clean.length() > 0 ? clean.toString() : "0";

        int[] codes = new int[s.length() * 2 + 8];
        int count = 0;
        int mode = 0; // 0 = unset, 1 = B, 2 = C
        int pos = 0;
        int n = s.length();

        while (pos < n) {
            int digitRun = countDigitsFrom(s, pos);
            boolean useC = (mode == 2 && digitRun >= 2)
                    || (mode != 2 && (digitRun >= 4 || (digitRun >= 2 && pos == 0 && digitRun == n)));
            if (useC) {
                if (mode == 0) {
                    codes[count++] = 105; // Start C
                } else if (mode != 2) {
                    codes[count++] = 99; // Switch to C
                }
                mode = 2;
                int val = (s.charAt(pos) - '0') * 10 + (s.charAt(pos + 1) - '0');
                codes[count++] = val;
                pos += 2;
            } else {
                if (mode == 0) {
                    codes[count++] = 104; // Start B
                } else if (mode != 1) {
                    codes[count++] = 100; // Switch to B
                }
                mode = 1;
                codes[count++] = s.charAt(pos) - 32;
                pos++;
            }
        }

        int checksum = codes[0];
        for (int i = 1; i < count; i++) {
            checksum += codes[i] * i;
        }
        codes[count++] = checksum % 103;
        codes[count++] = 106; // STOP

        StringBuilder bits = new StringBuilder(count * 12);
        for (int i = 0; i < count; i++) {
            String pat = CODE128_PATTERNS[codes[i]];
            boolean bar = true;
            for (int j = 0; j < pat.length(); j++) {
                int w = pat.charAt(j) - '0';
                for (int k = 0; k < w; k++) bits.append(bar ? '1' : '0');
                bar = !bar;
            }
        }
        return toBits(bits);
    }

    private static int countDigitsFrom(String s, int start) {
        int i = start;
        while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9') i++;
        return i - start;
    }

    private static boolean[] toBits(StringBuilder sb) {
        boolean[] out = new boolean[sb.length()];
        for (int i = 0; i < sb.length(); i++) out[i] = sb.charAt(i) == '1';
        return out;
    }

    /** Renders crisp black-on-white bitmap for either 1D barcode or 2D QR code. */
    public static Bitmap renderCardCode(String format, String code, int maxW, int maxH) {
        String fmt = normalizeFormat(format, code);
        if (FMT_QR.equals(fmt)) {
            int side = Math.min(maxW, maxH);
            return QrEncoder.renderBitmap(code, side);
        }
        boolean[] modules = encode1D(fmt, code);
        int quiet = 8; // generous white quiet zone on left & right for POS scanners
        int totalMods = modules.length + quiet * 2;
        float modW = (float) maxW / (float) totalMods;
        int imgW = Math.max(totalMods, maxW);
        int imgH = Math.max(60, maxH);

        Bitmap bmp = Bitmap.createBitmap(imgW, imgH, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.WHITE);
        Paint p = new Paint();
        p.setColor(Color.BLACK);
        p.setAntiAlias(false);

        int padY = Math.max(6, imgH / 12);
        // Use exact integer module scaling when possible to avoid anti-alias blur
        int intScale = imgW / totalMods;
        if (intScale >= 1) {
            int drawnW = totalMods * intScale;
            int offsetX = (imgW - drawnW) / 2;
            for (int i = 0; i < modules.length; i++) {
                if (modules[i]) {
                    int x0 = offsetX + (quiet + i) * intScale;
                    c.drawRect(x0, padY, x0 + intScale, imgH - padY, p);
                }
            }
        } else {
            for (int i = 0; i < modules.length; i++) {
                if (modules[i]) {
                    float x0 = (quiet + i) * modW;
                    c.drawRect(x0, padY, x0 + Math.max(1f, modW), imgH - padY, p);
                }
            }
        }
        return bmp;
    }
}
