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

/** Renders {@code /iq lb stats <stat>}: the all-time player stats rankings (no points, just stats). */
public final class StatsView {
    /** One ranked stat: command word, server key, title, short button text, button hover. */
    public record Stat(String word, String key, String title, String button, String hover) {}

    public static final List<Stat> STATS = List.of(
            new Stat("runtime", "run", "Avg Run Time", "Run Time", "Average time of every Infernal run"),
            new Stat("pull", "pull", "Avg Pull Time", "Pull Time", "Average time of your first Rend pull in phase 4"),
            new Stat("supply", "supply", "Avg Supply Pickup", "Supply", "Average time of your second supply"),
            new Stat("placement", "place", "Avg Supply Placement", "Placement", "Average time from pickup to place"),
            new Stat("perday", "rpd", "Avg Runs Per Day", "Per Day", "Infernal runs per day since your first one"),
            new Stat("top10", "top10", "Top Leaderboards", "Top 10", "Times in any top 10"),
            new Stat("streak", "streak", "Leaderboard Streak", "Streak", "Most days in a row in a Daily top 10"));

    private StatsView() {}

    public static @NotNull Stat byWord(@Nullable String word) {
        for (Stat s : STATS) if (s.word().equals(word)) return s;
        return STATS.getFirst();
    }

    public static @NotNull List<Component> lines(@NotNull Stat stat, @NotNull JsonObject body) {
        List<Component> out = new ArrayList<>();
        out.add(Component.literal(LeaderboardView.SEPARATOR));
        out.add(Component.literal(LeaderboardView.PREFIX + "§fStats Leaderboard - " + stat.title()));
        JsonElement el = body.get("rows");
        JsonArray rows = el != null && el.isJsonArray() ? el.getAsJsonArray() : new JsonArray();
        int rank = 0;
        for (JsonElement e : rows) {
            if (!e.isJsonObject() || rank >= LeaderboardView.MAX_ROWS) continue;
            JsonObject row = e.getAsJsonObject();
            rank++;
            long shown = num(row, "rank") > 0 ? num(row, "rank") : rank;
            String name = str(row, "name");
            out.add(Component.literal("§f" + shown + " §8- §f" + (name.isEmpty() ? "?" : name) + " §7" + value(stat, row)));
        }
        for (int empty = rank + 1; empty <= LeaderboardView.MAX_ROWS; empty++) {
            out.add(Component.literal("§f" + empty + " §8- §7N/A"));
        }
        out.add(Component.empty());
        long minRuns = num(body, "minRuns");
        boolean average = !stat.key().equals("top10") && !stat.key().equals("streak");
        out.add(Component.literal("§e(All time" + (average && minRuns > 0 ? ", ranked after " + minRuns + " runs" : "") + ")"));
        out.addAll(buttons(stat));
        out.add(Component.literal(LeaderboardView.SEPARATOR));
        return out;
    }

    /** "61.20s (412 runs)", "8.5 a day (412 runs)", "12 times", "5 days (now 2)". */
    static String value(Stat stat, JsonObject row) {
        long n = num(row, "n");
        return switch (stat.key()) {
            case "rpd" -> "§f" + decimal(row) + " §7a day §8(" + n + (n == 1 ? " run" : " runs") + ")";
            case "top10" -> {
                long v = num(row, "value");
                yield "§f" + v + (v == 1 ? " time" : " times");
            }
            case "streak" -> {
                long v = num(row, "value");
                yield "§f" + v + (v == 1 ? " day" : " days") + (n > 0 ? " §8(now " + n + ")" : "");
            }
            default -> {
                String unit = stat.key().equals("pull") ? (n == 1 ? " pull" : " pulls")
                        : stat.key().equals("place") ? (n == 1 ? " placement" : " placements")
                        : (n == 1 ? " run" : " runs");
                yield "§f" + RunsFormat.secs(num(row, "value")) + "s §8(" + n + unit + ")";
            }
        };
    }

    /** Two lines of stat buttons; the second ends with a way back to the main leaderboard. */
    static List<Component> buttons(Stat selected) {
        MutableComponent first = Component.empty();
        MutableComponent second = Component.empty();
        for (int i = 0; i < STATS.size(); i++) {
            Stat s = STATS.get(i);
            MutableComponent line = i < 4 ? first : second;
            if (i != 0 && i != 4) line.append(Component.literal(" "));
            line.append(Component.literal((s == selected ? "§a" : "§7") + "[" + s.button() + "]")
                    .withStyle(st -> st
                            .withClickEvent(new ClickEvent.RunCommand("/iq lb stats " + s.word()))
                            .withHoverEvent(new HoverEvent.ShowText(Component.literal("§f" + s.title() + "\n§7" + s.hover())))));
        }
        second.append(Component.literal(" §8| "));
        second.append(Component.literal("§7[Fastest]").withStyle(st -> st
                .withClickEvent(new ClickEvent.RunCommand("/iq lb daily"))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("§7Show the fastest runs")))));
        return List.of(first, second);
    }

    private static String decimal(JsonObject o) {
        JsonElement e = o.get("value");
        double v = e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsDouble() : 0;
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }

    private static long num(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsLong() : 0L;
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : "";
    }
}
