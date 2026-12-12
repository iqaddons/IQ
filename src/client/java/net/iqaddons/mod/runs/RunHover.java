package net.iqaddons.mod.runs;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.iqaddons.mod.model.kuudra.KuudraPhase;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Builds the run detail hover (same look as {@code /iq pb details}) from a normalized {@link RunData}. */
public final class RunHover {
    private RunHover() {}

    public record Timed(String name, long atMs) {}

    /** officialMs is -1 when unknown; verifiedBy only matters for VERIFIED runs. */
    public record RunData(long officialMs, long endedAt, String status, boolean test, int verifiedBy,
                          List<String> party, Map<KuudraPhase, Long> phasesMs,
                          List<Timed> supplies, List<Timed> fresh, Map<String, Character> ranks) {
        /** Without shared rank colors. */
        public RunData(long officialMs, long endedAt, String status, boolean test, int verifiedBy,
                       List<String> party, Map<KuudraPhase, Long> phasesMs, List<Timed> supplies, List<Timed> fresh) {
            this(officialMs, endedAt, status, test, verifiedBy, party, phasesMs, supplies, fresh, Map.of());
        }

        public boolean verified() {
            return "VERIFIED".equals(status);
        }

        /**
         * Color code for a name: the rank color this client learned itself (freshest), else the one stored with the run
         * (shared by the submitter), else fallback. IQ custom nick colors still win: they recolor names at render time.
         */
        public @NotNull String nameColor(@Nullable String name, @NotNull RunsFormat.Colors colors, @NotNull String fallback) {
            Character shared = name == null || ranks == null ? null : ranks.get(name.toLowerCase(Locale.ROOT));
            return colors.rank(name, shared != null ? "§" + shared : fallback);
        }
    }

    /** One entry of {@code GET /leaderboard}. */
    public static @NotNull RunData fromEntry(@NotNull JsonObject e) {
        return new RunData(lng(e, "officialMs", -1), lng(e, "endedAt", 0), str(e, "status", "UNVERIFIED"),
                bool(e, "test"), (int) lng(e, "verifiedBy", 0), names(arr(e, "party")), phases(obj(e, "phasesMs")),
                timed(arr(e, "supplies")), timed(arr(e, "fresh")),
                ranks(arr(e, "party"), arr(e, "supplies"), arr(e, "fresh")));
    }

    /** RunDetail JSON ({@code /sim} reply or {@code /admin/run/:id}). */
    public static @NotNull RunData fromDetail(@NotNull JsonObject d) {
        JsonObject run = obj(d, "run");
        JsonArray subs = arr(d, "submissions");
        JsonObject empty = new JsonObject();
        JsonObject r = run != null ? run : empty;
        return new RunData(lng(d, "officialMs", -1), lng(d, "endedAt", 0), str(d, "status", "PENDING"),
                bool(d, "test"), subs == null ? 0 : subs.size(), names(arr(r, "party")), phases(obj(r, "phasesMs")),
                timed(arr(r, "supplies")), timed(arr(r, "fresh")),
                ranks(arr(r, "party"), arr(r, "supplies"), arr(r, "fresh")));
    }

    public static @NotNull Component build(@NotNull RunData run, @NotNull RunsFormat.Colors colors, @NotNull ZoneId zone) {
        return Component.literal(text(run, colors, zone));
    }

    static @NotNull String text(@NotNull RunData run, @NotNull RunsFormat.Colors colors, @NotNull ZoneId zone) {
        StringBuilder sb = new StringBuilder();
        String time = run.officialMs() >= 0
                ? colors.overall(run.officialMs() / 1000.0) + RunsFormat.secs(run.officialMs()) + "s" : "§8-";
        String verdict;
        if (run.verified()) {
            verdict = run.verifiedBy() > 0
                    ? "verified by " + run.verifiedBy() + (run.verifiedBy() == 1 ? " player" : " players") : "verified";
        } else {
            verdict = "unverified";
        }
        sb.append("§aInfernal: ").append(time).append(" §7(").append(verdict).append(")\n");
        sb.append("§aDate: §f").append(RunsFormat.date(run.endedAt(), zone)).append(" - ")
                .append(RunsFormat.hourMinute(run.endedAt(), zone)).append("\n\n");

        sb.append("§b§lSplits§r"); // reset bold so the indent below is not widened
        for (KuudraPhase phase : KuudraPhase.RUN_PHASES) {
            Long ms = run.phasesMs().get(phase);
            sb.append("§r\n§r  ").append(colors.phaseLabel(phase)).append(phase.getDisplayName()).append("§8: ");
            if (ms != null && ms > 0) sb.append(colors.phaseValue(ms / 1000.0, phase)).append(RunsFormat.secs(ms));
            else sb.append("§8-");
        }

        List<Timed> supplies = new ArrayList<>(run.supplies());
        supplies.sort(Comparator.comparingLong(Timed::atMs));
        sb.append("\n\n§b§lSupply Times §8(§a").append(supplies.size()).append("§8/§a6§8)");
        if (supplies.isEmpty()) {
            sb.append("§r\n§r  §8-");
        } else {
            int n = 1;
            for (Timed s : supplies) {
                double sec = s.atMs() / 1000.0;
                sb.append("§r\n§r  ").append(run.nameColor(s.name(), colors, "§3")).append(s.name()).append(" §8(§7").append(n++).append("§8/§76§8) ")
                        .append(colors.supply(sec)).append(String.format(Locale.ROOT, "%.2fs", sec));
            }
        }

        // Fresh atMs is time since run start; /iq pb details (and the Freshers widget) count from BUILD start.
        long buildStart = run.phasesMs().getOrDefault(KuudraPhase.SUPPLIES, 0L);
        sb.append("\n\n§b§lFresh Times §8(§e").append(run.fresh().size()).append("§8)");
        if (run.fresh().isEmpty()) {
            sb.append("§r\n§r  §8-");
        } else {
            for (Timed f : run.fresh()) {
                double sec = Math.max(0L, f.atMs() - buildStart) / 1000.0;
                sb.append("§r\n§r  ").append(run.nameColor(f.name(), colors, "§3")).append(f.name()).append(" §8- ").append(colors.fresh(sec)).append("§l")
                        .append(String.format(Locale.ROOT, "%.2fs", sec));
            }
        }
        return sb.toString();
    }

    private static Map<KuudraPhase, Long> phases(@Nullable JsonObject o) {
        Map<KuudraPhase, Long> out = new EnumMap<>(KuudraPhase.class);
        if (o == null) return out;
        for (KuudraPhase p : KuudraPhase.RUN_PHASES) {
            JsonElement v = o.get(p.name());
            if (v != null && v.isJsonPrimitive() && v.getAsJsonPrimitive().isNumber()) out.put(p, v.getAsLong());
        }
        return out;
    }

    private static List<Timed> timed(@Nullable JsonArray a) {
        List<Timed> out = new ArrayList<>();
        if (a == null) return out;
        for (JsonElement e : a) {
            if (!e.isJsonObject()) continue;
            JsonObject o = e.getAsJsonObject();
            out.add(new Timed(cleanName(str(o, "name", "")), lng(o, "atMs", 0)));
        }
        return out;
    }

    private static final java.util.regex.Pattern RANK = java.util.regex.Pattern.compile("[0-9a-f]");

    /** Optional "rank" (one color char, 0-9 or a-f) of each named player; anything else is ignored. */
    private static Map<String, Character> ranks(@Nullable JsonArray... arrays) {
        Map<String, Character> out = new java.util.HashMap<>();
        for (JsonArray a : arrays) {
            if (a == null) continue;
            for (JsonElement e : a) {
                if (!e.isJsonObject()) continue;
                JsonObject o = e.getAsJsonObject();
                String name = cleanName(str(o, "name", ""));
                String rank = str(o, "rank", "");
                if (!UNKNOWN.equals(name) && RANK.matcher(rank).matches()) {
                    out.putIfAbsent(name.toLowerCase(Locale.ROOT), rank.charAt(0));
                }
            }
        }
        return Map.copyOf(out);
    }

    private static List<String> names(@Nullable JsonArray a) {
        List<String> out = new ArrayList<>();
        if (a == null) return out;
        for (JsonElement e : a) {
            if (!e.isJsonObject()) continue;
            out.add(cleanName(str(e.getAsJsonObject(), "name", "")));
        }
        return out;
    }

    /** Server names shown in a hover: no formatting codes, no line breaks or control characters, at most 16 chars; "Unknown" when empty. */
    /** Shown for a party member whose name never reached IQ (not loaded in at run start, or /nick). */
    public static final String UNKNOWN = "Unknown";

    static String cleanName(String name) {
        String v = name.replaceAll("§.?", "").replaceAll("[\\p{Cntrl}\\u2028\\u2029]", "").strip();
        if (v.length() > 16) v = v.substring(0, 16);
        return v.isEmpty() ? UNKNOWN : v;
    }

    private static String str(JsonObject o, String key, String def) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : def;
    }

    private static long lng(JsonObject o, String key, long def) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) return def;
        return e.getAsLong();
    }

    private static boolean bool(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean() && e.getAsBoolean();
    }

    private static JsonObject obj(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    private static JsonArray arr(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonArray() ? e.getAsJsonArray() : null;
    }
}
