package dev.draftmate;

import android.Manifest;
import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.webkit.ValueCallback;
import android.webkit.WebView;

public final class MainActivity extends Activity {
    private WebView web;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = Bridge.createView(this, false, null);
        setContentView(web);
        if (Build.VERSION.SDK_INT >= 33 && b == null) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        new Thread(new Runnable() { @Override public void run() {
            if (Data.sync(getApplicationContext(), false) == null) runOnUiThread(new Runnable() { @Override public void run() {
                if (web != null) web.evaluateJavascript("window.dmReload&&dmReload()", null);
            } });
            Updater.auto(getApplicationContext(), true);
        } }).start();
    }
    @Override protected void onResume() {
        super.onResume();
        // Once the overlay is allowed the helper runs by itself, unless it was stopped on purpose.
        if (!OverlayService.running && Settings.canDrawOverlays(this) && Data.prefs(this).getBoolean("on", true)) {
            Data.prefs(this).edit().putBoolean("on", true).apply();
            Bridge.startService(this);
        }
        web.evaluateJavascript("window.dmRefresh&&dmRefresh()", null);
    }
    @Override public void onBackPressed() {
        web.evaluateJavascript("window.dmBack?dmBack():false", new ValueCallback<String>() {
            @Override public void onReceiveValue(String v) { if (!"true".equals(v)) finish(); }
        });
    }
    @Override protected void onDestroy() { web.destroy(); web = null; super.onDestroy(); }
}
