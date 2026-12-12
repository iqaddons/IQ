package net.iqaddons.mod.gametest;

import net.iqaddons.mod.utils.ServerTickClock;

public final class ServerTickClockTest {

    private static final long START = 1_000_000L;

    public static void main(String[] args) {
        frozenBeforeFirstPing();
        runsAtRealSpeedWhileAlive();
        burstOfPingsDoesNotSkip();
        freezesWhenServerStops();
        resumesWithoutJump();
        catchesUpGradually();
        holdsInsteadOfGoingBack();
        snapsOnlyOnHugeError();
        cancelDropsPendingCorrection();
        System.out.println("PASS: Server tick clock");
    }

    private static ServerTickClock alive() {
        ServerTickClock clock = new ServerTickClock();
        clock.millis(START);
        clock.onServerTick(START);
        return clock;
    }

    /** Reads the clock at {@code t}, with a ping every 50ms as on a healthy server. */
    private static long at(ServerTickClock clock, long t) {
        if (t % 50 == 0) clock.onServerTick(t);
        return clock.millis(t);
    }

    private static void ping(ServerTickClock clock, long from, long to) {
        for (long t = from; t <= to; t += 50) clock.onServerTick(t);
    }

    private static void frozenBeforeFirstPing() {
        ServerTickClock clock = new ServerTickClock();
        long first = clock.millis(START);
        check(first > 0, "reading must stay above the feature's unset sentinel");
        check(clock.millis(START + 5_000) == first, "no pings means no time");
    }

    private static void runsAtRealSpeedWhileAlive() {
        ServerTickClock clock = alive();
        long base = clock.millis(START);
        ping(clock, START + 50, START + 1_000);
        check(clock.millis(START + 1_000) - base == 1_000, "1s of pings is 1s");
        check(clock.millis(START + 1_020) - base == 1_020, "smooth between pings");
    }

    private static void burstOfPingsDoesNotSkip() {
        ServerTickClock clock = alive();
        long base = clock.millis(START);
        for (int i = 0; i < 10; i++) clock.onServerTick(START + 100);
        check(clock.millis(START + 100) - base == 100, "a burst of pings adds no time");
        long last = clock.millis(START + 100);
        for (long t = START + 101; t <= START + 140; t++) {
            long now = clock.millis(t);
            check(now - last <= 1, "no skip at " + t);
            last = now;
        }
    }

    private static void freezesWhenServerStops() {
        ServerTickClock clock = alive();
        long base = clock.millis(START);
        long frozen = clock.millis(START + 5_000);
        check(frozen - base == ServerTickClock.HOLD_MS, "runs only HOLD_MS past the last ping");
        check(clock.millis(START + 9_000) == frozen, "stays frozen");
    }

    private static void resumesWithoutJump() {
        ServerTickClock clock = alive();
        long frozen = clock.millis(START + 3_000);
        ping(clock, START + 3_000, START + 3_000);
        check(clock.millis(START + 3_000) == frozen, "no jump on resume");
        check(clock.millis(START + 3_030) == frozen + 30, "runs again");
    }

    private static void catchesUpGradually() {
        ServerTickClock clock = alive();
        long base = clock.millis(START);
        clock.adjust(100, START);
        check(at(clock, START + 50) - base == 100, "double speed while behind");
        check(at(clock, START + 100) - base == 200, "caught up after 100ms");
        check(at(clock, START + 150) - base == 250, "then real speed");
    }

    private static void holdsInsteadOfGoingBack() {
        ServerTickClock clock = alive();
        long before = at(clock, START + 50);
        clock.adjust(-100, START + 50);
        long last = before;
        for (long t = START + 51; t <= START + 400; t++) {
            long now = at(clock, t);
            check(now >= last, "never goes back at " + t);
            if (t == START + 150) check(now == before, "held for the 100ms it was ahead");
            if (t == START + 200) check(now == before + 50, "then real speed");
            last = now;
        }
    }

    private static void snapsOnlyOnHugeError() {
        ServerTickClock clock = alive();
        long base = clock.millis(START);
        clock.adjust(ServerTickClock.SNAP_MS + 1, START);
        check(clock.millis(START) - base == ServerTickClock.SNAP_MS + 1, "huge lag snaps forward");
    }

    private static void cancelDropsPendingCorrection() {
        ServerTickClock clock = alive();
        long base = clock.millis(START);
        clock.adjust(-100, START);
        clock.cancelAdjust();
        check(at(clock, START + 50) - base == 50, "runs at real speed after cancel");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
