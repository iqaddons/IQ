package net.iqaddons.mod.features.kuudra.alerts;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Matches Kuudra health drops (Rend pulls) to the players that caused them.
 *
 * <p>Hypixel sends nothing that links a health drop to a player, but three facts measured over real
 * runs are enough to rebuild it:
 * <ul>
 *     <li><b>Health updates are batched</b>: Kuudra's health reaches us once every 5 server ticks
 *     (250ms). A pull therefore shows up in the first update after it, 0-250ms later, and two pulls
 *     of the same batch arrive as one drop with the summed damage.</li>
 *     <li><b>Rend has a 2s cooldown</b>: a player's first Rend click pulls, and the clicks of the next
 *     two seconds cannot. Terminator users left click all the time, so only these cooldown-starting
 *     swings ("fires") are real candidates.</li>
 *     <li><b>Our own clicks</b> reach the server half a round trip later and the update comes back
 *     after the other half, so our window is shifted by one RTT.</li>
 * </ul>
 *
 * <p>Drops wait until every fire that could explain them has left its window, then the best
 * assignment over the whole cluster is searched. A swing can only explain the first update after it,
 * so a later drop never takes it. Swings that are not fires, or that were seen after
 * the drop, are a last resort for drops nothing else explains.
 *
 * <p>This class has no Minecraft dependency on purpose, so it can be tested on its own.
 * Times are monotonic milliseconds; ticks are server ticks.
 */
public final class RendPullAttributor {

    /** Kuudra's health is sent once per 5 server ticks. */
    static final long UPDATE_INTERVAL_MS = 250;
    /** Network and tick jitter accepted past the end of a window. */
    static final long LATE_SLACK_MS = 80;
    /** A fire seen up to this long after the update still counts as before it. */
    static final long EARLY_SLACK_MS = 30;
    /**
     * A swing packet seen this long after the update may stand for an earlier click: the server does
     * not rebroadcast a swing that starts during another one. Last resort only.
     */
    static final long REMOTE_EARLY_MS = 175;

    /** Real Rend cooldown, with tolerance for jitter between two visible swings. */
    static final long REND_COOLDOWN_MS = 2_000;
    static final long REND_COOLDOWN_SLACK_MS = 75;

    /** A swing whose item was not seen: its cooldown state is unknown. */
    static final double WEAK_COST = 200;
    static final double NOT_FIRE_COST = 300;
    static final double UNARMED_COST = 50;
    static final double EARLY_COST = 100;

    /**
     * The drop synthesized when Kuudra dies is timed by the "KUUDRA DOWN!" line, which arrives
     * late, so any swing in this window before it may have caused it.
     */
    static final long FINAL_DROP_WINDOW_MS = 800;

    /** The measured ping is an average; the real round trip of one click can be shorter. */
    static final double LOCAL_IDEAL_RTT_FACTOR = 0.75;
    static final double LOCAL_MIN_RTT_FACTOR = 0.5;

    /**
     * Wait after the last drop of a cluster before resolving it: long enough for the next health
     * update, whose pulls may compete for the same swings.
     */
    static final int SETTLE_TICKS = 2;
    static final long SETTLE_MS = UPDATE_INTERVAL_MS + LATE_SLACK_MS;
    /** Hard cap on how long a drop waits for its candidates. */
    static final long MAX_WAIT_MS = 1_500;

    /** Minimum time between two drops of one player: the cooldown less one update of batching. */
    static final long DROP_COOLDOWN_MS = 1_700;
    /** Above this raw damage per credited player (80M) weak evidence of another puller is accepted. */
    static final float PLAUSIBLE_PULL = 8_333f;
    /** Above this one (95M) another puller is certain, even when none was seen. */
    static final float MAX_PULL = 9_900f;

    /** Clusters above this size fall back to greedy assignment instead of the exhaustive search. */
    static final int MAX_SEARCH_DROPS = 6;

    /** How long a Bonemerang throw keeps its player armed. */
    static final long ARM_TTL_MS = 8_000;

    static final long DEFAULT_RTT_MS = 150;
    static final long MIN_RTT_MS = 5;
    static final long MAX_RTT_MS = 1_000;

    static final long DEBUG_NEARBY_BEFORE_MS = 200;
    static final long DEBUG_NEARBY_AFTER_MS = 1_000;

    private final List<Swing> swings = new ArrayList<>();
    private final List<Drop> drops = new ArrayList<>();
    /** Every swing of the last couple of seconds, kept only for the debug line. */
    private final ArrayDeque<Swing> recentSwings = new ArrayDeque<>();

    private final Map<String, Long> armedAt = new HashMap<>();
    private final Map<String, Long> lastCreditAt = new HashMap<>();
    private final Map<String, Long> lastFireAt = new HashMap<>();

    private long lastResolvedDropMs = Long.MIN_VALUE;
    private double localRttMs = DEFAULT_RTT_MS;

    public record Pull(
            float healthDiff,
            long timeMs,
            double elapsedSeconds,
            @NotNull List<String> pullers,
            /* The damage is too high for the known pullers: someone else pulled too. */
            boolean incomplete,
            @NotNull String debug
    ) {}

    private record Swing(String name, boolean local, boolean armed, boolean fire, boolean weak, long timeMs, long tick) {}

    private record Drop(float diff, long timeMs, long tick, double elapsedSeconds, boolean fightEnd) {}

    /** Marks {@code name} as having just thrown a Bonemerang. */
    public void arm(@NotNull String name, long timeMs) {
        armedAt.put(name, timeMs);
    }

    /**
     * @param rendHeld whether the Rend weapon was seen in hand for this swing; a swing without it
     *                 never starts the cooldown and is only a last resort candidate
     */
    public void onSwing(@NotNull String name, boolean local, boolean rendHeld, long timeMs, long tick) {
        Long lastFire = lastFireAt.get(name);
        boolean fire = rendHeld
                && (lastFire == null || timeMs - lastFire >= REND_COOLDOWN_MS - REND_COOLDOWN_SLACK_MS);
        if (fire) lastFireAt.put(name, timeMs);

        Swing swing = new Swing(name, local, isArmed(name, timeMs), fire, !rendHeld, timeMs, tick);
        swings.add(swing);

        recentSwings.addLast(swing);
        while (!recentSwings.isEmpty()
                && (recentSwings.size() > 64 || timeMs - recentSwings.getFirst().timeMs() > DEBUG_NEARBY_AFTER_MS * 2)) {
            recentSwings.removeFirst();
        }
    }

    public void onDrop(float diff, long timeMs, long tick, double elapsedSeconds) {
        drops.add(new Drop(diff, timeMs, tick, elapsedSeconds, false));
    }

    /** The health left when Kuudra dies, timed by the late "KUUDRA DOWN!" line. */
    public void onFinalDrop(float diff, long timeMs, long tick, double elapsedSeconds) {
        drops.add(new Drop(diff, timeMs, tick, elapsedSeconds, true));
    }

    public void setPingEstimate(long pingMs) {
        if (pingMs <= 0) return;
        localRttMs = clampRtt(pingMs);
    }

    public long localRttMs() {
        return Math.round(localRttMs);
    }

    public boolean hasPending() {
        return !drops.isEmpty();
    }

    public void reset() {
        swings.clear();
        drops.clear();
        recentSwings.clear();
        armedAt.clear();
        lastCreditAt.clear();
        lastFireAt.clear();
        lastResolvedDropMs = Long.MIN_VALUE;
    }

    /**
     * Resolves the pending drops once nothing else can explain them.
     *
     * @param force resolve now, even if some candidate windows are still open (the fight ended)
     * @return the pulls resolved by this call, oldest first
     */
    public @NotNull List<Pull> poll(long nowMs, long nowTick, boolean force) {
        if (drops.isEmpty()) {
            swings.removeIf(swing -> isClosed(swing, nowMs));
            return List.of();
        }

        if (!force && !isClusterReady(nowMs, nowTick)) {
            return List.of();
        }

        List<Pull> pulls = resolveCluster();
        swings.removeIf(swing -> isClosed(swing, nowMs));
        return pulls;
    }

    private boolean isClusterReady(long nowMs, long nowTick) {
        Drop first = drops.getFirst();
        if (nowMs - first.timeMs() >= MAX_WAIT_MS) return true;

        Drop last = drops.getLast();
        if (nowTick - last.tick() < SETTLE_TICKS || nowMs - last.timeMs() < SETTLE_MS) {
            return false;
        }

        for (Swing swing : swings) {
            if (!swing.fire() || isClosed(swing, nowMs)) continue;
            for (Drop drop : drops) {
                if (isEligible(swing, drop)) return false;
            }
        }
        return true;
    }

    private @NotNull List<Pull> resolveCluster() {
        List<Drop> clusterDrops = new ArrayList<>(drops);
        drops.clear();
        clusterDrops.sort(Comparator.comparingLong(Drop::timeMs));

        // Every swing around the cluster, eligible or not, for the debug line.
        List<Swing> nearby = new ArrayList<>();
        for (Swing swing : recentSwings) {
            for (Drop drop : clusterDrops) {
                long delta = drop.timeMs() - swing.timeMs();
                if (delta >= -DEBUG_NEARBY_BEFORE_MS && delta <= DEBUG_NEARBY_AFTER_MS) {
                    nearby.add(swing);
                    break;
                }
            }
        }

        // The fight-end drop looks further back than live windows keep swings, so it also searches
        // the recent history (the per-player cooldown still stops double credit).
        Set<Swing> pool = new LinkedHashSet<>(swings);
        if (clusterDrops.stream().anyMatch(Drop::fightEnd)) {
            pool.addAll(recentSwings);
        }

        List<Swing> candidates = new ArrayList<>();
        for (Swing swing : pool) {
            for (Drop drop : clusterDrops) {
                if (isEligible(swing, drop)) {
                    candidates.add(swing);
                    break;
                }
            }
        }
        candidates.sort(Comparator.comparingLong(Swing::timeMs));

        int n = clusterDrops.size();

        // Per drop, each player's best-timed eligible swing. A player is one option, not five:
        // Rend Swap clicks several times but only one click can pull.
        List<List<Swing>> options = new ArrayList<>();
        for (Drop drop : clusterDrops) {
            Map<String, Swing> bestPerPlayer = new HashMap<>();
            for (Swing swing : candidates) {
                if (!isEligible(swing, drop) || isOnCooldown(swing.name(), drop.timeMs())) continue;
                if (landedEarlier(swing, drop, clusterDrops)) continue;
                bestPerPlayer.merge(swing.name(), swing,
                        (a, b) -> pairCost(a, drop) <= pairCost(b, drop) ? a : b);
            }
            List<Swing> list = new ArrayList<>(bestPerPlayer.values());
            list.sort(Comparator.comparingDouble(swing -> pairCost(swing, drop)));
            options.add(list);
        }

        dropSpareClicks(clusterDrops, options);

        Swing[] primary = new Swing[n];
        if (n <= MAX_SEARCH_DROPS) {
            Assignment best = new Assignment(new Swing[n], -1, Double.MAX_VALUE);
            best = search(0, new Swing[n], 0, 0, clusterDrops, options, best);
            System.arraycopy(best.swings(), 0, primary, 0, n);
        } else {
            greedyAssign(clusterDrops, options, primary);
        }

        List<List<Swing>> credited = new ArrayList<>();
        Set<String> creditedNames = new HashSet<>();
        for (int i = 0; i < n; i++) {
            List<Swing> list = new ArrayList<>();
            if (primary[i] != null) {
                list.add(primary[i]);
                creditedNames.add(primary[i].name());
            }
            credited.add(list);
        }

        // Pulls of one batch reach us as ONE drop: every other fire in a drop's window pulled too.
        Map<String, Integer> jointDrop = new HashMap<>();
        Map<String, Swing> jointSwing = new HashMap<>();
        for (int i = 0; i < n; i++) {
            if (primary[i] == null) continue;
            Drop drop = clusterDrops.get(i);
            for (Swing other : options.get(i)) {
                if (!isFireInWindow(other, drop) || creditedNames.contains(other.name())) continue;
                Swing current = jointSwing.get(other.name());
                Integer currentDrop = jointDrop.get(other.name());
                if (current == null || pairCost(other, drop) < pairCost(current, clusterDrops.get(currentDrop))) {
                    jointSwing.put(other.name(), other);
                    jointDrop.put(other.name(), i);
                }
            }
        }
        jointSwing.forEach((name, swing) -> {
            credited.get(jointDrop.get(name)).add(swing);
            creditedNames.add(name);
        });

        // Too much damage for the known pullers: accept a bone thrower whose click was seen without
        // the Rend item, or right after a first click that never registered.
        for (int i = 0; i < n; i++) {
            Drop drop = clusterDrops.get(i);
            for (Swing other : options.get(i)) {
                if (credited.get(i).isEmpty() || drop.diff() <= PLAUSIBLE_PULL * credited.get(i).size()) break;
                if (!other.armed() || drop.timeMs() - other.timeMs() < -EARLY_SLACK_MS) continue;
                if (creditedNames.add(other.name())) credited.get(i).add(other);
            }
        }

        // An uncredited fire stays: its drop may still be on the way.
        credited.forEach(swings::removeAll);

        List<Pull> result = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Drop drop = clusterDrops.get(i);
            // Joint pullers are listed in the order they swung.
            List<String> names = credited.get(i).stream()
                    .sorted(Comparator.comparingLong(Swing::timeMs))
                    .map(Swing::name)
                    .toList();
            for (String name : names) {
                lastCreditAt.merge(name, drop.timeMs(), Math::max);
            }
            result.add(new Pull(
                    drop.diff(),
                    drop.timeMs(),
                    drop.elapsedSeconds(),
                    names,
                    !names.isEmpty() && drop.diff() > MAX_PULL * names.size(),
                    describe(drop, nearby)
            ));
        }
        lastResolvedDropMs = clusterDrops.getLast().timeMs();
        return result;
    }

    /**
     * A player whose fire landed in one drop is on cooldown for the others around it, so their extra
     * clicks must not pull them away from it to explain another drop.
     */
    private void dropSpareClicks(@NotNull List<Drop> clusterDrops, @NotNull List<List<Swing>> options) {
        Map<String, List<Drop>> fireDrops = new HashMap<>();
        for (int i = 0; i < options.size(); i++) {
            for (Swing swing : options.get(i)) {
                if (isFireInWindow(swing, clusterDrops.get(i))) {
                    fireDrops.computeIfAbsent(swing.name(), name -> new ArrayList<>()).add(clusterDrops.get(i));
                }
            }
        }
        for (int i = 0; i < options.size(); i++) {
            Drop drop = clusterDrops.get(i);
            options.get(i).removeIf(swing -> !isFireInWindow(swing, drop)
                    && fireDrops.getOrDefault(swing.name(), List.of()).stream()
                    .anyMatch(other -> Math.abs(other.timeMs() - drop.timeMs()) < DROP_COOLDOWN_MS));
        }
    }

    private record Assignment(Swing[] swings, int matchCount, double cost) {
        boolean beats(int matches, double totalCost) {
            return matches != matchCount ? matches > matchCount : totalCost < cost;
        }
    }

    /**
     * Exhaustive search over who pulled each drop. Ranks explained drops first, then total
     * cost. A player can only pull once per
     * {@link #DROP_COOLDOWN_MS}, which is what stops five Rend Swap clicks from eating two drops.
     */
    private @NotNull Assignment search(int index, Swing @NotNull [] current, int matches, double cost,
                                       @NotNull List<Drop> clusterDrops, @NotNull List<List<Swing>> options,
                                       @NotNull Assignment best) {
        if (index == current.length) {
            return best.beats(matches, cost)
                    ? new Assignment(current.clone(), matches, cost)
                    : best;
        }

        Drop drop = clusterDrops.get(index);
        for (Swing swing : options.get(index)) {
            if (conflicts(swing, drop, index, current, clusterDrops)) continue;
            current[index] = swing;
            best = search(index + 1, current, matches + 1,
                    cost + pairCost(swing, drop), clusterDrops, options, best);
        }
        current[index] = null;
        return search(index + 1, current, matches, cost, clusterDrops, options, best);
    }

    private void greedyAssign(@NotNull List<Drop> clusterDrops, @NotNull List<List<Swing>> options,
                              Swing @NotNull [] primary) {
        for (int i = 0; i < primary.length; i++) {
            Drop drop = clusterDrops.get(i);
            for (Swing swing : options.get(i)) {
                if (!conflicts(swing, drop, i, primary, clusterDrops)) {
                    primary[i] = swing;
                    break;
                }
            }
        }
    }

    /** True if this swing was already used, or its player already pulled a drop too close to this one. */
    private static boolean conflicts(@NotNull Swing swing, @NotNull Drop drop, int index,
                                     Swing @NotNull [] current, @NotNull List<Drop> clusterDrops) {
        for (int j = 0; j < current.length; j++) {
            Swing other = current[j];
            if (j == index || other == null) continue;
            if (other == swing) return true;
            if (other.name().equals(swing.name())
                    && Math.abs(clusterDrops.get(j).timeMs() - drop.timeMs()) < DROP_COOLDOWN_MS) {
                return true;
            }
        }
        return false;
    }

    private boolean isOnCooldown(@NotNull String name, long dropTimeMs) {
        Long creditTime = lastCreditAt.get(name);
        return creditTime != null && dropTimeMs - creditTime < DROP_COOLDOWN_MS;
    }

    private boolean isArmed(@NotNull String name, long timeMs) {
        Long armTime = armedAt.get(name);
        if (armTime == null || timeMs - armTime > ARM_TTL_MS) return false;
        Long creditTime = lastCreditAt.get(name);
        return creditTime == null || armTime > creditTime;
    }

    private boolean isEligible(@NotNull Swing swing, @NotNull Drop drop) {
        long delay = drop.timeMs() - swing.timeMs();
        long min = swing.local() ? Math.round(localRttMs * LOCAL_MIN_RTT_FACTOR) : -REMOTE_EARLY_MS;
        return delay >= min && delay <= maxDelayMs(swing, drop) + (drop.fightEnd() ? 0 : LATE_SLACK_MS);
    }

    /** True if an update between the swing and this drop already carried whatever the swing did. */
    private boolean landedEarlier(@NotNull Swing swing, @NotNull Drop drop, @NotNull List<Drop> clusterDrops) {
        long landedBy = swing.timeMs() + (swing.local() ? Math.round(localRttMs * 1.1) : 0) + EARLY_SLACK_MS;
        if (lastResolvedDropMs >= landedBy) return true;
        for (Drop other : clusterDrops) {
            if (other.timeMs() < drop.timeMs() && other.timeMs() >= landedBy) return true;
        }
        return false;
    }

    /** A cooldown-starting swing seen before the drop: the only kind that earns a joint credit. */
    private boolean isFireInWindow(@NotNull Swing swing, @NotNull Drop drop) {
        return swing.fire() && drop.timeMs() - swing.timeMs() >= -EARLY_SLACK_MS && isEligible(swing, drop);
    }

    private boolean isClosed(@NotNull Swing swing, long nowMs) {
        return nowMs - swing.timeMs() > maxDelayMs(swing, null) + LATE_SLACK_MS;
    }

    private long maxDelayMs(@NotNull Swing swing, @Nullable Drop drop) {
        if (drop != null && drop.fightEnd()) return FINAL_DROP_WINDOW_MS;
        return UPDATE_INTERVAL_MS + (swing.local() ? Math.round(localRttMs) : 0);
    }

    /** How far the swing is from the window its pull should land in, plus penalties for weak evidence. */
    private double pairCost(@NotNull Swing swing, @NotNull Drop drop) {
        long delay = drop.timeMs() - swing.timeMs();
        double ideal = swing.local() ? localRttMs * LOCAL_IDEAL_RTT_FACTOR : 0;
        double cost = Math.max(0, Math.max(ideal - delay, delay - maxDelayMs(swing, drop)));
        // Tie break: the first update after the swing.
        cost += Math.max(0, delay) * 0.01;
        if (!swing.local() && delay < -EARLY_SLACK_MS) cost += EARLY_COST;
        if (!swing.fire()) cost += swing.weak() ? WEAK_COST : NOT_FIRE_COST;
        if (!swing.armed()) cost += swing.fire() ? 1 : UNARMED_COST;
        return cost;
    }

    private static double clampRtt(double rtt) {
        return Math.clamp(rtt, MIN_RTT_MS, MAX_RTT_MS);
    }

    /** Swings outside this drop's window are tagged "out" with their real delay, to tune the windows. */
    private @NotNull String describe(@NotNull Drop drop, @NotNull List<Swing> nearby) {
        StringBuilder sb = new StringBuilder();
        sb.append("diff=").append(Math.round(drop.diff()))
                .append(" rtt=").append(localRttMs()).append("ms")
                .append(" swings=");
        if (nearby.isEmpty()) {
            return sb.append("none").toString();
        }
        for (int i = 0; i < nearby.size(); i++) {
            Swing swing = nearby.get(i);
            if (i > 0) sb.append(", ");
            sb.append(swing.name())
                    .append(swing.local() ? "[local " : "[remote ")
                    .append(swing.fire() ? "fire " : swing.weak() ? "weak " : "")
                    .append(swing.armed() ? "armed " : "unarmed ")
                    .append(drop.timeMs() - swing.timeMs()).append("ms");
            if (!swing.local()) {
                sb.append('/').append(drop.tick() - swing.tick()).append('t');
            }
            sb.append(isEligible(swing, drop) ? "" : " out").append(']');
        }
        return sb.toString();
    }
}
