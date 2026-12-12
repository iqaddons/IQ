package net.iqaddons.mod.runs;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Renders the record announcement that iq-runs sends through IQ Chat (the {@code announce} frame,
 * an AnnouncePayload): one chat line whose hover is the run detail, like a {@code /iq lb} row.
 */
public final class RecordAnnounce {
    private RecordAnnounce() {}

    /** A record category: label and the chat color used for its title and icon. */
    public enum Category {
        DAILY("Daily", "⚡", "§e"),
        WEEKLY("Weekly", "✦", "§b"),
        MONTHLY("Monthly", "✪", "§d"),
        LIFETIME("Lifetime", "♛", "§6");

        public final String label;
        public final String icon;
        public final String chatColor;

        Category(String label, String icon, String chatColor) {
            this.label = label;
            this.icon = icon;
            this.chatColor = chatColor;
        }

        public static @Nullable Category of(@Nullable String id) {
            if (id == null) return null;
            for (Category c : values()) if (c.name().equalsIgnoreCase(id)) return c;
            return null;
        }
    }

    /** The parts of an AnnouncePayload the line needs. {@code previousMs} is -1 without a previous record. */
    public record Announce(boolean tied, Category category, boolean test, RunHover.RunData run,
                           long previousMs, List<String> previousParty, boolean hasPrevious) {}

    /** Parses an AnnouncePayload (or the {@code announce} frame carrying it); null when it is not a valid one. */
    public static @Nullable Announce parse(@NotNull JsonObject payload) {
        String kind = str(payload, "kind");
        boolean tied;
        if ("NEW_RECORD".equals(kind)) tied = false;
        else if ("TIED".equals(kind)) tied = true;
        else return null;
        Category category = Category.of(str(payload, "category"));
        if (category == null) return null;
        JsonElement run = payload.get("run");
        if (run == null || !run.isJsonObject()) return null;
        RunHover.RunData data = RunHover.fromEntry(run.getAsJsonObject());
        if (data.officialMs() < 0) return null;
        JsonElement test = payload.get("test");
        boolean isTest = test != null && test.isJsonPrimitive() && test.getAsJsonPrimitive().isBoolean() && test.getAsBoolean();

        long previousMs = -1;
        List<String> previousParty = new ArrayList<>();
        boolean hasPrevious = false;
        JsonElement previous = payload.get("previous");
        if (previous != null && previous.isJsonObject()) {
            JsonObject p = previous.getAsJsonObject();
            hasPrevious = true;
            JsonElement ms = p.get("officialMs");
            if (ms != null && ms.isJsonPrimitive() && ms.getAsJsonPrimitive().isNumber()) previousMs = ms.getAsLong();
            JsonElement party = p.get("party");
            if (party != null && party.isJsonArray()) {
                for (JsonElement e : party.getAsJsonArray()) {
                    String name = e.isJsonPrimitive() ? e.getAsString()
                            : e.isJsonObject() ? str(e.getAsJsonObject(), "name") : null;
                    if (name != null && !name.isEmpty()) previousParty.add(clean(name));
                }
            }
        }
        return new Announce(tied, category, isTest, data, previousMs, previousParty, hasPrevious);
    }

    /**
     * The legacy-formatted line text, same style as the personal best messages (aqua title, no bold, no caps):
     * {@code [IQ] New Daily WR! 45.32 > 45.00 (-0.32) by DarkJota's party} (old time red, new time blue, gain dark
     * gray; no old time without a previous WR) or {@code [IQ] Daily WR matched! 45.00 by DarkJota's party}.
     * The full run is in the hover.
     */
    public static @NotNull String text(@NotNull Announce a, @NotNull RunsFormat.Colors colors) {
        String label = a.category().label;
        String title = a.tied() ? label + " WR matched!" : "New " + label + " WR!";
        long ms = a.run().officialMs();
        boolean beat = !a.tied() && a.hasPrevious() && a.previousMs() >= 0;
        StringBuilder sb = new StringBuilder("§d§l[IQ] §r§b").append(title).append(" ");
        if (beat) sb.append("§c").append(RunsFormat.secs(a.previousMs())).append(" §7> ");
        sb.append("§9").append(RunsFormat.secs(ms));
        if (beat && a.previousMs() > ms) sb.append(" §8(-").append(RunsFormat.secs(a.previousMs() - ms)).append(")");
        sb.append(" §7by ").append(a.run().nameColor(firstNamed(a.run().party()), colors, "§f")).append(owner(a.run().party()));
        if (a.test()) sb.append(" §dTEST");
        return sb.toString();
    }

    /** "Name" for a solo run, "Name's party" otherwise; Name is the first named member. */
    public static @NotNull String owner(@NotNull List<String> party) {
        String first = null;
        int named = 0;
        for (String raw : party) {
            String name = clean(raw);
            if (name.isEmpty()) continue;
            named++;
            if (first == null) first = name;
        }
        if (first == null) return "unknown";
        return party.size() > 1 || named > 1 ? first + "§7's party" : first;
    }

    /** The first named party member (cleaned), or null. */
    static @Nullable String firstNamed(@NotNull List<String> party) {
        for (String raw : party) {
            String name = clean(raw);
            if (!name.isEmpty()) return name;
        }
        return null;
    }

    /** The chat line with the run hover, or null when the payload is not a valid announcement. */
    public static @Nullable Component line(@NotNull JsonObject payload, @NotNull RunsFormat.Colors colors, @NotNull ZoneId zone) {
        Announce a = parse(payload);
        if (a == null) return null;
        Component hover = RunHover.build(a.run(), colors, zone);
        return Component.literal(text(a, colors)).withStyle(s -> s.withHoverEvent(new HoverEvent.ShowText(hover)));
    }

    /** Names come from the server; never let one carry formatting codes. */
    private static String clean(String name) {
        return name.replaceAll("§.?", "");
    }

    private static @Nullable String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }
}
