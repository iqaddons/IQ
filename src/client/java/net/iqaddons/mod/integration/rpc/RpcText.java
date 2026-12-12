package net.iqaddons.mod.integration.rpc;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/** Turns a {@link RpcLine} choice into presence text. Null means the line has nothing to show. */
public final class RpcText {

    /** Discord rejects presence strings shorter than 2 or longer than 128 characters. */
    private static final int MIN_LENGTH = 2;
    private static final int MAX_LENGTH = 128;

    private RpcText() {
    }

    public static @Nullable String line(@NotNull RpcLine line, @NotNull RpcState s) {
        RpcProfile p = s.profile();
        return switch (line) {
            case Off -> null;
            case Tier -> s.tier() == null ? null : s.tier() + " Kuudra";
            case Phase -> s.phase() == null ? null : "Phase: " + s.phase();
            case TierAndPhase -> s.tier() == null || s.phase() == null ? null : s.tier() + " - " + s.phase();
            case PowerRank -> p == null || p.rank() == null ? null : "Power Rank #" + p.rank() + " - " + count(p.points()) + " pts";
            case PowerPoints -> p == null || p.points() <= 0 ? null : count(p.points()) + " Power pts";
            case PB -> p == null || p.bestMs() == null ? null : "PB " + formatMs(p.bestMs());
            case Completions -> p == null || p.completions() <= 0 ? null : plural(p.completions(), "completion", "completions");
            case Wins -> p == null || p.wins() <= 0 ? null : plural(p.wins(), "win", "wins");
            case TopTen -> p == null || p.top10() <= 0 ? null : plural(p.top10(), "top 10", "top 10s");
            case SessionRuns -> "Session: " + plural(s.sessionRuns(), "run", "runs");
            case Party -> "Party (" + s.partySize() + "/4)";
        };
    }

    /** Crimson Isle (where the Kuudra skull is) or a Kuudra instance, from Hypixel's location packet. */
    public static boolean isKuudraLocation(@Nullable String mode, @Nullable String map) {
        if ("crimson_isle".equalsIgnoreCase(mode) || "kuudra".equalsIgnoreCase(mode)) return true;
        return map != null && (map.equalsIgnoreCase("Crimson Isle") || map.toLowerCase(Locale.ROOT).contains("kuudra"));
    }

    /** {@code m:ss.SSS}, the same run time format as the site. */
    public static @NotNull String formatMs(long ms) {
        long minutes = ms / 60_000;
        long seconds = (ms / 1000) % 60;
        long millis = ms % 1000;
        return String.format(Locale.ROOT, "%d:%02d.%03d", minutes, seconds, millis);
    }

    public static @Nullable String clamp(@Nullable String text) {
        if (text == null) return null;
        String t = text.strip();
        if (t.length() < MIN_LENGTH) return null;
        return t.length() > MAX_LENGTH ? t.substring(0, MAX_LENGTH) : t;
    }

    private static String plural(int n, String one, String many) {
        return count(n) + " " + (n == 1 ? one : many);
    }

    private static String count(int n) {
        return String.format(Locale.US, "%,d", n);
    }
}
