package net.iqaddons.mod.gametest;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.iqaddons.mod.model.kuudra.KuudraPhase;
import net.iqaddons.mod.runs.RecordAnnounce;
import net.iqaddons.mod.runs.RunHover;
import net.iqaddons.mod.runs.RunsFormat;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;

import java.time.ZoneId;
import java.util.List;

/** Plain JVM checks for the record announcement line (AnnouncePayload from iq-runs via IQ Chat). */
public final class RecordAnnounceTest {
    private static final ZoneId UTC = ZoneId.of("UTC");

    /** Marks where the overall time color goes. */
    private static final RunsFormat.Colors MARK = new RunsFormat.Colors() {
        public String overall(double s) { return "<O>"; }
        public String phaseLabel(KuudraPhase p) { return ""; }
        public String phaseValue(double s, KuudraPhase p) { return ""; }
        public String supply(double s) { return ""; }
        public String fresh(double s) { return ""; }
    };
    private static final RunsFormat.Colors NONE = new RunsFormat.Colors() {
        public String overall(double s) { return ""; }
        public String phaseLabel(KuudraPhase p) { return ""; }
        public String phaseValue(double s, KuudraPhase p) { return ""; }
        public String supply(double s) { return ""; }
        public String fresh(double s) { return ""; }
    };

    private static final String RUN = """
        {"rank":1,"runId":7,"officialMs":51320,"endedAt":1796436240000,"status":"VERIFIED","test":false,"verifiedBy":3,
         "party":[{"uuid":"a","name":"A"},{"uuid":"b","name":"B"},{"uuid":"c","name":"C"},{"uuid":"d","name":"D"}],
         "phasesMs":{"SUPPLIES":19040,"BUILD":11030,"EATEN":2000,"STUN":2000,"DPS":5010,"SKIP":3010,"BOSS":8020},
         "supplies":[],"fresh":[]}
        """;

    private static JsonObject payload(String kind, String category, boolean test, String previous) {
        return JsonParser.parseString("{\"t\":\"announce\",\"kind\":\"" + kind + "\",\"category\":\"" + category
                + "\",\"test\":" + test + ",\"onlyUuids\":null,\"run\":" + RUN + ",\"previous\":" + previous + "}").getAsJsonObject();
    }

    public static void main(String[] args) {
        String prev = "{\"officialMs\":52380,\"party\":[\"E\",\"F\"]}";

        // Same style as the personal best messages: aqua title, no bold, no caps, gain in dark gray, no trailing dot.
        check(text(payload("NEW_RECORD", "daily", false, prev)).equals(
                "§d§l[IQ] §r§bNew Daily WR! §c52.38 §7> §951.32 §8(-1.06) §7by §fA§7's party"), "new daily: " + text(payload("NEW_RECORD", "daily", false, prev)));
        check(text(payload("NEW_RECORD", "weekly", false, "null")).equals(
                "§d§l[IQ] §r§bNew Weekly WR! §951.32 §7by §fA§7's party"), "null previous");
        check(text(payload("NEW_RECORD", "monthly", false, "{}")).equals(
                "§d§l[IQ] §r§bNew Monthly WR! §951.32 §7by §fA§7's party"), "empty previous");
        check(text(payload("TIED", "lifetime", false, prev)).equals(
                "§d§l[IQ] §r§bLifetime WR matched! §951.32 §7by §fA§7's party"), "tied lifetime");
        check(text(payload("NEW_RECORD", "daily", false, "{\"officialMs\":51320,\"party\":[]}")).equals(
                "§d§l[IQ] §r§bNew Daily WR! §c51.32 §7> §951.32 §7by §fA§7's party"), "no gain shown when equal");
        check(text(payload("TIED", "monthly", true, prev)).endsWith("§7's party §dTEST"), "test tied");
        check(text(payload("NEW_RECORD", "daily", true, "null")).endsWith("§7's party §dTEST"), "test new");
        check(text(payload("NEW_RECORD", "DAILY", false, "null")).contains("New Daily WR!"), "category case-insensitive");
        periodReset();
        check(RecordAnnounce.owner(List.of("Solo")).equals("Solo"), "solo run has no party suffix");
        check(RecordAnnounce.owner(List.of("", "B")).equals("B§7's party"), "first named member owns the party");
        check(RecordAnnounce.owner(List.of()).equals("unknown"), "no names");

        // The hover is the run hover, on the whole line.
        JsonObject p = payload("NEW_RECORD", "daily", false, prev);
        Component line = RecordAnnounce.line(p, NONE, UTC);
        check(line != null, "line rendered");
        RunHover.RunData run = RunHover.fromEntry(p.getAsJsonObject("run"));
        check(line.getStyle().getHoverEvent() instanceof HoverEvent.ShowText st
                && st.value().getString().equals(RunHover.build(run, NONE, UTC).getString()), "line hover = run hover");

        // Invalid payloads are dropped, never rendered half-way.
        check(RecordAnnounce.parse(payload("BROKEN", "daily", false, "null")) == null, "unknown kind");
        check(RecordAnnounce.parse(payload("NEW_RECORD", "yearly", false, "null")) == null, "unknown category");
        JsonObject noRun = payload("NEW_RECORD", "daily", false, "null");
        noRun.remove("run");
        check(RecordAnnounce.line(noRun, NONE, UTC) == null, "missing run");
        JsonObject noTime = payload("NEW_RECORD", "daily", false, "null");
        noTime.getAsJsonObject("run").remove("officialMs");
        check(RecordAnnounce.parse(noTime) == null, "run without time");
        check(RecordAnnounce.parse(new JsonObject()) == null, "empty payload");

        // Names never carry formatting codes.
        JsonObject sneaky = payload("TIED", "daily", false, "{\"officialMs\":1,\"party\":[\"§kX\"]}");
        sneaky.getAsJsonObject("run").getAsJsonArray("party").get(0).getAsJsonObject().addProperty("name", "§4Evil");
        String s = text(sneaky);
        check(!s.contains("§4") && !s.contains("§k") && s.contains("§fEvil"), "names cleaned: " + s);

        check(RecordAnnounce.Category.of("lifetime").icon.equals("♛") && RecordAnnounce.Category.of("daily").icon.equals("⚡")
                && RecordAnnounce.Category.of("weekly").icon.equals("✦") && RecordAnnounce.Category.of("monthly").icon.equals("✪"), "icons");
        // Possible WR (local, right after submit): biggest enabled category beaten, exact text.
        java.util.function.Predicate<RecordAnnounce.Category> all = c -> true;
        JsonObject recs = JsonParser.parseString("""
            {"generatedAt":1,"records":{"daily":{"officialMs":59000},"weekly":{"officialMs":57000},
             "monthly":{"officialMs":56000},"lifetime":{"officialMs":50000}}}
            """).getAsJsonObject();
        check(net.iqaddons.mod.runs.PossibleWr.pick(58_120, 59_999, recs, all) == RecordAnnounce.Category.DAILY, "beats daily only");
        check(net.iqaddons.mod.runs.PossibleWr.pick(56_500, 59_999, recs, all) == RecordAnnounce.Category.WEEKLY, "beats weekly -> weekly");
        check(net.iqaddons.mod.runs.PossibleWr.pick(49_000, 59_999, recs, all) == RecordAnnounce.Category.LIFETIME, "beats all -> lifetime");
        check(net.iqaddons.mod.runs.PossibleWr.pick(59_000, 59_999, recs, all) == null, "tie is not a possible WR");
        check(net.iqaddons.mod.runs.PossibleWr.pick(59_500, 59_999, recs, all) == null, "slower than all");
        check(net.iqaddons.mod.runs.PossibleWr.pick(56_500, 59_999, recs, c -> c == RecordAnnounce.Category.DAILY) == RecordAnnounce.Category.DAILY,
                "disabled categories skipped");
        check(net.iqaddons.mod.runs.PossibleWr.pick(56_500, 59_999, recs, c -> false) == null, "all disabled");
        JsonObject empty = JsonParser.parseString("{\"records\":{\"daily\":null,\"weekly\":{\"officialMs\":50000},\"monthly\":{\"officialMs\":50000},\"lifetime\":{\"officialMs\":50000}}}").getAsJsonObject();
        check(net.iqaddons.mod.runs.PossibleWr.pick(59_000, 59_999, empty, all) == RecordAnnounce.Category.DAILY, "empty category counts");
        check(net.iqaddons.mod.runs.PossibleWr.pick(60_500, 59_999, empty, all) == null, "over official max never");
        check(net.iqaddons.mod.runs.PossibleWr.pick(50_000, 0, empty, all) == null, "unknown max never");
        check(net.iqaddons.mod.runs.PossibleWr.pick(50_000, 59_999, new JsonObject(), all) == null, "no records");
        check(net.iqaddons.mod.runs.PossibleWr.pick(50_000, 59_999, null, all) == null, "null body");
        check(net.iqaddons.mod.runs.PossibleWr.pick(50_000, 59_999, JsonParser.parseString("{\"records\":{\"daily\":{\"officialMs\":\"x\"}}}").getAsJsonObject(), all) == null, "bad holder ignored");
        String possible = net.iqaddons.mod.runs.PossibleWr.text(RecordAnnounce.Category.DAILY, 58_120);
        check(possible.replaceAll("§.", "").equals("[IQ] Possible Daily WR! 58.12 - verifying, the result shows up in about 45s!"), "possible text: " + possible);
        check(possible.equals("§d§l[IQ] §r§bPossible Daily WR! §958.12 §7- verifying, the result shows up in about 45s!"), "possible colors: " + possible);

        System.out.println("RecordAnnounceTest passed");
    }

    private static String text(JsonObject payload) {
        RecordAnnounce.Announce a = RecordAnnounce.parse(payload);
        check(a != null, "payload parsed: " + payload);
        return RecordAnnounce.text(a, MARK);
    }

    /** Reset line: 00:00 UTC-4 = 04:00Z; 2026-12-07 is a Monday, 2027-02-01 a Monday and day 1. */
    private static void periodReset() {
        long day = java.time.Instant.parse("2026-12-05T04:00:00Z").toEpochMilli();
        var cross = net.iqaddons.mod.runs.PeriodReset.crossed(day - 1_000, day + 1_000);
        check(cross.equals(java.util.EnumSet.of(RecordAnnounce.Category.DAILY)), "daily cut: " + cross);
        check(net.iqaddons.mod.runs.PeriodReset.text(cross).equals(
                "§d§l[IQ] §r§bNew day, new records! §7Daily WR and rewards have been reset"), "daily line: " + net.iqaddons.mod.runs.PeriodReset.text(cross));
        long monday = java.time.Instant.parse("2026-12-07T04:00:00Z").toEpochMilli();
        cross = net.iqaddons.mod.runs.PeriodReset.crossed(monday - 1_000, monday);
        check(net.iqaddons.mod.runs.PeriodReset.text(cross).equals(
                "§d§l[IQ] §r§bNew week, new records! §7Daily and Weekly WRs and rewards have been reset"), "monday line: " + net.iqaddons.mod.runs.PeriodReset.text(cross));
        long first = java.time.Instant.parse("2026-12-01T04:00:00Z").toEpochMilli();
        check(net.iqaddons.mod.runs.PeriodReset.crossed(first - 1_000, first + 500).equals(java.util.EnumSet.of(
                RecordAnnounce.Category.DAILY, RecordAnnounce.Category.MONTHLY)), "day 1 (Tuesday)");
        long all = java.time.Instant.parse("2027-02-01T04:00:00Z").toEpochMilli();
        check(net.iqaddons.mod.runs.PeriodReset.text(net.iqaddons.mod.runs.PeriodReset.crossed(all - 1_000, all + 1_000)).equals(
                "§d§l[IQ] §r§bNew month, new records! §7Daily, Weekly and Monthly WRs and rewards have been reset"), "all three");
        check(net.iqaddons.mod.runs.PeriodReset.crossed(day - 3_600_000, day + 3 * 60_000).isEmpty(), "seen too late: skipped");
        check(net.iqaddons.mod.runs.PeriodReset.crossed(day + 1_000, day + 2_000).isEmpty(), "no cut in between");
        check(net.iqaddons.mod.runs.PeriodReset.crossed(java.time.Instant.parse("2026-12-05T00:00:00Z").toEpochMilli() - 1_000,
                java.time.Instant.parse("2026-12-05T00:00:00Z").toEpochMilli()).isEmpty(), "UTC midnight is not the cut");
        check(net.iqaddons.mod.runs.PeriodReset.text(java.util.EnumSet.noneOf(RecordAnnounce.Category.class)) == null, "nothing reset");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
