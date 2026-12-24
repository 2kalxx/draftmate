package dev.draftmate;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import java.nio.FloatBuffer;
import java.util.*;

/**
 * Finds heroes in a screenshot, fully on the device. No Android classes, so the same code runs in desktop tests.
 * LOADING: hero names printed under the ten cards, top row = own team. Reliable, treated as confirmed.
 * DRAFT: portraits in the enemy and ally columns. Treated as a guess until the loading screen.
 * Text next to draft slots is ignored: players can be nicknamed after heroes.
 */
final class Vision {
    static final int NONE = 0, DRAFT = 1, LOADING = 2, SCORE = 3, SHOP = 4;
    static final class Result {
        int phase = NONE;
        final int[] allies = new int[5], foes = new int[5];
        int me; // the user's own hero, when known
        final List<List<String>> foeItems = new ArrayList<List<String>>(); // scoreboard: per enemy, same order as foes
        final List<String> own = new ArrayList<String>(), build = new ArrayList<String>(); // items the user has; the build active in the game's shop
        String nick = ""; // the user's player name, read in the draft
        int count(int[] a) { int n = 0; for (int x : a) if (x != 0) n++; return n; }
    }
    static final class Text {
        final String s; final float x, y, h;
        Text(String s, float x, float y, float h) { this.s = s; this.x = x; this.y = y; this.h = h; }
    }

    private final OrtEnvironment env;
    private final OrtSession det, rec;
    private final String[] chars;
    private final int[] ids;
    private final String[] names;
    private final Portraits portraits;
    private final Items items;

    /** sheet: one row per hero, face left and half body right, each tile 96x96. */
    Vision(byte[] detModel, byte[] recModel, String charList, int[] ids, String[] names, int[] sheet, int[] itemSheet, String[] itemKeys) throws Exception {
        items = new Items(itemSheet, itemKeys);
        env = OrtEnvironment.getEnvironment();
        OrtSession.SessionOptions o = new OrtSession.SessionOptions();
        o.setIntraOpNumThreads(2);
        det = env.createSession(detModel, o);
        rec = env.createSession(recModel, o);
        chars = charList.split("\n", -1);
        this.ids = ids;
        this.names = new String[names.length];
        for (int i = 0; i < names.length; i++) this.names[i] = norm(names[i]);
        portraits = new Portraits(sheet, sheet.length / (2 * Portraits.T * Portraits.T)); // heroes past the sheet are matched by name only
    }
    void close() { try { det.close(); rec.close(); } catch (Exception e) { /* shutting down */ } }

    /** beforeMatch: also look for the draft and the loading screen. The scoreboard and shop are recognised by a few pixels first, so checking for them costs nothing. */
    Result scan(int[] px, int w, int h, boolean beforeMatch) throws Exception {
        Result r = new Result();
        if (w < h * 1.3) return r; // the game is always landscape
        if (isScore(px, w, h)) { score(px, w, h, r); return r; }
        if (isShop(px, w, h)) { shop(px, w, h, r); return r; }
        if (!beforeMatch) return r;
        if (loading(names(px, w, h), px, w, h, r)) { r.phase = LOADING; return r; }
        // Comparing portraits is slow. The user's yellow name says cheaply whether this is a draft at all.
        int own = ownSlot(px, w, h);
        if (own < 0 || (r.nick = nick(px, w, h, own)) == null) return r;
        portraits.match(px, w, h, true, r.foes, ids);
        portraits.match(px, w, h, false, r.allies, ids);
        dedupe(r);
        r.me = r.allies[own];
        r.phase = DRAFT; // also without a known hero: skins can hide them all
        return r;
    }

    /* ---------- scoreboard and shop, both anchored to the middle of the screen; measured on a phone, December 2026 ---------- */
    /** Average colour of a strip given in screen heights from the middle: red, green, blue and the largest spread. */
    private static float[] strip(int[] px, int w, int h, float x0, float x1, float y0, float y1) {
        double[] m = new double[3], q = new double[3]; int n = 0;
        for (int y = (int) (y0 * h); y < y1 * h && y < h; y++) for (int x = Math.max(0, (int) (w / 2f + x0 * h)), e = Math.min(w, (int) (w / 2f + x1 * h)); x < e; x += 2) {
            int p = px[y * w + x]; n++;
            for (int c = 0; c < 3; c++) { int v = p >> (16 - 8 * c) & 255; m[c] += v; q[c] += v * v; }
        }
        float[] o = new float[4];
        for (int c = 0; c < 3 && n > 0; c++) { o[c] = (float) (m[c] / n); o[3] = Math.max(o[3], (float) Math.sqrt(Math.max(0, q[c] / n - m[c] / n * m[c] / n))); }
        return o;
    }
    private static boolean isScore(int[] px, int w, int h) {
        float[] a = strip(px, w, h, -.8f, -.1f, .15f, .158f), b = strip(px, w, h, .1f, .8f, .15f, .158f);
        return a[2] > a[0] + 50 && a[3] < 20 && b[0] > b[2] + 25 && b[0] > b[1] + 35 && b[3] < 16;
    }
    private static boolean isShop(int[] px, int w, int h) {
        for (float y : new float[]{.866f, .929f}) {
            float[] a = strip(px, w, h, -.85f, -.68f, y, y + .006f);
            if (a[3] > 16 || a[2] < 160 || a[2] < a[0] + 90 || a[1] < a[0] + 45 || a[2] < a[1] + 25) return false;
        }
        return true;
    }
    private static final float ROW = .1281f, NAMES = .3167f, SLOTS = .3511f;
    private static final float[] SLOT = {.0556f, .131f, .2056f, .281f, .3556f, .43f};
    private void score(int[] px, int w, int h, Result r) throws Exception {
        List<Text> t = read(px, w, h, Math.max(0, (int) (w / 2f + .39f * h)), (int) (h * .27f), (int) (h * .3f), (int) (h * .6f));
        t.addAll(read(px, w, h, Math.max(0, (int) (w / 2f - .69f * h)), (int) (h * .27f), (int) (h * .3f), (int) (h * .6f)));
        for (Text a : t) {
            float at = (a.y / h - NAMES) / ROW; int row = Math.round(at), i = hero(a.s);
            if (i < 0 || row < 0 || row > 4 || Math.abs(at - row) > .11f) continue; // the player name stands .22 rows higher
            (a.x > w / 2f ? r.foes : r.allies)[row] = ids[i];
        }
        if (r.count(r.foes) < 3) return;
        int own = -1; float best = 0, second = 0; // the user's row is lit up
        for (int i = 0; i < 5; i++) {
            float y = SLOTS + ROW * i, b = strip(px, w, h, -.02f, -.006f, y - .045f, y + .03f)[2];
            if (b > best) { second = best; best = b; own = i; } else if (b > second) second = b;
        }
        for (int i = 0; i < 5; i++) {
            List<String> l = new ArrayList<String>();
            for (float x : SLOT) { String k = items.find(px, w, h, w / 2f + x * h, (SLOTS + ROW * i) * h); if (k != null) l.add(k); }
            r.foeItems.add(l);
        }
        if (own >= 0 && best > second * 1.25f) {
            r.me = r.allies[own];
            for (float x : SLOT) { String k = items.find(px, w, h, w / 2f - x * h, (SLOTS + ROW * own) * h); if (k != null) r.own.add(k); }
        }
        r.phase = SCORE;
    }
    private static final float[] BAG = {-.563f, -.4625f, -.362f, -.261f, -.161f, -.0605f};
    /** The named items of the "Recommended" page in the shop's simple mode, wherever the list stands, and the items the user owns.
        The game may pin a tip for one enemy ("For Vexana") above the list: that item is not part of the build. */
    private void shop(int[] px, int w, int h, Result r) throws Exception {
        List<Text> t = read(px, w, h, Math.max(0, (int) (w / 2f - .49f * h)), (int) (h * .135f), (int) (h * .5f), (int) (h * .675f));
        Collections.sort(t, new Comparator<Text>() { @Override public int compare(Text a, Text b) { return Float.compare(a.y, b.y); } });
        float top = 0;
        for (Text a : t) if (a.y < .31f * h && a.y > .25f * h && a.x < w / 2f - .2f * h && a.s.trim().startsWith("For")) top = .325f * h;
        final List<Object[]> hits = new ArrayList<Object[]>(); // y, column, key
        for (int col = 0; col < 2; col++) {
            StringBuilder all = new StringBuilder(); List<float[]> at = new ArrayList<float[]>(); // names may break over two lines
            for (Text a : t) if (a.y >= top && (a.x < w / 2f - .2f * h ? 0 : 1) == col) { at.add(new float[]{all.length(), a.y}); all.append(norm(a.s)); }
            for (int wrong = 0; wrong < 2; wrong++) for (String k : items.longFirst) {
                String n = norm(k); int p = n.length() < 6 + 2 * wrong ? -1 : near(all, n, wrong);
                if (p < 0) continue;
                float y = 0; for (float[] a : at) if (a[0] <= p) y = a[1];
                hits.add(new Object[]{y, col, k});
                for (int i = p; i < Math.min(all.length(), p + n.length()); i++) all.setCharAt(i, '#');
            }
        }
        final float rowGap = .12f * h;
        Collections.sort(hits, new Comparator<Object[]>() { @Override public int compare(Object[] a, Object[] b) { // rows, then columns
            int d = Math.round(((Float) a[0] - (Float) b[0]) / rowGap); return d != 0 ? d : (Integer) a[1] - (Integer) b[1]; } });
        boolean boots = false;
        for (Object[] o : hits) { r.build.add((String) o[2]); boots |= ((String) o[2]).endsWith("boots"); }
        for (float x : BAG) { String k = items.find(px, w, h, w / 2f + x * h, .8875f * h, .0405f); if (k != null) r.own.add(k); }
        if (!boots) for (String k : r.own) if (k.endsWith("boots") && k.length() > 5) { r.build.add(0, k); break; } // scrolled out of view
        while (r.build.size() > 6) r.build.remove(6);
        if (r.build.size() >= 3 || !r.own.isEmpty()) r.phase = SHOP;
    }
    /** First place where the name appears with at most the given number of wrong, missing or extra letters, or -1. */
    private static int near(CharSequence s, String n, int wrong) {
        if (wrong == 0) return s.toString().indexOf(n);
        for (int p = 0; p + n.length() - 1 <= s.length(); p++) {
            int i = 0; while (i < n.length() && p + i < s.length() && s.charAt(p + i) == n.charAt(i)) i++;
            if (i == 0) continue;
            if (same(s, p + i + 1, n, i + 1) || same(s, p + i, n, i + 1) || same(s, p + i + 1, n, i)) return p;
        }
        return -1;
    }
    private static boolean same(CharSequence s, int p, String n, int i) {
        for (; i < n.length(); i++, p++) if (p >= s.length() || s.charAt(p) != n.charAt(i)) return false;
        return true;
    }
    static final class Items {
        private static final int T = 40, N = 24;
        private static final float MIN = .8f, MARGIN = .12f;
        final String[] keys, longFirst;
        private final float[][][] all;
        private static final int[] USE;
        static { // a disc without the corner where the game draws a badge on blessed boots
            int[] u = new int[N * N]; int n = 0;
            for (int y = 0; y < N; y++) for (int x = 0; x < N; x++) {
                float a = 2f * x / (N - 1) - 1, b = 2f * y / (N - 1) - 1;
                if (a * a + b * b < .72f && !(a > .15f && b < -.1f)) u[n++] = y * N + x;
            }
            USE = Arrays.copyOf(u, n);
        }
        Items(int[] sheet, String[] keys) {
            longFirst = keys.clone();
            Arrays.sort(longFirst, new Comparator<String>() { @Override public int compare(String a, String b) { return b.length() - a.length(); } });
            this.keys = keys; all = new float[keys.length][3][];
            for (int i = 0; i < keys.length; i++) for (int z = 0; z < 3; z++) { float in = T * .05f * z; all[i][z] = cut(sheet, T, in, i * T + in, T - 2 * in, 0); }
        }
        /** Normalised colours of the disc, or null when it is nearly flat: an empty slot. */
        private static float[] cut(int[] px, int w, float x, float y, float size, float flat) {
            float[] o = new float[USE.length * 3]; int H = px.length / w; float step = size / N;
            for (int k = 0; k < USE.length; k++) {
                float x0 = x + USE[k] % N * step, y0 = y + USE[k] / N * step; int r = 0, g = 0, b = 0;
                for (int v = 0; v < 2; v++) for (int u = 0; u < 2; u++) {
                    int p = px[Math.max(0, Math.min(H - 1, (int) (y0 + step * (v + .5f) / 2))) * w + Math.max(0, Math.min(w - 1, (int) (x0 + step * (u + .5f) / 2)))];
                    r += p >> 16 & 255; g += p >> 8 & 255; b += p & 255;
                }
                o[k * 3] = r / 4f; o[k * 3 + 1] = g / 4f; o[k * 3 + 2] = b / 4f;
            }
            float s = 0;
            for (int c = 0; c < 3; c++) {
                float m = 0; for (int i = c; i < o.length; i += 3) m += o[i]; m /= USE.length;
                for (int i = c; i < o.length; i += 3) { o[i] -= m; s += o[i] * o[i]; }
            }
            if (s / o.length < flat) return null;
            float f = s < 1e-3f ? 0 : (float) (1 / Math.sqrt(s));
            for (int i = 0; i < o.length; i++) o[i] *= f;
            return o;
        }
        String find(int[] px, int w, int h, float cx, float cy) { return find(px, w, h, cx, cy, .0285f); }
        String find(int[] px, int w, int h, float cx, float cy, float half) {
            float q = half * h, d = .002f * h; float[] top = new float[keys.length];
            for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) {
                float[] v = cut(px, w, cx - q + i * d, cy - q + j * d, 2 * q, 250);
                if (v == null) return null;
                for (int k = 0; k < keys.length; k++) for (float[] t : all[k]) top[k] = Math.max(top[k], Portraits.dot(v, t));
            }
            int a = 0; for (int i = 1; i < top.length; i++) if (top[i] > top[a]) a = i;
            float b = 0; for (int i = 0; i < top.length; i++) if (i != a) b = Math.max(b, top[i]);
            return top[a] >= MIN && top[a] - b >= MARGIN ? keys[a] : null;
        }
    }

    /* ---------- names to heroes ---------- */
    static String norm(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).toLowerCase(Locale.ROOT).toCharArray()) {
            if (c == '0') c = 'o'; else if (c == '1' || c == '|') c = 'l';
            if (c >= 'a' && c <= 'z' || c >= '2' && c <= '9') b.append(c); // keep digits: "Miya99" is a player, not Miya
        }
        return b.toString();
    }
    /** Index of the hero whose name this is, or -1. Long names tolerate a misread letter, short ones do not. */
    int hero(String text) {
        String t = norm(text);
        if (t.matches(".*[2-9].*")) return -1;
        int best = -1, bd = 99; boolean tie = false;
        for (int i = 0; i < names.length; i++) {
            int d = distance(t, names[i]);
            if (d < bd) { bd = d; best = i; tie = false; } else if (d == bd) tie = true;
        }
        int allow = t.length() >= 9 ? 2 : t.length() >= 5 ? 1 : 0;
        return best >= 0 && bd <= allow && (!tie || bd == 0) ? best : -1;
    }
    private static int distance(String a, String b) {
        if (Math.abs(a.length() - b.length()) > 2) return 99;
        int[] p = new int[b.length() + 1];
        for (int j = 0; j < p.length; j++) p[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int prev = p[0]; p[0] = i;
            for (int j = 1; j < p.length; j++) {
                int t = p[j];
                p[j] = Math.min(Math.min(p[j], p[j - 1]) + 1, prev + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                prev = t;
            }
        }
        return p[b.length()];
    }

    /** Two rows of up to five spread-out names, far apart: that is the loading screen, not the hero list. */
    private boolean loading(List<Text> texts, int[] px, int w, int h, Result out) {
        List<float[]> f = new ArrayList<float[]>(); // hero index, x, y
        for (Text t : texts) { int i = hero(t.s); if (i >= 0) f.add(new float[]{i, t.x, t.y}); }
        if (f.size() < 6) return false;
        List<List<float[]>> rows = new ArrayList<List<float[]>>();
        Collections.sort(f, by(2));
        for (float[] a : f) {
            List<float[]> last = rows.isEmpty() ? null : rows.get(rows.size() - 1);
            // The player name is printed .035 below the hero name. Someone called "nana" must not end up in the row of heroes.
            if (last != null && a[2] - last.get(0)[2] < h * .022f) last.add(a);
            else { List<float[]> n = new ArrayList<float[]>(); n.add(a); rows.add(n); }
        }
        // The hero list has many full rows. Players nicknamed after heroes add short rows. Neither may decide the result.
        List<float[]> top = null, low = null; int full = 0, most = 0;
        for (List<float[]> r : rows) { if (r.size() > 5) return false; if (r.size() >= 4) full++; }
        if (full > 2) return false;
        for (int i = 0; i < rows.size(); i++) for (int j = i + 1; j < rows.size(); j++) {
            int n = rows.get(i).size() + rows.get(j).size();
            if (n > most && rows.get(j).get(0)[2] - rows.get(i).get(0)[2] >= h * .28f) { most = n; top = rows.get(i); low = rows.get(j); }
        }
        if (most < 6 || Math.min(top.size(), low.size()) < 2) return false;
        rows = Arrays.asList(top, low);
        for (List<float[]> row : rows) {
            Collections.sort(row, by(1));
            for (int i = 1; i < row.size(); i++) if (row.get(i)[1] - row.get(i - 1)[1] < w * .08f) return false;
        }
        // Either team can be on top. Enemy cards have red frames and bars, the user's team blue ones.
        boolean foesOnTop = red(px, w, h, top) > red(px, w, h, low);
        int[] up = foesOnTop ? out.foes : out.allies, down = foesOnTop ? out.allies : out.foes;
        for (int i = 0; i < top.size(); i++) up[i] = ids[(int) top.get(i)[0]];
        for (int i = 0; i < low.size(); i++) down[i] = ids[(int) low.get(i)[0]];
        String me = norm(nick);
        int bd = me.length() < 3 ? 0 : 1 + me.length() / 4;
        for (float[] c : foesOnTop ? low : top) for (Text t : texts) {
            float dy = t.y - c[2];
            if (dy < h * .02f || dy > h * .05f || Math.abs(t.x - c[1]) > w * .05f) continue; // the player name under this hero
            int d = distance(norm(t.s), me);
            if (d < bd) { bd = d; out.me = ids[(int) c[0]]; }
        }
        if (out.me == 0) out.me = coloured(px, w, h, foesOnTop ? low : top);
        return true;
    }
    /** The game prints the user's own name in green and the others in white. A badge behind it often makes it unreadable, the colour stays. */
    private int coloured(int[] px, int w, int h, List<float[]> team) {
        int best = 0, most = 0, second = 0;
        for (float[] c : team) {
            int n = 0, y1 = Math.min(h, (int) (c[2] + h * .047f)), x1 = Math.min(w, (int) (c[1] + h * .12f));
            for (int y = (int) (c[2] + h * .022f); y < y1; y++) for (int x = Math.max(0, (int) (c[1] - h * .05f)); x < x1; x++) {
                int p = px[y * w + x], r = p >> 16 & 255, g = p >> 8 & 255, b = p & 255;
                if (g > 150 && g > r + 30 && g > b + 14 && r > 60 && b > 70) n++;
            }
            if (n > most) { second = most; most = n; best = ids[(int) c[0]]; } else if (n > second) second = n;
        }
        return most > h * h * .00005f && most > 3 * second ? best : 0;
    }
    /** Share of red among the red and blue pixels in the bar along the bottom of a row of cards. */
    private static float red(int[] px, int w, int h, List<float[]> row) {
        int y0 = (int) (row.get(0)[2] + h * .08f), y1 = Math.min(h, (int) (row.get(0)[2] + h * .103f));
        int x0 = Math.max(0, (int) (row.get(0)[1] - w * .03f)), x1 = Math.min(w, (int) (row.get(row.size() - 1)[1] + w * .07f)), r = 0, b = 0;
        for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
            int p = px[y * w + x], d = (p >> 16 & 255) - (p & 255);
            if (d > 40) r++; else if (d < -40) b++;
        }
        return r + b == 0 ? .5f : r / (float) (r + b);
    }
    private static Comparator<float[]> by(final int k) {
        return new Comparator<float[]>() { @Override public int compare(float[] a, float[] b) { return Float.compare(a[k], b[k]); } };
    }
    /** The game prints the user's own name in yellow and everyone else's in white. Slot 0 to 4, or -1. */
    static int ownSlot(int[] px, int w, int h) {
        int best = -1, most = 0, second = 0;
        for (int s = 0; s < 5; s++) {
            int n = 0, y0 = (int) (h * (.24f + .1593f * s)), y1 = (int) (h * (.275f + .1593f * s));
            for (int y = y0; y < y1; y++) for (int x = (int) (h * .13f); x < h * .4f; x++) {
                int p = px[y * w + x], r = p >> 16 & 255, g = p >> 8 & 255, b = p & 255;
                if (r > 150 && g > 130 && b < g * .55f) n++;
            }
            if (n > most) { second = most; most = n; best = s; } else if (n > second) second = n;
        }
        return most > h * h * .0001f && most > 3 * second ? best : -1;
    }
    private static void dedupe(Result r) {
        Map<Integer, Integer> n = new HashMap<Integer, Integer>();
        for (int[] a : new int[][]{r.allies, r.foes}) for (int x : a) if (x != 0) n.put(x, n.containsKey(x) ? 2 : 1);
        for (int[] a : new int[][]{r.allies, r.foes}) for (int i = 0; i < 5; i++) if (a[i] != 0 && n.get(a[i]) > 1) a[i] = 0;
    }

    /* ---------- text reading (PP-OCRv3 detection + recognition) ---------- */
    /** The user's player name; set it to find the own hero on the loading screen. */
    volatile String nick = "";

    /** Hero and player names of the loading screen. On wide phones they always sit in the same two strips, which is many times faster than reading everything. */
    private List<Text> names(int[] px, int w, int h) throws Exception {
        if (w < h * 1.95f) return read(px, w, h);
        List<Text> top = read(px, w, h, 0, (int) (h * .285f), w, (int) (h * .14f));
        int n = 0;
        for (Text t : top) if (hero(t.s) >= 0) n++;
        if (n < 2) return top; // not a loading screen
        List<Text> all = new ArrayList<Text>(top);
        all.addAll(read(px, w, h, 0, (int) (h * .805f), w, (int) (h * .14f)));
        return all;
    }
    /** The user's player name, or null when the left edge does not show the column of player names of a draft. */
    private String nick(int[] px, int w, int h, int slot) throws Exception {
        String[] at = new String[5]; int n = 0;
        for (Text t : read(px, w, h, 0, (int) (h * .1f), (int) (h * .6f), (int) (h * .84f))) {
            float s = (t.y / h - .2556f) / .1593f; int i = Math.round(s);
            if (i < 0 || i > 4 || Math.abs(s - i) > .09f || t.x > h * .4f || norm(t.s).length() < 2) continue;
            if (at[i] == null) n++;
            if (at[i] == null || t.s.length() > at[i].length()) at[i] = t.s;
        }
        return n >= 3 && at[slot] != null ? at[slot] : null;
    }
    List<Text> read(int[] px, int w, int h) throws Exception { return read(px, w, h, 0, 0, w, h); }
    /** Reads the text inside one rectangle; positions are those of the whole picture. */
    List<Text> read(int[] px, int w, int h, int left, int up, int rw0, int rh0) throws Exception {
        float s = Math.min(1f, 1280f / w);
        int dw = Math.max(32, (int) Math.ceil(rw0 * s / 32) * 32), dh = Math.max(32, (int) Math.ceil(rh0 * s / 32) * 32);
        float[] in = tensor(px, w, left, up, rw0, rh0, dw, dh, dw, new float[]{.485f, .456f, .406f}, new float[]{.229f, .224f, .225f});
        float[] map;
        try (OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(in), new long[]{1, 3, dh, dw});
             OrtSession.Result o = det.run(Collections.singletonMap("x", t))) { map = floats(o); }
        List<Text> out = new ArrayList<Text>();
        for (int[] b : boxes(map, dw, dh)) {
            float bw = b[2] - b[0] + 1, bh = b[3] - b[1] + 1, pad = bw * bh * 1.6f / (2 * (bw + bh));
            int x0 = left + clamp((int) ((b[0] - pad) * rw0 / dw), rw0), y0 = up + clamp((int) ((b[1] - pad) * rh0 / dh), rh0);
            int x1 = left + clamp((int) ((b[2] + 1 + pad) * rw0 / dw), rw0), y1 = up + clamp((int) ((b[3] + 1 + pad) * rh0 / dh), rh0);
            int cw = x1 - x0, ch = y1 - y0;
            if (ch < 7 || cw < ch || cw > ch * 14) continue; // too small, vertical, or a sentence: not a hero name
            int rw = Math.max(48, Math.round(48f * cw / ch)), tw = Math.max(rw, 160);
            float[] half = {.5f, .5f, .5f};
            float[] ri = tensor(px, w, x0, y0, cw, ch, rw, 48, tw, half, half);
            try (OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(ri), new long[]{1, 3, 48, tw});
                 OrtSession.Result o = rec.run(Collections.singletonMap("x", t))) {
                String str = decode(floats(o));
                if (!str.isEmpty()) out.add(new Text(str, (x0 + x1) / 2f, (y0 + y1) / 2f, ch));
            }
        }
        return out;
    }
    private static int clamp(int v, int max) { return Math.max(0, Math.min(max, v)); }
    private static float[] floats(OrtSession.Result r) {
        FloatBuffer b = ((OnnxTensor) r.get(0)).getFloatBuffer();
        float[] f = new float[b.remaining()]; b.get(f); return f;
    }
    /** Bilinear crop+resize to BGR planes, zero padded on the right up to stride. */
    private static float[] tensor(int[] px, int w, int x0, int y0, int cw, int ch, int tw, int th, int stride, float[] mean, float[] std) {
        float[] o = new float[3 * th * stride];
        for (int y = 0; y < th; y++) {
            float fy = Math.max(0, Math.min(ch - 1, (y + .5f) * ch / th - .5f)); int iy = (int) fy, jy = Math.min(ch - 1, iy + 1); fy -= iy;
            for (int x = 0; x < tw; x++) {
                float fx = Math.max(0, Math.min(cw - 1, (x + .5f) * cw / tw - .5f)); int ix = (int) fx, jx = Math.min(cw - 1, ix + 1); fx -= ix;
                int a = px[(y0 + iy) * w + x0 + ix], b = px[(y0 + iy) * w + x0 + jx], c = px[(y0 + jy) * w + x0 + ix], d = px[(y0 + jy) * w + x0 + jx];
                for (int k = 0, sh = 0; k < 3; k++, sh += 8) {
                    float v = ((a >> sh & 255) * (1 - fx) + (b >> sh & 255) * fx) * (1 - fy) + ((c >> sh & 255) * (1 - fx) + (d >> sh & 255) * fx) * fy;
                    o[(k * th + y) * stride + x] = (v / 255f - mean[k]) / std[k];
                }
            }
        }
        return o;
    }
    private static List<int[]> boxes(float[] m, int w, int h) {
        List<int[]> out = new ArrayList<int[]>();
        boolean[] seen = new boolean[m.length];
        int[] q = new int[m.length];
        for (int i = 0; i < m.length; i++) {
            if (seen[i] || m[i] < .3f) continue;
            int head = 0, tail = 0; q[tail++] = i; seen[i] = true;
            int[] b = {w, h, 0, 0}; float sum = 0;
            while (head < tail) {
                int p = q[head++], x = p % w, y = p / w; sum += m[p];
                b[0] = Math.min(b[0], x); b[1] = Math.min(b[1], y); b[2] = Math.max(b[2], x); b[3] = Math.max(b[3], y);
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    int nx = x + dx, ny = y + dy, n = ny * w + nx;
                    if (nx >= 0 && ny >= 0 && nx < w && ny < h && !seen[n] && m[n] >= .3f) { seen[n] = true; q[tail++] = n; }
                }
            }
            if (tail >= 12 && sum / tail > .5f && b[3] - b[1] >= 2) out.add(b);
            if (out.size() >= 120) break;
        }
        return out;
    }
    private String decode(float[] p) {
        int n = chars.length + 2, last = 0; // blank + characters + space
        if (p.length % n != 0) throw new IllegalStateException("character list does not fit the model");
        StringBuilder s = new StringBuilder();
        for (int t = 0; t < p.length / n; t++) {
            int b = 0; for (int i = 1; i < n; i++) if (p[t * n + i] > p[t * n + b]) b = i;
            if (b != 0 && b != last) s.append(b <= chars.length ? chars[b - 1] : " ");
            last = b;
        }
        return s.toString().trim();
    }

    /* ---------- portrait matching ---------- */
    static final class Portraits {
        static final int T = 96, CW = 9, CH = 6, FW = 18, FH = 12, KEEP = 8;
        static final float ASPECT = 1.49f;
        /** Portrait centres in screen heights: distance from the side edge, first row, row step. */
        private static final float[][] CENTRES = {
            {.189f, .178f, .1593f}, {.165f, .178f, .1593f}, {.213f, .178f, .1593f} // measured on a phone, December 2026
        };
        // Measured on test images: below these the answer is "don't know".
        static float MIN = .8f, MARGIN = .08f;
        private final int[] sheet;
        private final float[][] coarse, at; // at: hero, x, y, width in sheet pixels
        final int heroes;
        private final float[][] seen = new float[10][]; // unchanged slots are not matched again
        private final int[] found = new int[10];

        Portraits(int[] sheet, int heroes) {
            this.sheet = sheet;
            this.heroes = heroes;
            List<float[]> c = new ArrayList<float[]>(), p = new ArrayList<float[]>();
            for (int i = 0; i < heroes; i++) for (int tile = 0; tile < 2; tile++) {
                float[] zoom = tile == 0 ? new float[]{.4f, .5f, .62f, .78f} : new float[]{.36f, .44f, .54f, .66f, .8f};
                for (float z : zoom) {
                    float w = T * z, h = w / ASPECT;
                    int nx = Math.max(1, Math.round((T - w) / (w * .14f))), ny = Math.max(1, Math.round((T - h) / (h * .16f)));
                    for (int a = 0; a <= nx; a++) for (int b = 0; b <= ny; b++) {
                        float x = tile * T + (T - w) * a / nx, y = i * T + (T - h) * b / ny;
                        float[] v = sample(sheet, 2 * T, x, y, w, h, CW, CH, false);
                        if (v != null) { c.add(v); p.add(new float[]{i, x, y, w}); }
                    }
                }
            }
            coarse = c.toArray(new float[0][]);
            at = p.toArray(new float[0][]);
        }

        /** Area-averaged patch, each colour normalised, so brightness and tint do not matter. Null if nearly flat. */
        static float[] sample(int[] px, int w, float x, float y, float ww, float hh, int tw, int th, boolean flip) {
            float[] o = new float[tw * th * 3]; int H = px.length / w;
            for (int j = 0; j < th; j++) for (int i = 0; i < tw; i++) {
                float x0 = x + ww * i / tw, y0 = y + hh * j / th; int r = 0, g = 0, b = 0;
                for (int v = 0; v < 3; v++) for (int u = 0; u < 3; u++) {
                    int sx = Math.max(0, Math.min(w - 1, (int) (x0 + ww / tw * (u + .5f) / 3))), sy = Math.max(0, Math.min(H - 1, (int) (y0 + hh / th * (v + .5f) / 3)));
                    int p = px[sy * w + sx]; r += p >> 16 & 255; g += p >> 8 & 255; b += p & 255;
                }
                int k = (j * tw + (flip ? tw - 1 - i : i)) * 3; o[k] = r / 9f; o[k + 1] = g / 9f; o[k + 2] = b / 9f;
            }
            float total = 0;
            // Remove each colour's average and its straight light gradient: cards fade out towards their edges.
            for (int c = 0; c < 3; c++) {
                float m = 0, gx = 0, gy = 0, vx = 0, vy = 0, s = 0; int n = tw * th;
                for (int j = 0, k = c; j < th; j++) for (int i = 0; i < tw; i++, k += 3) {
                    float ux = i - (tw - 1) / 2f, uy = j - (th - 1) / 2f;
                    m += o[k]; gx += o[k] * ux; gy += o[k] * uy; vx += ux * ux; vy += uy * uy;
                }
                m /= n; gx /= vx; gy /= vy;
                for (int j = 0, k = c; j < th; j++) for (int i = 0; i < tw; i++, k += 3) { o[k] -= m + gx * (i - (tw - 1) / 2f) + gy * (j - (th - 1) / 2f); s += o[k] * o[k]; }
                total += s / n; float f = s < 1e-3 ? 0 : (float) (1 / Math.sqrt(s * 3));
                for (int i = c; i < o.length; i += 3) o[i] *= f;
            }
            return total < 150 ? null : o;
        }
        private static float dot(float[] a, float[] b) { float s = 0; for (int i = 0; i < a.length; i++) s += a[i] * b[i]; return s; }

        void match(int[] px, int w, int h, boolean right, int[] out, int[] ids) {
            for (int s = 0; s < 5; s++) {
                int k = right ? s + 5 : s;
                float[] look = sample(px, w, right ? w - .3f * h : 0, h * (.105f + .162f * s), .3f * h, .15f * h, FW, FH, false);
                if (look == null) { seen[k] = null; continue; } // empty slot
                if (seen[k] == null || dot(look, seen[k]) < .985f) { found[k] = best(px, w, h, right, s, null); seen[k] = look; }
                if (found[k] >= 0) out[s] = ids[found[k]];
            }
        }

        /** Nudges position and zoom inside the hero picture until the match stops improving. */
        private float refine(float[] q, float[] p) {
            float x = p[1], y = p[2], ww = p[3], best = -1; int tile = x >= T ? 1 : 0, hero = (int) p[0];
            for (float step = .1f; step > .015f; step /= 2) for (boolean moved = true; moved; ) {
                moved = false; float bx = x, by = y, bw = ww;
                for (int m = best < 0 ? 0 : 1; m < 7; m++) {
                    float nw = m == 5 ? ww * (1 + step) : m == 6 ? ww * (1 - step) : ww;
                    float nx = x + (m == 1 ? step : m == 2 ? -step : 0) * ww + (ww - nw) / 2, ny = y + (m == 3 ? step : m == 4 ? -step : 0) * ww / ASPECT + (ww - nw) / 2 / ASPECT;
                    if (nx < tile * T - 1 || nx + nw > (tile + 1) * T + 1 || ny < hero * T - 1 || ny + nw / ASPECT > (hero + 1) * T + 1 || nw < T * .25f) continue;
                    float[] v = sample(sheet, 2 * T, nx, ny, nw, nw / ASPECT, FW, FH, false);
                    float d = v == null ? -1 : dot(q, v);
                    if (d > best + .001f) { best = d; bx = nx; by = ny; bw = nw; moved = true; }
                }
                x = bx; y = by; ww = bw;
            }
            return best;
        }

        /** Pick cards sit in five rows at the screen edge; their size follows the screen height. */
        int best(int[] px, int w, int h, boolean right, int slot, float[] info) {
            float cw = .182f * h * .7f, ch = cw / ASPECT;
            float[] score = new float[heroes];
            List<float[]> fineQ = new ArrayList<float[]>();
            float[][] top = new float[heroes][2]; int[][] tpl = new int[heroes][2], qry = new int[heroes][2]; // two best starts per hero
            for (float[] at0 : CENTRES) for (int fl = 0; fl < 2; fl++) {
                float mid = at0[0] * h, x = (right ? w - mid : mid) - cw / 2, y = h * (at0[1] + at0[2] * slot) - ch / 2;
                float[] c = sample(px, w, x, y, cw, ch, CW, CH, fl == 1), f = sample(px, w, x, y, cw, ch, FW, FH, fl == 1);
                if (c == null || f == null) continue;
                int q = fineQ.size(); fineQ.add(f);
                float[] byHero = new float[heroes]; int[] idx = new int[heroes];
                for (int i = 0; i < coarse.length; i++) { float d = dot(c, coarse[i]); int o = (int) at[i][0]; if (d > byHero[o]) { byHero[o] = d; idx[o] = i; } }
                for (int o = 0; o < heroes; o++) {
                    int k = byHero[o] > top[o][0] ? 0 : byHero[o] > top[o][1] ? 1 : 2;
                    if (k == 0) { top[o][1] = top[o][0]; tpl[o][1] = tpl[o][0]; qry[o][1] = qry[o][0]; }
                    if (k < 2) { top[o][k] = byHero[o]; tpl[o][k] = idx[o]; qry[o][k] = q; }
                }
            }
            float[] sorted = new float[heroes];
            for (int o = 0; o < heroes; o++) sorted[o] = top[o][0];
            Arrays.sort(sorted);
            float cut = Math.max(.3f, sorted[Math.max(0, heroes - KEEP)]);
            for (int o = 0; o < heroes; o++) if (top[o][0] >= cut) for (int k = 0; k < 2; k++)
                if (top[o][k] > .3f) score[o] = Math.max(score[o], refine(fineQ.get(qry[o][k]), at[tpl[o][k]]));
            int a = 0; for (int i = 1; i < heroes; i++) if (score[i] > score[a]) a = i;
            float second = 0; for (int i = 0; i < heroes; i++) if (i != a) second = Math.max(second, score[i]);
            if (info != null) { info[0] = score[a]; info[1] = second; info[2] = a; }
            return score[a] >= MIN && score[a] - second >= MARGIN ? a : -1;
        }
    }
}
