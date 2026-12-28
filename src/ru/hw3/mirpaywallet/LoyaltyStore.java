package ru.hw3.mirpaywallet;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Local offline storage for loyalty & discount cards (filesDir/loyalty_cards.json).
 * Zero cloud sync, atomic write, max 60 cards.
 */
public final class LoyaltyStore {
    public static final int MAX_CARDS = 60;
    public static final int MAX_QR_UTF8_BYTES = 271;
    private static final String FILE_NAME = "loyalty_cards.json";
    private static final Object LOCK = new Object();

    public static final class Card {
        public final String id;
        public final String name;
        public final String code;
        public final String format; // EAN_13, EAN_8, CODE_128, QR
        public final int bgColor;
        public final boolean darkText;

        public Card(String id, String name, String code, String format, int bgColor, boolean darkText) {
            String cid = cleanId(id, 24);
            this.id = !cid.isEmpty() ? cid : UUID.randomUUID().toString().substring(0, 8);
            this.name = cleanText(name, 36);
            this.code = cleanCode(code, 220);
            this.format = BarcodeEncoder.normalizeFormat(format, this.code);
            this.bgColor = (bgColor == 0) ? 0xFF1F2B3D : (bgColor | 0xFF000000);
            this.darkText = darkText;
        }

        public void validate() {
            if (name.isEmpty() || code.isEmpty()) {
                throw new IllegalArgumentException("Укажите название и номер карты");
            }
            if (BarcodeEncoder.FMT_QR.equals(format)) {
                if (code.getBytes(StandardCharsets.UTF_8).length > MAX_QR_UTF8_BYTES) {
                    throw new IllegalArgumentException("QR-код слишком длинный (макс. " + MAX_QR_UTF8_BYTES + " байт)");
                }
            } else if (!BarcodeEncoder.isAsciiPrintable(code)) {
                throw new IllegalArgumentException("Штрихкод поддерживает только цифры и латиницу (для кириллицы выберите QR)");
            }
        }

        public JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("name", name);
            o.put("code", code);
            o.put("format", format);
            o.put("color", String.format(java.util.Locale.US, "#%06X", bgColor & 0xFFFFFF));
            o.put("darkText", darkText);
            return o;
        }

        public static Card fromJson(JSONObject o) {
            if (o == null) return null;
            String name = cleanText(o.optString("name", ""), 36);
            String code = cleanCode(o.optString("code", ""), 220);
            if (name.isEmpty() || code.isEmpty()) return null;
            String id = cleanText(o.optString("id", ""), 24);
            String fmt = o.optString("format", BarcodeEncoder.FMT_CODE128);
            int color = parseColor(o.optString("color", "#1F2B3D"), 0xFF1F2B3D);
            boolean dark = o.optBoolean("darkText", false);
            return new Card(id, name, code, fmt, color, dark);
        }
    }

    private final File file;

    public LoyaltyStore(Context ctx) {
        this.file = new File(ctx.getApplicationContext().getFilesDir(), FILE_NAME);
    }

    public List<Card> list() {
        synchronized (LOCK) {
            try {
                return readListStrict();
            } catch (Throwable ignored) {
                return new ArrayList<>();
            }
        }
    }

    private List<Card> readListStrict() throws Exception {
        List<Card> out = new ArrayList<>();
        if (!file.exists() || file.length() == 0) return out;
        String raw = readUtf8(file);
        JSONArray arr = new JSONArray(raw);
        for (int i = 0; i < arr.length() && out.size() < MAX_CARDS; i++) {
            Card c = Card.fromJson(arr.optJSONObject(i));
            if (c != null) out.add(c);
        }
        return out;
    }

    public int count() {
        return list().size();
    }

    public Card upsert(Card card) throws Exception {
        if (card == null) throw new IllegalArgumentException("Укажите название и номер карты");
        card.validate();
        synchronized (LOCK) {
            List<Card> items = readListStrict();
            int idx = -1;
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).id.equals(card.id)) {
                    idx = i;
                    break;
                }
            }
            if (idx >= 0) {
                items.set(idx, card);
            } else {
                if (items.size() >= MAX_CARDS) {
                    throw new IllegalStateException("Достигнут лимит карт (" + MAX_CARDS + ")");
                }
                items.add(0, card);
            }
            save(items);
            return card;
        }
    }

    public boolean delete(String id) throws Exception {
        String cid = cleanId(id, 24);
        if (cid.isEmpty()) return false;
        synchronized (LOCK) {
            List<Card> items = readListStrict();
            boolean removed = false;
            for (int i = items.size() - 1; i >= 0; i--) {
                if (items.get(i).id.equals(cid)) {
                    items.remove(i);
                    removed = true;
                }
            }
            if (removed) save(items);
            return removed;
        }
    }

    public boolean move(String id, int delta) throws Exception {
        String cid = cleanId(id, 24);
        if (cid.isEmpty() || delta == 0) return false;
        synchronized (LOCK) {
            List<Card> items = readListStrict();
            int idx = -1;
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).id.equals(cid)) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) return false;
            int target = idx + (delta < 0 ? -1 : 1);
            if (target < 0 || target >= items.size()) return false;
            Card c = items.remove(idx);
            items.add(target, c);
            save(items);
            return true;
        }
    }

    public boolean moveToTop(String id) throws Exception {
        String cid = cleanId(id, 24);
        if (cid.isEmpty()) return false;
        synchronized (LOCK) {
            List<Card> items = readListStrict();
            int idx = -1;
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).id.equals(cid)) {
                    idx = i;
                    break;
                }
            }
            if (idx <= 0) return false;
            Card c = items.remove(idx);
            items.add(0, c);
            save(items);
            return true;
        }
    }

    public boolean reorder(List<String> orderedIds) throws Exception {
        if (orderedIds == null || orderedIds.isEmpty()) return false;
        synchronized (LOCK) {
            List<Card> items = readListStrict();
            if (items.size() <= 1) return false;
            java.util.Map<String, Card> byId = new java.util.LinkedHashMap<>();
            for (Card c : items) {
                byId.put(c.id, c);
            }
            List<Card> reordered = new ArrayList<>(items.size());
            for (String id : orderedIds) {
                String cid = cleanId(id, 24);
                if (cid.isEmpty()) continue;
                Card c = byId.remove(cid);
                if (c != null) reordered.add(c);
            }
            reordered.addAll(byId.values());
            save(reordered);
            return true;
        }
    }

    public int importJson(JSONArray arr, boolean replace) throws Exception {
        if (arr == null) throw new IllegalArgumentException("Пустой список карт");
        List<Card> incoming = new ArrayList<>();
        for (int i = 0; i < arr.length() && incoming.size() < MAX_CARDS; i++) {
            Card c = Card.fromJson(arr.optJSONObject(i));
            if (c == null) continue;
            try {
                c.validate();
                incoming.add(c);
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (replace && incoming.isEmpty()) {
            throw new IllegalArgumentException("В файле не найдено корректных карт");
        }
        synchronized (LOCK) {
            List<Card> items = replace ? new ArrayList<>() : readListStrict();
            java.util.Set<String> usedIds = new java.util.HashSet<>();
            for (Card ex : items) usedIds.add(ex.id);
            int added = 0;
            for (Card c : incoming) {
                if (items.size() >= MAX_CARDS) break;
                boolean dup = false;
                for (Card ex : items) {
                    if (ex.name.equalsIgnoreCase(c.name) && ex.code.equals(c.code)) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) {
                    Card toAdd = usedIds.contains(c.id)
                            ? new Card("", c.name, c.code, c.format, c.bgColor, c.darkText)
                            : c;
                    usedIds.add(toAdd.id);
                    items.add(toAdd);
                    added++;
                }
            }
            save(items);
            return added;
        }
    }

    public JSONArray toJsonArray() throws Exception {
        synchronized (LOCK) {
            JSONArray arr = new JSONArray();
            for (Card c : list()) {
                arr.put(c.toJson());
            }
            return arr;
        }
    }

    private void save(List<Card> items) throws Exception {
        JSONArray arr = new JSONArray();
        for (Card c : items) arr.put(c.toJson());
        byte[] bytes = arr.toString().getBytes(StandardCharsets.UTF_8);
        File tmp = new File(file.getParentFile(), FILE_NAME + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(bytes);
            fos.getFD().sync();
        }
        if (!tmp.renameTo(file)) {
            try (FileOutputStream fos = new FileOutputStream(file)) {
                fos.write(bytes);
                fos.getFD().sync();
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    private static String readUtf8(File f) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) > 0 && baos.size() < 256 * 1024) {
                baos.write(buf, 0, n);
            }
        }
        return new String(baos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String cleanId(String s, int maxLen) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length() && sb.length() < maxLen; i++) {
            char c = s.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '-' || c == '_') {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String cleanText(String s, int maxLen) {
        if (s == null) return "";
        String t = s.replace('\r', ' ').replace('\n', ' ').trim();
        return t.length() > maxLen ? t.substring(0, maxLen) : t;
    }

    private static String cleanCode(String s, int maxLen) {
        if (s == null) return "";
        String t = s.replace("\r", "").replace("\n", "").trim();
        return t.length() > maxLen ? t.substring(0, maxLen) : t;
    }

    public static int parseColor(String hex, int fallback) {
        if (hex == null) return fallback;
        String s = hex.trim();
        if (s.startsWith("#")) s = s.substring(1);
        if (s.length() == 6 && s.matches("[0-9a-fA-F]{6}")) {
            return (int) (0xFF000000L | Long.parseLong(s, 16));
        }
        return fallback;
    }
}
