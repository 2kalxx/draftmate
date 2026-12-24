package dev.draftmate;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONObject;

/** Bundled hero data plus an optional newer copy, downloaded and checksum-verified as one set. */
final class Data {
    static final String[] FILES = {"heroes", "matchups", "synergy", "builds", "stats_glory"};
    private static final String BASE = "https://raw.githubusercontent.com/bbalcarse01/mlbb-coach-data/HEAD/data/";
    private static final long INTERVAL = 12 * 3600_000L;
    private static final int MAX = 8 * 1024 * 1024;

    private Data() {}

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("dm", Context.MODE_PRIVATE); }

    static String read(Context c, String name) throws IOException {
        boolean known = false;
        for (String f : FILES) known |= f.equals(name);
        if (!known) throw new IOException("unknown file");
        String set = prefs(c).getString("set", "");
        if (!set.isEmpty()) {
            File f = new File(new File(c.getFilesDir(), set), name + ".json");
            if (f.exists()) return new String(all(new FileInputStream(f)), StandardCharsets.UTF_8);
        }
        return new String(all(c.getAssets().open("data/" + name + ".json")), StandardCharsets.UTF_8);
    }

    static void reset(Context c) { prefs(c).edit().remove("set").commit(); }

    /** Runs on a worker thread. Returns null when new data was installed, otherwise the reason it was not. */
    static synchronized String sync(Context c, boolean force) {
        SharedPreferences p = prefs(c);
        if (!force && System.currentTimeMillis() - p.getLong("checked", 0) < INTERVAL) return "Checked recently";
        try {
            byte[] mf = get("manifest.json");
            JSONObject files = new JSONObject(new String(mf, StandardCharsets.UTF_8)).getJSONObject("files");
            Map<String, byte[]> got = new HashMap<String, byte[]>();
            for (String f : FILES) {
                byte[] b = get(f + ".json");
                if (!sha(b).equals(files.getJSONObject(f + ".json").getString("sha256"))) return "Update incomplete, try again later";
                got.put(f, b);
            }
            String old = p.getString("set", ""), set = "data-" + sha(mf).substring(0, 16);
            if (set.equals(old)) { p.edit().putLong("checked", System.currentTimeMillis()).apply(); return "Already up to date"; }
            File dir = new File(c.getFilesDir(), set);
            if (!dir.isDirectory() && !dir.mkdirs()) return "No storage space";
            for (Map.Entry<String, byte[]> e : got.entrySet()) {
                try (FileOutputStream o = new FileOutputStream(new File(dir, e.getKey() + ".json"))) { o.write(e.getValue()); }
            }
            p.edit().putString("set", set).putLong("checked", System.currentTimeMillis()).commit();
            File[] dirs = c.getFilesDir().listFiles();
            if (dirs != null) for (File d : dirs) if (d.getName().startsWith("data-") && !d.getName().equals(set)) {
                File[] in = d.listFiles();
                if (in != null) for (File f : in) f.delete();
                d.delete();
            }
            return null;
        } catch (Exception e) {
            return "Could not reach the update server";
        }
    }

    private static byte[] get(String name) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(BASE + name).openConnection();
        h.setConnectTimeout(10000);
        h.setReadTimeout(20000);
        try {
            if (h.getResponseCode() != 200) throw new IOException("HTTP " + h.getResponseCode());
            return all(h.getInputStream());
        } finally { h.disconnect(); }
    }

    private static byte[] all(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = i.read(b)) > 0; ) { o.write(b, 0, n); if (o.size() > MAX) throw new IOException("too large"); }
            return o.toByteArray();
        }
    }

    private static String sha(byte[] b) throws Exception {
        StringBuilder s = new StringBuilder();
        for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) s.append(String.format("%02x", x));
        return s.toString();
    }
}
