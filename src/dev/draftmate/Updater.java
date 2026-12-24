package dev.draftmate;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.net.ConnectivityManager;
import android.os.Build;
import android.util.Log;
import android.widget.Toast;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import org.json.JSONObject;

/**
 * Downloads and installs newer DraftMate versions. The address is fixed, the checksum must match, and Android itself
 * refuses any file that is not signed with the same key as the installed app.
 */
final class Updater {
    private static final String BASE = "https://raw.githubusercontent.com/2kalxx/draftmate/main/";
    private static final long INTERVAL = 12 * 3600_000L;
    private static final int MAX = 120 * 1024 * 1024;
    private static boolean busy;
    private static volatile long holdUntil; // Android is installing or asking

    private Updater() {}

    static final class Release {
        final int code; final String name, sha;
        Release(int code, String name, String sha) { this.code = code; this.name = name; this.sha = sha; }
    }
    /** The release described by update.json, or null when it is not newer or not well formed. */
    static Release newer(String json, long installed) {
        try {
            JSONObject o = new JSONObject(json);
            String sha = o.getString("sha256").toLowerCase(java.util.Locale.ROOT), name = o.getString("versionName");
            int code = o.getInt("versionCode");
            return code > installed && sha.matches("[0-9a-f]{64}") && name.matches("[0-9.]{1,12}") ? new Release(code, name, sha) : null;
        } catch (org.json.JSONException e) { return null; }
    }

    static PackageInfo self(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0); }
        catch (android.content.pm.PackageManager.NameNotFoundException e) { throw new IllegalStateException(e); }
    }
    static boolean auto(Context c) { return Data.prefs(c).getBoolean("autoUpdate", true); }

    static boolean installing() { return System.currentTimeMillis() < holdUntil; }
    static boolean mayInstall(Context c) { return c.getPackageManager().canRequestPackageInstalls(); }
    /** Automatic updates are on, allowed, and the network is unmetered. */
    static boolean ready(Context c) {
        ConnectivityManager net = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        return auto(c) && mayInstall(c) && net.getActiveNetwork() != null && !net.isActiveNetworkMetered();
    }

    /** Worker thread. Checks on every game start. Gives up at the deadline so that a match is never interrupted. */
    static void atGameStart(Context c, long deadline) {
        long before = Data.prefs(c).getLong("appChecked", 0);
        run(c, true, false, deadline);
        // Too slow: let the check after the game try again soon.
        if (System.currentTimeMillis() > deadline && before != 0) Data.prefs(c).edit().putLong("appChecked", 0).apply();
    }

    /** Worker thread. For other automatic checks: at most twice a day, only on unmetered networks. */
    static void auto(Context c, boolean visible) {
        long now = System.currentTimeMillis();
        if (!ready(c) || now - Data.prefs(c).getLong("appChecked", 0) < INTERVAL) return;
        Data.prefs(c).edit().putLong("appChecked", now).apply();
        run(c, visible, false, Long.MAX_VALUE);
    }

    /** Worker thread. The update button. Returns a message for the user. */
    static String run(Context c, boolean visible) { return run(c, visible, true, Long.MAX_VALUE); }
    private static String run(Context c, boolean visible, boolean byHand, long deadline) {
        synchronized (Updater.class) { if (busy) return "Update is already running"; busy = true; }
        File apk = new File(c.getCacheDir(), "update.apk");
        try {
            ByteArrayOutputStream info = new ByteArrayOutputStream();
            int http = fetch("update.json", info, null, 64 * 1024, deadline);
            if (http == 404) return "No app updates have been published yet";
            if (http != 200) return "Could not reach the update server";
            Release r = newer(info.toString("UTF-8"), Build.VERSION.SDK_INT >= 28 ? self(c).getLongVersionCode() : self(c).versionCode);
            if (r == null) return "DraftMate is up to date";
            if (!byHand && Data.prefs(c).getInt("declined", 0) == r.code) return "Update was declined";
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            try (OutputStream o = new FileOutputStream(apk)) { if (fetch("DraftMate.apk", o, d, MAX, deadline) != 200) return "Could not download the update"; }
            StringBuilder hex = new StringBuilder();
            for (byte b : d.digest()) hex.append(String.format("%02x", b));
            if (!hex.toString().equals(r.sha)) return "The update file was damaged and was not installed";
            if (System.currentTimeMillis() > deadline) return "Too late for this game start";
            install(c, apk, visible, r.code, deadline);
            return "Installing DraftMate " + r.name;
        } catch (Exception e) {
            Log.w("DraftMate", "update failed", e);
            return "Could not update, try again later";
        } finally {
            apk.delete();
            synchronized (Updater.class) { busy = false; }
        }
    }

    private static int fetch(String file, OutputStream out, MessageDigest d, int max, long deadline) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(BASE + file).openConnection();
        h.setConnectTimeout(10000); h.setReadTimeout(30000); h.setUseCaches(false);
        try {
            if (h.getResponseCode() != 200) return h.getResponseCode();
            try (InputStream in = h.getInputStream()) {
                byte[] b = new byte[65536]; long total = 0;
                for (int n; (n = in.read(b)) > 0; ) { total += n; if (total > max) throw new IOException("too large"); if (System.currentTimeMillis() > deadline) throw new IOException("too slow"); out.write(b, 0, n); if (d != null) d.update(b, 0, n); }
            }
            return 200;
        } finally { h.disconnect(); }
    }

    private static void install(Context c, File apk, boolean visible, int code, long deadline) throws IOException {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(c.getPackageName());
        // Android still asks the first time, and whenever it decides that it should.
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        int id = pi.createSession(p);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(apk); OutputStream o = s.openWrite("app", 0, apk.length())) {
                byte[] b = new byte[65536];
                for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
                s.fsync(o);
            }
            Intent i = new Intent(c, Result.class).putExtra("visible", visible).putExtra("code", code).putExtra("deadline", deadline);
            holdUntil = System.currentTimeMillis() + 60_000L;
            s.commit(PendingIntent.getBroadcast(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0)).getIntentSender());
        } catch (IOException | RuntimeException e) { holdUntil = 0; pi.abandonSession(id); throw e; }
    }

    /** Hears from Android how the install went. */
    public static final class Result extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent ask = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (ask == null) return;
                ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (i.getBooleanExtra("visible", false) && System.currentTimeMillis() < i.getLongExtra("deadline", Long.MAX_VALUE)) { c.startActivity(ask); return; }
                NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
                nm.createNotificationChannel(new android.app.NotificationChannel("update", "App updates", NotificationManager.IMPORTANCE_DEFAULT));
                nm.notify(2, new Notification.Builder(c, "update").setSmallIcon(R.drawable.notif).setContentTitle("DraftMate update is ready")
                    .setContentText("Tap to install it").setAutoCancel(true)
                    .setContentIntent(PendingIntent.getActivity(c, 2, ask, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)).build());
                holdUntil = 0;
            } else if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
                holdUntil = 0; // said no: do not ask again for this version, the button still installs it
                Data.prefs(c).edit().putInt("declined", i.getIntExtra("code", 0)).apply();
            } else if (status != PackageInstaller.STATUS_SUCCESS) {
                holdUntil = 0;
                Log.w("DraftMate", "install failed: " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
                Toast.makeText(c, "Android could not install the update", Toast.LENGTH_LONG).show();
            }
        }
    }
}
