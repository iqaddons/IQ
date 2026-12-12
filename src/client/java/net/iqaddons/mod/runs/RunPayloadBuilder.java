package net.iqaddons.mod.runs;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import net.iqaddons.mod.events.impl.skyblock.KuudraRunEndEvent;
import net.iqaddons.mod.model.kuudra.KuudraPhase;
import net.iqaddons.mod.model.kuudra.KuudraTier;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Builds the submission JSON for a finished run, or empty when the run is not eligible. */
public final class RunPayloadBuilder {
    /** 2: pulls and placements (player stats). */
    static final int SPLITS_VERSION = 2;
    private static final int MAX_PARTY = 4;
    private static final int MAX_SUPPLIES = 12;
    private static final int MAX_FRESH = 16;

    private RunPayloadBuilder() {}

    /** Where player rank colors come from (the game sets RankColors; tests set their own, null resets to none). */
    public static void rankLookup(java.util.function.@org.jetbrains.annotations.Nullable Function<String, Character> lookup) {
        RunPayload.rankLookup = lookup != null ? lookup : name -> null;
    }

    public static Optional<JsonObject> build(KuudraRunEndEvent end, RunEvidence ev, long endedAtMs,
                                             UUID selfUuid, String selfName, String modVersion,
                                             boolean debugActive, long maxMs) {
        long totalMs = end.totalDuration().toMillis();
        if (!end.isCompleted() || end.tier() != KuudraTier.INFERNAL || debugActive || totalMs >= maxMs) {
            return Optional.empty();
        }

        JsonObject root = new JsonObject();
        root.addProperty("splitsVersion", SPLITS_VERSION);
        root.addProperty("modVersion", RunPayload.clean(modVersion, 32));
        root.addProperty("serverName", RunPayload.clean(ev.serverName(), RunPayload.MAX_SERVER_NAME));
        root.addProperty("tier", KuudraTier.INFERNAL.getLevel());
        root.addProperty("startedAt", endedAtMs - totalMs);
        root.addProperty("endedAt", endedAtMs);
        root.addProperty("totalMs", totalMs);
        if (ev.serverClockMs() == null) root.add("serverClockMs", JsonNull.INSTANCE);
        else root.addProperty("serverClockMs", ev.serverClockMs());

        JsonObject phases = new JsonObject();
        for (KuudraPhase phase : KuudraPhase.RUN_PHASES) {
            phases.addProperty(phase.name(), RunPayload.clampMs(end.getPhase(phase).toMillis()));
        }
        root.add("phasesMs", phases);

        JsonArray party = RunPayload.array();
        List<RunEvidence.Member> members = ev.party();
        if (members.isEmpty()) {
            party.add(RunPayload.player(selfUuid, selfName));
        } else {
            for (RunEvidence.Member m : members) {
                if (party.size() >= MAX_PARTY) break;
                if (m.uuid() == null) continue;
                party.add(RunPayload.player(m.uuid(), m.name()));
            }
        }
        if (party.isEmpty()) party.add(RunPayload.player(selfUuid, selfName));
        root.add("party", party);

        JsonArray supplies = RunPayload.array();
        for (RunEvidence.Supply s : ev.supplies()) {
            if (supplies.size() >= MAX_SUPPLIES) break;
            JsonObject o = RunPayload.player(s.uuid(), s.name());
            o.addProperty("atMs", RunPayload.clampMs(s.atMs()));
            supplies.add(o);
        }
        root.add("supplies", supplies);

        JsonArray fresh = RunPayload.array();
        for (RunEvidence.Fresh f : ev.fresh()) {
            if (fresh.size() >= MAX_FRESH) break;
            JsonObject o = RunPayload.player(f.uuid(), f.name());
            o.addProperty("atMs", RunPayload.clampMs(f.atMs()));
            o.addProperty("buildProgress", f.buildProgress());
            fresh.add(o);
        }
        root.add("fresh", fresh);

        JsonArray events = RunPayload.array();
        for (RunEvidence.Event e : ev.events()) {
            if (events.size() >= RunEvidence.MAX_EVENTS) break;
            JsonObject o = new JsonObject();
            o.addProperty("atMs", RunPayload.clampMs(e.atMs()));
            o.addProperty("kind", e.kind());
            o.addProperty("line", RunPayload.clean(e.line(), RunPayload.MAX_LINE));
            events.add(o);
        }
        root.add("events", events);

        JsonArray pulls = RunPayload.array();
        for (RunEvidence.Pull p : ev.pulls()) {
            String name = RunPayload.name(p.name());
            if (name.isEmpty() || pulls.size() >= RunEvidence.MAX_PULLS) continue;
            JsonObject o = new JsonObject();
            o.addProperty("name", name);
            o.addProperty("atMs", RunPayload.clampMs(p.atMs()));
            pulls.add(o);
        }
        root.add("pulls", pulls);

        JsonArray placements = RunPayload.array();
        for (Long ms : ev.placements()) {
            if (placements.size() >= RunEvidence.MAX_PLACEMENTS) break;
            JsonObject o = new JsonObject();
            o.addProperty("ms", RunPayload.clampMs(ms));
            placements.add(o);
        }
        root.add("placements", placements);

        return Optional.of(root);
    }
}
