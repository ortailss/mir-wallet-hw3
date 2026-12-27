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
    private static final String FILE_NAME = "loyalty_cards.json";

    public static final class Card {
        public final String id;
        public final String name;
        public final String code;
        public final String format; // EAN_13, EAN_8, CODE_128, QR
        public final int bgColor;
        public final boolean darkText;

        public Card(String id, String name, String code, String format, int bgColor, boolean darkText) {
            this.id = (id != null && !id.isEmpty()) ? id : UUID.randomUUID().toString().substring(0, 8);
            this.name = cleanText(name, 36);
            this.code = cleanCode(code, 220);
            this.format = BarcodeEncoder.normalizeFormat(format, this.code);
            this.bgColor = (bgColor == 0) ? 0xFF1F2B3D : (bgColor | 0xFF000000);
            this.darkText = darkText;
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

    public synchronized List<Card> list() {
        List<Card> out = new ArrayList<>();
        if (!file.exists()) return out;
        try {
            String raw = readUtf8(file);
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length() && out.size() < MAX_CARDS; i++) {
                Card c = Card.fromJson(arr.optJSONObject(i));
                if (c != null) out.add(c);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public synchronized int count() {
        return list().size();
    }

    public synchronized Card upsert(Card card) throws Exception {
        if (card == null || card.name.isEmpty() || card.code.isEmpty()) {
            throw new IllegalArgumentException("Укажите название и номер карты");
        }
        List<Card> items = list();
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

    public synchronized boolean delete(String id) throws Exception {
        if (id == null || id.isEmpty()) return false;
        List<Card> items = list();
        boolean removed = false;
        for (int i = items.size() - 1; i >= 0; i--) {
            if (items.get(i).id.equals(id)) {
                items.remove(i);
                removed = true;
            }
        }
        if (removed) save(items);
        return removed;
    }

    public synchronized boolean move(String id, int delta) throws Exception {
        if (id == null || delta == 0) return false;
        List<Card> items = list();
        int idx = -1;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id.equals(id)) {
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

    public synchronized boolean reorder(List<String> orderedIds) throws Exception {
        if (orderedIds == null || orderedIds.isEmpty()) return false;
        List<Card> items = list();
        if (items.size() <= 1) return false;
        java.util.Map<String, Card> byId = new java.util.LinkedHashMap<>();
        for (Card c : items) {
            byId.put(c.id, c);
        }
        List<Card> reordered = new ArrayList<>(items.size());
        for (String id : orderedIds) {
            if (id == null) continue;
            Card c = byId.remove(id);
            if (c != null) reordered.add(c);
        }
        // Preserve any cards not mentioned in orderedIds (prevents accidental loss)
        reordered.addAll(byId.values());
        save(reordered);
        return true;
    }

    public synchronized int importJson(JSONArray arr, boolean replace) throws Exception {
        if (arr == null) throw new IllegalArgumentException("Пустой список карт");
        List<Card> items = replace ? new ArrayList<>() : list();
        int added = 0;
        for (int i = 0; i < arr.length() && items.size() < MAX_CARDS; i++) {
            Card c = Card.fromJson(arr.optJSONObject(i));
            if (c == null) continue;
            boolean dup = false;
            for (Card ex : items) {
                if (ex.name.equalsIgnoreCase(c.name) && ex.code.equals(c.code)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                items.add(c);
                added++;
            }
        }
        save(items);
        return added;
    }

    public synchronized JSONArray toJsonArray() throws Exception {
        JSONArray arr = new JSONArray();
        for (Card c : list()) {
            arr.put(c.toJson());
        }
        return arr;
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
