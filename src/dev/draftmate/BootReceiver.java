package dev.draftmate;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (!Data.prefs(c).getBoolean("on", false) || !Settings.canDrawOverlays(c)) return;
        try { Bridge.startService(c); } catch (RuntimeException e) { /* Android refused a background start; opening the app starts it */ }
    }
}
