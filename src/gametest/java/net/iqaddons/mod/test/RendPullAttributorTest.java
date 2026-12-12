package net.iqaddons.mod.gametest;

import net.iqaddons.mod.features.kuudra.alerts.RendPullAttributor;

import java.util.List;

public final class RendPullAttributorTest {

    private static final double ELAPSED = 10.0;

    public static void main(String[] args) {
        singleRemotePull();
        localPullUsesRtt();
        armedBeatsUnarmedSpam();
        twoPullsTicksApartAreSplit();
        samePacketPullIsJoint();
        unexplainedDropIsSomeone();
        waitsForOpenCandidates();
        creditStartsCooldown();
        doubleClickIsNotJoint();
        dropsOneUpdateApartGoToTheirFires();
        repullGoesToWhoeverIsOffCooldown();
        swingAfterTheDropBelongsToTheNextOne();
        weakSwingDoesNotStartCooldown();
        finalDropDoesNotStealEarlierFire();
        implausibleSoloTakesWeakCandidate();
        plausibleSoloIgnoresWeakCandidate();
        implausibleSoloWithoutCandidateIsIncomplete();
        forceResolvesImmediately();
        rendSwapBurstTakesOneDrop();
        swingAfterHealthUpdateCounts();
        finalDropLooksFurtherBack();
        System.out.println("PASS: Rend pull attributor");
    }

    private static void singleRemotePull() {
        RendPullAttributor a = new RendPullAttributor();
        a.arm("Alice", 0);
        a.onSwing("Alice", false, true, 1_000, 20);
        a.onDrop(5_000f, 1_030, 21, ELAPSED);
        List<RendPullAttributor.Pull> pulls = settle(a, 1_030, 21);
        check(pulls.size() == 1, "one pull");
        check(pulls.getFirst().pullers().equals(List.of("Alice")), "Alice credited: " + pulls);
    }

    private static void localPullUsesRtt() {
        RendPullAttributor a = new RendPullAttributor();
        a.setPingEstimate(120);
        a.arm("Me", 0);
        a.onSwing("Me", true, true, 1_000, 20);
        // Remote swing at the same time: its pull would land within ~1 tick, not 120ms later.
        a.arm("Bob", 0);
        a.onSwing("Bob", false, true, 1_000, 20);
        a.onDrop(5_000f, 1_030, 21, ELAPSED);   // Bob's
        a.onDrop(6_000f, 1_280, 26, ELAPSED);   // ours, in the next update
        List<RendPullAttributor.Pull> pulls = settle(a, 1_280, 26);
        check(pulls.size() == 2, "two pulls");
        check(pulls.get(0).pullers().equals(List.of("Bob")), "first is Bob: " + pulls);
        check(pulls.get(1).pullers().equals(List.of("Me")), "second is us: " + pulls);
    }

    private static void armedBeatsUnarmedSpam() {
        RendPullAttributor a = new RendPullAttributor();
        a.onSwing("Spammer", false, true, 100, 2);
        a.onSwing("Spammer", false, true, 1_000, 20);
        a.arm("Alice", 0);
        a.onSwing("Alice", false, true, 1_010, 20);
        a.onDrop(5_000f, 1_040, 21, ELAPSED);
        List<RendPullAttributor.Pull> pulls = settle(a, 1_040, 21);
        check(pulls.getFirst().pullers().equals(List.of("Alice")), "armed wins: " + pulls);
    }

    private static void twoPullsTicksApartAreSplit() {
        RendPullAttributor a = new RendPullAttributor();
        a.arm("Alice", 0);
        a.arm("Bob", 0);
        a.onSwing("Alice", false, true, 1_000, 20);
        a.onSwing("Bob", false, true, 1_050, 21);
        a.onDrop(5_000f, 1_020, 20, ELAPSED);
        a.onDrop(7_000f, 1_270, 25, ELAPSED);
        List<RendPullAttributor.Pull> pulls = settle(a, 1_270, 25);
        check(pulls.size() == 2, "two pulls");
        check(pulls.get(0).pullers().equals(List.of("Alice")), "Alice first: " + pulls);
        check(pulls.get(1).pullers().equals(List.of("Bob")), "Bob second: " + pulls);
    }

    private static void samePacketPullIsJoint() {
        RendPullAttributor a = new RendPullAttributor();
        a.arm("Alice", 0);
        a.arm("Bob", 0);
        a.onSwing("Alice", false, true, 1_000, 20);
        a.onSwing("Bob", false, true, 1_005, 20);
        a.onDrop(9_000f, 1_040, 21, ELAPSED);
        List<RendPullAttributor.Pull> pulls = settle(a, 1_040, 21);
        check(pulls.size() == 1, "one drop");
        check(pulls.getFirst().pullers().equals(List.of("Alice", "Bob")), "joint credit: " + pulls);
    }

    private static void unexplainedDropIsSomeone() {
        RendPullAttributor a = new RendPullAttributor();
        a.onDrop(5_000f, 1_000, 20, ELAPSED);
        List<RendPullAttributor.Pull> pulls = settle(a, 1_000, 20);
        check(pulls.size() == 1 && pulls.getFirst().pullers().isEmpty(), "nobody credited: " + pulls);
    }

    private static void waitsForOpenCandidates() {
        RendPullAttributor a = new RendPullAttributor();
        a.arm("Alice", 0);
        a.onSwing("Alice", false, true, 1_000, 20);
        a.onDrop(5_000f, 1_030, 21, ELAPSED);
        check(a.poll(1_150, 23, false).isEmpty(), "Alice's window and the settle delay are still open");
        check(a.poll(1_370, 28, false).size() == 1, "resolves once the window closed");
    }

    private static void creditStartsCooldown() {
        RendPullAttributor a = new RendPullAttributor();
        a.arm("Alice", 0);
        a.arm("Bob", 0);
        a.onSwing("Alice", false, true, 1_000, 20);
        a.onDrop(5_000f, 1_030, 21, ELAPSED);
        settle(a, 1_030, 21);

        // Alice clicks again inside the cooldown, so only Bob can have pulled.
        a.onSwing("Alice", false, true, 2_500, 50);
        a.onSwing("Bob", false, true, 2_510, 50);
        a.onDrop(5_000f, 2_540, 51, ELAPSED);
        List<RendPullAttributor.Pull> pulls = settle(a, 2_540, 51);
        check(pulls.getFirst().pullers().equals(List.of("Bob")), "Alice on cooldown: " + pulls);
    }

    private static void doubleClickIsNotJoint() {
        RendPullAttributor a = new RendPullAttributor();
        a.arm("Alice", 0);
        a.onSwing("Alice", false, true, 1_000, 20);
        a.onSwing("Alice", false, true, 1_010, 20);
        a.onDrop(5_000f, 1_040, 21, ELAPSED);
        List<RendPullAttributor.Pull> pulls = settle(a, 1_040, 21);
        check(pulls.getFirst().pullers().equals(List.of("Alice")), "no 'Alice and Alice': " + pulls);
    }

    /**
     * Real run (2026-12-02 01:41:40): our click and okcold's share the first update, Cosmic (no bone
     * seen) swings after it and owns the second, Woodsy the third. Everybody keeps clicking.
     */
    private static void dropsOneUpdateApartGoToTheirFires() {
        RendPullAttributor a = new RendPullAttributor();
        a.setPingEstimate(139);
        a.arm("Me", 0);
        a.arm("okcold", 0);
        a.arm("Woodsy", 0);
        a.onSwing("Me", true, true, 1_730, 34);
        a.onSwing("okcold", false, true, 1_848, 37);
        a.onSwing("Me", true, true, 1_849, 37);
        a.onDrop(10_751f, 2_080, 41, 2.08);
        a.onSwing("okcold", false, true, 2_126, 42);
        a.onSwing("Cosmic", false, true, 2_222, 44);
        a.onSwing("okcold", false, true, 2_338, 46);
        a.onDrop(7_032f, 2_350, 47, 2.35);
        a.onSwing("Cosmic", false, true, 2_433, 48);
        a.onSwing("Woodsy", false, true, 2_518, 50);
        a.onDrop(1_936f, 2_600, 52, 2.60);
        List<RendPullAttributor.Pull> pulls = settle(a, 2_600, 52);
        check(pulls.size() == 3, "three pulls: " + pulls);
        check(pulls.get(0).pullers().equals(List.of("Me", "okcold")), "first is joint: " + pulls);
        check(pulls.get(1).pullers().equals(List.of("Cosmic")), "second is Cosmic: " + pulls);
        check(pulls.get(2).pullers().equals(List.of("Woodsy")), "third is Woodsy: " + pulls);
    }

    /** Real run (01:40:16): okcold pulled at 1.99 and again at 4.01; Woodsy had been clicking since 3.39. */
    private static void repullGoesToWhoeverIsOffCooldown() {
        RendPullAttributor a = new RendPullAttributor();
        a.onSwing("okcold", false, true, 1_966, 39);
        a.onDrop(2_070f, 1_990, 40, 1.99);
        settle(a, 1_990, 40);
        a.arm("Woodsy", 3_000);
        a.onSwing("Woodsy", false, true, 3_389, 67);
        a.onSwing("okcold", false, true, 3_642, 73);
        a.onSwing("Woodsy", false, true, 3_861, 77);
        a.onSwing("okcold", false, true, 3_954, 79);
        a.onDrop(3_590f, 4_010, 80, 4.01);
        List<RendPullAttributor.Pull> pulls = settle(a, 4_010, 80);
        check(pulls.getFirst().pullers().equals(List.of("okcold")), "okcold again: " + pulls);
    }

    private static void swingAfterTheDropBelongsToTheNextOne() {
        RendPullAttributor a = new RendPullAttributor();
        a.onSwing("Alice", false, true, 1_000, 20);
        a.onDrop(5_000f, 1_100, 22, ELAPSED);
        a.onSwing("Bob", false, true, 1_230, 24);
        a.onDrop(6_000f, 1_350, 27, ELAPSED);
        List<RendPullAttributor.Pull> pulls = settle(a, 1_350, 27);
        check(pulls.get(0).pullers().equals(List.of("Alice")), "Alice only: " + pulls);
        check(pulls.get(1).pullers().equals(List.of("Bob")), "Bob next: " + pulls);
    }

    private static void weakSwingDoesNotStartCooldown() {
        RendPullAttributor a = new RendPullAttributor();
        a.onSwing("Alice", false, false, 500, 10);
        a.onSwing("Alice", false, true, 1_000, 20);
        a.onSwing("Bob", false, false, 1_010, 20);
        a.onDrop(5_000f, 1_100, 22, ELAPSED);
        List<RendPullAttributor.Pull> pulls = settle(a, 1_100, 22);
        check(pulls.getFirst().pullers().equals(List.of("Alice")), "Alice, Bob's swing was weak: " + pulls);
    }

    private static void forceResolvesImmediately() {
        RendPullAttributor a = new RendPullAttributor();
        a.arm("Alice", 0);
        a.onSwing("Alice", false, true, 1_000, 20);
        a.onDrop(5_000f, 1_010, 20, ELAPSED);
        List<RendPullAttributor.Pull> pulls = a.poll(1_010, 20, true);
        check(pulls.size() == 1 && pulls.getFirst().pullers().equals(List.of("Alice")), "forced: " + pulls);
    }

    /**
     * Real run: Rend Swap sends 5 clicks a tick apart, our pull lands, then a teammate pulls and
     * their swing packet arrives 30ms after the health update. Our later clicks time better with
     * the second drop, but we cannot pull twice in 110ms.
     */
    private static void rendSwapBurstTakesOneDrop() {
        RendPullAttributor a = new RendPullAttributor();
        a.setPingEstimate(150);
        a.arm("Me", 0);
        a.arm("Snow", 0);
        for (int i = 0; i < 5; i++) {
            a.onSwing("Me", true, true, 1_000 + i * 50L, 20 + i);
        }
        a.onDrop(4_000f, 1_160, 23, ELAPSED);
        a.onDrop(10_000f, 1_270, 25, ELAPSED);
        a.onSwing("Snow", false, true, 1_300, 26);
        List<RendPullAttributor.Pull> pulls = settle(a, 1_300, 26);
        check(pulls.size() == 2, "two pulls: " + pulls);
        check(pulls.get(0).pullers().equals(List.of("Me")), "first is ours: " + pulls);
        check(pulls.get(1).pullers().equals(List.of("Snow")), "second is Snow, not our 4th click: " + pulls);
    }


    /** Real run: the health update came 133ms (and a burst of 3 ping ticks) before the swing packet. */
    private static void swingAfterHealthUpdateCounts() {
        RendPullAttributor a = new RendPullAttributor();
        a.arm("Some", 0);
        a.onDrop(5_000f, 1_000, 20, ELAPSED);
        check(a.poll(1_050, 21, false).isEmpty(), "waits for late swings");
        a.onSwing("Some", false, true, 1_133, 23);
        List<RendPullAttributor.Pull> pulls = settle(a, 1_133, 23);
        check(pulls.getFirst().pullers().equals(List.of("Some")), "late swing credited: " + pulls);
    }

    /** The fight-end drop is stamped by the late chat line: a swing 500ms earlier can explain it. */
    private static void finalDropLooksFurtherBack() {
        RendPullAttributor a = new RendPullAttributor();
        a.arm("Alice", 0);
        a.onSwing("Alice", false, true, 1_000, 20);
        a.poll(1_400, 28, false);   // live window closed, swing purged from the live list
        a.onFinalDrop(3_000f, 1_500, 30, ELAPSED);
        List<RendPullAttributor.Pull> pulls = a.poll(1_500, 30, true);
        check(pulls.size() == 1 && pulls.getFirst().pullers().equals(List.of("Alice")), "final: " + pulls);
    }

    /**
     * Real run (2026-12-02 03:16): Bubes clicked 192ms before a 129M drop, but was moved to the
     * drop of Kuudra's death, leaving 129M to one player.
     */
    private static void finalDropDoesNotStealEarlierFire() {
        RendPullAttributor a = new RendPullAttributor();
        a.setPingEstimate(137);
        a.arm("Me", 0);
        a.onSwing("Me", true, true, 1_941, 38);
        a.onSwing("Bubes", false, true, 2_098, 42);
        a.onDrop(13_484f, 2_290, 46, 2.29);
        a.onSwing("Bubes", false, true, 2_400, 48);
        a.onFinalDrop(6_962f, 2_655, 53, 2.65);
        List<RendPullAttributor.Pull> pulls = a.poll(2_655, 53, true);
        check(pulls.get(0).pullers().equals(List.of("Me", "Bubes")), "Bubes pulled in the first: " + pulls);
        check(pulls.get(1).pullers().isEmpty(), "nobody is known for the last one: " + pulls);
    }

    /** Real run (03:26): nisbased's item was never seen at the swing, but 102M is too much for one. */
    private static void implausibleSoloTakesWeakCandidate() {
        RendPullAttributor a = new RendPullAttributor();
        a.arm("Alice", 0);
        a.arm("nisbased", 0);
        a.onSwing("Alice", false, true, 1_000, 20);
        a.onSwing("nisbased", false, false, 1_050, 21);
        a.onDrop(10_613f, 1_140, 22, ELAPSED);
        List<RendPullAttributor.Pull> pulls = settle(a, 1_140, 22);
        check(pulls.getFirst().pullers().equals(List.of("Alice", "nisbased")), "both: " + pulls);
        check(!pulls.getFirst().incomplete(), "two pullers explain 102M: " + pulls);
    }

    private static void plausibleSoloIgnoresWeakCandidate() {
        RendPullAttributor a = new RendPullAttributor();
        a.arm("Alice", 0);
        a.arm("nisbased", 0);
        a.onSwing("Alice", false, true, 1_000, 20);
        a.onSwing("nisbased", false, false, 1_050, 21);
        a.onDrop(5_000f, 1_140, 22, ELAPSED);
        List<RendPullAttributor.Pull> pulls = settle(a, 1_140, 22);
        check(pulls.getFirst().pullers().equals(List.of("Alice")), "48M needs one: " + pulls);
    }

    private static void implausibleSoloWithoutCandidateIsIncomplete() {
        RendPullAttributor a = new RendPullAttributor();
        a.arm("Alice", 0);
        a.onSwing("Alice", false, true, 1_000, 20);
        a.onDrop(12_000f, 1_140, 22, ELAPSED);
        List<RendPullAttributor.Pull> pulls = settle(a, 1_140, 22);
        check(pulls.getFirst().pullers().equals(List.of("Alice")), "Alice: " + pulls);
        check(pulls.getFirst().incomplete(), "115M has another puller: " + pulls);
    }

    private static List<RendPullAttributor.Pull> settle(RendPullAttributor a, long startMs, long startTick) {
        long ms = startMs;
        long tick = startTick;
        for (int i = 0; i < 40; i++) {
            List<RendPullAttributor.Pull> pulls = a.poll(ms, tick, false);
            if (!pulls.isEmpty()) return pulls;
            ms += 50;
            tick++;
        }
        throw new AssertionError("cluster never resolved");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
