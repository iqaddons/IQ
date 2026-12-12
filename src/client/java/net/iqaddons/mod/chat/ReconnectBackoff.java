package net.iqaddons.mod.chat;

import java.util.function.DoubleSupplier;

/**
 * Growing, slightly random reconnect delays: 2 s, 4 s, 8 s ... capped at 5 minutes, each
 * scaled by a random 0.75-1.25 so thousands of clients do not reconnect in the same second
 * after a server restart.
 */
public final class ReconnectBackoff {
    public static final long BASE_MILLIS = 2_000L;
    public static final long MAX_MILLIS = 300_000L;
    private final DoubleSupplier random;
    private int attempt;

    public ReconnectBackoff(DoubleSupplier random) {
        this.random = random;
    }

    public long next() {
        long raw = Math.min(MAX_MILLIS, BASE_MILLIS << Math.min(attempt, 8));
        attempt++;
        return jitter(raw);
    }

    /** A delay of at least {@code minimum}, used after errors that retrying soon cannot fix. */
    public long atLeast(long minimum) {
        return Math.max(next(), jitter(minimum));
    }

    public long jitter(long millis) {
        return Math.round(millis * (0.75 + 0.5 * random.getAsDouble()));
    }

    public void reset() {
        attempt = 0;
    }

    public int attempts() {
        return attempt;
    }
}
