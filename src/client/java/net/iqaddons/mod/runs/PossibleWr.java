package net.iqaddons.mod.runs;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.function.Predicate;

/**
 * The instant "Possible WR" line shown to the player right after their own run is submitted, before the server
 * verifies it (~45 s later the official record alert follows). Only this client sees it.
 */
public final class PossibleWr {
    private PossibleWr() {}

    /** Biggest first: a lifetime WR is also a monthly, weekly and daily one, so only the biggest is named. */
    private static final RecordAnnounce.Category[] BIGGEST_FIRST = {
            RecordAnnounce.Category.LIFETIME, RecordAnnounce.Category.MONTHLY,
            RecordAnnounce.Category.WEEKLY, RecordAnnounce.Category.DAILY};

    /**
     * The biggest enabled category this run beats, from a {@code GET records} body, or null.
     * An empty category (no holder yet) counts as beaten. Runs at or over officialMaxMs never count
     * (the server does not rank them); officialMaxMs <= 0 means unknown, so nothing is claimed.
     */
    public static @Nullable RecordAnnounce.Category pick(long totalMs, long officialMaxMs, @Nullable JsonObject body,
                                                         @NotNull Predicate<RecordAnnounce.Category> enabled) {
        if (totalMs <= 0 || officialMaxMs <= 0 || totalMs >= officialMaxMs || body == null) return null;
        JsonElement r = body.get("records");
        if (r == null || !r.isJsonObject()) return null;
        JsonObject records = r.getAsJsonObject();
        for (RecordAnnounce.Category c : BIGGEST_FIRST) {
            if (!enabled.test(c)) continue;
            String key = c.name().toLowerCase(java.util.Locale.ROOT);
            if (!records.has(key)) continue; // category not served: never guess
            JsonElement holder = records.get(key);
            if (holder == null || holder.isJsonNull()) return c;
            if (!holder.isJsonObject()) continue;
            JsonElement ms = holder.getAsJsonObject().get("officialMs");
            if (ms == null || !ms.isJsonPrimitive() || !ms.getAsJsonPrimitive().isNumber()) continue;
            if (totalMs < ms.getAsLong()) return c;
        }
        return null;
    }

    /** "[IQ] Possible Daily WR! 58.12 - verifying, the result shows up in about 45s!" */
    public static @NotNull String text(@NotNull RecordAnnounce.Category category, long totalMs) {
        return "§d§l[IQ] §r§bPossible " + category.label + " WR! §9" + RunsFormat.secs(totalMs)
                + " §7- verifying, the result shows up in about 45s!";
    }
}
