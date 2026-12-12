package net.iqaddons.mod.runs;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.NotNull;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/** Renders the {@code /iq lb} chat output from a leaderboard response body. */
public final class LeaderboardView {
    public static final List<String> PERIODS = List.of("daily", "weekly", "monthly", "lifetime");
    public static final String PREFIX = "§d§l[IQ] §r";
    /** Same separator as {@code /iq pb}. */
    public static final String SEPARATOR = "§8§m--------------------";
    public static final int MAX_ROWS = 10;

    private LeaderboardView() {}

    public static @NotNull List<Component> lines(@NotNull String period, @NotNull JsonObject body,
                                                 @NotNull RunsFormat.Colors colors, @NotNull ZoneId zone) {
        List<Component> out = new ArrayList<>();
        out.add(Component.literal(SEPARATOR));
        out.add(Component.literal(PREFIX + "§fInfernal Kuudra WR Leaderboard"));
        JsonElement el = body.get("entries");
        JsonArray entries = el != null && el.isJsonArray() ? el.getAsJsonArray() : new JsonArray();
        int rank = 0;
        for (JsonElement e : entries) {
            if (!e.isJsonObject() || rank >= MAX_ROWS) continue;
            JsonObject entry = e.getAsJsonObject();
            RunHover.RunData run = RunHover.fromEntry(entry);
            rank++;
            JsonElement r = entry.get("rank");
            int shownRank = r != null && r.isJsonPrimitive() && r.getAsJsonPrimitive().isNumber() ? r.getAsInt() : rank;
            out.add(row(shownRank, run, colors, zone));
        }
        for (int empty = rank + 1; empty <= MAX_ROWS; empty++) {
            out.add(Component.literal("§f" + empty + " §8- §7N/A"));
        }
        out.add(Component.empty());
        out.add(Component.literal("§e" + description(period)));
        out.add(buttons(period));
        out.add(Component.literal(SEPARATOR));
        return out;
    }

    static Component row(int rank, RunHover.RunData run, RunsFormat.Colors colors, ZoneId zone) {
        String time = run.officialMs() >= 0
                ? colors.overall(run.officialMs() / 1000.0) + RunsFormat.secs(run.officialMs()) + "s" : "§8-";
        StringBuilder names = new StringBuilder();
        for (String name : run.party()) {
            if (!names.isEmpty()) names.append("§7, ");
            names.append(run.nameColor(name, colors, "§f")).append(name);
        }
        String text = "§f" + rank + " §8- " + time + (run.test() ? " §dTEST" : "") + " §7(" + names + "§7)";
        Component hover = RunHover.build(run, colors, zone);
        return Component.literal(text).withStyle(s -> s.withHoverEvent(new HoverEvent.ShowText(hover)));
    }

    /** When the selected period resets; the server cuts periods at fixed UTC-4 (Hypixel time). */
    static String description(String period) {
        return switch (period) {
            case "daily" -> "(Resets every day at 00:00 UTC-4)";
            case "weekly" -> "(Resets every Monday at 00:00 UTC-4)";
            case "monthly" -> "(Resets on day 1 at 00:00 UTC-4)";
            default -> "(All-time best runs)";
        };
    }

    static Component buttons(String selected) {
        MutableComponent line = Component.empty();
        for (int i = 0; i < PERIODS.size(); i++) {
            String p = PERIODS.get(i);
            String label = Character.toUpperCase(p.charAt(0)) + p.substring(1);
            if (i > 0) line.append(Component.literal(" "));
            line.append(Component.literal((p.equals(selected) ? "§a" : "§7") + "[" + label + "]")
                    .withStyle(s -> s
                            .withClickEvent(new ClickEvent.RunCommand("/iq lb " + p))
                            .withHoverEvent(new HoverEvent.ShowText(Component.literal("§7Show the " + p + " leaderboard")))));
        }
        line.append(Component.literal(" §8| "));
        line.append(Component.literal("§7[Completions]").withStyle(s -> s
                .withClickEvent(new ClickEvent.RunCommand("/iq lb completions " + (COMPLETION_PERIODS.contains(selected) ? selected : "daily")))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("§7Show who completed the most Infernal runs")))));
        line.append(Component.literal(" "));
        line.append(Component.literal("§7[Stats]").withStyle(s -> s
                .withClickEvent(new ClickEvent.RunCommand("/iq lb stats"))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("§7Show the player stats rankings")))));
        return line;
    }

    /** Periods of the completions ranking (no Lifetime). */
    public static final List<String> COMPLETION_PERIODS = List.of("daily", "weekly", "monthly");

    /** {@code /iq lb completions} output from a GET completions body. */
    public static @NotNull List<Component> completionLines(@NotNull String period, @NotNull JsonObject body) {
        List<Component> out = new ArrayList<>();
        out.add(Component.literal(SEPARATOR));
        out.add(Component.literal(PREFIX + "§fMost Infernal Completions"));
        JsonElement el = body.get("entries");
        JsonArray entries = el != null && el.isJsonArray() ? el.getAsJsonArray() : new JsonArray();
        int rank = 0;
        for (JsonElement e : entries) {
            if (!e.isJsonObject() || rank >= MAX_ROWS) continue;
            JsonObject entry = e.getAsJsonObject();
            rank++;
            String name = str(entry, "name");
            long count = entry.has("count") && entry.get("count").isJsonPrimitive() ? entry.get("count").getAsLong() : 0L;
            out.add(Component.literal("§f" + rank + " §8- §f" + (name.isEmpty() ? "?" : name) + " §7(" + count + (count == 1 ? " run" : " runs") + ")"));
        }
        for (int empty = rank + 1; empty <= MAX_ROWS; empty++) {
            out.add(Component.literal("§f" + empty + " §8- §7N/A"));
        }
        out.add(Component.empty());
        out.add(Component.literal("§e" + description(period)));
        out.add(completionButtons(period));
        out.add(Component.literal(SEPARATOR));
        return out;
    }

    static Component completionButtons(String selected) {
        MutableComponent line = Component.empty();
        for (int i = 0; i < COMPLETION_PERIODS.size(); i++) {
            String p = COMPLETION_PERIODS.get(i);
            String label = Character.toUpperCase(p.charAt(0)) + p.substring(1);
            if (i > 0) line.append(Component.literal(" "));
            line.append(Component.literal((p.equals(selected) ? "§a" : "§7") + "[" + label + "]")
                    .withStyle(s -> s
                            .withClickEvent(new ClickEvent.RunCommand("/iq lb completions " + p))
                            .withHoverEvent(new HoverEvent.ShowText(Component.literal("§7Show the " + p + " completions")))));
        }
        line.append(Component.literal(" §8| "));
        line.append(Component.literal("§7[Fastest]").withStyle(s -> s
                .withClickEvent(new ClickEvent.RunCommand("/iq lb " + selected))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("§7Show the fastest runs")))));
        line.append(Component.literal(" "));
        line.append(Component.literal("§7[Stats]").withStyle(s -> s
                .withClickEvent(new ClickEvent.RunCommand("/iq lb stats"))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("§7Show the player stats rankings")))));
        return line;
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : "";
    }
}
