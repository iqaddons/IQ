package net.iqaddons.mod.runs;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import net.iqaddons.mod.model.kuudra.KuudraPhase;
import net.iqaddons.mod.model.kuudra.KuudraTier;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/** Builds a deterministic synthetic T5 run with the same JSON shape as {@link RunPayloadBuilder}. */
public final class SimulatedRun {
    private static final int MAX_PARTY = 4;
    private static final int SUPPLY_COUNT = 6;
    /** Same order as {@link KuudraPhase#RUN_PHASES}; BOSS takes the rounding remainder. */
    private static final double[] WEIGHTS = {0.38, 0.22, 0.04, 0.04, 0.10, 0.06, 0.16};

    private SimulatedRun() {}

    public static JsonObject build(long totalMs, long endedAtMs, List<RunEvidence.Member> party,
                                   UUID selfUuid, String selfName, String modVersion, long seed) {
        Random rnd = new Random(seed);

        // Self is always first, then the other party members (non-null uuid, not self), up to MAX_PARTY.
        List<RunEvidence.Member> members = new ArrayList<>();
        members.add(new RunEvidence.Member(selfUuid, selfName));
        if (party != null) {
            for (RunEvidence.Member m : party) {
                if (members.size() >= MAX_PARTY) break;
                if (m != null && m.uuid() != null && !m.uuid().equals(selfUuid)) members.add(m);
            }
        }

        JsonObject root = new JsonObject();
        root.addProperty("splitsVersion", RunPayloadBuilder.SPLITS_VERSION);
        root.addProperty("modVersion", RunPayload.clean(modVersion, 32));
        root.addProperty("serverName", "");
        root.addProperty("tier", KuudraTier.INFERNAL.getLevel());
        root.addProperty("startedAt", endedAtMs - totalMs);
        root.addProperty("endedAt", endedAtMs);
        root.addProperty("totalMs", totalMs);
        root.add("serverClockMs", JsonNull.INSTANCE);

        KuudraPhase[] order = KuudraPhase.RUN_PHASES;
        long[] splits = new long[order.length];
        long used = 0;
        JsonObject phases = new JsonObject();
        for (int i = 0; i < order.length; i++) {
            splits[i] = i == order.length - 1 ? totalMs - used : (long) Math.floor(totalMs * WEIGHTS[i]);
            used += splits[i];
            phases.addProperty(order[i].name(), splits[i]);
        }
        root.add("phasesMs", phases);
        long supEnd = splits[0];
        long buildEnd = supEnd + splits[1];

        JsonArray partyJson = RunPayload.array();
        for (RunEvidence.Member m : members) partyJson.add(RunPayload.player(m.uuid(), m.name()));
        root.add("party", partyJson);

        JsonArray supplies = RunPayload.array();
        long slot = supEnd / (SUPPLY_COUNT + 1);
        long jitterBound = Math.max(1L, slot / 4);
        for (int i = 0; i < SUPPLY_COUNT; i++) {
            RunEvidence.Member m = members.get(i % members.size());
            JsonObject o = RunPayload.player(null, m.name());
            o.addProperty("atMs", RunPayload.clampMs(slot * (i + 1) + (long) (rnd.nextDouble() * jitterBound)));
            supplies.add(o);
        }
        root.add("supplies", supplies);

        JsonArray fresh = RunPayload.array();
        for (RunEvidence.Member m : members) {
            JsonObject o = RunPayload.player(null, m.name());
            o.addProperty("atMs", RunPayload.clampMs(supEnd + (long) (rnd.nextDouble() * splits[1])));
            o.addProperty("buildProgress", 40 + rnd.nextInt(41));
            fresh.add(o);
        }
        root.add("fresh", fresh);
        root.add("events", RunPayload.array());
        return root;
    }
}
