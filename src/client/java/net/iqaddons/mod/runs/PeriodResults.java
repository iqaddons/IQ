package net.iqaddons.mod.runs;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import lombok.extern.slf4j.Slf4j;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The chat line with the winners when a Daily, Weekly or Monthly ends. The server closes a period a few minutes after
 * it ends (late runs can still land), so each client asks for GET results once, {@link #READY_MS} plus a random delay
 * after the cut, and shows each ended period once (remembered in config/iq/runs-results.txt). A period that ended more
 * than {@link #MAX_AGE_MS} ago is never shown.
 */
@Slf4j
public final class PeriodResults {
    public static final PeriodResults INSTANCE = new PeriodResults();
    /** Server close grace (lateness 3 min + 5 min) plus a minute of margin. */
    static final long READY_MS = 9 * 60_000L;
    /** Spread of the first request over this window, so every client does not ask at the same second. */
    static final long JITTER_MS = 2 * 60_000L;
    static final long MAX_AGE_MS = 6 * 3_600_000L;
    /** Wait after an answer that did not have the period yet (or a failed request). */
    static final long RETRY_MS = 2 * 60_000L;
    private static final List<RecordAnnounce.Category> CATEGORIES =
            List.of(RecordAnnounce.Category.DAILY, RecordAnnounce.Category.WEEKLY, RecordAnnounce.Category.MONTHLY);

    private final long jitterMs = ThreadLocalRandom.current().nextLong(JITTER_MS);
    private final Map<RecordAnnounce.Category, Long> seen = new EnumMap<>(RecordAnnounce.Category.class);
    private boolean loaded;
    private volatile boolean inFlight;
    private long nextTryMs;
    private int ticks;

    private PeriodResults() {}

    public void register() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (++ticks % 200 == 0) check(client, System.currentTimeMillis()); // every 10 s
        });
    }

    private void check(Minecraft client, long nowMs) {
        if (client.player == null || inFlight || nowMs < nextTryMs || !WrSettings.resultsAlert()) return;
        if (!loaded) load(nowMs);
        List<RecordAnnounce.Category> due = due(nowMs);
        if (due.isEmpty()) return;
        inFlight = true;
        RunsClient.INSTANCE.results().whenComplete((reply, error) -> client.execute(() -> {
            inFlight = false;
            if (error != null || reply == null || reply.status() != 200) {
                nextTryMs = System.currentTimeMillis() + RETRY_MS;
                return;
            }
            String self = selfUuid();
            boolean waiting = false;
            for (RecordAnnounce.Category c : due) {
                JsonObject r = result(reply.body(), c);
                long start = previousStart(c, nowMs);
                if (r == null || longOf(r, "periodStart") != start) { waiting = true; continue; }
                seen.put(c, start);
                if (client.player == null || !WrSettings.resultsAlert()) continue;
                for (Component line : lines(c, r, self)) client.player.sendSystemMessage(line);
            }
            if (waiting) nextTryMs = System.currentTimeMillis() + RETRY_MS;
            save();
        }));
    }

    /** Categories whose last period ended READY_MS (+ jitter) to MAX_AGE_MS ago and was not shown yet. */
    private List<RecordAnnounce.Category> due(long nowMs) {
        List<RecordAnnounce.Category> out = new ArrayList<>();
        for (RecordAnnounce.Category c : CATEGORIES) {
            long cut = PeriodReset.periodStart(c, nowMs);
            long age = nowMs - cut;
            if (age < READY_MS + jitterMs || age > MAX_AGE_MS) continue;
            if (seen.getOrDefault(c, Long.MIN_VALUE) >= previousStart(c, nowMs)) continue;
            out.add(c);
        }
        return out;
    }

    /** Start of the period that ended at the latest cut. */
    static long previousStart(RecordAnnounce.Category c, long nowMs) {
        return PeriodReset.periodStart(c, PeriodReset.periodStart(c, nowMs) - 1);
    }

    private static @Nullable JsonObject result(JsonObject body, RecordAnnounce.Category c) {
        JsonElement all = body.get("results");
        if (all == null || !all.isJsonObject()) return null;
        JsonElement r = all.getAsJsonObject().get(c.name().toLowerCase(Locale.ROOT));
        return r != null && r.isJsonObject() ? r.getAsJsonObject() : null;
    }

    /**
     * "[IQ] The Daily is over! Fastest: A, B, C, D (45.12s), most runs: Carl (38)." with both top 10s on hover,
     * plus a second line when this player made a top 10. Empty when nobody made either top 10.
     */
    public static @NotNull List<Component> lines(@NotNull RecordAnnounce.Category c, @NotNull JsonObject r, @NotNull String selfUuid) {
        RunsFormat.Colors colors = RunsFormat.Live.INSTANCE;
        JsonArray fastest = array(r, "fastest");
        JsonArray completions = array(r, "completions");
        if (fastest.isEmpty() && completions.isEmpty()) return List.of();

        List<String> parts = new ArrayList<>();
        if (!fastest.isEmpty()) {
            JsonObject top = fastest.get(0).getAsJsonObject();
            long ms = longOf(top, "ms");
            parts.add("§7Fastest: §f" + String.join("§7, §f", memberNames(top)) + " §7("
                    + colors.overall(ms / 1000.0) + RunsFormat.secs(ms) + "s§7)");
        }
        if (!completions.isEmpty()) {
            JsonObject top = completions.get(0).getAsJsonObject();
            parts.add((parts.isEmpty() ? "§7Most runs: §f" : "§7most runs: §f") + nameOr(top) + " §7(" + longOf(top, "count") + ")");
        }
        String text = LeaderboardView.PREFIX + "§fThe " + c.label + " is over! " + String.join("§7, ", parts) + "§7.";

        MutableComponent hover = Component.literal("§d" + c.label + " results");
        hover.append(Component.literal("\n\n§6Fastest runs"));
        if (fastest.isEmpty()) hover.append(Component.literal("\n§7Nobody this time"));
        for (JsonElement e : fastest) {
            JsonObject f = e.getAsJsonObject();
            long ms = longOf(f, "ms");
            hover.append(Component.literal("\n§f" + longOf(f, "place") + ". " + colors.overall(ms / 1000.0) + RunsFormat.secs(ms)
                    + "s §7" + String.join(", ", memberNames(f)) + " §8+" + points(f)));
        }
        hover.append(Component.literal("\n\n§6Most completions"));
        if (completions.isEmpty()) hover.append(Component.literal("\n§7Nobody this time"));
        for (JsonElement e : completions) {
            JsonObject x = e.getAsJsonObject();
            long n = longOf(x, "count");
            hover.append(Component.literal("\n§f" + longOf(x, "place") + ". " + nameOr(x) + " §7- " + n + (n == 1 ? " run" : " runs")
                    + " §8+" + points(x)));
        }
        hover.append(Component.literal("\n\n§7Everyone in the top 10 got Power Ranking points."));

        List<Component> out = new ArrayList<>();
        out.add(Component.literal(text).withStyle(s -> s.withHoverEvent(new HoverEvent.ShowText(hover))));

        long mine = 0;
        for (JsonElement e : fastest) {
            JsonObject f = e.getAsJsonObject();
            JsonArray members = array(f, "members");
            for (JsonElement m : members) {
                if (m.isJsonObject() && selfUuid.equalsIgnoreCase(str(m.getAsJsonObject(), "uuid"))) mine += longOf(f, "points");
            }
        }
        for (JsonElement e : completions) {
            JsonObject x = e.getAsJsonObject();
            if (selfUuid.equalsIgnoreCase(str(x, "uuid"))) mine += longOf(x, "points");
        }
        if (mine > 0) {
            out.add(Component.literal(LeaderboardView.PREFIX + "§aYou made the top 10 and got §f+"
                    + String.format(Locale.ROOT, "%,d", mine) + " §aPower Ranking points, gg!"));
        }
        return out;
    }

    private static List<String> memberNames(JsonObject f) {
        List<String> names = new ArrayList<>();
        for (JsonElement m : array(f, "members")) {
            if (!m.isJsonObject()) continue;
            String n = str(m.getAsJsonObject(), "name");
            names.add(n.isEmpty() ? "?" : n);
        }
        return names;
    }

    private static String nameOr(JsonObject o) {
        String n = str(o, "name");
        return n.isEmpty() ? "?" : n;
    }

    private static String points(JsonObject o) {
        return String.format(Locale.ROOT, "%,d", longOf(o, "points"));
    }

    private static JsonArray array(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonArray() ? e.getAsJsonArray() : new JsonArray();
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : "";
    }

    static long longOf(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? Math.round(e.getAsDouble()) : -1L;
    }

    private static String selfUuid() {
        java.util.UUID id = Minecraft.getInstance().getUser().getProfileId();
        return id == null ? "" : id.toString();
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("iq").resolve("runs-results.txt");
    }

    /** Reads what was already shown. No file yet: the periods that already ended count as shown (nothing old pops up). */
    private void load(long nowMs) {
        loaded = true;
        try {
            Path f = file();
            if (Files.exists(f)) {
                for (String line : Files.readAllLines(f)) {
                    String[] kv = line.trim().split("=", 2);
                    if (kv.length != 2) continue;
                    for (RecordAnnounce.Category c : CATEGORIES) {
                        if (c.name().equalsIgnoreCase(kv[0])) seen.put(c, Long.parseLong(kv[1].trim()));
                    }
                }
                return;
            }
        } catch (Exception e) {
            log.debug("Could not read IQ runs results state", e);
        }
        for (RecordAnnounce.Category c : CATEGORIES) seen.put(c, previousStart(c, nowMs));
        save();
    }

    private void save() {
        try {
            Path f = file();
            Files.createDirectories(f.getParent());
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<RecordAnnounce.Category, Long> e : seen.entrySet()) {
                sb.append(e.getKey().name().toLowerCase(Locale.ROOT)).append('=').append(e.getValue()).append('\n');
            }
            Files.writeString(f, sb.toString());
        } catch (Exception e) {
            log.debug("Could not save IQ runs results state", e);
        }
    }
}
