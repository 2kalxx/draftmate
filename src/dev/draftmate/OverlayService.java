package dev.draftmate;

import android.app.*;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.WindowManager.LayoutParams;
import android.webkit.WebView;
import android.widget.TextView;

/** Keeps the floating button alive in the background and opens the panel above the game. */
public final class OverlayService extends Service implements Detector.Host {
    static volatile boolean running;
    private static final String CHANNEL = "helper", STOP = "stop";
    static final String WATCH = "watch", LOOK = "look";
    private static final long POLL = 2000, DATA_CHECK = 3600_000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private TextView bubble;
    private WebView panel;
    private LayoutParams bubbleLp;
    private boolean bubbleOn, stale;
    private volatile boolean panelOn, gameOpen, follow, updating;
    private final GameClock clock = new GameClock();
    private volatile long panelClosed, gameSeen = System.currentTimeMillis();
    private Detector detector;
    private boolean asked; // screen sharing was already offered in this game session
    private ItemBar bar;
    private static volatile OverlayService self;
    private long lastEvent, lastData;

    private final Runnable tick = new Runnable() { @Override public void run() {
        watch();
        long now = System.currentTimeMillis();
        if (now - lastData > DATA_CHECK) { lastData = now; refreshData(); }
        main.postDelayed(this, POLL);
    } };

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        running = true;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        lastEvent = System.currentTimeMillis() - 3600_000;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Background helper", NotificationManager.IMPORTANCE_LOW));
        foreground(false);
        makeBubble();
        bar = new ItemBar(this, wm, new Runnable() { @Override public void run() { showPanel(); } });
        self = this;
        main.post(tick);
    }

    private void foreground(boolean watching) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, OverlayService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.notif).setContentTitle(watching ? "DraftMate is detecting picks" : "DraftMate is ready")
            .setContentText(watching ? "It looks at your screen while the game is open. Nothing is saved or sent." : "Tap the DM button in Mobile Legends").setContentIntent(open).setOngoing(true)
            .addAction(new Notification.Action.Builder(null, "Stop", stop).build()).build();
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, watching ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION : 0);
        else startForeground(1, n);
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && STOP.equals(i.getAction())) { Data.prefs(this).edit().putBoolean("on", false).apply(); stopSelf(); return START_NOT_STICKY; }
        if (i != null && LOOK.equals(i.getAction()) && detector != null) detector.lookNow();
        if (i != null && WATCH.equals(i.getAction())) {
            if (detector != null) detector.close();
            try {
                foreground(true);
                detector = new Detector(this, this);
                Intent consent = i.getParcelableExtra("consent");
                detector.start(i.getIntExtra("code", 0), consent, screen(), getResources().getDisplayMetrics().densityDpi);
                mark("DM", true);
            } catch (RuntimeException e) { android.util.Log.w("DraftMate", "capture refused", e); ended(); }
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        running = false;
        self = null;
        if (detector != null) detector.close();
        detector = null;
        main.removeCallbacksAndMessages(null);
        hidePanel();
        showBubble(false);
        if (panel != null) panel.destroy();
        panel = null;
        super.onDestroy();
    }

    static void itemsChanged() {
        final OverlayService s = self;
        if (s != null) s.main.post(new Runnable() { @Override public void run() { if (running && s.bar != null) { s.bar.show(false); s.bar.load(); s.watch(); } } });
    }

    private void refreshData() {
        new Thread(new Runnable() { @Override public void run() {
            if (Data.sync(getApplicationContext(), false) == null) main.post(new Runnable() { @Override public void run() {
                if (panelOn) stale = true; else if (panel != null) panel.reload();
            } });
            // Installing restarts the app, so only when we know the game has been closed for a while.
            if (follow && !gameOpen && !panelOn && System.currentTimeMillis() - gameSeen > 10 * 60_000L) Updater.auto(getApplicationContext(), false);
        } }).start();
    }

    /** The game was just opened: install a waiting update before anything else, because installing restarts the helper. */
    private void updateAtStart(final long deadline) {
        if (!Updater.ready(this)) return;
        updating = true;
        new Thread(new Runnable() { @Override public void run() {
            try { Updater.atGameStart(getApplicationContext(), deadline); } finally { updating = false; }
        } }).start();
    }

    /** With usage access the button follows the game; without it the button simply stays visible. */
    private void watch() {
        follow = Bridge.usage(this);
        if (!follow) { showBubble(!panelOn); return; }
        if (!((PowerManager) getSystemService(POWER_SERVICE)).isInteractive()) return;
        long now = System.currentTimeMillis();
        UsageEvents ev = ((UsageStatsManager) getSystemService(USAGE_STATS_SERVICE)).queryEvents(lastEvent, now);
        UsageEvents.Event e = new UsageEvents.Event();
        while (ev != null && ev.hasNextEvent()) {
            ev.getNextEvent(e);
            if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) { clock.front(isGame(e.getPackageName()), e.getTimeStamp()); gameOpen = clock.open; lastEvent = e.getTimeStamp() + 1; }
        }
        if (now - gameSeen > 5 * 60_000L) asked = false; // the game was closed for a while: a new session
        if (gameOpen) { gameSeen = now; if (clock.justStarted(now)) updateAtStart(clock.deadline()); offerDetection(); }
        if (!gameOpen && panelOn) hidePanel();
        showBubble(gameOpen && !panelOn);
    }
    private static boolean isGame(String p) { return p != null && (p.startsWith("com.mobile.legends") || p.equals("com.vng.mlbbvn")); }

    /* ---------- detection ---------- */
    static boolean autoDetect(Context c) { return Data.prefs(c).getBoolean("autoDetect", true); }

    /** Opens Android's screen sharing question once when the game starts. Only the user can answer it. */
    private void offerDetection() {
        if (updating || Updater.installing()) return; // two questions at once would cover each other
        if (asked || detector != null || panelOn || !autoDetect(this) || locked()) return;
        asked = true;
        try { startActivity(new Intent(this, CaptureActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (RuntimeException e) { android.util.Log.w("DraftMate", "could not ask for screen sharing", e); }
    }
    private boolean locked() {
        return !((PowerManager) getSystemService(POWER_SERVICE)).isInteractive() || ((KeyguardManager) getSystemService(KEYGUARD_SERVICE)).isKeyguardLocked();
    }
    @Override public boolean mayLook() { return !panelOn && (gameOpen || !follow) && System.currentTimeMillis() - panelClosed > 800; }

    /** The button shows how many enemies are known: yellow = guessed from portraits, green = confirmed by name. */
    @Override public void found(String json, int foes, boolean confirmed) {
        if (foes < 0) { /* the shop: the enemies stay as they are */ } else if (foes == 0 && !confirmed) mark("DM", true); else {
        bubble.setText(foes + "/5");
        ((GradientDrawable) bubble.getBackground()).setColor(confirmed ? 0xf05ad19a : 0xf0ffc14d);
        }
        // Recalculate in the hidden page so the item bar is right without opening the panel.
        if (panel == null) makePanel(); else panel.evaluateJavascript("window.dmRefresh&&dmRefresh()", null);
    }
    /** Also called when the user stops sharing or Android ends it, for example when the phone is locked. */
    @Override public void ended() {
        if (detector != null) detector.close();
        detector = null;
        if (!running) return;
        if (locked()) asked = false; // ended by locking the phone: offer it again. Stopped by hand: do not nag.
        foreground(false);
        mark("DM", false);
        android.widget.Toast.makeText(this, "Pick detection is off. Turn it on again in DraftMate.", android.widget.Toast.LENGTH_LONG).show();
    }
    private void mark(String text, boolean on) {
        bubble.setText(text);
        ((GradientDrawable) bubble.getBackground()).setColor(on ? 0xf04cc2ff : 0xb093a3b5);
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private Point screen() { Point p = new Point(); wm.getDefaultDisplay().getRealSize(p); return p; }

    private void makeBubble() {
        bubble = new TextView(this);
        bubble.setText("DM");
        bubble.setTextColor(0xff04202e);
        bubble.setTextSize(15);
        bubble.setTypeface(null, android.graphics.Typeface.BOLD);
        bubble.setGravity(Gravity.CENTER);
        bubble.setContentDescription("Open DraftMate");
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0xe64cc2ff);
        bubble.setBackground(g);
        bubbleLp = new LayoutParams(dp(46), dp(46), LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE | LayoutParams.FLAG_LAYOUT_NO_LIMITS | LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        bubbleLp.gravity = Gravity.TOP | Gravity.START;
        SharedPreferences p = Data.prefs(this);
        bubbleLp.x = p.getInt("x", dp(8));
        bubbleLp.y = p.getInt("y", dp(120));
        final int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        bubble.setOnTouchListener(new View.OnTouchListener() {
            float dx, dy, sx, sy; boolean drag;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        sx = e.getRawX(); sy = e.getRawY(); dx = bubbleLp.x - sx; dy = bubbleLp.y - sy; drag = false; return true;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.hypot(e.getRawX() - sx, e.getRawY() - sy) > slop) drag = true;
                        if (drag) { bubbleLp.x = (int) (e.getRawX() + dx); bubbleLp.y = (int) (e.getRawY() + dy); place(); }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (drag) Data.prefs(OverlayService.this).edit().putInt("x", bubbleLp.x).putInt("y", bubbleLp.y).apply();
                        else { v.performClick(); showPanel(); }
                        return true;
                    default: return true;
                }
            }
        });
    }
    private void place() {
        Point s = screen();
        bubbleLp.x = Math.max(0, Math.min(bubbleLp.x, s.x - bubbleLp.width));
        bubbleLp.y = Math.max(0, Math.min(bubbleLp.y, s.y - bubbleLp.height));
        if (bubbleOn) wm.updateViewLayout(bubble, bubbleLp);
    }
    private void showBubble(boolean on) {
        try {
            if (bar != null) bar.show(on && ItemBar.enabled(this));
            if (on == bubbleOn) return;
            if (on) { place(); wm.addView(bubble, bubbleLp); } else wm.removeView(bubble);
            bubbleOn = on;
        } catch (RuntimeException e) { stopSelf(); } // overlay permission was withdrawn
    }

    private LayoutParams panelLp() {
        Point s = screen();
        boolean land = s.x > s.y;
        // Not focusable: the game keeps focus, so it does not pause or lose full screen.
        LayoutParams lp = new LayoutParams(Math.min((int) (s.x * .94f), dp(820)), (int) (s.y * (land ? .94f : .72f)), LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE | LayoutParams.FLAG_LAYOUT_IN_SCREEN | LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.CENTER;
        return lp;
    }
    private void makePanel() { panel = Bridge.createView(this, true, new Runnable() { @Override public void run() { hidePanel(); } }); }
    private void showPanel() {
        if (panelOn) return;
        if (panel == null) makePanel();
        else if (stale) { stale = false; panel.reload(); }
        else panel.evaluateJavascript("window.dmRefresh&&dmRefresh()", null);
        try { wm.addView(panel, panelLp()); panelOn = true; panel.onResume(); showBubble(false); } catch (RuntimeException e) { stopSelf(); }
    }
    private void hidePanel() {
        if (!panelOn) return;
        panelClosed = System.currentTimeMillis();
        panelOn = false;
        mark("DM", detector != null);
        panel.onPause();
        wm.removeView(panel);
        if (running) watch();
    }
    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        place();
        if (bar != null) bar.place();
        if (detector != null) detector.resize(screen());
        if (panelOn) wm.updateViewLayout(panel, panelLp());
    }
}
