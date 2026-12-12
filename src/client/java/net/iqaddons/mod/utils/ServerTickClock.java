package net.iqaddons.mod.utils;

/**
 * Smooth timer clock that freezes while the server lags.
 *
 * <p>Time runs at real speed, so it never skips. Server pings only say the server is alive: pings arrive in bursts
 * after network lag, so counting them as ticks would make the timer jump. Without a ping for {@link #HOLD_MS}, the
 * clock stops until the next one.</p>
 *
 * <p>{@link #adjust} corrects the clock from server progress without jumping: it runs up to twice as fast while
 * behind and holds while ahead, so it never goes back. Only an error of {@link #SNAP_MS} or more is applied at once.</p>
 */
public final class ServerTickClock {

    /** How long the clock keeps running after the last ping before it treats the server as frozen. */
    public static final long HOLD_MS = 150L;
    /** Errors this large are applied at once; catching up at double speed would take too long. */
    public static final long SNAP_MS = 1_000L;

    // Starts above zero so that a reading is never zero, which callers may use as "unset".
    private long value = 50L;
    private long correction;
    private long lastPingMs = -1L;
    private long lastUpdateMs = -1L;

    public void onServerTick(long nowMs) {
        advance(nowMs);
        lastPingMs = nowMs;
    }

    public long millis(long nowMs) {
        advance(nowMs);
        return value;
    }

    /** Drops a correction still being eased in, e.g. when a new pickup starts. */
    public void cancelAdjust() {
        correction = 0L;
    }

    /** Moves the clock by {@code errorMs}: smoothly when small, at once when {@link #SNAP_MS} or more. */
    public void adjust(long errorMs, long nowMs) {
        advance(nowMs);
        if (errorMs >= SNAP_MS) {
            value += errorMs;
            correction = 0L;
        } else {
            correction = errorMs;
        }
    }

    private void advance(long nowMs) {
        if (lastUpdateMs < 0L) {
            lastUpdateMs = nowMs;
            return;
        }
        if (nowMs <= lastUpdateMs) return;

        long aliveUntil = lastPingMs < 0L ? lastUpdateMs : Math.max(lastUpdateMs, lastPingMs + HOLD_MS);
        long step = Math.min(nowMs, aliveUntil) - lastUpdateMs;
        lastUpdateMs = nowMs;

        if (correction > 0L) {
            long extra = Math.min(correction, step);
            step += extra;
            correction -= extra;
        } else if (correction < 0L) {
            long held = Math.min(-correction, step);
            step -= held;
            correction += held;
        }
        value += step;
    }
}
