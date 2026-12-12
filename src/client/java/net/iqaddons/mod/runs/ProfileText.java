package net.iqaddons.mod.runs;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Chat output of {@code /iq points} (Power Ranking profile) and {@code /iq style} (record style choice). */
public final class ProfileText {
    private static final String PREFIX = LeaderboardView.PREFIX;
    /** Highest first, like the server. */
    private static final List<RecordAnnounce.Category> ORDER = List.of(RecordAnnounce.Category.LIFETIME,
            RecordAnnounce.Category.MONTHLY, RecordAnnounce.Category.WEEKLY, RecordAnnounce.Category.DAILY);

    private ProfileText() {}

    /** {@code /iq points} from a GET player body. */
    public static @NotNull List<Component> points(@NotNull JsonObject p) {
        List<Component> out = new ArrayList<>();
        String name = str(p, "name");
        out.add(Component.literal(LeaderboardView.SEPARATOR));
        out.add(Component.literal(PREFIX + "§fPower Ranking §8- §b" + (name.isEmpty() ? "?" : name)));
        long points = num(p, "points");
        JsonElement rank = p.get("rank");
        if (rank != null && rank.isJsonPrimitive() && points > 0) {
            out.add(Component.literal("§7Rank §f#" + rank.getAsLong() + " §7with §e" + fmt(points) + (points == 1 ? " point" : " points")));
        } else {
            out.add(Component.literal("§7No points yet. A top 10 finish in a Daily, Weekly or Monthly gives them."));
        }
        out.add(Component.literal("§7Wins §f" + num(p, "wins") + " §8- §7Top 10s §f" + num(p, "top10")));
        JsonElement by = p.get("pointsByCategory");
        if (by != null && by.isJsonObject()) {
            JsonObject o = by.getAsJsonObject();
            out.add(Component.literal("§7Daily §f" + fmt(num(o, "daily")) + " §8- §7Weekly §f" + fmt(num(o, "weekly"))
                    + " §8- §7Monthly §f" + fmt(num(o, "monthly"))));
        }
        long best = num(p, "bestMs");
        if (best > 0) out.add(Component.literal("§7Best run §f" + RunsFormat.secs(best) + "s"));
        out.add(Component.literal(LeaderboardView.SEPARATOR));
        return out;
    }

    /** "§8(tracking since Dec 5, 2026)": the first run IQ has from the player, in the local calendar. */
    public static @NotNull String usingSince(long firstRunAt, @NotNull java.time.ZoneId zone) {
        java.time.LocalDate first = java.time.Instant.ofEpochMilli(firstRunAt).atZone(zone).toLocalDate();
        return "§8(tracking since " + first.format(java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)) + ")";
    }

    /** Hover of the since line: "§7First run tracked 5 days ago" (today, 1 day ago, N days ago). */
    public static @NotNull String sinceAgo(long firstRunAt, long nowMs, @NotNull java.time.ZoneId zone) {
        java.time.LocalDate first = java.time.Instant.ofEpochMilli(firstRunAt).atZone(zone).toLocalDate();
        long days = Math.max(0, java.time.temporal.ChronoUnit.DAYS.between(first, java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()));
        return "§7First run tracked " + (days == 0 ? "today" : days == 1 ? "1 day ago" : fmt(days) + " days ago");
    }

    /** Site profile page of a player. */
    public static final String PROFILE_URL = "https://www.kuudra.net/player?uuid=";

    /**
     * {@code /iq profile} from a GET player body: Power Ranking, personal best, total runs and every player stat.
     * Each average says how many samples it is made of; the rank shows once the player has enough runs.
     */
    public static @NotNull List<Component> profile(@NotNull JsonObject p) {
        List<Component> out = new ArrayList<>();
        String name = str(p, "name");
        JsonObject stats = p.has("stats") && p.get("stats").isJsonObject() ? p.getAsJsonObject("stats") : new JsonObject();
        long minRuns = num(stats, "minRuns");
        out.add(Component.literal(LeaderboardView.SEPARATOR));
        MutableComponent title = Component.literal(LeaderboardView.PREFIX + "§b" + (name.isEmpty() ? "?" : name) + "§f's Profile");
        String uuid = str(p, "uuid");
        if (!uuid.isEmpty()) {
            title.append(Component.literal(" §8[§esite§8]").withStyle(st -> st
                    .withClickEvent(new ClickEvent.OpenUrl(java.net.URI.create(PROFILE_URL + uuid)))
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal("§7Open the full profile on kuudra.net")))));
        }
        out.add(title);
        long firstRunAt = num(p, "firstRunAt");
        if (firstRunAt > 0) {
            long nowMs = System.currentTimeMillis();
            java.time.ZoneId zone = java.time.ZoneId.systemDefault();
            out.add(Component.literal(usingSince(firstRunAt, zone)).withStyle(st -> st
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal(sinceAgo(firstRunAt, nowMs, zone))))));
        }

        long points = num(p, "points");
        JsonElement rank = p.get("rank");
        out.add(Component.literal("§7Power Ranking " + (rank != null && rank.isJsonPrimitive() && points > 0
                ? "§f#" + rank.getAsLong() + " §8(§e" + fmt(points) + (points == 1 ? " point" : " points") + "§8)"
                : "§8no points yet")));
        long best = num(p, "bestMs");
        out.add(Component.literal("§7Personal Best " + (best > 0 ? "§a" + RunsFormat.secs(best) + "s" : "§8none yet")));
        long total = num(stats, "totalRuns");
        JsonObject rpd = obj(stats, "rpd");
        out.add(Component.literal("§7Total Runs §f" + fmt(total)
                + (rpd != null ? " §8(§f" + decimal(rpd) + " §7a day§8)" : "")));

        out.add(average("Avg Run Time", obj(stats, "run"), "run", "runs", minRuns));
        out.add(average("Avg Pull Time", obj(stats, "pull"), "pull", "pulls", minRuns));
        out.add(average("Avg Supply Pickup", obj(stats, "supply"), "run", "runs", minRuns));
        out.add(average("Avg Supply Placement", obj(stats, "place"), "placement", "placements", minRuns));

        JsonObject top = obj(stats, "top10");
        out.add(withRank(Component.literal("§7Top Leaderboards §f" + (top == null ? 0 : num(top, "value"))
                + (top != null && num(top, "value") == 1 ? " time" : " times")), top));
        JsonObject streak = obj(stats, "streak");
        long bestStreak = streak == null ? 0 : num(streak, "value");
        long now = streak == null ? 0 : num(streak, "n");
        out.add(withRank(Component.literal("§7Leaderboard Streak §f" + bestStreak + (bestStreak == 1 ? " day" : " days")
                + (now > 0 ? " §8(§fnow " + now + "§8)" : "")), streak));
        out.add(Component.literal(LeaderboardView.SEPARATOR));
        return out;
    }

    /** "Avg Run Time 61.20s (412 runs) #4", hover: how it is counted. */
    private static Component average(String label, @Nullable JsonObject s, String one, String many, long minRuns) {
        if (s == null) return Component.literal("§7" + label + " §8no data yet");
        long n = num(s, "n");
        MutableComponent line = Component.literal("§7" + label + " §f" + RunsFormat.secs(num(s, "value")) + "s §8("
                + fmt(n) + " " + (n == 1 ? one : many) + ")");
        line.withStyle(st -> st.withHoverEvent(new HoverEvent.ShowText(Component.literal(
                "§7Average of " + fmt(n) + " " + (n == 1 ? one : many) + " tracked by IQ.\n§7The best and worst 10% are left out."
                        + (minRuns > 0 ? "\n§7Ranked after " + minRuns + " runs." : "")))));
        return withRank(line, s);
    }

    private static Component withRank(MutableComponent line, @Nullable JsonObject s) {
        JsonElement r = s == null ? null : s.get("rank");
        if (r != null && r.isJsonPrimitive()) line.append(Component.literal(" §d#" + r.getAsLong()));
        return line;
    }

    private static @Nullable JsonObject obj(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    private static String decimal(JsonObject o) {
        JsonElement e = o.get("value");
        double v = e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsDouble() : 0;
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }

    /** {@code /iq style} from a GET or POST me/reward body. */
    public static @NotNull List<Component> style(@NotNull JsonObject s) {
        List<RecordAnnounce.Category> held = held(s);
        if (held.isEmpty()) {
            return List.of(Component.literal(PREFIX + "§7You don't hold a record right now, so there's no style to pick."));
        }
        RecordAnnounce.Category shown = RecordAnnounce.Category.of(str(s, "shown"));
        boolean auto = s.get("choice") == null || s.get("choice").isJsonNull();
        List<Component> out = new ArrayList<>();
        out.add(Component.literal(PREFIX + (shown == null ? "§7Record styles are off right now."
                : "§fYour nick shows the " + shown.chatColor + shown.icon + " " + shown.label + " §fstyle"
                + (auto ? " §7(your highest record)" : "") + "§f. Click one to switch:")));
        MutableComponent line = Component.empty();
        for (RecordAnnounce.Category c : held) {
            boolean on = c == shown && !auto;
            line.append(button((on ? "§a" : c.chatColor) + "[" + c.icon + " " + c.label + "]", "/iq style " + c.name().toLowerCase(Locale.ROOT),
                    "§7Show your " + c.label + " color and icon"));
            line.append(Component.literal(" "));
        }
        line.append(button((auto ? "§a" : "§7") + "[Auto]", "/iq style auto", "§7Always show your highest record"));
        out.add(line);
        return out;
    }

    /** The line after a successful change. */
    public static @NotNull Component changed(@NotNull JsonObject s) {
        RecordAnnounce.Category shown = RecordAnnounce.Category.of(str(s, "shown"));
        boolean auto = s.get("choice") == null || s.get("choice").isJsonNull();
        if (shown == null) return Component.literal(PREFIX + "§aSaved. §7Record styles are off right now, it shows once they're back.");
        return Component.literal(PREFIX + "§aDone! §fYour nick now shows the " + shown.chatColor + shown.icon + " " + shown.label
                + " §fstyle" + (auto ? " §7(your highest record)" : "") + "§f.");
    }

    private static List<RecordAnnounce.Category> held(JsonObject s) {
        List<RecordAnnounce.Category> out = new ArrayList<>();
        JsonElement h = s.get("held");
        if (h == null || !h.isJsonArray()) return out;
        JsonArray arr = h.getAsJsonArray();
        for (RecordAnnounce.Category c : ORDER) {
            for (JsonElement e : arr) {
                if (e.isJsonPrimitive() && c.name().equalsIgnoreCase(e.getAsString())) { out.add(c); break; }
            }
        }
        return out;
    }

    private static Component button(String text, String command, String hover) {
        return Component.literal(text).withStyle(st -> st
                .withClickEvent(new ClickEvent.RunCommand(command))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal(hover))));
    }

    /** Exact (case-insensitive) match in a GET players body, or null. */
    public static @Nullable String uuidOf(@NotNull JsonObject search, @NotNull String name) {
        JsonElement ps = search.get("players");
        if (ps == null || !ps.isJsonArray()) return null;
        for (JsonElement e : ps.getAsJsonArray()) {
            if (e.isJsonObject() && name.equalsIgnoreCase(str(e.getAsJsonObject(), "name"))) return str(e.getAsJsonObject(), "uuid");
        }
        return null;
    }

    private static String fmt(long n) {
        return String.format(Locale.ROOT, "%,d", n);
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : "";
    }

    private static long num(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? Math.round(e.getAsDouble()) : 0L;
    }
}
