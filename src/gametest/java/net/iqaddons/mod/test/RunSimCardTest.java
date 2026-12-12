package net.iqaddons.mod.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.iqaddons.mod.model.kuudra.KuudraPhase;
import net.iqaddons.mod.runs.RunEvidence;
import net.iqaddons.mod.runs.SimulatedRun;

import java.util.List;
import java.util.UUID;

/** Plain JVM checks for the synthetic run generator. */
public final class RunSimCardTest {
    private static final UUID SELF = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID BOT = UUID.fromString("00000000-5150-4000-8000-000000000001");

    public static void main(String[] args) {
        for (long total : new long[]{50_120L, 53_999L}) {
            JsonObject j = SimulatedRun.build(total, 2_000_000L, List.of(), SELF, "DarkJota", "1.0.0", 42L);
            JsonObject ph = j.getAsJsonObject("phasesMs");
            long sum = 0;
            for (KuudraPhase p : KuudraPhase.RUN_PHASES) sum += ph.get(p.name()).getAsLong();
            check(sum == total, "phase sum == total " + total);
            check(j.get("totalMs").getAsLong() == total, "totalMs");
            check(j.get("startedAt").getAsLong() == 2_000_000L - total, "startedAt");
            check(j.get("tier").getAsInt() == 5 && j.get("splitsVersion").getAsInt() == 2, "tier/splits");
            check(j.get("serverName").getAsString().isEmpty(), "serverName empty");
            check(j.get("serverClockMs").isJsonNull(), "serverClockMs null");
            check(j.getAsJsonArray("events").isEmpty(), "events empty");
            JsonArray party = j.getAsJsonArray("party");
            check(party.size() == 1 && party.get(0).getAsJsonObject().get("name").getAsString().equals("DarkJota"), "party falls back to self");
        }

        List<RunEvidence.Member> members = List.of(
                new RunEvidence.Member(SELF, "DarkJota"), new RunEvidence.Member(BOT, "SimBot"),
                new RunEvidence.Member(null, "NoUuid"));
        JsonObject j = SimulatedRun.build(50_120L, 2_000_000L, members, SELF, "DarkJota", "1.0.0", 7L);
        check(j.getAsJsonArray("party").size() == 2, "members without uuid skipped");
        List<RunEvidence.Member> botFirst = List.of(
                new RunEvidence.Member(BOT, "SimBot"), new RunEvidence.Member(SELF, "DarkJota"),
                new RunEvidence.Member(UUID.randomUUID(), "B"), new RunEvidence.Member(UUID.randomUUID(), "C"),
                new RunEvidence.Member(UUID.randomUUID(), "D"));
        JsonArray pj = SimulatedRun.build(50_120L, 2_000_000L, botFirst, SELF, "DarkJota", "1.0.0", 7L).getAsJsonArray("party");
        check(pj.size() == 4, "party capped at 4");
        check(pj.get(0).getAsJsonObject().get("name").getAsString().equals("DarkJota"), "self first");
        check(pj.get(1).getAsJsonObject().get("name").getAsString().equals("SimBot"), "others follow self");
        int selfCount = 0;
        for (int i = 0; i < pj.size(); i++) if (pj.get(i).getAsJsonObject().get("name").getAsString().equals("DarkJota")) selfCount++;
        check(selfCount == 1, "self not duplicated");
        JsonObject ph = j.getAsJsonObject("phasesMs");
        long supEnd = ph.get("SUPPLIES").getAsLong();
        JsonArray sup = j.getAsJsonArray("supplies");
        check(sup.size() == 6, "6 supplies");
        long prev = -1;
        for (int i = 0; i < sup.size(); i++) {
            JsonObject s = sup.get(i).getAsJsonObject();
            long at = s.get("atMs").getAsLong();
            check(at > prev, "supplies increasing");
            check(at >= 0 && at <= supEnd, "supply inside SUPPLIES phase");
            prev = at;
            check(s.get("name").getAsString().equals(i % 2 == 0 ? "DarkJota" : "SimBot"), "round robin");
        }
        JsonArray fresh = j.getAsJsonArray("fresh");
        check(fresh.size() == 2, "fresh per member");
        long buildStart = supEnd, buildEnd = supEnd + ph.get("BUILD").getAsLong();
        for (int i = 0; i < fresh.size(); i++) {
            JsonObject f = fresh.get(i).getAsJsonObject();
            long at = f.get("atMs").getAsLong();
            int bp = f.get("buildProgress").getAsInt();
            check(at >= buildStart && at <= buildEnd, "fresh inside BUILD");
            check(bp >= 40 && bp <= 80, "buildProgress 40..80");
        }
        check(j.equals(SimulatedRun.build(50_120L, 2_000_000L, members, SELF, "DarkJota", "1.0.0", 7L)), "deterministic per seed");

        System.out.println("RunSimCardTest OK");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
