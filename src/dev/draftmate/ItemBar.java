package dev.draftmate;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.WindowManager.LayoutParams;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Slim shopping list over the game, or the changes to the build saved in the game. The player buys or edits. In list mode a tap on a picture ticks it off. */
final class ItemBar {
    private final Context c;
    private final WindowManager wm;
    private final Runnable openPanel;
    private final LinearLayout view, icons;
    private final TextView next;
    private final LayoutParams lp;
    private final List<String> names = new ArrayList<String>(), keys = new ArrayList<String>(), tabs = new ArrayList<String>(), from = new ArrayList<String>();
    private int part; // build items read so far, 0 = none or all
    private final Runnable fade = new Runnable() { @Override public void run() { draw(); } };
    private boolean known; // the player's real build was read from the shop
    private final Set<String> own = new HashSet<String>(); // seen on the scoreboard
    private boolean game; // the game buys by itself: show only what to change in the saved build
    private boolean shown;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private String match = "";

    ItemBar(Context c, WindowManager wm, Runnable openPanel) {
        this.c = c; this.wm = wm; this.openPanel = openPanel;
        view = new LinearLayout(c);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setPadding(dp(4), dp(3), dp(4), dp(3));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xd010151c); g.setCornerRadius(dp(10));
        view.setBackground(g);
        next = new TextView(c);
        next.setTextColor(Color.WHITE); next.setTextSize(12); next.setMaxLines(2);
        next.setPadding(dp(6), 0, dp(6), 0); next.setMinWidth(dp(96)); next.setMaxWidth(dp(150));
        icons = new LinearLayout(c);
        view.addView(next); view.addView(icons);
        lp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE | LayoutParams.FLAG_LAYOUT_NO_LIMITS | LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        SharedPreferences p = Data.prefs(c);
        lp.x = p.getInt("barX", dp(70)); lp.y = p.getInt("barY", dp(4));
        dragOrTap();
        load();
    }

    static boolean enabled(Context c) { return Data.prefs(c).getBoolean("bar", true); }

    /** Reads the list the page last calculated. Ticks survive a changed build but not a new match or hero. */
    void load() {
        names.clear(); keys.clear(); tabs.clear(); from.clear(); own.clear(); game = false; known = false; part = 0;
        try {
            JSONObject o = new JSONObject(Data.prefs(c).getString("items", "{}"));
            match = o.optString("match");
            game = o.optBoolean("game") && o.optBoolean("ready");
            known = o.optBoolean("known"); part = o.optInt("part");
            JSONArray w = o.optJSONArray("own");
            for (int i = 0; w != null && i < w.length(); i++) own.add(w.getString(i));
            if (o.optBoolean("game") && !game) { draw(); return; } // enemies not known yet
            if (game && !known && Detector.active) { draw(); return; } // do not guess while the real build can be read
            JSONArray a = o.optJSONArray(game ? "swaps" : "items");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject x = a.getJSONObject(i);
                from.add(x.optString("fromKey"));
                names.add(x.getString("name")); keys.add(x.getString("key")); tabs.add(x.optString("tab"));
            }
        } catch (org.json.JSONException e) { names.clear(); }
        draw();
    }
    private Set<String> bought() {
        SharedPreferences p = Data.prefs(c);
        return new HashSet<String>(match.equals(p.getString("boughtIn", "")) ? p.getStringSet("bought", Collections.<String>emptySet()) : Collections.<String>emptySet());
    }
    private void toggle(String key) {
        Set<String> b = bought();
        if (!b.remove(key)) b.add(key);
        Data.prefs(c).edit().putString("boughtIn", match).putStringSet("bought", b).apply();
        draw();
    }

    private void draw() {
        icons.removeAllViews();
        boolean hint = game && !known && Detector.active; long left = hint ? GameClock.hintLeft(part > 0, Data.prefs(c).getLong("itemsAt", 0), System.currentTimeMillis()) : 0;
        main.removeCallbacks(fade); if (left > 0) main.postDelayed(fade, left);
        view.setVisibility(hint && left == 0 ? View.GONE : View.VISIBLE); // a hint must not stay for the whole match
        Set<String> b = bought(); int first = -1;
        for (int i = 0; i < names.size(); i++) {
            final String key = keys.get(i); boolean done = own.contains(key) || !game && b.contains(key);
            if (!done && first < 0) first = i;
            if (game) {
                ImageView old = pic(from.get(i));
                old.setAlpha(done ? .15f : .55f);
                icons.addView(old, new LinearLayout.LayoutParams(dp(30), dp(30)));
                TextView arrow = new TextView(c);
                arrow.setText("\u2192"); arrow.setTextColor(done ? 0x60ffffff : Color.WHITE); arrow.setPadding(dp(2), 0, dp(2), 0);
                icons.addView(arrow);
            }
            ImageView v = pic(key);
            v.setAlpha(done ? .25f : 1f);
            v.setPadding(dp(2), dp(2), dp(2), dp(2));
            if (i == first) { GradientDrawable ring = new GradientDrawable(); ring.setCornerRadius(dp(8)); ring.setStroke(dp(2), 0xffffc14d); v.setBackground(ring); }
            v.setContentDescription(names.get(i) + (done ? ", bought" : ""));
            v.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View w) { if (game) openPanel.run(); else toggle(key); } });
            icons.addView(v, new LinearLayout.LayoutParams(dp(36), dp(36)));
        }
        if (hint) next.setText(part > 0 ? "Read " + part + " of 6 items:\nscroll up in the shop" : "Open the shop once\nto check your build");
        else if (game) next.setText(names.isEmpty() ? "Your build fits" : first < 0 ? "Build is set" : "Change in your build\nto " + names.get(first));
        else next.setText(names.isEmpty() ? "" : first < 0 ? "Build complete" : names.get(first) + (tabs.get(first).isEmpty() ? "" : "\n" + tabs.get(first) + " tab"));
    }

    private ImageView pic(String key) {
        ImageView v = new ImageView(c);
        try (InputStream in = c.getAssets().open("items/" + key + ".webp")) { v.setImageBitmap(BitmapFactory.decodeStream(in)); }
        catch (java.io.IOException e) { v.setBackgroundColor(0xff2a3543); }
        return v;
    }

    void show(boolean on) {
        on = on && (game || !names.isEmpty());
        if (on == shown) return;
        if (on) { place(); wm.addView(view, lp); } else wm.removeView(view);
        shown = on;
    }
    void place() {
        Point s = new Point(); wm.getDefaultDisplay().getRealSize(s);
        view.measure(0, 0);
        lp.x = Math.max(0, Math.min(lp.x, s.x - view.getMeasuredWidth()));
        lp.y = Math.max(0, Math.min(lp.y, s.y - view.getMeasuredHeight()));
        if (shown) wm.updateViewLayout(view, lp);
    }
    /** Drag by the text to move the bar; tap the text to open the full panel. */
    private void dragOrTap() {
        final int slop = ViewConfiguration.get(c).getScaledTouchSlop();
        next.setOnTouchListener(new View.OnTouchListener() {
            float dx, dy, sx, sy; boolean drag;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: sx = e.getRawX(); sy = e.getRawY(); dx = lp.x - sx; dy = lp.y - sy; drag = false; break;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.hypot(e.getRawX() - sx, e.getRawY() - sy) > slop) drag = true;
                        if (drag) { lp.x = (int) (e.getRawX() + dx); lp.y = (int) (e.getRawY() + dy); place(); }
                        break;
                    case MotionEvent.ACTION_UP:
                        if (drag) Data.prefs(c).edit().putInt("barX", lp.x).putInt("barY", lp.y).apply();
                        else { v.performClick(); openPanel.run(); }
                        break;
                    default: break;
                }
                return true;
            }
        });
    }
    private int dp(float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }
}
