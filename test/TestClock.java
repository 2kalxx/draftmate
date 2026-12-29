package dev.draftmate;
public class TestClock {
    static void is(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    public static void main(String[] a) {
        long m = 60_000, t = 1000 * m; GameClock c = new GameClock();
        is(!c.justStarted(t), "nothing open");
        c.front(true, t); is(c.justStarted(t + 2000), "first start"); is(!c.justStarted(t + 4000), "only once"); is(c.deadline() == t + 90_000, "window");
        c.front(false, t + 10 * m); is(!c.justStarted(t + 10 * m), "closed");
        c.front(true, t + 12 * m); is(!c.justStarted(t + 12 * m + 1000), "short trip during a match");
        c.front(false, t + 20 * m); c.front(false, t + 21 * m); c.front(true, t + 26 * m); is(c.justStarted(t + 26 * m + 1000), "new session");
        GameClock r = new GameClock(); r.front(true, t); is(!r.justStarted(t + 8 * m), "helper restarted mid-match");
        is(GameClock.hintLeft(true, t, t) == 15_000 && GameClock.hintLeft(true, t, t + 15_000) == 0, "partly read shop: short hint");
        is(GameClock.hintLeft(false, t, t + m) == 2 * m && GameClock.hintLeft(false, t, t + 20 * m) == 0 && GameClock.hintLeft(false, 0, t) == 0, "hint gone later and after a restart");
        System.out.println("game start rules OK");
    }
}
