package dev.draftmate;

import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceRequest;
import android.widget.Toast;

/** The only calls the bundled page can make into Android. The page never loads remote documents. */
final class Bridge {
    private final Context c;
    private final WebView web;
    private final Runnable close;
    private final Handler main = new Handler(Looper.getMainLooper());

    private Bridge(Context c, WebView web, Runnable close) { this.c = c; this.web = web; this.close = close; }

    static WebView createView(Context c, boolean overlay, Runnable close) {
        WebView w = new WebView(c);
        w.setBackgroundColor(0xff10151c);
        w.getSettings().setJavaScriptEnabled(true);
        w.getSettings().setDomStorageEnabled(true);
        w.getSettings().setTextZoom(100);
        w.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }
        });
        w.addJavascriptInterface(new Bridge(c, w, close), "Native");
        w.loadUrl("file:///android_asset/index.html" + (overlay ? "?overlay" : ""));
        return w;
    }

    static boolean usage(Context c) {
        AppOpsManager a = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
        return a.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }

    static void startService(Context c) { c.startForegroundService(new Intent(c, OverlayService.class)); }

    @JavascriptInterface public String status() {
        return "{\"overlay\":" + Settings.canDrawOverlays(c) + ",\"usage\":" + usage(c) + ",\"running\":" + OverlayService.running + ",\"look\":" + org.json.JSONObject.quote(Detector.info) + ",\"detect\":" + Detector.active + ",\"bar\":" + ItemBar.enabled(c) + ",\"autoDetect\":" + OverlayService.autoDetect(c) + ",\"battery\":" + battery() + ",\"install\":" + Updater.mayInstall(c) + ",\"auto\":" + Updater.auto(c) + ",\"version\":\"" + Updater.self(c).versionName + "\"}";
    }
    @JavascriptInterface public String data(String name) {
        try { return Data.read(c, name); } catch (Exception e) { return ""; }
    }
    @JavascriptInterface public void items(String json) {
        if (json.equals(Data.prefs(c).getString("items", ""))) return;
        Data.prefs(c).edit().putString("items", json).putLong("itemsAt", System.currentTimeMillis()).apply();
        OverlayService.itemsChanged();
    }
    @JavascriptInterface public void toggleBar() { Data.prefs(c).edit().putBoolean("bar", !ItemBar.enabled(c)).commit(); }
    @JavascriptInterface public String detected() { return Detector.last; }
    /** Turns detection on (Android asks the user every time) or, when it is on, looks at the screen again. */
    @JavascriptInterface public void detect() {
        main.post(new Runnable() { @Override public void run() {
            if (!Settings.canDrawOverlays(c)) { toast("Allow \"Show over other apps\" first"); return; }
            if (close != null) close.run();
            if (Detector.active) { c.startService(new Intent(c, OverlayService.class).setAction(OverlayService.LOOK)); return; }
            Data.prefs(c).edit().putBoolean("on", true).apply();
            c.startActivity(new Intent(c, CaptureActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } });
    }
    @JavascriptInterface public void resetData() { Data.reset(c); }

    @JavascriptInterface public void askOverlay() { settings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true); }
    private boolean battery() { return ((android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE)).isIgnoringBatteryOptimizations(c.getPackageName()); }
    @JavascriptInterface public void askBattery() { settings(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, true); }
    @JavascriptInterface public void toggleDetect() { Data.prefs(c).edit().putBoolean("autoDetect", !OverlayService.autoDetect(c)).commit(); }
    @JavascriptInterface public void askUsage() { settings(Settings.ACTION_USAGE_ACCESS_SETTINGS, false); }

    private void settings(final String action, final boolean forApp) {
        main.post(new Runnable() { @Override public void run() {
            Intent i = new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (forApp) i.setData(Uri.parse("package:" + c.getPackageName()));
            try { c.startActivity(i); } catch (Exception e) { toast("Open Android settings and search for this permission"); }
        } });
    }
    @JavascriptInterface public void start() {
        main.post(new Runnable() { @Override public void run() {
            if (!Settings.canDrawOverlays(c)) { toast("Allow \"Show over other apps\" first"); return; }
            Data.prefs(c).edit().putBoolean("on", true).apply();
            startService(c);
        } });
    }
    @JavascriptInterface public void stop() {
        Data.prefs(c).edit().putBoolean("on", false).apply();
        c.stopService(new Intent(c, OverlayService.class));
    }
    @JavascriptInterface public void close() { if (close != null) main.post(close); }

    /** The update button: hero data first, then the app itself. */
    @JavascriptInterface public void sync() {
        toast2("Checking for updates");
        new Thread(new Runnable() { @Override public void run() {
            final String data = Data.sync(c, true);
            final boolean may = c.getPackageManager().canRequestPackageInstalls();
            final String app = may ? Updater.run(c, true) : "Allow DraftMate to install updates, then tap Update now again";
            main.post(new Runnable() { @Override public void run() {
                toast((data == null ? "Hero data updated. " : "") + app);
                if (!may) c.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                if (data == null) web.evaluateJavascript("window.dmReload&&dmReload()", null);
            } });
        } }).start();
    }
    private void toast2(final String t) { main.post(new Runnable() { @Override public void run() { toast(t); } }); }
    @JavascriptInterface public void askInstall() { settings(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, true); }
    @JavascriptInterface public void toggleAuto() { Data.prefs(c).edit().putBoolean("autoUpdate", !Updater.auto(c)).commit(); }
    private void toast(String t) { Toast.makeText(c.getApplicationContext(), t, Toast.LENGTH_LONG).show(); }
}
