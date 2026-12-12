package net.iqaddons.mod.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.iqaddons.mod.events.impl.skyblock.KuudraRunEndEvent;
import net.iqaddons.mod.model.kuudra.KuudraPhase;
import net.iqaddons.mod.model.kuudra.KuudraTier;
import net.iqaddons.mod.runs.RunEvidence;
import net.iqaddons.mod.runs.RunPayloadBuilder;

import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Plain JVM checks for the run payload builder: eligibility, caps and the shapes the iq-runs schema expects. */
public final class RunPayloadTest {
    private static final UUID SELF = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final long STARTED = 1_000_000L;

    public static void main(String[] args) {
        KuudraRunEndEvent ok = end(KuudraRunEndEvent.EndReason.COMPLETED, KuudraTier.INFERNAL, 51_340);
        Optional<JsonObject> built = build(ok, new RunEvidence(STARTED), false, 55_000);
        check(built.isPresent(), "completed T5 run builds");
        JsonObject json = built.get();
        check(json.get("totalMs").getAsLong() == 51_340, "totalMs 51340");
        check(json.get("tier").getAsInt() == 5, "tier 5");
        check(json.get("splitsVersion").getAsInt() == 2, "splitsVersion 2");
        check(!json.has("license"), "no license key");
        check(json.has("serverClockMs") && json.get("serverClockMs").isJsonNull(), "serverClockMs present and null");
        JsonObject phases = json.getAsJsonObject("phasesMs");
        check(phases.size() == 7, "7 phases");
        long sum = 0;
        for (KuudraPhase p : KuudraPhase.RUN_PHASES) {
            check(phases.has(p.name()), "phase key " + p.name());
            sum += phases.get(p.name()).getAsLong();
        }
        check(Math.abs(sum - 51_340) <= 100, "phase sum matches total");
        check(json.get("endedAt").getAsLong() - json.get("startedAt").getAsLong() == 51_340, "duration relation");

        check(build(end(KuudraRunEndEvent.EndReason.DEFEATED, KuudraTier.INFERNAL, 51_340), new RunEvidence(STARTED), false, 55_000).isEmpty(), "defeated -> empty");
        check(build(end(KuudraRunEndEvent.EndReason.COMPLETED, KuudraTier.FIERY, 51_340), new RunEvidence(STARTED), false, 55_000).isEmpty(), "T4 -> empty");
        check(build(ok, new RunEvidence(STARTED), true, 55_000).isEmpty(), "debug -> empty");
        RunEvidence debugEv = new RunEvidence(STARTED);
        debugEv.markDebug(true);
        check(debugEv.isDebug() && !new RunEvidence(STARTED).isDebug(), "debug flag captured on evidence");
        check(build(ok, debugEv, debugEv.isDebug(), 55_000).isEmpty(), "captured debug flag -> empty for completed run");
        check(build(end(KuudraRunEndEvent.EndReason.COMPLETED, KuudraTier.INFERNAL, 55_000), new RunEvidence(STARTED), false, 55_000).isEmpty(), "55000 ms -> empty");

        JsonArray party = json.getAsJsonArray("party");
        check(party.size() == 1, "empty party -> one member");
        check(SELF.toString().equals(party.get(0).getAsJsonObject().get("uuid").getAsString()), "party member is self uuid");
        check("Self".equals(party.get(0).getAsJsonObject().get("name").getAsString()), "party member is self name");

        RunEvidence big = new RunEvidence(STARTED);
        for (int i = 0; i < 201; i++) big.addEvent(i, "PHASE", "line " + i);
        big.addEvent(5, "PHASE", "x".repeat(300));
        big.setParty(List.of(
                new RunEvidence.Member(SELF, "Self"),
                new RunEvidence.Member(UUID.randomUUID(), "B"),
                new RunEvidence.Member(UUID.randomUUID(), "C"),
                new RunEvidence.Member(UUID.randomUUID(), "D"),
                new RunEvidence.Member(UUID.randomUUID(), "E")));
        JsonObject bigJson = build(ok, big, false, 55_000).get();
        check(bigJson.getAsJsonArray("events").size() == 200, "201 events -> 200");
        check(bigJson.getAsJsonArray("party").size() == 4, "party capped at 4");

        RunEvidence longLine = new RunEvidence(STARTED);
        longLine.addEvent(1, "PHASE", "y".repeat(300));
        longLine.addEvent(2, "PHASE", "a\u0000b");
        JsonArray evs = build(ok, longLine, false, 55_000).get().getAsJsonArray("events");
        check(evs.get(0).getAsJsonObject().get("line").getAsString().length() == 256, "line cut to 256");
        check("ab".equals(evs.get(1).getAsJsonObject().get("line").getAsString()), "NUL stripped");

        RunEvidence sup = new RunEvidence(STARTED);
        UUID other = UUID.randomUUID();
        sup.addSupplyAtSeconds(other, "Other", 12.5);
        sup.addSupply(null, "Ghost", -5);
        sup.addFreshAtEpoch(null, "Fresher", STARTED + 4000, 37);
        sup.setServerClockMs(123L);
        sup.setServerName("m1A");
        JsonObject sj = build(ok, sup, false, 55_000).get();
        JsonObject s0 = sj.getAsJsonArray("supplies").get(0).getAsJsonObject();
        check(s0.get("atMs").getAsLong() == 12_500, "supply atMs 12500");
        check(other.toString().equals(s0.get("uuid").getAsString()), "supply uuid dashed");
        JsonObject s1 = sj.getAsJsonArray("supplies").get(1).getAsJsonObject();
        check(s1.get("uuid").isJsonNull() && s1.get("atMs").getAsLong() == 0, "null uuid, atMs clamped");
        JsonObject f0 = sj.getAsJsonArray("fresh").get(0).getAsJsonObject();
        check(f0.get("atMs").getAsLong() == 4000 && f0.get("buildProgress").getAsInt() == 37, "fresh relative atMs");
        check(sj.get("serverClockMs").getAsLong() == 123 && "m1A".equals(sj.get("serverName").getAsString()), "clock + server name");

        // The submitter's own fresh arrives twice: the Fresh Tools message, then their own party chat echo.
        RunEvidence dup = new RunEvidence(STARTED);
        dup.addFreshAtEpoch(null, "uzdzhy", STARTED + 6680, 40);
        dup.addFreshAtEpoch(null, "NQ1max", STARTED + 6680, 40);
        dup.addFreshAtEpoch(null, "UZDZHY", STARTED + 6850, 41);
        check(dup.fresh().size() == 2, "same player's fresh within 10s counted once");
        check(dup.fresh().get(0).atMs() == 6680, "first fresh kept");
        dup.addFreshAtEpoch(null, "uzdzhy", STARTED + 17_000, 80);
        check(dup.fresh().size() == 3, "fresh 10s+ later counts again");

        RunEvidence kinds = new RunEvidence(STARTED);
        kinds.addEvent(1, "BOGUS", "x");
        kinds.addEvent(2, "SUPPLY", "ok");
        check(kinds.events().size() == 1, "unknown kind dropped");

        RunEvidence nulls = new RunEvidence(STARTED);
        nulls.setParty(List.of(new RunEvidence.Member(null, "NoUuid")));
        JsonArray np = build(ok, nulls, false, 55_000).get().getAsJsonArray("party");
        check(np.size() == 1 && SELF.toString().equals(np.get(0).getAsJsonObject().get("uuid").getAsString()), "null-uuid party -> self");

        // Only Minecraft names (or "" = unresolved) are ever sent: the server rejects the run otherwise.
        RunEvidence bad = new RunEvidence(STARTED);
        bad.setParty(List.of(new RunEvidence.Member(SELF, "Self"), new RunEvidence.Member(UUID.randomUUID(), "[Free Nitro](x)")));
        bad.addSupply(null, "[MVP+] Foo", 1000);
        bad.addSupply(null, "Dark_Jota_99", 1100);
        bad.addFresh(null, "x".repeat(17), 2000, 50);
        bad.addFresh(null, null, 2100, 50);
        JsonObject bj = build(ok, bad, false, 55_000).get();
        java.util.regex.Pattern mc = java.util.regex.Pattern.compile("|[A-Za-z0-9_]{1,16}");
        for (String arr : new String[]{"party", "supplies", "fresh"}) {
            for (var el : bj.getAsJsonArray(arr)) {
                String n = el.getAsJsonObject().get("name").getAsString();
                check(mc.matcher(n).matches(), arr + " name is a Minecraft name or empty, got '" + n + "'");
            }
        }
        check("".equals(bj.getAsJsonArray("party").get(1).getAsJsonObject().get("name").getAsString()), "bad party name -> empty");
        check("Dark_Jota_99".equals(bj.getAsJsonArray("supplies").get(1).getAsJsonObject().get("name").getAsString()), "valid name kept");
        check("Foo".equals(bj.getAsJsonArray("supplies").get(0).getAsJsonObject().get("name").getAsString()), "rank prefix removed");
        // Supply and fresh names come from chat with color codes and rank.
        RunEvidence colored = new RunEvidence(STARTED);
        colored.addSupply(null, "§b[MVP§c+§b] _ICURUS_", 1000);
        colored.addSupply(null, "§7DarkJota", 1100);
        colored.addFresh(null, "§a[VIP] Pietrus96", 2000, 50);
        colored.addFresh(null, "§b[MVP§c+§b] [Free Nitro](x)", 2100, 50);
        JsonObject cj = build(ok, colored, false, 55_000).get();
        check("_ICURUS_".equals(cj.getAsJsonArray("supplies").get(0).getAsJsonObject().get("name").getAsString()), "colored rank name -> plain");
        check("DarkJota".equals(cj.getAsJsonArray("supplies").get(1).getAsJsonObject().get("name").getAsString()), "colored name -> plain");
        check("Pietrus96".equals(cj.getAsJsonArray("fresh").get(0).getAsJsonObject().get("name").getAsString()), "fresh colored name -> plain");
        check("".equals(cj.getAsJsonArray("fresh").get(1).getAsJsonObject().get("name").getAsString()), "bad colored name -> empty");
        JsonObject sim = net.iqaddons.mod.runs.SimulatedRun.build(51_000, STARTED + 51_000,
                List.of(new RunEvidence.Member(UUID.randomUUID(), "SimBot")), SELF, "Self", "1.0.0", 1L);
        for (String arr : new String[]{"party", "supplies", "fresh"}) {
            for (var el : sim.getAsJsonArray(arr)) {
                check(mc.matcher(el.getAsJsonObject().get("name").getAsString()).matches(), "sim " + arr + " name is a Minecraft name");
            }
        }

        // Shared rank colors: one 0-9/a-f char per resolved name, nothing for unknown or bad values.
        RunPayloadBuilder.rankLookup(name -> switch (name) {
            case "_ICURUS_" -> 'b';
            case "DarkJota" -> 'X';
            case "Self" -> 'c';
            default -> null;
        });
        try {
            JsonObject rj = build(ok, colored, false, 55_000).get();
            JsonObject r0 = rj.getAsJsonArray("supplies").get(0).getAsJsonObject();
            check(r0.has("rank") && "b".equals(r0.get("rank").getAsString()), "supply rank sent");
            check(!rj.getAsJsonArray("supplies").get(1).getAsJsonObject().has("rank"), "bad rank char not sent");
            check(!rj.getAsJsonArray("fresh").get(0).getAsJsonObject().has("rank"), "unknown name: no rank");
            check(!rj.getAsJsonArray("fresh").get(1).getAsJsonObject().has("rank"), "empty name: no rank");
            check("c".equals(rj.getAsJsonArray("party").get(0).getAsJsonObject().get("rank").getAsString()), "party rank sent");
        } finally {
            RunPayloadBuilder.rankLookup(null);
        }
        check(!build(ok, colored, false, 55_000).get().getAsJsonArray("supplies").get(0).getAsJsonObject().has("rank"), "reset: no rank");

        // Party names still empty at run start are filled at run end (own account, then supply chat names).
        java.util.UUID selfId = java.util.UUID.randomUUID(), late = java.util.UUID.randomUUID(), nicked = java.util.UUID.randomUUID();
        var named = net.iqaddons.mod.runs.RunRecorder.namedParty(
                java.util.List.of(new RunEvidence.Member(selfId, ""), new RunEvidence.Member(late, ""), new RunEvidence.Member(nicked, ""),
                        new RunEvidence.Member(java.util.UUID.randomUUID(), "Known")),
                java.util.List.of(new RunEvidence.Supply(late, "Yan0w0", 1000L), new RunEvidence.Supply(null, "oldandall", 2000L)),
                selfId, "DarkJota");
        check(named.get(0).name().equals("DarkJota"), "self name filled");
        check(named.get(1).name().equals("Yan0w0"), "late name from supply chat");
        check(named.get(2).name().isEmpty(), "unknown stays empty");
        check(named.get(3).name().equals("Known"), "known kept");
        System.out.println("RunPayloadTest passed");
    }

    private static Optional<JsonObject> build(KuudraRunEndEvent e, RunEvidence ev, boolean debug, long max) {
        return RunPayloadBuilder.build(e, ev, STARTED + e.totalDuration().toMillis(), SELF, "Self", "1.0.0", debug, max);
    }

    private static KuudraRunEndEvent end(KuudraRunEndEvent.EndReason reason, KuudraTier tier, long totalMs) {
        Map<KuudraPhase, Duration> phases = new EnumMap<>(KuudraPhase.class);
        long[] split = {10_000, 8_000, 3_000, 5_000, 12_000, 4_000};
        long used = 0;
        for (int i = 0; i < split.length; i++) {
            phases.put(KuudraPhase.RUN_PHASES[i], Duration.ofMillis(split[i]));
            used += split[i];
        }
        phases.put(KuudraPhase.BOSS, Duration.ofMillis(totalMs - used));
        return new KuudraRunEndEvent(reason, tier, Duration.ofMillis(totalMs), phases);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
