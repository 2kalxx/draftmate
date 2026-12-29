package dev.draftmate;

/** Follows which app is in front and tells a fresh game start from a short trip to another app. Plain Java, tested in test/TestClock.java. */
final class GameClock {
    private static final long AWAY = 5 * 60_000L, FRESH = 30_000L, WINDOW = 90_000L;
    volatile boolean open;
    private long left = Long.MIN_VALUE / 2, started, handled;

    /** An app came to the front at this time. Must be called in time order. */
    void front(boolean game, long at) {
        if (game && !open && at - left > AWAY) started = at;
        if (!game && open) left = at;
        open = game;
    }
    /** True once for each fresh start, and only right after it, so a helper restarted in the middle of a match stays quiet. */
    boolean justStarted(long now) {
        if (!open || started == handled || now - started > FRESH) return false;
        handled = started;
        return true;
    }
    /** Updates may still be installed until this time: the game is loading and no match can be running yet. */
    long deadline() { return started + WINDOW; }
    /** How long a "check the shop" hint may still stay on screen: it must not cover the whole match. part: some items were already read. */
    static long hintLeft(boolean part, long since, long now) { return now < since ? 0 : Math.max(0, since + (part ? 15_000L : 3 * 60_000L) - now); }
}
