package net.iqaddons.mod.runs;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Mutable evidence collected during one Kuudra run; times are relative to run start unless noted. */
public final class RunEvidence {
    public static final int MAX_EVENTS = 200;
    /** Fresh Tools lasts 10 s: the same player cannot fresh twice inside it. */
    static final long FRESH_DEDUP_MS = 10_000L;
    public static final int MAX_LINE = 256;
    public static final String KIND_PHASE = "PHASE";
    public static final String KIND_SUPPLY = "SUPPLY";
    public static final String KIND_FRESH = "FRESH";

    public record Member(UUID uuid, String name) {}
    public record Supply(UUID uuid, String name, long atMs) {}
    public record Fresh(UUID uuid, String name, long atMs, int buildProgress) {}
    public record Event(long atMs, String kind, String line) {}
    /** A Rend pull credited to name, atMs into phase 4. */
    public record Pull(String name, long atMs) {}
    public static final int MAX_PULLS = 24;
    public static final int MAX_PLACEMENTS = 8;

    private final long startedAtMs;
    private boolean debug;
    private String serverName = "";
    private Long serverClockMs;
    private List<Member> party = List.of();
    private final List<Supply> supplies = new ArrayList<>();
    private final List<Fresh> fresh = new ArrayList<>();
    private final List<Event> events = new ArrayList<>();
    private final List<Pull> pulls = new ArrayList<>();
    private final List<Long> placements = new ArrayList<>();

    public RunEvidence(long startedAtMs) {
        this.startedAtMs = startedAtMs;
    }

    public long startedAtMs() { return startedAtMs; }
    /** True when the run was started while the debug boss was active; such runs are never submitted. */
    public boolean isDebug() { return debug; }
    public void markDebug(boolean debugActive) { this.debug = debugActive; }
    public String serverName() { return serverName; }
    public Long serverClockMs() { return serverClockMs; }
    public List<Member> party() { return party; }
    public List<Supply> supplies() { return List.copyOf(supplies); }
    public List<Fresh> fresh() { return List.copyOf(fresh); }
    public List<Event> events() { return List.copyOf(events); }
    public List<Pull> pulls() { return List.copyOf(pulls); }
    /** The local player's own supply placements: ms from pickup to place. */
    public List<Long> placements() { return List.copyOf(placements); }

    public void addPull(String name, long atMs) {
        if (name == null || name.isEmpty() || atMs < 0 || pulls.size() >= MAX_PULLS) return;
        pulls.add(new Pull(name, atMs));
    }

    public void addPlacement(long ms) {
        if (ms < 0 || placements.size() >= MAX_PLACEMENTS) return;
        placements.add(ms);
    }

    public void setServerName(String name) { this.serverName = name == null ? "" : name; }
    public void setServerClockMs(Long ms) { this.serverClockMs = ms; }
    public void setParty(List<Member> members) { this.party = members == null ? List.of() : List.copyOf(members); }

    public void addSupply(UUID uuidOrNull, String name, long atMs) {
        supplies.add(new Supply(uuidOrNull, name, atMs));
    }

    /** placedAt is in seconds since run start (SupplyPlaceEvent). */
    public void addSupplyAtSeconds(UUID uuidOrNull, String name, double placedAtSec) {
        addSupply(uuidOrNull, name, Math.round(placedAtSec * 1000.0));
    }

    /** freshAt is epoch ms (PlayerFreshEvent); stored relative to run start. */
    public void addFreshAtEpoch(UUID uuidOrNull, String name, long freshAtEpochMs, int buildProgress) {
        addFresh(uuidOrNull, name, freshAtEpochMs - startedAtMs, buildProgress);
    }

    public void addFresh(UUID uuidOrNull, String name, long atMs, int buildProgress) {
        // The submitter's own fresh arrives twice (Fresh Tools message, then their own "Party > ...: FRESH"
        // echo); Fresh Tools lasts 10 s, so a second fresh of the same player inside that window is the echo.
        for (Fresh f : fresh) {
            if (f.name() != null && f.name().equalsIgnoreCase(name) && Math.abs(atMs - f.atMs()) < FRESH_DEDUP_MS) return;
        }
        fresh.add(new Fresh(uuidOrNull, name, atMs, buildProgress));
    }

    public void addEvent(long atMs, String kind, String line) {
        if (!KIND_PHASE.equals(kind) && !KIND_SUPPLY.equals(kind) && !KIND_FRESH.equals(kind)) return;
        if (events.size() >= MAX_EVENTS) return;
        String l = line == null ? "" : line;
        if (l.length() > MAX_LINE) l = l.substring(0, MAX_LINE);
        events.add(new Event(atMs, kind, l));
    }
}
