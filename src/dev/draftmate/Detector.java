package dev.draftmate;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import org.json.JSONArray;
import org.json.JSONObject;

/** Watches the shared screen and reports heroes. Pictures stay in memory: nothing is saved or sent. */
final class Detector {
    interface Host { boolean mayLook(); void found(String json, int foes, boolean confirmed); void ended(); }

    static volatile String last = "{\"seq\":0}";
    static volatile boolean active;
    /** What the last look saw, shown in the app so that problems can be told apart. */
    static volatile String info = "";
    private static int looks;
    private static void tell(String s) { info = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date()) + ", " + s; }
    private static final long PAUSE_IN_MATCH = 5 * 60_000L, IDLE = 1000;

    private final Context c;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread thread = new HandlerThread("detector", android.os.Process.THREAD_PRIORITY_DEFAULT) /* background threads starve while the game loads */;
    private final Handler work;
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private Vision vision;
    private int width, height, density;
    private volatile boolean closed;
    private long pausedUntil;
    private int again;
    private long rest; // the scoreboard and shop stay open for a while: read them once, not every second
    private String previous = "", reported = "";
    private int[] pending; // last frame, kept while a guess waits for its second look
    private int pw, ph;
    private boolean looking;
    private static long seq = System.currentTimeMillis();

    Detector(Context c, Host host) { this.c = c; this.host = host; thread.start(); work = new Handler(thread.getLooper()); }

    /** Main thread, after the service has become a media projection foreground service. */
    void start(int code, Intent consent, Point screen, int dpi) {
        projection = ((MediaProjectionManager) c.getSystemService(Context.MEDIA_PROJECTION_SERVICE)).getMediaProjection(code, consent);
        if (projection == null) throw new IllegalStateException("no projection");
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { if (!closed) host.ended(); }
        }, main);
        density = dpi;
        size(screen);
        display = projection.createVirtualDisplay("DraftMate", width, height, density, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, main);
        active = true; looks = 0; tell("started");
        work.post(new Runnable() { @Override public void run() { // before the draft, not during it
            try { if (!closed && vision == null) vision = load(c); } catch (Throwable e) { broken(e); }
        } });
        work.post(tick);
    }
    private void size(Point s) {
        float k = Math.min(1f, 1600f / Math.max(s.x, s.y));
        width = Math.round(s.x * k) & ~1; height = Math.round(s.y * k) & ~1;
        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2);
    }
    void resize(final Point s) { work.post(new Runnable() { @Override public void run() { resizeNow(s); } }); }
    private void resizeNow(Point s) {
        if (closed || display == null) return;
        ImageReader old = reader;
        size(s);
        display.resize(width, height, density);
        display.setSurface(reader.getSurface());
        old.close();
        looking = false; pending = null;
    }
    void lookNow() { work.post(new Runnable() { @Override public void run() { pausedUntil = 0; rest = 0; previous = ""; reported = ""; work.removeCallbacks(tick); tick.run(); } }); }

    void close() {
        if (closed) return;
        closed = true; active = false;
        if (projection != null) projection.stop();
        work.removeCallbacksAndMessages(null);
        work.post(new Runnable() { @Override public void run() {
            if (display != null) display.release();
            if (reader != null) reader.close();
            if (vision != null) vision.close();
            thread.quitSafely();
        } });
    }

    private void broken(Throwable e) {
        Log.w("DraftMate", "scan failed", e);
        tell("problem: " + e.getClass().getSimpleName() + " " + e.getMessage());
        if (!(e instanceof LinkageError)) return;
        Data.prefs(c).edit().putBoolean("autoDetect", false).apply(); // this phone cannot run the text reader
        main.post(new Runnable() { @Override public void run() { if (!closed) host.ended(); } });
    }
    private final Runnable tick = new Runnable() { @Override public void run() {
        if (closed) return;
        long t = System.currentTimeMillis();
        boolean may = t >= rest && host.mayLook();
        if (!may || !looking) { // throw away frames from before, they may show our own panel
            looking = may; pending = null;
            try (Image old = reader.acquireLatestImage()) { /* discard */ } catch (RuntimeException e) { /* reader is being replaced */ }
            work.postDelayed(this, may ? 500 : IDLE);
            return;
        }
        Point real = new Point();
        ((android.view.WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealSize(real);
        if (real.x > real.y != width > height) { resizeNow(real); work.postDelayed(this, 500); return; } // the phone was turned and nobody told us
        try { look(); }
        catch (Throwable e) { broken(e); if (closed) return; }
        // Rest at least as long as the scan took, so slow phones keep half their time for the game.
        if (!closed) work.postDelayed(this, Math.max(IDLE, System.currentTimeMillis() - t));
    } };

    private void look() throws Exception {
        int w, h; int[] px;
        try (Image im = reader.acquireLatestImage()) {
            if (im == null) { // screen unchanged
                if (pending == null) { if (looks == 0) tell("no picture from Android yet"); return; }
                w = pw; h = ph; px = pending;
            } else {
            w = im.getWidth(); h = im.getHeight();
            if (w <= h) { tell("picture is upright " + w + "x" + h); return; }
            Image.Plane p = im.getPlanes()[0];
            ByteBuffer b = p.getBuffer(); int row = p.getRowStride(), pix = p.getPixelStride();
            px = new int[w * h]; byte[] line = new byte[w * pix];
            for (int y = 0; y < h; y++) {
                b.position(y * row); b.get(line, 0, line.length);
                for (int x = 0; x < w; x++) { int i = x * pix; px[y * w + x] = 0xff000000 | (line[i] & 255) << 16 | (line[i + 1] & 255) << 8 | line[i + 2] & 255; }
            }
            }
        }
        pending = null;
        if (vision == null) vision = load(c);
        vision.nick = Data.prefs(c).getString("nick", "");
        long t = System.nanoTime();
        Vision.Result r = vision.scan(px, w, h, System.currentTimeMillis() >= pausedUntil);
        looks++;
        if (r.phase == Vision.SHOP || r.phase == Vision.SCORE || System.currentTimeMillis() >= pausedUntil) // in a match keep the last useful line
        tell(r.phase == Vision.SHOP ? "shop with " + r.build.size() + " of 6 build items" : (r.phase == Vision.SCORE ? "scoreboard" : r.phase == Vision.LOADING ? "loading screen" : r.phase == Vision.DRAFT ? "draft" : "no draft") + (r.phase == Vision.NONE ? "" : " with " + r.count(r.allies) + " allies, " + r.count(r.foes) + " enemies, own hero " + (r.me == 0 ? "not found" : "found"))
            + ". Look " + looks + ", " + (System.nanoTime() - t) / 1000000 + " ms, " + w + "x" + h);
        if (r.phase == Vision.DRAFT && !r.nick.equals(vision.nick)) Data.prefs(c).edit().putString("nick", r.nick).apply(); // stays on the phone
        if (r.phase == Vision.NONE || closed || !host.mayLook()) return;
        boolean sure = r.phase == Vision.LOADING;
        if (r.phase >= Vision.SCORE) { match(r, px, w, h); return; }
        String now = new JSONObject().put("phase", sure ? "loading" : "draft").put("allies", list(r.allies)).put("foes", list(r.foes)).put("me", r.me).toString();
        // A draft guess must repeat in two scans in a row before it counts.
        if (!sure && !now.equals(previous)) { previous = now; pending = px; pw = w; ph = h; return; }
        previous = now;
        final int n = r.count(r.foes); final boolean confirmed = sure;
        // All ten known. Without the user's own hero look a few more times before resting.
        if (!sure) again = 0;
        if (sure && n + r.count(r.allies) == 10 && (r.me != 0 || ++again >= 8)) pausedUntil = System.currentTimeMillis() + PAUSE_IN_MATCH;
        if (now.equals(reported)) return;
        reported = now;
        final String json = new JSONObject(now).put("seq", ++seq).toString();
        last = json;
        main.post(new Runnable() { @Override public void run() { if (!closed) host.found(json, n, confirmed); } });
    }
    /** Scoreboard or shop. Both fade in, so two looks in a row must agree. */
    private void match(Vision.Result r, int[] px, int w, int h) throws Exception {
        final boolean score = r.phase == Vision.SCORE;
        JSONObject o = new JSONObject().put("phase", score ? "score" : "shop");
        if (score) {
            JSONObject items = new JSONObject();
            for (int i = 0; i < 5; i++) if (r.foes[i] != 0) items.put(String.valueOf(r.foes[i]), new JSONArray(r.foeItems.get(i)));
            o.put("allies", list(r.allies)).put("foes", list(r.foes)).put("me", r.me).put("items", items).put("own", new JSONArray(r.own));
        } else o.put("build", new JSONArray(r.build)).put("own", new JSONArray(r.own));
        String now = o.toString();
        if (!now.equals(previous)) { previous = now; pending = px; pw = w; ph = h; return; }
        rest = System.currentTimeMillis() + (score ? 5000 : r.build.size() < 6 ? 0 : 2000); // a scrolled list: keep looking
        if (now.equals(reported)) return;
        reported = now;
        if (score && r.count(r.foes) == 5) pausedUntil = System.currentTimeMillis() + PAUSE_IN_MATCH; // the match is running
        last = o.put("seq", ++seq).toString();
        final String json = last; final int n = score ? r.count(r.foes) : -1;
        main.post(new Runnable() { @Override public void run() { if (!closed) host.found(json, n, true); } });
    }
    private static JSONArray list(int[] a) { JSONArray j = new JSONArray(); for (int x : a) if (x != 0) j.put(x); return j; }

    private static Vision load(Context c) throws Exception {
        String[] id = new String(bytes(c, "ids.txt"), "UTF-8").trim().split("\\s+");
        int[] ids = new int[id.length]; String[] names = new String[id.length];
        JSONArray heroes = new JSONObject(Data.read(c, "heroes")).getJSONArray("heroes");
        for (int i = 0; i < id.length; i++) {
            ids[i] = Integer.parseInt(id[i]); names[i] = "";
            for (int k = 0; k < heroes.length(); k++) if (heroes.getJSONObject(k).getInt("id") == ids[i]) names[i] = heroes.getJSONObject(k).getString("name");
        }
        // Heroes released after this build have no portrait here, but the loading screen still names them.
        java.util.LinkedHashMap<Integer, String> extra = new java.util.LinkedHashMap<Integer, String>();
        for (int k = 0; k < heroes.length(); k++) extra.put(heroes.getJSONObject(k).getInt("id"), heroes.getJSONObject(k).getString("name"));
        for (int i : ids) extra.remove(i);
        int n = ids.length; ids = java.util.Arrays.copyOf(ids, n + extra.size()); names = java.util.Arrays.copyOf(names, n + extra.size());
        for (java.util.Map.Entry<Integer, String> e : extra.entrySet()) { ids[n] = e.getKey(); names[n++] = e.getValue(); }
        byte[] jpg = bytes(c, "heroes.jpg");
        BitmapFactory.Options o = new BitmapFactory.Options(); o.inScaled = false; o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap b = BitmapFactory.decodeByteArray(jpg, 0, jpg.length, o);
        int[] sheet = new int[b.getWidth() * b.getHeight()];
        b.getPixels(sheet, 0, b.getWidth(), 0, 0, b.getWidth(), b.getHeight()); b.recycle();
        byte[] ij = bytes(c, "items.jpg");
        Bitmap ib = BitmapFactory.decodeByteArray(ij, 0, ij.length, o);
        int[] items = new int[ib.getWidth() * ib.getHeight()];
        ib.getPixels(items, 0, ib.getWidth(), 0, 0, ib.getWidth(), ib.getHeight()); ib.recycle();
        return new Vision(bytes(c, "det.onnx"), bytes(c, "rec.onnx"), new String(bytes(c, "chars.txt"), "UTF-8"), ids, names, sheet, items, new String(bytes(c, "items.txt"), "UTF-8").trim().split("\\s+"));
    }
    private static byte[] bytes(Context c, String name) throws Exception {
        try (InputStream in = c.getAssets().open("vision/" + name)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        }
    }
}
