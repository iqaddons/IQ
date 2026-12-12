package net.iqaddons.mod.runs;

/**
 * Remote switches served by GET config; everything is off until the first successful fetch.
 * officialMaxMs: runs at or over it are never ranked (0 = unknown).
 * statsMaxMs: runs up to it are sent for player stats (0 = server without stats: only runs under clientMaxMs).
 */
public record RunsRemoteConfig(long clientMaxMs, boolean submitEnabled, boolean showSubmitToast,
                               boolean leaderboardEnabled, boolean rewardsEnabled, long officialMaxMs,
                               long statsMaxMs) {
    /** Longest run sent to the server: the stats max when the server has one, else the leaderboard cut. */
    public long sendMaxMs() {
        return statsMaxMs > 0L ? statsMaxMs : clientMaxMs;
    }

    public static RunsRemoteConfig disabled() {
        return new RunsRemoteConfig(0L, false, false, false, false, 0L, 0L);
    }
}
